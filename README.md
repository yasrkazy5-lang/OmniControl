# OmniControl

OmniControl is an Android-side agent that exposes a device-specific MCP endpoint to compatible AI clients. This branch is the isolated OAuth 2.1 staging implementation; the production relay has not been replaced.

## Current implementation

- Native Android app using Kotlin and Jetpack Compose, with a dark black/green dashboard.
- Stable per-installation device ID and Android Keystore-backed device credential.
- Authenticated local JSON-RPC MCP endpoint at `127.0.0.1:8765/mcp`.
- Cloudflare Durable Object relay with a separate authenticated outbound WebSocket from the Android device.
- OAuth 2.1 Authorization Code + PKCE S256 on the staging Worker.
- Per-device Protected Resource Metadata and Authorization Server Metadata endpoints.
- Dynamic Client Registration for public PKCE clients.
- Cloudflare-hosted consent page. The owner generates a five-minute pairing code in the Android app and enters it on the consent page. The page shows the client and device identity; failed attempts are rate-limited.
- Short-lived opaque OAuth access tokens plus rotating 30-day refresh tokens when `offline_access` is requested. Cloudflare stores only SHA-256 token hashes and binds tokens to the exact device MCP resource.
- Manual mode: the Android owner can issue a one-year bearer token, copy it into an MCP client that supports manual bearer authentication, and revoke all access tokens for that device.
- Separate **Copy MCP** and **Copy MCP name** actions. The MCP URL contains no secret.
- Android relay service reconnects with backoff and forwards authorized remote requests to the local MCP server.
- MCP tools currently implemented:
  - `omnicontrol_device_status` — read-only device and permission status.
  - `omnicontrol_list_apps` — lists installed launchable apps and package names.
  - `omnicontrol_read_screen` — reads visible accessibility text, clickable labels, and screen bounds.
  - `omnicontrol_set_task_status` — updates the floating status bubble.
  - `omnicontrol_move_pointer` — moves a visible green pointer; pressed state is visual only.
  - `omnicontrol_launch_app` — launches an installed Android app by package name.
  - `omnicontrol_tap` — performs a screen tap through Accessibility.
  - `omnicontrol_type_text` — enters text in the focused non-password field.
  - `omnicontrol_go_back` — performs Android Back.
- Sensitive tap targets are checked for common send/delete/publish/payment labels. Sensitive actions can require a phone-side confirmation card.
- User-enabled Accessibility Service, draggable floating AI bubble, foreground notifications, and Emergency Stop.

## Staging connection

The staging MCP endpoint format is:

```
https://omnicontrol-relay-staging.yasrkazy5.workers.dev/mcp/<DEVICE_ID>
```

The staging Android build points to the staging Worker. The production endpoint remains separate:

```
https://omnicontrol-relay.yasrkazy5.workers.dev/mcp/<DEVICE_ID>
```

OAuth discovery endpoints are device-specific:

- Protected Resource Metadata: `/.well-known/oauth-protected-resource/mcp/<DEVICE_ID>`
- Authorization Server Metadata: `/.well-known/oauth-authorization-server/oauth/<DEVICE_ID>`

The staging Worker is deployed with its own Durable Object namespace. Production Worker code and traffic have not been changed.

## Manual connection

1. In OmniControl, wait for the relay to show Connected.
2. Choose **Generate Manual Access Token**.
3. Copy the token immediately; Cloudflare stores only its hash.
4. In the MCP client, use the stable MCP URL and set `Authorization: Bearer <token>`.
5. Use **Revoke All Access Tokens** in OmniControl to invalidate OAuth and manual tokens for that device.

The automatic OAuth flow instead opens the hosted consent page, where the one-time pairing code from the Android app is entered.

## Android control limitations

Capabilities depend on Android version, granted permissions, target-app behavior, and system restrictions. Android may restrict background launches or terminate services under OEM battery management. Accessibility control is not unrestricted access to every application. Sensitive-action detection is a safety layer, not a guarantee that every risky action will be recognized.

## Build and verification

- JDK 17, Android SDK 35, Gradle 8.9.
- CI checks JavaScript syntax, runs Wrangler staging dry-run validation, builds the Android debug APK, and uploads it as a GitHub Actions artifact.
- CI build and Wrangler validation have passed for the staging branch.
- The APK has not yet been installed and tested on a physical Android device.
- A real ChatGPT OAuth authorization, token exchange, MCP `initialize`, and `tools/list` round trip are still required before production rollout.

Build locally:

```bash
gradle --no-daemon :app:assembleDebug
```

## Rollout gate

Do not merge this branch or point the Android app at production until the staging phone connection, OAuth flow, invalid/expired/revoked token cases, MCP handshake, and tool listing have all been verified.
