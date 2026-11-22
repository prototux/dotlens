# Decisions

Each entry: date, decision, why, alternatives rejected. The full reasoning is in PLAN.md; the user (the
architect) owns architecture, data model, dependencies, public formats and security.

## 2026-11-22 Plan approved

| # | Decision | Why | Rejected |
|---|---|---|---|
| D1 | GPL-3.0-or-later; new repo, v1 code ported | User's choice (Apache-2.0/MIT acceptable if a dependency forces it); v1 is the user's own MIT code | Evolving v1 in place |
| D2 | GitHub Actions; repo stays local, nothing pushed until the user says so; minSdk 31 | Full suites never run on this VM | Codeberg/Woodpecker, own runner |
| D3 | Stack: Kotlin 2.4 KMP (JVM + Android only), Compose Multiplatform, Wire, Ktor on OkHttp, SQLDelight, ktoml, bluez-dbus + dbus-java, own Android GATT layer, liblc3 JNI, Nordic DFU, Doto + Hanken Grotesk | Licences GPL-compatible; Kotlin/Native would cost GBs of disk | Kable (desktop JVM experimental), Koin, Room, pbandk, SimpleBLE (BUSL) |
| D4 | Modules as in README; features see interfaces only; one HTTP client; ports only where a second implementation exists | Keeps features independent of BLE, HTTP and generated types | Ports for everything; `driver.send` everywhere |
| D5 | TOML config (v1 keys + schema_version), TOML protocol manifest, JSON vectors and reports, zip export | Human-editable; v1 config import | JSON config |
| D8 | Even-cloud switch OFF by default, enforced in :core:net (DNS hook + interceptor) + architecture test; OS-level filter optional (P9) | Requirement: fully disconnected by default | OS-level only |
| D12 | No onboarding flow: the app pairs and authenticates a freshly reset G2/R1 itself | User: the glasses can be reset to pair with either app | Capturing the official onboarding |
| D13 | Docker images and build cache cleared (2026-11-22, 15.7 GB); Go module cache may be cleared if needed | Disk was at 16 GB free | Deleting Android system images |
| D16 | Even AI on Even's cloud scheduled in P9 | User request | Leaving it out |
| — | Build without captures; captures become optional checks after V1 | User has little time | Capture-first plan |
| — | Framebuffer intent: if a firmware ever allows real-time drawing on the G2, it becomes a second RenderSurface implementation. No interface until then | Avoid speculative layers | A FramebufferSurface now |

Later decisions (plug-in API, data model tables, security policy, permissions, sync scope, map tiles,
font, ring DFU on desktop, unknown-frame log, offline AI, product name) follow the plan's
recommendations (PLAN.md §8) until the phase that needs them.

## 2026-11-22 Build setup

- Gradle 9.9.0, Kotlin 2.4.21, AGP 9.5.1 (already cached), Compose Multiplatform 1.12.2, Wire 7.2.2,
  Ktor 3.6.1, SQLDelight 2.4.1. Bytecode target JVM 17; runs on the system JDK, no toolchain download.
- All Gradle plugins live on the build-logic classpath; modules apply `ne.kmp` (JVM + Android) or
  `ne.jvm`. Shared modules use the `com.android.kotlin.multiplatform.library` plugin required by AGP 9;
  :platform:android stays a plain Android library because it will build liblc3 through CMake.
- Package root `net.prototux.nothingeven` (codename; a neutral product name comes before any release).

## 2026-11-22 P1 integration (crew decisions inside the agreed design; the user may overrule any)

| # | Decision | Why | Rejected |
|---|---|---|---|
| I1 | Connect retries: the adapter runs `ConnectOpts.attempts` and reports all of them in `ConnectResult.Failed.attempts`; the engine only tops up to `attempts`, then recovery retries every 10 s forever | No retries multiply; a one-shot adapter reports 1 and the engine loops | Retry loop only in the engine (BlueZ adapter already had one) |
| I2 | Heartbeat and probe frames skip the ack gate (wait only for the writer); Content and Init frames wait for the previous ack; a queued probe goes first | A wedged content ack must not starve the watchdog | One gate for all frames |
| I3 | An acked probe abandons older missing acks as `Failed(WriteStatus.Failed(null, ACK_ABANDONED))` | No interface change; `FrameOutcome.AckLost` is the cleaner option, left to the user | Keeping them outstanding |
| I4 | No probe for the current mode: bad ticks are reported, never torn down | A teardown without a probe would be a guess | Teardown on bad ticks alone |
| I5 | (Init part replaced by I15.) Failed init step -> Error (fix 10); failed revive step -> rate-limited recovery; 10 s limit counts from the start of the previous connect cycle | Init failure means wrong device/state; revive failure is transient | Same handling for both |
| I6 | Link loss / Error / Stop end queued frames with `LinkLost` / `Failed(NotConnected)` / `Cancelled`; frames before Ready are queued; during revive only Init frames go out | Callers always get an outcome | Dropping queued frames silently |
| I7 | Heartbeats on one grid anchored at the first Start (`anchor + offset + k*period`) | Keeps the L->R 2 s stagger when lenses become ready at different times | Per-link timers from Ready |
| I8 | An input > 2 s past the last deadline is a host stall and extends the probe window (2 s is ours, unverified) | Phone Doze must not fail our own probe | Ignoring stalls |
| I9 | Packets larger than MTU - 3 fail as `TooLong` before any write | Fails loudly instead of a truncated ATT write | Letting the adapter truncate |
| I10 | 2.4.1 oneofs: brightness and head-up are sent as one member per message (auto switch, then level if manual; head-up switch, then angle) | A decoder keeps only the last oneof member, so v1's combined frame set the level only | v1's combined frame |
| I11 | Golden vectors that contradict the 2.4.1 types are kept and marked: weather/stock doc examples (double) are `schema_mismatch`, v1's brightness frame is decode-only; auth/ring are plain Wire messages now (bool) | Vectors stay sourced data; the test states what the decoder must do with them | Editing the bytes to match |
| I12 | SID 48 is `UI_TERMINAL_APP_ID` (2.4.1), so the prelude's `30-20` init is on the terminal service; four 2.4.1 services added to the manifest | 2.4.1 SID enum | Keeping "svc30" |
| I13 | The sim takes the GATT UUIDs and AA codec from :device:g2 and decodes payloads by hand | UUIDs/framing have no independent truth to check; the payload schema does | A copied UUID table (it had drifted: file chars were under 5450, the driver uses 7450) |
| I14 | `ne sim-demo` runs in real time, not virtual time | No test library on the CLI classpath; shows real coroutine timing | kotlinx-coroutines-test in main |

## 2026-11-22 P1 review fixes (crew decisions; the user may overrule any)

| # | Decision | Why | Rejected |
|---|---|---|---|
| I15 | Replaces I5 for init: a failed init is retried through the rate-limited recovery `LinkPolicy.initRetries` (2) times, then Error. `AdapterUnavailable` recovers rate-limited (cause `ConnectFailed`) instead of Error. Error stays for MTU and missing characteristics | One lost reply or a Bluetooth toggle parked the lens until the driver restarted; nothing sends Start again | Error on the first failure (I5); the host re-sending Start on adapter events |
| I16 | Watchdog: a frame cancelled while waiting for its ack (a request timeout) counts as outstanding from its issue time until any ack arrives | Every G2 native request times out at 5 s, so 6 bad ticks of 3 s never happened and a dead slot was never probed | A periodic acked liveness request (more traffic) |
| I17 | G2Host acks the engine only for a matched request (unmatched keys are a host metric); engine ack key = `(sid shl 8) or msgId`, file acks `0x10000 + phase`; msgIds run 1..255, skipping 0 | Unsolicited non-notify frames carry glasses counters in f2 (G2_BLE_PROTOCOL.md §10, §11); proto3 omits a msgId of 0, so its reply could not be matched | Reading an absent f2 as 0 |
| I18 | Connect, MTU and disconnect run in engine order on one queue per lens; BlueZ `disconnect()` ends the session before calling BlueZ | A recovery emits Disconnect and Reconnect together; bluetoothd signals Connected=false after the Disconnect reply | The engine waiting for a DisconnectDone input (interface change) |
| I19 | DEVICE_INFO init/revive step is best effort; the native probe is a time sync (`80-20` 0x80) | §10 reads the basic-info reply's f2 as a glasses counter; the time sync is acked on `80-00` (§4) | Matching device info by service and command |
| I20 | RING_CONNECT_INFO carries the ring MAC little-endian; v1's display-order vector is kept as decode-only (I11 rule) | Every captured ring MAC from the glasses is little-endian (PROTOCOL_NOTES.md §0x91-00, §4 step 11) | v1's display order |
| I21 | Notification port: after a timed-out file phase the next transfer starts 5 s (`LATE_ACK_WINDOW`) after the timeout; a revive ends the wait | Blocking until a reconnect stopped notifications for good on a stable link | Rejecting until a revive (old); transfer tags (the file protocol has no id) |

## 2026-11-22 P1 leftovers (decided by the user)

| # | Decision | Why | Rejected |
|---|---|---|---|
| I22 | `dbus-java-transport-junixsocket` 5.2.0 (MIT; junixsocket 2.10.1 Apache-2.0) at runtime in :platform:desktop. logind inhibitor `sleep`/`delay`: `SleepGuard` disconnects on PrepareForSleep(true) within 3 s (`DISCONNECT_BUDGET`, logind's InhibitDelayMaxSec is 5 s), drops the lock, reconnects on PrepareForSleep(false). Idle and suspend are never blocked | Only that transport passes the fd `Inhibit()` returns; a clean disconnect beats a link dying mid-suspend | `idle`/`block` (blocked automatic suspend while connected) |
| I23 | `FrameOutcome.AckLost` for acks abandoned after an acked probe (replaces I3's `Failed(WriteStatus.Failed(null, ACK_ABANDONED))`); G2Host maps it to `G2Reply.TimedOut` | Callers can tell "no answer on a live link" from a write failure | Keeping the Failed detail string |

## 2026-11-22 P2 integration (crew decisions inside the agreed design; the user may overrule any)

| # | Decision | Why | Rejected |
|---|---|---|---|
| I24 | The screens' `AppSettings` are the one source for features, providers and the net policy (`ui/graph/live/SettingsBridge.kt`, `SettingsProviders.kt`); they stay in memory. Mapping `AppSettings` to and from the TOML `AppConfig` is left to the user (data model). Cleartext is allowed to the hosts of `http://`/`ws://` endpoints the user entered (D9 "user-listed hosts") | Two sources (UI + config.toml) would push conflicting allow-lists; the mapping is a data-model call | Features reading config.toml while the UI edits memory |
| I25 | `LiveDevices`, `GlassesSession`, `LogDiagnostics`, `MemorySettingsStore`, `NetEndpointTester`, `SharedClients` live in `:ui` (`ui.graph.live`), generic over `GlassesDriver`; both apps wire them. Android runs sessions in `LinkService` (wake lock), desktop in the app scope | One device backend for both apps without a new module; `:ui` already depends on `:core:features` | A new shared module (architecture change); duplicating 200 lines per app |
| I26 | `MenuPort` + `NativeApp` in :core:device, `DashboardPort.clearAll()`; `G2MenuPort` implements `MenuPort` (names map 1:1 to `G2MenuApp`). One `FeatureId` type (:core:net) for features and the net policy | The features writer's proposal; one id for policy and config tables | A separate `DashboardClearPort` key; two FeatureId types |
| I27 | Each OkHttp-backed Ktor client gets its own `Dispatcher` (shared connection pool) | Closing one Ktor client shut the shared dispatcher down and broke every other client (EgressTest) | One shared OkHttpClient as-is |
| I28 | The sim acks the c5 file payload `01 00` and not BEGIN (PROTOCOL_NOTES.md handshake), matching the driver | The old sim order made the allow-list push time out whenever another feature's frame was queued | Changing the driver to wait on BEGIN |
| I29 | Android app adds `INTERNET` and a launcher `<queries>` (allowed-apps list); cleartext stays blocked by Android's default network security config until D9 | Providers need the network; package visibility hides apps on Android 11+ | `QUERY_ALL_PACKAGES` |
| I30 | Writer decisions accepted pending review: wake lock also in Connecting/Recovering; no MTU retry in the Android adapter; priority/PHY outside the GATT op queue; secret file format v1 (SHA-256 file names, AES-GCM, name authenticated); notifications off by default and forwarding nothing until apps are allowed; one dashboard push per widget; `NetPolicy` a class with a 4th verdict `BlockedCleartext`; Even's two tailnet hosts blocked by name | Recorded in the writers' code KDoc; each is reversible | — |

## 2026-11-22 P2 review fixes (crew decisions; the user may overrule any)

| # | Decision | Why | Rejected |
|---|---|---|---|
| I31 | Changes PLAN §2.2 fix 17: the EvenHub keepalive `e0-20 f1=12` goes out every 5 s on the right lens in both modes. Hub mode keeps the acked `HUB_KEEPALIVE` (watchdog signal); Native mode sends `HUB_SESSION`, the same frame without waiting for an ack | v1 hardware correction (PROTOCOL_NATIVE.md §2.2, v1 README "Heartbeat", `session.py` `_hub_keepalive_loop` with `wait_ack=False`): while it is quiet the firmware drops the EvenHub session and refuses SID 0x01 dashboard pushes. An acked one would make Native liveness depend on it | Keepalive only with a page up (fix 17 as written); acked in Native mode |
| I32 | Replaces I30's "wake lock also in Connecting/Recovering": held while a lens is up or in setup (Ready, Probing, Negotiating, Reviving); when every active lens is Connecting/Recovering, only for `RECONNECT_AWAKE` (2 min, ours) per down stretch, then released until a lens comes up or the link stops. **Pending the architect**: a long-lived `autoConnect` connectGatt or an alarm-driven retry would reconnect without the CPU awake | The engine retries forever, so glasses off or out of range held a no-timeout PARTIAL_WAKE_LOCK all night | No bound (I30); releasing at once on loss (slow reconnect after short dropouts) |

## 2026-11-22 P3 integration (crew decisions inside the agreed design; the user may overrule any)

| # | Decision | Why | Rejected |
|---|---|---|---|
| I33 | `G2RingPort` (`RingRegistrationPort`, :device:g2) sends RING_CONNECT_INFO (80-20 cmd 6, MAC little-endian per I20) and replaces the init sequence's ring step, so the ring registered at run time (else the paired one) is re-sent on every init and revive. `R1Driver.registerWith` finds it through `glasses.port(RingRegistrationPort)`. The sim records cmd 6 and acks it | A ring registered while the glasses were down, or changed at run time, must survive reconnects (fix 15) | Registration only at init from the pairing; the 0x91 relay (unverified which one current firmware needs) |
| I34 | `InputFeature` owns the shortcut matrix and dominant hand (keys `shortcuts`, `dominant_hand`) and sends it on every connect even when the port shows it; `SettingsFeature` drops both keys. The UI's matrix card still applies through `SettingsPort` directly; the settings bridge gives the input feature no keys, so only one path sends | The G2 never reports its shortcuts, and two features sending the matrix would race | Keeping it in SettingsFeature (it skips values the port already shows) |
| I35 | Input model: :core:device gains TripleTap, PressHoldLeft/Right and the AI kinds ShortLongPress, LongLongPress, Menu. `G2Gestures` marks only single and double tap as forwarded by stock firmware; every other cell is configure-only and no feature may depend on it (expectbugs §5). Only long press is settable (`APP_Send_Shortcut_Setting`, one touchpad + ring); tap-then-long-press is fixed to the menu. An event code unknown to the schema decodes as `Other(code)`, never as a tap | 2.4.1 strings and schema; Wire's enum default turned custom firmware's code 11 into a click | Sending the older gesture-control message (operationType numbering unknown until C6) |
| I36 | Android: `LinkSupervisor` runs `session.ring` (restart without a glasses error, counted for the wake lock through `WakePolicy`) and `session.runGlasses()`; desktop `GlassesSession.run()` runs both. The session-to-ring map and `GlassesHost.ringFor` are gone. **Pending the architect**: whether a connected ring alone should hold the wake lock | One ring driver per session, run once; the supervisor owns Android's power policy | Running the ring both in the session and in the supervisor (two runs of one driver) |
| I37 | Both apps build `R1Driver` per backend with `RingHealthStore.NONE`; the UI keeps the session's health and battery history in memory. GATT reads (battery, DIS) only on the sim (`simGattRead`) until `GattLink` has a read | Persistence is the D7 data-model call; the interface request is still open | A provisional table in :core:data |
| I38 | Link metrics: `LinkMetricRecorder` (non-blocking, drops the oldest line when the writer lags) behind `G2DriverConfig.metrics`, JSON Lines format v1 (`LinkMetricJson`), two rolling files capped at 10 MB (ours) per platform; Android exports to Downloads through MediaStore. **Format pending the architect** | Closes the P1 metrics-sink request for the H2 checks without a new interface on `GlassesDriver` | `GlassesDriver.metrics: Flow` (interface change) |
| I39 | `LinkSupervisor`'s kept-links flow emits the current links synchronously before `combine` | Through `combine` the first Starting summary arrived after an immediate driver failure and hid it (P2 test `aCrashedDriverIsRestartedAfterTheDelay` failed) | Changing the test |
| I40 | `ne sim-ring` runs in real time (I14) with a ring idle time of 8 s, above the driver's first 5 s back-off | With 3 s the woken ring was asleep again before the reconnect, which is the sim's model, not a driver bug | Shortening the driver's back-off for the demo |
| I41 | `R1Driver` keeps a connect pending: a 30 s window that runs out (measured with `R1DriverConfig.timeSource`) is followed by the next at once; the 5-60 s back-off applies only after a lost link or a connect that failed before its window ran out | With a pause after every quiet window the driver was deaf 60 s in every 90 s, so a ring awake for less than that was never caught (review finding); the R1's idle timeout is unknown. On BlueZ a ring unknown to the adapter now gets back-to-back discovery windows | Capping the pause at a few seconds (still deaf, and still guessing the wake time); an unbounded connect (needs the adapters to keep their client open, I32) |
| I42 | While pairAuth goes unanswered (another app holds the ring) `R1Driver` reports `Recovering`, not `Reviving` | `wakeNeed` counts `Reviving` as setup and holds Android's wake lock, so the official app holding the ring kept the CPU awake all night (review finding); `Recovering` gets the bounded budget. The notification then reads "ring reconnecting"; the details keep `HeldByAnotherApp` | Making `WakePolicy` ignore the ring's `Reviving` (the ring's state would still claim setup) |

## 2026-11-22 Architect decisions after P2

| # | Decision | Why | Rejected |
|---|---|---|---|
| D25 | App settings persist in config.toml through ConfigStore (screens read and write it); no separate settings file | One human-editable file, export/import between phone and desktop | Settings in the database; a separate settings.json |
| D26 | Android reconnect: hand a pending autoConnect connection to the Bluetooth stack while the glasses or ring are unreachable; no wake lock while waiting, wake lock only while linked. Replaces I32's 2-minute bound | Best battery; the stack reconnects while the CPU sleeps | 2-minute bounded wake lock; alarm-driven retry |
| D27 | JUnit 4 (EPL-1.0) approved as a test-only dependency | Never shipped; Android unit tests need it | Rewriting the tests without it |

## 2026-11-22 P4 integration (crew decisions inside the agreed design; the user may overrule any)

| # | Decision | Why | Rejected |
|---|---|---|---|
| I43 | One set of audio types: :core:device `Pcm16k` (samples), `PcmChunk`, `AudioIn`, `AudioOut`. :core:providers carries them as little-endian bytes through `audio/PcmBytes.kt` | Two writers defined their own; the mics, players, STT/TTS and lapin must share one | The providers' byte-based copies plus a bridge in :core:features |
| I44 | Even AI keeps its own turn model (`evenai/backend` seams: tools per turn, `Confirm` with a deferred). :core:providers types are adapted: `LlmProvider.forTurns()`, `LinkedAssistant` for lapin (link offers the first turn's tool specs and calls the running turn's tools; a different tool list relinks; 5 s online wait, ours; a failure before the question is `Unreachable`, so the fallback works). **Pending the architect**: `AssistantBackend` in :core:providers differs from PLAN §2.1 (tools in `connect()`, `confirm()`, `status`) | Lapin declares tools once per link in `hello`, while cards are per turn; rewriting 3k lines of feature code for the provider shapes was riskier than two adapters | Replacing the feature's seams with the provider types |
| I45 | The glasses mic is a port: `MicPort` (:core:device) with `hub` (armed, cmd 15) and `native` streams. `G2Driver` builds `G2Mic` only with `G2DriverConfig.lc3`; `G2Host` routes `…6402` notifies before the AA reassembler; `AUDIO_NOTIFY` is subscribed on both lenses; Hub revive runs `G2Steps.MIC` after `HUB_RELAYOUT`. Even AI listens on `MicPort.native` with `FallbackAudioIn` (moved to :core:device, pure logic) to the phone/desktop mic. **Pending the architect** (new public port) | Features find every capability through ports; a driver property would need casts in :ui | A `G2Driver.microphone` property |
| I46 | `DbHistoryStore` (:core:features) stores an Even AI turn as `ai_turn` records (`ask`, `reply`, `prompt` = the `AiPrompt` name) sharing `turn_id`; saving replaces the turn's records; turn ids are `max(turn_id) + 1` plus an in-memory counter for ids not saved yet. New queries only, schema still 1. SQLDelight row classes generated into `core.data.db.sql` | The feature's history is turn-level, the table record-level; `suggestion` clashed with the domain `Suggestion` class | A second table; renaming the domain class |
| I47 | config.toml (still schema 2, not released): `[even_ai]` gains `auto_exit_s`, `suggestion_sources`, `search_engine_url`, `speak_replies`, `system_prompt`; new `[providers]` `selected = ["kind=id"]`, `values = ["kind.id.key=<json>"]` for provider fields without a typed home (typed sections keep `base_url`, `model`, `[lapin] url`...). An Endpoints-card edit and a Providers-screen edit of the same key: the one that differs from the saved value wins. **Pending the architect** (file format) | D25 needs the Providers screen persisted; the `key=value` list shape is the one `app_names` already uses, and JSON keeps the value type | A ktoml map table (support unverified); persisting only typed keys (the screen would lose temperature, prompts...) |
| I48 | Secret names: an `api_key` of the llm/stt/tts/translate/search/weather kinds keeps the v1 import name (`llm.api_key`...); any other secret field is `providers.<kind>.<id>.<key>`. A store that cannot be read (passphrase file locked) leaves the secret out and logs only the key name | v1 import already writes the section names | One scheme for all (breaks imported keys) |
| I49 | `ProviderBuilder` gives each provider its own client (`SharedClients` keyed by the provider's id inside `FeatureHttp`) | Caching by feature id gave every provider of a feature the first one's `configure` block (lapin needs WebSockets, the LLM its timeouts) | One client per feature |
| I50 | A typed question goes through `EvenAiFeature.ask` while the feature runs on glasses, else through `PhoneAsk` (same backends, fallback and history, no device tools); `ne ask` uses `PhoneAsk` with in-memory history | The test box and `ne ask` must work without glasses | Refusing without glasses (the feature's old behaviour) |
| I51 | Config files: desktop `$XDG_CONFIG_HOME/nothingeven/config.toml` (else `~/.config/…`), Android `filesDir/config.toml`, read with `runBlocking(IO)` when the graph is built; `ConfigTransfer` is not wired (export/import say Unsupported) | XDG: config in the config home, data (db, pairing, secrets file) in the data home | Config under the data dir |
| I52 | The desktop secrets file's passphrase is asked only on a terminal (`System.console`); started without one the file stays locked and providers run without keys | No dialog exists yet; never put the passphrase in env or logs | A passphrase environment variable |
| I53 | `R1DriverConfig.read` defaults to `LINK_GATT_READ` (`GattLink.read`); `SimGattLink.read` implements the interface; `simGattRead` is gone. The desktop ring runs in `RestartingRing` | Closes the P1 read request on every stack | Keeping a sim-only read |
| I54 | Android phone mic is wrapped in `ForegroundMic`: records only after `MicForeground.begin()` succeeds, else fails with `AudioException` (the fallback then reports it) | In the background Android records silence without the microphone FGS type | Recording anyway |
| I55 | Test expectations fixed (not weakened): `KtorLapinSocketTest` times out on real time (Ktor runs on real dispatchers, virtual time fired first); `EvenAiMessagesTest` compares int32/int64 fields one by one; `G2LinkConfigTest` expects `MIC` after `HUB_RELAYOUT` (I45); `ProvidersModelTest` states the list type | Each failure was the expectation, not the code | Dropping the tests |
| I56 | Builds stop the Gradle and Kotlin daemons after every heavy run | Daemons outlived their heavy.sh cgroup (4.8 GB of a 5 GB cap) and starved the next run's `cc` in memory reclaim (liblc3 took 15+ min) | Keeping daemons warm |
| I57 | From the platform writer, **pending the architect**: after the last live link drops the wake lock stays up to 15 s (`RECONNECT_HANDOFF`), and a pending autoConnect the stack completes with nobody waiting gets a 60 s timed wake lock (`StackWake`) | Without them a reconnect that starts with a disconnect could wait for the next phone wake-up (D26 says no lock while waiting) | Strict D26 |
| I58 | `SecretStore.read(key)` (default = `get`): null only when the store knows the secret is absent, else `SecretStoreUnavailableException` (keyring locked or gone, passphrase declined or wrong, I/O or Keystore error). `get` stays lenient (logs, null). Android: a secret failing its GCM check or format is lost for good and reads as absent. `LapinIdentityStore` uses `read` and generates an identity only on a certain absence; one `LapinIdentityStore` per `LapinFactory` (one per SecretStore) | A dismissed unlock prompt regenerated and overwrote the approved lapin token (P4 review). A small public-interface addition: **for the architect to confirm** | `contains()` (two calls, still racy); `Result` return (every caller changes); throwing from `get` (every provider would need a catch) |
| I59 | `[even_ai] save_history = false`: `OptionalHistoryStore` sends sessions started while it is off to a `MemoryHistoryStore` (ids from 2^38, below the pager's record-id limit) and the rest to the database; a session stays where it started; the glasses' list merges both | v1 skipped `append_history` when off; the session still needs its turns as model context and for the glasses' pages | Choosing the store once at start (a later toggle would need a restart); dropping writes (no context) |
| I60 | v1 import keeps the current `[providers]` and every NothingEven-only `[even_ai]` key; only `backend`, `lapin_fallback`, `save_history` come from v1 | D25: settings already in config.toml survive an import | Replacing `[even_ai]` wholesale |

## 2026-11-22 Architect decisions for P5-P8

| # | Decision | Why | Rejected |
|---|---|---|---|
| D28 | Navigate: own routing (Nominatim + OSRM/Valhalla, own tiles) plus hand-off to OsmAnd (official AIDL navigation API) and CoMaps (parse its navigation notification: distance + street, maneuver from the icon, no ETA) | OsmAnd is the only app with a stable guidance API; CoMaps is the user's second choice | Vela Maps: no API or intents today (feature request upstream instead) |
| D29 | Notes/QuickNote back-ends, user-selectable: Markdown folder picked by the user (SAF on Android, a directory on desktop), CalDAV VJOURNAL (jtx Board compatible), local database | Android has no standard notes store; Fossify Notes has no API | Nextcloud Notes, Fossify Notes |
| D30 | QuickList back-ends, user-selectable: CalDAV VTODO directly (both platforms), Android tasks provider (OpenTasks contract / Tasks.org, synced by DAVx5), local database | User wants both with a switch | — |
| D31 | Search: SearXNG and OpenSERP, user-selectable | User runs OpenSERP | — |
| D32 | Translate: the user's LLM or LibreTranslate, user-selectable | User request | — |
| D33 | Stocks: a small self-hosted Python/Flask caching proxy in server/stocks-proxy (Stooq first, yfinance fallback) and a matching provider | yfinance breaks when Yahoo changes; a cache survives blocks | Calling Yahoo from the phone |
| D34 | Terminal: the app is a client of Even's even-terminal server (HTTP + SSE, docs/specs/even-terminal-api.md) and drives the G2 Terminal app. Wire protocol only: even-terminal has no licence, nothing is copied | User uses even-terminal | lapin-backed sessions |
| D35 | Firmware download (latest or a chosen version) from Even's servers is allowed with the cloud switch off, only after a warning naming Even's servers that the user confirms; flashing needs a separate OK | Updates need Even's servers | Blocking it behind the switch |
| D36 | Plugins: our own plugin system plus Even Hub app compatibility (WebView + bridge onto EvenHub messages), Android first; desktop later through KCEF | Keep existing Hub apps | Desktop KCEF now (~100-115 MB) |
| D37 | Never launch an Android emulator on the build machine (it freezes the VM); Android is tested with JVM unit tests and on the user's phone | User instruction | — |
