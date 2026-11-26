# proto-sync: following a new Even app release

`dotlens proto-sync` takes a new release of the official Even Realities app, pulls the protocol schema out of it and
tells you what changed against `proto/g2`, in plain words, with a suggested patch. **It never changes
`proto/g2` itself**: a human reads the report, reviews the patch and applies it.

PLAN §2.3 (schema-driven protocol), P8 exit H8. Tools: `tools/re/`. Tests: `tools/re/test_proto_sync.py`,
`tools/cli/src/test/.../protosync/`.

## Quick start

```bash
# from anywhere inside the checkout; paths may be relative to where you are
dotlens proto-sync ~/Downloads/Even+Realities_2.5.0_APKPure.xapk --check   # requirements + libapp.so hash only
dotlens proto-sync ~/Downloads/Even+Realities_2.5.0_APKPure.xapk           # the whole run (several minutes)
dotlens proto-sync tools/re/snapshots/2.4.1                                # report only, on an existing snapshot
```

Without the `dotlens` binary, the same two steps by hand:

```bash
tools/re/extract_new.sh 2.5.0 ~/Downloads/Even+Realities_2.5.0_APKPure.xapk
tools/re/delta_report.py tools/re/snapshots/2.5.0
```

Through Gradle, pass absolute paths: `./gradlew :tools:cli:run` runs in `tools/cli/`, so relative paths would
start there (and run it under a memory cap on a small machine, like every Gradle task).

Options: `--version X.Y.Z` (needed for a plain `.apk`; an xapk's `manifest.json` gives it), `--work <dir>` (blutter
work directory, default `<workdir>/re-<version>`, where `<workdir>` is `$RE_WORKDIR`, default `~/re-work`; must be on disk, not tmpfs), `--previous <snapshot>|none`
(what the app changes are compared with; default: the highest older snapshot), `--repo <dir>`, `--check`.

Exit status: **0** proto/g2 matches the app, **1** it differs (report and patch written), **2** bad arguments, a
missing requirement or a failed step (the message says which).

## Requirements

| Needed | Why | Where it is looked for |
|---|---|---|
| `bash`, `unzip`, `sha256sum`, `git`, `df`, `python3` (3.11 or later: `tomllib`) | the scripts | `PATH` |
| blutter checkout at the commit pinned in `tools/re/VERSIONS` | Dart AOT disassembler | `$BLUTTER`, default `<workdir>/blutter` |
| a Python with `pyelftools` and `requests` | blutter's own script | `$BLUTTER_PY`, default `<workdir>/blutter-venv/bin/python3` |
| a memory cap (recommended) | blutter needs several GB | `$HEAVY`, an optional job-queue script run as `MEM=5 $HEAVY timeout 3600 ...`, if it exists; else `systemd-run --user --scope -p MemoryMax=$MEM_MAX -p MemorySwapMax=0` (default `5G`); else blutter runs uncapped |
| 2 GB free in the work directory | blutter writes about 450-600 MB | `--work` |

No Python package beyond the standard library is used by the proto-sync tools. `extract_new.sh` checks all of
this first and lists every missing item at once. A new Dart SDK version in the app makes blutter build a new
disassembler first (slow; needs cmake, ninja and a C++ compiler): see blutter's README.

## What happens

1. **Extract** (`extract_new.sh`): `libapp.so` and `libflutter.so` from the xapk's `config.arm64_v8a.apk` split, or
   from an apk that carries `lib/arm64-v8a/` itself.
2. **Verify** the `libapp.so` SHA-256 against `tools/re/VERSIONS` (`APP_<version>_LIBAPP_SHA256`):
   - matches the pin: go on;
   - differs from the pin, or is the pin of another version: **stop** (wrong file, wrong `--version`, or a modified
     APK);
   - no pin for this version yet: go on, record "not pinned" in `SOURCE.txt`, and print the two `VERSIONS` lines to
     add once you have checked where the APK came from.
3. **blutter** through the memory cap. Its known SIGSEGV (see `VERSIONS`) is fine: what it wrote before is used.
4. **Snapshot** `tools/re/snapshots/<version>/`, built in `.staging-<version>` and moved in place only when complete:
   `proto/messages.txt` (pbschema.py: names, numbers, types), `proto/pbenums.txt` (which enums the G2 files define,
   with value counts), `proto/enums.txt` / `proto/pb_enums.txt` (enum values from `objs.txt`), `app_strings_en.json`,
   `screen_routes.txt`, `hosts.txt`, `paths.txt`, `uuids.txt`, and `SOURCE.txt` (input, hashes, blutter commit and
   outcome, snapshot level, date). The blutter output and the unpacked libraries are deleted, also on failure
   (`KEEP_WORK=1` keeps them for debugging).
5. **Report** (`delta_report.py`): `DELTA.md` and, when proto/g2 differs, `proto-g2.patch` in the snapshot
   directory.

Only the schema files are committed (`proto/*.txt`, `uuids.txt`, `SOURCE.txt`). The raw extraction output
(`app_strings_en.json`, `screen_routes.txt`, `hosts.txt`, `paths.txt`) and the reports (`DELTA.md`,
`proto-g2.patch`) are written locally for review and ignored by git (D60): they are the official app's own
strings and internal endpoints, not facts the protocol code needs. The report's string, route, path and host
sections compare against the previous snapshot only when its local copies are still there.

### Snapshot levels

blutter decides how much survives; the report always says which level it got.

| Level | When | Compared |
|---|---|---|
| typed | the `.pb.dart` files were disassembled | message and field names, numbers, types, oneofs; enums |
| typed, some fields untyped | pbschema could not decode a field's type (new helper or `PbFieldType` bit) | as above; those fields by name and number only (stderr names them) |
| pool-only | an old `name=num` snapshot (2.3.2) | names and numbers; "types unavailable" |
| enums-only | blutter crashed before `even_connect` (no `.pb.dart`) | enums only; "messages unavailable" |

## Reading DELTA.md

- **Protocol (against proto/g2)**: new and removed messages, new / removed / renamed / retyped fields, new enums,
  new or renumbered enum values, enum value counts that disagree with the app (pbenums.txt). "Acknowledged" lists
  what proto/g2 keeps on purpose (below).
- **Service ids and manifest**: new SID values (a new glasses app), SIDs without a `[[service]]` in
  `proto/g2/manifest.toml`, top-level `*DataPackage` / `*_main_msg_ctx` messages no service uses, manifest
  packages gone from the app.
- **UI strings**: added / removed / reworded English strings, grouped by key prefix (new features usually show here
  first).
- **Screen routes, API paths, BLE UUIDs**: added and removed since the previous snapshot.
- **Server hosts**: changes, and the Even-cloud blocklist check against `core/net/.../EvenCloud.kt`: hosts that look
  like Even's but are not blocked (fix `EvenCloud` first: that is a privacy leak), Even hosts not listed in
  `EvenCloud.knownHosts` (add them so EgressTest names each), third-party and local hosts for information.

## Reviewing and applying the patch

The patch follows the conventions already in proto/g2: new things at the end of their message / oneof / enum with
`// added in <ver>` (enum values in numeric order); new messages and enums appended to the `.proto` named after
their Dart file (a new file when none exists, with its `import`s); changes annotated `// type per <ver> BuilderInfo,
was …`, `// name per <ver>, was …`, `// renumbered in <ver>, was …`.

Removals are **not** deleted: older glasses firmware may still send them. The field or message is marked
`// not in <ver>`, and proto-diff then reports it as *acknowledged* for that version and later, not as a
difference. (That is why 2.4.1 diffs empty although `TelepromptScrollSync.mode` is still in proto/g2.)

What the tool cannot decide becomes a `// TODO(proto-sync)` comment: a field without a type, a map or group field,
a type no `.proto` defines, a field of a oneof proto/g2 does not have. DELTA.md also lists import cycles the patch
would create (protoc refuses them) and value counts to check by hand.

```bash
less tools/re/snapshots/2.5.0/proto-g2.patch
git apply --check tools/re/snapshots/2.5.0/proto-g2.patch && git apply tools/re/snapshots/2.5.0/proto-g2.patch
# a new service: its [[service]] in proto/g2/manifest.toml, the row in device/g2 ServiceTable.kt,
# and manifest.toml's snapshot = "2.5.0"
./gradlew :device:g2:jvmTest --tests '*ManifestConsistency*'                                 # Wire + manifest
tools/re/proto-diff.py tools/re/snapshots/2.5.0 proto/g2 --enums                              # "no differences"
```

Check by hand what the tool does not know: proto3 enum value names are scoped to the package (two enums with a
`NONE` value collide), the first value of a new enum must be 0, and a renumbered value may clash with another one.

## Pinning a new version

After a run on an unpinned version, `extract_new.sh` printed:

```
APP_2_5_0_LIBAPP_SHA256 = …
APP_2_5_0_LIBFLUTTER_SHA256 = …
```

Add them to `tools/re/VERSIONS` once you trust the APK's origin. `extract_signing.sh` (firmware signing key, docs/
FIRMWARE-API.md §7) refuses any `libapp.so` that is not pinned, so pin first if you need it for that version. Note
that the hash proves which `libapp.so` you have, not that a blutter output directory was made from it: pass the
same file you gave blutter.

## Tests

```bash
python3 -m unittest tools/re/test_proto_sync.py tools/re/test_re_tools.py      # no blutter, under a second
./gradlew :tools:cli:test --tests '*ProtoSync*'
```

`test_proto_sync.py` covers H8 (2.4.1 vs proto/g2 is empty; a doctored snapshot with an added field is detected,
and its patch makes the diff empty again), every change kind round-tripping through the patch, the snapshot levels,
the report sections, and `extract_new.sh` / `extract_signing.sh` end to end against a fake blutter (hash
mismatch, wrong version label, unpinned version, `--check`, the preflight list, cleanup). pytest is not installed
on this machine; the classes are plain `unittest` and pytest collects them too.

Not covered by tests: a real blutter run on a new release, and compiling the patched protos (Wire runs in the
Gradle build).
