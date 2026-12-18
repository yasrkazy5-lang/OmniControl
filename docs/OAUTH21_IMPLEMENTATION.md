# OmniControl OAuth 2.1 implementation plan

Target branch: `feature/oauth21-cloudflare`

## Goal

Replace the secret-bearing MCP URL with a stable per-device resource URL and OAuth 2.1 authorization. The Android-to-Cloudflare relay remains separately authenticated with the device credential and is never exposed to ChatGPT.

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
- Accept ChatGPT's HTTPS CIMD client metadata document at `https://chatgpt.com/oauth/client.json` or its callback-specific equivalent; DCR remains supported as a fallback.
- `POST /oauth/<DEVICE_ID>/register` — Dynamic Client Registration for public PKCE clients.
- `GET /oauth/<DEVICE_ID>/authorize` — Authorization Code + PKCE S256.
- `GET|POST /oauth/<DEVICE_ID>/consent` — Cloudflare-hosted approval page; requires the short-lived pairing code generated in the Android app.
- `POST /oauth/<DEVICE_ID>/token` — one-time code exchange with PKCE verification and rotating refresh-token grant.
- `POST /device/<DEVICE_ID>/pairing-code` — owner-authenticated creation of a five-minute pairing code.
- `POST /device/<DEVICE_ID>/manual-token` — owner-authenticated creation of a one-year manual bearer token.
- `POST /device/<DEVICE_ID>/revoke-tokens` — owner-authenticated revocation of all access tokens for that device.

## User/device approval

Do not make a browser consent page approve a phone merely because a visitor knows its public device ID.

The Android app requests a six-digit, one-time pairing code through its independent device credential. The Durable Object stores only the SHA-256 hash. The browser consent page shows the client name, device ID and requested MCP permission; the user enters the code. It expires after five minutes, is consumed once, and failed attempts are limited per authorization and per device.

## Token model

- Generate high-entropy opaque access tokens and rotating refresh tokens when `offline_access` is requested.
- Store only SHA-256 hashes in the per-device Durable Object.
- Bind each token to client ID, exact resource/audience, scopes, and expiry.
- Rotate refresh tokens on use and reject replay; owner revocation deletes both access and refresh token hashes.
- Validate the Authorization: Bearer header on every MCP POST before forwarding to the phone.
- Support revocation and expiry; never log raw codes or tokens.
- Preserve the separate Android-to-Cloudflare device credential. It must not be reused as an OAuth access token.

## MCP protocol requirements

- Keep Streamable HTTP behavior compatible with ChatGPT.
- Return the OAuth protected-resource metadata and 401 challenge correctly.
- Preserve JSON-RPC initialize, notifications/initialized, ping, tools/list, and tools/call behavior.
- Check authorization before forwarding any tool request.

## Manual connection mode

The Android app can issue a one-year opaque bearer token after authenticating to the device endpoint. The user copies this token into an MCP client that supports manual bearer-token configuration. The app can revoke all OAuth and manual access tokens for that device. The raw token is returned only at creation time and is not stored by Cloudflare; only its hash is stored.

## Rollout safety

1. Deploy and test OAuth endpoints on the isolated `omnicontrol-relay-staging` Worker first.
2. Test metadata discovery, DCR, authorize, token exchange, PKCE failure, wrong audience, expired token, revoked token, and unauthorized MCP calls.
3. Update Android UI/service for pairing approval and stable URL.
4. Deploy production Worker only after tests pass.
5. Rotate/revoke the previously exposed URL secret after the OAuth client works.
6. Build APK and test on a physical phone plus ChatGPT connection.

## Important compatibility note

OpenAI's current MCP authentication guide requires OAuth 2.1 authorization-code + PKCE S256, protected-resource metadata, authorization-server metadata, and resource/audience binding. Prefer CIMD when implemented; DCR remains a supported fallback. Do not claim the integration is complete until a real ChatGPT OAuth connection and tools/list test succeed.


## Current implementation state

- OAuth 2.1 PKCE Worker and per-device Durable Object code are on `feature/oauth21-cloudflare`.
- Staging Worker has been updated to accept ChatGPT CIMD clients, publish `client_id_metadata_document_supported` and `authorization_response_iss_parameter_supported`, and return the exact issuer in the OAuth callback `iss` parameter.
- Isolated Cloudflare staging Worker is deployed; production Worker has not been changed.
- Android staging build points to the staging Worker.
- GitHub Actions passed Worker syntax validation, OAuth/PKCE/refresh-token unit tests, Wrangler staging dry-run, and Android debug APK build.
- The staging APK artifact was generated. Physical-phone installation and a real ChatGPT OAuth plus MCP `initialize`/`tools/list` round trip remain outstanding.
- Do not merge or switch production traffic before those live tests pass.
