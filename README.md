# OmniControl

OmniControl is an Android-side agent that exposes a device-specific MCP endpoint to compatible AI clients. This branch is the isolated OAuth 2.1 staging implementation; the production relay has not been replaced.

## Connection model (no manual tokens)

1. The Android app generates and persists a unique device identity (`OC-…`) and a separate 256-bit device credential. The credential is encrypted with a non-exportable Android Keystore AES key.
2. On launch (and after reboot or app update) the foreground relay service registers the device with its own Cloudflare Durable Object and keeps an authenticated outbound WebSocket open.
3. The owner adds the device's MCP URL to ChatGPT (or another MCP client). The client runs OAuth 2.1 Authorization Code + PKCE S256.
4. The relay pushes the pending authorization request to the device over the authenticated WebSocket (and replays pending requests on every reconnect). A browser page opens and waits; it cannot approve anything.
5. The Android app shows a high-priority notification and an in-app card with the client name and a short verification code. The owner taps **Approve** or **Deny** inside OmniControl.
6. The device submits the decision with its device credential. The relay issues a short-lived authorization code, the waiting browser page is sent to the client's redirect URI, and the client exchanges the code (with PKCE verification) for a short-lived access token and a rotating refresh token.
7. Authorized MCP requests are relayed to the local loopback MCP server at `127.0.0.1:8765/mcp`.

There is no pairing code to type. OAuth approval stays the default. An optional **Bearer Token** is also available for clients that send an `Authorization` header; see `docs/BEARER_TOKEN.md`. Existing OAuth connections are unchanged.

## Endpoints

Public Worker routes (all per-device):

- `GET /health`
- `GET /.well-known/oauth-protected-resource/mcp/<DEVICE_ID>`
- `GET /.well-known/oauth-authorization-server/oauth/<DEVICE_ID>`
- `POST /oauth/<DEVICE_ID>/register` — Dynamic Client Registration (public PKCE clients); ChatGPT CIMD is also supported
- `POST|GET /device/<DEVICE_ID>/bearer-token` — issue or read the optional device bearer token (device-credential authenticated)
- `POST /device/<DEVICE_ID>/bearer-token/revoke` — revoke the bearer token
- `GET /oauth/<DEVICE_ID>/authorize`
- `GET /oauth/<DEVICE_ID>/consent?request_id=…` — waiting page only
- `GET /oauth/<DEVICE_ID>/consent/status?request_id=…` — polling endpoint for the waiting page
- `POST /oauth/<DEVICE_ID>/token` — code exchange and rotating refresh
- `POST /mcp/<DEVICE_ID>` — MCP resource endpoint (Bearer access token required)

Device routes (Bearer device credential required):

- `POST /device/<DEVICE_ID>/register` — bind/confirm the device credential
- `GET /device/<DEVICE_ID>/connect` — authenticated WebSocket upgrade
- `GET /device/<DEVICE_ID>/pending` — pending authorization requests
- `POST /device/<DEVICE_ID>/approve` — `{ "request_id": "…", "decision": "approve" | "deny" }`
- `GET /device/<DEVICE_ID>/clients` — active clients (names, scopes, token counts)
- `POST /device/<DEVICE_ID>/revoke` — `{ "client_id": "…" }` or `{}` to revoke all
- `GET /device/<DEVICE_ID>/status` — relay and registration diagnostics

## Staging connection

The staging MCP endpoint format is:

```
https://omnicontrol-relay-staging.yasrkazy5.workers.dev/mcp/<DEVICE_ID>
```

The staging Android build points to the staging Worker. The production endpoint remains separate:

```
https://omnicontrol-relay.yasrkazy5.workers.dev/mcp/<DEVICE_ID>
```

The staging Worker is deployed with its own Durable Object namespace. Production Worker code and traffic have not been changed by this branch.

## Security model

- Each installation has a unique device ID and a different cryptographically random device credential, stored encrypted under Android Keystore (AES-GCM).
- One Durable Object per device ID. A modified device ID routes to a different object, where the credential is rejected; OAuth access tokens are bound to the exact `resource` audience (`<origin>/mcp/<DEVICE_ID>`).
- OAuth 2.1 Authorization Code + PKCE S256. Codes live 60 seconds and are single-use; failed PKCE attempts do not consume the code.
- Authorization requests live 5 minutes, are single-use, and are capped per device. Only the device owner (who holds the device credential) can approve or deny them.
- Access tokens live 1 hour; refresh tokens rotate on every use and live 30 days. Only SHA-256 hashes are stored. Revocation deletes access and refresh tokens (for one client or all) and closes pending requests for that client.
- TLS is used for all relay traffic. Credentials, tokens, PKCE material, client IDs and state are never logged.
- The browser waiting page never approves a request and contains no form or token field.

## Android app

- Native Kotlin + Jetpack Compose dashboard in dark black/green.
- Dashboard shows: relay status, device identity, MCP URL, pending requests with Approve/Deny, connected clients with disconnect controls, connection history, diagnostics and clear error messages.
- Foreground relay service reconnects with exponential backoff and keeps the device credential; `BootReceiver` restarts it after reboot or app update.
- Approval notifications (`IMPORTANCE_HIGH`) include Approve/Deny actions; Android 13+ asks for notification permission on first launch.
- Existing MCP tools and device-control features are unchanged (device status, list/launch apps, read screen, tap, type text, go back, floating bubble, sensitive-action approval, emergency stop).

## Streamed actions (0.9.0)

### 0.9.3 — read_screen answers sooner (2026-12-27)

- **Capture starts before the tree read.** `omnicontrol_read_screen` asks MediaProjection for a frame on a worker thread, then reads the accessibility tree on another. The two waits overlap instead of adding up.
- **Shorter image wait.** `omnicontrol_read_screen` waits at most 600 ms for a frame instead of 1,800 ms. `omnicontrol_get_screenshot` keeps the longer wait, so a picture request still tries hard.
- **Text path is the fast path.** `includeImage=false` returns only the text and skips the image work.
- **New timings.** `read_screen_text` and `read_screen_image` now appear in `omnicontrol_performance_report`, so the text cost and the image cost are separate.
- **Same security.** Approvals, MCP and OAuth 2.1 are unchanged. Same signing key and certificate `4d78e419755e1002cfba117ad66169d5049f3d9c4f8f0433bfc8ea1dcef5f7d2`.
- File size 51,368,096 bytes, sha256 `bc7104b6a5776a8256c4acfbe2cc631fdc218e0858c716b81da5d8d6cd75a9bf`. The speed change is not yet measured on a phone.

### 0.9.2 — the installer accepts the APK (2026-12-27)

- **v1 signature added.** 0.9.0 and 0.9.1 carried only v2 and v3 signatures. 0.9.2 also carries a v1 (JAR) signature, so older installers and some phone file managers stop reporting "the package appears to be invalid".
- **Same key, same certificate.** SHA-256 `4d78e419755e1002cfba117ad66169d5049f3d9c4f8f0433bfc8ea1dcef5f7d2`, so 0.9.2 installs over any earlier official build.
- **Install help in the ZIP.** `OmniControl-0.9.2.zip` holds the APK, its sha256 and `HOW_TO_INSTALL.txt`: remove the old app first when an older copy with a different signature blocks the upgrade, then install, and use `adb install -r` if the message stays.
- File size 51,381,150 bytes, sha256 `9c0511a4208a4821b941ac1a1a055e6f13292d2d92ccba03e5ec976d56b37a76`.

### 0.9.1 — cancel is now honest

- **A cancel always wins.** A stop that arrives while the last step runs now ends the task as `CANCELLED`, never `COMPLETED`.
- **A long wait stops at once.** The `wait` step sleeps in 100 ms slices and checks the cancel flag each slice, so a 5 s wait stops in about 100 ms instead of running to the end.

- **Run commands while the AI is still writing.** `omnicontrol_actions_stream` takes a plain text chunk of one JSON object per command. The phone parses the chunk at once, keeps the unfinished tail in memory and runs each command the moment its closing brace arrives. A later chunk continues the same `sessionId`, so a command split across two calls still runs once.
- **Never half a command.** Incomplete JSON is never executed. Broken JSON, plain text and unknown kinds come back in `errors` with the reason. The buffer is bounded so a broken stream cannot grow without limit.
- **No double run.** Each command carries a `commandId`. A replayed chunk returns `duplicates` and does not run the action again.
- **Tap batching.** Consecutive plain taps and element taps run as one local batch of up to `maxTapsTogether` (default and maximum 5). A step that verifies a result, types text, waits or is sensitive always runs alone, so a tap never rides on a screen transition that has not happened.
- **Approvals unchanged.** Every streamed batch passes the same plan approval gate as `omnicontrol_task_start`. A sensitive batch needs the phone owner's approval first. `omnicontrol_actions_cancel` stops a whole stream at once.
- **Measured.** `stream_parse` and `stream_action_start` timings, and `timeToFirstActionMs` per session, feed `omnicontrol_performance_report`.

## OC Live engine (0.8.2)

- **Dedicated visual tool.** `omnicontrol_get_screenshot` returns the current screen as a real MCP `image` content block (`type: image`, `mimeType: image/jpeg`, base64 `data`) plus text metadata. `omnicontrol_screenshot` is kept as a compatible alias.
- **Image from the old tool too.** `omnicontrol_read_screen` keeps its exact text answer and adds the real screen image after it, so a client that cached an older tool list still gets a picture. Send `includeImage=false` for text only.
- **Fast capture.** A static screen sends no new frame to MediaProjection, so the phone now reuses a frame younger than 700 ms and never waits more than 1.8 s. Gesture confirmation waits 600 ms instead of 900 ms.
- **Size guard.** The phone measures the full reply before sending. If it is above the relay limit, it captures again with a smaller raw budget. If no frame fits, it returns an error and no image.
- **Real image content.** `omnicontrol_screenshot` returns an MCP `image` content block (`mimeType: image/jpeg`, base64 `data`), not base64 in a text field. `omnicontrol_screen_snapshot` and `omnicontrol_understand_screen` accept `includeImage=true` to return the accessibility tree and the screen image in one result.
- **Relay-safe frames.** Every frame is resized and re-encoded until raw JPEG plus base64 and JSON stay under the 1 MiB WebSocket message limit. Default raw budget is 700 KB (`maxBytes` 90000..700000).
- **True coordinates.** The reply reports the real encoded `imageWidth`/`imageHeight`, the `displayWidth`/`displayHeight`, and the `scaleX`/`scaleY` needed to map accessibility pixels to image pixels. Tap coordinates stay normalized 0..1.
- **Rotation safe.** A display change recreates the virtual display, so frames and coordinates follow the new orientation.
- **One-call completion.** `omnicontrol_task_wait` blocks on the phone until the task ends (or 20 s) and returns the final status, replacing repeated polling.
- **Idempotent commands.** `omnicontrol_task_start` accepts `commandId`; a retried request with the same id returns the existing task and never starts a second run.
- **Action batching.** Up to five consecutive plain gestures run in one batch window; verification, waits, typing and sensitive steps always break the batch. State is still saved after every step for resume.
- **Measured timings.** Step, screenshot capture and encode durations feed `omnicontrol_performance_report`; no numbers are invented.

If an MCP client does not render `image` content blocks, it still receives the structured accessibility tree and must not be told that the AI saw the image.

## Tests

- `node --test cloudflare/oauth.test.mjs cloudflare/bearer.test.mjs` — 34 unit tests (the 23 OAuth tests above plus bearer issue/status/use/reject/revoke/re-issue, cross-device isolation, credential separation and no-secret-logging).
- `BASE_URL=http://127.0.0.1:8787 node cloudflare/e2e.mjs` — 18 live end-to-end steps against a running Worker (real HTTP + WebSocket) simulating the device, the MCP client and the waiting browser. Step 18 sends an 826 KB image content block through the relay and checks it arrives unchanged.
- CI runs both, then validates the Worker bundle and builds the debug APK.

## Build locally

- JDK 17, Android SDK 35, Gradle 8.9.

```bash
gradle --no-daemon :app:assembleDebug
```

## Rollout gate

Do not merge this branch or point the Android app at production until the staging phone connection, real ChatGPT OAuth flow, invalid/expired/revoked token cases, MCP handshake, and tool listing have all been verified on a physical phone.
