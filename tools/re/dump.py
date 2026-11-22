#!/usr/bin/env python3
"""Dump blutter-disassembled Dart methods as compact pseudo-code.

Usage: dump.py <file.dart> [MethodName] [--all]
Without a method name, dumps every method in the file.
"""
import re
import sys

SKIP = ('mov ', 'add ', 'cmp ', 'b.', 'b ', 'csel', 'cset', 'tst', 'tbz', 'tbnz', 'stp',
        'ldp', 'ldur', 'stur', 'ldr', 'str', 'ret', 'sbfx', 'ubfx', 'blr', 'neg', 'and ',
        'orr ', 'madd ', 'sub ', 'lsr ', 'lsl ', 'fmov', 'fadd', 'fcmp', 'cbnz', 'cbz',
        'EnterFrame', 'AllocStack', 'SetupParameters', 'CheckStackOverflow', 'LeaveFrame',
        'DebugCheckStackOverflow')
NOISE_CALL = ('StackOverflowShared', 'WriteBarrier', 'NullCheckFail', 'VoidStub',
              'ReturnAsyncNotFuture', 'InitLateFinalStaticField', 'InitLateStaticField',
              'NullCastError', 'Allocators', 'String从无')


def methods(lines):
    cur = None
    body = []
    for l in lines:
        if re.match(r'^  (static |get |set |final |late )?[\w_<>.:%*\[\] ]+\(.*', l) and not l.startswith('    '):
            if cur is not None:
                yield cur, body
            cur = l.strip()
            body = []
            continue
        if re.match(r'^  \}$', l) and cur is not None:
            yield cur, body
            cur = None
            body = []
            continue
        if cur is not None:
            body.append(l)
    if cur is not None:
        yield cur, body


def parse(name, body):
    out = []
    cur = None
    for l in body:
        a = re.match(r'^    // 0x[0-9a-f]{2,}: (.*)$', l)
        if a:
            ann = a.group(1).strip()
            cur = None if ann.startswith(SKIP) else ann
            continue
        r = re.match(r'^    //     0x[0-9a-f]{2,}: (.*)$', l)
        if r and ';' in r.group(1):
            bodytxt = r.group(1)
            pool = bodytxt.split(';', 1)[1].strip()
            if 'pp+0x' in pool:
                val = re.sub(r'^\[pp\+0x[0-9a-f]+\] ', '', pool)
                out.append(f"{cur}  ==>  {val}" if cur else f"POOL {val}")
                cur = None
                continue
            if 'THR' in pool or 'HEAP' in pool or pool.startswith('r'):
                if cur:
                    out.append(cur)
                    cur = None
                continue
            if 'dart:core' in pool or 'dart:async' in pool or 'dart:convert' in pool or 'dart:collection' in pool or 'dart:_internal' in pool:
                out.append(f"{cur}  -> {pool.split('] ')[-1]}" if cur else f"-> {pool.split('] ')[-1]}")
            else:
                out.append(f"{cur}  ==> {pool}" if cur else f"==> {pool}")
            cur = None
            continue
        if cur:
            out.append(cur)
            cur = None
    return out


def main():
    path = sys.argv[1]
    filt = sys.argv[2] if len(sys.argv) > 2 and not sys.argv[2].startswith('--') else None
    lines = open(path, errors='replace').read().splitlines()
    for name, body in methods(lines):
        nm = name.replace(' /* No info */', '')
        if filt and not re.search(r'\b' + re.escape(filt) + r'\s*\(', nm):
            continue
        txt = [x for x in parse(name, body) if not any(n in x for n in NOISE_CALL)]
        if not txt:
            continue
        print(f"\n### {nm}")
        print('\n'.join('  ' + x for x in txt))


if __name__ == '__main__':
    main()
