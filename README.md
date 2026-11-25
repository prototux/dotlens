<img src="assets/brand/logo-512.png" alt="DotLens logo: dot-matrix glasses with one red dot" width="96">

# DotLens

A self-hosted companion for the Even Realities **G2** glasses and **R1** ring, for Android and the Linux
desktop, built on one Kotlin Multiplatform core. The glasses draw their own native apps (Even AI,
Conversate, Translate, Navigate, Teleprompt, QuickList, Dashboard, Notifications); this app feeds them
from **your** servers. Even's cloud is off by default.

Status: P8 integrated; ready for the first test on real glasses (D43). Everything so far runs on
the simulator and in JVM tests; **nothing is verified on hardware yet**. Firmware updates run on the simulator only.
See [docs/PLAN.md](docs/PLAN.md), [docs/decisions.md](docs/decisions.md) and [docs/status.md](docs/status.md).

For the hardware test: [docs/INSTALL.md](docs/INSTALL.md) (install, pairing, providers) and
[docs/hw-test.md](docs/hw-test.md) (the checklist, what to capture, what to watch).

## Layout

```
core/link        sans-IO link engine: write queue, acks, watchdog, recovery (the g2cc fixes)
core/device      interfaces: GlassesDriver, RingDriver, capabilities, events, render surfaces
device/g2        G2 wire format + Wire code generated from proto/g2 + the G2 driver
core/features    one feature per glasses app
core/providers   STT, LLM, TTS, search, weather, news, calendar, maps, decision models, lapin
core/net         the only HTTP client; enforces the Even-cloud switch
core/data        database, TOML config, secret store interface
core/sim         G2 + R1 simulator used by tests and the desktop app
ui               Compose Multiplatform screens and themes (Material 3, Nothing-inspired dot matrix, Even-style)
platform/*       Bluetooth, mic, keystore: Android and Linux (BlueZ)
app/*            thin entry points
tools/*          capture decoding and the `dotlens` CLI (simulator demos, `dotlens ask`, `dotlens hwcheck`); tools/re holds the
                 APK schema extraction
proto/g2         protocol definitions (source of truth for the generated code)
server/*         small self-hosted services the app can use (stocks-proxy: Flask cache of Stooq/yfinance)
scripts/*        test-kit helpers: build the APK + desktop app + `dotlens` into dist/, pull debug data from the phone
testdata/*       golden vectors and sample inputs (a labelled Conversate transcript for `dotlens conversate-eval`)
docs/            plan, decisions, status, install and hardware-test guides, firmware API notes
docs/specs/      protocol notes of third-party servers we talk to (even-terminal)
hw-reports/      scrubbed hardware-test reports; hw-reports/raw/ (raw pulls) stays out of git
```

## Quick start

Try it without glasses, on the desktop simulator (each Gradle run goes through this machine's memory-capped queue,
one task at a time):

```bash
MEM=5 ~/.cache/amtest/heavy.sh timeout 3600 ./gradlew :app:desktop:run --args=--sim
MEM=5 ~/.cache/amtest/heavy.sh timeout 3600 ./gradlew :tools:cli:installDist
tools/cli/build/install/dotlens/bin/dotlens sim-apps          # every glasses app on the simulated G2, headless
./gradlew --stop
```

With real glasses: build the test kit, install it, then follow the checklist.

```bash
scripts/build-test-kit.sh                           # dist/: debug APK, desktop app, dotlens CLI (version + git hash in the names)
adb install -r dist/dotlens-*-debug.apk
dotlens hwcheck                                          # desktop: guided link check, writes a scrubbed JSON report
scripts/pull-debug.sh --logcat --hci                # after a failure: debug bundle, app log, HCI log from the phone
```

## Building

Targeted tasks only; the full suites run in CI.

```bash
MEM=5 ~/.cache/amtest/heavy.sh timeout 3600 ./gradlew :device:g2:jvmTest --tests '*Frame*'
MEM=5 ~/.cache/amtest/heavy.sh timeout 3600 ./gradlew :app:android:assembleDebug
MEM=5 ~/.cache/amtest/heavy.sh timeout 3600 ./gradlew :tools:cli:test --tests '*hwcheck*'
./gradlew --stop
```

Never start an Android emulator on the build machine (D37); Android is tested with JVM unit tests and on the phone.

## Licence

GPL-3.0-or-later, see [LICENSE](LICENSE) and [NOTICE](NOTICE).
