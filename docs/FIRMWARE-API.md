# Even firmware API (download + signing)

What the official Even app (`com.even.sg`) does to check for and download firmware, recovered by
reading the decompiled 2.4.1 `libapp.so`, and how NothingEven re-implements the **download** side
(decision D35). Flashing is **not** in this document and **not** implemented: no real G2 OTA frame
is sent before the C16 capture (PLAN §5 P7, FIRMWARE SAFETY RULES).

Sources: `evenapp-v1/evenapp/docs/FIRMWARE.md`; the 2.4.1 APK blutter output
(`asm/even/common/api/.../glasses_even_api_authenticator.dart`, `.../api_service.dart`,
`even_core/network/protocol/signature_util.dart`, `.../ota/ota_firmware_file_validator.dart`,
`even_core/network/clients/even_cdn_client.dart`, `.../support/api/even_api_envelope.dart`);
re-run with `tools/re/extract_signing.sh` (see §7). All field numbers and strings below are quoted
from that output; anything not seen there is called out.

## 1. Status

| Part | State |
|---|---|
| Request signing (`EvenSignature`) | **Recovered** (algorithm + embedded key, §3). HMAC input element order partly inferred. |
| Version check (`check_firmware` / `check_latest_firmware`) | Recovered (§4). No "list all versions" endpoint exists — latest (or the update for a given version) only. |
| `DeviceOtaInfo` model | Recovered (§4). |
| Response envelope + codes | Recovered (§5). |
| File download (CDN) + hash check | Recovered (§4, §6). |
| Ring DFU zip | Same endpoint with `is_ring=true`; file is a Nordic Secure DFU `.zip` (§6). |
| Real flashing | **Out of scope, disabled** (§8). |

## 2. Hosts (gated)

- Check: `https://api2.evenreal.co/v2/g/check_latest_firmware` (latest),
  `/v2/g/check_firmware` (update offered for the current version),
  `/v2/g/internal/check_firmware` (debug/internal). Production host is
  `EvenEnvironment.release`'s API base (`even_network_environment.dart`).
- Download: CDN fall-back list, in order: `cdn-az.evenrealities.com`, `cdn.evenreal.co`,
  `cdn-az.even-realities.com` (`even_cdn_client.dart`, `cdnCandidatesSnapshot`). The file URL is a
  CDN base + the `subPath` field.

All are Even hosts, so they are blocked by default (`:core:net` `EvenCloud`). The download gate
(§8) opens **only these hosts**, **only** for the firmware feature, **only** during one
user-confirmed request.

## 3. Request signing — `EvenSignature`

`SignatureUtil.calculateSignature` (`even_core/network/protocol/signature_util.dart`). Identical
function and key in 2.3.x and 2.4.1 (same `pp` string). The signed request carries these extra query
parameters (`GlassesEvenApiAuthenticator._authenticateCaptured`): `authv=2`, `nonce`, `request-id`,
`common`, `user-agent`, `token` (when logged in), `region` (when set), and `sign`.

**Algorithm (verified from the assembly):**

1. Build a list of string components:
   - the HTTP method (`"GET"` for the firmware check);
   - a few scalar components the caller passes positionally — from the authenticator these are the
     request **path**, the auth **token**, and the per-request **nonce** material; each is included
     only when non-empty;
   - the request's **query parameters** canonicalised: entries **sorted by key**, each formatted
     `key=value`, joined with `"&"`;
   - **only for POST/PUT/PATCH**, the request **body**.
2. **Sort** that whole list and **join with `"\n"`** → the canonical message.
3. `sign = base64( HMAC_SHA256( key = utf8(SIGN_KEY), message = utf8(canonical) ) )`, standard
   padded base64. Sent as the `sign` query parameter.

The per-element inclusion, the sorted `key=value&…` query block, the POST/PUT/PATCH-gated body
append, the outer sort, the `"\n"` join, HMAC-SHA256 and the base64 of the digest are all read
directly from the disassembly (`Hmac(Sha256)`, `Utf8Encoder`, `Base64Codec.encode`, `sort`,
`join("\n")`, `join("&")`). The **exact identity and order** of the three scalar components
(path / token / nonce) is inferred from the call site, not certain; because the list is sorted
before hashing, their order does not change the result, but *which* three values they are could
differ. Confidence: high on the shape and the key; medium on the precise scalar set.

**Embedded key (a fixed app secret, NOT user-derived):** a 64-character lower-case hex string
(fingerprint `a7964f…b404`, the same in 2.3.x and 2.4.1), printed by `tools/re/extract_signing.sh` from a
blutter output. The key value is deliberately not in this repository (integrator, P7: shipping it is the
architect's decision, D16/D35).

It is used as the **UTF-8 key bytes** of the HMAC (i.e. a 64-byte key, the ASCII of the hex, *not* the
32 decoded bytes). The user pastes it, with the login token, into the "Even account (firmware)" provider
(D46; secret store keys `providers.even_account.even.sign_key` and `.token`, write-only on the Providers
screen). Until both are there, or while the key is not 64 lower-case hex characters, the firmware screen
disables "Check Even servers" and says why.

### Signing inputs

| Input | Source in the app | How NothingEven supplies it |
|---|---|---|
| HTTP method | the request | `"GET"` for the check |
| path | `PreparedApiRequest.path` | the endpoint path |
| token (`API-Auth`) | `ApiSessionSnapshot` | "Even account (firmware)" provider, `token` (pasted by the user) |
| nonce | `_newNonce()` = 16 random bytes as 32 hex chars | `FirmwareRequestContext.nonce` |
| request-id | `_newRequestId()` | `FirmwareRequestContext.requestId` |
| `common` | `_buildCommon` / `_encodeCommonHeader` (§4) | `FirmwareRequestContext.commonHeader(state)` |
| user-agent | `_currentAppUserAgent()` | `FirmwareRequestContext.userAgent` |
| region | `_currentRegion()` | `FirmwareRequestContext.region` |
| sign key | embedded `pp` string | "Even account (firmware)" provider, `sign_key` (from `extract_signing.sh`) |

`ts` inside `common` is an ISO-8601 UTC timestamp (`DateTime.now().toUtc().toIso8601String()`), so
the signature is time-bound; replay is bounded by `nonce` + `ts`.

## 4. Version check

`ApiServiceCommonExt._checkFirmwareSource` (`api_service.dart`). Method **GET**. Query carries
`is_ring` (bool) plus the signed/auth params of §3 and, from `_buildCommon`, the device+app context
(the `common` value). `firmwareRequestVersions` injects the glasses leg versions (`verL`, `verR`,
and a single-leg OTA-recovery version) and ring version into `common`.

`common` keys seen (`_buildCommon`, url-encoded `key=value&…`): from `AppEnv.toHeader` —
`platform, package, versionName, build, brand, model, osVersion, carrier, mcc, mnc, buildTime,
appId, v, deviceName` (`deviceId` removed); then `openUdid, os, sn, verL, verR, ringSn, ringVer,
channel(=googlePlay), sttLanguage, region, sysLanguage, appLanguage, ts, language, tzName, dateFmt,
timeFmt, unit`.

**Response** is the standard envelope (§5) with `data` = `DeviceOtaInfo`.

### `DeviceOtaInfo` (JSON)

From `_$DeviceOtaInfoFromJson` / `_$DeviceOtaInfoToJson`:

| Field | Type | Notes |
|---|---|---|
| `id` | int | |
| `createdAt`, `updatedAt` | string | |
| `enable` | bool? | |
| `fileId` | int | |
| `fileSign` | string? | lower-case MD5 (32 hex) or SHA-256 (64 hex) of the file (§6) |
| `fileSize` | int (bytes) | |
| `message` | string? | |
| `minAppVer` | string? | |
| `mode` | int enum | `FirmwareUpdateMode`: **1=optional, 2=silent, 3=force** |
| `name` | string? | |
| `region` | string? | |
| `sn` | string? | |
| `subPath` | string? | path appended to a CDN host → the download URL |
| `title` | string? | |
| `type` | int | |
| `uid` | int | |
| `version` | string? | |

`hasDownloadableFirmware` = a non-blank `version` **and** a non-blank `subPath`
(`DeviceOtaInfo.hasDownloadableFirmware`).

## 5. Response envelope and codes

`EvenApiEnvelope.parse` (`even_api_envelope.dart`): `{ "code": num, "msg": string, "data": …,
"details": … }`. Business success is `code == 200` (HTTP transport success is 200–299,
`even_api_response_processor.dart`). Recovered business error codes
(`GlassesEvenApiErrorCode`, name → code):

| Code | Name |
|---|---|
| 7 | paramError |
| 400 | accessFailed |
| 401 | tokenExpired |
| 1100 | noData |
| 1101 | emailExist |
| 1102 | emailOrPasswordError |
| 1103 | notSupport |
| 1104 | operationTooFast |
| 1105 | codeError |
| 1106 | userNotExist |
| 1114 | notUseOldPassword |
| 1118 | verificationCodeLimited |
| 1119 | accountLocked |
| 1211 | feedbackRateLimited |
| 1302 | evenHubPluginDownloadUrlBusinessFailure |
| 1303 | evenHubResourceUnavailable |
| 1401 | healthDirtyData |
| 1700 | healthCloudProcessingDisabled |

(`GlassesEvenApiErrorCode`, decoded from `objs.txt`; the client treats any `code != 200` as a
failure and surfaces `msg`.)

## 6. Download + verification

`EvenCdnClient.download` streams the file from the first reachable CDN host (fall-back on failure),
onto `subPath`. `OtaFirmwareFileValidator.validate` then checks:

- file **exists** and is **non-empty**;
- **size** equals `fileSize` (`fileSizeMismatch`);
- `_validateFileSign`: trim `fileSign`; if empty → skip ("compat"); match `^[0-9a-f]+$`; length 32 →
  **MD5**, 64 → **SHA-256**; compare lower-case hex; any other length → skip.
- For glasses, a `_validateG2Structure` step parses a `BleG2OtaHeader` (`otaMagic1, components,
  otaMagic2, payloadCrc32`) — **header layout unknown, modelled as a placeholder only** (FIRMWARE.md,
  PLAN C16). NothingEven does the size + sign checks; the G2 header parse is left to the P7 OTA/sim
  work and is not required to *download* and store the file.

NothingEven mirrors the size + `fileSign` logic (`FirmwareHashes.checkSign`) but does not count a
skipped hash as a pass (D35): a file is `verified` only when a 32- or 64-hex `fileSign` was compared
and matched. With no usable `fileSign` it is kept only when `fileSize` was given and matched, and the
screen shows it with a warning (simulator runs only, never real hardware); with neither, or an empty
file, the download is refused and nothing is stored.

**Ring:** same check endpoint with `is_ring=true`; `subPath` points to a Nordic Secure DFU `.zip`
(FIRMWARE.md; `ring_ota_*` services). Downloaded and stored the same way; flashing is Nordic DFU
(Android library, approved), out of scope here.

## 7. Re-running the extraction

`tools/re/extract_signing.sh <blutter-out-dir> [libapp.so]` greps a blutter output for the signing and firmware
functions and prints the key strings. It first checks the `libapp.so` blutter read against the hashes pinned in
`tools/re/VERSIONS` (`APP_2_4_1_LIBAPP_SHA256` for 2.4.1) and refuses an unpinned one (docs/PROTO-SYNC.md); blutter SIGSEGVs after `even_connect`/`even` are disassembled, which is
after these functions, so the output is complete. The large blutter output (~450 MB) is deleted after
use (memory/disk rules).

## 8. Flashing is disabled (safety)

- NothingEven **downloads** firmware only. It sends **no** OTA/DFU wire frame to real hardware in
  this phase.
- A config flag `firmware.real_flash_enabled` must exist and default **false**; the real-flash code
  path (P7) must additionally require an explicit, typed, per-run user confirmation and must refuse
  while the flag is off, with the UI saying plainly that flashing real hardware is disabled pending a
  capture of an official update (C16) and the user's OK (no guessed OTA header wire values).
- Until C16, the OTA/DFU flow runs against the simulator only (PLAN §5 P7).

## 9. Download gate (decision D35)

- `:core:net` gained an optional `NetSettings.scopedGrant` (`ScopedGrant(feature, hosts)`): the
  named hosts are reachable by that one feature even with the Even cloud off. It does not relax
  offline mode or the cleartext rule.
- `FirmwareDownloadGate.withGrant(confirmation) { … }` sets the grant to `{firmware feature} ×
  {api2.evenreal.co + the three CDN hosts}` for the duration of one confirmed operation and always
  clears it after. The app composes `gate.grant.value` into the global `NetSettings`.
- `FirmwareDownloadConfirmation.fromUser(accepted)` is the user's answer to a warning that names
  Even's servers (`warningText()`). Without it the client refuses before any socket.
- Scope is enforced three ways and tested: the grant opens only the firmware hosts (a non-firmware
  Even host stays blocked even under the grant), only the firmware feature (another feature gets
  nothing), and only for the confirmed request (the grant is cleared on return and on failure).
