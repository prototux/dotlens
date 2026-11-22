# Provenance

Where each piece of knowledge or code came from. Code copied from elsewhere must be listed here with its
licence; anything not listed was written for this project.

| Item | Source | Licence | How used |
|---|---|---|---|
| proto/g2/*.proto | evenapp v1 docs/protos, decoded from the Even app 2.3.2 protobuf descriptors (via g2-kit-unofficial, MIT) | MIT (descriptions of a wire format) | Copied; extended from the 2.4.1 extraction |
| tools/re/snapshots/2.4.1 | Extracted from Even app 2.4.1 (APKPure xapk) with blutter + tools/re, 2026-11-22 | — (facts about a format) | Message names, field numbers, strings |
| tools/re/*.py | evenapp v1 tools (same author) | MIT | Copied |
| Bluetooth stability behaviour | expectbugs/G2CC (AGPL-3.0): behaviour only, from its README, changelog and commit messages | — | Re-implemented; no code copied |
| Simulator ideas | expectbugs/damage-wm (no licence) | — | Ideas only; no code copied |
| G1 protocol (P9) | MentraOS G1.kt (Apache-2.0), EvenDemoApp (BSD-2-Clause) | Apache-2.0 / BSD-2 | Reference; any ported code gets a line here |
| Icons | even-realities/everything-evenhub, JustinasLa/evenhub-app-ui | MIT | Rasterised for the glasses |

Never copied: v1 `assets/reference/` (copyrighted screenshots), Even's bundled ASR model, FK Grotesk,
Nothing's NDot font, code from Gadgetbridge (AGPL).
