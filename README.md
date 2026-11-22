# NothingEven (codename)

A self-hosted companion for the Even Realities **G2** glasses and **R1** ring, for Android and the Linux
desktop, built on one Kotlin Multiplatform core. The glasses draw their own native apps (Even AI,
Conversate, Translate, Navigate, Teleprompt, QuickList, Dashboard, Notifications); this app feeds them
from **your** servers. Even's cloud is off by default.

Status: P7 integrated (simulator and JVM tests; nothing verified on hardware yet; firmware updates run on the simulator only). See [docs/PLAN.md](docs/PLAN.md), [docs/decisions.md](docs/decisions.md) and
[docs/status.md](docs/status.md).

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
ui               Compose Multiplatform screens and themes (Material 3, Nothing, Even-style)
platform/*       Bluetooth, mic, keystore: Android and Linux (BlueZ)
app/*            thin entry points
tools/*          capture decoding and the `ne` CLI; tools/re holds the APK schema extraction
proto/g2         protocol definitions (source of truth for the generated code)
server/*         small self-hosted services the app can use (stocks-proxy: Flask cache of Stooq/yfinance)
testdata/*       golden vectors and sample inputs (a labelled Conversate transcript for `ne conversate-eval`)
```

## Building

This machine's rule: every Gradle run goes through the memory-capped queue, one targeted task at a time.

```bash
MEM=5 ~/.cache/amtest/heavy.sh ./gradlew :device:g2:jvmTest --tests '*Frame*'
MEM=5 ~/.cache/amtest/heavy.sh ./gradlew :app:desktop:run
MEM=5 ~/.cache/amtest/heavy.sh ./gradlew :app:android:assembleDebug
./gradlew --stop
```

## Licence

GPL-3.0-or-later, see [LICENSE](LICENSE) and [NOTICE](NOTICE).
