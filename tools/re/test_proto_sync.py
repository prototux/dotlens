#!/usr/bin/env python3
"""Tests for the proto-sync pipeline: proto-diff.py, proto_patch.py, delta_report.py, extract_new.sh.

Run: python3 -m unittest tools/re/test_proto_sync.py   (pytest collects these unittest classes too)

The extract_new.sh tests run the real script against a fake blutter (a git repo, a python stand-in that
writes a small blutter output, a pass-through memory runner): no blutter, no large files.
"""
import contextlib
import hashlib
import importlib.util
import io
import os
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
SNAP_241 = HERE / 'snapshots' / '2.4.1'
PROTO_G2 = REPO / 'proto' / 'g2'


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    mod = importlib.util.module_from_spec(spec)
    sys.modules[name] = mod
    spec.loader.exec_module(mod)
    return mod


proto_diff = load('proto_diff', 'proto-diff.py')
proto_patch = load('proto_patch', 'proto_patch.py')
delta_report = load('delta_report', 'delta_report.py')
pbschema = load('pbschema', 'pbschema.py')


def quiet(main, args):
    """Run a tool's main() without printing its report."""
    with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
        return main(args)


class TempDir(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name)

    def doctored(self, version='2.5.0', edit=None, enums_edit=None):
        """A copy of the 2.4.1 snapshot as <tmp>/snapshots/<version>, messages.txt passed through edit()."""
        snap = self.tmp / 'snapshots' / version
        shutil.copytree(SNAP_241, snap, ignore=shutil.ignore_patterns('DELTA.md', '*.patch', 'SOURCE.txt'))
        for name, fn in (('messages.txt', edit), ('pb_enums.txt', enums_edit)):
            if fn:
                p = snap / 'proto' / name
                text = p.read_text()
                new = fn(text)
                self.assertNotEqual(text, new, f'the doctoring of {name} changed nothing')
                p.write_text(new)
        return snap

    def add_sid(self, snap, name='UI_NEWAPP_ID', value=50):
        """Doctor a new service id the way a real snapshot shows it: in pb_enums.txt and the pbenums count."""
        for file, old, new in (('pb_enums.txt', 'SID: ', f'SID: {name}={value}, '),
                               ('pbenums.txt', 'SID: count=37', 'SID: count=38')):
            p = snap / 'proto' / file
            self.assertIn(old, p.read_text())
            p.write_text(p.read_text().replace(old, new))

    def proto_copy(self):
        dst = self.tmp / 'g2'
        shutil.copytree(PROTO_G2, dst)
        return dst

    def apply(self, d, proto):
        """Write the suggested edits into ``proto`` (as git apply would) and return the patch text."""
        files, warnings = proto_patch.plan(d, proto, d.snap.version)
        patch = proto_patch.unified_diff(files, self.tmp)
        for f in files:
            f.path.write_text(f.text())
        return patch, warnings


class Snapshot241Test(TempDir):
    """H8, first half: proto-sync on 2.4.1 yields an empty diff."""

    def test_241_matches_proto_g2(self):
        d = proto_diff.compute(SNAP_241, PROTO_G2)
        self.assertTrue(d.snap.has_types)
        self.assertEqual([], d.messages)
        self.assertEqual([], d.enums)
        self.assertIn(('TelepromptScrollSync', 3), [(c.owner, c.number) for c in d.acknowledged])
        self.assertEqual(0, quiet(proto_diff.main, [str(SNAP_241), str(PROTO_G2), '--enums']))

    def test_241_report_says_no_differences_and_writes_no_patch(self):
        out = self.tmp / 'out'
        out.mkdir()
        (out / 'proto-g2.patch').write_text('stale')
        self.assertEqual(0, quiet(delta_report.main, [str(SNAP_241), '--out', str(out)]))
        report = (out / 'DELTA.md').read_text()
        self.assertIn('**No differences**', report)
        self.assertIn('Previous snapshot: `tools/re/snapshots/2.3.2`', report)
        self.assertFalse((out / 'proto-g2.patch').exists())

    def test_acknowledgement_needs_the_version(self):
        d = proto_diff.compute(SNAP_241, PROTO_G2, version='2.4.0')
        self.assertEqual([('gone-field', 'TelepromptScrollSync', 3)],
                         [(c.kind, c.owner, c.number) for c in d.messages])


class DoctoredSnapshotTest(TempDir):
    """H8, second half: a synthetic added field in a doctored snapshot is detected and patchable."""

    def test_added_field_is_detected(self):
        snap = self.doctored(edit=lambda t: t.replace(
            'TelepromptScrollSync: pageId=1:uint32, lineId=2:uint32',
            'TelepromptScrollSync: pageId=1:uint32, lineId=2:uint32, speed=4:float'))
        d = proto_diff.compute(snap, PROTO_G2)
        self.assertEqual([proto_diff.Change('new-field', 'TelepromptScrollSync', 'speed', 4, new='float')],
                         d.messages)
        self.assertIn('    + speed=4 (float)', proto_diff.text_report(d))
        self.assertEqual(1, quiet(proto_diff.main, [str(snap), str(PROTO_G2)]))

    def test_patch_for_added_field_makes_the_diff_empty(self):
        snap = self.doctored(edit=lambda t: t.replace(
            'TelepromptScrollSync: pageId=1:uint32, lineId=2:uint32',
            'TelepromptScrollSync: pageId=1:uint32, lineId=2:uint32, speed=4:float'))
        proto = self.proto_copy()
        patch, warnings = self.apply(proto_diff.compute(snap, proto), proto)
        self.assertIn('+  float speed = 4;  // added in 2.5.0', patch)
        self.assertIn('--- a/g2/teleprompt.proto', patch)
        self.assertEqual([], warnings)
        self.assertTrue(proto_diff.compute(snap, proto).empty)

    def test_new_message_oneof_member_enum_value_type_and_removal_round_trip(self):
        def edit(t):
            t = t.replace(', globalModeUpdate=18:TelepromptGlobalModeUpdate@o0',
                          ', globalModeUpdate=18:TelepromptGlobalModeUpdate@o0, speedSet=19:TelepromptSpeed@o0')
            t = t.replace('ConversateTagData: tagType=1:ConversateTagType, tagText=2:bytes',
                          'ConversateTagData: tagType=1:ConversateTagType, tagLabel=2:string')
            t = t.replace('ConversateLangSwitchRequest: langKey=1:bytes', 'ConversateLangSwitchRequest: ')
            return t + ('# file: newapp.pb.dart\n'
                        'TelepromptSpeed: value=1:float, unit=2:SpeedUnit\n'
                        'NewAppDataPackage: commandId=1:NewAppCmd, a=2:TelepromptSpeed@o0, b=3:uint32@o0\n')
        snap = self.doctored(edit=edit, enums_edit=lambda t: t + 'SpeedUnit: SLOW=0, FAST=1\nNewAppCmd: NEWAPP_NONE=0\n')
        self.add_sid(snap)
        with open(snap / 'proto' / 'pbenums.txt', 'a') as f:
            f.write('# file: newapp.pbenum.dart\nSpeedUnit: count=2\nNewAppCmd: count=1\n')
        proto = self.proto_copy()
        d = proto_diff.compute(snap, proto)
        kinds = sorted(c.kind for c in d.messages + d.enums)
        self.assertEqual(['gone-field', 'new-enum', 'new-enum', 'new-field', 'new-message', 'new-message',
                          'new-value', 'renamed-field', 'retyped-field'], kinds)
        patch, _ = self.apply(d, proto)
        self.assertIn('+++ b/g2/newapp.proto', patch)
        self.assertIn('--- /dev/null', patch)
        self.assertIn('string tagLabel = 2;  // name per 2.5.0, was tagText; type per 2.5.0 BuilderInfo, was bytes',
                      patch)
        self.assertIn('bytes langKey = 1;  // not in 2.5.0', patch)
        self.assertIn('    g2.newapp.TelepromptSpeed speedSet = 19;  // added in 2.5.0', patch)
        self.assertIn('+import "newapp.proto";', patch)
        after = proto_diff.compute(snap, proto)
        self.assertTrue(after.empty, proto_diff.text_report(after))
        self.assertIn(('ConversateLangSwitchRequest', 1), [(c.owner, c.number) for c in after.acknowledged])
        sid = (proto / 'service_id_def.proto').read_text()
        self.assertLess(sid.index('UI_NEWAPP_ID = 50'), sid.index('= 128;'), 'new SID kept in numeric order')

    def test_pool_only_field_becomes_a_todo_and_stays_reported(self):
        snap = self.doctored(edit=lambda t: t + '# file: teleprompt.pb.dart\nTelepromptOdd: x=1\n')
        proto = self.proto_copy()
        patch, _ = self.apply(proto_diff.compute(snap, proto), proto)
        self.assertIn('// x = 1;  // TODO(proto-sync): added in 2.5.0; type unavailable', patch)
        after = proto_diff.compute(snap, proto)
        self.assertEqual([('new-field', 'TelepromptOdd', 1)], [(c.kind, c.owner, c.number) for c in after.messages])

    def test_report_lists_the_change_service_and_writes_the_patch(self):
        snap = self.doctored(
            edit=lambda t: t.replace('TelepromptScrollSync: pageId=1:uint32, lineId=2:uint32',
                                     'TelepromptScrollSync: pageId=1:uint32, lineId=2:uint32, speed=4:float'))
        self.add_sid(snap)
        self.assertEqual(1, quiet(delta_report.main, [str(snap), '--previous', 'none']))
        report = (snap / 'DELTA.md').read_text()
        self.assertIn('+ speed=4 (float)', report)
        self.assertIn('**New service ids**', report)
        self.assertIn('50 `UI_NEWAPP_ID`', report)
        self.assertIn('git apply --check', report)
        self.assertIn('float speed = 4;', (snap / 'proto-g2.patch').read_text())


class SnapshotLevelsTest(TempDir):
    def test_enums_only_snapshot_compares_enums(self):
        snap = self.doctored()
        self.add_sid(snap)
        (snap / 'proto' / 'messages.txt').unlink()
        d = proto_diff.compute(snap, PROTO_G2, with_enums=False)
        self.assertIsNone(d.snap.messages)
        self.assertEqual([('new-value', 'SID', 'UI_NEWAPP_ID')], [(c.kind, c.owner, c.name) for c in d.enums])
        self.assertTrue(any('enums-only' in line for line in proto_diff.text_report(d)))

    def test_value_count_mismatch_is_reported(self):
        snap = self.doctored()
        p = snap / 'proto' / 'pbenums.txt'
        p.write_text(p.read_text().replace('eErrorCode: count=15', 'eErrorCode: count=16'))
        d = proto_diff.compute(snap, PROTO_G2)
        self.assertEqual([('value-count', 'eErrorCode', 16)], [(c.kind, c.owner, c.number) for c in d.enums])

    def test_lenient_pbschema_keeps_an_undecodable_field(self):
        body = [f'    // 0x{0x1000 + i:x}: {line}' for i, line in enumerate((
            'r2 = "Demo"', 'r0 = BuilderInfo()', 'r16 = <int>', 'r0 = 7', 'r16 = "odd"', 'r0 = 3', 'r0 = a()'))]
        with self.assertRaises(ValueError):
            pbschema.parse(body)
        with contextlib.redirect_stderr(io.StringIO()) as err:
            self.assertEqual(('Demo', [(7, 'odd', None)]), pbschema.parse(body, lenient=True))
        self.assertIn('unknown PbFieldType 0x3', err.getvalue())


class DeltaReportTest(TempDir):
    BLOCK = (['evenrealities.com', 'evenreal.co'], ['even-box.tail1.ts.net'], ['api.evenrealities.com'])

    def test_hosts_flag_unblocked_even_names_and_unlisted_ones(self):
        lines = delta_report.hosts_section(
            ['https://api.evenrealities.com', 'https://cdn.evenreal.co', 'https://evenglasses.io',
             'https://even-box.tail1.ts.net', 'http://192.168.1.2', 'https://pub.dev'],
            ['https://api.evenrealities.com'], self.BLOCK)
        text = '\n'.join(lines)
        self.assertIn("looks like Even's", text)
        self.assertIn('- evenglasses.io', text)
        self.assertIn('not listed in `EvenCloud.knownHosts`', text)
        self.assertIn('- cdn.evenreal.co', text)
        self.assertIn('192.168.1.2', text)
        self.assertNotIn('- even-box.tail1.ts.net', text)

    def test_blocklist_is_read_from_even_cloud_kt(self):
        suffixes, tailnet, known = delta_report.blocklist()
        self.assertIn('evenrealities.com', suffixes)
        self.assertTrue(tailnet)
        self.assertIn('api.evenrealities.com', known)

    def test_previous_snapshot_is_the_highest_older_version(self):
        for v in ('2.3.2', '2.4.10', '2.4.9', '2.5.0'):
            (self.tmp / v).mkdir()
        self.assertEqual('2.4.10', delta_report.previous_snapshot(self.tmp / '2.5.0', '2.5.0').name)
        self.assertIsNone(delta_report.previous_snapshot(self.tmp / '2.3.2', '2.3.2'))

    def test_strings_section_groups_new_keys(self):
        text = '\n'.join(delta_report.strings_section(
            {'kb_title': 'Knowledge Base', 'kb_sync': 'Sync', 'ok': 'OK', 'gone2': 'x'} | {'ok': 'Okay'},
            {'ok': 'OK', 'old_key': 'Old'}))
        self.assertIn('3 added, 1 removed, 1 reworded', text)
        self.assertIn('**kb** (2)', text)
        self.assertIn('`ok`: OK → Okay', text)

    def test_bad_snapshot_exits_2(self):
        self.assertEqual(2, quiet(delta_report.main, [str(self.tmp / 'missing')]))


def have(*commands):
    return all(shutil.which(c) for c in commands)


@unittest.skipUnless(have('bash', 'unzip', 'git', 'sha256sum'), 'needs bash, unzip, git, sha256sum')
class ExtractNewTest(TempDir):
    """extract_new.sh end to end, with a fake blutter."""

    PB_DART = textwrap.dedent('''\
        class Demo extends GeneratedMessage {
          static BuilderInfo _i() {
            // 0x1000: r2 = "Demo"
            // 0x1004: r0 = BuilderInfo()
            // 0x1008: r16 = <int>
            // 0x100c: r0 = 1
            // 0x1010: r16 = "count"
            // 0x1014: r0 = 32768
            // 0x1018: r0 = a()
          }
        }
        ''')
    POOL = 'Obj!DemoKind@1 : {\n  Super!ProtobufEnum : {\n    off_8: int(0x1),\n    off_10: "DEMO_ONE"\n  }\n}\n'

    def setUp(self):
        super().setUp()
        t = self.tmp
        # Fake blutter: a git checkout (its HEAD is the pinned commit) and a "python" that writes an output.
        blutter = t / 'blutter'
        blutter.mkdir()
        git = ['git', '-C', str(blutter), '-c', 'user.name=t', '-c', 'user.email=t@t']
        subprocess.run(git[:3] + ['init', '-q'], check=True)
        (blutter / 'blutter.py').write_text('')
        subprocess.run(git + ['add', '.'], check=True)
        subprocess.run(git + ['commit', '-q', '-m', 'x'], check=True)
        commit = subprocess.run(['git', '-C', str(blutter), 'rev-parse', 'HEAD'], check=True,
                                capture_output=True, text=True).stdout.strip()
        (t / 'pb.dart').write_text(self.PB_DART)
        (t / 'objs.txt').write_text(self.POOL)
        py = t / 'fakepy'
        py.write_text(textwrap.dedent(f'''\
            #!/bin/bash
            [ "$1" = -c ] && exit 0
            out=$3; gen=$out/asm/even_connect/g2/proto/generated
            mkdir -p "$gen"; cp {t}/pb.dart "$gen/demo.pb.dart"; cp {t}/objs.txt "$out/objs.txt"
            printf '%s\\n' '"https://api.evenrealities.com/v1"' > "$out/pp.txt"
            exit 139   # blutter's known SIGSEGV: the partial output is used
            '''))
        heavy = t / 'heavy'
        heavy.write_text('#!/bin/bash\nshift 2\nexec "$@"\n')  # drops "timeout 3600"
        for f in (py, heavy):
            f.chmod(0o755)
        # The app: an xapk with the arm64 split holding the two libraries.
        split = t / 'config.arm64_v8a.apk'
        with zipfile.ZipFile(split, 'w') as z:
            z.writestr('lib/arm64-v8a/libapp.so', b'libapp')
            z.writestr('lib/arm64-v8a/libflutter.so', b'libflutter')
        self.xapk = t / 'app.xapk'
        with zipfile.ZipFile(self.xapk, 'w') as z:
            z.write(split, 'config.arm64_v8a.apk')
            z.writestr('manifest.json', '{"version_name":"9.9.9"}')
        self.versions = t / 'VERSIONS'
        self.pin(hashlib.sha256(b'libapp').hexdigest(), commit)
        self.work = Path(os.path.expanduser('~')) / '.cache' / f'dotlens-proto-sync-test-{os.getpid()}'
        self.addCleanup(shutil.rmtree, self.work, True)
        self.env = dict(os.environ, BLUTTER=str(blutter), BLUTTER_PY=str(py), HEAVY=str(heavy),
                        SNAPSHOTS=str(t / 'snapshots'), RE_VERSIONS=str(self.versions))

    def pin(self, libapp_sha, commit=None):
        """Write the test VERSIONS: the fake blutter commit, and 9.9.9's libapp.so hash unless None."""
        self.commit = commit or self.commit
        self.versions.write_text(f'BLUTTER_COMMIT = {self.commit}\n'
                                 + (f'APP_9_9_9_LIBAPP_SHA256 = {libapp_sha}\n' if libapp_sha else ''))

    def run_extract(self, *args):
        return subprocess.run(['bash', str(HERE / 'extract_new.sh'), *args, str(self.work)], env=self.env,
                              capture_output=True, text=True, timeout=120)

    def test_writes_a_typed_snapshot_and_cleans_up(self):
        r = self.run_extract('9.9.9', str(self.xapk))
        self.assertEqual(0, r.returncode, r.stderr)
        snap = self.tmp / 'snapshots' / '9.9.9'
        self.assertEqual('# file: demo.pb.dart\nDemo: count=1:uint32\n', (snap / 'proto' / 'messages.txt').read_text())
        self.assertIn('DemoKind: DEMO_ONE=1', (snap / 'proto' / 'pb_enums.txt').read_text())
        self.assertEqual('https://api.evenrealities.com\n', (snap / 'hosts.txt').read_text())
        source = (snap / 'SOURCE.txt').read_text()
        self.assertIn('libapp_pinned = yes', source)
        self.assertIn('blutter = failed (exit 139), partial output used', source)
        self.assertIn('messages = typed (1 .pb.dart files)', source)
        self.assertEqual([], sorted(p.name for p in self.work.iterdir() if p.name != 'blutter.log'))
        self.assertFalse((self.tmp / 'snapshots' / '.staging-9.9.9').exists())

    def test_wrong_version_label_stops_before_blutter(self):
        r = self.run_extract('9.9.8', str(self.xapk))
        self.assertEqual(1, r.returncode)
        self.assertIn('this libapp.so is Even app 9.9.9, not 9.9.8', r.stderr)
        self.assertFalse((self.tmp / 'snapshots' / '9.9.8').exists())

    def test_hash_mismatch_writes_nothing(self):
        self.pin('0' * 64)
        r = self.run_extract('9.9.9', str(self.xapk))
        self.assertEqual(1, r.returncode)
        self.assertIn('wrong or modified libapp.so', r.stderr)
        self.assertFalse((self.tmp / 'snapshots' / '9.9.9').exists())

    def test_unpinned_version_is_recorded_with_the_line_to_pin_it(self):
        self.pin(None)
        r = self.run_extract('9.9.9', str(self.xapk))
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertIn(f'APP_9_9_9_LIBAPP_SHA256 = {hashlib.sha256(b"libapp").hexdigest()}', r.stderr)
        self.assertIn('libapp_pinned = no', (self.tmp / 'snapshots' / '9.9.9' / 'SOURCE.txt').read_text())

    def test_check_mode_stops_after_the_hash(self):
        r = self.run_extract('--check', '9.9.9', str(self.xapk))
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertIn('--check passed', r.stderr)
        self.assertFalse((self.tmp / 'snapshots').exists())

    def test_preflight_lists_every_missing_requirement(self):
        self.env['BLUTTER'] = str(self.tmp / 'nowhere')
        r = self.run_extract('2.x', str(self.tmp / 'missing.xapk'))
        self.assertEqual(1, r.returncode)
        for words in ("version '2.x'", 'input not found', 'no blutter checkout'):
            self.assertIn(words, r.stderr)

    def test_extract_signing_refuses_an_unpinned_library(self):
        out = self.tmp / 'out'
        (out / 'asm').mkdir(parents=True)
        lib = self.tmp / 'libapp.so'
        lib.write_bytes(b'not pinned')
        r = subprocess.run(['bash', str(HERE / 'extract_signing.sh'), str(out), str(lib)], env=self.env,
                           capture_output=True, text=True, timeout=60)
        self.assertEqual(1, r.returncode)
        self.assertIn('not a pinned app version', r.stderr)


class PublishedSnapshotFiles(unittest.TestCase):
    """D60: the raw extraction output and the reports stay local; the schema files are committed."""
    LOCAL = ('app_strings_en.json', 'screen_routes.txt', 'hosts.txt', 'paths.txt', 'DELTA.md', 'proto-g2.patch')
    KEPT = ('proto/messages.txt', 'proto/enums.txt', 'proto/pb_enums.txt', 'proto/pbenums.txt', 'uuids.txt',
            'SOURCE.txt')

    def ignored(self, rel):
        r = subprocess.run(['git', '-C', str(HERE), 'check-ignore', '-q', '--no-index', rel],
                           capture_output=True)
        if r.returncode not in (0, 1):
            self.skipTest('not in a git checkout')
        return r.returncode == 0

    def test_raw_output_and_reports_are_ignored_in_every_snapshot(self):
        for version in ('2.4.1', '9.9.9'):
            for name in self.LOCAL:
                self.assertTrue(self.ignored(f'snapshots/{version}/{name}'), f'{version}/{name} must stay local')

    def test_schema_files_are_not_ignored(self):
        for name in self.KEPT:
            self.assertFalse(self.ignored(f'snapshots/2.4.1/{name}'), f'{name} must be committable')


if __name__ == '__main__':
    unittest.main()
