#!/bin/bash
# Build the hardware test kit (D43) and copy it to dist/, named with the version and the git hash:
#   dist/dotlens-<version>-<hash>-debug.apk               the Android debug APK
#   dist/dotlens-desktop-<version>-<hash>-linux-<arch>.tar.gz   the desktop app (Compose distributable)
#   dist/dotlens-cli-<version>-<hash>.tar.gz                  the `dotlens` CLI (dotlens hwcheck, dotlens ask, dotlens sim-*)
#   dist/SHA256SUMS
#
#   scripts/build-test-kit.sh [--apk] [--desktop] [--cli]     (no option: all three)
#
# Every Gradle task runs alone, one after the other, and the Gradle daemons are stopped after each one. A memory
# cap is used when one is available: $HEAVY (a memory-capped job queue script, if you have one), else a
# systemd-run user scope capped at $MEM_MAX (default 5G), else the task runs directly.
# <hash> ends in -dirty when tracked files have uncommitted changes. Never starts an emulator (D37).
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
DIST=$ROOT/dist
# Optional memory-capped queue runner (called as `MEM=5 $HEAVY <command>`); used only if it exists.
HEAVY=${HEAVY:-$(command -v heavy.sh 2>/dev/null || echo "$HOME/.cache/amtest/heavy.sh")}
MEM_MAX=${MEM_MAX:-5G}
APK_OUT=$ROOT/app/android/build/outputs/apk/debug
DESKTOP_OUT=$ROOT/app/desktop/build/compose/binaries/main/app
CLI_OUT=$ROOT/tools/cli/build/install/dotlens

want_apk=0 want_desktop=0 want_cli=0
for arg in "$@"; do
    case $arg in
        --apk) want_apk=1 ;;
        --desktop) want_desktop=1 ;;
        --cli) want_cli=1 ;;
        -h|--help) sed -n '2,12p' "$0"; exit 0 ;;
        *) echo "unknown option: $arg (try --help)" >&2; exit 2 ;;
    esac
done
if [ $((want_apk + want_desktop + want_cli)) -eq 0 ]; then want_apk=1 want_desktop=1 want_cli=1; fi

say() { printf '== %s\n' "$*"; }
die() { printf 'build-test-kit: %s\n' "$*" >&2; exit 1; }

# How Gradle tasks are run: "queue" ($HEAVY), "scope" (systemd-run) or "direct".
runner() {
    if [ -x "$HEAVY" ]; then echo queue
    elif command -v systemd-run >/dev/null && systemd-run --user --scope -q true >/dev/null 2>&1; then echo scope
    else echo direct
    fi
}

# One Gradle task per job; the timeout sits inside the cap (a queue may wait for memory first).
# The daemon is stopped after each task: an idle Gradle daemon (and its Kotlin daemon) holds ~2.5 GB, which
# the next task would otherwise have to share.
gradle_task() {
    say "gradle $* ($RUNNER)"
    local run='./gradlew "$@"; rc=$?; ./gradlew --stop >/dev/null 2>&1; exit $rc'
    case $RUNNER in
        queue) (cd "$ROOT" && MEM=5 "$HEAVY" timeout 3600 sh -c "$run" gradle "$@") ;;
        scope) (cd "$ROOT" && systemd-run --user --scope -q -p MemoryMax="$MEM_MAX" -p MemorySwapMax=0 \
                    timeout 3600 sh -c "$run" gradle "$@") ;;
        *) (cd "$ROOT" && timeout 3600 sh -c "$run" gradle "$@") ;;
    esac
}

stop_daemons() { (cd "$ROOT" && ./gradlew --stop >/dev/null 2>&1) || true; }
trap stop_daemons EXIT

preflight() {
    local free_gb avail_mb
    free_gb=$(df -BG --output=avail "$ROOT" | tail -1 | tr -dc 0-9)
    [ "${free_gb:-0}" -ge 10 ] || die "only ${free_gb} GB free under $ROOT; the build needs up to 10 GB"
    avail_mb=$(( $(awk '/MemAvailable/ {print $2}' /proc/meminfo) / 1024 ))
    say "disk ${free_gb} GB free, memory ${avail_mb} MiB available"
    RUNNER=$(runner)
    case $RUNNER in
        queue) say "memory cap: queue $HEAVY" ;;
        scope) say "memory cap: systemd-run scope, MemoryMax=$MEM_MAX" ;;
        *) say "no memory cap available (no \$HEAVY, no systemd-run user scope): running Gradle directly" ;;
    esac
}

version_name() {
    local meta=$APK_OUT/output-metadata.json v=""
    if [ -f "$meta" ]; then
        v=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["elements"][0]["versionName"])' "$meta" 2>/dev/null || true)
    fi
    [ -n "$v" ] || v=$(sed -n 's/^ *versionName *= *"\(.*\)".*/\1/p' "$ROOT/app/android/build.gradle.kts" | head -1)
    echo "${v:-0.0.0}"
}

git_hash() {
    local h
    h=$(git -C "$ROOT" rev-parse --short=10 HEAD 2>/dev/null) || { echo nogit; return; }
    [ -z "$(git -C "$ROOT" status --porcelain --untracked-files=no 2>/dev/null)" ] || h="$h-dirty"
    echo "$h"
}

preflight
mkdir -p "$DIST"
[ $want_apk -eq 0 ] || gradle_task :app:android:assembleDebug
[ $want_desktop -eq 0 ] || gradle_task :app:desktop:createDistributable
[ $want_cli -eq 0 ] || gradle_task :tools:cli:installDist

VERSION=$(version_name)
HASH=$(git_hash)
made=()

if [ $want_apk -eq 1 ]; then
    apk=$(find "$APK_OUT" -maxdepth 1 -name '*.apk' | head -1)
    [ -n "$apk" ] || die "no APK under $APK_OUT"
    dest=$DIST/dotlens-$VERSION-$HASH-debug.apk
    cp "$apk" "$dest"
    made+=("$dest")
fi

if [ $want_desktop -eq 1 ]; then
    # Compose names the folder after the package name (app/desktop/build.gradle.kts); an older build may have
    # left a folder under another name beside it.
    app_dir=$DESKTOP_OUT/dotlens
    [ -d "$app_dir" ] || die "no desktop distribution at $app_dir"
    dest=$DIST/dotlens-desktop-$VERSION-$HASH-linux-$(uname -m).tar.gz
    tar -C "$(dirname "$app_dir")" -czf "$dest" "$(basename "$app_dir")"
    made+=("$dest")
fi

if [ $want_cli -eq 1 ]; then
    [ -d "$CLI_OUT" ] || die "no CLI under $CLI_OUT"
    dest=$DIST/dotlens-cli-$VERSION-$HASH.tar.gz
    tar -C "$(dirname "$CLI_OUT")" -czf "$dest" dotlens
    made+=("$dest")
fi

write_sums() {
    local files
    shopt -s nullglob
    files=("$DIST"/*.apk "$DIST"/*.tar.gz)
    shopt -u nullglob
    [ ${#files[@]} -eq 0 ] || (cd "$DIST" && sha256sum -- "${files[@]##*/}" > SHA256SUMS)
}
write_sums
say "test kit in $DIST:"
for f in "${made[@]}"; do printf '   %s  (%s)\n' "${f#"$ROOT"/}" "$(du -h "$f" | cut -f1)"; done
say "next: docs/INSTALL.md (install), docs/hw-test.md (checklist)"
