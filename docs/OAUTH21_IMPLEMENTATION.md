# OmniControl OAuth 2.1 implementation plan

Target branch: `feature/oauth21-cloudflare`

## Goal

Replace the secret-bearing MCP URL with a stable per-device resource URL and OAuth 2.1 authorization. The Android-to-Cloudflare relay remains separately authenticated with the device credential and is never exposed to ChatGPT.

## Public MCP URL

`https://omnicontrol-relay.yasrkazy5.workers.dev/mcp/<DEVICE_ID>`

No device secret, bearer token, or API key may appear in the URL, query string, or logs.

## Required OAuth/MCP endpoints

Resource server:
- `GET /.well-known/oauth-protected-resource` (and device-specific metadata if needed)
- `POST /mcp/<DEVICE_ID>`
- On missing/invalid access token, return 401 with a `WWW-Authenticate: Bearer resource_metadata="..."` challenge.

Authorization server:
- `GET /.well-known/oauth-authorization-server`
- `GET /authorize` — authorization-code flow with PKCE S256; validate client, redirect URI, state, resource, and scopes.
- `POST /token` — exchange one-time authorization code for access token; enforce PKCE verifier, client binding, resource binding, expiry, and single use.
- `POST /register` — Dynamic Client Registration for public clients, with strict redirect URI and grant/response type validation.
- `GET /oauth/consent` or equivalent browser page — show the exact device identity and requested scopes.

## User/device approval

Do not make a browser consent page approve a phone merely because a visitor knows its public device ID.

The Android app must create and display a short-lived, one-time pairing/approval code (or an equivalent explicit in-app approval request). The authenticated device relay registers only a hash of that code with its DeviceRelay Durable Object. The user enters/confirms the code in the OAuth browser page; the code is rate-limited, expires quickly, and is consumed once. The app should show the client name, requested scopes, and explicit Approve/Deny controls where feasible.

## Token model

- Generate high-entropy opaque access tokens.
- Store only SHA-256 hashes in the per-device Durable Object.
- Bind each token to client ID, exact resource/audience, scopes, and expiry.
- Validate the Authorization: Bearer header on every MCP POST before forwarding to the phone.
- Support revocation and expiry; never log raw codes or tokens.
- Preserve the separate Android-to-Cloudflare device credential. It must not be reused as an OAuth access token.

## MCP protocol requirements

- Keep Streamable HTTP behavior compatible with ChatGPT.
- Return the OAuth protected-resource metadata and 401 challenge correctly.
- Preserve JSON-RPC initialize, notifications/initialized, ping, tools/list, and tools/call behavior.
- Check authorization before forwarding any tool request.

## Rollout safety

1. Implement and test OAuth endpoints on a staging Worker / branch first.
2. Test metadata discovery, DCR, authorize, token exchange, PKCE failure, wrong audience, expired token, revoked token, and unauthorized MCP calls.
3. Update Android UI/service for pairing approval and stable URL.
4. Deploy production Worker only after tests pass.
5. Rotate/revoke the previously exposed URL secret after the OAuth client works.
6. Build APK and test on a physical phone plus ChatGPT connection.

## Important compatibility note

OpenAI's current MCP authentication guide requires OAuth 2.1 authorization-code + PKCE S256, protected-resource metadata, authorization-server metadata, and resource/audience binding. Prefer CIMD when implemented; DCR remains a supported fallback. Do not claim the integration is complete until a real ChatGPT OAuth connection and tools/list test succeed.
