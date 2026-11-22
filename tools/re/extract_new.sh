#!/bin/bash
# Run once blutter-out-2.4.1 exists. Produces re-2.4.1/ mirroring docs/re layout.
set -e
BASE=<scratch>
NEW=$BASE/blutter-out-2.4.1
OUT=$BASE/re-2.4.1
TOOLS=evenapp-v1/evenapp/tools
mkdir -p "$OUT/proto"

# 1. protobuf messages: run pbschema.py over every .pb.dart file, merge
: > "$OUT/proto/messages.txt"
find "$NEW/asm" -iname "*.pb.dart" | sort | while read -r f; do
    python3 "$TOOLS/pbschema.py" "$f" >> "$OUT/proto/messages.txt"
done

# 2. enums from pp.txt
python3 "$TOOLS/enums.py" "$NEW/pp.txt" > "$OUT/proto/enums.txt"

# 3. i18n strings
python3 "$TOOLS/extract_i18n.py" "$NEW/asm/even/core/i18n/trans_en_US.dart" "$OUT/app_strings_en.json"

# 4. screen routes
grep -oP '(?<=r2 = ")[a-zA-Z0-9_]+(?=")' "$NEW/asm/even/core/route/app_pages.dart" | sort -u > "$OUT/screen_routes.txt"

# 5. hosts / paths / ble uuids for delta section 2 & 6
grep -oE 'https?://[A-Za-z0-9._-]+(/[A-Za-z0-9._%/{}-]*)?' "$NEW/pp.txt" | sed -E 's#(https?://[^/]+).*#\1#' | sort -u > "$BASE/new_hosts_all.txt"
grep -oE '"/[a-zA-Z0-9_/{}.-]{3,60}"' "$NEW/pp.txt" | sort -u > "$BASE/new_paths_all.txt"
grep -n "00002760-08C2\|6E400001-B5A3\|BAE80001-4F05\|BAE80\|-08C2-11E1-9073-0E8AC72E" "$NEW/pp.txt" > "$BASE/new_ble_uuids.txt"

echo "DONE"
wc -l "$OUT/proto/messages.txt" "$OUT/proto/enums.txt" "$OUT/screen_routes.txt"
