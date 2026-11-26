#!/usr/bin/env python3
"""Find callers of a given Dart symbol in blutter output (who sends which message).

Usage: callers.py <symbol-substring> [--root DIR]
Prints: <file> :: <enclosing method>  -> <target symbol>
"""
import os
import re
import sys

# blutter's asm/ output; override with --root or $BLUTTER_ASM.
ROOT = os.environ.get('BLUTTER_ASM', os.path.join(os.environ.get('RE_WORKDIR', os.path.expanduser('~/re-work')),
                                                  'blutter-out', 'asm'))


def scan(root, pattern):
    rx = re.compile(r'bl\s+#0x[0-9a-f]+\s+;\s*\[([^\]]+)\]\s*([^;]*)' + re.escape(pattern))
    simple = re.compile(r'bl\s+#0x[0-9a-f]+\s+;\s*\[([^\]]+)\]\s*(.*)')
    out = []
    for dirpath, _dirs, files in os.walk(root):
        for fn in files:
            if not fn.endswith('.dart'):
                continue
            path = os.path.join(dirpath, fn)
            cur = None
            with open(path, errors='replace') as fh:
                for line in fh:
                    m = re.match(r'^  (static |get |set |final |late )?[\w_<>.:%*\[\] ]+\(', line)
                    if m:
                        cur = line.strip()
                        continue
                    if re.match(r'^  \}$', line):
                        cur = None
                        continue
                    m = simple.search(line)
                    if not m:
                        continue
                    pkg, sym = m.group(1), m.group(2)
                    if pattern.lower() in sym.lower():
                        out.append(f"{os.path.relpath(path, root)} :: {cur or '<top>'}  ->  {sym}  [{pkg.replace('package:', '')}]")
    return out


if __name__ == '__main__':
    pat = sys.argv[1]
    root = ROOT
    if '--root' in sys.argv:
        root = sys.argv[sys.argv.index('--root') + 1]
    for line in sorted(set(scan(root, pat))):
        print(line)
