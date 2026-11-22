#!/bin/bash
# Extract the protobuf schema snapshot of an Even app release.
#
#   tools/re/extract_new.sh <version> <app.xapk> [work-dir]
#
# 1. unpacks libapp.so/libflutter.so from the xapk's config.arm64_v8a.apk
# 2. runs blutter (commit pinned in tools/re/VERSIONS) through the machine's memory-capped queue
# 3. writes tools/re/snapshots/<version>/proto/{messages,enums,pb_enums,pbenums}.txt, plus the delta-report
#    inputs app_strings_en.json, screen_routes.txt, hosts.txt, paths.txt, uuids.txt next to proto/
# 4. deletes the blutter output (about 450 MB for 2.4.1)
#
# work-dir must be on disk, not on the tmpfs /tmp: the blutter output would otherwise sit in RAM.
# Then run: tools/re/proto-diff.py tools/re/snapshots/<version> proto/g2 --enums
set -euo pipefail

VER=${1:?version, e.g. 2.4.1}
XAPK=${2:?path to the .xapk}
WORK=${3:-$HOME/re-work/re-$VER}
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=$HERE/snapshots/$VER/proto
BLUTTER=${BLUTTER:-$HOME/re-work/blutter}
PY=${BLUTTER_PY:-$HOME/re-work/blutter-venv/bin/python3}

want=$(sed -n 's/^BLUTTER_COMMIT = //p' "$HERE/VERSIONS")
have=$(git -C "$BLUTTER" rev-parse HEAD)
if [ "$want" != "$have" ]; then
    echo "blutter is at $have, VERSIONS pins $want" >&2
    exit 1
fi

mkdir -p "$WORK/lib" "$OUT"
unzip -o -q "$XAPK" config.arm64_v8a.apk -d "$WORK"
unzip -o -q -j "$WORK/config.arm64_v8a.apk" lib/arm64-v8a/libapp.so lib/arm64-v8a/libflutter.so -d "$WORK/lib"
rm "$WORK/config.arm64_v8a.apk"
sha256sum "$WORK"/lib/*.so

# blutter exits non-zero on the known SIGSEGV (see VERSIONS); what it wrote before that is usable.
(cd "$BLUTTER" && MEM=5 ~/.cache/amtest/heavy.sh timeout 3600 "$PY" blutter.py "$WORK/lib" "$WORK/out") \
    > "$WORK/blutter.log" 2>&1 || echo "blutter failed, see $WORK/blutter.log; continuing with its partial output" >&2

GEN=$WORK/out/asm/even_connect/g2/proto/generated
mapfile -t PB < <(find "$GEN" -name '*.pb.dart' | sort)
mapfile -t PBENUM < <(find "$GEN" -name '*.pbenum.dart' | sort)
if [ "${#PB[@]}" -gt 0 ]; then
    python3 "$HERE/pbschema.py" "${PB[@]}" > "$OUT/messages.txt"
    python3 "$HERE/pbenums.py" "${PBENUM[@]}" > "$OUT/pbenums.txt"
else
    echo "no .pb.dart output: snapshot has no messages; proto-diff runs pool-only on an older messages.txt" >&2
fi
# objs.txt holds every heap object (complete enums); pp.txt only the referenced ones.
SRC=$WORK/out/objs.txt
[ -s "$SRC" ] || SRC=$WORK/out/pp.txt
python3 "$HERE/enums.py" "$SRC" > "$OUT/enums.txt"
python3 "$HERE/enums.py" --protobuf "$SRC" > "$OUT/pb_enums.txt"

# Inputs of the delta report: UI strings, screen routes (AppPageName enum), hosts, paths, BLE UUIDs.
SNAPDIR=$HERE/snapshots/$VER
I18N=$WORK/out/asm/even/core/i18n/trans_en_US.dart
[ -f "$I18N" ] && python3 "$HERE/extract_i18n.py" "$I18N" "$SNAPDIR/app_strings_en.json"
grep '^AppPageName:' "$OUT/enums.txt" | sed 's/^AppPageName: //; s/=[0-9]*//g' | tr -d ' ' | tr ',' '\n' \
    | sort -u > "$SNAPDIR/screen_routes.txt" || true
grep -oE 'https?://[A-Za-z0-9._-]+' "$WORK/out/pp.txt" | sort -u > "$SNAPDIR/hosts.txt" || true
grep -oE '"/[a-zA-Z0-9_/{}.-]{3,60}"' "$WORK/out/pp.txt" | sort -u > "$SNAPDIR/paths.txt" || true
grep -oiE '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}' "$WORK/out/pp.txt" \
    | tr a-f A-F | sort -u > "$SNAPDIR/uuids.txt" || true

rm -rf "$WORK/out" "$WORK/lib"
wc -l "$OUT"/*.txt
