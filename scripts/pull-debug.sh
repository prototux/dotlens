#!/bin/bash
# Pull what a hardware-test failure needs from the phone over adb (a real phone only; never an emulator, D37):
#   - the newest debug bundle (Settings > Console > Export debug bundle saves it to Downloads), or all with --all
#   - the newest link-metrics export, if there is one
#   - phone and app versions (device.txt)
#   - with --logcat: this app's log since the phone's log buffer began (the app must be running)
#   - with --hci:    the Bluetooth HCI snoop log, taken out of an `adb bugreport` (the bug report itself, which
#                    holds much more personal data, is deleted unless --keep-bugreport)
#
#   scripts/pull-debug.sh [-s <serial>] [--all] [--logcat] [--hci] [--keep-bugreport] [--out <dir>]
#
# Files land in hw-reports/raw/<UTC time>/ (git-ignored): they are raw and can hold notification text,
# transcripts and device addresses. Share the scrubbed `ne hwcheck` report or a redacted excerpt instead.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
PKG=net.prototux.nothingeven
DOWNLOADS=/sdcard/Download
serial="" all=0 logcat=0 hci=0 keep_bugreport=0 out=""

while [ $# -gt 0 ]; do
    case $1 in
        -s) serial=${2:?-s needs a serial}; shift ;;
        --all) all=1 ;;
        --logcat) logcat=1 ;;
        --hci) hci=1 ;;
        --keep-bugreport) keep_bugreport=1 ;;
        --out) out=${2:?--out needs a directory}; shift ;;
        -h|--help) sed -n '2,13p' "$0"; exit 0 ;;
        *) echo "unknown option: $1 (try --help)" >&2; exit 2 ;;
    esac
    shift
done

say() { printf '== %s\n' "$*"; }
die() { printf 'pull-debug: %s\n' "$*" >&2; exit 1; }

command -v adb >/dev/null || die "adb not found (Android platform-tools)"

pick_device() {
    local devices
    devices=$(adb devices | awk 'NR > 1 && $2 == "device" {print $1}')
    if [ -z "$serial" ]; then
        [ -n "$devices" ] || die "no phone found: plug it in, enable USB debugging and accept the prompt on the phone"
        [ "$(echo "$devices" | wc -l)" -eq 1 ] || die "several devices; pick one with -s: $(echo $devices)"
        serial=$devices
    fi
    case $serial in emulator-*) die "$serial is an emulator; this kit is for the real phone only (D37)" ;; esac
    if [ "$(adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" = "1" ] || \
       [ "$(adb -s "$serial" shell getprop ro.boot.qemu | tr -d '\r')" = "1" ]; then
        die "$serial is an emulator; this kit is for the real phone only (D37)"
    fi
}

sh_adb() { adb -s "$serial" shell "$@" | tr -d '\r'; }

# Newest first by name: the app's names carry a UTC stamp (nothingeven-debug-20261122T101530Z.zip).
newest() { sh_adb ls -1 "$DOWNLOADS" 2>/dev/null | grep -E "$1" | sort -r; }

pull_downloads() {
    local bundles metrics
    bundles=$(newest '^nothingeven-debug-.*\.zip$' || true)
    if [ -z "$bundles" ]; then
        say "no debug bundle in Downloads. On the phone: Settings > Console > Export debug bundle, then run this again"
    else
        [ $all -eq 1 ] || bundles=$(echo "$bundles" | head -1)
        while IFS= read -r f; do adb -s "$serial" pull "$DOWNLOADS/$f" "$out/" >/dev/null && say "pulled $f"; done <<< "$bundles"
    fi
    metrics=$(newest '^nothingeven-link-metrics-.*\.jsonl$' | head -1 || true)
    [ -z "$metrics" ] || { adb -s "$serial" pull "$DOWNLOADS/$metrics" "$out/" >/dev/null && say "pulled $metrics"; }
}

device_info() {
    {
        echo "pulled_at: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
        echo "model: $(sh_adb getprop ro.product.manufacturer) $(sh_adb getprop ro.product.model)"
        echo "android: $(sh_adb getprop ro.build.version.release) (sdk $(sh_adb getprop ro.build.version.sdk))"
        echo "build: $(sh_adb getprop ro.build.fingerprint)"
        echo "app: $(sh_adb dumpsys package "$PKG" | grep -m1 -o 'versionName=[^ ]*' || echo 'not installed')"
        echo "hci_snoop_mode: $(sh_adb getprop persist.bluetooth.btsnooplogmode)"
    } > "$out/device.txt"
    say "wrote device.txt"
}

pull_logcat() {
    local pid
    pid=$(sh_adb pidof -s "$PKG" || true)
    if [ -z "$pid" ]; then
        say "the app is not running, so its log cannot be picked out; open it and run again with --logcat"
        return
    fi
    adb -s "$serial" logcat -d -v threadtime --pid="$pid" > "$out/logcat.txt"
    say "wrote logcat.txt ($(wc -l < "$out/logcat.txt") lines)"
}

pull_hci() {
    local mode zip
    mode=$(sh_adb getprop persist.bluetooth.btsnooplogmode)
    if [ "$mode" != "full" ]; then
        say "HCI snoop log mode is '${mode:-not set}', not 'full'. On the phone: Developer options >"
        say "  'Enable Bluetooth HCI snoop log' > Enabled, turn Bluetooth off and on, reproduce, then run this again."
        [ -n "$mode" ] && [ "$mode" != "disabled" ] || return
        say "  trying anyway (a filtered log has no payloads)"
    fi
    zip=$out/bugreport.zip
    say "adb bugreport (1-3 minutes; the phone may show a notification)"
    adb -s "$serial" bugreport "$zip" >/dev/null
    python3 - "$zip" "$out/hci" <<'PY'
import os, sys, zipfile
src, dest = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(src) as z:
    logs = [n for n in z.namelist() if "btsnoop_hci.log" in os.path.basename(n) or "btsnooz" in os.path.basename(n)]
    if not logs:
        print("== no btsnoop log in the bug report (snoop log off, or this phone stores it elsewhere)")
    os.makedirs(dest, exist_ok=True)
    for n in logs:
        target = os.path.join(dest, n.replace("/", "_"))
        with z.open(n) as r, open(target, "wb") as w:
            w.write(r.read())
        print(f"== extracted {n} -> hci/{os.path.basename(target)}")
PY
    if [ $keep_bugreport -eq 0 ]; then rm -f "$zip"; say "deleted bugreport.zip (use --keep-bugreport to keep it)"; fi
}

pick_device
out=${out:-$ROOT/hw-reports/raw/$(date -u +%Y%m%dT%H%M%SZ)}
mkdir -p "$out"
chmod 700 "$out"
say "phone $serial -> ${out#"$ROOT"/}"
device_info
pull_downloads
[ $logcat -eq 0 ] || pull_logcat
[ $hci -eq 0 ] || pull_hci
say "done. These files are raw (may hold notification text, transcripts, addresses): do not post them publicly."
