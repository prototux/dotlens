# even-terminal network API reference (v0.10.4)

Derived solely by reading behavior (HTTP/SSE/WS wire format, config file shape) from the
installed package at `/usr/lib/node_modules/@evenrealities/even-terminal`. `package.json`
carries no `license` field (the bundled README says MIT, but the shipped manifest doesn't
declare one), so this document speaks only to the network protocol — no source was copied,
beyond a handful of single-word JSON field/type-tag names needed to pin the wire format.

Key correction to the brief: **there is no WebSocket endpoint for the Even app.** The phone
app talks HTTP (`POST`) for commands and **Server-Sent Events** (`GET /api/events`, not WS)
for the output stream. The one real WebSocket server (`/api/claude-sync/ws`) is **loopback-only**
(rejects any non-127.0.0.1/::1 origin) and is used by the local `even-terminal claude` CLI
wrapper to sync with the server — not by the phone app. A second WebSocket (plain, unauthenticated,
JSON-RPC 2.0, `ws://127.0.0.1:8765`) is the Codex `app-server`, also purely local/internal.

## 1. Transport

- HTTP/SSE server, default port **3456** (`--port`/`-p`, `PORT` env, `config.port`).
- Bind address per network mode: `--lan` (default: all interfaces, server picks/advertises a
  private IPv4 via regex `^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)`), `--tailscale` (binds
  to `tailscale ip -4` output), `-i/--interface/--if <name>` (binds to that NIC's IPv4). All
  three remain mutually exclusive with each other and with `--expose` (`bin/cli.js` throws:
  `"--lan, --tailscale, and --interface are mutually exclusive"` / `"--expose cannot be combined
  with --lan or --tailscale"`). A loopback (127.0.0.1) listener is always kept alive in addition
  to the external bind, for local `claude`/`codex` CLI wrappers.
- CORS: disabled unless `--allow-cors` (env `EVEN_ALLOW_CORS=1`) is passed; then permissive `cors()`.
- `--expose <pinggy|bore|ngrok>`: spawns a public tunnel to the local port.
  - **pinggy**: `ssh -p 443 -R0:localhost:<port> a.pinggy.io` — TLS terminated by Pinggy's edge (https URL parsed from SSH output).
  - **bore**: `bore local <port> --to bore.pub` — the client regex (`dist/expose/providers/bore.js`) builds the public URL as `http://bore.pub:<port>` — **plain HTTP, no TLS**, traffic unencrypted to bore.pub.
  - **ngrok**: `ngrok http <port>` — URL read back from ngrok's local API; ngrok provides TLS (`https://*.ngrok...` matched by regex).
- Tailscale: no app-level TLS is added by even-terminal; it relies on Tailscale's own WireGuard encryption between devices. Traffic inside the tailnet is plaintext HTTP but encrypted at the WireGuard layer.
- even-terminal itself never speaks TLS/HTTPS directly (plain `http.createServer`) in any mode — LAN, Tailscale, and interface modes are all plaintext HTTP on the local segment; only `pinggy`/`ngrok` add TLS, and only at their public edge.

## 2. Auth

- Single static bearer token, generated with `randomBytes(16).toString("hex")` (128-bit, 32 hex chars) — either at first-run wizard time (`bin/config.js: generateToken()`) or, if unset, freshly per-process in `dist/index.js` (`BRIDGE_TOKEN` env > config.json `token`).
- Checked by Express middleware (`dist/index.js: auth()`) on every `/api/*` route **except** `POST /api/claude-sync/hook` (registered before the auth middleware, and additionally restricted to loopback remote addresses).
- Accepted forms: header `Authorization: Bearer <token>`, or query string `?token=<token>`. Mismatch → `401 {"error":{"code":"auth_failed","message":"Unauthorized"}}`.
- Local CLI wrappers (`even-terminal claude`/`codex`) discover the running server via a pidfile at `~/.even-terminal/instances/<pid>.json` (mode 0600, JSON: `{pid, platform, startedAt, port, token, cwd, codexAppServerPort}`) and call with `Authorization: Bearer <instance.token>` (`bin/cli.js:850`).
- Persistent config: `~/.even-terminal/config.json` (override with `--config <path>`), mode `0600`. Schema (`version` must equal `1`):
  ```json
  {
    "version": 1,
    "provider": "claude" | "codex",
    "cwd": "<absolute path>",
    "network": { "mode": "lan" } | { "mode": "tailscale" } | { "mode": "interface", "name": "<nic>" } | { "mode": "expose", "provider": "pinggy"|"bore"|"ngrok" },
    "port": 3456,
    "token": "<32 hex chars>",
    "name": "<optional display name>",
    "claude": { "useSystemCli": false, "allowedTools": ["Read", ...] }
  }
  ```
  Precedence: CLI flag > env var > config file > built-in default. `config token '<new>'` rotates it (old sessions/pairings invalidated immediately — no grace period, no rotation versioning).
- QR/pairing payload (`dist/startup/common.js: buildClientQuery/printServerBanner`) is **not JSON** — it's a plain URL printed as text and rendered as a QR code:
  `http://<lan-or-tailscale-ip>:<port>?token=<token>&defaultProvider=<claude|codex>&name=<optional>`
  The app is expected to parse this URL itself to get host, port, token, default provider, display name.
- Logs/console redact the token query param (`dist/http-log.js: redactTokenQueryParam`) but headers are not redacted from log lines (only the URL is logged).

## 3. HTTP routes (all under `/api`, all require auth except the hook endpoint)

| Method | Path | Params | Notes |
|---|---|---|---|
| GET | `/sessions` | query: `provider?`, `cwd?`, `limit?` (default 10) | `{sessions: [{id,title,timestamp,cwd,provider,status}]}`. Status back-filled via `getSessionStatus` for first 10. On error: `{sessions:[], error}` (200, not 500). |
| GET | `/info` | query: `provider?` | `{account:{email,organization,subscriptionType}, model, version, provider, extra:{expose:"off"|"tailscale"|"pinggy"|"bore"|"ngrok"|"other"}}`. 500 on failure: `{error:{code:"info_failed",message}}`. |
| GET | `/update-check` | — | `{...currentVersion, newestVersion, updateAvailable}` from npm registry check; soft-fails to `{..., newestVersion:null, updateAvailable:null, error}`. |
| POST | `/prompt` | body: `{text, sessionId?, provider?, cwd?}` | Creates a session if `sessionId` omitted (uses `cwd` or configured project dir). 400 if `text` missing. 202 `{ok:true, sessionId, provider}` — **async**, actual output arrives over SSE. Errors use `err.statusCode` or 500. |
| POST | `/permission-response` | body: `{sessionId, decision, provider?}` | `decision` one of the keys offered in the last `permission_request` (`allow`/`allowAlways`/`deny`, or provider-specific). 400 missing sessionId; 404 unknown session; 400 if no permission pending or decision not offered; else `{ok:true}`. |
| POST | `/question-response` | body: `{sessionId, answer, provider?}` | `answer` is a JSON string of `{questionKey: answerText}` (falls back to plain text applied to all pending questions). Same 400/404 semantics. |
| POST | `/interrupt` | body: `{sessionId, provider?}` | Aborts the running turn. 400/404 as above, else `{ok:true}`. |
| GET | `/status` | query: `sessionId` (required), `provider?` | `{state, sessionId, provider}`, `state` ∈ `idle`\|`busy`\|`awaiting`. 404 if unknown. |
| GET | `/messages` | query: `sessionId` (required), `after?` (int, default 0), `provider?` | `{messages:[{id,...msg}], state, sessionId, provider}` — polling fallback to SSE, reads the same in-memory ring buffer (500 msgs/session) as `/events`. |
| GET | `/debug/thread/:id` | query: `provider?` | Raw provider transcript dump (`claude`: SDK session messages; `codex`: `thread/read`; others: reconstructed history). Debug/dev use. |
| GET | `/debug/status/:id` | query: `provider?` | Re-derives status straight from provider-native data (bypasses the live session cache). |
| GET | `/sessions/:id/history` | query: `limit?` (capped to 10), `provider?` | `{history:[{role,text}, ...]}`, last N turns. |
| GET | `/metrics` | — | `{codex:{subscribedSessions:[...]}}`. |
| POST | `/codex/ensure-app-server` | — | Lazily starts the local Codex app-server (`ws://127.0.0.1:8765`) before `even-terminal codex --remote` attaches. `{started, port}` or 500. |

A shared pre-route guard 400s any request whose `?provider=` or body `provider` isn't one of `claude`,`claude-sync`,`codex`.

## 4. Event stream — `GET /api/events?sessionId=<id>[&needReplay=true]` (Server-Sent Events, not WS)

- `text/event-stream`; `:ok` comment sent immediately; if `needReplay=true`, backlog (ring buffer, max 500 msgs/session, but never evicts the start of an in-progress turn) is replayed first, each as `id: <n>\ndata: <json>\n\n`.
- Heartbeat: `:heartbeat\n\n` comment every **15s** (SSE comment, not a typed message — client should treat any receipt as liveness, not parse it as JSON).
- Message envelope on the wire: raw `{...msg}` JSON (SSE `data:` line) with a server-assigned monotonic `id` prefixed as the SSE event id (also duplicated into the JSON body when fetched via `/messages`).
- **Message types** (observed being emitted across `claude`, `claude-sync`, and `codex` providers — this is the full client-facing vocabulary):

| `type` | Fields | Meaning |
|---|---|---|
| `status` | `state` (`busy`\|`idle`\|`think_start`\|`think_end`\|`text_start`\|`text_end`), `sessionId`, `provider` | Session/turn lifecycle and sub-turn phase (model "thinking" vs streaming visible text). |
| `user_prompt` | `text` | Echo of the prompt that started/continued the turn (useful for a client that didn't send it itself, e.g. claude-sync TUI). |
| `text_delta` | `text` | Streamed assistant text chunk. |
| `tool_start` | `name`, `toolId` | A tool call began. |
| `tool_end` | `name`, `toolId`, `summary`, `detail:{input,output}` | Tool call finished; `summary` is a short human description (see `summarize.js`), `detail.output` stringified (stdout+stderr merged, or JSON). |
| `task_progress` | `completed`, `total`, `current` | From `TodoWrite` tool calls (claude only), auto-approved. |
| `permission_request` | `toolName`, `description`, `detail`, `toolUseId`, `options:[{text,key}]`, `suggestions` | A tool needs approval. `options` keys are exactly what `/permission-response.decision` must echo back (`allow`, optionally `allowAlways`, `deny`). `detail` truncated to ~200 chars. |
| `permission_result` | `toolName`, `summary`, `decision` (`allowed`\|`always`\|`denied`) | Resolution of the above. |
| `user_question` | `questions:[{question,header,multiSelect,options:[{label,description,preview}]}]`, `toolUseId` | `AskUserQuestion` tool — client must present option(s) and reply. |
| `question_answer` | `answers:{<questionKey>:<answerText>}` | Echo of the resolved answer map. |
| `notification` | `title`, `message` | Hook-sourced notices (e.g. Claude's `Notification` hook) and API-retry notices. |
| `running_stats` | `durationMs`, `inputTokens`, `outputTokens` | Emitted every 10s while busy — live cost/usage ticker. |
| `result` | `success`, `text`, `sessionId`, `costUsd`, `provider`, `turns`, `durationMs`, `inputTokens`, `outputTokens` | Turn finished (success or error/interrupt — `text` carries the error message or "Interrupted by user"). `idle` status follows separately once the process fully drains. |
| `error` | `message` | Unrecoverable session error (e.g. SDK query failure). |

No client→server WS "input" messages exist for the phone app — all input is HTTP POST
(`/prompt`, `/permission-response`, `/question-response`, `/interrupt`). Session **create**
= `POST /prompt` without `sessionId`; **list** = `GET /sessions`; **attach/resume** =
`POST /prompt` with an existing `sessionId` (or just open the SSE stream for it) — there is
no explicit "attach" RPC, resuming is implicit in reusing the id.

### Internal, loopback-only WS protocols (not used by the Even app)
- `ws://<host>/api/claude-sync/ws` (upgrade handled in-process, rejects remote origins): wrapper↔server messages `hello{wrapperId,cwd}`→`hello_ack{wrapperId}`, `unregister{sessionId}`, `interrupt_notify{sessionId}` client→server; `registered{sessionId}`, `register_reject{reason}`, `stdin{text}`, `interrupt` server→wrapper. Backs the experimental `claude-sync` provider (see §5).
- `ws://127.0.0.1:8765` — Codex's own `app-server`, plain JSON-RPC 2.0 (`thread/list`, `thread/read`, `thread/start`, `thread/resume`, `thread/turns/list`, `turn/start`, `turn/interrupt`, `thread/unsubscribe`, `account/get`, notifications). Unauthenticated by design (loopback only); even-terminal is just a client of it.

## 5. Session model

- **Providers**: `claude` (Claude Agent SDK, in-process `query()`, one `ClaudeSession` per id, resumable via SDK `resume:`), `claude-sync` (experimental: a real `claude` CLI TUI process, driven by Claude Code hooks posted to `/api/claude-sync/hook` from a wrapper script, synced into the same event vocabulary via a phase-machine `WrappedSession`), `codex` (talks to Codex's native `app-server` over WS; real bidirectional multi-client thread sharing — README states this is more reliable than claude-sync because Codex has an actual shared-session protocol and Claude does not).
- `claude` is the default provider name but **resolves to `claude-sync`'s implementation** unless `--use-original-claude` is passed (`USE_ORIGINAL_CLAUDE` flag flips `providerRegistry.claude`).
- `cwd`: new sessions default to the configured project directory (`PROJECT_DIR` env / config `cwd`); resuming a session keeps its original cwd even after a server restart. `GET /sessions` is unfiltered by cwd unless the client passes `?cwd=`.
- History: Claude history is read straight from `~/.claude/projects/**/<sessionId>.jsonl` via the Agent SDK (`findSessionFile`, `getSessionMessages`); Codex via its own app-server storage/rollout.
- Auto-approved tools (no `permission_request` round-trip): `Read, Glob, Grep, ToolSearch, WebSearch, WebFetch, TaskOutput, ExitPlanMode, ListMcpResources, ReadMcpResource` always, plus `TodoWrite`/`TaskUpdate` (callback-managed, still emit `task_progress`/log but skip the prompt) — configurable via `--claude-allowed-tools`/`claudeAllowedTools`. A small built-in Bash allowlist (`ls|cat|head|tail|wc|pwd|echo|printf|date|whoami|which|type|file|stat|du|df|printenv|uname|hostname|id|git status/log/diff/show/rev-parse`, rejected if it contains shell metacharacters `;&|<>\`\r\n$(`) also skips confirmation.
- **claude-sync**: syncs a real interactive `claude` CLI session with the app by intercepting Claude Code's own hooks (`UserPromptSubmit`, `PreToolUse`, `PermissionRequest`, `PostToolUse`, `Stop`, `Notification`) posted locally by a wrapper (`src/claude-sync/wrapper.mjs` + `hook-poster.mjs`) to `/api/claude-sync/hook` (loopback-only, no token), translating them 1:1 into the same `user_prompt/tool_start/tool_end/permission_request/user_question/result/status` vocabulary the app already understands, and relaying app-side answers back to the CLI's stdin/interrupt over the internal WS.
- **Summary condensation**: text fields sent to clients are generically truncated (`detailFromInput`/`truncate` → 200 chars for tool-input-derived detail text; 80 chars when just logged; `summary-format.js: truncate/oneLine` collapse whitespace and add `...`). **No 576×288-pixel-aware line wrapping, paging, or width-in-characters logic exists in even-terminal** — that layout work is entirely client-side in the Even app; the server only sends plain UTF-8 text deltas and short summaries.

## 6. Mapping to G2 `TerminalDataPackage` (all inferred — even-terminal has no BLE/proto code; the Even app owns that translation)

| even-terminal event | Likely `TerminalDataPackage` message | Confidence |
|---|---|---|
| `status{state:"busy"}` | `TerminalSessionStateUpdate{state: SESSION_STATE_THINKING or TOOL}` | inferred |
| `status{state:"think_start"/"think_end"}` | `TerminalThinkingWordSync` (text) + `TerminalSessionStateUpdate{SESSION_STATE_THINKING}` | inferred |
| `status{state:"text_start"/"text_end"}` | `TerminalSessionStateUpdate{SESSION_STATE_RESPONDING}` | inferred |
| `status{state:"idle"}` | `TerminalSessionStateUpdate{SESSION_STATE_IDLE}` | inferred |
| `text_delta` | `TerminalContentUpsert{kind: CONTENT_KIND_AGENT_RESULT}` (streamed, same `contentId`, framed by `TerminalContentSync{BEGIN}`/`{END}`) | inferred |
| `user_prompt` | `TerminalContentUpsert{kind: CONTENT_KIND_USER_INPUT}` | inferred |
| `tool_start`/`tool_end` | `TerminalSessionStateUpdate{SESSION_STATE_TOOL}` + `TerminalContentUpsert{kind: CONTENT_KIND_TOOL_ACTIVITY}` | inferred |
| `task_progress` | folded into a `CONTENT_KIND_TOOL_ACTIVITY` upsert (no dedicated proto field) | inferred, weak |
| `permission_request` / `user_question` | `TerminalQuery{queryId, question, options[]}` + `TerminalOverlayFocus{OVERLAY_QUERY}` / `TerminalDisplayState{overlay: OVERLAY_QUERY}` | inferred, fairly confident (shape match: options↔`TerminalQueryOption`) |
| app's reply to either | `TerminalQueryReply{queryId, optionId}` → server's `/permission-response` or `/question-response` | inferred |
| `permission_result` / `question_answer` | `CONTENT_KIND_ANSWER` upsert, overlay cleared (`OVERLAY_NONE`) | inferred |
| `result` | final `CONTENT_KIND_AGENT_RESULT` upsert + `SESSION_STATE_IDLE` | inferred |
| `error` | `TerminalErrorMsg{errCode}` | inferred |
| `notification` | no clean match; possibly `TerminalAwaitUserDismiss` or just another content upsert | inferred, weak |
| SSE `:heartbeat` | `TerminalHeartBeat` | inferred |
| `GET /sessions` result | `TerminalSessionList`/`TerminalSessionListItem` (sent inside `TerminalOpenContext` on connect) | inferred |
| `POST /interrupt` | app sends `TerminalAgentInterrupt` → server call | inferred |
| new session w/o id | `TerminalNewSessionRequest` → `TerminalNewSessionStart` → server `POST /prompt` | inferred |
| session switch | `TerminalSessionSwitchRequest` → `TerminalSessionChange` | inferred |

No `TerminalAsrResult`/`TerminalVoiceInput` counterpart exists in even-terminal — voice-to-text
(R1 ring ASR) must be handled entirely app-side before the resulting text reaches `/prompt`.

## 7. Security considerations for exposing over a VPN/LAN/tunnel

- **Single static bearer token, no expiry, no scopes, no per-device identity.** Anyone who has it has full control (read all sessions/history, inject prompts, approve/deny permission prompts, interrupt) until it's manually rotated (`even-terminal config token '<new>'`), which breaks all other pairings with no transition window.
- **No TLS anywhere in even-terminal itself.** LAN, `--tailscale`, and `-i/--interface` modes all serve plain HTTP; the token travels either as an `Authorization: Bearer` header or, notably, as a **URL query string** (`?token=`) which many layers (browser history, reverse-proxy/CDN access logs, Referer headers) are prone to leaking — the server redacts it from its own console logs but nothing downstream is protected. On a shared/monitored LAN (hotel wifi, open VPN exit, a compromised router) the token and all session content (code, file contents via tool outputs, chat text) are sniffable in cleartext.
- **Tailscale mode improves transport confidentiality** (WireGuard between tailnet peers) but still has no application-layer auth beyond the one token, and still binds the port to the tailnet IP with no additional ACL — anyone else on that tailnet (if it isn't a private/locked-down tailnet) can reach it.
- **`--expose bore` is explicitly plaintext (`http://bore.pub:<port>`)** — worse than LAN exposure, since it's reachable from the entire internet with zero TLS. `pinggy`/`ngrok` add TLS only at their hosted edge; both are public third-party relays the user must trust with the token and full session transcript.
- **The `/api/claude-sync/hook` endpoint is deliberately unauthenticated**, but is hard-restricted to loopback (`127.0.0.1`/`::1`) remote addresses at the socket level — safe as long as nothing else untrusted runs as the same local user (any local process/user on that machine can forge hook calls and hijack a synced session, since there's no further check beyond "came from localhost").
- **CORS is off by default** (good) but `--allow-cors` enables a fully permissive `cors()` (reflects any origin) — combined with the query-string token, this would let any malicious page the user's browser visits silently call the API if it can also learn/guess the token.
- **Tokens are stored in cleartext** in `~/.even-terminal/config.json` and in every live instance's `~/.even-terminal/instances/<pid>.json` pidfile, both `chmod 0600` — adequate against other OS users but not against anything that already has read access as this user (malware, another compromised tool, a careless `tar`/backup/dotfiles-sync of the home directory).
- **No rate limiting / brute-force protection** on the auth check (`dist/index.js: auth()` is a simple equality compare) — a 128-bit random token makes online guessing infeasible regardless, so this is low risk in isolation, but there's also no lockout/logging-to-alert beyond a `console.warn` line per failed attempt.
- **Prompt injection / blast radius**: once authenticated, a client can approve/deny tool permissions and inject prompts into a coding agent that may run with elevated local tool access (git, file write, Bash within its allowlist) — the token is effectively "full remote code execution, mediated by whatever the agent will do," so its exposure surface should be treated like an SSH key, not a low-value API key.
- **Net recommendation implied by the code**: Tailscale is the only mode here that gets you real transport encryption without a third-party relay; LAN/interface/tunnel modes all need to be treated as "anyone with the token and network path has full control over an agentic coding session," and the token should be rotated promptly if a tunnel URL/token pair is ever shared or logged anywhere.

---

### Files read
`README.md`; `bin/cli.js` (flag parsing, network-mode validation, wrapper auth header); `bin/config.js`
(config schema, token generation, persistence); `dist/index.js`; `dist/routes/core.js`; `dist/routes/events.js`;
`dist/http-log.js`; `dist/session.js`; `dist/types.js` (empty — types erased at compile; no runtime content);
`dist/summary-format.js`; `dist/startup/common.js`; `dist/startup/instance.js`; `dist/claude/session.js`;
`dist/claude/provider.js`; `dist/claude/mappers.js`; `dist/claude/bash-permission.js`; `dist/claude-sync/transport.js`;
`dist/claude-sync/hook-receiver.js`; `dist/claude-sync/wrapped-session.js` (grep); `dist/codex/session.js` (grep);
`dist/codex/provider.js` (grep); `dist/codex/app-server.js` (partial read); `dist/expose/registry.js`;
`dist/expose/providers/{pinggy,bore,ngrok}.js` (grep). Cross-referenced against
`proto/g2/terminal.proto` in this repository.
