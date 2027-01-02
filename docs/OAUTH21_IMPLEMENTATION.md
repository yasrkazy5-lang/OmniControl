# OmniControl OAuth 2.1 implementation

Target branch: `feature/oauth21-cloudflare`

## Goal

Replace the secret-bearing MCP URL and the manual pairing-token hand-off with a stable per-device resource URL, OAuth 2.1 authorization, and **device-side owner approval**. The Android-to-Cloudflare relay remains separately authenticated with the device credential and is never exposed to ChatGPT.

## Public MCP URL

`https://omnicontrol-relay.yasrkazy5.workers.dev/mcp/<DEVICE_ID>`

No device secret, bearer token, or API key may appear in the URL, query string, or logs.

## Required OAuth/MCP endpoints

Resource server:
- `GET /.well-known/oauth-protected-resource/mcp/<DEVICE_ID>`
- `POST /mcp/<DEVICE_ID>`
- On missing/invalid access token, return 401 with a `WWW-Authenticate: Bearer resource_metadata="..."` challenge.

Authorization server (per device):
- `GET /.well-known/oauth-authorization-server/oauth/<DEVICE_ID>` (advertises ChatGPT CIMD support and RFC 9207 issuer identification)
- Accept ChatGPT's HTTPS CIMD client metadata document (`https://chatgpt.com/oauth/...`); DCR remains supported as a fallback.
- `POST /oauth/<DEVICE_ID>/register` — Dynamic Client Registration for public PKCE clients.
- `GET /oauth/<DEVICE_ID>/authorize` — Authorization Code + PKCE S256. Creates a 5-minute pending request, pushes it to the device WebSocket, and redirects the browser to the waiting page.
- `GET /oauth/<DEVICE_ID>/consent?request_id=...` — read-only waiting page (no form, no token input). It polls the status endpoint.
- `GET /oauth/<DEVICE_ID>/consent/status?request_id=...` — returns `pending`, `approved` (with `redirect_to`), `denied`, or `expired`.
- `POST /oauth/<DEVICE_ID>/token` — one-time code exchange with PKCE verification and rotating refresh-token grant.

Device endpoints (Bearer device credential required):
- `POST /device/<DEVICE_ID>/register` — bind/confirm the device credential (first authenticated contact claims it).
- `GET /device/<DEVICE_ID>/connect` — authenticated WebSocket upgrade; pending authorization requests are pushed on connect.
- `GET /device/<DEVICE_ID>/pending` — list pending authorization requests.
- `POST /device/<DEVICE_ID>/approve` — `{ "request_id": "...", "decision": "approve" | "deny" }`.
- `GET /device/<DEVICE_ID>/clients` — active clients (name, scopes, token counts, timestamps).
- `POST /device/<DEVICE_ID>/revoke` — `{ "client_id": "..." }` or `{}` for all clients.
- `GET /device/<DEVICE_ID>/status` — relay and registration diagnostics.

Removed endpoints (return 404): `/device/<id>/pairing-code`, `/device/<id>/manual-token`, `/device/<id>/revoke-tokens`, `POST /oauth/<id>/consent` form approval.

## User/device approval

Do not make a browser visitor approve a phone merely because they know its public device ID. Do not require the owner to copy or paste any token.

1. The pending authorization request is stored in the device's own Durable Object (`auth:<requestId>`, 5-minute expiry, max 8 pending per device) and pushed to the authenticated device WebSocket as `{type:"auth_request", request:{id, client_name, scope, created_at, expires_at, verification_code}}`. Pending requests are replayed on every reconnect and can be fetched via `/pending`.
2. The Android app shows a high-priority notification with Approve / Deny actions and an in-app approval card. A short verification code (`XXXX-XXXX`, derived from the unguessable request ID) is shown both in the app and on the browser waiting page so the owner can confirm they match.
3. The owner's decision is sent to `POST /device/<id>/approve` with the device credential. The browser page cannot approve anything.
4. On approve, the Durable Object creates a 60-second single-use authorization code, stores the callback URL for the waiting page, and pushes `auth_resolved`. On deny, no code is created. A second decision returns 409.

## Token model

- High-entropy opaque access tokens (1 hour) and rotating refresh tokens (30 days, only when `offline_access` is requested).
- Only SHA-256 hashes are stored in the per-device Durable Object.
- Each token is bound to client ID, exact resource/audience, scopes, and expiry.
- Refresh tokens rotate on use and reject replay; owner revocation deletes access and refresh tokens (for one client or all) and closes pending requests for that client.
- Validate the `Authorization: Bearer` header on every MCP POST before forwarding to the phone.
- Never log raw codes, tokens, client IDs, redirect URIs, state, or PKCE material.
- The device credential is separate from OAuth tokens and is never accepted as an access token.

## MCP protocol requirements

- Keep Streamable HTTP behavior compatible with ChatGPT.
- Return the OAuth protected-resource metadata and 401 challenge correctly.
- Preserve JSON-RPC initialize, notifications/initialized, ping, tools/list, and tools/call behavior.
- Check authorization before forwarding any tool request.

## Current implementation state

- OAuth 2.1 PKCE Worker, per-device Durable Object, device-side approval, waiting page, client listing, per-client revocation, and push/replay delivery are implemented on `feature/oauth21-cloudflare`.
- Manual pairing-token and manual bearer-token systems are removed from the Worker and the Android app.
- Automated tests: `node --test cloudflare/oauth.test.mjs` (23 tests) and `BASE_URL=... node cloudflare/e2e.mjs` (15 live steps against a running Worker). Both pass against a local `wrangler dev` Worker.
- Android debug APK builds successfully (`gradle --no-daemon :app:assembleDebug`).
- **Not yet done from the build sandbox:** pushing to GitHub (no credentials), deploying the staging Worker (Wrangler not authenticated), GitHub Actions artifact, and physical-phone / real-ChatGPT verification. See `OMNICONTROL_HANDOFF_REPORT.md`.
- Do not merge or switch production traffic before the staging deploy and the live phone + ChatGPT checks pass.
