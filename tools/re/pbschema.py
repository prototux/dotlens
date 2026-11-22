#!/usr/bin/env python3
"""Extract protobuf message schemas from blutter .pb.dart disassembly.

Usage: pbschema.py <file.pb.dart>
Prints one line per message:  MessageName: fid1:field1, fid2:field2 ...
"""
import re
import sys

SKIP = ('mov ', 'add ', 'cmp ', 'b.', 'b ', 'csel', 'cset', 'tst', 'tbz', 'tbnz', 'stp',
        'ldp', 'ldur', 'stur', 'ldr', 'str', 'ret', 'sbfx', 'ubfx', 'blr', 'neg', 'and ',
        'orr ', 'madd ', 'sub ', 'lsr ', 'lsl ', 'fmov', 'fadd', 'fcmp', 'cbnz', 'cbz')


def functions(lines):
    """Yield (name, body_lines) for methods indented by 2 spaces."""
    cur = None
    body = []
    for l in lines:
        if re.match(r'^  (static |get |set )?[\w_<>.:%* ]+\(.*\) ', l) or \
           re.match(r'^  (static |get |set )?[\w_<>.:%* ]+\(', l):
            if cur is not None:
                yield cur, body
            cur = l.strip()
            body = []
            continue
        if l == '  }' and cur is not None:
            yield cur, body
            cur = None
            body = []
            continue
        if cur is not None:
            body.append(l)


def parse(body):
    """From a BuilderInfo body, return (msgName, [(num, name)])"""
    items = []
    msg = None
    num = None
    for l in body:
        a = re.match(r'^    // 0x[0-9a-f]{2,}: (.*)$', l)
        if a:
            ann = a.group(1).strip()
            if ann.startswith(SKIP) or ann.startswith(('EnterFrame', 'AllocStack',
                                                       'SetupParameters', 'CheckStackOverflow',
                                                       'LeaveFrame')):
                continue
            m = re.match(r'^r2 = "(.*)"$', ann)
            if m:
                msg = m.group(1)
                continue
            m = re.match(r'^r\d+ = (-?\d+)$', ann)
            if m:
                num = int(m.group(1))
                continue
            continue
        r = re.match(r'^    //     0x[0-9a-f]{2,}: .*\[pp\+0x[0-9a-f]+\] (".*")$', l)
        if r:
            name = r.group(1).strip('"')
            if num is not None and msg and name != msg:
                items.append((num, name))
                num = None
            continue
    return msg, items


def main(path):
    lines = open(path, errors='replace').read().splitlines()
    out = []
    for name, body in functions(lines):
        if not name.startswith('static BuilderInfo _i()'):
            continue
        msg, items = parse(body)
        if msg and items:
            out.append((msg, items))
    for msg, items in out:
        print(f"{msg}: " + ", ".join(f"{n}={i}" for i, n in items))


if __name__ == '__main__':
    main(sys.argv[1])
