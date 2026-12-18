# OmniControl

OmniControl is an Android-side agent that exposes a device-specific MCP endpoint to compatible AI clients.

## Current implementation

- Native Android app using Kotlin and Jetpack Compose.
- Dark black/green dashboard.
- Stable per-installation 128-bit device ID.
- EC signing key generated and retained in Android Keystore.
- Random MCP bearer token encrypted with an Android Keystore AES-GCM key; it survives normal app and phone restarts.
- Separate **Copy MCP** and **Copy MCP name** actions. Copy MCP copies a named client configuration containing the remote HTTPS endpoint and bearer authorization header.
- Embedded stateless JSON-RPC MCP endpoint on `127.0.0.1:8765/mcp`, protected by bearer authentication.
- Cloudflare Worker relay deployed at `https://omnicontrol-relay.yasrkazy5.workers.dev`. It uses one Durable Object per device ID, stores only a SHA-256 hash of that device's token, and forwards MCP requests over an outbound authenticated WebSocket from the phone.
- Android relay service reconnects with backoff and forwards remote requests to the authenticated local MCP server.
- MCP tools currently implemented:
  - `omnicontrol_device_status` — read-only device and permission status.
  - `omnicontrol_list_apps` — lists installed launchable apps and package names.
  - `omnicontrol_read_screen` — reads visible accessibility text, clickable labels, and screen bounds for AI navigation.
  - `omnicontrol_set_task_status` — updates the floating status bubble.
  - `omnicontrol_move_pointer` — moves a visible green pointer; its pressed state is visual only.
  - `omnicontrol_list_apps` — lists installed launchable apps and package names.
  - `omnicontrol_launch_app` — launches an installed app by Android package name.
  - `omnicontrol_tap` — performs a screen tap through Accessibility.
  - `omnicontrol_type_text` — enters text in the focused non-password field.
  - `omnicontrol_go_back` — performs Android Back.
- Sensitive tap targets are checked for common send/delete/publish/payment labels. Sensitive actions can also be marked by the AI and require a confirmation card on the phone. Approval expires after 20 seconds.
- User-enabled Accessibility Service with gesture dispatch and focused-field text entry. Password fields are explicitly rejected.
- Actual Android permission-state checks for Accessibility and display-over-other-apps.
- Draggable green floating AI bubble with task-status panel, visual pointer, and client-name initials read from the MCP initialize handshake.
- Emergency Stop blocks all MCP tools except read-only device status.
- Foreground notifications for local MCP, remote relay, and floating-overlay services.

## Remote connection

The public MCP endpoint format is:

```
https://omnicontrol-relay.yasrkazy5.workers.dev/mcp/<DEVICE_ID>
```

The copied config includes a bearer token. Treat it as a password. It is stored encrypted on the phone, but copying the config places the secret on the Android clipboard. Revoke/rotate support is still planned.

The Cloudflare relay is live, but a real end-to-end device connection has not yet been verified because the Android app has not been built and installed on a physical phone. A successful Worker upload does not prove the mobile WebSocket or MCP handshake works.

## Android control limitations

The current tools provide app launch, visible accessibility-tree reading, screen tap, text entry, Back, progress updates, and pointer movement. They do not yet provide screenshot-based visual understanding, app-specific file workflows, or reliable multi-step task planning. Some Android apps block accessibility actions, and Android may restrict launching activities from the background.

Sensitive-action detection combines AI-supplied risk marking with a heuristic scan of visible clickable labels. This is a safety layer, not a guarantee that every sensitive action will be recognized. The AI should ask before sending messages, deleting data, purchasing, or publishing, and the phone-side approval card must also be accepted when triggered.

Android does not permit unrestricted control of every app. Capabilities depend on Android version, granted permissions, target-app behavior, and system restrictions.

## Build

Open the repository in Android Studio with JDK 17 and Android SDK 35. A GitHub Actions workflow is included to build the debug APK using Gradle 8.9:

```bash
gradle --no-daemon :app:assembleDebug
```

The workflow uploads `app-debug.apk` as an artifact when a run succeeds. The latest verified run is recorded in GitHub Actions; the app still needs a physical-device test. A CI debug APK build has succeeded for the current implementation at commit `525f832`. The later source cleanup commit is awaiting its own CI run; no physical-phone test has been completed yet.

## Remaining phases

1. Verify the Android build on CI and a physical device.
2. Verify remote relay connection and MCP initialize/tools-list handshake from an external client.
3. Add screen capture and AI-readable screen state with user-controlled capture consent.
4. Add reliable multi-step execution, retries, task queue, audit log, and emergency stop testing.
5. Add app-specific workflows such as archive management and social messaging.
6. Test process survival, reboot persistence, and Android OEM battery restrictions.
