#!/usr/bin/env python3
"""List the protobuf enums each blutter .pbenum.dart file defines, with their value counts.

Usage: pbenums.py <file.pbenum.dart>...

Prints ``# file: <name>.pbenum.dart`` per input, then ``EnumName: count=N`` per enum. N is the length of the
``values`` list the generated ``_byValue`` map is built from, so it is the complete number of values even
when enums.py recovers fewer: comparing the two tells whether an enum in enums.txt is complete. N is ``?``
when AOT dropped that list (the app never calls the enum's valueOf).
"""
import re
import sys

CLASS = re.compile(r'^class (\w+) extends ProtobufEnum')
VALUES = re.compile(r"= const \[((?:Instance of '\w+'(?:, )?)*)\]")


def enum_sizes(path):
    """Yield (enum, count); count is None when AOT dropped the values list (valueOf never called)."""
    cur = None
    for line in open(path, errors='replace'):
        m = CLASS.match(line)
        if m:
            if cur:
                yield cur, None
            cur = m.group(1)
            continue
        v = VALUES.search(line)
        if cur and v:
            yield cur, v.group(1).count('Instance of')
            cur = None
    if cur:
        yield cur, None


def main(paths):
    if not paths:
        sys.exit(__doc__)
    for path in paths:
        print(f'# file: {path.rsplit("/", 1)[-1]}')
        for name, count in enum_sizes(path):
            print(f'{name}: count={"?" if count is None else count}')


if __name__ == '__main__':
    main(sys.argv[1:])
