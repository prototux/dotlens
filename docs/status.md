# Status

## P0: skeleton (in progress, 2026-11-22)

- Repo, licence, docs, Gradle skeleton with 15 modules, protos copied from v1 (27 files, 211 messages).
- Disk: 30 GB free before the first build.

## P1: link engine, G2 wire, sim, BlueZ (integrated, 2026-11-22)

Tests (JVM, all green): :core:link 54, :core:device 3, :device:g2 72, :core:sim 14, :platform:desktop 28
(171 total, after the review fixes below). `ne sim-demo` (tools/cli) runs the real driver + engine against the sim end to end and exits 0.
Compiled: every module above, :tools:cli, :app:desktop, :app:android (assembleDebug).

Done
- :core:link: sans-IO LinkEngine (write queue + ack gate, heartbeat grid, probe watchdog, rate-limited
  recovery, one guarded state graph); tests for each g2cc fix in scope and v1 regressions.
- :device:g2: AA envelope, reassembly, ring framing, 37 golden vectors; ServiceTable mirrors
  proto/g2/manifest.toml (35 services incl. the 2.4.1 tracepoint, note, dashboard_ext, terminal); init
  sequence, heartbeat/probe/revive plans, G2Host; text, notification, calendar and settings ports.
- :core:sim: two-lens G2 + R1 simulator with faults (wedge, body block, drop, write errors, MTU, Doze).
- :platform:desktop: BlueZ D-Bus GattLink/BleCentral, logind sleep inhibitor (against a fake bus).
- proto/g2 at Even app 2.4.1 with field types and oneofs.

Stubbed
- `openSurface` returns Unsupported; EvenAi, Teleprompter, Firmware and Raw ports return null.
- Dashboard weather, news, stocks and settings shortcuts return Unsupported.
- RingDriver: not written. Ring command protocol not modelled in the sim.
- Sim does not model onboarding (10-20) or sync_info (0d-20) requests (the demo sees them as unmodelled).

Blocked on a user decision
- BlueZ needs a dbus-java transport at runtime (`dbus-java-transport-junixsocket` 5.2.0, MIT + junixsocket
  Apache-2.0; the only one that passes the file descriptor `Inhibit()` returns). Until then
  `BluezCentral.system()` fails on a real machine.
- Sleep inhibitor default: `idle`/`block` now, or `sleep`/`delay` + PrepareForSleep (clean disconnect).
- `FrameOutcome.AckLost` for acks abandoned after a probe (now `Failed(WriteStatus.Failed(null, ...))`).

Unverified on hardware (named constants or KDoc in code)
- Probe/heartbeat kinds, revive step lists, 6 bad ticks x 3 s, 3 s probe timeout, 10 s recovery limit,
  2 s host-stall tolerance.
- Left lens answering auth and time sync; file names and flag byte of the file service; ring registration
  on 0x80 cmd 6 vs 0x91; onboarding wear event; device-info brightness field.
- Brightness/head-up as one oneof member per message (2.4.1 schema), and the order switch-then-value.
- Wire omits zero fields, so v1's explicit zeros are not on the wire (msgId 0 is never allocated, I17).
- Native probe = time sync (I19); DEVICE_INFO reply f2 echo (best effort until C1); ring MAC little-endian in
  RING_CONNECT_INFO (I20); 2 init retries (I15); 5 s late-ack window of the file service (I21).
- BlueZ: InterfacesAdded signal source, MTU property (bluez >= 5.62), 512 B long writes, fd close.
- Sim: f1 echo in acks, keepalive ack value, 22 s Hub timeout, one central per lens, 09-01 layout, UUIDs of
  the file service and ring.

## P1 review fixes (2026-11-22)

Eight review findings, all confirmed and fixed with a test that failed before (decisions I15-I21):
stray frames no longer ack requests; the watchdog counts timed-out requests; recovery disconnects before
reconnecting (host queue + BlueZ); msgIds skip 0; Error only for MTU, missing characteristics and an init
that fails every retry; DEVICE_INFO best effort and a time-sync native probe; ring MAC little-endian; the
notification port waits out late acks instead of blocking until a reconnect. Verified: the tests above,
`:app:desktop:compileKotlin`, `:app:android:assembleDebug`, `ne sim-demo` (OK). Not covered: real hardware
(every changed constant is unverified there), the Android GattLink (not written yet).

## P1 interface requests

- NOTE (:core:sim): `GattLink` has no read. The R1 Battery (`2a19`) and Device Information (`2a24`-`2a28`) values are GATT reads (`RING.md`). Proposal: `suspend fun read(ch: CharId): ReadResult` (`Value(bytes)` | `Failed(WriteStatus)`). `SimGattLink.read` already has this shape as `SimRead`.
- NOTE (:core:sim): To reproduce fix 11 (Doze), the driver loop that sleeps until `LinkEngine.nextDeadline()` needs an injectable `sleep: suspend (Duration) -> Unit`. The sim provides `DozeTimer.sleep`.
- NOTE (:device:g2): `ConnectOpts.notify` is one set per `LinkPolicy`, but the G2 lenses may differ: the file service (7402) is used on the right lens only. If the left lens lacks it, its connect returns `MissingCharacteristics`. Proposal: `LinkPolicy.connectFor: Map<LinkId, ConnectOpts>` (default: `connect` for every link). Unverified which lenses expose 7450.
- NOTE (:device:g2): No sink for `LinkMetric`s and `TuneStatus` beyond the driver's log callback. Proposal: `GlassesDriver.metrics: Flow<LinkMetric>` (or a `MetricsSink` passed to drivers) so :core:data can store them for the H2 checks.
