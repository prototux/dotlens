#!/usr/bin/env python3
"""Extract protobuf message schemas (names, numbers and types) from blutter .pb.dart disassembly.

Usage: pbschema.py [--no-types] [--lenient] <file.pb.dart>...

Prints a ``# file: <name>.pb.dart`` header per input file, then one line per message (messages without
fields too):

    MessageName: name1=1:uint32, name2=2:repeated:Item, name3=3:EvenAILongPressInfo@o0

Type token grammar: ``[repeated:]TYPE[@oN]``. TYPE is a proto scalar type (uint32, string, bytes, ...)
or the Dart class name of a message or enum (no package: Dart drops it). ``@oN`` marks membership of the
N-th oneof of the message, in declaration order. ``--no-types`` prints the legacy ``name=num`` form. ``--lenient`` keeps going when a field's type cannot be
decoded (a new PbFieldType bit, an unexpected helper): that field is printed without a type (``name=num`` or
``name=num:@oN``) and a warning goes to stderr, so one odd field does not cost the whole snapshot.

How it works: each generated message has a ``static BuilderInfo _i()`` that calls one BuilderInfo helper
per field (``a``, ``aOS``, ``aOB``, ``aOM``, ``aInt64``, ``e``, ``p``, ``pc``, ``pPS``, ``oo``). blutter
annotates every argument load (``rN = 1``, ``rN = "name"``, ``rN = <T>``, ``rN = Closure: ...``), so the
arguments are collected between two helper calls and decoded when the call is reached. The field-type
integer passed to ``a``/``p``/``pc`` is a Dart ``PbFieldType`` bit set (see ``scalar_type``).
"""
import re
import sys

# PbFieldType bits (package:protobuf, field_type.dart). Cross-checked with proto-diff.py against the types
# already in proto/g2: uint32/bytes/string/enum/message fields all agreed; where float and double disagreed
# (dashboard Stock), these bits match evenapp v1 widgets/stocks.py, which was checked on the wire.
REQUIRED, REPEATED, PACKED = 0x1, 0x2, 0x4
TYPE_BITS = {
    0x10: 'bool', 0x20: 'bytes', 0x40: 'string', 0x80: 'double', 0x100: 'float', 0x200: 'enum',
    0x400: 'group', 0x800: 'int32', 0x1000: 'int64', 0x2000: 'sint32', 0x4000: 'sint64',
    0x8000: 'uint32', 0x10000: 'uint64', 0x20000: 'fixed32', 0x40000: 'fixed64',
    0x80000: 'sfixed32', 0x100000: 'sfixed64', 0x200000: 'message', 0x400000: 'map',
}

# Helpers with a fixed type: helper -> (repeated, scalar type or None for "from the type argument").
FIXED = {'aOS': (False, 'string'), 'aOB': (False, 'bool'), 'aInt64': (False, 'int64'),
         'pPS': (True, 'string'), 'aOM': (False, None), 'e': (False, None)}
TYPED = ('a', 'p', 'pc')  # take a PbFieldType integer

ANN = re.compile(r'^    // 0x[0-9a-f]+: (.*)$')
LOAD = re.compile(r'^r\d+ = (.*)$')
CALL = re.compile(r'^r0 = (\w+)\(\)$')
CLOSURE = re.compile(r"^Closure: \(.*?\) => (\w+)\?? from Function '(create|valueOf)'")


def functions(lines):
    """Yield (signature, body_lines) for class members (indented by 2 spaces)."""
    cur, body = None, []
    for line in lines:
        if re.match(r'^  (static |get |set )?[\w_<>.:%* ]+\(', line):
            if cur is not None:
                yield cur, body
            cur, body = line.strip(), []
        elif line == '  }' and cur is not None:
            yield cur, body
            cur, body = None, []
        elif cur is not None:
            body.append(line)


def scalar_type(bits):
    """Decode a PbFieldType integer into (repeated, type name)."""
    base = bits & ~(REQUIRED | REPEATED | PACKED)
    name = TYPE_BITS.get(base)
    if name is None:
        raise ValueError(f'unknown PbFieldType 0x{bits:x}')
    return bool(bits & REPEATED), name


class Args:
    """Arguments loaded since the previous helper call."""

    def __init__(self):
        self.ints, self.strings, self.type_arg, self.closure = [], [], None, None

    def add(self, value):
        if re.fullmatch(r'-?\d+', value):
            self.ints.append(int(value))
        elif value.startswith('"') and value.endswith('"'):
            self.strings.append(value[1:-1])
        elif value.startswith('<') and value.endswith('>'):
            self.type_arg = value[1:-1]
        else:
            m = CLOSURE.match(value)
            if m:
                self.closure = m.groups()


def field(helper, args):
    """Return (num, name, type token) for one helper call, or None when it is not a field helper."""
    if helper not in FIXED and helper not in TYPED or not args.ints or not args.strings:
        return None
    num, name = args.ints[0], args.strings[-1]
    if helper in FIXED:
        repeated, typ = FIXED[helper]
        typ = typ or args.type_arg
    else:
        if len(args.ints) < 2:
            raise ValueError(f'{name}: no PbFieldType for {helper}()')
        repeated, typ = scalar_type(args.ints[1])
        if typ in ('message', 'enum', 'group'):
            # The class comes from the type argument (or the create/valueOf closure).
            typ = args.type_arg or (args.closure[0] if args.closure else None)
    if not typ or typ == 'int':
        raise ValueError(f'{name}: cannot resolve type for {helper}()')
    return num, name, ('repeated:' if repeated else '') + typ


def parse(body, lenient=False):
    """Decode one BuilderInfo _i() body into (message name, [(num, name, type)]).

    With ``lenient``, a field whose type cannot be decoded gets type None instead of raising ValueError.
    """
    msg, items, oneofs = None, [], []
    args = Args()
    for line in body:
        a = ANN.match(line)
        if not a:
            continue
        ann = a.group(1).strip()
        call = CALL.match(ann)
        if call:
            helper = call.group(1)
            if helper == 'BuilderInfo' and msg is None and args.strings:
                msg = args.strings[0]
            elif helper == 'AllocateArray':
                args = Args()  # oneof tag list follows; drop the array length
                continue
            elif helper == 'AllocateGrowableArray':
                continue  # wraps the oneof tag list; its length is loaded next
            elif helper == 'oo':
                # Tags are stored as tagged Smis (value << 1); the last int is the list length.
                oneofs.append({v >> 1 for v in args.ints[:-1]})
            else:
                try:
                    f = field(helper, args)
                except ValueError as err:
                    if not lenient:
                        raise
                    print(f'pbschema: {msg or "?"}: {err}; field kept without a type', file=sys.stderr)
                    f = (args.ints[0], args.strings[-1], None)
                if f:
                    items.append(f)
            args = Args()
            continue
        load = LOAD.match(ann)
        if load:
            args.add(load.group(1).strip())
    tagged = []
    for num, name, typ in items:
        idx = next((i for i, tags in enumerate(oneofs) if num in tags), None)
        tagged.append((num, name, typ if idx is None else f'{typ or ""}@o{idx}'))
    return msg, tagged


def schemas(path, lenient=False):
    lines = open(path, errors='replace').read().splitlines()
    for sig, body in functions(lines):
        if sig.startswith('static BuilderInfo _i()'):
            msg, items = parse(body, lenient)
            if msg:
                yield msg, items


def main(argv):
    with_types = '--no-types' not in argv
    lenient = '--lenient' in argv
    paths = [a for a in argv if a not in ('--no-types', '--lenient')]
    if not paths:
        sys.exit(__doc__)
    for path in paths:
        print(f'# file: {path.rsplit("/", 1)[-1]}')
        for msg, items in schemas(path, lenient):
            fields = (f'{n}={i}:{t}' if with_types and t else f'{n}={i}' for i, n, t in items)
            print(f'{msg}: ' + ', '.join(fields))


if __name__ == '__main__':
    main(sys.argv[1:])
