#!/usr/bin/env python3
"""Extract enums (enum type -> {NAME: value}) from blutter pp.txt or objs.txt.

Usage: enums.py [--protobuf] <pp.txt|objs.txt> [name-filter-substring]

pp.txt only holds the enum instances the code still references directly, so its enums are partial.
objs.txt holds every object of the snapshot heap and gives complete enums; prefer it.
--protobuf keeps only protobuf enums (instances of ProtobufEnum). Without it Dart app enums are mixed
in, and a Dart enum sharing a name with a protobuf enum (e.g. TemperatureUnit) merges into it.
"""
import re
import sys

OBJ = re.compile(r'^(?:\[pp\+0x[0-9a-f]+\] )?Obj!([A-Za-z0-9_]+)@[0-9a-f]+ : \{$')
INT = re.compile(r'^\s+off_8: int\((.*?)\),?$')
STR = re.compile(r'^\s+off_10: "(.*)"(,?)$')
PROTOBUF = 'Super!ProtobufEnum'


def parse(path, protobuf_only=False):
    enums = {}
    cur = None
    val = None
    is_pb = False
    for line in open(path, errors='replace'):
        m = OBJ.match(line)
        if m:
            cur, val, is_pb = m.group(1), None, False
            continue
        if cur is None:
            continue
        if PROTOBUF in line:
            is_pb = True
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
            if is_pb or not protobuf_only:
                enums.setdefault(cur, {})[m.group(1)] = val
            cur = None
            continue
        if line.startswith('}') or not line.strip():
            cur = None
    return enums


if __name__ == '__main__':
    args = [a for a in sys.argv[1:] if a != '--protobuf']
    if not args:
        sys.exit(__doc__)
    filt = args[1].lower() if len(args) > 1 else None
    out = parse(args[0], '--protobuf' in sys.argv)
    for k in sorted(out):
        if filt and filt not in k.lower():
            continue
        print(f"{k}: " + ", ".join(f"{n}={v}" for n, v in sorted(out[k].items(), key=lambda x: x[1])))
