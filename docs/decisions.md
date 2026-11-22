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
