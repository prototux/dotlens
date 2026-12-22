<img src="assets/brand/logo-512.png" alt="DotLens logo: dot-matrix glasses with one red dot" width="96">

# DotLens

A self-hosted, privacy-first companion app for the Even Realities **G2** smart glasses and **R1** ring, for
Android and the Linux desktop.

The glasses keep drawing their own built-in apps (Even AI, Conversate, Translate, Navigate, ...); DotLens feeds
them from servers **you** choose instead of Even's cloud.

> **Not affiliated with Even Realities or Nothing Technology.** DotLens is an independent project. "Even
> Realities", "G2", "R1" and "Even Hub" are names of Even Realities' products; the "Dot matrix" theme is only
> inspired by Nothing's design. The protocol was learned from public reverse-engineering work and from the
> official app's protobuf schema, for interoperability.

## Status

Early. Version 0.1.0, debug builds only, first real-hardware tests ongoing.

- **Works on real glasses so far:** the Bluetooth link to both lenses (connect, init, keep-alive, reconnect)
  and drawing on the glasses through EvenHub pages.
- **Everything else** is built and tested against the bundled simulator and JVM tests, and is waiting for
  hardware validation. Expect bugs on real devices; the first hardware run already led to a round of fixes.
- Firmware updates run on the simulator only; real updates are switched off in the code.

Details, test counts and what is not verified yet: [docs/status.md](docs/status.md). The hardware-test
checklist: [docs/hw-test.md](docs/hw-test.md).

## Features

Glasses apps, each fed by a provider you configure:

| App | What it does here |
|---|---|
| **Even AI** | Voice questions: any OpenAI-compatible speech-to-text, LLM and text-to-speech, or a lapin assistant server; optional web search |
| **Conversate** | Live conversation hints; the decision model is Laya, Jev or local rules; `dotlens conversate-eval` measures them on labelled transcripts |
| **Live brief** | Experiment, off by default: your language model keeps a short brief of the talk on a steady page; tap for a suggested answer or a recap |
| **Translate** | Live speech translation through your STT and translation/LLM provider |
| **Transcribe** | Live captions on the glasses, optionally saved as a note |
| **Teleprompt** | Scripts scrolled on the glasses, following your voice |
| **Navigate** | Turn-by-turn from your own router (OSRM, Valhalla), or hand-off to OsmAnd or CoMaps on Android |
| **Dashboard** | Calendar (ICS/CalDAV), weather (Open-Meteo, OpenWeather), news (RSS), stocks |
| **Notifications** | Phone notifications forwarded to the glasses, per-app allow list (off for every app by default) |
| **QuickList / Notes** | Tasks and notes in CalDAV (VTODO/VJOURNAL), a Markdown folder, the Android tasks provider (OpenTasks, Tasks.org) or local storage |
| **Terminal** | Coding-agent sessions on the glasses through [even-terminal](docs/specs/even-terminal-api.md) or agentd |
| **Health** | The R1 ring's health records (heart rate, SpO2, temperature, HRV, steps, calories), kept in memory while the app runs |
| **R1 ring** | Pairing, registration with the glasses (as their input device), status and battery |
| **Firmware tools** | Update and recovery flows, **simulator only** |
| **Plugins** | Your own glasses apps drawn by the phone on an EvenHub page ([docs/plugins.md](docs/plugins.md)); compiled in, API unstable |

The phone app has three themes (Material 3, Dot matrix, Even-style), light and dark. The desktop app has the
same screens. A command-line tool, `dotlens`, runs simulator demos, asks Even AI from a terminal, runs a guided
hardware link check (`dotlens hwcheck`) and decodes captures.

## Privacy and the Even cloud switch

- **Even's cloud is off by default** and stays off unless you turn it on (`[even_cloud]` in the config).
- Every HTTP request goes through one client in `core/net`. Its DNS hook and interceptor refuse every Even
  Realities domain (`evenrealities.com`, `even-realities.com`, `evenreal.co`, `evenis.co`, `ev3n.co` and their
  subdomains, plus Even's known internal hosts) while the switch is off. An architecture test fails if code
  outside `core/net` uses another HTTP client.
- Providers that use Even's cloud are hidden from every picker while the switch is off.
- Plain-HTTP hosts must be allowed one by one; API keys and private calendar/feed links live in the system's
  secret store (Android Keystore, Secret Service on Linux), not in the config file, and are left out of exports
  and masked in debug bundles.
- No analytics, no telemetry. Debug bundles are written only when you ask for one, and stay on your device.

## Self-hosting

DotLens talks to services you run (or pick). Providers, set up on the Providers screen or in `config.toml`:

- Speech to text, LLM, text to speech: any OpenAI-compatible endpoint (local or remote).
- Assistant: lapin (tools and voice turns on your server).
- Conversate decision model: rules (built in), Laya, Jev.
- Translation, web search, weather, news (RSS), calendar (ICS, CalDAV), tasks and notes (CalDAV, Markdown
  folder, Android tasks provider), routing (OSRM, Valhalla), terminal (even-terminal, agentd).

[`server/stocks-proxy`](server/stocks-proxy) is a small Flask service for the stocks widget: it caches quotes
from Stooq and yfinance so the glasses never ask Yahoo directly (Dockerfile and systemd unit included).

## Screenshots

Rendered from the simulator by `app/desktop`'s `ScreenshotsTest`.

<p>
  <img src="docs/screenshots/nothing-dark-home-phone.png" alt="Home screen, Dot matrix theme, dark" width="200">
  <img src="docs/screenshots/material-light-dashboard-phone.png" alt="Dashboard settings, Material theme, light" width="200">
  <img src="docs/screenshots/material-light-providers-phone.png" alt="Providers list, Material theme, light" width="200">
</p>
<img src="docs/screenshots/even-light-home-desktop.png" alt="Desktop home screen, Even-style theme, light" width="640">

## Install

**APK:** release builds will be published on the GitHub releases page later. Until then, build from source.

### Build from source

Requirements: JDK 21 or later, the Android SDK (with `ANDROID_HOME` set or a `local.properties` with
`sdk.dir`), and for the desktop app a Linux desktop with BlueZ. Android 12 (API 31) or later on the phone.

```bash
./gradlew :app:android:assembleDebug         # app/android/build/outputs/apk/debug/*.apk
./gradlew :app:desktop:run                   # the desktop app (add --args=--sim for the simulator)
./gradlew :tools:cli:installDist             # the CLI in tools/cli/build/install/dotlens/bin/dotlens
tools/cli/build/install/dotlens/bin/dotlens sim-demo   # the real driver against the simulated G2
```

A Kotlin Multiplatform + Compose build needs a few GB of memory. On a small machine, run one task at a time,
under a cap if you like (`systemd-run --user --scope -p MemoryMax=5G ./gradlew ...`), and `./gradlew --stop`
afterwards. `scripts/build-test-kit.sh` builds the APK, the desktop app and the CLI into `dist/` that way.
Pairing, providers and the first run are described in [docs/INSTALL.md](docs/INSTALL.md).

## Architecture

One Kotlin Multiplatform core, thin Android and desktop shells:

```
app/android, app/desktop     entry points
ui                           Compose Multiplatform screens and themes
core/features                one feature per glasses app, plugins
core/providers               STT, LLM, TTS, search, weather, news, calendar, tasks, notes, maps, decision models
core/net                     the only HTTP client; enforces the Even cloud switch
core/data                    database (SQLDelight), TOML config, secret store interface
core/device                  device-neutral interfaces: glasses and ring drivers, ports, render surfaces
core/link                    sans-IO link engine: write queue, acks, watchdog, recovery
device/g1                    G1 wire format and driver (simulator-tested only)
device/g2                    G2/R1 wire format, Wire code generated from proto/g2, the driver
core/sim                     G2 + R1 simulator used by the tests, the CLI and the desktop app
platform/android, desktop    Bluetooth (Android, BlueZ), microphone, secret stores; native LC3 codec
tools/cli, capture, re       the dotlens CLI, capture decoding, schema extraction (proto-sync)
server/stocks-proxy          optional self-hosted service
```

- **Schema-driven protocol.** `proto/g2` holds the protobuf definitions; the Kotlin code is generated from
  them. `dotlens proto-sync` extracts the schema from a new release of the official app and proposes a patch
  ([docs/PROTO-SYNC.md](docs/PROTO-SYNC.md)).
- **Simulator.** `core/sim` models both lenses and the ring closely enough to run every feature, inject link
  faults and drive the UI without hardware; behaviour seen on real glasses is added to it with a test.

Decisions and their reasons are in [docs/decisions.md](docs/decisions.md); the original plan in
[docs/PLAN.md](docs/PLAN.md).

## Roadmap

- Hardware validation of every feature, one by one ([docs/hw-test.md](docs/hw-test.md)).
- G1 glasses: the official app's features are in ([list](docs/specs/g1-parity.md)), tested only against a simulator
  written from public notes. It needs someone with a G1.
- Offline, on-device speech-to-text, text-to-speech and a small LLM (optional, P9).
- Even cloud features, only behind the switch.
- Windows and macOS desktop builds.
- Compatibility with existing Even Hub apps (on hold until the built-in features work on hardware).
- iOS is not planned.

## Contributing

Issues and pull requests are welcome. Especially useful:

- Results from real hardware: what worked, what did not, with a debug bundle (Settings > Console, or
  `scripts/pull-debug.sh`) or a `dotlens hwcheck` report. Bundles mask the secrets the app stores and
  hwcheck reports mask device addresses, but read them before you attach them.
- Bluetooth captures of the official app for features not yet understood.

Contributions are licensed GPL-3.0-or-later, like the project. Please do not copy code from AGPL-licensed or
unlicensed sources; describing their behaviour or the facts they document is fine, and the source belongs in
[docs/provenance.md](docs/provenance.md). Run the tests of the modules you touched
(e.g. `./gradlew :core:features:jvmTest`); CI runs the rest. Security issues: see [SECURITY.md](SECURITY.md).

## Acknowledgements

DotLens builds on facts and behaviour documented by other projects. No code was copied from them unless
[docs/provenance.md](docs/provenance.md) says so.

- [g2-kit-unofficial](https://github.com/Commute773/g2-kit-unofficial) (MIT): protocol descriptors and ring
  captures.
- [evenRealities-openCFW](https://github.com/kalanihelekunihi/evenRealities-openCFW) (MIT): firmware behaviour,
  R1 framing and checksums.
- [MentraOS](https://github.com/Mentra-Community/MentraOS) (Apache-2.0): G2 and G1 command order and timings.
- [EvenDemoApp](https://github.com/even-realities/EvenDemoApp) (BSD-2-Clause): G1 reference.
- [G1_Extended](https://github.com/LabbeSimon/G1_Extended) (EUPL-1.2): G1 protocol notes; facts only.
- [G2CC](https://github.com/expectbugs/G2CC) (AGPL-3.0) and damage-wm (no licence): link-stability behaviour and
  ideas, facts only.
- [everything-evenhub](https://github.com/even-realities/everything-evenhub) and
  [evenhub-app-ui](https://github.com/JustinasLa/evenhub-app-ui) (MIT): icons.
- [liblc3](https://github.com/google/liblc3) (Apache-2.0, vendored), the Doto and Hanken Grotesk fonts
  (OFL-1.1).

## Licence

GPL-3.0-or-later. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
