#!/usr/bin/env python3
"""Extract every protobuf enum (enum type -> {NAME: value}) from blutter pp.txt.

Usage: enums.py <pp.txt> [name-filter-substring]
"""
import re
import sys

OBJ = re.compile(r'^\[pp\+0x[0-9a-f]+\] Obj!([A-Za-z0-9_]+)@[0-9a-f]+ : \{$')
INT = re.compile(r'^\s+off_8: int\((.*?)\),?$')
STR = re.compile(r'^\s+off_10: "(.*)"(,?)$')


def parse(path):
    enums = {}
    cur = None
    val = None
    for line in open(path, errors='replace'):
        m = OBJ.match(line)
        if m:
            cur, val = m.group(1), None
            continue
        if cur is None:
            continue
        m = INT.match(line)
        if m:
            try:
                val = int(m.group(1), 0)
            except ValueError:
                cur = None
            continue
        m = STR.match(line)
        if m and val is not None:
            enums.setdefault(cur, {})[m.group(1)] = val
            cur = None
            continue
        if line.startswith('}') or not line.strip():
            cur = None
    return enums


if __name__ == '__main__':
    filt = sys.argv[2].lower() if len(sys.argv) > 2 else None
    out = parse(sys.argv[1])
    for k in sorted(out):
        if filt and filt not in k.lower():
            continue
        print(f"{k}: " + ", ".join(f"{n}={v}" for n, v in sorted(out[k].items(), key=lambda x: x[1])))
