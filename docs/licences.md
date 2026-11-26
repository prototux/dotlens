# Licences of dependencies

DotLens is GPL-3.0-or-later. Every direct dependency below is compatible with it. Versions are those in
`gradle/libs.versions.toml` and `server/stocks-proxy/requirements.txt`; transitive dependencies carry their own
licences in the built packages. Where code or data was taken from another project, see
[provenance.md](provenance.md).

## App (Android and desktop)

| Dependency | Version | Licence | Used for |
|---|---|---|---|
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, kotlinx.datetime | 2.4.21 / 1.11.0 / 1.13.0 / 0.8.0 | Apache-2.0 | language and core libraries |
| Compose Multiplatform | 1.12.2 | Apache-2.0 | UI on Android and desktop |
| AndroidX (Activity Compose and the libraries it brings) | 1.13.0 | Apache-2.0 | Android UI host |
| Wire (Square) | 7.2.2 | Apache-2.0 | protobuf code generation and runtime |
| Ktor client with the OkHttp engine | 3.6.1 | Apache-2.0 | every HTTP, SSE and WebSocket request (`core/net`) |
| SQLDelight (Android and SQLite JVM drivers) | 2.4.1 | Apache-2.0 | local database |
| ktoml | 0.7.1 | MIT | `config.toml` |
| bluez-dbus, dbus-java, dbus-java-transport-junixsocket (junixsocket) | 0.3.5 / 5.2.0 | MIT (junixsocket: Apache-2.0) | Bluetooth and Secret Service on Linux |
| Nordic Android-DFU-Library | 2.5.0 | BSD-3-Clause | R1 ring firmware updates (simulator only for now) |
| liblc3 (Google), vendored C under `platform/native/lc3` | — | Apache-2.0 | glasses microphone audio decoding |
| Doto, Hanken Grotesk fonts | — | OFL-1.1 (licence files beside the fonts) | Dot matrix and Even-style themes |
| Glasses icons from everything-evenhub and evenhub-app-ui | — | MIT | glasses menu and plugin icons |

## Tests only (not shipped)

| Dependency | Licence |
|---|---|
| kotlin.test, kotlinx-coroutines-test, Turbine | Apache-2.0 |
| Ktor MockEngine | Apache-2.0 |
| JUnit 4 (Android unit tests) | EPL-1.0 |

## Optional server (`server/stocks-proxy`)

| Dependency | Licence |
|---|---|
| Flask | BSD-3-Clause |
| yfinance (brings pandas, numpy, requests) | Apache-2.0 (BSD-3-Clause, BSD-3-Clause, Apache-2.0) |
| gunicorn | MIT |
| pytest (tests only) | MIT |
