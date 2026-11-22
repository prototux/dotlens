#!/usr/bin/env python3
"""Tests for pbschema.py and proto-diff.py. Run: python3 -m unittest tools/re/test_re_tools.py"""
import importlib.util
import tempfile
import textwrap
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


pbschema = load('pbschema', 'pbschema.py')
proto_diff = load('proto_diff', 'proto-diff.py')


def ann(*lines):
    """blutter annotation lines (the only ones pbschema reads)."""
    return [f'    // 0x{0x1000 + i:x}: {line}' for i, line in enumerate(lines)]


# Shape of a real 2.4.1 BuilderInfo body (EvenAIEvent, trimmed): oneof list, enum, message, scalar.
BODY = ann(
    'r2 = "Demo"', 'r0 = BuilderInfo()',
    'r2 = 2', 'r0 = AllocateArray()', 'r16 = 6', 'r1 = <int>', 'r0 = AllocateGrowableArray()',
    'r0 = 2', 'r0 = oo()',
    'r16 = <eErrorCode>', 'r0 = 1', 'r16 = "errorCode"', 'r16 = Instance_eErrorCode', 'r0 = e()',
    'r16 = <Info>', 'r0 = 3', 'r16 = "info"', "r16 = Closure: () => Info from Function 'create': static.",
    'r0 = aOM()',
    'r16 = <double>', 'r0 = 4', 'r16 = "points"', 'r0 = 262', 'r0 = p()',
    'r16 = <int>', 'r0 = 5', 'r16 = "count"', 'r0 = 32768', 'r0 = a()',
    'r2 = 6', 'r3 = "label"', 'r0 = aOS()',
)


class PbSchemaTest(unittest.TestCase):
    def test_decodes_names_numbers_types_and_oneof(self):
        msg, items = pbschema.parse(BODY)
        self.assertEqual('Demo', msg)
        self.assertEqual([(1, 'errorCode', 'eErrorCode'), (3, 'info', 'Info@o0'),
                          (4, 'points', 'repeated:float'), (5, 'count', 'uint32'), (6, 'label', 'string')],
                         items)

    def test_field_type_bits(self):
        self.assertEqual((False, 'uint32'), pbschema.scalar_type(0x8000))
        self.assertEqual((True, 'message'), pbschema.scalar_type(0x200002))
        self.assertEqual((False, 'double'), pbschema.scalar_type(0x80))
        with self.assertRaises(ValueError):
            pbschema.scalar_type(0x3)


class ProtoDiffTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name)
        (self.tmp / 'p').mkdir()
        (self.tmp / 'p' / 'a.proto').write_text(textwrap.dedent('''\
            syntax = "proto3";
            package g2.a;
            message M {
              uint32 x = 1;
              oneof body {
                g2.a.N n = 2;
              }
              bytes gone = 9;
            }
            message N {
            }
            enum E {
              E_ZERO = 0;
            }
            '''))

    def snapshot(self, messages, enums=''):
        d = self.tmp / 's'
        d.mkdir(exist_ok=True)
        (d / 'messages.txt').write_text(messages)
        (d / 'pb_enums.txt').write_text(enums)
        return d

    def run_diff(self, snap):
        msgs, enums, has_types = proto_diff.read_snapshot(snap)
        pmsgs, penums, where = proto_diff.read_proto_dir(self.tmp / 'p')
        return (proto_diff.report_messages(msgs, pmsgs, where, has_types)
                + proto_diff.report_enums(enums, penums))

    def test_typed_snapshot_reports_new_fields_types_and_enum_values(self):
        snap = self.snapshot('# file: a.pb.dart\nM: x=1:float, n=2:N@o0, y=3:string\nN: \nO: z=1:bool\n',
                             'E: E_ZERO=0, E_ONE=1\n')
        lines = self.run_diff(snap)
        self.assertIn('  O: z=1:bool', lines)
        self.assertIn('    ~ x=1: type uint32 -> float', lines)
        self.assertIn('    + y=3 (string)', lines)
        self.assertIn('    - gone=9 (in proto/g2 only)', lines)
        self.assertIn('  E: + E_ONE=1', lines)
        self.assertFalse(any('n=2' in line for line in lines if line.strip().startswith('~')))

    def test_pool_only_snapshot_skips_types(self):
        snap = self.snapshot('M: x=1, n=2, gone=9\nN: \n')
        msgs, _, has_types = proto_diff.read_snapshot(snap)
        self.assertFalse(has_types)
        self.assertEqual([], self.run_diff(snap))

    def test_bad_input_exits_2(self):
        self.assertEqual(2, proto_diff.main([str(self.tmp / 'missing'), str(self.tmp / 'p')]))


if __name__ == '__main__':
    unittest.main()
