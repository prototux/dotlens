#!/usr/bin/env python3
"""Suggest a patch for proto/g2 from the differences proto-diff.py found. A human reviews it before applying.

Library module, used by delta_report.py. It follows the conventions already in proto/g2:

- new field or enum value: added at the end of its message/oneof/enum, ``// added in <ver>``;
- new message or enum: appended to the .proto named after its .pb.dart/.pbenum.dart file (a new file when
  there is none), preceded by ``// added in <ver>``;
- field type changed: ``// type per <ver> BuilderInfo, was <old>``; renamed: ``// name per <ver>, was <old>``;
  enum value renumbered: ``// renumbered in <ver>, was <old>``;
- field or message gone from the app: **not deleted** (older firmware may still send it) but marked
  ``// not in <ver>``, which proto-diff then counts as acknowledged.

What it cannot decide is written as a ``// TODO(proto-sync)`` comment instead of code: a field without a type
(pool-only snapshot), a map/group field, a type no .proto defines. Enum value counts that disagree are only
reported (DELTA.md), never patched.
"""
import difflib
import re
from dataclasses import dataclass, field
from pathlib import Path

SCALARS = {'double', 'float', 'int32', 'int64', 'uint32', 'uint64', 'sint32', 'sint64', 'fixed32', 'fixed64',
           'sfixed32', 'sfixed64', 'bool', 'string', 'bytes'}
TODO = 'TODO(proto-sync)'
OPEN = re.compile(r'^(\s*)(message|enum|oneof)\s+(\w+)\s*\{')
FIELD = re.compile(r'^(\s*)(repeated\s+|optional\s+)?([\w.]+)\s+(\w+)\s*=\s*(\d+)(.*)$')
VALUE = re.compile(r'^(\s*)(\w+)\s*=\s*(-?\d+)(.*)$')


@dataclass
class Block:
    """A message, enum or oneof: its first and closing line (0-based) and what it holds."""
    kind: str
    name: str
    start: int
    end: int = -1
    oneofs: list = field(default_factory=list)  # oneof Blocks of a message, in declaration order
    fields: dict = field(default_factory=dict)  # message: {num: line}; enum: {value name: line}
    numbers: dict = field(default_factory=dict)  # enum: {value name: number}


class ProtoFile:
    """One .proto file, located line by line, with the edits planned for it."""

    def __init__(self, path, template=None):
        """Read ``path``; with ``template`` the file is new (``original`` is None) and starts as that text."""
        self.path = Path(path)
        self.original = None if template is not None else self.path.read_text()
        self.lines = (template if template is not None else self.original).splitlines()
        self.package = None
        self.imports = set()
        self.header_end = 0  # insert imports after this line index
        self.messages, self.enums = {}, {}
        self.inserts = {}  # {line: [new lines]} inserted before that line (len(lines) = append)
        self.new_imports = []  # emitted at header_end, before any other insert there
        self.replaces = {}  # {line: new text}
        self._locate()

    def _locate(self):
        stack = []
        for i, raw in enumerate(self.lines):
            code = raw.split('//', 1)[0]
            if (m := re.match(r'^\s*package\s+([\w.]+)\s*;', code)):
                self.package, self.header_end = m.group(1), i + 1
            elif (m := re.match(r'^\s*import\s+"([^"]+)"\s*;', code)):
                self.imports.add(m.group(1))
                self.header_end = i + 1
            elif (o := OPEN.match(code)):
                block = Block(o.group(2), o.group(3), i)
                if block.kind == 'message':
                    self.messages[block.name] = block
                elif block.kind == 'enum':
                    self.enums[block.name] = block
                else:
                    next(b for b in reversed(stack) if b.kind == 'message').oneofs.append(block)
                stack.append(block)
            elif stack and stack[-1].kind == 'enum' and (v := VALUE.match(code)):
                stack[-1].fields[v.group(2)] = i
                stack[-1].numbers[v.group(2)] = int(v.group(3))
            elif stack and (f := FIELD.match(code)):
                next(b for b in reversed(stack) if b.kind == 'message').fields[int(f.group(5))] = i
            if '}' in code and stack:
                stack.pop().end = i

    def insert(self, before, lines):
        self.inserts.setdefault(before, []).extend(lines)

    def append(self, lines):
        self.insert(len(self.lines), lines)

    def annotate(self, line, note):
        """Append ``note`` to the line's comment (or start one)."""
        text = self.replaces.get(line, self.lines[line])
        self.replaces[line] = f'{text}; {note}' if '//' in text else f'{text}  // {note}'

    def text(self):
        out = []
        for i, line in enumerate(self.lines + ['']):
            if i == self.header_end:
                out.extend(f'import "{name}";' for name in self.new_imports)
            out.extend(self.inserts.get(i, []))
            if i < len(self.lines):
                out.append(self.replaces.get(i, line))
        return '\n'.join(out) + '\n'

    @property
    def changed(self):
        return self.original is None or self.text() != self.original


def stem(dart_file):
    """'conversate.pb.dart' / 'conversate.pbenum.dart' -> 'conversate'."""
    return re.sub(r'\.(pb|pbenum)\.dart$', '', dart_file or '') or None


class Planner:
    """Turns proto-diff Changes into edits of proto/g2 files."""

    def __init__(self, diff, proto_dir, version):
        self.d, self.dir, self.ver = diff, Path(proto_dir), version or 'this version'
        self.files = {p.name: ProtoFile(p) for p in sorted(self.dir.glob('*.proto'))}
        self.defined = {}  # {message or enum name: file name}, proto/g2 plus what this patch adds
        self.warnings = []  # what the reviewer must fix by hand (DELTA.md lists them)
        for name, f in self.files.items():
            for n in list(f.messages) + list(f.enums):
                self.defined[n] = name
        for c in diff.messages:
            if c.kind == 'new-message':
                self.defined[c.owner] = self.target(diff.snap.message_files.get(c.owner))
        for c in diff.enums:
            if c.kind == 'new-enum':
                self.defined[c.owner] = self.target(diff.snap.g2_enums[c.owner][1])

    def target(self, dart_file):
        return f'{stem(dart_file) or "proto_sync_new"}.proto'

    def file(self, name):
        if name not in self.files:
            s = name.removesuffix('.proto')
            header = [f'// {name}  (Even app {self.ver}: {s}.pb.dart BuilderInfo via tools/re/pbschema.py)',
                      'syntax = "proto3";', f'package g2.{s.lower()};']
            self.files[name] = ProtoFile(self.dir / name, '\n'.join(header) + '\n')
        return self.files[name]

    def type_of(self, token, into):
        """Proto spelling of a snapshot type token for a field in file ``into``, or (None, why)."""
        if not token:
            return None, 'type unavailable (pool-only snapshot)'
        repeated = token.startswith('repeated:')
        base = token.removeprefix('repeated:')
        label = 'repeated ' if repeated else ''
        if base in SCALARS:
            return label + base, None
        if base in ('map', 'group', 'message', 'enum'):
            return None, f'{base} field: type it by hand'
        home = self.defined.get(base)
        if home is None:
            return None, f'type {base} is not defined in proto/g2'
        target = self.file(into)
        if home != into and home not in target.imports:
            target.imports.add(home)
            target.new_imports.append(home)
            if into in self.file(home).imports:
                self.warnings.append(f'{into} and {home} now import each other (protoc refuses import cycles): '
                                     f'move {base} or the message using it')
        return f'{label}{self.file(home).package}.{base}', None

    def field_line(self, indent, name, num, token, into, note):
        typ, why = self.type_of(token, into)
        if typ is None:
            return f'{indent}// {name} = {num};  // {TODO}: {note}; {why}'
        return f'{indent}{typ} {name} = {num};  // {note}'

    def plan(self):
        for c in self.d.messages:
            getattr(self, 'on_' + c.kind.replace('-', '_'))(c)
        for c in self.d.enums:
            if c.kind != 'value-count':
                getattr(self, 'on_' + c.kind.replace('-', '_'))(c)
        return [f for f in self.files.values() if f.changed]

    # --- messages

    def on_new_message(self, c):
        name = self.defined[c.owner]
        fields = self.d.snap.messages[c.owner]
        oneofs = self.d.snap.oneofs.get(c.owner, {})
        lines, done = ['// added in ' + self.ver, f'message {c.owner} {{'], set()
        for num in sorted(fields):
            if num in done:
                continue
            idx = oneofs.get(num)
            if idx is None:
                lines.append(self.field_line('  ', fields[num][0], num, fields[num][1], name, 'added in ' + self.ver))
                continue
            lines.append(f'  oneof {"payload" if idx == 0 else f"payload{idx}"} {{  '
                         f'// oneof per {self.ver} BuilderInfo; its name is not in the binary')
            for n in sorted(k for k, v in oneofs.items() if v == idx):
                lines.append(self.field_line('    ', fields[n][0], n, fields[n][1], name, 'added in ' + self.ver))
                done.add(n)
            lines.append('  }')
        self.file(name).append(lines + ['}'])

    def on_gone_message(self, c):
        f = self.files[self.d.where[c.owner]]
        f.annotate(f.messages[c.owner].start, f'not in {self.ver}')

    def on_new_field(self, c):
        name = self.d.where[c.owner]
        f = self.files[name]
        block = f.messages[c.owner]
        idx = self.d.snap.oneofs.get(c.owner, {}).get(c.number)
        note = 'added in ' + self.ver
        if idx is None:
            f.insert(block.end, [self.field_line('  ', c.name, c.number, c.new, name, note)])
        elif idx < len(block.oneofs):
            f.insert(block.oneofs[idx].end, [self.field_line('    ', c.name, c.number, c.new, name, note)])
        else:
            f.insert(block.end, [f'  // {TODO}: {c.name} = {c.number} is in oneof #{idx} of {self.ver}, which '
                                 f'proto/g2 does not have; type {c.new or "unavailable"}'])

    def on_gone_field(self, c):
        f = self.files[self.d.where[c.owner]]
        f.annotate(f.messages[c.owner].fields[c.number], f'not in {self.ver}')

    def _rewrite_field(self, c, typ=None, name=None, note=''):
        f = self.files[self.d.where[c.owner]]
        line = f.messages[c.owner].fields[c.number]
        code, sep, comment = f.replaces.get(line, f.lines[line]).partition('//')
        m = FIELD.match(code.rstrip())
        indent, label, old_typ, old_name, num, tail = m.groups()
        if typ is None:
            typ = (label or '') + old_typ
        new = f'{indent}{typ} {name or old_name} = {num}{tail}'
        f.replaces[line] = new + (f'  //{comment.rstrip()}' if sep else '')
        f.annotate(line, note)

    def on_renamed_field(self, c):
        self._rewrite_field(c, name=c.new, note=f'name per {self.ver}, was {c.old}')

    def on_retyped_field(self, c):
        name = self.d.where[c.owner]
        typ, why = self.type_of(c.new, name)
        if typ is None:
            f = self.files[name]
            f.annotate(f.messages[c.owner].fields[c.number], f'{TODO}: {self.ver} type is {c.new}; {why}')
            return
        self._rewrite_field(c, typ=typ, note=f'type per {self.ver} BuilderInfo, was {c.old.replace(":", " ")}')

    # --- enums

    def _enum(self, name):
        f = self.files[self.defined[name]]
        return f, f.enums[name]

    def on_new_enum(self, c):
        values = sorted(self.d.snap.enums.get(c.owner, {}).items(), key=lambda kv: kv[1])
        body = [f'  {n} = {v};' for n, v in values] or [f'  // {TODO}: values unavailable in this snapshot']
        self.file(self.defined[c.owner]).append([f'// added in {self.ver}', f'enum {c.owner} {{'] + body + ['}'])

    def on_new_value(self, c):
        f, block = self._enum(c.owner)
        # Keep the enum in numeric order: before the first value with a higher number.
        after = [block.fields[n] for n, v in block.numbers.items() if v > c.number]
        f.insert(min(after, default=block.end), [f'  {c.name} = {c.number};  // added in {self.ver}'])

    def on_renumbered_value(self, c):
        f, block = self._enum(c.owner)
        line = block.fields[c.name]
        code, sep, comment = f.lines[line].partition('//')
        indent, name, _, tail = VALUE.match(code.rstrip()).groups()
        f.replaces[line] = f'{indent}{name} = {c.new}{tail}' + (f'  //{comment.rstrip()}' if sep else '')
        f.annotate(line, f'renumbered in {self.ver}, was {c.old}')


def plan(diff, proto_dir, version):
    """Return (the ProtoFiles the suggested patch changes, warnings for the reviewer)."""
    planner = Planner(diff, proto_dir, version)
    files = planner.plan()
    return files, planner.warnings


def unified_diff(files, root):
    """One patch for ``git apply`` (paths relative to ``root``; new files from /dev/null)."""
    out = []
    for f in files:
        try:
            rel = f.path.resolve().relative_to(Path(root).resolve()).as_posix()
        except ValueError:
            rel = f'{f.path.parent.name}/{f.path.name}'
        old = (f.original or '').splitlines(keepends=True)
        a = f'a/{rel}' if f.original is not None else '/dev/null'
        out.extend(difflib.unified_diff(old, f.text().splitlines(keepends=True), a, f'b/{rel}'))
    return ''.join(out)
