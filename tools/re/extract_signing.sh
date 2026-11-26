#!/bin/bash
# Pull the Even request-signing and firmware-API facts out of a blutter output.
#
#   tools/re/extract_signing.sh <blutter-out-dir> [libapp.so]
#
# <blutter-out-dir> is the `-o` directory passed to blutter (see extract_new.sh), holding asm/ and
# objs.txt; [libapp.so] is the library blutter read (default: lib/libapp.so next to <blutter-out-dir>).
# This script does not run blutter; produce the output first, e.g.:
#
#   S=/path/to/work/sig; mkdir -p $S/lib
#   unzip -o -q Even+Realities_2.4.1_APKPure.xapk config.arm64_v8a.apk -d $S
#   unzip -o -q -j $S/config.arm64_v8a.apk lib/arm64-v8a/libapp.so lib/arm64-v8a/libflutter.so -d $S/lib
#   (cd $RE_WORKDIR/blutter && systemd-run --user --scope -p MemoryMax=5G -p MemorySwapMax=0 timeout 3600 \
#       $RE_WORKDIR/blutter-venv/bin/python3 blutter.py $S/lib $OUT) || true   # SIGSEGV after `even` is fine
#   tools/re/extract_signing.sh $OUT $S/lib/libapp.so
#   rm -rf $OUT $S/lib   # ~450 MB, delete after use (disk/memory rules)
#
# Verifies the libapp.so hash against tools/re/VERSIONS before reading the output, and refuses (exit 1)
# when the library is no pinned app version: a key read from an unknown binary is not trusted. Pin a new
# version first (extract_new.sh prints the VERSIONS line). Findings are written up in docs/FIRMWARE-API.md.
set -euo pipefail

OUT=${1:?blutter output dir (has asm/ and objs.txt)}
LIBAPP=${2:-$(dirname "$OUT")/lib/libapp.so}
HERE=$(cd "$(dirname "$0")" && pwd)
ASM=$OUT/asm
# shellcheck source=versions.sh
. "$HERE/versions.sh"

[ -d "$ASM" ] || { echo "no asm/ under $OUT; run blutter first" >&2; exit 1; }
[ -f "$LIBAPP" ] || { echo "cannot verify: no $LIBAPP; pass the libapp.so blutter read as the second argument" >&2; exit 1; }
verify_libapp "$LIBAPP" || { echo "refusing to read $OUT: its libapp.so is not a pinned app version" >&2; exit 1; }

sig=$ASM/even_core/network/protocol/signature_util.dart
auth=$ASM/even/common/api/client/glasses_even_api_authenticator.dart
api=$ASM/even/common/api/api_service.dart
validator=$ASM/even/common/services/ota/ota_firmware_file_validator.dart
model=$ASM/even/common/api/models/device_ota_info.dart

echo "== HMAC key, hash and codec used by calculateSignature =="
grep -oE '"[0-9a-f]{64}"|r[0-9]+ = Instance_(Utf8Encoder|_Sha256|Base64Codec)|r0 = (Hmac|convert|encode|sort|join)\(' "$sig" | sort -u || true

echo "== Firmware endpoints =="
grep -oE '"/v2/g/[a-z_/]*firmware[a-z_/]*"' "$api" | sort -u || true

echo "== DeviceOtaInfo JSON keys =="
grep -oE 'r(16|2) = "[a-zA-Z]+"' "$model" | sed -E 's/.*= //' | sort -u || true

echo "== File-sign validation (md5/sha256, length gates) =="
grep -oE '"\^\[0-9a-f\]\+\$"|Instance__(MD5|Sha256)|"fileSi(ze|gn)Mismatch[^"]*"|#0x(20|40)' "$validator" | sort -u || true

echo "== Signed query parameter names (authenticator) =="
grep -oE '"(authv=2|nonce=|request-id|common|user-agent|token|region|sign|is_ring)"' "$auth" | sort -u || true

echo
echo "Done. Write the algorithm and inputs up in docs/FIRMWARE-API.md."
