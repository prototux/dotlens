# Provenance

Where each piece of knowledge or code came from. Code copied from elsewhere must be listed here with its
licence; anything not listed was written for this project.

| Item | Source | Licence | How used |
|---|---|---|---|
| proto/g2/*.proto | evenapp v1 docs/protos, decoded from the Even app 2.3.2 protobuf descriptors (via g2-kit-unofficial, MIT) | MIT (descriptions of a wire format) | Copied; extended from the 2.4.1 extraction |
| tools/re/snapshots/{2.3.2,2.4.1} | Extracted from Even app 2.3.2 / 2.4.1 (APKPure xapk) with blutter + tools/re, 2026-11-22 | — (facts about a format) | Message names, field numbers, enum values, BLE UUIDs; the raw strings, routes, hosts and paths stay local (D60) |
| tools/re/*.py | evenapp v1 tools (same author) | MIT | Copied |
| Bluetooth stability behaviour | expectbugs/G2CC (AGPL-3.0): behaviour only, from its README, changelog and commit messages | — | Re-implemented; no code copied |
| Simulator ideas | expectbugs/damage-wm (no licence) | — | Ideas only; no code copied |
| device/g1 (commands, layouts, reply codes, screen ids, events, limits), core/sim `g1/` | [G1_Extended](https://github.com/LabbeSimon/G1_Extended) `docs/protocol/*.md` at 602d7c9 (its analysis of the official app 1.6.5 and firmware 1.6.6); cross-checked with EvenDemoApp, MentraOS `G1.kt`, [Fahrplan](https://github.com/meyskens/fahrplan) `lib/models/g1/`, and [Even-G1-Firmware](https://github.com/JohnRThomas/Even-G1-Firmware) (map bit order and shades) | EUPL-1.2 / BSD-2-Clause / Apache-2.0 / BSD-2-Clause / MIT (unofficial) | Protocol facts re-implemented in Kotlin; no code copied. MentraOS's glyph table was not used |
| Icons | even-realities/everything-evenhub, JustinasLa/evenhub-app-ui | MIT | Rasterised for the glasses |
| ui/…/composeResources/font/doto.ttf | google/fonts commit 7380f7ce, `ofl/doto` (sha256 6f4fe7d3…) | OFL-1.1 (`doto_ofl.txt` shipped beside it) | Copied, renamed only (resource names must be identifiers) |
| ui/…/composeResources/font/hanken_grotesk.ttf | google/fonts commit c1eda923, `ofl/hankengrotesk` (sha256 813b3f8f…) | OFL-1.1 (`hanken_grotesk_ofl.txt`) | Copied, renamed only |
| ui/…/devices/Discovery.kt lens grouping | evenapp v1 `android/…/ble/Scanner.kt` (same author) | MIT | Grouping rules ported |
| core/data/…/config/V1Config.kt, V1Import.kt | evenapp v1 `python/eveng2/config.py` (same author) | MIT | Keys, aliases and defaults ported |
| platform/android notification ids, GATT op rules | evenapp v1 Android app (same author), see the file comments | MIT | Behaviour ported |
| core/providers ICS/RSS/weather codes | evenapp v1 Python providers (same author), see the file comments | MIT | Behaviour and mappings ported |
| platform/native/lc3/liblc3 | google/liblc3 (as vendored in evenapp v1) | Apache-2.0 (LICENSE beside it) | Vendored unmodified |
| platform/native/lc3/{lc3_jni.c,build_host.sh,CMakeLists.txt} | evenapp v1 `android/app/src/main/cpp/` (same author) | MIT | Ported, bounds checks added |
| device/g2 audio `MicPacketFilter`, `G2Mic`; core/device `FallbackAudioIn`; platform/android `AndroidMic` | evenapp v1 `android/…/audio/`, `native/NativeAudioSource.kt`, `host/AppHost.kt` (same author) | MIT | Behaviour ported |
| core/sim `ring/RingWire.kt`, device/g2 `ring/RingFrame.kt`, `RingFragments.kt` checksums and system layout (I115) | kalanihelekunihi/evenRealities-openCFW `r1/docs/protocol.md` §3-§5, `r1/src/r1_crc.c`, `r1_protocol.c` | MIT | Facts re-implemented; no code copied |
| testdata/vectors/ring_and_file.json `ring.*` vectors | Commute773/g2-kit-unofficial `ble/ring.test.ts` @33da3a7 (HCI captures of the official app) | MIT | Five captured byte strings copied as test data |
| G2 notification control and whitelist gates, sim notification model (I113) | openCFW `service_android_notify.c`, `display_ble_ancc_whitelist.c`, `message_notify_ctrl`, `service_ancc.c` | MIT | Behaviour re-implemented; no code copied |
| SID 4 control order and 400 ms gap, file writes without response (I113) | MentraOS `G2.kt`, `EvenFileService.kt` | Apache-2.0 | Facts only; no code copied |
| Left-lens handling, sync_info, file characteristic properties, news stream (I110-I114) | expectbugs/G2CC docs and behaviour; damage-wm overview | AGPL-3.0 / no licence | Facts only; no code copied |
| core/providers lapin client, OpenAI endpoint rule, chat/STT/TTS | evenapp v1 `python/eveng2/lapin/{client,assistant}.py`, `backends/` (same author) | MIT | Protocol and behaviour ported |
| core/features Even AI pipeline and voice intents | evenapp v1 `python/eveng2/native/even_ai.py` (same author) | MIT | Turn flow ported |

Never copied: v1 `assets/reference/` (copyrighted screenshots), Even's bundled ASR model, FK Grotesk,
Nothing's NDot font, code from Gadgetbridge (AGPL).
