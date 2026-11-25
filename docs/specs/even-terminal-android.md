# Spec: a private Android client for even-terminal

Status: spec for a separate project, to be built by another Claude Code session. Written 2026-11-22.
The protocol reference is [even-terminal-api.md](even-terminal-api.md) (even-terminal v0.10.4).
Read both files completely before starting.

## 1. Goal

An Android app that lets the owner follow and drive their Claude Code (and Codex) sessions running
on their Linux workstation, from their phone, privately, over their own VPN. The workstation runs
Even Realities' `even-terminal` server (`npm i -g @evenrealities/even-terminal`, port 3456). The app is
a client of that server's HTTP + Server-Sent-Events API, replacing the official Even app for this
use (no glasses involved).

Must:
- list sessions, open one, see its live output (assistant text, tool activity, progress), send prompts,
  start new sessions, interrupt a turn;
- answer permission requests (allow / allow always / deny) and multiple-choice questions
  (`AskUserQuestion`) from the phone;
- notify the owner when a session needs them (permission request, question, turn finished, error),
  including when the app is in the background;
- work only through a private network path (WireGuard / Tailscale VPN to the workstation).

Not in scope: glasses or Bluetooth; any Even cloud service; editing files; running a terminal emulator;
modifying even-terminal itself.

## 2. Hard constraints

- **Licence and provenance.** even-terminal ships without a licence field. Do not copy, port or vendor
  any of its code. Implement the client from the API reference only. The app's own licence is the
  owner's choice (recommendation: GPL-3.0-or-later, like DotLens).
- **No Android emulator.** Never start an emulator or AVD on the build machine: it freezes the VM.
  Test logic with JVM unit tests and a fake server; the owner installs the APK on a real phone.
- **Build machine rules.** ~17 GiB RAM, no swap. Every Gradle run goes through
  `MEM=5 ~/.cache/amtest/heavy.sh timeout 1800 ./gradlew ...` with targeted tasks, then
  `./gradlew --stop`. Keep 10 GB of disk free. (The global CLAUDE.md has the full rules.)
- **The owner decides** architecture, dependencies, data formats and security trade-offs. Section 9
  lists the decisions to bring to them before building; inside an approved design, decide alone.

## 3. Protocol summary (details in even-terminal-api.md)

- Base URL `http://<host>:<port>/api`, default port 3456. Plain HTTP: even-terminal never speaks TLS.
- Auth: one static 128-bit bearer token. Send it **only** as `Authorization: Bearer <token>`, never
  as the `?token=` query parameter (URLs leak into logs).
- Pairing payload: the server prints a URL (also as a QR code)
  `http://<ip>:<port>?token=<token>&defaultProvider=<claude|codex>&name=<name>`. Parse host, port,
  token, provider and name from it.
- Input: `POST /prompt {text, sessionId?, provider?, cwd?}` (no `sessionId` = new session, answer
  202 `{sessionId}`), `POST /permission-response {sessionId, decision}`,
  `POST /question-response {sessionId, answer}` (`answer` is a JSON string of `{questionKey: text}`),
  `POST /interrupt {sessionId}`.
- Output: `GET /events?sessionId=<id>&needReplay=true` is an SSE stream. Each event's `data:` is one
  JSON message; the SSE `id:` is a monotonic message id. `:heartbeat` comments every 15 s. Message
  types: `status, user_prompt, text_delta, tool_start, tool_end, task_progress, permission_request,
  permission_result, user_question, question_answer, notification, running_stats, result, error`.
- Polling fallback: `GET /messages?sessionId=&after=<lastId>`; state: `GET /status?sessionId=`
  (`idle | busy | awaiting`); list: `GET /sessions?limit=`; account/model: `GET /info`.
- The server keeps a 500-message ring buffer per session. Resume after a reconnect with
  `needReplay=true` and drop messages whose id you already have, or poll `/messages?after=`.

## 4. Screens

1. **Servers.** Add a server by scanning the pairing QR code or pasting the URL; edit name, host,
   port, default provider; test connection (`GET /info`, shows account, model, version); delete.
   Several servers allowed (for example a workstation and a laptop).
2. **Sessions.** For the selected server: sessions from `GET /sessions` (title, provider, cwd,
   last activity, state badge idle/busy/awaiting), pull to refresh, "new session" (choose provider
   and working directory, type the first prompt).
3. **Session.** A conversation view built from the event stream:
   - user prompts; assistant text streamed from `text_delta`, rendered as Markdown with code blocks;
   - compact tool rows (`tool_start`/`tool_end`: name, summary, expandable input/output);
   - a progress bar from `task_progress`; a live ticker from `running_stats` (duration, tokens);
   - the turn result (cost, duration, tokens) and errors;
   - a prompt box (multi-line, send, voice input via Android's speech recogniser if the owner
     approves it, see §9) and an Interrupt button while busy.
4. **Approval sheet.** For `permission_request`: tool name, description, detail, and one button per
   offered option (`options[].key` is what you send back). For `user_question`: each question with
   its options (single or multi-select, show `description` and `preview`) and a free-text answer.
   The sheet also opens from a notification.
5. **Settings.** Theme (follow system; optionally the DotLens themes: Material 3, Nothing-inspired dot matrix,
   Even-style), notification preferences per event type, background mode (§6), about/licences.

## 5. Architecture

- Kotlin, Jetpack Compose (Material 3), minSdk 31, a single-activity app.
- Small modules or packages: `api` (HTTP + SSE client and the message model, no Android types),
  `data` (servers and cached session state), `notify` (background watching and notifications),
  `ui`. The `api` layer is pure Kotlin/JVM and fully unit-tested.
- Networking: OkHttp + okhttp-sse (Apache-2.0), kotlinx.serialization for JSON. Unknown message
  types and unknown fields must be kept and shown as "unsupported event", never crash: the server
  evolves.
- SSE client: reconnect with backoff, resume from the last message id (replay + de-duplicate), treat
  any byte (including `:heartbeat`) as liveness, consider the stream dead after 45 s of silence.
- Secrets: tokens encrypted with an Android Keystore AES-GCM key. Never log tokens, never put them
  in URLs, never in backups (`allowBackup=false` or exclude the store).
- Cleartext HTTP must be allowed only to the paired hosts. Prefer TLS through a reverse proxy (§7)
  when the owner sets it up.

## 6. Background notifications

The owner must learn about a permission request or a question while the phone is in a pocket.
Options (decision for the owner, §9):
- **A. Foreground service while a session is busy** (recommended): keeps the SSE stream open only
  while at least one watched session is `busy` or `awaiting`, with an ongoing notification; it stops
  when everything is idle. Immediate alerts, battery cost only during work.
- **B. Periodic polling** with WorkManager (`/status` for watched sessions, at least every 15 min,
  as Android allows). No persistent notification, but alerts can be up to 15 minutes late.

Either way: one notification channel per kind (needs approval, question, finished, error). An
approval notification has action buttons for the options when there are three or fewer, and the
decision is sent from the notification without opening the app.

## 7. Security model

- Threat: anyone holding the token controls a coding agent on the workstation (effectively remote
  code execution). Treat the token like an SSH key.
- Network: even-terminal should be bound to the VPN interface only (`even-terminal --tailscale` or
  `-i <wg-interface>`), never `--lan` on a shared network and never `--expose`. The app warns when
  the configured host is not a private or VPN address (RFC 1918, 100.64.0.0/10 CGNAT for Tailscale,
  fd00::/8) and refuses public addresses unless the owner overrides per server.
- Transport: WireGuard (Tailscale or plain WireGuard) encrypts the path. As an optional second layer,
  support HTTPS to a reverse proxy (for example Caddy on the workstation in front of 127.0.0.1:3456)
  with certificate pinning (pin the server's public key fingerprint at pairing time).
- The app never offers the `--expose` tunnel providers and never sends the token to anything but
  the paired host.
- Token rotation: when the server rejects the token (401 `auth_failed`), show "re-pair needed" and
  stop retrying.

## 8. Testing and acceptance

- Unit tests on the JVM for the API layer: parse every message type from fixtures written from
  even-terminal-api.md; SSE reconnection, replay and de-duplication; error shapes (400/401/404/500);
  unknown event types.
- A fake even-terminal server for tests (OkHttp MockWebServer, or a tiny Kotlin/Ktor test server)
  that scripts a full turn: prompt, thinking, text deltas, a tool call, a permission request, a
  question, the result.
- UI state holders tested without Compose; a handful of Compose UI tests on the JVM if cheap.
- Acceptance on the owner's phone against the real server (the owner runs these; no emulator):
  pair by QR; list sessions; follow a running Claude Code session live; approve a permission from
  the lock screen; answer a question; interrupt; start a new session; survive VPN drop and
  reconnect without losing or duplicating messages; no request ever leaves through a non-VPN
  address.

## 9. Decisions to take with the owner before building

1. App name, package id, licence (recommendation: GPL-3.0-or-later).
2. Background mode: A foreground service while busy (recommended) or B polling.
3. TLS: plain HTTP over the VPN only, or also the optional reverse proxy with pinning.
4. Voice input: Android `SpeechRecognizer` (may use Google's online service on some phones) vs the
   owner's own STT server (OpenAI-compatible `/v1/audio/transcriptions`) vs none.
5. Codex support in the first version, or Claude Code only.
6. Whether to share UI themes or code with DotLens (separate repo recommended; copy the theme
   tokens rather than depend on its modules).

## 10. Out of scope for the first version

Multiple users; push through Firebase or any third-party relay; editing files or viewing diffs
beyond what tool outputs show; tablet layouts; Wear OS.
