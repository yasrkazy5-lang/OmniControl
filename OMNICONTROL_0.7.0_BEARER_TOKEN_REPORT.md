# OmniControl 0.7.0 — Bearer Token Authentication report

Version: **0.7.0** (versionCode **11**)
Base: the existing OAuth 2.1 relay and Android app.

## What was added

An optional **Bearer Token** method next to the existing MCP connection. It is
an addition. Nothing was removed or replaced.

### Cloudflare Relay (`cloudflare/worker.js`)

- `POST /device/<id>/bearer-token` — device-authenticated. Creates a 256-bit
  Secure Random token. Returns the raw value **once**. Stores only the SHA-256
  hash, a four-character preview, the device ID, the audience and the `mcp`
  scope. Expiry is 180 days (bounded, not unlimited).
- `GET /device/<id>/bearer-token` — returns status and preview, never the token.
- `POST /device/<id>/bearer-token/revoke` — deletes the token.
- `POST /mcp/<id>` — checks the legacy OAuth access token first (unchanged).
  Only when no OAuth token matches, it checks the device bearer token with a
  constant-time compare, the device ID, the audience and the `mcp` scope.
- Public router sends the three bearer routes to the same per-device Durable
  Object as every other device route.
- Re-issuing overwrites the record, so the previous token stops working.

### Android

- `security/DeviceIdentity`, `McpCredentialStore`, the MCP URL, Copy MCP and
  the OAuth approval flow are unchanged.
- `mcp/BearerTokenRules.kt` — pure rules: header format, accepted alphabet,
  expiry and non-secret preview.
- `mcp/BearerTokenStore.kt` — the token is kept encrypted with an Android
  Keystore AES-GCM key. Metadata (preview, expiry) is not secret.
- `mcp/BearerTokenApi.kt` — issue, status and revoke calls, authenticated with
  the existing device credential. Errors contain only an HTTP status.
- `MainActivity.kt` — copy / re-issue / revoke actions. Copy puts **only the
  token value** on the clipboard and shows `Bearer Token copied`. The full
  token is never shown on screen or logged.
- `ui/OmniScreens.kt` — a **Copy Bearer Token** button beside the MCP URL
  button, plus a Bearer token card with status, last four characters, expiry,
  New token and Revoke token.
- `i18n/Strings.kt` — all new text in Arabic and English, RTL-safe.

The device credential, OAuth tokens, connected clients, pending approvals and
sensitive-action gate are untouched.

## Tests actually run

### Cloudflare Relay
`node --test cloudflare/oauth.test.mjs cloudflare/bearer.test.mjs`
Result: **34 tests, 0 failures** (23 existing OAuth tests + 11 new bearer tests).

The bearer tests prove:
1. A legacy OAuth access token still works while a bearer token also exists.
2. A device issues a token and the server stores only its hash.
3. The token authenticates an MCP request via `Authorization: Bearer`.
4. An invalid token gets `401` with the metadata challenge.
5. A revoked token is rejected.
6. Re-issuing invalidates the previous token.
7. Device A's token is rejected on device B.
8. The device credential is required to issue, read or revoke.
9. The bearer token cannot be used as the device credential.
10. Issuance, status and use never log the token or the header.
11. Public Worker routes reach the right device object.

### Android
`gradle :app:testDebugUnitTest`
Result: **208 tests, 0 failures, 0 skipped**. New `BearerTokenTest` covers the
header format, alphabet, expiry and preview.

Lint: **0 errors** (7 autoboxing warnings fixed; report is clean after the fix).

### Build
`gradle :app:lintDebug :app:assembleRelease` — **BUILD SUCCESSFUL**.

## APK

- File: `releases/OmniControl-0.7.0.apk`
- Size: **51,304,431 bytes**
- SHA-256: `15a793737262ec338bcd016c638255692532deba5da71cb6d578b2736a111763`
- Signed with the existing release key (cert SHA-256
  `4d78e419755e1002cfba117ad66169d5049f3d9c4f8f0433bfc8ea1dcef5f7d2`).
- `zipalign -c 4` passed. `aapt2` reports versionCode 11, versionName 0.7.0.

## Compatibility with old links

The MCP URL is the same format and still contains no secret. Existing users
keep the same device ID and device credential, so they do not re-pair. OAuth
clients that already hold an access token keep working, because the OAuth path
runs before the bearer path and was not changed.

## Deployment and live relay check

The updated Worker was **deployed to staging**:
`https://omnicontrol-relay-staging.yasrkazy5.workers.dev`
(version id `549ad32e-05ce-445d-9378-4c8c61db9ae9`).

Live checks against that URL with a fresh test device:

| Check | Result |
| --- | --- |
| Register a device with its device credential | `200` |
| Issue a bearer token | `201`, token length 43 |
| Read status (no raw token) | `200` |
| MCP request with the bearer token | `503` (accepted; no Android socket was connected) |
| MCP request with a garbage token | `401` |
| Revoke the token | `200` |
| MCP request after revoke | `401` |
| Status after revoke | `has_token: false` |
| Legacy OAuth protected-resource metadata | `200` (unchanged) |
| MCP request with no token | `401` |

## Not done here

- No physical phone was available. The UI, clipboard copy, RTL, and a live
  Claude connection were **not run on a device**.
- `cloudflare/e2e.mjs` (live HTTP + WebSocket) was not run, because it needs a
  running `wrangler dev` Worker. The live HTTP checks above use the deployed
  staging Worker instead.

## Claude setup

See `docs/BEARER_TOKEN.md`.
