#!/usr/bin/env python3
"""Extract the official app's i18n map (key -> English string) from blutter asm.

Usage: extract_i18n.py <trans_en_US.dart> [out.json]
"""
import json
import re
import sys

POOL = re.compile(r'^    //     0x[0-9a-f]{2,}: \S+.*\[pp\+0x[0-9a-f]+\] "(.*)"$')


def main(path, out):
    lines = open(path, errors='replace').read().splitlines()
    start = None
    for i, l in enumerate(lines):
        if 'en_US()' in l:
            start = i
            break
    end = len(lines)
    for j in range(start + 1, len(lines)):
        if lines[j].startswith('  }'):
            end = j
            break
    strs = []
    for l in lines[start:end]:
        m = POOL.match(l)
        if m:
            strs.append(m.group(1))
    # pairs
    pairs = {}
    for i in range(0, len(strs) - 1, 2):
        k, v = strs[i], strs[i + 1]
        pairs[k] = v
    json.dump(pairs, open(out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(f"{len(pairs)} strings -> {out}")
    for k in list(pairs)[:15]:
        print(f"  {k} = {pairs[k][:60]}")


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else '/tmp/i18n_en.json')
