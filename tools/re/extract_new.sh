#!/bin/bash
# Extract the protobuf schema snapshot of an Even app release.
#
#   tools/re/extract_new.sh [--check] <version> <app.xapk|app.apk> [work-dir]
#
# 1. checks every requirement first and lists all that are missing (see docs/PROTO-SYNC.md)
# 2. unpacks libapp.so/libflutter.so: from the xapk's config.arm64_v8a.apk, or from an apk that holds
#    lib/arm64-v8a itself
# 3. verifies libapp.so against the hash pinned in tools/re/VERSIONS (a mismatch stops here; a version
#    with no pin yet is recorded in SOURCE.txt, and the line to pin it is printed)
#    --check stops after this step: nothing is written, blutter does not run
# 4. runs blutter (commit pinned in tools/re/VERSIONS) through the machine's memory-capped queue
# 5. writes tools/re/snapshots/<version>/proto/{messages,enums,pb_enums,pbenums}.txt, the delta-report
#    inputs app_strings_en.json, screen_routes.txt, hosts.txt, paths.txt, uuids.txt next to proto/, and
#    SOURCE.txt (input, hashes, blutter commit and outcome). The snapshot is built in a staging directory
#    and replaces snapshots/<version> only once complete.
# 6. deletes the blutter output (about 450-600 MB) and the unpacked libraries, also on failure
#    (KEEP_WORK=1 keeps them for debugging)
#
# work-dir must be on disk, not on the tmpfs /tmp: the blutter output would otherwise sit in RAM.
# Then run: tools/re/delta_report.py tools/re/snapshots/<version>   (or: dotlens proto-sync <app.xapk>)
#
# Environment: RE_WORKDIR (default ~/re-work), BLUTTER (checkout, default $RE_WORKDIR/blutter),
# BLUTTER_PY (python with pyelftools, default $RE_WORKDIR/blutter-venv/bin/python3), HEAVY (optional
# memory-capped queue runner, called as `MEM=5 $HEAVY <command>`, used only if it exists; otherwise
# blutter runs in a systemd-run --user scope capped at $MEM_MAX, default 5G, or directly when there is none).
# SNAPSHOTS and RE_VERSIONS move the snapshot root and the VERSIONS file (the tests use them).
# Exit status: 0 snapshot written (or --check passed), 1 failed, 2 usage.
set -euo pipefail

CHECK=0
if [ "${1:-}" = "--check" ]; then CHECK=1; shift; fi
if [ $# -lt 2 ] || [ $# -gt 3 ]; then
    sed -n '2,4p' "$0" | sed 's/^# \{0,1\}//' >&2
    exit 2
fi
VER=$1
INPUT=$2
RE_WORKDIR=${RE_WORKDIR:-$HOME/re-work}
WORK=${3:-$RE_WORKDIR/re-$VER}
HERE=$(cd "$(dirname "$0")" && pwd)
SNAPSHOTS=${SNAPSHOTS:-$HERE/snapshots}
SNAPDIR=$SNAPSHOTS/$VER
STAGE=$SNAPSHOTS/.staging-$VER
BLUTTER=${BLUTTER:-$RE_WORKDIR/blutter}
PY=${BLUTTER_PY:-$RE_WORKDIR/blutter-venv/bin/python3}
HEAVY=${HEAVY:-$(command -v heavy.sh 2>/dev/null || echo "$HOME/.cache/amtest/heavy.sh")}
MEM_MAX=${MEM_MAX:-5G}
RE_VERSIONS=${RE_VERSIONS:-$HERE/VERSIONS}
# shellcheck source=versions.sh
. "$HERE/versions.sh"

say() { echo "extract_new: $*" >&2; }

# --- 1. requirements, all reported at once
problems=()
[[ "$VER" =~ ^[0-9]+(\.[0-9]+)+$ ]] || problems+=("version '$VER' is not like 2.4.1")
[ -f "$INPUT" ] || problems+=("input not found: $INPUT")
for cmd in unzip sha256sum python3 git df; do
    command -v "$cmd" > /dev/null || problems+=("command '$cmd' is not installed")
done
if [ "$CHECK" = 0 ]; then
    want=$(sed -n 's/^BLUTTER_COMMIT = //p' "$RE_VERSIONS")
    if [ ! -d "$BLUTTER/.git" ]; then
        problems+=("no blutter checkout at $BLUTTER (git clone $(sed -n 's/^BLUTTER_REPO = //p' "$RE_VERSIONS"), then git checkout $want; or set BLUTTER)")
    elif [ "$(git -C "$BLUTTER" rev-parse HEAD)" != "$want" ]; then
        problems+=("blutter is at $(git -C "$BLUTTER" rev-parse HEAD), tools/re/VERSIONS pins $want (git -C $BLUTTER checkout $want)")
    fi
    if [ ! -x "$PY" ]; then
        problems+=("no python for blutter at $PY (make a venv with: $(sed -n 's/^BLUTTER_PYTHON_DEPS = //p' "$RE_VERSIONS"); or set BLUTTER_PY)")
    elif ! "$PY" -c 'import elftools' 2> /dev/null; then
        problems+=("$PY has no pyelftools (pip install pyelftools requests in that venv)")
    fi
fi
mkdir -p "$WORK" 2> /dev/null || problems+=("cannot create work dir $WORK")
if [ -d "$WORK" ]; then
    [ "$(df --output=fstype "$WORK" | tail -n1 | tr -d ' ')" = tmpfs ] && problems+=("work dir $WORK is on tmpfs (RAM); pick a disk directory")
    free_kb=$(df --output=avail -k "$WORK" | tail -n1 | tr -d ' ')
    [ "$free_kb" -ge $((2 * 1024 * 1024)) ] || problems+=("less than 2 GB free at $WORK (blutter writes about 600 MB)")
fi
if [ ${#problems[@]} -gt 0 ]; then
    say "cannot start:"
    printf '  - %s\n' "${problems[@]}" >&2
    exit 1
fi

cleanup() {
    rm -rf "$WORK/split"
    if [ "${KEEP_WORK:-0}" = 1 ]; then
        say "KEEP_WORK=1: left $WORK/lib and $WORK/out (delete them after use)"
    else
        rm -rf "$WORK/out" "$WORK/lib"
    fi
    rm -rf "$STAGE"
}
trap cleanup EXIT

# --- 2. libraries
mkdir -p "$WORK/lib"
entries=$(unzip -Z1 "$INPUT" 2> /dev/null) || { say "$INPUT is not a zip (xapk or apk)"; exit 1; }
if grep -qx 'lib/arm64-v8a/libapp.so' <<< "$entries"; then
    APK=$INPUT
elif grep -qx 'config.arm64_v8a.apk' <<< "$entries"; then
    unzip -o -q "$INPUT" config.arm64_v8a.apk -d "$WORK/split"
    APK=$WORK/split/config.arm64_v8a.apk
else
    say "$INPUT has no lib/arm64-v8a/libapp.so and no config.arm64_v8a.apk: blutter needs the arm64 build"
    exit 1
fi
unzip -o -q -j "$APK" lib/arm64-v8a/libapp.so lib/arm64-v8a/libflutter.so -d "$WORK/lib" \
    || { say "$APK lacks lib/arm64-v8a/libapp.so or libflutter.so (not a Flutter app?)"; exit 1; }
LIBAPP_SHA=$(sha256sum "$WORK/lib/libapp.so" | cut -d' ' -f1)
LIBFLUTTER_SHA=$(sha256sum "$WORK/lib/libflutter.so" | cut -d' ' -f1)

# --- 3. hash
pin=0
verify_libapp "$WORK/lib/libapp.so" "$VER" || pin=$?
[ "$pin" = 1 ] && { say "stopping: wrong or modified libapp.so for $VER"; exit 1; }
if [ "$pin" = 3 ]; then
    [ "$CHECK" = 0 ] && say "SOURCE.txt will record the hash as not pinned"
    say "after checking where this APK came from, pin it in tools/re/VERSIONS:"
    echo "  APP_${VER//./_}_LIBAPP_SHA256 = $LIBAPP_SHA" >&2
    echo "  APP_${VER//./_}_LIBFLUTTER_SHA256 = $LIBFLUTTER_SHA" >&2
fi
if [ "$CHECK" = 1 ]; then
    say "--check passed: requirements present, libapp.so extracted and hashed; blutter not run"
    exit 0
fi

# --- 4. blutter; it exits non-zero on the known SIGSEGV (see VERSIONS); what it wrote before is usable.
# blutter needs several GB: cap it when the machine offers a way to.
if [ -x "$HEAVY" ]; then
    RUN=(env MEM=5 "$HEAVY" timeout 3600)
elif command -v systemd-run > /dev/null && systemd-run --user --scope -q true > /dev/null 2>&1; then
    say "capping blutter with a systemd-run scope (MemoryMax=$MEM_MAX, no swap)"
    RUN=(systemd-run --user --scope -q -p MemoryMax="$MEM_MAX" -p MemorySwapMax=0 timeout 3600)
else
    say "no memory cap available (no \$HEAVY, no systemd-run user scope): blutter runs uncapped and needs several GB"
    RUN=(timeout 3600)
fi
blutter_status=ok
(cd "$BLUTTER" && "${RUN[@]}" "$PY" blutter.py "$WORK/lib" "$WORK/out") > "$WORK/blutter.log" 2>&1 || {
    code=$?
    blutter_status="failed (exit $code), partial output used"
    say "blutter failed (exit $code); last lines of $WORK/blutter.log:"
    tail -n 5 "$WORK/blutter.log" | sed 's/^/  | /' >&2
}
[ -s "$WORK/out/pp.txt" ] || { say "blutter wrote no pp.txt: nothing to extract (see $WORK/blutter.log)"; exit 1; }

# --- 5. snapshot, built in $STAGE
rm -rf "$STAGE"
mkdir -p "$STAGE/proto"
OUT=$STAGE/proto
GEN=$WORK/out/asm/even_connect/g2/proto/generated
mapfile -t PB < <(find "$GEN" -name '*.pb.dart' 2> /dev/null | sort)
mapfile -t PBENUM < <(find "$GEN" -name '*.pbenum.dart' 2> /dev/null | sort)
if [ "${#PB[@]}" -gt 0 ]; then
    python3 "$HERE/pbschema.py" --lenient "${PB[@]}" > "$OUT/messages.txt"
    if [ "${#PBENUM[@]}" -gt 0 ]; then
        python3 "$HERE/pbenums.py" "${PBENUM[@]}" > "$OUT/pbenums.txt"
    else
        say "no .pbenum.dart output: enum value counts unavailable"
    fi
    if grep -qE '=[0-9]+(:@o[0-9]+)?(,|$)' "$OUT/messages.txt"; then
        messages="typed, some fields without a type (${#PB[@]} .pb.dart files; see pbschema warnings above)"
    else
        messages="typed (${#PB[@]} .pb.dart files)"
    fi
else
    messages="none: blutter stopped before even_connect (enums-only snapshot)"
    say "no .pb.dart output: the snapshot has enums only; proto-diff compares enums only"
fi
# objs.txt holds every heap object (complete enums); pp.txt only the referenced ones.
SRC=$WORK/out/objs.txt
[ -s "$SRC" ] || SRC=$WORK/out/pp.txt
python3 "$HERE/enums.py" "$SRC" > "$OUT/enums.txt"
python3 "$HERE/enums.py" --protobuf "$SRC" > "$OUT/pb_enums.txt"

# Inputs of the delta report: UI strings, screen routes (AppPageName enum), hosts, paths, BLE UUIDs.
I18N=$WORK/out/asm/even/core/i18n/trans_en_US.dart
if [ -f "$I18N" ]; then
    python3 "$HERE/extract_i18n.py" "$I18N" "$STAGE/app_strings_en.json" > /dev/null
else
    say "no $I18N: the report has no UI strings"
fi
grep '^AppPageName:' "$OUT/enums.txt" | sed 's/^AppPageName: //; s/=[0-9]*//g' | tr -d ' ' | tr ',' '\n' \
    | sort -u > "$STAGE/screen_routes.txt" || true
grep -oE 'https?://[A-Za-z0-9._-]+' "$WORK/out/pp.txt" | sort -u > "$STAGE/hosts.txt" || true
grep -oE '"/[a-zA-Z0-9_/{}.-]{3,60}"' "$WORK/out/pp.txt" | sort -u > "$STAGE/paths.txt" || true
grep -oiE '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}' "$WORK/out/pp.txt" \
    | tr a-f A-F | sort -u > "$STAGE/uuids.txt" || true
for f in screen_routes.txt hosts.txt paths.txt uuids.txt; do
    [ -s "$STAGE/$f" ] || { rm -f "$STAGE/$f"; say "$f came out empty; left out of the snapshot"; }
done

case $pin in 0) pinned="yes (tools/re/VERSIONS)" ;; *) pinned="no: new version, not in tools/re/VERSIONS yet" ;; esac
cat > "$STAGE/SOURCE.txt" << EOF
# How this snapshot was made (written by tools/re/extract_new.sh).
version = $VER
input = $(basename "$INPUT")
input_sha256 = $(sha256sum "$INPUT" | cut -d' ' -f1)
libapp_sha256 = $LIBAPP_SHA
libflutter_sha256 = $LIBFLUTTER_SHA
libapp_pinned = $pinned
blutter_commit = $(git -C "$BLUTTER" rev-parse HEAD)
blutter = $blutter_status
messages = $messages
date = $(date -u +%Y-%m-%d)
EOF

[ -d "$SNAPDIR" ] && say "replacing $SNAPDIR (git shows what changed)"
rm -rf "$SNAPDIR"
mv "$STAGE" "$SNAPDIR"
wc -l "$SNAPDIR"/proto/*.txt >&2
say "snapshot written: $SNAPDIR"
