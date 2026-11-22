#!/usr/bin/env python3
"""Diff an app-version schema snapshot against proto/g2.

Usage: proto-diff.py <snapshot-dir> <proto-dir> [--enums] [--version X.Y.Z]

<snapshot-dir> holds messages.txt (from pbschema.py) and, optionally, pb_enums.txt or enums.txt (from
enums.py; pb_enums.txt is preferred) and pbenums.txt (from pbenums.py: which enums the G2 .pbenum.dart
files define, with their value counts).
It is either a version directory (snapshots/2.4.1) or its proto/ subdirectory.

Three snapshot levels, from best to worst (blutter crashes decide which one a release gets):

- typed: messages.txt carries ``name=num:type``; names, numbers and types are compared.
- pool-only: messages.txt carries ``name=num`` only; the report says "types unavailable" and type checks
  are skipped instead of failing.
- enums-only: no messages.txt (blutter stopped before the .pb.dart files); only enums are compared.

--enums also compares enums that exist in proto/g2 with the snapshot's values: new values and changed
numbers; with pbenums.txt, new G2 enums and enums whose value count differs. Values missing from the
snapshot are not reported, because a snapshot taken from pp.txt alone is partial (AOT only keeps the enum
instances the code still references); objs.txt gives complete ones, and pbenums.txt's counts catch the rest.

Acknowledged differences: a field or message of proto/g2 whose comment says ``not in X.Y.Z`` is kept on
purpose (older firmware still uses it). It is not reported as a difference for snapshots of version X.Y.Z
or later; the version comes from --version, the snapshot's SOURCE.txt or its directory name.

Exit status: 0 no differences, 1 differences found, 2 bad input.
"""
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

PROTO_MSG = re.compile(r'^\s*message\s+(\w+)\s*\{')
PROTO_ENUM = re.compile(r'^\s*enum\s+(\w+)\s*\{')
PROTO_FIELD = re.compile(r'^\s*(repeated\s+|optional\s+)?([\w.]+)\s+(\w+)\s*=\s*(\d+)\s*[;\[]')
PROTO_VALUE = re.compile(r'^\s*(\w+)\s*=\s*(-?\d+)\s*[;\[]')
NOT_IN = re.compile(r'\bnot in (\d+(?:\.\d+)+)')
VERSION = re.compile(r'^\d+(?:\.\d+)+$')


def strip_comment(line):
    return line.split('//', 1)[0]


def version_key(version):
    """'2.4.10' -> (2, 4, 10), so versions sort numerically."""
    return tuple(int(p) for p in version.split('.'))


def read_proto_dir(path, acks=None):
    """Return ({message: {num: (name, type)}}, {enum: {name: value}}, {message: file}).

    When ``acks`` is a dict, it is filled with the ``not in X.Y.Z`` annotations: (message, num) for a
    field, (message, None) for a whole message, mapped to the version string.
    """
    messages, enums, where = {}, {}, {}
    for f in sorted(Path(path).glob('*.proto')):
        stack = []  # [(kind, name)], one entry per open brace
        for raw in f.read_text().splitlines():
            line = strip_comment(raw)
            ack = NOT_IN.search(raw[len(line):])
            m, e = PROTO_MSG.match(line), PROTO_ENUM.match(line)
            if m:
                stack.append(('message', m.group(1)))
                messages.setdefault(m.group(1), {})
                where[m.group(1)] = f.name
                if ack and acks is not None:
                    acks[(m.group(1), None)] = ack.group(1)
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
                if ack and acks is not None:
                    acks[(owner, int(num))] = ack.group(1)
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


@dataclass
class Snapshot:
    """One app version's schema as extract_new.sh wrote it."""
    messages: dict | None  # {message: {num: (name, type|None)}}; None = enums-only snapshot
    enums: dict  # {enum: {name: value}}
    has_types: bool
    version: str | None
    message_files: dict = field(default_factory=dict)  # {message: 'x.pb.dart'}
    oneofs: dict = field(default_factory=dict)  # {message: {num: oneof index}}
    g2_enums: dict = field(default_factory=dict)  # {enum: (value count or None, 'x.pbenum.dart')}


def proto_base(path):
    """The directory holding messages.txt: the snapshot dir itself or its proto/ subdirectory."""
    base = Path(path)
    return base / 'proto' if (base / 'proto').is_dir() and not (base / 'messages.txt').exists() else base


def snapshot_version(path):
    """Version from SOURCE.txt (written by extract_new.sh) or from the directory name; None if neither."""
    base = Path(path)
    top = base.parent if base.name == 'proto' else base
    source = top / 'SOURCE.txt'
    if source.exists():
        for line in source.read_text().splitlines():
            key, _, value = line.partition('=')
            if key.strip() == 'version' and VERSION.match(value.strip()):
                return value.strip()
    return top.name if VERSION.match(top.name) else None


def _records(path):
    """Yield (current '# file:' name, name, rest) for each 'Name: ...' line."""
    current = None
    for line in path.read_text().splitlines():
        if line.startswith('# file:'):
            current = line.split(':', 1)[1].strip()
        elif line.strip() and not line.startswith('#'):
            name, _, rest = line.partition(':')
            yield current, name.strip(), rest


def read_snapshot_details(path, version=None):
    """Read a snapshot directory; raises OSError when it holds neither messages nor enums."""
    base = proto_base(path)
    snap = Snapshot(None, {}, False, version or snapshot_version(path))
    if (base / 'messages.txt').exists():
        snap.messages = {}
        for file, msg, rest in _records(base / 'messages.txt'):
            items = [s.strip() for s in rest.split(',') if s.strip()]
            fields = parse_pairs(rest)
            snap.has_types |= any(t for _, _, t in fields)
            snap.messages[msg] = {num: (name, typ) for name, num, typ in fields}
            snap.message_files[msg] = file
            oneof = {}
            for item, (_, num, _) in zip(items, fields):
                if (o := re.search(r'@o(\d+)$', item)):
                    oneof[num] = int(o.group(1))
            snap.oneofs[msg] = oneof
    # pb_enums.txt holds protobuf enums only (enums.py --protobuf); enums.txt mixes in Dart app enums.
    enum_file = next((base / n for n in ('pb_enums.txt', 'enums.txt') if (base / n).exists()), None)
    if enum_file:
        for _, name, rest in _records(enum_file):
            snap.enums[name] = {n: v for n, v, _ in parse_pairs(rest)}
    if (base / 'pbenums.txt').exists():
        for file, name, rest in _records(base / 'pbenums.txt'):
            count = rest.strip().removeprefix('count=')
            snap.g2_enums[name] = (int(count) if count.isdigit() else None, file)
    if snap.messages is None and not enum_file:
        raise OSError(f'{base}: no messages.txt and no enums file; not a snapshot')
    return snap


def read_snapshot(path):
    """Return ({message: {num: (name, type|None)}}, {enum: {name: value}}, has_types)."""
    snap = read_snapshot_details(path)
    if snap.messages is None:
        raise OSError(f'{proto_base(path)}/messages.txt: missing (enums-only snapshot)')
    return snap.messages, snap.enums, snap.has_types


@dataclass(frozen=True)
class Change:
    """One difference between a snapshot and proto/g2.

    kind: new-message, gone-message, new-field, gone-field, renamed-field, retyped-field (owner = message);
    new-enum, new-value, renumbered-value, value-count (owner = enum).
    ``old`` is the proto/g2 side, ``new`` the snapshot side (a name, a type, or a number as text).
    """
    kind: str
    owner: str
    name: str = ''
    number: int | None = None
    old: str | None = None
    new: str | None = None


def field_changes(msg, snap, proto, has_types):
    """Changes of one message present on both sides."""
    for num in sorted(set(snap) | set(proto)):
        s, p = snap.get(num), proto.get(num)
        if p is None:
            yield Change('new-field', msg, s[0], num, new=s[1])
        elif s is None:
            yield Change('gone-field', msg, p[0], num, old=p[1])
        else:
            if s[0] != p[0]:
                yield Change('renamed-field', msg, s[0], num, old=p[0], new=s[0])
            if has_types and s[1] and s[1] != p[1]:
                yield Change('retyped-field', msg, s[0], num, old=p[1], new=s[1])


def message_changes(snap, proto, has_types):
    """Every message-level change, new messages first, then removed ones, then changed fields."""
    out = [Change('new-message', m) for m in sorted(set(snap) - set(proto))]
    out += [Change('gone-message', m) for m in sorted(set(proto) - set(snap))]
    for m in sorted(set(snap) & set(proto)):
        out += field_changes(m, snap[m], proto[m], has_types)
    return out


def enum_changes(snap, proto, g2_enums=None):
    """Enum changes; ``g2_enums`` ({enum: (count, file)} from pbenums.txt) adds new enums and count checks."""
    out = []
    for e in sorted(set(g2_enums or {}) - set(proto)):
        out.append(Change('new-enum', e))
    for e in sorted(set(snap) & set(proto)):
        for name, value in sorted(snap[e].items(), key=lambda kv: kv[1]):
            if name not in proto[e]:
                out.append(Change('new-value', e, name, value))
            elif proto[e][name] != value:
                out.append(Change('renumbered-value', e, name, value, old=str(proto[e][name]), new=str(value)))
    for e in sorted(set(g2_enums or {}) & set(proto)):
        count = g2_enums[e][0]
        known = len(set(proto[e]) | set(snap.get(e, {})))
        if count is not None and count != known:
            out.append(Change('value-count', e, number=count, old=str(known)))
    return out


def split_acknowledged(changes, acks, version):
    """Split into (reported, acknowledged): removals proto/g2 marks ``not in V`` with V <= version."""
    if not version:
        return list(changes), []
    reported, acked = [], []
    for c in changes:
        key = (c.owner, c.number) if c.kind == 'gone-field' else (c.owner, None) if c.kind == 'gone-message' else None
        since = acks.get(key) if key else None
        (acked if since and version_key(since) <= version_key(version) else reported).append(c)
    return reported, acked


def format_message_changes(changes, snap, where):
    """Text report of message changes (the format the tests and DELTA.md quote)."""
    lines = []
    new = [c.owner for c in changes if c.kind == 'new-message']
    gone = [c.owner for c in changes if c.kind == 'gone-message']
    if new:
        lines.append(f'New messages ({len(new)}):')
        for m in new:
            fields = ', '.join(f'{n}={i}' + (f':{t}' if t else '') for i, (n, t) in sorted(snap[m].items()))
            lines.append(f'  {m}: {fields}')
    if gone:
        lines.append(f'Messages only in proto/g2 ({len(gone)}): ' + ', '.join(gone))
    changed = []
    for m in sorted({c.owner for c in changes if c.kind.endswith('-field')}):
        changed.append(f'{m} ({where[m]}):')
        for c in (c for c in changes if c.owner == m and c.kind.endswith('-field')):
            if c.kind == 'new-field':
                changed.append(f'  + {c.name}={c.number}' + (f' ({c.new})' if c.new else ''))
            elif c.kind == 'gone-field':
                changed.append(f'  - {c.name}={c.number} (in proto/g2 only)')
            elif c.kind == 'renamed-field':
                changed.append(f'  ~ {c.number}: name {c.old} -> {c.new}')
            else:
                changed.append(f'  ~ {c.name}={c.number}: type {c.old} -> {c.new}')
    if changed:
        lines.append('Changed messages:')
        lines.extend('  ' + c for c in changed)
    return lines


def format_enum_changes(changes, snap_enums, g2_enums=None):
    lines = []
    for c in changes:
        if c.kind == 'new-enum':
            values = ', '.join(f'{n}={v}' for n, v in sorted(snap_enums.get(c.owner, {}).items(), key=lambda kv: kv[1]))
            lines.append(f'  {c.owner}: new enum ({g2_enums[c.owner][1]}): {values or "values unavailable"}')
        elif c.kind == 'new-value':
            lines.append(f'  {c.owner}: + {c.name}={c.number}')
        elif c.kind == 'renumbered-value':
            lines.append(f'  {c.owner}: ~ {c.name} {c.old} -> {c.new}')
        elif c.number > int(c.old):
            lines.append(f'  {c.owner}: the app defines {c.number} values, only {c.old} are known '
                         '(the snapshot missed some: find them in objs.txt or the .pbenum.dart file)')
        else:
            lines.append(f'  {c.owner}: the app defines {c.number} values, but proto/g2 and the snapshot hold '
                         f'{c.old} (values removed or renamed: check by hand)')
    return ['Changed enums:'] + lines if lines else []


def report_messages(snap, proto, where, has_types):
    return format_message_changes(message_changes(snap, proto, has_types), snap, where)


def report_enums(snap, proto):
    return format_enum_changes(enum_changes(snap, proto), snap)


@dataclass
class Diff:
    """Everything proto-diff found, for the text report, DELTA.md and the suggested patch."""
    snap: Snapshot
    proto_messages: dict
    proto_enums: dict
    where: dict
    messages: list  # reported message Changes
    enums: list  # reported enum Changes
    acknowledged: list

    @property
    def empty(self):
        return not self.messages and not self.enums


def compute(snapshot_dir, proto_dir, with_enums=True, version=None):
    """Diff a snapshot against proto/g2; raises OSError/ValueError on bad input."""
    snap = read_snapshot_details(snapshot_dir, version)
    acks = {}
    proto_msgs, proto_enums, where = read_proto_dir(proto_dir, acks)
    if not proto_msgs and not proto_enums:
        raise OSError(f'{proto_dir}: no .proto files')
    msg_changes = message_changes(snap.messages, proto_msgs, snap.has_types) if snap.messages is not None else []
    reported, acked = split_acknowledged(msg_changes, acks, snap.version)
    enums = enum_changes(snap.enums, proto_enums, snap.g2_enums) if with_enums or snap.messages is None else []
    return Diff(snap, proto_msgs, proto_enums, where, reported, enums, acked)


def text_report(d):
    """The lines main() prints: a header, the mode, the differences or 'no differences'."""
    snap = d.snap
    count = 'no' if snap.messages is None else len(snap.messages)
    out = [f'snapshot {snap.version or "(version unknown)"}: {count} messages; proto/g2: {len(d.proto_messages)} messages']
    if snap.messages is None:
        out.append('messages unavailable (enums-only snapshot: blutter stopped before the .pb.dart files): '
                   'comparing enums only')
    elif not snap.has_types:
        out.append('types unavailable (pool-only snapshot): comparing names and numbers only')
    if d.acknowledged:
        names = ', '.join(f'{c.owner}.{c.name}={c.number}' if c.number else c.owner for c in d.acknowledged)
        out.append(f'acknowledged (proto/g2 marks them "not in <version>"): {names}')
    lines = format_message_changes(d.messages, snap.messages or {}, d.where)
    lines += format_enum_changes(d.enums, snap.enums, snap.g2_enums)
    return out + (lines or ['no differences'])


def main(argv):
    args, version, with_enums = [], None, False
    it = iter(argv)
    for a in it:
        if a == '--enums':
            with_enums = True
        elif a == '--version':
            version = next(it, None)
        elif a.startswith('--'):
            args = []
            break
        else:
            args.append(a)
    if len(args) != 2 or ('--version' in argv and not version):
        print(__doc__, file=sys.stderr)
        return 2
    try:
        d = compute(args[0], args[1], with_enums, version)
    except (OSError, ValueError) as err:
        print(f'proto-diff: {err}', file=sys.stderr)
        return 2
    print('\n'.join(text_report(d)))
    return 0 if d.empty else 1


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
