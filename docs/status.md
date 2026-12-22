# Status

## V1 summary (2026-11-22, after P8)

What exists: a Kotlin Multiplatform app for Android (minSdk 31) and the Linux desktop, and the `ne` CLI, driving
the G2 glasses and the R1 ring over BLE (Android GATT, BlueZ) through one link engine and the G2 driver. Features:
settings, input matrix, menu, notifications, dashboard, Even AI with the user's own providers, Conversate,
Translate, Transcribe, Navigate, Teleprompt, QuickList, Notes, Terminal, ring health, firmware packages with
simulator rehearsals, phone-drawn plugin pages (demo "Pong input test"), three themes, debug bundle, first-run
flow, Providers for every server and key. Even's cloud is off by default. RE tooling: `ne proto-sync`.

Verified only in tests and on the simulator: everything above. 1562 JVM tests in 13 Gradle modules and 42 Python
tests pass; every `ne sim-*` demo exits 0; 312 screens rendered offscreen. The simulator models our reading of
the protocol, not the device.

Unverified on hardware (the D43 test, docs/hw-test.md): the BLE link and its timing constants on real lenses,
every wire value marked unverified in code (probe kinds, menu tokens 10500-10539, page and image limits, chunk
timing), ring pairing and input, Android background survival, BlueZ on the user's machine, the 2 fps plugin
target. Never run: real firmware updates (locked off), Even's firmware servers end to end, the GUIs on a display
(only offscreen), Android on a device (D37).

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
- `openSurface` returns Unsupported (P8: `EvenHubSurface`); EvenAi, Teleprompter, Firmware and Raw ports return null.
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

## P2: Android link, daily-driver features, shared UI (integrated, 2026-11-22)

Tests (JVM, all green, run one module at a time through the memory-capped queue): :core:link 55, :core:device 3, :core:net 23,
:core:data 26, :core:providers 34, :core:features 26, :device:g2 102, :core:sim 29, :ui 63,
:platform:android 45 (testDebugUnitTest), :platform:desktop 31, :app:desktop 5 (437 total).
Built: `:app:desktop:compileKotlin`, `:app:android:assembleDebug`, `:tools:cli:installDist`.
Headless smoke: `ne sim-features` (FeatureHost + real driver against the sim, demo providers) and `ne sim-demo`
both exit 0; the GUI (`:app:desktop:run --args=--sim`) was not started (no display in this session).

Done
- :core:link: `FrameOutcome.AckLost` (I23). :core:net: the only HTTP factory, NetPolicy, egress and architecture
  tests (the latter now re-runs when any module's sources change). :core:data: TOML config, v1 import, file
  pairing store, JSONL unknown-frame log, `SecretStore` interface.
- :core:device: `MenuPort`/`NativeApp`, `DashboardPort.clearAll()` (I26). :device:g2: weather, stocks (chart),
  news slot handshake, clear-all, menu, long-press shortcuts + dominant hand.
- :core:providers: Open-Meteo, OpenWeather, RSS/Atom, JSON quotes, ICS (+ phone calendar SPI).
  :core:features: FeatureHost, Settings, Menu (Silent mode), Notifications, Dashboard.
- :platform:android: GATT adapter (fixes 1-4, 9, 10, 18), op queue, link supervisor + wake lock, notification
  listener feed, Keystore secret store, permission helpers. :platform:desktop: junixsocket transport, logind
  `sleep`/`delay` SleepGuard with clean disconnect and reconnect (I22).
- :ui: three themes, seven screens; `ui.graph.live` shared device backend (I25) and the settings bridge (I24).
- Apps: desktop graph (BlueZ or `--sim`, pairing saved under `$XDG_DATA_HOME/nothingeven`, endpoint tests through
  core:net, SleepGuard); Android graph + `NothingEvenApplication` + `MainActivity` on the shared UI, `LinkService`
  running each session (driver + features) under the wake lock, simulator toggle.
- Integration fixes found by running: shared OkHttp dispatcher killed by one client's close (I27); the sim acked
  the wrong file-push phase, so the allow-list push timed out whenever features ran at once (I28); UI model
  tests used `advanceUntilIdle`, which skips `backgroundScope` work.

Stubbed / not done
- App settings live in memory on both apps; config export/import says "not available" (I24 mapping pending).
- Weather needs a location the screens do not offer (Open-Meteo/OpenWeather stay unbuilt and are logged);
  CalDAV and the Android phone calendar source (CalendarContract) are not written; stocks need symbols (no UI).
- QuickList widget placeholder (P5); dashboard layout message (order, 12/24 h, °F) not sent; EvenHub menu items.
- Provider HTTP clients are kept per caller and closed with the graph (`SharedClients`); providers have no close.
- No link-metrics export (metrics still parsed from driver log lines); `G2DriverConfig` has no injectable sleep.
- ATT write-size constants duplicated in :platform:android and :platform:desktop.
- Android: notification texts English only; cleartext blocked by the default network security config (D9);
  the simulator mode ships in the app.
- Long press arrives as `ForwardedInput.Other(9)`; requested :core:device additions not made (StockQuote
  intraday/previous close, Headline time, ShortcutConfig display-off flag, LongPress inputs, layout setting).

Unverified on hardware (named constants or KDoc in code)
- Android: status code 4 = not connected, 5 s op / 10 s discovery timeouts, 2M PHY, app labels under package
  visibility, priority/PHY outside the op queue. Desktop: PrepareForSleep signal mapping in dbus-java, the 3 s
  disconnect budget, fd passing through junixsocket.
- G2: dominant hand 0/1, darkPrice as previous close, clear-all cmd value and its cmd 14 answer, silent-mode and
  wear reports, stock clear, total news slot count, news re-request answer, menu re-send on revive.
- UI: lens pairing by the shared `XX` of `Even G2_XX_L_…`, ring name match, 0-100 brightness, 0-60° head-up.

## P2 review fixes (2026-11-22)

Three review findings, all confirmed and fixed with a test that failed before (decisions I31, I32):
- Native mode now sends the EvenHub keepalive every 5 s, unacked (I31, changes PLAN fix 17). Test
  `DriverOnSimTest.nativeModeKeepsTheEvenHubSessionAliveWithoutWaitingForAcks` (before: "got 0"; an acked mutant
  fails "no probe").
- The architecture test also flags `HttpClient { }`, `HttpClient{}` and a lambda on the next line (the engine from
  ServiceLoader would be OkHttp without PolicyInterceptor/PolicyDns); imports and `: HttpClient` types pass.
- Android wake lock: bounded to `RECONNECT_AWAKE` (2 min) while no lens is up (I32, **architect review pending**:
  long-lived autoConnect or alarm-driven retry instead). The new tests use new API (`WakeNeed`), so before the fix
  they did not compile rather than fail.
Verified: `:core:sim:jvmTest` 29, `:device:g2:jvmTest` 102, `:core:link:jvmTest` 55, `:core:net:jvmTest` 23,
`:platform:android:testDebugUnitTest --tests '*.link.*'` 7, `:app:desktop:compileKotlin`, `:app:android:assembleDebug`.
Not verified: on hardware (Native keepalive need, whether the BT stack reconnects while the CPU sleeps); the
sim does not model "no keepalive -> SID 0x01 refused".

## P3: R1 ring, input matrix, wear (integrated, 2026-11-22)

Tests (JVM, all green, run one module at a time through the memory-capped queue): :core:link 59, :core:device 3, :device:g2 127,
:core:sim 48, :core:features 33, :ui 87, :platform:android 54 (testDebugUnitTest), :platform:desktop 37,
:app:desktop 6 (454 in these nine modules; :core:net 23, :core:data 26 and :core:providers 34 are unchanged and were
not re-run). Built: `:app:desktop:compileKotlin`, `:app:android:assembleDebug`, `:tools:cli:installDist`.
Headless smoke: `ne sim-ring`, `ne sim-demo` and `ne sim-features` each exit 0. The GUI was not started (no display).

Done
- :device:g2 ring: `R1Driver` (paired address only, a connect always pending, 5-60 s back-off after failures (I41), never rescans; battery + DIS, pairAuth, health
  metrics 1-5 decoded, sleep (6) raw; diagnosis: not paired / online / unreachable / held by another app / Bluetooth
  off / no command channel), `RingHealthStore` (+ `NONE`), `G2RingPort` (RING_CONNECT_INFO, re-sent on every init
  and revive, I33).
- :device:g2 input: `G2Gestures` (21 cells, configurable / fixed / n/a, forwarded or configure-only), `ShortcutPlan`
  (full matrix, `problem()`), decoders for every 2.4.1 input event code and source, Even AI triggers, wear (I35).
- :core:device: `ShortcutPattern` + TripleTap, PressHoldLeft/Right; `AiTrigger.Kind` + ShortLongPress, LongLongPress,
  Menu. :core:link: `ScanFilter.nameContains`, `R1Scan`, `LinkMetricJson` + `LinkMetricRecorder` (I38).
- :core:features: `InputFeature` owns the shortcut matrix and dominant hand and relays input; registered (I34).
- :core:sim: ring command protocol (pairAuth gate, health, MTU fragments, held session, sleep while connected),
  simulated firmware gestures (`FirmwareGestures`, `GlassesInput`, custom-firmware mode), 80-20 cmd 6 recorded,
  Doze end to end (`DozeOnSimTest`, fix 11 through `G2DriverConfig.sleep`).
- :platform:android: ring supervised next to the glasses, `WakePolicy` (swap point for I32), capped metrics file and
  Downloads export (I36, I38). :platform:desktop: capped metrics file; BlueZ lens + ring on one central (fake bus).
- :ui: ring card + diagnosis, Health screen (in-memory history), full shortcut matrix, wear line, live input,
  simulator controls. Apps: R1 driver per backend in both graphs; desktop records link metrics.
- `ne sim-ring`: pair, register, sleep + wake (0 scans), matrix (fixed cell refused), all 21 cells with the firmware
  action per context and what the driver decodes on a Hub page, wear off/on.
- Integration fixes found by building/running: Android supervisor's first summary came after an immediate driver
  failure and hid it (I39); `ne sim-ring` needed a ring idle time above the first back-off (I40); the sim now
  models 80-20 cmd 6, so registration is tested end to end including the re-send after a reconnect.

Stubbed / not done
- `GattLink` has no read: on Android and BlueZ the ring's battery and DIS stay null (only the sim has reads).
- Ring: `dfu()` null (P7; removed in P8, D48: ring updates go through `RingDfuEngine`); device-status (charging, wearing) and device-info answers and sleep stages not decoded
  (logged as "not decoded"); systemTime not sent; Battery Level notifications not subscribed.
- Health is not persisted (`RingHealthStore.NONE`, UI history in memory; D7 table is the architect's).
- Tap-then-long-press stays fixed to the menu (the gesture-control message's numbering is unknown, capture C6);
  the ring's "while display off" flag is sent off (no field in `ShortcutConfig`).
- No "Export link metrics" action in the UI (Android `AndroidGraph.exportLinkMetrics()` exists); no desktop export.
  `LinkMetricsFile` is duplicated in both platform modules (belongs in :core:data).
- Android stops the ring with the glasses session (nothing paired); the desktop `GlassesSession.run` keeps it.
- Not modelled: whether the wear-detection setting stops wear reports; `EvenAiRequest.LongPressRelease` overlaps the
  new `AiTrigger` release kinds (Even AI port, P4).

Unverified on hardware (named constants or KDoc in code)
- Ring timing: 3 s session timeout, 30 s held retry, 30 min sync, 30 s connect window, 5-60 s back-off, MTU 247, the R1 idle timeout;
  advertised name and services (`R1Scan`: "R1" in the name only).
- Ring data: HRV records 7 bytes wide (v1's 6-byte step misreads every record after the first), "local midnight",
  temperature (°C) and HRV units, dropping all-zero buckets, sleep header, requesting metric 6, the answer's status
  ack with seq echo, the R1 sleeping while connected, a held ring not advertising.
- Registration on 80-20 cmd 6 (vs 0x91), its ack, MAC byte order (I20).
- Input: default long press opens Even AI; the 2.4.1 Even AI trigger fields; press & hold as a held long press;
  which patterns stock firmware forwards (only taps are relied on); `ShortcutAction.None` = firmware default.
- Android/desktop: MediaStore keeping `.jsonl` (`application/x-ndjson`); BlueZ connecting three LE devices at once;
  the 10 MB metrics cap (ours).

Pending the architect
- Health table (D7); JSONL metrics format v1 (I38); whether the ring holds the wake lock like a lens (I36); the I32
  alternatives; moving `RingRegistrationPort`, `RingHealthStore` + `SleepRecord` and `R1Details` (model, serial,
  diagnosis into `RingStatus`) to :core:device; `ForwardedInput.LongPress`/`LongPressRelease` (still `Other(9)`/
  `Other(10)`), a source on system events and a standalone dominant-hand `SettingChange`.

## P3 review fixes (2026-11-22)

Two review findings, both confirmed and fixed with a test that failed before (decisions I41, I42):
- Ring reconnect was deaf 60 of every 90 s once the back-off reached its maximum (a pause after every quiet 30 s
  window): a quiet window is now followed by the next at once; back-off only after a lost link or a fast failure
  (I41). Test: `R1DriverOnSimTest.aRingAwakeOnlyBrieflyIsCaughtWhateverTheReconnectPhase` (ring awake 12 s, wakes at
  9 offsets over a 90 s cycle after 10 min of retries; failed before with a 12 s timeout).
- A ring held by another app stayed `Reviving` while pairAuth was retried, which holds Android's wake lock without
  bound: it is now `Recovering` (I42). Tests: `LinkSupervisorTest.aRingHeldByAnotherAppDoesNotKeepTheCpuAwake` (real
  `R1Driver` on a silent fake ring, failed before: lock still held), the held-session sim test now expects
  `Recovering`.
Verified: `:core:sim:jvmTest` 49, `:device:g2:jvmTest --tests '*ring*'` 16, `:platform:android:testDebugUnitTest
--tests '*.link.*'` 13, `:app:desktop:compileKotlin`, `:app:android:assembleDebug`.
Not verified: on hardware (R1 idle timeout, Android autoConnect re-armed back to back, BlueZ discovery cost);
`ne sim-ring` not re-run. The I36 question (does a Ready ring hold the lock) is unchanged and still the architect's.

## P4: Even AI, providers, audio, data (integrated, 2026-11-22)

Tests (JVM, all green, one module at a time through the memory-capped queue): :core:link 62, :core:device 7, :core:net 23,
:core:data 43, :core:providers 86, :core:features 73, :device:g2 159, :core:sim 62, :ui 140,
:platform:android 73 (testDebugUnitTest), :platform:desktop 54, :app:desktop 6 (788). Built:
`:app:desktop:compileKotlin`, `:app:android:assembleDebug` (liblc3 through the NDK, `libnelc3.so` for arm64-v8a
and x86_64 in the APK), `:tools:cli:installDist`. Headless: `ne sim-ai`, `ne sim-demo`, `ne sim-features`,
`ne sim-ring` exit 0; `ne ask` answered from a local OpenAI-compatible SSE server and reported a refused
connection with exit 1. The GUIs were not started (no display); nothing ran on hardware.

Done
- :core:data: config.toml schema 2 (D25) with the P4 sections, `[providers]` and `[even_ai]` screen keys (I47);
  SQLDelight (D7) ai_session, ai_turn, suggestion, health_sample, unknown_frame at schema 1; config bundle export;
  literal-INSERT dump/restore.
- :core:providers: OpenAI-compatible STT, chat (SSE, tool calls), TTS, LLM translate, LibreTranslate, SearXNG,
  CalDAV; lapin backend (v1 port) behind `AssistantBackend`.
- :core:device/:device:g2: one audio type set (I43); `MicPort`, G2Mic wired through the link host, revive re-arm
  (I45); 2.3.2/2.4.1 Even AI port (ASK/REPLY <= 512 B >= 150 ms, cards, history, home).
- :core:features: EvenAiFeature (pipeline or lapin with fallback, device tools, cards, suggestions), adapters to
  the providers (I44), `DbHistoryStore` (I46), `PhoneAsk` (I50).
- :ui: Even AI and Providers screens; live `AssistantGraph` (providers + secrets per turn, lapin link,
  `LiveAssistant`, `LiveProviderConfig`, `DbAiHistory`), settings mapping for providers/Even AI/weather/stocks.
- Platforms: liblc3 JNI both targets, javax.sound and AudioRecord/AudioTrack, Secret Service + passphrase file
  (D9), Keystore store, D26 pending autoConnect + linked-only wake lock, `GattLink.read` everywhere (I53),
  CalendarContract, `RestartingRing`, `ForegroundMic` (I54). Both apps wired (config.toml, db, secrets, Even AI).
- CLI: `ne sim-ai` (long press -> popup -> fake mic -> real STT/LLM providers on MockEngine servers ->
  g2_brightness card -> 492-char answer in 2 REPLY packets, largest 402 B, shortest gap ~220 ms -> history page
  from the database -> exit), `ne ask "<q>" [--config f] [-v]`.

Stubbed / not done
- ConfigTransfer (export/import) not wired in either app; desktop secrets passphrase only on a terminal (I52).
- Streaming STT, CalDAV discovery, offline backend (P9); QuickList/navigation/teleprompter/Conversate/translate
  tools wait for P5; `g2_hud_position` not offered; the lapin `unsolicited` events (listen requests, volume)
  are not used; API keys still not passed to dashboard providers (SettingsProviders builds synchronously).
- Health samples and unknown frames are not written to the database yet (`RingHealthStore.NONE`, JSONL log).
- Android cleartext: no `network_security_config`, so `http://`/`ws://` user hosts are refused by the platform
  even though NetPolicy allows them (D9 needs a design for dynamic hosts). The RECORD_AUDIO runtime request is
  not in the permission flow yet.
- The Endpoints card still duplicates provider URL fields (UI writer recommends removing it; architect).

Unverified on hardware (named constants in code): the cmd 15 mic reply and AudioStat 14 meaning, native Even
AI streaming without arming, 500 ms re-arm gap and 2 s fallback grace, 512 B / 150 ms reply limits, REPLY
append semantics, history paging, heartbeat 3 s, all lapin timings, the 30 s auto exit, 15 s reconnect handoff
and 60 s stack wake (I57), Android keeping an autoConnect pending indefinitely, the FGS microphone type from a
background start.

Pending the architect: I44 (AssistantBackend shape vs PLAN §2.1), I45 (MicPort), I47 (config layout), I57
(wake-lock exceptions to D26), removing the Endpoints card, the 32-bit Android ABIs left out, notifications off
and 5 min dashboard refresh by default (data writer's v1 defaults), a schema-1 config read as OpenWeatherMap.

## P4 review fixes (2026-11-22)

Three review findings, all confirmed and fixed (decisions I58-I60):
- A locked keyring or declined passphrase regenerated and overwrote the lapin identity (approval lost): stores now
  tell "absent" from "unreadable" (`SecretStore.read`), the identity is made only on a certain absence, one
  identity store per factory (I58; the interface addition is for the architect to confirm). Tests:
  `LapinBackendTest.aLockedStoreFailsTheLoadAndKeepsTheApprovedIdentity`, `read` cases in
  `SecretServiceStoreTest`, `PassphraseFileSecretStoreTest`, `EncryptedFileSecretStoreTest` (these need the new
  API, so they could not run against the old code; the old `load` regenerated on any null).
- `[even_ai] save_history = false` was ignored: `OptionalHistoryStore` keeps those sessions in memory only (I59).
  Tests: `AssistantGraphHistoryTest` (ui jvmTest, real in-memory database; failed before: a session was written),
  `OptionalHistoryStoreTest`.
- v1 import erased `[providers]` and the NothingEven-only `[even_ai]` keys (I60). Test:
  `V1ImportTest.applyingKeepsTheProvidersScreenAndNothingEvenOnlyEvenAiKeys` (failed before: providers empty).
Verified (memory-capped queue, all green): `:core:data:jvmTest --tests '*V1ImportTest*'` 7, `:ui:jvmTest --tests
'*AssistantGraph*'` 6, `:core:features:jvmTest` (OptionalHistoryStore, PhoneAsk, HistoryPager, DbHistoryStore,
EvenAiFeature) 20, `:core:providers:jvmTest --tests '*LapinBackendTest*'` 18, `:platform:desktop:test` (Secret
Service, passphrase file) 9, `:platform:android:testDebugUnitTest --tests '*EncryptedFileSecretStoreTest*'` 5,
`:app:desktop:compileKotlin`, `:tools:cli:compileKotlin`, `:app:android:assembleDebug`.
Not verified: a real keyring prompt or Android Keystore; the link-attempt message for a locked store is the
generic "no device identity: SecretStoreUnavailableException"; turning `save_history` over mid-session applies to
the next session; v1 files without `save_history` still set it back to true (v1's default).

## P5: Conversate+, Translate, Transcribe, Navigate, Teleprompt, QuickList, Notes, Terminal (integrated, 2026-11-22)

Tests (JVM, all green, one module at a time through the memory-capped queue): :core:link 62, :core:device 7, :core:net 23,
:core:data 70, :core:providers 144, :core:features 186, :device:g2 223, :core:sim 82, :ui 185, :platform:android 88
(testDebugUnitTest), :platform:desktop 59, :app:desktop 6 (1135). server/stocks-proxy: pytest 12 passed (scratchpad
venv). Built: `:app:desktop:compileKotlin`, `:app:android:assembleDebug`, `:tools:cli:installDist`. Headless:
`ne sim-apps` (all eight apps, below), `ne sim-demo`, `ne sim-features`, `ne sim-ai` exit 0; `ne conversate-eval
testdata/conversate/standup.json` prints a report (rules: 2 cards, precision 100%, recall 67%). Not run: `ne
sim-ring`, the GUIs (no display), anything on hardware or against real servers.

Done
- Every app: G2 port (:device:g2, ports in :core:device, I61), sim model (:core:sim), feature (:core:features),
  config section (I62), wiring in both apps (`NativeAppsGraph`, I64). `ne sim-apps` shows each on the simulated G2:
  Conversate (prep note, captions, a Laya-decided question cue, closing card, action item into QuickList),
  Translate (two lines), Transcribe (captions, then a note), Teleprompt (AI follow syncs), Navigate (own route,
  guidance, 120x120 4-bit mini map, arrival; then an OsmAnd hand-off mirrored), QuickList (list, tick back to the
  database), Notes (voice draft saved), Terminal (sessions, agent output, permission answered from the glasses).
- Conversate: v1's rule engine and tests, Laya/Jev decision models (answer_confidence/route only), deadline and
  fallback, cue writer with KB citations, dwell feedback, insights, eval harness + `ne conversate-eval`.
- Navigate: Nominatim/OSRM/Valhalla, raster tiles with OSM fallback and rate cap, renderer and dither, OsmAnd AIDL and
  CoMaps notification hand-off (Android). QuickList: CalDAV VTODO, OpenTasks/Tasks.org, local. Notes: Markdown folder
  (SAF/directory), CalDAV VJOURNAL, local; conflicts kept for the user. Terminal: even-terminal HTTP + SSE (D34).
  Search: OpenSERP. Stocks: the proxy (D33) and its client.
- Database schema 2 by migration (I63); dump/restore carries the P5 tables. P4 review minors all fixed (I66-I71).

Stubbed / not done
- UI: only app secrets and Teleprompt are live (I65); Conversate, Transcribe history (no table: transcripts go to
  Notes), Navigate, QuickList, Notes and Terminal screens show "not wired". No file or folder picker (script
  import, Markdown folder; `SafNoteFolder.persist()` is not called). Android runtime requests for location and the
  tasks permissions are not in the permission flow.
- Even AI's Teleprompter, Conversation and Translator tools are not wired (QuickList, notes, Navigate are).
- Desktop gpsd (no line socket in :core:net); diarisation (talk ratio); `laya-train`; v1 import of `[conversate]`
  and the new `[navigation]` keys; the glasses' language lists (keys unknown); `StocksProxy.intraday()` has no
  route to the glasses; recurring CalDAV tasks are read-only.

Unverified on hardware (named constants with citations in code): every P5 wire mapping read from the 2.4.1
schema (notes app SID 18, Terminal's inferred mapping, Conversate 2.4.1 card tags, Transcribe SID 10), heartbeats
(Conversate/Terminal/Navigate 5 s, Translate 4 s), text caps (Conversate 480 B, notes 30x6 pages, Terminal 512 B,
SKILL cards I69), map sizes and fragments, road-sign numbering, error 66 retries, OsmAnd AIDL transaction ids, the
CoMaps notification layout and icon fingerprints, dwell thresholds.

Pending the architect
- I61 (ports in :core:device), I63 (FTS index at run time, not in the schema).
- CoMaps' `NavigationContentProvider` (structured guidance, behind READ_NAVIGATION_DATA) would beat notification
  parsing under D28, if a CoMaps release ships it.
- Laya: does laya-serve have `/health` and `/v1/models` (research found only `GET /models`)? The connection test
  runs a one-question decision instead.
- Terminal's inferred constants (5 s heartbeat, 512 B items, option id = index + 1, 45 s dead stream, 1-60 s
  back-off, new-session order); PLAN §4b still routes Terminal to lapin (superseded by D34).
- `[stocks] provider` stays `custom` for the JSON endpoint (renaming to `json` needs a migration).
- `[navigation]` names and defaults that differ from v1 (`fix_timeout_s` 30 s vs v1's 6 s; `origin_default` only
  without a fix); the UI's favourites are `Place`s, config's `name=destination` strings.
- Duplicated settings: Translate/Transcribe app settings vs the provider forms; Navigate's place-search URL vs the
  Endpoints card's Maps URL; LiveCaptions (Transcribe) vs Conversate's caption pipeline.
- Which P5 screens to wire first (I65), and a transcript table for Transcribe's history.

## P5 review fixes (2026-11-22)

Four review findings, all confirmed and fixed, each with a test that failed on the old logic and passes now.

- CalDAV line folding (`ICalText.fold`) counted UTF-16 units, so a fold could split a surrogate pair (emoji) and
  the half-pairs went to the server as `?`; `render()` refolds every line, so any edit damaged other clients'
  long properties too. It now folds by whole code points (RFC 5545 §3.1). Test: `foldingNeverSplitsASurrogatePair`.
- Notes voice draft: it was cleared before the write, so a failed save lost it. `fileNote` (new, `NoteFiling.kt`)
  writes to the user's back-end and, when that refuses or throws (CalDAV offline, SAF grant revoked, none set up),
  to this device's notes table (`NotesDeps.local`, `LocalNotes(db.notes)` in the graph), logged as "not synced".
  The draft is cleared only once something stored it; when nothing did, it stays for another Save and the glasses
  get `offline(true)`. Tests: `aDraftNothingTookIsKeptForAnotherSave`, `aDraftTheBackEndRefusesOrThrowsOnIsKeptInTheLocalNotes`.
- Transcribe: transcripts go through `NotesFeature.save`, which now uses the same `fileNote` rescue, so a refused
  transcript lands in the local notes table instead of being dropped. Tests: `aNoteTheBackEndRefusesIsKeptOnThisDevice`,
  `aTranscriptTheNotesBackEndRefusesIsKeptOnThisDevice`.
- Android Navigate on the phone's GPS: `LinkService` had no `location` foreground type, so while-in-use fixes
  stopped once the app left the screen. The manifest declares `location` and FOREGROUND_SERVICE_LOCATION;
  `MicForeground` became the generic `ForegroundType` (one per type), and `ForegroundPositions` holds the
  `location` type while a trip collects fixes, logging when Android refuses it (the fixes still flow then).
  Test: `ForegroundPositionsTest`. Unverified on a device (no emulator, D37): the system's behaviour for a
  START_STICKY background restart, as for the microphone.

Verified (through the memory-capped queue): `:core:providers:jvmTest --tests '*ICalTextTest*' --tests '*CalDav*'` 21 passed,
`:core:features:jvmTest --tests '*notes*' --tests '*transcribe*'` 22 passed, `:platform:android:testDebugUnitTest
--tests '*Foreground*'` 7 passed, `:app:desktop:compileKotlin`, `:tools:cli:compileKotlin`, `:app:android:assembleDebug`.

Pending the architect
- The UI does not show rescued notes as "not synced" yet, and nothing retries them on the user's back-end: they
  are in the local table (visible with `[notes] backend = "local"`). Options: a "not synced" list on the Notes
  screen with a "send again" action, or an automatic retry queue.
- `offline(true)` is the only error the notes port has; the glasses' wording for it ("speech service unreachable")
  does not match a failed save.

## P6: phone UI, three themes, desktop parity (integrated, 2026-11-22)

Tests (JVM, one module at a time through the memory-capped queue, all green): :core:data 79, :core:providers 154, :core:features
202, :ui 243 (jvmTest), :platform:android 93 (testDebugUnitTest), :platform:desktop 74, :app:desktop 29 (with the
screenshot test). server/stocks-proxy: pytest 14 passed (scratchpad venv). Built: `:app:desktop:compileKotlin`,
`:app:android:assembleDebug`, `:tools:cli:installDist`; `ne sim-apps` exits 0. Screens rendered offscreen on the
simulator (I79): 288 PNGs, the 5 first-run steps and 19 routes x three themes x light/dark x phone/desktop. Not
run: the GUIs on a display, Android on a device (D37), the D-Bus portal and notifications against a real bus.

P6 review fixes (2026-11-22, targeted runs through the memory-capped queue, all green): :core:data DebugBundleTest,
:core:features UnsyncedNotesTest and CueWriterAndInsightsTest, :ui jvmTest 16 classes / 76 tests (LiveNotes,
NativeScreens, NativeAppsGraph, DebugSecrets, the app models, the theme tests), :app:desktop DebugBundleTest;
`:app:desktop:compileKotlin`, `:app:android:assembleDebug`. All 288 screenshots re-rendered (two runs: a single run
was OOM-killed at the 5 GB cap after 226; `NE_SCREENS_THEMES=even` rendered the rest). Not run: the full suites.

Done
- Shell: bottom bar on phones (Home, Apps, Glasses, Settings), rail from 600 dp, two panes from 1000 dp, a stack per
  tab, links across tabs return where they came from; Escape (desktop) and the system back (Android) go back.
- Home (battery, worn state, running sessions, start buttons, Even AI question, dashboard preview), Apps hub (11
  apps), first-run flow (theme with live previews, permissions with reasons, pairing, ring, Even cloud off,
  Providers), "Run setup again" in Settings; D41 provider links on the app screens.
- Themes: Nothing (Doto display type, Hanken Grotesk text, one red, dot grid, dot-matrix figures and glyph icons),
  Even-style (guideline tokens, Hanken Grotesk), Material 3 (dynamic colour on Android 12+); themed cards, switches,
  buttons (`ThemedButton`/`ThemedOutlinedButton`: the theme's shape, colours and 48 dp height, so Even-style buttons
  have the guideline's 6 px radius) and bars (Nothing's red marker under the selected tab); WCAG AA contrast tests on
  every surface (I81). `listItemColors()` stays unused: no screen has a Material `ListItem`.
- Notes (D40): "Not synced" list with Send again / the three choices, conflicts side by side, note editor; live on
  both apps (`LiveNotes`, I76) with the queue retried on Android's connectivity. Running sessions live
  (`LiveSessions`). `[ui] first_run_done` and the default theme `nothing` in config.toml (I75).
- Debug bundle (D43) from the Console on both apps (I77); Android permission gate and back handling (I78).
- Desktop: menu bar (import/export config, debug bundle, theme, About, Licences), tray, desktop notifications for
  Even AI answers and notes conflicts, portal/AWT file pickers, remembered window geometry (I82), Notes folder picker.
- Core: unsynced-notes queue (schema 3), debug bundle with redaction, the eleven P5 review minors (I83).
- Found by the screenshots and fixed (I84): every Even-dark card and some Nothing surfaces had red text (a surface
  grey shared with the error container).

Stubbed / not done
- Translate, Transcribe and Conversate have no live caption view on the phone (no backend stream); Teleprompt
  "Import" and Conversate "Add files" still say "not available" (the desktop `FilePicker` exists but is not
  injected into `LiveTeleprompt`); Android has no SAF folder picker (see below), so
  `SafNoteFolder.persist()` is still never called; Notes "Test account" says "save, then Refresh".
- Wired after the P6 review (both apps): `LiveQuickList` (local, CalDAV on both apps, the Android task apps with
  their permission prompts), `LiveNavigate` (place search on the geocoder, favourites and recents in `[navigation]`,
  trips on the session's feature, guidance, the platform's sources), `LiveConversate` (prep notes, files and past
  sessions from the database, deleting a session also drops its knowledge-base copy, action items to QuickList,
  decision-model readiness from Providers), `LiveTerminal` (the server's sessions). Conversate's eval says to run
  `ne conversate-eval`. Transcribe history is not kept (no transcript store; transcripts go to Notes when "Save each
  transcript to Notes" is on), which its screen now says (`TranscribeBackend.keepsHistory`).
- Android does not offer the Notes Markdown folder (no SAF picker, no folder field); one already in config.toml still
  opens.
- No About/licences page on the phone; `docs/licences.md` (named in NOTICE) does not exist.
- No StatusNotifierItem tray (GNOME without AppIndicator shows none); no on/off setting for desktop notifications;
  Android has no "Even AI answer" or "notes conflict" notification.
- `AppGraph.endpoints` is unused by the UI; `[even_ai] search_engine_url` still overrides the Search provider.
- Glyph icons beyond the shell's are not mapped per screen; the H6 checklist (theme switch mid-session without a
  reconnect) is manual.

Pending the architect
- I77 (one debug bundle or two), I81 (theme colour choices), I82 (window.properties; close to tray), I83 (schema 3,
  new interface members, constants, pin behaviour), the desktop tray's disconnect not surviving suspend/resume
  (`SleepGuard` reconnects).
- Navigate's router, tiles and geocoder stay on its screen: none of them is a provider kind yet (D41).
- D41 also breaks where nothing recorded it: the Notes and QuickList screens each hold a CalDAV account (URL, user,
  password) and the Terminal screen takes a pairing link that writes the `terminal` provider's server and token, while
  the Dashboard calendar's CalDAV account is on Providers (up to three places for CalDAV credentials). Either move
  them to Providers (with a ProviderLink from each screen) or record an exception to D41.

## P7: firmware updates, simulator only (integrated, 2026-11-22)

Tests (JVM, through the memory-capped queue, all green): :core:net 24, :core:device 12, :core:data 94, :device:g2 240,
:core:providers 192, :core:features 222, :core:sim 97, :ui 284 (jvmTest), :platform:android 95 (testDebugUnitTest),
:platform:desktop 74, :app:desktop 31 (with the screenshot test). Built: `:app:desktop:compileKotlin`,
`:app:android:assembleDebug`, `:tools:cli:installDist`; `ne sim-firmware` exits 0. Screens rendered offscreen on the
simulator (I79): 300 PNGs, the 5 first-run steps and 20 routes (Firmware is new). Not run: the GUIs on a display,
Android on a device (D37), any real G2 or R1 update (disabled, below).

Safety (PLAN §5 P7, risk 5): no code path sends an OTA or DFU frame to real hardware in this version.
- Three locks: `RealFlash.BUILD_ENABLED = false`, `[firmware] real_flash_enabled = false` (config.toml), and a typed
  per-run phrase; only `RealFlash.authorize` makes a (single-use) authorization, and it refuses while the build switch
  is off. The G2 port also refuses while `OtaWire.CONFIRMED_BY_CAPTURE` is false (our placeholder byte layout, no
  guessed wire values) or the image header is undecoded; the target comes from the radio (`SimulatedRadio`), never a
  setting. The app's real `flash()` never reaches a driver (I87); `NordicRingDfu` refuses and is not built by the app.
- Checked by grep (frames are built only in `G2OtaPort` after its refusal check; `DfuServiceInitiator` only in
  `NordicRingDfu` after its refusal; the only `install` callers are `FirmwareFeature`, which passes only an
  authorization from `RealFlash.authorize`, and `ne sim-firmware`, which passes none) and by tests:
  `RealFlashLockTest` (feature, flag, port: no frame on SIDs 192/193 reaches glasses behind a non-simulator radio),
  `OtaOnSimTest`, `RealFlashTest`, `FirmwareFeatureTest`, `RingDfuAndroidTest`, `LiveFirmwareTest`.
- The screen says plainly that real updates are off until an official update is captured (C16) and the user agrees.

Done
- Import (desktop file picker; .zip/.bin), stored by SHA-256 and re-hashed before use; inspection (Nordic DFU zip
  for the ring, our simulator image, anything else a G2 image with an undecoded header: no version or model guessed).
- Safety checks: connected, package, battery (>= 50 % or charging), same release on both lenses, no downgrade
  unless forced, link quality (fed from the G2 driver's metrics), other sessions, in case; run again at confirm.
- G2 OTA state machine (START, INFORMATION with resume offset, chunks with 3 CRC retries, RESULT_CHECK, restart),
  every `eOTATransmitRsp` code, no reply, link loss, busy, abort and resume; the simulator models all of them.
  Ring DFU on the simulator (`RingDfuSim`); Nordic DFU engine for Android behind the locks.
- Rehearsal: the screen's "run on the simulator" builds a fresh simulated G2 + R1 with the real drivers
  (`SimFirmwareRig`) and runs the whole update through a second `FirmwareFeature` (I87).
- Even's servers (D35): check and download through `HttpFactory` under the firmware feature id; a confirmed request
  opens only Even's firmware hosts for that request (`ScopedGrant`, composed into `NetSettings` on both apps).
  Signing re-implemented from 2.4.1 (docs/FIRMWARE-API.md); token and signing key come from the secret store, and
  without them the check says what is missing and sends nothing. Downloads land in the same package store (I85).
- `ne sim-firmware`: import, checks, glasses update with an injected TIMEOUT and a resume (14 of 17 chunks sent
  again), ring update, and the real path refused with no OTA session on the glasses.
- Also integrated: D44 (CalDAV accounts and Navigate's servers as providers, config schema 3, secret moves copied at
  start on both apps) and the four Terminal fixes; the P6 UI minors.

Review fixes (2026-11-22, after integration)
- D35 integrity: a download is `verified` only when a 32- or 64-hex `fileSign` was compared and matched
  (`FirmwareHashes.checkSign` returns Matched / Mismatched / Skipped; the old `matchesSign` counted a skip as a
  match). No usable hash and no size, or an empty file: refused, nothing stored. Size only: kept, and the screen
  shows a warning on the package; it runs on the simulator but the real-hardware gate refuses it.
- Firmware screen: "Check Even servers" is disabled with a plain reason while the token or signing key is missing
  (no internal key names, says nothing was sent); "Import a file" is hidden with a reason where there is no picker
  (Android). Tests: `EvenFirmwareClientTest`, `JdkCryptoTest`, `LiveEvenFirmwareTest`, `LiveFirmwareTest`,
  `FirmwareModelTest` (all green); `:app:desktop:compileKotlin`, `:app:android:assembleDebug` built.
- Still a dead end until the architect picks where the firmware token and signing key are entered: nothing writes
  them, so the Android firmware screen has no way to get a package (no picker either) and cannot rehearse.

Stubbed / not done
- No real update of either device (by design until C16, C17 and the user's OK). The real-hardware wiring (the
  live session's `FirmwareFeature` with an authorization, the Android DFU service subclass and its manifest entry,
  disconnecting `R1Driver` during a DFU, quieting other features through `FirmwareFeature.flashing`) is not built.
- Android has no firmware file import (the system picker needs the Activity's result API, like the Notes folder).
- Even's check is unverified end to end: the `common` value is our own minimal one (I90) and the signed parameter set
  is best effort until capture C17; nothing ships the signing key (pending the architect).
- The ring version check is informational (the package has an integer, the ring reports text).
- P0 placeholders `FirmwarePort`, `DfuEngine` and `RingDriver.dfu()` are unused (I94; deleted in P8, D48).
- `AppSecret.QuickListPassword`/`NotesPassword` and the old `[notes]`/`[quicklist]`/`[navigation]` fields are only
  read by the migration; no screen writes them. No UI for a second CalDAV account. `LiveTerminal.updateCheck()` is
  not on `TerminalBackend`.
- `docs/licences.md` still does not exist; new dependency: Nordic Android-DFU-Library 2.5.0 (BSD-3-Clause, approved).

Pending the architect
- Writers' choices: battery rule (one level from the right lens, the left named but not blocking), lens releases
  compared by three parts, link-quality thresholds and "no data blocks", the OTA code meanings (UPDATING as progress,
  SYS_RESTART as completion), pausing other features during a flash, deleting the P0 placeholders.
- Ship the recovered signing key or have users paste it (it is no longer in the repository), and if pasted, where
  the token and key are entered: a Providers entry (D41: keys live only in Providers; needs a provider kind and a
  move of the `firmware.*` secret keys) or a write-only "Firmware access" card on the Firmware screen (exception to
  D41); also the Android file picker (Activity result API) so Android can import a package; I88 (one phrase
  format), I89 (unreported checks shown as unknown), I90 (request context), the D35 approval's scope (one check plus
  the downloads it listed), CalDAV account shape (one account with three collection URLs or one per collection),
  a "pairing loaded" signal for the first-run screen, Terminal's pairing link staying on its screen, D44 migration
  choices (schema 3, `<factory>-<n>` ids, `secret_moves`, accounts merged by server and user, one `/status` per idle
  session).

## P8: render surface, plugins, proto-sync, firmware leftovers, hardware-test kit (integrated, 2026-11-22)

Tests (JVM, through the memory-capped queue, all green): :core:link 62, :core:device 25, :core:net 24, :core:data 94,
:core:providers 201, :core:features 246, :device:g2 259, :core:sim 113, :ui 304 (jvmTest), :platform:android 95
(testDebugUnitTest), :platform:desktop 74, :app:desktop 31 (with the screenshot test), :tools:cli 34; 1562 in
total. Python: server/stocks-proxy 14, tools/re 28 (pytest in a scratch venv). Built: `:app:desktop:compileKotlin`,
`:tools:cli:installDist`, and the test kit (`scripts/build-test-kit.sh`: debug APK, desktop app image, `ne`, in
`dist/`, git-ignored; from 2fbdd7e: `nothingeven-0.1.0-2fbdd7ed3f-debug.apk` 49 MB, the desktop image 130 MB with
`java.sql` in its runtime, `ne` 55 MB, SHA256SUMS). `ne sim-demo`, `sim-features`, `sim-ring`, `sim-ai`, `sim-apps`, `sim-firmware` and
`ne proto-sync tools/re/snapshots/2.4.1` exit 0. Screens rendered offscreen: 312 PNGs (5 first-run steps and 21
routes; Plugins is new) in three themes, light and dark, phone and desktop sizes.

PLAN H8 exit
- proto-sync on 2.4.1 gives an empty diff and detects a synthetic added field in a doctored snapshot: met
  (tools/re tests and `ProtoSyncCommandTest`; `ne proto-sync` on the real 2.4.1 snapshot exits 0).
- Demo at >= 2 fps for a full-container BMP4 refresh and receives input: met on the simulator only for an image of
  one chunk (the demo's 128x60 court); a full 288x144 image takes about 2 s a frame (six chunks, each acked).
  Pending the architect (below).

Done
- `EvenHubSurface` (device:g2): page open with the plugin's token, text, list and image containers, page rules
  checked before sending (plain reasons), full-text updates, 4-bit BMP images in chunks of at most 4096 B, each
  waiting for its ack, the first refused chunk ending the image; relayout with the latest content after a
  reconnect; the page's input ends with SystemExit when the glasses close it. `FrameScheduler` keeps the newest
  update per container and measures frames a second.
- Plugins (docs/plugins.md): `GlassesPlugin` (unstable until D6 is decided), `PluginRegistry` (glasses-menu
  tokens from 10500), `PluginHost` per glasses session (one plugin at a time, started from the phone or the
  glasses menu, stopped while firmware is written, I97), demo "Pong input test", Apps > Plugins on both apps
  (I96, I98). The simulator reassembles and decodes images with its own BMP decoder and models the menu start.
- proto-sync (docs/PROTO-SYNC.md): `ne proto-sync <xapk|apk|snapshot-dir>`, structured diff with enums and
  "not in <version>" removals, a patch git can apply, DELTA.md with hosts, routes and strings; pinned hashes in
  `tools/re/VERSIONS`; `extract_signing.sh` refuses an unpinned `libapp.so`.
- D46 "Even account (firmware)" provider (token and signing key, write-only, key checked as 64 hex characters);
  D47 `FeatureHost` and `PluginHost` pause while firmware is written, rehearsals included; D48 `FirmwarePort`,
  `DfuEngine`, `RingDriver.dfu()` deleted. P7 minors: typed phrase compared with the one shown and the package id
  checked; CDN fall-back on connection, DNS, policy, status and cut-off failures (not on a hash mismatch); plain
  wording without internal codes; an interrupted ring update is recovered from the bootloader; Android's permission
  gate queued; Navigate points to Providers.
- Hardware-test kit: docs/INSTALL.md, docs/hw-test.md (phases 1-20, gesture matrix, capture codes),
  `scripts/build-test-kit.sh`, `scripts/pull-debug.sh` (refuses emulators), `ne hwcheck` (scan or desktop
  pairing, notification and calendar push, y/n answers, hold, report `nothingeven-hwcheck/1` with shortened
  addresses; exit 0 pass, 1 fail, 2 setup).
- Integration fixes: I99 (desktop app image `nothingeven` with all JDK modules), I100 (known host), I101 (test
  fixture); `Main.kt` imports sorted; stale P0 placeholder notes in this file and PLAN.md marked as removed.

Stubbed / not done
- Plugin storage is in memory only. A glasses-menu start we cannot serve gets no failure answer (cmd 18).
  Stopping a plugin while its page opens may leave the page up. The text port can replace a plugin page silently
  (only tests and the CLI use it).
- No `ne` plugin demo: the demo is exercised by `PluginsOnSimTest` and the apps.
- The ring bootloader state is remembered only until the app restarts; `NordicRingDfu` does not report it.
- `SecretKeys.FIRMWARE_EVEN_TOKEN` and `FIRMWARE_SIGN_KEY` (:core:data) are unused except in `ALL` (never
  written, no migration needed); left for the architect's cleanup.
- `hwcheck` checks the glasses only, not the ring. Android has no network-security config: plain `http://` to
  the user's own hosts is refused on the phone (INSTALL.md says to use https).
- The screenshot test hung once inside Skia's text layout (Nothing dark, Display and gestures, 14 min of CPU in
  `Paragraph.layout`); a rerun of the Nothing and Even themes passed in 1.5 min. Not reproduced; watch for it.

Pending the architect
- D15 frame-rate exit: (A) redefine as ">= 2 fps with a one-chunk image", or (B) test sending chunks without
  waiting for each ack on hardware.
- D6: accept the `GlassesPlugin` shape. Plugin storage: a database table or config.toml.
- even-ui artwork: may we ship the three icon paths (NOTICE lists them; the artwork's own licence is unclear)?
- Unverified plugin menu values (tokens 10500-10539, icon 1); two simulator guesses (FAILED for an image on an
  unknown container; a BMP of another size than its container is not painted).
- proto-sync: removals kept as `// not in <ver>` markers; an unpinned new version is extracted but refused for
  signing (or refuse both?); exit status only on proto differences (should an unblocked Even-like host fail it?);
  commit generated `proto-g2.patch` files or not (DELTA.md for 2.4.1 is committed, I102).
- Firmware: the pause also stops live features during a simulator rehearsal (as D47 was read); the key check
  assumes the 2.4.1 key shape; no documented way to capture the `API-Auth` token; I88 (two phrase formats).
- hwcheck: report format; replacing the notification allow-list during the check; pass rules (reconnect < 15 s,
  default hold 10 min where H1 asks 60); D9 cleartext on Android (network-security config or https only);
  `pull-debug.sh` deleting the bugreport by default.

## Release review fixes (2026-11-22, before the first hardware test)

Seven findings, all real (I103-I107 in decisions.md). Tests through the memory-capped queue, targeted: :core:data
ConfigBundleTest 6 and DebugBundleTest 6 (the two new cases failed before the fix: "offline mode stays on",
"leaks private-0123abcd"), :app:desktop DesktopConfigTransferTest 5, :platform:android ScannedDevicesTest 2 and
AndroidGattLinkTest 23; `:app:desktop:compileKotlin`; APK: `scripts/build-test-kit.sh --apk` from f9e0daf gave `dist/nothingeven-0.1.0-f9e0dafff7-dirty-debug.apk`
(50 MB; "dirty" only from this docs commit, edited during the build); `aapt2 dump xmltree` shows allowBackup=false,
dataExtractionRules (18 excludes), the theme and adjustResize.

Done
- Android backup and device transfer off for all app data (I103).
- Config bundle import keeps `network.offline` and `firmware.real_flash_enabled`, never imports
  `[providers] secret_moves`, and lists the server hosts and cleartext hosts the file adds (I104). The desktop
  export message says private calendar and feed links are in the file.
- Debug bundle: ICS and feed links cut to `scheme://host/<redacted>` (I105).
- Android edge to edge with a NoActionBar theme, `adjustResize` and `safeDrawing` padding on the shell (I106).
- Android dials the scan's device handle when it has one (address type kept; I107); hw-test.md appendix says
  what a failure from the address type looks like.
- Notification access: falls back to the general list; the hint, INSTALL.md and hw-test.md phase 3 explain
  "Allow restricted settings" for an APK installed from the Files app.
- hw-test.md phase 6: one temple long-press at a time, reset by picking Default (there is no reset button).

Not verified
- Insets, bar icons, backup rules and the notification-access fallback on a phone (no emulator, D37): check on a
  phone with three-button navigation and the keyboard open on Providers before the test. Desktop screenshots
  were not re-rendered (the desktop insets are zero).
- Whether the G2/R1 use random addresses and whether the scanned handle fixes a reconnect after a Bluetooth
  restart (hardware only).

Pending the architect
- I103: allow a device-transfer copy of config.toml only?
- I104: on import, keep this device's server URLs, or drop/quarantine a provider's stored secrets when its host
  changes (today: applied and listed).
- I105: store ICS links in the SecretStore (then the export can leave them out too).
- I107: persist the address type with the pairing (pairing.json format) or scan before reconnecting after a
  Bluetooth restart.

## agentd support (2026-11-22)

The user's even-terminal server is now agentd (same API, port and token, plus liveness, 409 codes, toolUseId,
`expired`, `pi` sessions); Terminal speaks both (I108), every new field optional. Tests through the memory-capped queue,
targeted: :core:providers jvmTest terminal 24 (AgentdClientTest 6 new, MockEngine incl. SSE);
(the whole module compiled, its other tests not re-run: the shared change is an optional `code` field); :core:features terminal 26 (TerminalAgentdTest 6 new, mapper 3 new); :core:sim terminal 2;
:ui Terminal 4 (LiveTerminalTest 1 new); `:tools:cli:compileKotlin`, `:app:desktop:compileKotlin`. APK:
`scripts/build-test-kit.sh --apk` run in a clean worktree of this commit (other work was uncommitted in the
main tree), copied to dist/ with SHA256SUMS refreshed.

Done
- Sessions: liveness/drive/canApprove parsed; promptable = hosted, ended (resumed in place) or a terminal with a
  drive; unknown liveness read-only; plain even-terminal keeps the `/status` 404 rule. The phone's list says
  where each session runs in plain words.
- Answers send the event's `toolUseId`. 409 `session_live`: error on the glasses, the prompt kept as an unsent
  item. 409 `request_not_pending`: query dropped, `/status` refreshed, session leaves AWAIT_USER.
- `expired` decision and an empty `question_answer` shown as expired (glasses item, phone log).
- Providers other than the configured agents (`pi`) listed as "pi: title" and driven with their own name.

Not verified
- Against the running agentd (fixtures follow its description and source, not a live capture), and on the
  glasses: that leaving AWAIT_USER closes a stale query overlay is inferred (api doc §6).
- `fork` and an explicit `drive` on `/prompt` are not used.

## Hardware test 1 fixes (2026-11-23)

First real-hardware run: Nothing Phone (Android 17), G2 fw 2.4.0.24 on both lenses, R1 ring. Evidence: the user's
debug bundle (logs.txt, link-metrics.jsonl) and five read-only diagnoses (left lens, EvenHub, notifications, ring,
each cross-checked). Decisions I110-I116; facts from openCFW and g2-kit-unofficial (MIT), MentraOS (Apache-2.0),
G2CC and damage-wm (facts only, docs/provenance.md). The simulator now behaves like the glasses seen there, so
each fix has a test that failed the old way.

| # | Symptom on hardware | Fix | Based on |
|---|---|---|---|
| 1 | Left lens torn down every ~25 s, all 14 features restarted each time | Left lens unwatched, time sync write-only, Probing only once a probe frame is sent, features gated on the right lens (I110) | Bundle: left time-sync reply on the right link 70/70; G2CC/MentraOS left-lens handling |
| 6 | 697 UnmatchedAck in 28 min | `SentLedger` sorts echoes, write-only replies, duplicates and late replies out (I111) | Bundle key analysis (0x80 echoes and heartbeat replies; 0x01 write-only replies inferred) |
| 2 | Pong drew one frame, then froze and took no input | sync_info never closes a page; ABNORMAL_EXIT does; every 0d-01 and page end logged; raw create ack logged (I112) | G2CC probe log payloads, PROTOCOL_NATIVE §11, everything-evenhub lifecycle |
| 3 | Test notification never showed | NOTIFICATION_CTRL + whitelist switch/file (with our own id) on every connect; file writes without response; phase timeout from first write; the button explains when notifications are off (I113) | openCFW firmware gates, official prelude §4, MentraOS, G2CC GATT dump |
| 5 | "the glasses offer no news slots" on every push | A count of 0 sends the default batch, no clear-all (I114) | fw 2.4.0.24 answered 0 also after a clear-all; field names; G2CC capture notes |
| 4 | Ring connected, pairAuth never answered, dropped by the ring after ~25 s | Framing per openCFW, rebuilt byte for byte from five captured official requests; D49 bond before use; random static dial for the ring on Android 13+; "the ring did not answer" (I115) | openCFW protocol.md; g2-kit-unofficial captures |
| 7 | 500 log lines, mostly metrics; the evidence fell out | 5000 lines, frequent metrics summarised; opt-in frame trace into frame-trace.jsonl; hw-test.md uses it (I116) | The bundle itself |
| 8 | (uncommitted work) | Logo committed; Providers screen with statusOk dot token and `LiveProviderConfig.policyRefusal` (I109) | Writer's notes |

Simulator changes: left-lens time sync answered on the right link, heartbeats on both, left auth echoed on the
right; 0d-01 announced after a Hub launch, on head-up and wear in the captured shapes; notifications dropped while
NOTIFICATION_CTRL has not enabled them or the app fails the whitelist, not shown while auto display is off; the
news FIFO reports what it holds (0 when empty); the ring checks requests with its own CRCs (`RingWire`) and
answers only correctly framed ones (a bad batch id gets a transport error).

Not verified (needs hardware test 2)
- Everything above on the glasses and the ring: all of it is tested against the simulator and unit tests only.
- Left lens: that no left watchdog is safe (a left lens that stops answering is now noticed only by GATT loss or a
  failed heartbeat write); left battery is still never read (only the right lens answers device info).
- EvenHub: whether Pong now animates and takes input (H1 fixed; H2/H3 only logged). Which 0d-01 shapes go with
  which event is inferred.
- Notifications: the firmware's boot state; whether …7401 accepts writes without response (G2CC's dump says it
  only has that property); DND semantics.
- News: whether 5 articles are what the FIFO takes, and the meaning of `totalNewsCount`.
- Ring: whether the ring answers ring→phone with MODBUS (openCFW "Proven"; g2-kit's RX vectors do not check, they
  look edited); the Android pairing prompt and what the ring does if it is declined; the random-address dial
  after a phone restart; deviceStatus battery layout; health queries (status bit question, openCFW §3.3).
- The SID 0x01 and 0xE0 UnmatchedAck readings (no frame trace in bundle 1); the next bundle should be taken with
  the frame trace on.
- The host restart at 22:11:46 in the bundle (msgId back to 1, right lens re-ran init) is not explained.

Review fix (D49 ring bond, 2026-11-23): the bond receiver was registered `RECEIVER_NOT_EXPORTED`, and the result
came only from that broadcast. ACTION_BOND_STATE_CHANGED is sent by the Bluetooth module's own uid, which a
not-exported receiver does not accept (AOSP `checkComponentPermission` lets only root, system and the same app
through: read from the source, not seen on a device), so a bond Android completed could still end in "no answer"
after 60 s and the ring was never saved. Now `awaitBond` (BondWait.kt) polls the device's bond state every second
and re-reads it at the deadline, waits for a bond already under way instead of failing (createBond answers false
then), and trusts a broadcast BONDED only once the state confirms it; the receiver is `RECEIVER_EXPORTED` (a
protected broadcast, so no app can send it). Tests: BondWaitTest (8 of 10 failed on the old behaviour).
Not verified: on a device, whether the not-exported receiver really missed the broadcast on Android 17.
Test kit: dist/nothingeven-0.1.0-3f9a05bdb3-debug.apk (SHA256SUMS refreshed).

## Architect decisions D50-D57 implemented (2026-11-23)

- D51/D52 (I117): Android lets plain HTTP through to NetPolicy (network_security_config, user CAs trusted);
  provider fields show a plain-HTTP host's state with Allow / Allowed — remove; a test refused for plain HTTP
  offers Allow; Settings > Network lists, adds and removes allowed hosts (desktop has the same screens).
- D53 (I118): a config import that points a provider at a new host deletes that provider's stored secrets and
  says which (desktop; the phone has no import yet).
- D55 (I119): private calendar and feed links live in the SecretStore (`PrivateLinkStore`), moved there from
  config.toml at start; left out of exports, masked in debug bundles. An unreadable or refusing store keeps them
  in the file as before.
- D57 (I120): Notifications > Forward all apps (`[notifications] forward_all`, off); an empty list forwards nothing.
- D50 (I121, I122): companion association for the glasses (right lens) and the ring, presence observation that
  starts the link service from the background (also after a reboot), "Allow background connection" first-run
  step and Devices card with the "Unrestricted battery" fallback; forgetting a device disassociates it.

Not verified (hardware test 2, docs/hw-test.md phase 21): everything on a real phone. In particular whether the
companion dialog finds the right lens while this app holds its connection (a connected lens may not advertise;
the name filter assumes v1's `Even G2_<key>_R_<MAC tail>`), whether the system's presence scan sees the lens's
address type, the reboot path (presence observation is persisted by Android per AOSP, not stated in the public
docs), and that Nothing OS honours the association's battery exemption. API limits: on 31-32 the association
has no id (address only), presence by id needs 36; the battery fallback alone does not restart the app after a
reboot. The desktop CLI tools read config.toml directly, so they do not see the private links.

## D59: public name DotLens (2026-11-25)

The codename NothingEven is retired (D59, I123-I126): package root `net.prototux.dotlens` (directories moved
in a commit of pure moves, so `git log --follow` tracks every file), Android applicationId `net.prototux.dotlens`
(a fresh install, see INSTALL.md), desktop app and image `dotlens`, CLI `dotlens` (`ne` kept as an alias in
installDist), test kit `dotlens-<version>-<hash>-debug.apk`, `dotlens-desktop-…`, `dotlens-cli-…`. Desktop files
move from `~/.config|.local/share|.local/state/nothingeven` to `…/dotlens` at the first start (AppDirs, logged);
keyring items, CalDAV pins and dumps written under the old name are still read. The Nothing theme is labelled
"Dot matrix" (Nothing-inspired). Historical entries in this file, decisions.md and PLAN.md keep the old name.

Tests (each alone through the memory-capped queue): core:link 67, core:device 25, core:net 24, core:data 104, core:providers 208, core:features 259, device:g2 274,
core:sim 121 (jvmTest); :ui:jvmTest 349; :platform:android:testDebugUnitTest 113; :platform:desktop:test 79;
:app:desktop:test 32; :tools:cli:test 34; all passed. `:app:desktop:compileKotlin` and `:tools:cli:installDist`
(bin/dotlens and the bin/ne alias, both run) passed. `dotlens sim-demo` fails its notification step (the demo's app
id is not on the simulated whitelist); the same check failed before the rename by reading, not re-run on the old tree.
Not verified: the directory move and the keyring move on a real desktop session (tests use temp dirs and a
fake Secret Service bus); the new APK on a phone; that the old and the new Android app are not both installed.
Test kit: dist/dotlens-0.1.0-849b79f63f-debug.apk (from 849b79f, a clean tree; package net.prototux.dotlens, label
DotLens per aapt2; SHA256SUMS refreshed).

## Public release preparation (2026-11-26)

Real BLE addresses replaced by fake ones in every form (I127); machine paths and the private build queue gone
from docs and scripts (I128); proto-sync's raw extraction output and reports removed and git-ignored, schema
snapshots kept (D60); `dotlens sim-demo` allow-lists its demo app before its notification (D57), with
SimDemoTest; README rewritten for the public, SECURITY.md, CI for GitHub (not run there yet).
Tests (each alone, memory-capped): :device:g2:jvmTest 274, :core:sim:jvmTest 121, :core:link:jvmTest 67,
:core:data:jvmTest 104, :ui:jvmTest 349, :platform:android:testDebugUnitTest 113, :platform:desktop:test 79,
:tools:cli:test 35, tools/re unittest 30; all passed. `:app:desktop:compileKotlin`, `:tools:cli:installDist` and
`dotlens sim-demo` (exit 0) passed. Not verified: the CI workflow on GitHub's runners.

## Audit, G1 support, live brief (2026-12-22)

Audit findings and their status: `docs/audit-2026-12-21.md`; the ones marked "architect" wait for a decision. G1
features against the official app's: `docs/specs/g1-parity.md`. Decisions D61, I129-I140.

Tested by GitHub CI only (every module's JVM and Android unit tests, both apps, the CLI and the simulator demo).
Not verified: anything on a real G1; the live brief on a real G2 (its page is drawn by the phone); that a slow or
broken microphone, a full disk or a lost link behaves on a phone as in the tests. Fixes without a test of their
own: B7 (closed CalDAV client) and B8 (export and import buttons).

## P4 dependency requests

None added. `tools:cli` uses `ktor-client-mock` (already in the catalog, Apache-2.0, approved Ktor stack) in
main for `ne sim-ai`'s fake servers; it is a dev tool and never shipped in the apps. The SQLDelight drivers bring
sqlite-jdbc and androidx.sqlite (Apache-2.0).

## P1 interface requests

- DONE in P4 (I53): `GattLink.read`. Was: `GattLink` has no read. The R1 Battery (`2a19`) and Device Information (`2a24`-`2a28`) values are GATT reads (`RING.md`). Proposal: `suspend fun read(ch: CharId): ReadResult` (`Value(bytes)` | `Failed(WriteStatus)`). `SimGattLink.read` already has this shape as `SimRead`.
- DONE in P3: injectable `G2DriverConfig.sleep` (fix 11 reproduced in `DozeOnSimTest`).
- NOTE (:device:g2): `ConnectOpts.notify` is one set per `LinkPolicy`, but the G2 lenses may differ: the file service (7402) is used on the right lens only. If the left lens lacks it, its connect returns `MissingCharacteristics`. Proposal: `LinkPolicy.connectFor: Map<LinkId, ConnectOpts>` (default: `connect` for every link). Unverified which lenses expose 7450.
- DONE in P3 for `LinkMetric` (`G2DriverConfig.metrics`, I38); `TuneStatus` still goes to the log only.

## P2 dependency requests

Pending the user's decision (the integrator did not approve it; the line is in the build because the Android
unit tests cannot compile without it).

- P2 dependency request (:platform:android, test only): `org.jetbrains.kotlin:kotlin-test-junit` (Apache-2.0, part of kotlin.test) and through it `junit:junit` 4 (EPL-1.0, test classpath only, never shipped; already in the Gradle cache). Android unit tests run on JUnit 4. Added to `platform/android/build.gradle.kts` as `testImplementation(kotlin("test-junit"))`; remove it if not approved and the JVM tests of the Android adapter cannot run.

## P5 dependency requests

- P5 dependency request (server/stocks-proxy, D33, not shipped in the apps): Python `flask` 3.1.3 (BSD-3-Clause),
  `yfinance` 1.8.0 (Apache-2.0; pulls pandas BSD-3, numpy BSD-3, requests Apache-2.0), `gunicorn` 27.0.1 (MIT, the
  production server in the Dockerfile and systemd example), `pytest` 9.2.0 (MIT, tests only). Pinned in
  `server/stocks-proxy/requirements*.txt`; Stooq is read with the standard library.
