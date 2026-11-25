#!/usr/bin/env python3
"""Write the human-readable delta report of an app snapshot and a suggested proto/g2 patch.

Usage: delta_report.py <snapshot-dir> [--proto DIR] [--previous DIR|none] [--version X.Y.Z] [--out DIR]

<snapshot-dir> is a directory written by extract_new.sh (tools/re/snapshots/<version>). Writes into --out
(default: the snapshot directory):

- DELTA.md: protocol differences against proto/g2 (messages, fields, types, enums, service ids, manifest),
  then what changed since the previous snapshot (UI strings, screen routes, server hosts, API paths, BLE
  UUIDs) and how the hosts relate to the Even-cloud blocklist (core/net EvenCloud.kt).
- proto-g2.patch: the suggested proto/g2 edits (proto_patch.py), for ``git apply`` after review. Only
  written when proto/g2 differs; a stale one is removed.

--previous defaults to the highest snapshot version below this one next to it; ``none`` skips that part.
--proto defaults to proto/g2 of this repository.

Exit status: 0 proto/g2 matches the snapshot, 1 it differs (report and patch written), 2 bad input.
"""
import importlib.util
import ipaddress
import json
import re
import sys
import tomllib
from pathlib import Path
from urllib.parse import urlsplit

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
EVEN_CLOUD = REPO / 'core/net/src/commonMain/kotlin/net/prototux/dotlens/core/net/EvenCloud.kt'
LIST_CAP = 300  # longest list printed in full; the rest is counted


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    mod = importlib.util.module_from_spec(spec)
    sys.modules[name] = mod
    spec.loader.exec_module(mod)
    return mod


proto_diff = _load('proto_diff', 'proto-diff.py')
proto_patch = _load('proto_patch', 'proto_patch.py')


# --- inputs


def previous_snapshot(snapshot_dir, version):
    """The sibling snapshot with the highest version below ``version``, or None."""
    if not version:
        return None
    older = [p for p in Path(snapshot_dir).resolve().parent.iterdir()
             if p.is_dir() and proto_diff.VERSION.match(p.name)
             and proto_diff.version_key(p.name) < proto_diff.version_key(version)]
    return max(older, key=lambda p: proto_diff.version_key(p.name), default=None)


def read_lines(path):
    """Non-empty lines of a text file, or None when the file does not exist."""
    p = Path(path)
    return [l.strip() for l in p.read_text().splitlines() if l.strip()] if p.exists() else None


def read_strings(path):
    p = Path(path)
    return json.loads(p.read_text(encoding='utf-8')) if p.exists() else None


def read_source(snapshot_dir):
    """SOURCE.txt (``key = value`` lines from extract_new.sh) as a dict; empty when absent."""
    lines = read_lines(Path(snapshot_dir) / 'SOURCE.txt') or []
    return dict((k.strip(), v.strip()) for k, _, v in (l.partition('=') for l in lines if not l.startswith('#')))


def kotlin_list(source, name):
    """String literals of ``val <name> ... = listOf(...)`` in a Kotlin source, or None when not found."""
    m = re.search(rf'val {name}\b[^=]*=\s*listOf\((.*?)\)', source, re.S)
    return re.findall(r'"([^"]+)"', m.group(1)) if m else None


def blocklist(path=EVEN_CLOUD):
    """(domain suffixes, tailnet hosts, known hosts) of EvenCloud.kt, or None when it cannot be read."""
    try:
        src = Path(path).read_text()
    except OSError:
        return None
    lists = [kotlin_list(src, n) for n in ('domainSuffixes', 'tailnetHosts', 'knownHosts')]
    return None if lists[0] is None else tuple(l or [] for l in lists)


# --- sections


def bullet_list(items, fmt=str):
    items = list(items)
    out = [f'- {fmt(i)}' for i in items[:LIST_CAP]]
    if len(items) > LIST_CAP:
        out.append(f'- ... and {len(items) - LIST_CAP} more')
    return out


def set_delta(title, now, before, what):
    """'### title' with added/removed items of two line lists (None = file missing on that side)."""
    out = [f'### {title}', '']
    if now is None:
        return out + [f'Not in this snapshot (no {what}).', '']
    if before is None:
        return out + [f'{len(now)} in this snapshot; no previous {what} to compare with.', '']
    added, removed = sorted(set(now) - set(before)), sorted(set(before) - set(now))
    if not added and not removed:
        return out + [f'No change ({len(now)}).', '']
    if added:
        out += [f'Added ({len(added)}):'] + bullet_list(added, lambda s: f'`{s}`') + ['']
    if removed:
        out += [f'Removed ({len(removed)}):'] + bullet_list(removed, lambda s: f'`{s}`') + ['']
    return out


def short(text, n=90):
    text = text.replace('\n', ' ').replace('\\n', ' ')
    return text if len(text) <= n else text[:n - 1] + '…'


def strings_section(now, before):
    """UI strings by feature (key prefix): what the app added, removed or reworded."""
    out = ['### UI strings (i18n, English)', '']
    if now is None:
        return out + ['Not in this snapshot (blutter did not reach the i18n file).', '']
    if before is None:
        return out + [f'{len(now)} strings; no previous snapshot to compare with.', '']
    added = [k for k in now if k not in before]
    removed = [k for k in before if k not in now]
    changed = [k for k in now if k in before and now[k] != before[k]]
    if not (added or removed or changed):
        return out + [f'No change ({len(now)} strings).', '']
    out.append(f'{len(added)} added, {len(removed)} removed, {len(changed)} reworded. New features usually show '
               'up here first: look for new screen names and settings.')
    out.append('')
    if added:
        groups = {}
        for k in added:
            groups.setdefault(k.split('_')[0] if '_' in k and ' ' not in k else '(sentence keys)', []).append(k)
        out.append('Added, by key prefix:')
        out.append('')
        shown = 0
        for prefix, keys in sorted(groups.items(), key=lambda kv: (-len(kv[1]), kv[0])):
            out.append(f'- **{prefix}** ({len(keys)})')
            for k in keys:
                if shown < LIST_CAP:
                    out.append(f'  - `{short(k, 60)}`: {short(now[k])}')
                shown += 1
        if shown > LIST_CAP:
            out.append(f'- ... and {shown - LIST_CAP} more in app_strings_en.json')
        out.append('')
    if removed:
        out += ['Removed:'] + bullet_list(removed, lambda k: f'`{short(k, 60)}`: {short(before[k])}') + ['']
    if changed:
        out += ['Reworded:'] + bullet_list(changed, lambda k: f'`{short(k, 60)}`: {short(before[k], 60)} → '
                                                          f'{short(now[k], 60)}') + ['']
    return out


def host_of(url):
    return (urlsplit(url).hostname or url).lower()


def classify_host(host, block):
    """'even' (blocked by the Even-cloud switch), 'own' (IP, .local, .ts.net) or 'third-party'."""
    suffixes, tailnet, _ = block
    if host in tailnet or any(host == s or host.endswith('.' + s) for s in suffixes):
        return 'even'
    try:
        ipaddress.ip_address(host)
        return 'own'
    except ValueError:
        pass
    return 'own' if host.endswith(('.local', '.ts.net', '.lan')) or host == 'localhost' else 'third-party'


def hosts_section(now, before, block):
    """Server hosts: changes since the previous snapshot and the Even-cloud blocklist check."""
    hosts = sorted({host_of(u) for u in now}) if now is not None else None
    old = sorted({host_of(u) for u in before}) if before is not None else None
    out = set_delta('Server hosts', hosts, old, 'hosts.txt')
    if hosts is None:
        return out
    if block is None:
        return out + [f'Blocklist not checked: cannot read {EVEN_CLOUD.relative_to(REPO)}.', '']
    known = set(block[2]) | set(block[1])  # knownHosts is listOf(...) + tailnetHosts in EvenCloud.kt
    leaks = [h for h in hosts if classify_host(h, block) != 'even' and 'even' in h]
    unnamed = [h for h in hosts if classify_host(h, block) == 'even' and h not in known]
    if leaks:
        out += ['**Not blocked by the Even-cloud switch although the name looks like Even\'s** (add the domain to '
                '`EvenCloud.domainSuffixes` or `tailnetHosts` if it is Even\'s):'] + bullet_list(leaks) + ['']
    if unnamed:
        out += ['Blocked by suffix but not listed in `EvenCloud.knownHosts` (add them so EgressTest checks each '
                'one by name):'] + bullet_list(unnamed) + ['']
    for kind, label in (('third-party', 'Third-party hosts (not Even\'s, not blocked)'),
                        ('own', 'Local or own-network hosts (IP literals, .local, .ts.net; not blocked)')):
        group = [h for h in hosts if classify_host(h, block) == kind]
        if group:
            out += [f'{label}, {len(group)}: ' + ', '.join(group), '']
    if not leaks and not unnamed:
        out += ['Every Even host in this snapshot is blocked and listed in `EvenCloud.knownHosts`.', '']
    return out


def services_section(d, manifest_path):
    """Service ids (SID enum) and top-level messages against proto/g2/manifest.toml."""
    out = ['### Service ids and manifest', '']
    sid = d.snap.enums.get('SID')
    try:
        manifest = tomllib.loads(Path(manifest_path).read_text())
    except (OSError, tomllib.TOMLDecodeError) as err:
        return out + [f'Manifest not checked: {err}.', '']
    services = manifest.get('service', [])
    sids = {s.get('sid') for s in services}
    packages = {s.get('data_package') for s in services} - {''}
    if manifest.get('snapshot') and d.snap.version and \
            proto_diff.version_key(d.snap.version) < proto_diff.version_key(manifest['snapshot']):
        out += [f'This app ({d.snap.version}) is older than the one proto/g2 was built from '
                f'({manifest["snapshot"]}): fields "only in proto/g2" are expected.', '']
    if sid is None:
        out.append('No SID enum in this snapshot: service ids not checked.')
    else:
        # 0 (UI_DEFAULT_APP_ID) and 255 (INVALID_SERVICE_ID) are sentinels, never a service.
        missing = sorted((v, n) for n, v in sid.items() if v not in sids and v not in (0, 255))
        new = sorted((v, n) for n, v in sid.items() if n not in d.proto_enums.get('SID', {}))
        if new:
            out += ['**New service ids** (a new glasses app or service):'] + \
                bullet_list(new, lambda vn: f'{vn[0]} `{vn[1]}`') + ['']
        if missing:
            out += ['Service ids without a `[[service]]` entry in manifest.toml (add one, and the matching row in '
                    'device/g2 ServiceTable.kt):'] + bullet_list(missing, lambda vn: f'{vn[0]} `{vn[1]}`') + ['']
        if not new and not missing:
            out.append(f'No change: every one of the {len(sid)} SID values is in proto/g2 and the manifest.')
    if d.snap.messages is not None:
        top = sorted(m for m in d.snap.messages if re.search(r'(DataPackage|Package|_main_msg_ctx)$', m))
        unmapped = [m for m in top if m not in packages]
        gone = sorted(p for p in packages if p not in d.snap.messages)
        if unmapped:
            out += ['', 'Top-level messages no manifest service uses (likely a new service):'] + bullet_list(unmapped)
        if gone:
            out += ['', 'Manifest `data_package`s missing from this app:'] + bullet_list(gone)
    return out + ['']


def protocol_section(d, warnings, patch_name):
    out = ['## Protocol (against proto/g2)', '']
    snap = d.snap
    if snap.messages is None:
        out += ['**Messages unavailable:** blutter stopped before the `.pb.dart` files (enums-only snapshot). '
                'Only enums were compared; messages and fields need a blutter that gets further.', '']
    elif not snap.has_types:
        out += ['**Types unavailable** (pool-only snapshot): names and numbers compared, types not.', '']
    if d.acknowledged:
        out += [f'Acknowledged (proto/g2 marks them "not in <version>"): ' +
                ', '.join(f'`{c.owner}.{c.name}={c.number}`' if c.number else f'`{c.owner}`'
                          for c in d.acknowledged), '']
    lines = proto_diff.format_message_changes(d.messages, snap.messages or {}, d.where)
    lines += proto_diff.format_enum_changes(d.enums, snap.enums, snap.g2_enums)
    if not lines:
        return out + ['**No differences**: proto/g2 matches this app.', '']
    counts = {}
    for c in d.messages + d.enums:
        counts[c.kind] = counts.get(c.kind, 0) + 1
    out += ['Summary: ' + ', '.join(f'{n} {k}' for k, n in sorted(counts.items())), '']
    out += ['```'] + lines + ['```', '']
    out += [f'Suggested patch: `{patch_name}` (review before applying; see "Next steps").', '']
    if warnings:
        out += ['Fix by hand after applying:'] + bullet_list(warnings) + ['']
    return out


def next_steps(snapshot_rel, patch_rel, has_patch):
    steps = ['## Next steps', '']
    if has_patch:
        steps += [
            f'1. Read the patch: `less {patch_rel}`. Lines with `TODO(proto-sync)` need a type or a decision.',
            f'2. Apply it from the repository root: `git apply --check {patch_rel} && git apply {patch_rel}`.',
            '3. New service: add its `[[service]]` to proto/g2/manifest.toml and the row to device/g2 '
            'ServiceTable.kt; set `snapshot` in manifest.toml to this version.',
            '4. Regenerate the Wire code and run the consistency test (through the memory-capped queue): '
            '`MEM=5 ~/.cache/amtest/heavy.sh ./gradlew :device:g2:jvmTest --tests \'*ManifestConsistency*\'`.',
            f'5. Check: `python3 tools/re/proto-diff.py {snapshot_rel} proto/g2 --enums` prints "no differences".',
        ]
    else:
        steps.append('Nothing to merge into proto/g2. Read the app changes above for new features worth supporting.')
    return steps + ['']


def build_report(snapshot_dir, proto_dir, previous, version=None, patch_name='proto-g2.patch'):
    """Return (markdown text, unified patch text or '', Diff)."""
    d = proto_diff.compute(snapshot_dir, proto_dir, True, version)
    files, warnings = proto_patch.plan(d, proto_dir, d.snap.version) if not d.empty else ([], [])
    patch = proto_patch.unified_diff(files, REPO)
    snap_dir, prev = Path(snapshot_dir), Path(previous) if previous else None
    source = read_source(snap_dir)
    rel = lambda p: str(Path(p).resolve().relative_to(REPO)) if Path(p).resolve().is_relative_to(REPO) else str(p)
    out = [f'# Even app {d.snap.version or snap_dir.name}: delta report', '',
           'Written by `dotlens proto-sync` (tools/re/delta_report.py). Review it before changing proto/g2.', '',
           f'- Snapshot: `{rel(snap_dir)}`',
           f'- proto/g2: `{rel(proto_dir)}`',
           f'- Previous snapshot: `{rel(prev)}`' if prev else '- Previous snapshot: none']
    out += [f'- {k}: {v}' for k, v in source.items()]
    out += ['']
    out += protocol_section(d, warnings, patch_name)
    out += ['## App changes', '']
    out += services_section(d, Path(proto_dir) / 'manifest.toml')
    out += strings_section(read_strings(snap_dir / 'app_strings_en.json'),
                           read_strings(prev / 'app_strings_en.json') if prev else None)
    for title, file, what in (('Screen routes', 'screen_routes.txt', 'screen_routes.txt (AppPageName enum)'),
                              ('API paths', 'paths.txt', 'paths.txt'),
                              ('BLE UUIDs', 'uuids.txt', 'uuids.txt')):
        out += set_delta(title, read_lines(snap_dir / file), read_lines(prev / file) if prev else None, what)
    out += hosts_section(read_lines(snap_dir / 'hosts.txt'), read_lines(prev / 'hosts.txt') if prev else None,
                         blocklist())
    out += next_steps(rel(snap_dir), rel(snap_dir / patch_name), bool(patch))
    return '\n'.join(out), patch, d


def main(argv):
    opts, args = {}, []
    it = iter(argv)
    for a in it:
        if a in ('--proto', '--previous', '--version', '--out'):
            opts[a] = next(it, None)
            if opts[a] is None:
                args = []
                break
        elif a.startswith('--'):
            args = []
            break
        else:
            args.append(a)
    if len(args) != 1:
        print(__doc__, file=sys.stderr)
        return 2
    snap = Path(args[0])
    proto = Path(opts.get('--proto') or REPO / 'proto/g2')
    out = Path(opts.get('--out') or snap)
    try:
        version = opts.get('--version') or proto_diff.snapshot_version(snap)
        prev = opts.get('--previous')
        previous = None if prev == 'none' else Path(prev) if prev else previous_snapshot(snap, version)
        report, patch, d = build_report(snap, proto, previous, version)
        out.mkdir(parents=True, exist_ok=True)
        (out / 'DELTA.md').write_text(report + '\n', encoding='utf-8')
        patch_file = out / 'proto-g2.patch'
        if patch:
            patch_file.write_text(patch, encoding='utf-8')
        elif patch_file.exists():
            patch_file.unlink()
    except (OSError, ValueError, json.JSONDecodeError) as err:
        print(f'delta_report: {err}', file=sys.stderr)
        return 2
    print('\n'.join(proto_diff.text_report(d)))
    print(f'report: {out / "DELTA.md"}')
    if patch:
        print(f'suggested patch (review before applying): {patch_file}')
    return 0 if d.empty else 1


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
