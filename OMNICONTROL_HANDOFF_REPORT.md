# OmniControl — Rebuild & Connection Redesign Handoff Report

Date: 2026-12-18
Branch: `feature/oauth21-cloudflare` (base commit `edd2327`)
Repository: `https://github.com/yasrkazy5-lang/OmniControl`

---

## Final summary

| Item | Status |
|---|---|
| GitHub commit (relay redesign) | `5dd3e84` — feat(relay): replace manual pairing tokens with device-side OAuth approval |
| GitHub commit (Android + CI + docs) | `6659a21` — feat(android): approve OAuth connections inside OmniControl |
| Commit (this report + docs) | Last commit on `feature/oauth21-cloudflare` (see `git log -1`) |
| Branch `feature/oauth21-cloudflare` pushed to GitHub | **NOT DONE — blocked: no GitHub credentials in this environment** (details in §8/§12) |
| Staging Worker deployed with new code | **NOT DONE — blocked: Wrangler is not authenticated and no `CLOUDFLARE_API_TOKEN` is available** (details in §7/§12) |
| Production Worker | Not touched (unchanged, as required) |
| Backend automated tests | `node --test cloudflare/oauth.test.mjs` — **23 of 23 passed** (actually ran) |
| Live end-to-end relay test (real HTTP + WebSocket) | `cloudflare/e2e.mjs` against local `wrangler dev` — **15 of 15 steps passed** (actually ran) |
| Wrangler bundle validation | `wrangler deploy --dry-run --config cloudflare/wrangler.staging.toml` — **passed** |
| Android debug APK build | `gradle --no-daemon :app:assembleDebug` — **BUILD SUCCESSFUL** |
| APK artifact on GitHub Actions | **NOT DONE — workflow runs only after the branch is pushed** (no GitHub credentials) |
| Physical Android phone test / real ChatGPT OAuth | **NOT DONE — needs a physical phone and a human owner** (see §9) |
| APK SHA-256 | `3bfa80dc8df85f15f7748dca7233aef866691fd9532a93aaa17c695cd4083fea` |

> Honest status: the code, tests, and APK are complete and verified locally. Pushing to GitHub, deploying staging, and producing the GitHub Actions artifact were not possible from this sandbox because it has no GitHub or Cloudflare credentials. §12 gives the exact steps to finish those three items.

---

## 1. What was wrong with the old system

The old branch tried to secure OAuth with a **pairing token that a human copied by hand**:

1. The owner tapped "GENERATE 5-MINUTE TOKEN" in the Android app. The app called `POST /device/<id>/pairing-code`, and the Durable Object stored one pairing token hash for 5 minutes.
2. The owner copied a 43-character random string from the phone, moved it to a desktop browser (WhatsApp/Telegram/notes/cable), opened the Cloudflare-hosted consent page that ChatGPT had opened, and pasted the token.
3. The browser posted the token to `/oauth/<id>/consent`. The Durable Object hashed the pasted string, compared it with the one stored token, consumed it, and redirected to ChatGPT's callback.
4. A separate "manual access token" flow (one-year bearer token, also copied by hand) existed next to it.

Problems with this design:

- **Human transport of a high-entropy secret between two devices.** Any lost, duplicated, auto-corrected, linkified, wrapped or truncated character still looks like a valid token (base64url, 40–64 chars) but hashes to nothing. The server can only say "not found".
- **A single one-time slot.** On the worker revision before `298c64f` (verified with local revision `7ee1c77`), generating a second token silently overwrote the first one, so a token that was already copied became "not found".
- **Single-use + 5-minute expiry + 5-attempt lockout.** A consumed token reused on a new authorization request is "not found". After 5 wrong pastes the pending request is deleted, so the next paste — even with the correct token — reports "Authorization request expired. Start again from your MCP client."
- **Misleading diagnostics.** All wrong/unknown/consumed/overwritten tokens collapsed into one opaque string, and the "expired" message appeared *after* the failure limit, which sent debugging in the wrong direction.
- **The browser was a second approval surface.** The consent page allowed a visitor who knew the public device ID to approve by guessing/pasting a token; the owner had to trust a web page on another device.

## 2. Root cause of the previous connection failures

**Root cause: the pairing-token hand-off design itself.** The token existed only on the server in a single-use, short-lived, attempt-limited slot, and the owner had to carry it by hand from the phone to a different device's browser. When the pasted string did not match the one stored hash, the Durable Object correctly replied "not found"; after 5 failed pastes it deleted the authorization request, which produced the later "Authorization request expired" message.

This was reproduced against the live staging Worker (which still runs the previous code) and against the older worker revision (`7ee1c77`) before the change:

| Probe | Old worker `7ee1c77` (single slot) | Deployed staging (pre-redesign) |
|---|---|---|
| Paste token A after token B was generated | "Invalid or expired token" (A was overwritten → later reported as `TOKEN_NOT_FOUND_FOR_THIS_DEVICE`) | 303 accepted (overwrite already fixed by `298c64f`) |
| Paste a well-formed wrong token | "Invalid or expired token" | `TOKEN_NOT_FOUND_FOR_THIS_DEVICE` |
| 5 wrong pastes, then paste the **correct** token | "Authorization request expired. Start again from your MCP client." | "Authorization request expired. Start again from your MCP client." |
| Fresh token approval | 303 redirect (works) | 303 redirect (works) |
| Reuse an already-consumed token on a new request | "Invalid or expired token" | `TOKEN_NOT_FOUND_FOR_THIS_DEVICE` |

So the previous diagnostics ("pairing-code and consent reach the same Durable Object, token not found") were correct: routing was fine. The failure was that the human-supplied string did not match the stored single-use hash — caused by a stale/overwritten/consumed token or a copy error — and the server's error messages conflated these cases and then removed the pending request. None of this can be made reliable while the design requires copying a secret by hand, which is why the flow was replaced instead of patched.

Additional contributing code issues (all removed):

- The pairing-token hash lived under mutable keys (`pairingCode`, later `pairing:<hash>`), unrelated to the authenticated device channel.
- Device credential was claimed lazily/racy by two different endpoints (`/connect`, `/pairing-code`).
- The manual access token (one-year bearer token in the UI) encouraged the same copy/paste pattern.
- The Android service had no push channel for authorization prompts and no notification; the app had no pending-request, connected-client, history, or diagnostics views.

## 3. New architecture

```
 Android app (Keystore device credential, persistent OC-… ID)
   │  ├─ HTTPS  POST /device/<id>/register, /approve, /revoke, /pending, /clients, /status
   │  └─ WSS    GET  /device/<id>/connect   (authenticated WebSocket, long-lived)
   ▼
 Cloudflare Worker  ──►  Durable Object "DeviceRelay" (one per device ID)
   ▲                         │  storage: deviceCredentialHash, auth:<requestId>,
   │                         │           code:<sha256>, oauth-token:<sha256>, oauth-refresh:<sha256>, client:<id>
   │                         └─ pushes {type:"auth_request"} to the device WebSocket,
   │                            replays pending requests on every reconnect
 ChatGPT / MCP client ──HTTPS──► /mcp/<id>, /.well-known/oauth-protected-resource/mcp/<id>,
                                  /.well-known/oauth-authorization-server/oauth/<id>,
                                  /oauth/<id>/register|authorize|consent|consent/status|token
 Browser (opened by ChatGPT) ──► /oauth/<id>/consent?request_id=…  (waiting page only, polls status)
```

- **One Durable Object per device ID** (`idFromName(deviceId.toUpperCase())`). All device, OAuth, and MCP routes for an ID go to the same object.
- **Device credential** — 256-bit random value generated per installation, stored AES-GCM encrypted with a non-exportable Android Keystore key. It authenticates the device WebSocket and all `/device/<id>/*` endpoints. First authenticated contact (`register` or `connect`) binds its SHA-256 hash; any other credential gets 401.
- **Device identity** — `OC-` + 16 random bytes (uppercase hex), persisted with `SharedPreferences.commit()`; survives app restarts and reboots. The device ID alone is public (it is in the MCP URL) and grants nothing.
- **Authorization request** — `auth:<requestId>` with client name, redirect URI, PKCE challenge, state, scope, 5-minute expiry, and a short human verification code (`XXXX-XXXX`) derived from `sha256(deviceId:requestId)`. Never contains a copyable secret for the human.
- **Delivery & recovery** — pushed over the authenticated WebSocket when online; otherwise stored and delivered on the next connect (and exposed via `GET /device/<id>/pending`). The Android service fetches pending requests on every connect, on app resume, and on manual refresh.
- **Approval** — only `POST /device/<id>/approve` with the device credential can decide a request. On approve the DO creates a 60-second single-use authorization code (`code:<sha256>`), stores the redirect URL for the waiting page, and notifies the device socket (`auth_resolved`). On deny it stores `denied` and creates no code.
- **Browser waiting page** — shows client name, device ID and verification code, polls `/oauth/<id>/consent/status`, and redirects when approved. It has no form, no input, and cannot approve anything.
- **OAuth 2.1** — Authorization Code + PKCE S256, per-device metadata, DCR for public clients, ChatGPT CIMD support, RFC 9207 `iss`, resource/audience binding to `<origin>/mcp/<deviceId>`, 1-hour opaque access tokens, 30-day rotating refresh tokens (only when `offline_access` is requested), SHA-256 hashes only in storage, all tokens revoked when the owner disconnects a client.
- **MCP** — `POST /mcp/<deviceId>` requires a valid Bearer access token bound to that exact device and forwards the JSON-RPC body to the device over the WebSocket, then returns the device's response.
- **Removed**: `POST /device/<id>/pairing-code`, `POST /device/<id>/manual-token`, `POST /device/<id>/revoke-tokens` (renamed `/revoke`), the consent-page approval form, and the manual bearer token mode. Old endpoints return 404.

## 4. How automatic authorization works

1. The owner installs and opens OmniControl. The app creates (or reuses) its device ID and Keystore-protected device credential, starts the foreground MCP server and relay services, and the relay calls `POST /device/<id>/register` and opens the authenticated WebSocket.
2. The owner copies the MCP URL (`https://omnicontrol-relay-staging.yasrkazy5.workers.dev/mcp/<DEVICE_ID>`) into ChatGPT as a connector. The URL contains no secret.
3. ChatGPT receives `401` with `WWW-Authenticate: Bearer resource_metadata="…/.well-known/oauth-protected-resource/mcp/<id>"`, reads the metadata, registers via DCR or uses its CIMD client metadata, then opens `/oauth/<id>/authorize` with PKCE S256.
4. The relay validates the request, creates a 5-minute pending authorization, pushes `{type:"auth_request", request:{id, client_name, scope, created_at, expires_at, verification_code}}` to the device WebSocket, and redirects the browser to the waiting page. If the phone is offline, the request stays pending and is pushed when the relay service reconnects.
5. The Android app shows a high-priority notification ("<Client> wants to connect", with **Approve** and **Deny** actions) and the same request at the top of the dashboard. The owner compares the verification code with the browser page.
6. The owner taps **Approve** (or **Deny**) in OmniControl. The service sends `POST /device/<id>/approve` with the device credential.
7. On approval the DO creates a 60-second authorization code, marks the request approved, and pushes `auth_resolved`. The waiting page's next poll receives `redirect_to` and sends the browser to ChatGPT's redirect URI with `code`, `state`, and `iss`.
8. ChatGPT exchanges the code at `POST /oauth/<id>/token` with `code_verifier`; the DO verifies PKCE, consumes the code, and returns a 1-hour access token (plus a rotating refresh token when `offline_access` is granted).
9. ChatGPT calls `/mcp/<id>` with the access token; the relay verifies the token and its audience, forwards the JSON-RPC body to the phone over the WebSocket, and returns the local MCP server's answer.

Recovery paths: phone offline → request stays pending and is delivered on reconnect; app killed → sticky foreground service and `BootReceiver` restart it; phone rebooted → `BootReceiver` restarts both services with the same persisted ID and credential; process death → pending prompts are kept in local storage and their notifications are re-posted on service start; request expired → device shows "expired" when a decision is attempted and the browser shows "Request expired".

## 5. Security improvements

- No shared or copyable pairing secret; no manual bearer tokens. The only human action is tapping Approve/Deny inside the app.
- Every installation has a unique device ID and a different 256-bit device credential, encrypted under Android Keystore (AES-GCM, randomized encryption), removed from logs and UI.
- Explicit, device-side owner approval; the browser page is read-only and exposes no form or token field. Approval requires the device credential (a browser visitor or another device cannot approve).
- Strict per-device isolation: separate Durable Object per device ID; access tokens carry `aud = <origin>/mcp/<deviceId>` and are rejected on any other device's URL; a device credential is rejected against another device's object and is never accepted as an OAuth access token.
- Short lifetimes: authorization requests 5 minutes, authorization codes 60 seconds, access tokens 1 hour, refresh tokens 30 days; pending requests capped at 8 per device and DCR clients at 64.
- Replay protection: single-use authorization requests, single-use codes, single-use rotating refresh tokens; a second decision returns 409; wrong PKCE verifiers do not consume the code; codes and requests are stored only as SHA-256 hashes.
- Revocation: per-client or full disconnect deletes access and refresh tokens and denies pending requests for that client; the waiting page immediately reports `denied`.
- PKCE S256 enforced; `plain` rejected; redirect URIs restricted to HTTPS or loopback; scope restricted to `mcp` (+ `offline_access`); CIMD restricted to `https://chatgpt.com/oauth/…`.
- Comparison of hashes and PKCE challenges uses constant-time comparison; logs contain only event categories and counts — never tokens, credentials, client IDs, state, redirect URIs, or PKCE material.
- TLS for every relay call; the local MCP endpoint remains loopback-only (`127.0.0.1:8765`) and still requires the device credential.

## 6. Every changed or added file

Backend (`cloudflare/`):

| File | Change |
|---|---|
| `cloudflare/worker.js` | Rewritten: device register/WebSocket/approve/pending/clients/revoke/status routes, push + replay of authorization requests, read-only waiting page + status polling endpoint, per-client revocation, verification codes, pending caps, token/client names, constant-time compares; removed pairing-code, manual-token and form-consent approval |
| `cloudflare/oauth.test.mjs` | Rewritten: 23 unit tests for the new flow |
| `cloudflare/e2e.mjs` | Added: 15-step live end-to-end test (real HTTP + WebSocket) against a running Worker |

Android (`app/`):

| File | Change |
|---|---|
| `app/src/main/java/com/omnicontrol/MainActivity.kt` | Rewritten dashboard: pending requests with Approve/Deny and live expiry, MCP URL connect card, connected clients with disconnect controls, history, diagnostics, error banner; notification permission request; removed pairing/manual token UI |
| `app/src/main/java/com/omnicontrol/mcp/McpRelayService.kt` | Rewritten: device register, authenticated WebSocket, push/poll of pending requests, decision + revoke calls, clients/diagnostics refresh, reconnect backoff, local MCP forwarding |
| `app/src/main/java/com/omnicontrol/mcp/RelayState.kt` | Added: observable UI state and models |
| `app/src/main/java/com/omnicontrol/mcp/RelayStore.kt` | Added: persistence for pending prompts and history (no secrets) |
| `app/src/main/java/com/omnicontrol/mcp/RelayNotifications.kt` | Added: notification channels and high-priority Approve/Deny notification |
| `app/src/main/java/com/omnicontrol/mcp/AuthActionReceiver.kt` | Added: handles Approve/Deny notification actions |
| `app/src/main/java/com/omnicontrol/BootReceiver.kt` | Added: restarts relay and MCP services after reboot / app update |
| `app/src/main/java/com/omnicontrol/mcp/McpCredentialStore.kt` | Durable `commit()`, removed unused link-key helpers |
| `app/src/main/java/com/omnicontrol/security/DeviceIdentity.kt` | Device ID from `SecureRandom` and durable `commit()` |
| `app/src/main/AndroidManifest.xml` | `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `singleTop` activity, `AuthActionReceiver`, `BootReceiver`, updated service descriptions |
| `app/build.gradle.kts` | Removed unused `material-icons-extended` (also fixed build memory use) |
| `gradle.properties` | Build memory settings for small runners + in-process Kotlin compilation |

CI, docs, config:

| File | Change |
|---|---|
| `.github/workflows/android-ci.yml` | Split `backend` job (syntax, unit tests, local `wrangler dev` + live e2e, bundle dry-run) and `build` job (APK + SHA-256 + artifact) |
| `README.md` | Rewritten for the new connection model, endpoints, security, tests |
| `docs/OAUTH21_IMPLEMENTATION.md` | Updated approval section and implementation state |
| `.gitignore` | Added `.wrangler/` and `*.log` |
| `OMNICONTROL_HANDOFF_REPORT.md` | Added (this file) |

## 7. Backend deployment details

- Worker: `cloudflare/worker.js`; configs `cloudflare/wrangler.toml` (production `omnicontrol-relay`) and `cloudflare/wrangler.staging.toml` (staging `omnicontrol-relay-staging`). No binding, class name, or migration changes: `DeviceRelay` stays a SQLite-backed Durable Object with migration `v1`. No existing Cloudflare resource was deleted or reconfigured; production was not touched.
- Bundle validation: `npx wrangler@4 deploy --dry-run --config cloudflare/wrangler.staging.toml` → `Total Upload: 35.83 KiB / gzip: 9.14 KiB`, binding `env.DEVICE_RELAY (DeviceRelay)`, dry-run exiting cleanly.
- **Live verification of the new code was done against a local `wrangler dev` (workerd) instance** on `http://127.0.0.1:8787` — real Worker runtime, real Durable Objects, real WebSocket, real HTTP. `GET /health` returned `{"status":"ok","service":"OmniControl Relay","version":"2.0.0",…}`.
- **Staging was NOT redeployed.** This sandbox has no Cloudflare login (`wrangler whoami` → "You are not authenticated") and no `CLOUDFLARE_API_TOKEN`. The current staging deployment still runs the previous code: `GET https://omnicontrol-relay-staging.yasrkazy5.workers.dev/health` returns the old payload without `version`, and the old pairing endpoints still respond there. Staging health was (and remains) `200 ok`.
- Existing staging devices are compatible: the same device ID and credential continue to work; old `pairing:*` records are simply ignored; old pairing-code endpoints now return 404.

To deploy staging once credentials exist:

```bash
cd cloudflare
npx wrangler@4 deploy --config wrangler.staging.toml
curl -s https://omnicontrol-relay-staging.yasrkazy5.workers.dev/health   # expect "version":"2.0.0"
BASE_URL=https://omnicontrol-relay-staging.yasrkazy5.workers.dev node e2e.mjs   # run from repo root: node cloudflare/e2e.mjs
```

(Environment variable: `CLOUDFLARE_API_TOKEN` with Workers Scripts edit + Durable Objects permissions.)

## 8. Automated tests and actual results

All commands below were executed in this environment.

| # | Requirement | Where tested | Result |
|---|---|---|---|
| 1 | New device registration | `oauth.test.mjs` "new device registration…"; e2e step 1 | PASS |
| 2 | Persistent device identity | "device identity and credential binding survive a Durable Object restart and phone reboot"; e2e step 2 | PASS (server persistence; Android `commit()` is compiled but not executed on a device) |
| 3 | Device credential authentication | "device endpoints require the registered device credential"; e2e steps 1, 3, 12 | PASS |
| 4 | Automatic authorization request delivery | "authorization request is pushed automatically…"; "pending authorization is delivered when the device reconnects…"; e2e step 4 | PASS |
| 5 | Device-owner approval | "device-owner approval issues a redirect…"; e2e step 5 | PASS |
| 6 | Device-owner denial | "device-owner denial rejects the request…"; e2e step 8 | PASS |
| 7 | OAuth authorization code exchange | "OAuth authorization code exchange with PKCE and rotating refresh tokens"; e2e step 6 | PASS |
| 8 | PKCE verification | "PKCE verification rejects wrong verifiers, missing verifier and non-S256 methods"; e2e step 6 | PASS |
| 9 | Token expiration | "expired authorization requests, codes and access tokens are rejected" | PASS (unit, with expired records) |
| 10 | Token revocation | "owner revocation invalidates access and refresh tokens and lists connected clients"; e2e step 14 | PASS |
| 11 | Two devices connecting simultaneously | "two devices connect simultaneously and stay fully isolated"; e2e step 11 | PASS |
| 12 | Device isolation | same tests as 11 + "a modified device ID cannot reach another device's session"; e2e step 11 | PASS |
| 13 | Unauthorized device access | "a modified device ID cannot reach another device's session"; "missing or invalid MCP bearer token…"; e2e step 12 | PASS |
| 14 | Network interruption and reconnection | "interrupted relay connection fails in-flight MCP calls and recovers after reconnect"; e2e step 10 | PASS |
| 15 | Repeated authorization attempts | "repeated authorization attempts are separate, single-use requests with a pending cap"; e2e step 13 | PASS |
| 16 | Android application build | `gradle --no-daemon :app:assembleDebug` | PASS — BUILD SUCCESSFUL (45 s after warm caches) |
| 17 | Backend deployment and health checks | `wrangler deploy --dry-run` + local `wrangler dev` health/e2e | Dry-run PASS, local health PASS; **staging deployment blocked (no credentials)** |

Extra tests included: "approval is explicit on the device: a browser visitor cannot approve through the consent page", "unknown or malformed approval requests are rejected", "MCP rejects tokens issued for a different resource audience and never logs secrets", "ChatGPT CIMD client can authorize without prior DCR registration", "protected resource and authorization server metadata use per-device standard paths", "legacy pairing-token and manual-token endpoints and public routes are removed", "public Worker routes … route to the same device Durable Object"; e2e step 9 (browser cannot approve, legacy pairing endpoint returns 404) and step 15 (metadata/health).

Test counts actually observed:

```
node --test cloudflare/oauth.test.mjs   →  ℹ tests 23  ℹ pass 23  ℹ fail 0
node cloudflare/e2e.mjs (local workerd) →  RESULT 15 passed, 0 failed
wrangler deploy --dry-run               →  --dry-run: exiting now.
gradle --no-daemon :app:assembleDebug   →  BUILD SUCCESSFUL
```

APK verification actually observed:

- File: `app/build/outputs/apk/debug/app-debug.apk`, 10,130,252 bytes; a copy is kept as `OmniControl-debug.apk` in the chat workspace.
- `aapt2 dump badging`: `package: name='com.omnicontrol' versionCode='1' versionName='0.1.0'`, `minSdkVersion 26`, `targetSdkVersion 35`, `launchable-activity: com.omnicontrol.MainActivity`, permissions include `INTERNET`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`.
- `apksigner verify --print-certs`: valid, `Signer #1 certificate DN: C=US, O=Android, CN=Android Debug` (debug key), certificate SHA-256 `2f7e8573ad567dc4e148651bc5f3175d4ac3108003438aaa566d3c4c7120d60d`.
- 8 `.dex` files inside the APK.
- A local `adb` device/emulator is not available, so **installation on a real phone was not executed**; the signature and manifest checks above are the extent of what could be verified here.

Build note: the first two local builds were killed for memory (4 GB sandbox). Removing the unused `material-icons-extended` dependency and adding `gradle.properties` memory settings fixed this; the final build passed cleanly.

## 9. Tests that still require a physical phone

These could not be run here and must be done on a real Android device with a human owner:

1. Install `OmniControl-debug.apk` (allow install from unknown sources), open the app, grant the notification permission, and confirm the dashboard shows "RELAY ONLINE", "Device registered: Yes", and backend "Online (v2.0.0)" (after staging is deployed).
2. Confirm the notification "Approve / Deny" actions appear on the lock screen / notification shade, and that tapping Approve or Deny works while the app is in the background or swiped away.
3. Kill the app process (and swipe it from recents), start a connection from ChatGPT, and confirm the welcome notification appears after the sticky/foreground service restarts.
4. Reboot the phone and confirm the relay reconnects with the same device ID and shows "Device registered: Yes" without reopening the app (OEM battery optimization may need OmniControl set to "Unrestricted").
5. Real ChatGPT connector flow: add `https://omnicontrol-relay-staging.yasrkazy5.workers.dev/mcp/<DEVICE_ID>`, complete OAuth, approve on the phone, verify the browser redirects and ChatGPT lists OmniControl tools (`omnicontrol_device_status`, `omnicontrol_list_apps`, `omnicontrol_read_screen`, …), then run a read-only tool call.
6. Confirm "Disconnect this client" / "Disconnect all clients" revokes access (ChatGPT must re-authorize) and shows in the connection history.
7. Verify Android Keystore-backed credential persists after reboot (relay connects without re-registering), and that no token/credential appears in `adb logcat`.
8. Re-run the existing device-control features (Accessibility, floating bubble, emergency stop, sensitive-action approval card) to confirm nothing regressed.

## 10. APK download instructions

- **Local copy from this chat:** `OmniControl-debug.apk` (in the chat workspace root) with its checksum file `OmniControl-debug.apk.sha256`.
- **After the branch is pushed to GitHub:** open the repository on GitHub → **Actions** → workflow **Android CI** → the latest run on `feature/oauth21-cloudflare` → artifact **OmniControl-debug** (contains `app-debug.apk` and `app-debug.apk.sha256`). Download, unzip, install on the phone (`adb install -r app-debug.apk` or copy to the phone and open it).
- Verify the download: `sha256sum app-debug.apk` must print the value in §11.

## 11. APK SHA-256 checksum

```
3bfa80dc8df85f15f7748dca7233aef866691fd9532a93aaa17c695cd4083fea  app-debug.apk
```

(File size: 10,130,252 bytes. This is the APK built from commit `6659a21`; the docs/report commit does not change app code.)

## 12. Remaining issues and blockers

1. **GitHub push not done (environment permission blocker).** No GitHub token, SSH key, or credential helper exists in this sandbox (`git push --dry-run` → `could not read Username for 'https://github.com'`). Commits `5dd3e84`, `6659a21`, and the report commit are local only. Needed: a GitHub credential (PAT with `repo` scope, or push from a machine where the repository is authenticated):
   ```bash
   git push origin feature/oauth21-cloudflare
   ```
   After the push, GitHub Actions runs the `backend` job (23 unit tests + 15-step live e2e on a local Worker + bundle dry-run) and the `build` job (APK + SHA-256 + **OmniControl-debug** artifact).
2. **Staging deploy not done (environment permission blocker).** `wrangler` is not authenticated and `CLOUDFLARE_API_TOKEN` is absent. Needed: save a Cloudflare API token with Workers Scripts edit + Durable Objects permissions as a secret/env var, then run the deploy commands in §7. Staging currently still serves the old code; the new endpoints (`/device/<id>/register`, `/pending`, `/approve`, `/clients`, `/revoke`, `/status`, `/oauth/<id>/consent/status`) return 404 there until deployment.
3. **Staging end-to-end test with the new code not run.** It could not run against staging because staging is not deployed; the same `cloudflare/e2e.mjs` should be run with `BASE_URL=https://omnicontrol-relay-staging.yasrkazy5.workers.dev` right after deploy (`/health` must report `version 2.0.0`).
4. **Physical-phone and real-ChatGPT verification outstanding** (see §9). Until those pass, do not merge to `main` or switch the Android build to the production Worker (`https://omnicontrol-relay.yasrkazy5.workers.dev`); production is untouched.
5. **Android runtime behaviour is compiled but not executed here.** The Kotlin code compiles and the APK is built/signed, but service lifecycle, notification actions, Keystore operations, boot receiver, and Compose rendering have not been exercised on a device or emulator (no Android runtime in this sandbox). Treat §9 as the acceptance checklist.
6. **Minor notes.** Migrating an already-installed old APK to the new one keeps the same device ID and credential (same `device_identity` / `mcp_credentials` preferences and Keystore aliases). No data is wiped. Old `pairing:*` records remain in staging Durable Object storage (unused, harmless). The debug APK is signed with the standard Android debug key, suitable for testing only.
