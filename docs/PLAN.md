# NothingEven: merged plan (revision 2)

Status: plan only; nothing built or run. Spine = the hardware-risk-first proposal; grafts from the other two are
marked **[A]** (extensibility-first) and **[V]** (user-value-first). Paths: `v1/` =
`evenapp-v1/evenapp/`, `V1D/` = `v1/docs/`, `SP/` = this session's scratchpad.
Every dependency, public interface, data model and file format below is a **proposal** for the user to approve in §8.
Nothing in §0 is settled until its §8 decision is taken.

## 0. Conflicts between the three proposals (resolution PROPOSED; confirmed by §8)

| # | Conflict | Proposed | Why | §8 |
|---|---|---|---|---|
| C1 | Phase order: ring first (Risk) vs daily-driver apps first (Value) vs link → menu → AI (Arch) | Value's ordering on Risk's spine | Calendar, notifications, menu and settings formats were verified on hardware by others (MentraOS + captures, `v1/README.md:51`); they are the cheapest proof after the link. Weather/stocks/news widgets and clear-all are only schema-exact, so they are captured (C9/C10) before being trusted. Ring moves to P3 with the input matrix, which needs the same captures. | D11 |
| C2 | Features call `driver.send(sid, msg)` (Risk/Value) vs typed Ports for everything (Arch) | Ports only where a second implementer exists; G2-only apps use a thin G2 facade | A Port stops regenerated protos rippling only if its shape is device-neutral. Capabilities a G1 or the render path could share (text, notification, Even AI, teleprompt, dashboard, settings) get Ports; Conversate, Translate, Navigate maps, QuickList, Notes, Terminal, Menu are G2-only and a Port would duplicate generated types. | D4 |
| C3 | Ktor engine: CIO (Value) vs OkHttp on both targets (Arch/Risk) | OkHttp both | The Even-cloud blocklist needs a DNS hook plus an interceptor; CIO has no DNS hook. Enforcement **depth** (app hooks vs OS-level filter) is a separate decision. | D3, D8 |
| C4 | Proto layout: per-APK dirs (Risk/Value) vs one `proto/g2/` tree + manifest (Arch) | Arch, plus raw text snapshots per APK | One tree keeps Wire codegen simple; firmware differences live in the manifest; `snapshots/<ver>/{messages,enums}.txt` lets `proto-diff` diff versions. | D5 |
| C5 | Module count: 14 (Arch) vs 12 (Risk/Value) | 13 modules, device drivers in their own modules | `:core:device` holds interfaces only; G2 wire + driver + link policy live in `:device:g2`, so an optional `:device:g1` sits beside it, not inside G2 code. Capture tooling moves to `:tools:` (JVM) and out of the shipped app. | D4 |
| C6 | Capture tooling: none (Arch/Value) vs `ne capture/guide/hwcheck` JVM CLI (Risk) | Risk | v1 was never confirmed on hardware ("pretty much nothing works", `v1/README.md:69-71`); captures are the critical path. | — |
| C7 | Even-style font: Space Grotesk (Risk) vs Hanken Grotesk (Arch/Value) | Hanken recommended | Both OFL; Hanken is the closer neutral grotesk. | D20 |
| C8 | Plug-in model: compile-time registry (Arch/Risk) vs also an external TCP/JSON bridge (Value) | Compile-time now | A runtime bridge is a new public interface and security surface. | D6, D18 |
| C9 | Android emulator: "through the queue" vs none | None | BLE needs real hardware; the phone is reached over `adb`. | — |
| C10 | Even AI "EvenCloud" backend (Value) vs leaving Even AI cloud out (Arch) | Deferred | It needs the jarvis API and `EvenSignature` re-implemented, with no requirement driving it. Built only if D16 selects it. | D16 |
| C11 | Phase sizing: three L phases (Arch) vs one L with nine features (Risk) | Split: daily-driver set (P2), AI/voice set (P4), the rest (P5) | Each set gets its own captures. | D11 |

## 1. Summary

1. The biggest risk is the link and the stock firmware's behaviour, not feature code. Order: capture kit → stable link on Linux and Android with all 18 g2cc behaviours rebuilt → daily-driver apps → ring and input → Even AI and providers → Conversate and the remaining native apps (incl. Notes, Terminal, Navigate maps) → UI → firmware → future-proofing.
2. One Kotlin Multiplatform core, **JVM desktop + Android only** (no Kotlin/Native, no `~/.konan`), so the build fits 16 GB of free disk and the one-heavy-job queue. Protocol and link logic is sans-IO with an injected clock: simulator, replay, tests and both apps run the same code.
3. The firmware draws the glasses UI; we feed the native apps through a G2 driver built on **Wire-generated protobuf** from the full re-extracted 2.4.1 schema (15 `*DataPackage`s incl. Note and Terminal). Unknown messages are kept and logged; capabilities are gated by firmware version and probes.
4. Everything the Even app does in 2.4.1 has a local, provider-swappable counterpart (§4b): STT, LLM, **TTS**, translation, **web search**, news, weather, stocks, calendar (ICS + **CalDAV** + phone), geocoding/routing + **map tiles**. Even AI from any STT/LLM, lapin or offline; Conversate rules → Laya (fine-tuned) → optional Jev, with insights, optional diarisation and a local Knowledge Base, measured A/B against Even's. Even's cloud is OFF by default and blocked at one choke point (depth per D8).
5. Firmware flashing stays gated: simulator first, ring same-version re-flash first, **no real G2 OTA frame of any kind before the C16 capture**, and nothing real without the user's explicit OK.

## 2. Module and architecture layout (proposed, D4)

Source sets: `commonMain`, `jvmMain` (desktop), `androidMain`. No `iosMain`, no `linuxX64`.

```
:core:link       commonMain  LinkEngine (sans-IO state machine, generic): write queue, ack gating, watchdog + probe,
                             recovery policy, metrics. Takes a per-device LinkPolicy + HeartbeatPlan + ProbePlan (§2.2)
:core:device     commonMain  interfaces only: GlassesDriver, RingDriver, Capabilities, GlassesEvent (ForwardedInput,
                             AiTrigger, Wear, Unknown), Ports [A], RenderSurface/ContainerSurface, UnknownLog, LinkPolicy
:device:g2       commonMain  G2 wire (AA envelope, CRC-16/CCITT, split/reassembly, 1-byte msgId 255->0, ring framing
                             CRC-32C/CRC-16-MODBUS), Wire codegen from proto/g2/*.proto + manifest.toml, G2Driver,
                             G2 LinkPolicy/HeartbeatPlan/ProbePlan, InitSequence, EvenHubSurface, G2 facade for G2-only apps
:device:g1       commonMain  OPTIONAL (P9): NUS dual-arm driver, 0x25 heartbeat plan; same LinkEngine
:core:features   commonMain  one Feature per native app: EvenAi, Conversate, Translate, Transcribe, Navigate, Teleprompt,
                             QuickList, Notes, Terminal, Dashboard, Notifications, Menu (+ Silent-mode toggle SID 266),
                             Settings, Health, Firmware; compile-time registry
:core:providers  commonMain  Provider SPI per kind (STT, LLM, TTS, Search, Translate, News, Weather, Stocks, Calendar,
                             Geocode/Route, MapTile, Decision, Embeddings, Diarisation) + Ktor impls: OpenAI-compatible
                             (chat, /audio/speech, /audio/transcriptions), lapin WS, Laya/Jev, rules, SearXNG, RSS,
                             Open-Meteo/OWM, Nominatim, OSRM/Valhalla, raster tiles (user server or OSM), ICS, CalDAV,
                             stocks JSON, LibreTranslate; Even-cloud impls only if D16 selects them
:core:net        commonMain  the ONLY HttpClient factory; NetPolicy (master switch + per-feature toggles + blocklist §2.4)
:core:data       commonMain  SQLDelight (AI history, sessions, KB chunks, notes, quicklist, scripts, unknown frames);
                             TOML config (v1 keys + schema_version) [V]; SecretStore interface; PairingStore
:core:sim        commonMain  GlassesSim (two lenses, right primary) + RingSim, fault injector, scenario scripts;
                             testFixtures: replay transport (feeds scrubbed capture frames into LinkEngine)
:ui              common      Compose Multiplatform screens + ThemeSpec (Material 3 / Nothing / Even-style), runtime switch
:platform:android            BluetoothGatt adapter, FG service + wake lock, Keystore SecretStore, mic (AudioRecord + LC3
                             JNI), AudioOut (AudioTrack), NotificationListener, CalendarContract, GPS, Nordic ring DFU
:platform:desktop            BlueZ D-Bus adapter, Secret Service keyring (file fallback, D9), javax.sound mic + AudioOut,
                             LC3 JNI, logind sleep inhibitor
:app:android  :app:desktop   thin entry points, one hand-wired AppGraph each (constructor injection)
:tools:capture (jvm)         btsnoop/btmon parser (ported from v1 python), frame timeline, scrubber, vector export
:tools:cli (jvm)             `ne capture|guide|hwcheck|replay|scrub|proto-sync`
tools/re/ (python)           v1 `pbschema.py`, `enums.py`, `extract_i18n.py` (MIT notice); `extract_new.sh` (written this
                             session, SP/apk/); new `proto-diff.py`; blutter pinned by commit; snapshots/<appver>/
```

Dependency rule (enforced by module edges + an architecture test): `:core:features` sees `:core:device`,
`:core:providers` interfaces and `:core:data`; never Wire, BLE or Ktor types. `:device:*` see `:core:link` and
`:core:device`. Only `:core:net` depends on a Ktor engine, and the architecture test bans `HttpClient`,
`java.net.URL`, `HttpURLConnection`, `java.net.Socket` and any third-party HTTP client outside `:core:net`
and `:platform:*` BLE code (§2.4). The UI observes `StateFlow`s only. A seam exists only where two real
implementations exist: `GattLink` (Android, BlueZ, Sim), `GlassesDriver` (G2; G1 optional), `RenderSurface`
(EvenHub containers only; the framebuffer intent is recorded in `docs/decisions.md`, no interface until firmware
allows), `AssistantBackend` (Pipeline, Lapin, Offline), `DecisionModel` (Rules, Laya, Jev), `AudioOut`
(Android, desktop).

### 2.1 Key interfaces (sketches)

```kotlin
// Platform seam: the only code that touches a radio. Status is always returned, never thrown.
interface BleCentral { fun scan(filter: ScanFilter): Flow<Advert>; fun link(addr: BdAddr): GattLink }
interface GattLink {
  val events: Flow<GattEvent>               // Connected, Disconnected(reason), Mtu(n), Phy(tx,rx), Notify(ch, bytes)
  suspend fun connect(opts: ConnectOpts): ConnectResult        // autoConnect, retry policy (fix 4)
  suspend fun write(ch: CharId, data: ByteArray, mode: WriteMode): WriteStatus   // fix 5, 10
  suspend fun requestMtu(n: Int): Int; fun tune(prio: ConnPriority, phy: PhyPref)  // no-ops where unsupported (fix 1-3)
}
// Sans-IO core, generic over devices: a pure function of inputs and time.
class LinkEngine(policy: LinkPolicy, heartbeat: HeartbeatPlan, probe: ProbePlan) {
  fun handle(input: LinkInput, now: Instant): List<LinkOutput> }
// LinkOutput: WriteFrame, Probe(kind), Reconnect(addr), Revive(steps), Metric, StateChanged

interface GlassesDriver {
  val model: GlassesModel; val caps: StateFlow<Capabilities>   // model + fw version (dev_infomation) + probes
  val status: StateFlow<GlassesStatus>                         // per-lens battery, wear, case, fw version
  val events: Flow<GlassesEvent>                               // ForwardedInput, AiTrigger, Wear(on), Unknown(sid, raw)
  fun <P : Port> port(key: PortKey<P>): P?                     // null = unsupported on this device/firmware; never faked
  suspend fun openSurface(spec: SurfaceSpec): ContainerSurface? // phone-drawn path (EvenHub containers)
}
// Input, two layers (G2_BLE_PROTOCOL.md §6.6; firmware executes shortcuts itself):
// (a) what the firmware forwards to the phone: e0-01 OsEventType, no source tag on list/text events
sealed interface ForwardedInput { Click, ScrollTop, ScrollBottom, DoubleClick, FgEnter, FgExit, SystemExit, ListSelect(c, idx), TextEvent(c, type) }
// (b) what the firmware is configured to do on each pattern (APP_Send_Gesture_Control, g2_setting):
data class ShortcutConfig(val source: Source /*touchpad L/R, ring*/, val pattern: Pattern /*from i18n keys incl. tapThenLong*/,
                          val action: ShortcutApplicationType, val dominantHand: Hand)
interface RingDriver { val status: StateFlow<RingStatus>; val health: Flow<HealthRecord>
  suspend fun registerWith(g: GlassesDriver) }   // ring DFU: `firmware.RingDfuEngine`, Android only at first (D22, D48)

// Ports [A]: only for capabilities a second implementer (G1, render path) could share:
// EvenAiPort, TextPort, NotificationPort, DashboardPort, TeleprompterPort, SettingsPort, OtaPort (firmware, P7), RawPort (debug).
// G2-only apps (Conversate, Translate, Navigate maps, QuickList, Notes, Terminal, Menu) use `G2Apps`, a thin facade
// in :device:g2 over the generated types; a Feature that needs it declares `requires(G2Apps)` and is off on G1.
interface EvenAiPort {
  suspend fun ask(turn: TurnId, text: String, replaceFrom: Int? = null); suspend fun reply(turn: TurnId, chunk: String, final: Boolean)
  suspend fun skill(card: SkillCard); suspend fun home(greeting: String, suggestions: List<Suggestion>); suspend fun exit()
  val requests: Flow<EvenAiRequest>      // HistoryPage(request), SuggestionConfirm, SkillAction/Cancel/Timeout, LongPress(short|long)
}

interface Feature { val id: FeatureId; val requires: Set<PortKey<*>>; val settings: SettingsSchema; suspend fun run(ctx: FeatureContext) }
interface ProviderFactory<C> { val kind: ProviderKind; val id: String; val evenCloud: Boolean; val schema: SettingsSchema
  fun create(cfg: C, http: HttpFactory): Provider }
interface SttProvider  { fun transcribe(pcm: Flow<Pcm16k>, o: SttOptions): Flow<Transcript> }   // Transcript may carry speaker ids
interface LlmProvider  { fun chat(r: ChatRequest): Flow<ChatDelta> }          // tool calls -> SkillCard
interface TtsProvider  { fun speak(text: String, o: TtsOptions): Flow<PcmChunk> }   // OpenAI /audio/speech, sherpa-onnx, lapin voice passthrough
interface AudioOut     { suspend fun play(pcm: Flow<PcmChunk>); fun stop() }        // phone/desktop speaker; the G2 has none
interface SearchProvider { suspend fun search(q: String, n: Int): List<SearchHit> } // SearXNG JSON, OpenAI-compatible tool; Even AI "Search engine" setting
interface MapTileProvider { suspend fun tile(z: Int, x: Int, y: Int): RasterTile? } // user tile server / OSM (usage policy, D14)
interface DiarisationProvider { fun label(pcm: Flow<Pcm16k>): Flow<SpeakerTurn> }   // sherpa-onnx offline, or STT with speakers
interface AssistantBackend { fun session(t: AiTrigger, mic: Flow<Pcm16k>, tools: DeviceTools): Flow<AssistantEvent> }
interface DecisionModel { suspend fun decide(state: String, q: Map<String, Question>): Map<String, Answer> }  // gate on answer_confidence/route
interface NetPolicy { fun decide(host: String, feature: FeatureId): Verdict }   // Allow | BlockedEvenCloud | BlockedOffline
interface SecretStore { suspend fun get(k: String): String?; suspend fun put(k: String, v: String); suspend fun delete(k: String) }
interface RenderSurface { val size: IntSize; val input: Flow<ForwardedInput>; suspend fun close() }
interface ContainerSurface : RenderSurface { suspend fun layout(c: List<Container>); suspend fun text(id: Int, s: String); suspend fun image(id: Int, bmp4: ByteArray) }
```

### 2.2 g2cc stability fixes: where each is implemented and how it is tested (req 2; behaviour from `SP/expectbugs_report.md` §2, no g2cc code)

| # | Fix | Where | Test | Note |
|---|---|---|---|---|
| 1 | MTU guard + retry + fail-loud | `GattLink.requestMtu` + `LinkEngine` | sim | Request 247 (`V1D/G2_BLE_PROTOCOL.md` §1.2); require ≥ max AA frame; retry once; `Error` state, never silent. Fixes v1 `GattDevice.kt:104` |
| 2 | Connection priority BALANCED | Android adapter `tune()` | adapter unit test (fake `BluetoothGatt`) | BlueZ: no knob, logged as unsupported |
| 3 | 2M PHY request | Android adapter `tune()` as a hint | adapter unit test | Stock capture shows 1M only; log actual PHY, never depend on 2M |
| 4 | autoConnect + 10×500 ms retry | Android adapter `connect()`; BlueZ: retry loop in `LinkEngine` | adapter unit test + sim (BlueZ path) | |
| 5 | Write failure ≠ disconnect | `WriteStatus` contract; `LinkEngine` changes state only on link loss | sim | v1 `G2Session.kt:317` force-drop is not ported |
| 6 | Serialized queue + pacing | `LinkEngine` outbox | sim | per-lens, adaptive gaps |
| 7 | Ack-gated image/content pacing | `LinkEngine` ack gate on msgId echo | sim | no fixed timer; cancellable from the feature |
| 8 | Multi-packet reassembly | `:device:g2` `Reassembler` | sim + v1 hex vectors | |
| 9 | App-level pairing, no OS bonding | `PairingStore` in `:core:data`; adapters never call `createBond()` | adapter unit test asserts no `createBond`; BlueZ: no `Pair()` | |
| 10 | Status-checked handshake | `InitSequence` in `:device:g2` aborts on the first failed step | sim | prelude verified against capture C1 |
| 11 | PARTIAL_WAKE_LOCK | `:platform:android` FG service; desktop: logind inhibitor | H2 Doze metric (no sim equivalent) | v1 had none |
| 12 | Watchdog, probe before recover | `LinkEngine`: N bad ticks → `Probe` → recovery | sim, both modes | **Hub mode** (an EvenHub page is up): probe = acked text re-push to a live container. **Native mode** (firmware-native apps, no Hub page): the keepalive is `80-00` sync_trigger; probe = an acked native request that is side-effect free. Candidate: `dev_infomation` get; which native requests are acked is read from C1, and the probe is chosen from that list, not guessed. Thresholds in `ProbePlan` |
| 13 | Recovery rate limit 10 s | `LinkEngine` | sim | |
| 14 | Direct reconnect to cached addresses | `LinkEngine` + `PairingStore` | sim | no rescan |
| 15 | Revive on reconnect, no teardown | `LinkEngine` emits `Revive(steps)`; `G2Driver` runs the list | sim, both modes | **Native mode** revive list: auth state check, ring registration re-send, notification whitelist, dashboard push, menu list, settings sync (each confirmed necessary from C1/C3 reconnects; a step is dropped when the capture shows the firmware keeps it). **Hub mode**: + container re-layout |
| 16 | No stuck flags | one explicit state enum, every transition tested | sim | |
| 17 | Heartbeat cadence | `HeartbeatPlan` (G2): `e0-20` 5 s while a page is up; `80-00` 15 s per lens, L→R 2 s stagger; 2.4.1 `heartbeatCfg` 130/132 when gated on | sim | timings from §9 and C1 |
| 18 | Scan race safety | adapters: first match wins, exactly one callback | adapter unit test (fake scanner, two adverts) | |

### 2.3 Schema-driven protocol (req 10) [A]

`proto/g2/*.proto` is the source of truth, **seeded from the full 2.4.1 extraction** `SP/apk/re-2.4.1/proto/messages.txt`
(326 messages, 15 `*DataPackage`s) + `enums.txt`, with field types taken from `V1D/protos/` where a message exists there
(27 files) and typed by hand elsewhere (`// typed-by-hand, unverified`). Hand-typed new files: `note.proto`
(`NoteDataPackage`: list, detail meta/pages, draft ASR/voice control), `terminal.proto` (`TerminalDataPackage`),
`onboarding.proto`, `dev_pair_manager.proto`. `proto/g2/manifest.toml` maps each SID to its package, `*DataPackage`,
command enum, heartbeat command and minimum firmware; the G2 driver builds its dispatch table from it.
Pipeline: `tools/re/extract_new.sh` → blutter (**pinned commit** recorded in `tools/re/VERSIONS`) → `pbschema.py` /
`enums.py` / `extract_i18n.py` → `snapshots/<ver>/` → `proto-diff.py` (names and field numbers vs `proto/g2`) → delta
report → hand-merge → Wire regeneration. **Failure mode recorded:** blutter SIGSEGV'd on 2.4.1 (only the constant pool
survived); `proto-diff` therefore has a pool-only mode and reports "types unavailable" rather than failing. Known gap:
`pbschema.py` emits names and numbers but no types; extend it to read Dart `PbFieldType` constants. Wire keeps unknown
fields; unknown SIDs/commands go to the `unknown_frame` table (raw, SID, fw, time; capped, exportable as vectors).

### 2.4 Even-cloud switch enforcement (req 8, DECIDED off by default; depth D8)

- **Blocklist** = domain suffixes `evenrealities.com`, `even-realities.com`, `evenreal.co`, `evenis.co`, `ev3n.co` (covers
  every host in `SP/apk/DELTA_2.3.2_2.4.1.md` §6 and future subdomains) plus explicit hosts from the manifest. **Not**
  blocked: `*.ts.net` (the user's own Tailscale) and `api.mapbox.com` (never called by us; blocking it would hide a bug
  rather than prevent one). An IP literal that reverse-resolves to a listed suffix is blocked too.
- **App level (always):** one `HttpClient` factory in `:core:net`; OkHttp `Dns` hook + interceptor evaluate `NetPolicy`
  with the calling feature; the architecture test (§2) bans other HTTP paths; model/tile/image downloads go through the
  same factory. `NetPolicy` default: master switch OFF ⇒ every Even-cloud `ProviderFactory` is hidden and every listed
  host resolves to `BlockedEvenCloud`.
- **OS level (D8 option):** Android `VpnService` blackhole for the listed suffixes (per-app, no root), desktop `nftables`
  rule on the app's cgroup. Recommended as a second layer only if the user wants defence in depth.
- **Verification (P4, C15):** per-UID, not whole-phone: PCAPdroid (GPL-3.0 app on the phone) filtered to our package,
  24 h, with the official Even app **force-stopped and disabled** for the window; or router/Pi-hole DNS logs for the
  phone with the same precondition. Desktop: `tcpdump` or an `nftables` log rule on the app's cgroup. Pass = zero
  connections or DNS queries to a listed suffix.

## 3. Stack (proposal for D3; every item is a new dependency to approve)

| Library | Licence | Why | Alternative considered |
|---|---|---|---|
| Kotlin 2.x KMP, kotlinx-coroutines / serialization-json / datetime; Gradle 9.9.0 (cached) | Apache-2.0 | base; JVM + Android only | — |
| Compose Multiplatform (Material 3) | Apache-2.0 | one UI; runtime theme swap through `CompositionLocal` tokens | platform-native UIs ×2 (double work) |
| Wire (Gradle plugin + runtime) | Apache-2.0 | real `.proto` → KMP Kotlin; keeps unknown fields | pbandk (MIT, less maintained); kotlinx-serialization-protobuf (no `.proto` input) |
| Ktor client, OkHttp engine both targets (WS, SSE, MockEngine) | Apache-2.0 | providers, lapin WS; OkHttp `Dns` hook + interceptor | CIO (no DNS hook, so blocklist would be URL-only) |
| SQLDelight 2.x (Android + sqlite JVM) | Apache-2.0 | history, sessions, KB (FTS), notes, unknown frames | Room 3 KMP (newer on desktop); plain files (no FTS, no paging) |
| ktoml | MIT | TOML config with v1 keys | kotlinx-serialization-json config (loses v1 import) |
| hypfvieh bluez-dbus + dbus-java (+ junixsocket) | MIT, MIT, Apache-2.0 | Linux BLE; also Secret Service, logind | blessed-bluez (MIT, higher level, fewer knobs) |
| Nordic Android-DFU-Library 2.5.0 | BSD-3-Clause | ring Secure DFU (Android) | — |
| google/liblc3 (vendored C, JNI both targets; NDK + CMake) | Apache-2.0 | mic LC3 decode; v1 already vendors it | none pure-Kotlin exists |
| Doto; one OFL grotesk (D20) | OFL-1.1 | Nothing theme; Even-style theme. OFL.txt shipped, never relabelled. No NDot, no FK Grotesk | — |
| Icons from `v1/assets/even-ui/` | MIT | both LICENSE files kept; `v1/assets/reference/` never copied | — |
| kotlin.test, Turbine, kotlinx-coroutines-test | Apache-2.0 | virtual-time tests | plain `runTest` without Turbine |
| Hand-wired constructor injection | — | 13 modules, two graphs | Koin (Apache-2.0) if graphs grow past ~40 bindings |
| *optional, P5:* PCAPdroid (phone app, not a dependency) | GPL-3.0 | C15 per-UID capture | router DNS logs |
| *optional, P9:* sherpa-onnx (+ onnxruntime MIT), llama.cpp | Apache-2.0 / MIT | offline STT, TTS, diarisation; small LM | whisper.cpp (MIT), Vosk (Apache-2.0, stale) |

Rejected: Kable (desktop JVM is experimental via btleplug and Rust FFI natives; its UniFFI/btleplug licences are
GPL-compatible and would only need NOTICE entries, so licence is **not** the reason), SimpleBLE (BUSL-1.1), MediaPipe
LLM (deprecated), Mapbox SDK (ToS + token), any code from g2cc (AGPL), damage-wm (no licence) or Gadgetbridge (AGPL).
CalDAV needs no library: `PROPFIND`/`REPORT` over Ktor plus the ICS parser we already need.

## 4. Feature coverage

### 4a. Requirement traceability (req 1-16 → plan section / phase)

| Req | Where in the plan | Phase |
|---|---|---|
| 1 Native apps (incl. Notes, Terminal, Silent mode), 2.4.1 features, all input patterns incl. tap-then-long-press, wear | §2 features; §2.1 `ShortcutConfig` + `ForwardedInput`; §4b; wear via `Wear_Detection_Setting` (`g2_setting.proto:81`); heartbeatCfg 130/132 | P2 (Menu, Settings, Dashboard, Notifications), P3 (input matrix, wear, ring), P4 (Even AI 2.4.1), P5 (others) |
| 2 g2cc fixes re-implemented | §2.2 table with a test per fix | P1 (common + BlueZ), P2 (Android) |
| 3 KMP shared core, desktop Linux first (DECIDED) | §2 layout; BlueZ first light before Android | P1 → P2 |
| 4 Three runtime themes | `ThemeSpec` in `:ui`; Even-style tokens from `V1D/APP_UI_SPEC.md` | P2 (M3 + Nothing), P6 (Even-style) |
| 5 Customizable providers incl. TTS, search, CalDAV, tiles | Provider SPI per kind, settings UI from factory schemas, "test connection" [V] | P4 (core), P5 (rest) |
| 6 Even AI backends | `AssistantBackend`: Pipeline, Lapin (`V1D/LAPIN.md` turn flow + 21 tools, voice via `AudioOut`), Offline (optional) | P4; P9 offline |
| 7 Conversate ≥ Even's | `DecisionModel` rules → Laya (fine-tuned, `answer_confidence`/`route` gate) → Jev; insights with diarisation; KB; A/B vs official app | P5 |
| 8 Even cloud switch, network-layer blocklist, keystore tokens (DECIDED) | §2.4; `SecretStore` | P0 (policy, default OFF), P4 (secrets, verification) |
| 9 Firmware updates, safety, ring DFU, sim first, explicit OK | §5 P7: OTA state machine in sim; no real frame before C16; C17 for the signed API | P7 |
| 10 Schema-driven, gating, unknown log, plug-ins | §2.3; `Capabilities`; `UnknownLog`; compile-time `FeatureRegistry` | P0-P1 base, P8 `proto-sync` end to end |
| 11 Optional G1, phone-drawn render path (DECIDED) | `:device:g1` beside `:device:g2`; `ContainerSurface` → `EvenHubSurface` (`V1D/G2_BLE_PROTOCOL.md` §5-7) | P8 (surface + demo), P9 (G1) |
| 12 GPL-3.0, no Even assets, deps flagged (DECIDED) | `LICENSE`, `NOTICE`, `docs/licences.md`, `docs/provenance.md`; §3; CI asset-licence check | P0 onward |
| 13 Own sim, golden data, HW checkpoints, CI full suites | §6; D2 CI host | every phase |
| 14 Machine limits, disk | §5 P0 disk budget + rules | P0 |
| 15 Working rules, decisions list | §8 (ordered by what blocks first); `docs/decisions.md` | P0 onward |
| 16 v0 superseded | v1 code ported (user is sole author); v0 look-alike apps stay out | — |

### 4b. Feature parity vs Even app 2.4.1 [V]

| Feature | Even 2.4.1 | Ours | Phase |
|---|---|---|---|
| First-time setup | account + onboarding (`OnboardingDataPackage`, `DevPairManager`, `GLS_WEAR_STATUS`) | **prerequisite or feature, D12**: either a one-time pairing through the official app (documented) or our own onboarding after capture C18 | P1 (prereq) / P3 (feature) |
| Link, pairing, per-lens battery | app-level auth, baseHeartBeat, `HeartbeatCfg/Report` | same prelude (from C1), heartbeat plan, heartbeatCfg when gated on | P1-P2 |
| Dashboard (calendar, weather, stocks, news, QuickList widget, clear-all) | Even cloud providers | same widgets, any provider (ICS/CalDAV/phone calendar, Open-Meteo/OWM, RSS, JSON stocks); widgets captured in C9/C10 first (schema-exact only) | P2 |
| Notifications | whitelist (`c4/c5`) | same, per-app filters | P2 |
| Menu, Settings (brightness, HUD, wear, shortcuts, dominant hand), Silent mode (SID 266) | yes | same protos; shortcut matrix UI | P2-P3 |
| Input patterns incl. tap-then-long-press, press-hold L/R, ring | firmware executes configured shortcuts; forwards e0-01 events | (a) `ShortcutConfig` for every i18n pattern × source × `ShortcutApplicationType`, verified by the firmware action; (b) `ForwardedInput` from C6 | P3 |
| Wear detection | setting + events | setting via `Wear_Detection_Setting`; event source confirmed by C6 | P3 |
| R1 ring: input, battery, health | ring dashboard + cloud health | input to menu, battery, local health store; no cloud | P3 |
| Even AI voice / long-press short vs long / menu trigger | cloud ASR+LLM, `TriggerInfo`, `LongPressInfo` | any STT+LLM, lapin, offline; same trigger messages; spoken reply through `TtsProvider` + `AudioOut` (optional) | P4 |
| Even AI history (paging, topics, delete) | `EvenAIHistory*`, cloud store | same wire messages served from local SQLDelight | P4 |
| Even AI home suggestions | `HomeInfo` from `jarvis/ai/suggestions` | generated locally from calendar, QuickList, notes, notifications, recent topics; per-source toggle | P4 |
| Even AI skill cards (action / itemList / value / feature) | cloud skills | LLM and lapin tool calls mapped to the 4 card UIs; confirm/cancel/timeout | P4 |
| Even AI auto-exit, in-app search, "Search engine" setting | `autoExitTimeoutS`; chat/notes/tasks search; `aiAgentSearchEngine` | setting; local FTS over history, notes, QuickList, Conversate; `SearchProvider` (SearXNG or user URL) as an LLM tool | P4-P5 |
| Notes / QuickNote | `NoteDataPackage`: list, detail paging, pin, voice draft (`draftAsrResult` with `replaceFrom`) | same messages; notes in SQLDelight, Markdown editor on the phone; voice draft via own STT | P5 |
| Terminal (SID 48) | agent sessions, thinking words, overlays, query replies | routed to lapin as the agent (sessions = lapin conversations); without lapin "capability off" | P5 |
| Conversate captions + cues + summary | cloud cues, `TAG_TRACKING_DATA` | captions; rules → Laya → Jev gate; cue text by the user's LLM; dwell-time feedback | P5 |
| Conversate Pro insights | quota-gated graphs, talk ratio | post-session insights by the user's LLM (topics, questions, action items → QuickList); **talk-ratio and graphs when a `DiarisationProvider` is configured**; no quota | P5 |
| Knowledge Base | cloud KB from records + files | local KB: prep notes, past sessions, user files; SQLite FTS, optional embeddings provider; citations on the phone | P5 |
| Translate / Transcribe | Even cloud | STT + LLM or LibreTranslate | P5 |
| Navigate | Mapbox tiles → `max_map_msg`/`mini_map_msg` (rotationAngle) | Nominatim + OSRM/Valhalla, phone GPS / gpsd; **`MapTileProvider` + 4-bit map renderer** producing mini/max maps; tile source per D14 | P5 |
| Teleprompt (manual / auto / AI follow) | yes | same 3 modes (v1 has them), own STT | P5 |
| QuickList two-way | yes | same + voice-add through a skill card | P5 |
| Phone UI | Even design, FK Grotesk | 3 runtime themes, free layout, OFL fonts | P2, P6 |
| Firmware (glasses OTA, ring DFU) | signed cloud API, OTA 192/193 | local file always; Even cloud only with the switch on and after C17; safety checks, sim first, explicit OK | P7 |
| Even Hub apps / store | WebView SDK + store | own plug-ins through `ContainerSurface`; no store | P8 |
| Account / cloud | required | optional, OFF by default, blocked (§2.4) | P0 |
| BYOA / EvenWorkspace | debug-gated, Tailscale | not built; lapin is the user's own agent | — |
| On-device ASR | Even's bundled transducer | sherpa-onnx public models (optional) | P9 |

## 5. Phases (each ends with a hardware check; S ≈ days, M ≈ 1-2 weeks, L ≈ 3+ weeks)

Pre-condition for every hardware test: the official Even app must not hold the link (force-stop it); each lens and
the ring serve one central at a time (`V1D/RING.md`). The user turns off auto-update in the official app.
Build rule for every phase: Gradle only through `MEM=5 ~/.cache/amtest/heavy.sh`, `./gradlew --stop` after; long
sessions (H1 soak, H6 day) run the app from `installDist/` or the installed APK, never under a Gradle daemon; at
each phase end `./gradlew clean` and a `df -h /home` note in `docs/status.md` (not a committed report).

**P0: Capture kit and build hygiene (S).**
- Repo skeleton (modules empty), `LICENSE` (D1), `NOTICE`, `docs/decisions.md` (ADR per D-item, incl. the framebuffer
  intent), `docs/provenance.md`, CI (D2). `gradle.properties`: `org.gradle.jvmargs=-Xmx2g`,
  `kotlin.daemon.jvmargs=-Xmx1536m`, `org.gradle.workers.max=2`, local build cache, 7-day cache retention;
  compileSdk pinned to the installed android-37.0 platform.
- **Disk budget (req 14).** Today 16 GB free; `~/.gradle` 8.7 GB, system images 8.2 + 4.3 GB, AVDs 2.8 GB, three Gradle
  dists. heavy.sh refuses under 8 GB. Estimated new footprint: KMP + Compose + AGP + Wire deps ≈ 2.5 GB; per-module
  `build/` ≈ 1.5 GB after a full build; NDK + CMake for liblc3 ≈ 1.5 GB (NDK only; no full SDK add-ons); P9 models
  0.8-2 GB (stored under a user-chosen path outside `/home` or capped, D13); raw captures + 24 h pcaps ≈ 1-3 GB
  (outside the repo, D13). **Measured footprint after the first P1 build replaces these estimates.** Target ≥ 25 GB
  free after D13 cleanup; P9 runtime runs under `systemd-run --user -p MemoryMax=4G`.
- `:tools:capture` + `ne capture` (port of v1's btsnoop decoder), `ne guide <script>`, `ne scrub`. `NetPolicy`
  skeleton with the §2.4 suffix list and default OFF.
- **H0 (official app 2.4.1, HCI snoop on):** C0 firmware versions of both lenses + ring; C1 connect, 3 min idle with the
  dashboard, one disconnect/reconnect (prelude, keepalives, heartbeatCfg, which native requests are acked); C2 ring
  battery read.
- Exit (falsifiable): `ne capture` decodes ≥ 99% of C1-C2 frames by count without a crash and lists every unknown;
  each of the §9 timings (`e0-20`, `80-00`, stagger, ack latency, msgId wrap) is within ±20% of the capture **or** a sim
  parameter is changed and a vector added — a timing with neither fails the phase.

**P1: Sans-IO core, simulator, desktop first light (M).**
- Prerequisite (D12): glasses already paired and authenticated once by the official app (prelude copied from C1), or the
  onboarding path from C18.
- `:device:g2` wire (v1 hex vectors pass), `proto/g2` from the full 2.4.1 schema (§2.3) + manifest + Wire codegen,
  `:core:link` with every common fix and the two probe/revive modes, `:core:sim` v1 (right primary, left sync only, 247
  MTU, 1M PHY, ack latency from §9, msgId ≥ 256 silent drop, keepalive-ack wedge, body-block loss, 13-28 s clock gaps),
  BlueZ adapter, replay transport (test fixture). Architecture test (§2) in place. Prelude rebuilt from C1 and checked
  byte for byte (counters masked).
- **H1 (laptop BlueZ + real G2):** `ne hwcheck link`: connect, authenticate, 60 min idle with heartbeats, push one
  notification and one dashboard calendar item; walk out of range and back. `btmon -w` kept as C3.
- Exit: 60 min with no unplanned drop; recovery after out-of-range < 15 s without rescan; notification and calendar
  item confirmed on the glasses (y/n in `ne hwcheck`).

**P2: Android link hardening + daily-driver apps (M).** [V ordering]
- Android `BluetoothGatt` adapter (fixes 1-4, 10, 18 with their adapter tests), FG service `connectedDevice` + wake lock,
  link-metrics JSONL export. Features: Menu (+ Silent-mode toggle), Settings (brightness, HUD, wear, shortcut matrix,
  dominant hand), Dashboard (all widgets + clear-all), Notifications. Minimal Compose UI with ThemeSpec, Material 3 and
  Nothing themes. Install over `adb` on the real phone; no emulator.
- Captures first: C9 weather/stocks/news widgets with browsing; C10 fewer than 5 news items (clear-all); C11 full
  `03-20` menu + icon probe + Silent-mode toggle.
- **H2:** (a) forced Doze (`dumpsys deviceidle force-idle`, screen off 30 min): no heartbeat gap > 1.5× period; (b) 8 h
  wear with the phone in a pocket: reconnects/h, probes, recoveries; (c) 15 min body-block walk; (d) MTU/PHY/interval
  read from callbacks + HCI log (C4); (e) **ack-to-visual spot check**: `ne hwcheck display` pushes 20 numbered
  notifications and 10 numbered dashboard updates spaced 10 s apart, each acked on the wire; the user confirms each
  number on the glasses.
- Exit (thresholds D15): ≤ 1 unplanned reconnect/h, ≤ 6 recoveries/h each < 10 s, spot check 30/30. Usable result:
  replaces the Even app for dashboard, notifications and settings.

**P3: R1 ring, input matrix, wear (M).**
- `RingDriver` (battery, DIS, status, health), ring → glasses registration (`RING_CONNECT_INFO`, payload inferred,
  `V1D/RING.md`), `RingSim` with single-central behaviour and wake-on-motion. Input, two parts (§2.1): (a) shortcut
  matrix written through `g2_setting`; (b) `ForwardedInput` decoder from C6.
- Captures (guided): C5 unpair/re-pair the ring in the official app (**risky**, D17); C6 input matrix: every i18n pattern
  × {ring, left temple, right temple} × {menu, Even AI, Teleprompt, Hub demo page}, each row recording the firmware
  action seen and any e0-01 event forwarded; plus take-off/put-on; C7 ring health sync; C18 (if D12 chooses it)
  onboarding of a factory-reset G2 and R1 in the official app.
- **H3:** with our app as the only central: ring taps/swipes move the native menu; each shortcut row triggers its
  configured firmware action; each forwarded event decodes; wear events fire; ring battery and health read; ring
  reconnects after sleep.
- Exit: every C6 row is one of {firmware action matches configured shortcut, forwarded event decodes to the C6 record,
  documented as "not delivered by stock firmware" with the capture line}; no row left blank; H3 passes twice on
  different days.

**P4: Providers, net policy, secrets, Even AI (L).**
- `:core:net` complete (Dns hook + interceptor + architecture test), `SecretStore` both platforms, Provider SPI + core
  providers (STT, LLM, TTS, Search, Calendar incl. CalDAV), `AudioOut` both platforms, settings UI from schemas, "test
  connection". Even AI: Pipeline (STT → LLM → streamed REPLY, optional TTS to the phone/desktop speaker) and Lapin
  backends (port of `v1/python/eveng2/lapin/client.py`; lapin voice `stream_open`/`0x02` PCM played through `AudioOut`
  when `play_replies`); 2.4.1: sessionId, turnId/id, replaceFrom partials, triggerInfo, long-press short/long, history
  paging from the local DB, local suggestions, 4 skill-card kinds with confirm/cancel/timeout, auto-exit; probe falls
  back to 2.3.2 shapes.
- Captures first: C8 long-press + "Hey Even" with a streamed reply; C14 2.4.1 on the official app: browse history on the
  glasses, tap a suggestion, elicit one card of each kind (value: "set brightness to 50 %"; itemList: todo and calendar;
  feature: "start translate"; action with cancel and with timeout). C14 uses the official app's cloud on the user's
  phone; our switch stays OFF.
- **H4:** 20 questions through Pipeline and through lapin (server-down fallback checked); one spoken reply each way;
  history browse on the glasses; one card of each kind; **C15** per §2.4 (PCAPdroid filtered to our UID, 24 h, official
  app disabled; desktop cgroup log).
- Exit: sim scenarios green; H4 passes; C15 shows zero listed-suffix connections or DNS queries.

**P5: Conversate+, Translate, Transcribe, Navigate, Teleprompt, QuickList, Notes, Terminal, Health (L).**
- Conversate: captions; rule engine ported with v1 tests (`conversate_engine.py`, 8 gates); `DecisionModel` with Laya
  (`/v1/systemone`, Q1-Q10 from `SP/research/jev_laya.md` §4; gate on `answer_confidence`/`route`, never `confidence`;
  bind localhost or `LAYA_API_KEY`) and Jev opt-in; eval harness of labelled transcript windows; **`laya-train`
  fine-tuning task on the labelled windows, run on the user's server**; cue cards, prep notes, dwell-time feedback from
  `TAG_TRACKING_DATA`, mid-session summaries, post-session insights; optional `DiarisationProvider` (sherpa-onnx or STT
  with speakers) enabling talk-ratio and graphs; local KB with citations.
- Remaining native apps: Translate, Transcribe, Navigate (**`MapTileProvider` + renderer: raster tile → crop/rotate →
  4-bit dither → `mini_map_msg`/`max_map_msg` fragments, format from C12**), Teleprompt, QuickList two-way, Notes (list,
  detail paging, pin, voice draft with `replaceFrom`), Terminal (lapin-backed sessions), Health.
- Captures: C12 starts of Teleprompt, Conversate, Translate, Navigate (with a map push), Notes (voice draft), Terminal
  from the glasses menu; C13 health float vs double.
- **H5:** 20 min real conversation recorded once, replayed through rules, Laya zero-shot and Laya fine-tuned (cue
  precision per card); **A/B against the official app's Conversate on the same recording played to both**, the user
  rates usefulness per cue; each app started from the glasses menu; one walk with reroute and a visible map.
- Exit: must pass: Conversate (rated ≥ official on the A/B, or the gap written down with a cause), Translate, Teleprompt,
  QuickList, Notes, Navigate turns. Allowed "capability off" with a capture-backed reason: Navigate map, Terminal (no
  lapin agent), Transcribe, Health sync. Anything else off fails the phase.

**P6: Phone UI complete, Even-style theme, desktop parity (M).**
- Every kept screen from `V1D/APP_UI_SPEC.md` (layout may deviate), third theme, desktop window with the same screens,
  Teleprompt editor, Navigate destination picker, Notes editor, Console (unknown frames, link metrics).
- **H6:** one working day from Android, one from desktop, same TOML imported. Checklist: ≥ 8 h connected on each, every
  P2-P5 feature used once from each client, a theme switch mid-session leaves the link state unchanged (metrics show no
  reconnect), config exported from one and imported into the other without edits.

**P7: Firmware (M, gated).**
- Import (zip/bin), inspect (hash, manifest, model, version), safety checks (both lenses ≥ 50 % or charging, same
  firmware on both lenses, no downgrade unless forced, link quality, no other feature active; **model/serial checks are
  read from the C16-decoded `BleG2OtaHeader`**, not guessed), abort/resume; OTA state machine in `GlassesSim` with every
  `eOTATransmitRsp` failure path (SIDs 192/193 and enums from `V1D/protos/service_id_def.proto`, `ota_transmit.proto`;
  header layout and field semantics unknown until C16). Ring Nordic DFU (Android).
- **C16** (an official G2 update, only when Even ships one) and **C17** (HTTPS capture of the official app's firmware
  check and ring DFU zip download: mitmproxy with the CA installed on the phone, or Frida on a debuggable repack; needs
  root or a patched APK, D16). Then either re-implement `EvenSignature` (HMAC/HKDF from `signature_util.dart`) or ship
  "manual URL/file import only" (D16). Token, when any, lives in `SecretStore`.
- **H7, in order:** (1) OTA flow in `GlassesSim` only, including a dry run to START; (2) ring DFU re-flashing the
  **same** version from the C17 zip, after the user's explicit OK; (3) **no real G2 frame on SIDs 192/193 before C16**;
  (4) first real G2 OTA only once C16 exists, the sim passes its replay, and the user gives explicit OK as its own step.

**P8: Future-proofing, render surface (M).**
- `ne proto-sync <apk>` end to end; `EvenHubSurface` (BMP4 containers, ≤ 4096 B chunks, ack-gated) with one demo
  real-time app; plug-in registry documented.
- **H8 / exit:** `proto-sync` on 2.4.1 yields an empty diff **and** detects a synthetic added field in a doctored
  snapshot; demo app renders ≥ 2 fps for a full-container BMP4 refresh (threshold proposed, D15) and receives input.

**P9 (optional, M each):** offline Even AI (sherpa-onnx STT/TTS + small GGUF LM, desktop then Android; airplane-mode
check; runtime under `systemd-run MemoryMax`); G1 driver `:device:g1` for the friend (NUS dual arm, 6-byte `0x25`
heartbeat every 8-15 s per the fact-check), verified only on the friend's hardware; Windows/macOS through a new
`BleCentral`; OS-level egress filter if D8 wants it.

## 6. Test strategy

- **Golden vectors:** `testdata/vectors/*.json` `{name, source, dir, lens, t_ms, hex, decoded}`; seeded from v1
  `python/tests/{test_protocol,test_ring_frame,test_native}.py` hex literals, then from C1-C18 via `ne capture
  --export-vectors`. Every vector names its source. MACs, serials and tokens scrubbed; raw captures outside the repo (D13).
- **One test per g2cc fix (18)**, kind per §2.2: sim reproduction (first shows the original failure, then passes) for
  1, 5-8, 10, 12-17; adapter unit tests with a fake `BluetoothGatt`/BlueZ for 2-4, 9, 18; H2 Doze metric for 11.
- **Replay tests:** each capture replayed through the G2 driver yields the same event stream; our encoder reproduces
  official frames byte for byte (counters masked).
- **Sim honesty rule:** when hardware disagrees with the sim, fix the sim first and add a vector, then the code. Each sim
  behaviour records its source. Ideas from damage-wm's simulator only, no code.
- **Feature and scenario tests** against the sim with fake providers; **provider contract tests** with Ktor MockEngine
  (OpenAI-compatible streaming + `/audio/speech`, lapin WS ported from `test_lapin.py`, Laya `/v1/systemone`, SearXNG,
  CalDAV `REPORT`); **egress test** builds every provider with the switch OFF and asserts no listed suffix resolves;
  **architecture test** (§2).
- **Conversate eval:** labelled windows; metrics = cue precision, staleness drops, cards/min; rules vs Laya zero-shot vs
  Laya fine-tuned; the H5 A/B rating is the judge.
- **Hardware checks:** `ne hwcheck <name>` with y/n prompts writes scrubbed JSON to `hw-reports/` (privacy per D13).
- **Running:** locally one targeted class at a time, e.g. `MEM=5 ~/.cache/amtest/heavy.sh ./gradlew :core:link:jvmTest
  --tests '*Watchdog*'`; CI (D2) runs every suite plus an Android assemble. UI: state-holder tests only.
- **Not covered:** visual fidelity, real RF, real Doze, firmware acceptance of 2.4.1 messages, ring wake state, cue
  usefulness. Those are what H0-H8 are for.

## 7. Risks (top 10)

| # | Risk | Mitigation |
|---|---|---|
| 1 | Stock firmware differs from the docs (v1 never confirmed on hardware; parts of `V1D` have g2cc/CFW lineage; 2.4.1 fields never seen on the wire) | Capture before each flow (C1-C18), replay tests, capabilities from observed behaviour, hardware check per phase |
| 2 | Stock firmware does not forward long-press-release or tap-then-long (CFW-only per `expectbugs` §5); the input matrix is partly "configure only" | §2.1 two-layer model; P3 exit accepts "not delivered by stock firmware" with a capture line; no feature depends on an unforwarded event |
| 3 | Setup without the official app may be impossible (auth tokens, onboarding) | D12: documented one-time official-app prerequisite, or C18 capture + onboarding feature |
| 4 | Ring stays dead (registration payload inferred, single central, sleep) | Dedicated P3, C5-C7, RingSim single-central, in-app "another app holds the ring" diagnosis |
| 5 | Bricking glasses or ring | No guessed wire values; no real OTA frame before C16; ring same-version first; sim pass; typed consent; explicit OK |
| 6 | Even cloud firmware fetch needs the signed API (`EvenSignature`) and a login token | C17 capture; D16 may choose manual import only |
| 7 | Disk exhaustion (16 GB free, 8 GB floor) | No Kotlin/Native, pinned SDK, D13 cleanup before P1, 7-day cache retention, budget table + measured footprint, clean per phase, models/captures outside `/home` |
| 8 | OOM from Gradle + Kotlin daemon + Compose compiler + local LM | heavy.sh for every build, capped daemons and workers, `--stop`, app runs outside Gradle, LM under `MemoryMax` |
| 9 | Conversate not better than Even's (Laya zero-shot ~0.35) | Rules default; `laya-train` on labelled windows; H5 A/B; diarisation optional |
| 10 | Licence contamination (AGPL g2cc/Gadgetbridge, unlicensed damage-wm, Mapbox/OSM tile terms) | `docs/provenance.md`; no copied code; provenance line per port commit; D14 tile source with attribution; CI asset-licence check |

Also: the name "NothingEven" combines two trademarks (D21); blutter already fails on 2.4.1 (§2.3 fallback).

## 8. Decisions needed from the user (ordered by what blocks first)

| # | Question | Options | Recommendation | Blocks |
|---|---|---|---|---|
| D1 | Licence wording and repo | GPL-3.0-only / GPL-3.0-or-later; new repo / evolve v1 | GPL-3.0-or-later, new repo, v1 code ported with MIT notices | P0 |
| D2 | CI host (full suites never on this VM) and minSdk | public repo: GitHub Actions; private: GitHub private minutes (2000/mo free) / Codeberg + Woodpecker / remote self-hosted runner on the user's server; minSdk 29 / 31 / 33 | GitHub Actions public, else a self-hosted runner on the user's own server; minSdk 31 | P0 |
| D3 | Stack approval (§3) | as proposed / swap: Koin for hand-wiring, Room for SQLDelight, CIO for OkHttp (then URL-only blocklist), pbandk for Wire, blessed-bluez for bluez-dbus | as proposed | P0 |
| D4 | Module layout and Ports (§2, §2.1) | 13 modules with `:device:g2`/`:device:g1` + Ports for shareable capabilities and a G2 facade / fewer modules, Ports everywhere / `driver.send(sid,msg)` everywhere | as proposed | P0 |
| D5 | Public formats | config TOML (v1 keys + `schema_version`) / JSON; manifest TOML / YAML; vectors JSON / JSONL; hw-reports JSON; export/import bundle = zip of TOML + SQLite dump / JSON | TOML config, TOML manifest, JSON vectors and reports, zip export | P0-P1 |
| D6 | Plug-in API shape (public interface) | `Feature` + `ProviderFactory` compile-time interfaces as sketched / also a documented stability promise / none until P8 | sketched interfaces, marked unstable until P8 | P0 |
| D7 | Data model | SQLDelight tables: ai_session, ai_turn, suggestion, note, note_page, quicklist, script, kb_doc, kb_chunk (FTS5), conversate_session, cue, health_sample, unknown_frame, pairing / fewer tables with JSON blobs | as listed, migrations versioned from 1 | P1 |
| D8 | Even-cloud enforcement depth (§2.4) | app hooks only / + Android `VpnService` blackhole and desktop nftables / OS-level only | app hooks now; OS layer optional in P9 | P0 (policy), P4 |
| D9 | Security and permissions policy | cleartext: block all / allow-list user hosts via `network_security_config` (lapin `ws://assistant.local`, LAN Laya) with an in-app warning; Android permissions: BLUETOOTH_SCAN/CONNECT, RECORD_AUDIO, ACCESS_FINE_LOCATION (Navigate, foreground only), POST_NOTIFICATIONS, notification listener, FGS types `connectedDevice`+`microphone`; desktop keyring fallback when no Secret Service: refuse / encrypted file with passphrase; lapin identity token: SecretStore (v1 kept it in `lapin.json`) | allow-list cleartext for user-listed hosts with warning; permission set as listed; encrypted-file fallback; lapin identity in SecretStore | P1 (desktop), P2 (Android) |
| D10 | BLE layer | (a) own thin adapters (Android `BluetoothGatt` from v1 + BlueZ D-Bus); (b) Kable everywhere; (c) Kable Android + BlueZ desktop | (a) | P1 |
| D11 | Phase order (C1, C11) | as proposed (link → daily-driver → ring → AI → rest) / ring first / AI first | as proposed | P1 |
| D12 | First-time setup without the Even app | document a one-time pairing through the official app as a prerequisite / capture C18 (factory reset + onboarding, risky like D17) and build onboarding (`OnboardingDataPackage`, `DevPairManager`) | prerequisite now; C18 + onboarding in P3 if the user accepts the reset | P1 |
| D13 | Disk cleanup, model/capture storage, hw-reports privacy | delete system image android-37.2 (8.2 GB) and/or android-36 (4.3 GB) + AVDs (2.8 GB); prune Gradle dists and old caches; `go clean -cache`; `docker builder prune`; models and raw captures under an external path / capped `~/.cache`; hw-reports committed scrubbed / kept private | Go + Docker caches + old Gradle caches now; one system image + AVDs unless another project needs them; external path for models and captures; scrubbed hw-reports in repo, raw captures outside | P1 first build |
| D14 | Map tile source and licence | user's own tile server (OpenFreeMap/Protomaps self-host) / OSM public tiles (usage policy: attribution, low volume, valid User-Agent; not for bulk) / no map (turns only) | user tile server; OSM public tiles as a fallback with attribution and a rate cap | P5 |
| D15 | Thresholds: P2 soak, P8 fps | proposed numbers / stricter / looser | proposed; tighten after the first soak | P2, P8 |
| D16 | Even-cloud features when the switch is ON | firmware check/download (needs C17 + `EvenSignature` re-implementation, or manual URL import only) / + Even AI cloud (jarvis API, C10) / per feature | per-feature toggles; manual URL/file import only until C17 exists; no Even AI cloud backend unless asked | P4, P7 |
| D17 | Ring re-pair capture C5 | do it (official app ready to recover) / skip, infer from C6 | do it | P3 |
| D18 | Phone/desktop "kept in sync" scope | code parity + config/history export-import / LAN sync / desktop drives the glasses through the phone (relay) / external bridge for user apps | code parity + export-import now; relay and bridge revisited at P8 | P6, P8 |
| D19 | Conversate default and training | rules / Laya zero-shot / Laya fine-tuned on the user's server / Jev | rules default; fine-tune Laya in P5 and switch when the H5 A/B favours it; Jev included, off, key in SecretStore | P5 |
| D20 | Even-style theme font | Hanken Grotesk / Inter / Space Grotesk (all OFL, verify each OFL.txt) | Hanken Grotesk, Inter fallback | P6 |
| D21 | Product name | keep "NothingEven" / neutral public name | neutral public name, "NothingEven" as codename | before any public release |
| D22 | Ring DFU on desktop | Android only / Nordic Secure DFU client over BlueZ | Android only | P7 |
| D23 | Unknown-frame log privacy (it can hold transcripts) | off / local capped / local + export | local, 50 MB cap, export only on request | P1 |
| D24 | Offline AI scope | sherpa-onnx (STT, TTS, diarisation) only / + llama.cpp / none | sherpa-onnx in P9, llama.cpp after measuring phone RAM/battery | P9 |

## 9. Deliberately left out, or deferred

- iOS, Kotlin/Native and Linux-native targets (no device, GBs of toolchain). Windows/macOS desktop after Linux works.
- Custom firmware / framebuffer on the G2 (damage-cfw): brick risk and contradicts "glasses UI identical to the Even
  app". The phone-drawn path is `EvenHubSurface`; the framebuffer intent is an ADR in `docs/decisions.md`, with no
  interface until a firmware allows it.
- Runtime-loaded plug-ins, an Even Hub store clone, BYOA/EvenWorkspace, Even account login flows, Even health cloud,
  Even AI cloud backend (C10, unless D16 asks), Mapbox.
- Even's bundled on-device ASR model and every file under `v1/assets/reference/` (copyrighted).
- Later, not requirements: quiet hours tied to wear, shortcut conflict hints, health CSV export, desktop D-Bus
  notification forwarding, a `ne disk-check`/disk report tool (heavy.sh's 8 GB guard and `df -h` suffice).
- Android emulator testing, screenshot-test libraries, Koin, Room, a separate DataStore: cost without requirement (D3).
- Rewriting the Python RE tools in Kotlin.
- v0's look-alike glasses apps, and any code from g2cc, damage-wm or Gadgetbridge.

## Revision log (critique → change)

| Critique item | Change |
|---|---|
| Notes/Terminal/Silent mode missing; proto seed from V1D + delta drops them | §2.3 now seeds from the full `SP/apk/re-2.4.1/proto/messages.txt` + `enums.txt` (326 messages, 15 DataPackages), hand-types `note.proto`, `terminal.proto`, `onboarding.proto`, `dev_pair_manager.proto`. Notes, Terminal, Silent mode (SID 266) added to §2, §4b, P2 (toggle), P5, C11/C12. |
| Gestures modelled as forwarded events for every i18n pattern | §2.1 split into `ShortcutConfig` (firmware-executed, `APP_Send_Gesture_Control`) and `ForwardedInput` (e0-01 OsEventType, no source tag). §4b and P3 rewritten; P3 exit restated per row (firmware action / forwarded event / "not delivered by stock firmware" with capture line). Risk 2 added. |
| TTS, search, CalDAV missing | `TtsProvider`, `AudioOut` seam, `SearchProvider` (Even AI "Search engine" page `aiAgentSearchEngine`), CalDAV added to §2, §2.1, §3 (no new dep), §4a/4b, P4; lapin voice routed through `AudioOut`. |
| Navigate without map tiles | `MapTileProvider` + 4-bit renderer for `mini_map_msg`/`max_map_msg` in §2.1, §4b, P5 (C12 captures a map push); D14 tile source/licence decision. |
| Even-cloud enforcement vague; blocklist from DELTA §6 incl. mapbox/ts.net | New §2.4: suffix list (five Even domains), `*.ts.net` and mapbox excluded, architecture test extended to `java.net.URL`/`Socket`/foreign clients, OS-level option; D8 enforcement depth. |
| C15 tcpdump unverifiable on an unrooted phone with the official app installed | §2.4 and P4: per-UID PCAPdroid or router DNS logs with the official app force-stopped and disabled; desktop cgroup log. |
| Real-G2 OTA dry run before C16 | P7/H7: sim-only until C16; no real frame on SIDs 192/193 before C16; real flash is its own step with explicit OK; model/serial checks "from the C16-decoded header". |
| Even cloud firmware source has no work item | P7: C17 HTTPS capture (firmware check + ring DFU zip), `EvenSignature` re-implementation or manual import only; D16 sub-option; token in SecretStore. Risk 6. |
| Probe/revive undefined in native mode | §2.2 fixes 12 and 15 define Hub vs native mode: native probe = acked side-effect-free request chosen from C1's acked list; native revive = listed init steps pruned by capture; sim scenarios for both. `LinkEngine` takes `ProbePlan`. |
| Conversate parity never measured | P5 adds `laya-train` fine-tuning, `answer_confidence`/`route` gating, optional `DiarisationProvider` (talk-ratio, graphs), H5 A/B against the official app on the same recording; D19 covers training. §9 diarisation statement fixed. |
| Architecture/deps/data model/formats resolved in §0 instead of §8 | §0 marked PROPOSED with a §8 column; new D3 stack, D4 modules+Ports, D5 formats, D6 plug-in API, D7 data model, D11 phase order. |
| Security decisions taken silently | D9: cleartext allow-list via `network_security_config`, permission set + FGS types, keyring fallback, lapin identity in SecretStore; hw-reports privacy folded into D13. |
| No first-time setup without the Even app | §4b row, P1 prerequisite, C18 capture, Risk 3, D12. |
| G2 wire inside `:core:device` | `:core:device` is interfaces only; `:device:g2` holds wire + driver + policy; `:device:g1` optional beside it; `LinkEngine(policy, heartbeat, probe)` per device (§2, §2.1, C5). |
| "One sim reproduction per fix" not honest for 2-4, 9, 11, 18 | §2.2 Test column and §6: sim for 1, 5-8, 10, 12-17; adapter unit tests for 2-4, 9, 18; H2 metric for 11. |
| Non-falsifiable exits (P0, P2, P5, P6, P8) | P0 ±20% timing rule; P2 ack-to-visual spot check 30/30; P5 must-pass vs allowed-off lists; H6 checklist; P8 ≥ 2 fps + synthetic-field detection. |
| Disk footprint not estimated | P0 disk budget table (estimates, replaced by a measured footprint), clean per phase, app run outside Gradle, models/captures outside `/home` (D13), LM under `MemoryMax`. |
| blutter unpinned, no failure mode | §2.3: pinned commit in `tools/re/VERSIONS`, pool-only fallback in `proto-diff`, P8 synthetic-field exit. |
| D13 CI offers "none" | D2: private-repo options (GitHub private minutes, Codeberg/Woodpecker, remote self-hosted), "none" removed. |
| Wrong fact: `extract_new.sh` from v1 | §2 tools/re: written this session (`SP/apk/extract_new.sh`); v1 has only the three `.py` tools. |
| Wrong fact: "Dashboard/Notifications/Menu verified by others" | C1 and §4b: only calendar, notifications, menu, settings verified by others; widgets and clear-all schema-exact, captured in C9/C10 first. |
| Wrong fact: Kable rejected for UniFFI/libdbus licences, "hides GATT knobs" | §3: licences are GPL-compatible (NOTICE only); unverified knob claim removed; rejection rests on experimental JVM + Rust FFI natives. |
| Wrong fact: diarisation "not available" | §4b, §2.1, §9: it is a provider capability (sherpa-onnx, STT with speakers). |
| Wrong fact: OTA numeric SIDs unknown | P7 cites `service_id_def.proto` (192/193) and `ota_transmit.proto`; only header layout and semantics unknown. |
| Over-engineering: `ne disk-check` + disk report | Removed; `df -h` note in `docs/status.md`, heavy.sh guard. |
| Over-engineering: `FramebufferSurface` with no implementation | Removed; intent recorded as an ADR (§2, §9). |
| Over-engineering: 14 1:1 Ports | Ports only for shareable capabilities; G2-only apps use the `G2Apps` facade (C2, §2.1). |
| Over-engineering: hidden EvenCloud backend in P4 | Deferred until D16 selects it (C10, §9). |
| Over-engineering: `:core:capture` shipped in the app | Moved to `:tools:capture` (JVM); replay transport is a `:core:sim` test fixture. |
| Over-engineering: quiet hours, conflict hints, CSV export, D-Bus forwarding | Moved to §9 "later, not requirements"; removed from P2/P3. |
| Not changed | `aiAgentSearchEngine` is read as a web-search-engine setting (strings: "Search engine"); if C14 shows it is something else the `SearchProvider` stays useful as an LLM tool. OS-level egress filter kept optional (D8) rather than mandatory: it is a second layer, not required by req 8's wording. |
