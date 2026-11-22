#!/usr/bin/env python3
"""Diff an app-version schema snapshot against proto/g2.

Usage: proto-diff.py <snapshot-dir> <proto-dir> [--enums]

<snapshot-dir> holds messages.txt (from pbschema.py) and, optionally, pb_enums.txt or enums.txt (from
enums.py; pb_enums.txt is preferred).
It is either a version directory (snapshots/2.4.1) or its proto/ subdirectory.

Compares message names and field numbers, and field types when the snapshot carries them
(``name=num:type``). A snapshot without types (``name=num``, e.g. when blutter crashed before the
.pb.dart files and only the constant pool survived) runs in pool-only mode: the report says
"types unavailable" and type checks are skipped instead of failing.

--enums also compares enums that exist in proto/g2 with the snapshot's values: new values and changed
numbers. Values missing from the snapshot are not reported, because a snapshot taken from pp.txt alone
is partial (AOT only keeps the enum instances the code still references); objs.txt gives complete ones.

Exit status: 0 no differences, 1 differences found, 2 bad input.
"""
import re
import sys
from pathlib import Path

PROTO_MSG = re.compile(r'^\s*message\s+(\w+)\s*\{')
PROTO_ENUM = re.compile(r'^\s*enum\s+(\w+)\s*\{')
PROTO_FIELD = re.compile(r'^\s*(repeated\s+|optional\s+)?([\w.]+)\s+(\w+)\s*=\s*(\d+)\s*[;\[]')
PROTO_VALUE = re.compile(r'^\s*(\w+)\s*=\s*(-?\d+)\s*[;\[]')


def strip_comment(line):
    return line.split('//', 1)[0]


def read_proto_dir(path):
    """Return ({message: {num: (name, type)}}, {enum: {name: value}}, {message: file})."""
    messages, enums, where = {}, {}, {}
    for f in sorted(Path(path).glob('*.proto')):
        stack = []  # [(kind, name)], one entry per open brace
        for raw in f.read_text().splitlines():
            line = strip_comment(raw)
            m, e = PROTO_MSG.match(line), PROTO_ENUM.match(line)
            if m:
                stack.append(('message', m.group(1)))
                messages.setdefault(m.group(1), {})
                where[m.group(1)] = f.name
            elif e:
                stack.append(('enum', e.group(1)))
                enums.setdefault(e.group(1), {})
            elif re.match(r'^\s*oneof\s+\w+\s*\{', line):
                stack.append(('oneof', None))
            elif stack and stack[-1][0] == 'enum' and (v := PROTO_VALUE.match(line)):
                enums[stack[-1][1]][v.group(1)] = int(v.group(2))
            elif stack and (fd := PROTO_FIELD.match(line)):
                owner = next(n for k, n in reversed(stack) if k == 'message')
                label, typ, name, num = fd.groups()
                typ = typ.split('.')[-1]
                if label and label.strip() == 'repeated':
                    typ = 'repeated:' + typ
                messages[owner][int(num)] = (name, typ)
            if '}' in line and stack:
                stack.pop()
    return messages, enums, where


def parse_pairs(text):
    """Split 'a=1:t, b=2' into [(name, value, type or None)]."""
    out = []
    for item in filter(None, (s.strip() for s in text.split(','))):
        name, rest = item.split('=', 1)
        value, _, typ = rest.partition(':')
        out.append((name.strip(), int(value), typ.split('@')[0] or None))
    return out


def read_snapshot(path):
    """Return ({message: {num: (name, type|None)}}, {enum: {name: value}}, has_types)."""
    base = Path(path)
    if not (base / 'messages.txt').exists():
        base = base / 'proto'
    messages, has_types = {}, False
    for line in (base / 'messages.txt').read_text().splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        msg, _, rest = line.partition(':')
        fields = parse_pairs(rest)
        has_types |= any(t for _, _, t in fields)
        messages[msg.strip()] = {num: (name, typ) for name, num, typ in fields}
    enums = {}
    # pb_enums.txt holds protobuf enums only (enums.py --protobuf); enums.txt mixes in Dart app enums.
    enum_file = next((base / n for n in ('pb_enums.txt', 'enums.txt') if (base / n).exists()), None)
    if enum_file:
        for line in enum_file.read_text().splitlines():
            if not line.strip() or line.startswith('#'):
                continue
            name, _, rest = line.partition(':')
            enums[name.strip()] = {n: v for n, v, _ in parse_pairs(rest)}
    return messages, enums, has_types


def diff_fields(snap, proto, has_types):
    """Yield report lines for one message present on both sides."""
    for num in sorted(set(snap) | set(proto)):
        s, p = snap.get(num), proto.get(num)
        if p is None:
            yield f'  + {s[0]}={num}' + (f' ({s[1]})' if s[1] else '')
        elif s is None:
            yield f'  - {p[0]}={num} (in proto/g2 only)'
        elif s[0] != p[0]:
            yield f'  ~ {num}: name {p[0]} -> {s[0]}'
        elif has_types and s[1] and s[1] != p[1]:
            yield f'  ~ {s[0]}={num}: type {p[1]} -> {s[1]}'


def report_messages(snap, proto, where, has_types):
    lines = []
    new = sorted(set(snap) - set(proto))
    gone = sorted(set(proto) - set(snap))
    if new:
        lines.append(f'New messages ({len(new)}):')
        for m in new:
            fields = ', '.join(f'{n}={i}' + (f':{t}' if t else '') for i, (n, t) in sorted(snap[m].items()))
            lines.append(f'  {m}: {fields}')
    if gone:
        lines.append(f'Messages only in proto/g2 ({len(gone)}): ' + ', '.join(gone))
    changed = []
    for m in sorted(set(snap) & set(proto)):
        body = list(diff_fields(snap[m], proto[m], has_types))
        if body:
            changed.append(f'{m} ({where[m]}):')
            changed.extend(body)
    if changed:
        lines.append('Changed messages:')
        lines.extend('  ' + c for c in changed)
    return lines


def report_enums(snap, proto):
    lines = []
    for e in sorted(set(snap) & set(proto)):
        for name, value in sorted(snap[e].items(), key=lambda kv: kv[1]):
            if name not in proto[e]:
                lines.append(f'  {e}: + {name}={value}')
            elif proto[e][name] != value:
                lines.append(f'  {e}: ~ {name} {proto[e][name]} -> {value}')
    return ['Changed enums:'] + lines if lines else []


def main(argv):
    args = [a for a in argv if not a.startswith('--')]
    if len(args) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    try:
        snap_msgs, snap_enums, has_types = read_snapshot(args[0])
        proto_msgs, proto_enums, where = read_proto_dir(args[1])
    except (OSError, ValueError) as err:
        print(f'proto-diff: {err}', file=sys.stderr)
        return 2
    print(f'snapshot: {len(snap_msgs)} messages; proto/g2: {len(proto_msgs)} messages')
    if not has_types:
        print('types unavailable (pool-only snapshot): comparing names and numbers only')
    lines = report_messages(snap_msgs, proto_msgs, where, has_types)
    if '--enums' in argv:
        lines += report_enums(snap_enums, proto_enums)
    print('\n'.join(lines) if lines else 'no differences')
    return 1 if lines else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
