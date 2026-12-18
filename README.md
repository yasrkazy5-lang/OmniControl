# OmniControl

OmniControl is an Android-side agent that exposes a device-specific MCP endpoint to a compatible AI client.

## Current implementation

- Native Android app using Kotlin and Jetpack Compose.
- Dark black/green dashboard.
- Stable per-installation device ID.
- EC signing key generated and retained in Android Keystore.
- Random MCP bearer token encrypted with an Android Keystore AES-GCM key; it survives normal app and phone restarts.
- Separate **Copy MCP config** and **Copy MCP name** actions. The config contains a named MCP server entry, local endpoint, and bearer authorization header.
- Embedded stateless JSON-RPC MCP endpoint on `127.0.0.1:8765/mcp`, protected by bearer authentication.
- MCP tools currently implemented:
  - `omnicontrol_device_status` — read-only device and permission status.
  - `omnicontrol_set_task_status` — updates the floating status bubble.
  - `omnicontrol_move_pointer` — moves a visible green pointer; its pressed state is visual only.
  - `omnicontrol_launch_app` — launches an installed app by Android package name.
  - `omnicontrol_tap` — performs a screen tap through Accessibility.
  - `omnicontrol_type_text` — enters text in the focused non-password field.
  - `omnicontrol_go_back` — performs Android Back.
- Sensitive tap targets are checked for common send/delete/publish/payment labels. Sensitive actions can also be marked by the AI and require a confirmation card on the phone. Approval expires after 45 seconds.
- User-enabled Accessibility Service with gesture dispatch and focused-field text entry. Password fields are explicitly rejected.
- Actual Android permission-state checks for Accessibility and display-over-other-apps.
- Draggable green floating AI bubble with task-status panel and visual pointer.
- Foreground notifications for MCP and floating-overlay services.

## Important connection limitation

The current MCP endpoint binds to **127.0.0.1**. It is reachable only by software running on the same Android device. It is **not yet reachable by ChatGPT or another remote AI service over the internet**. Remote access requires a separately authenticated HTTPS relay/tunnel and a device-pairing flow. Do not expose the current plain-HTTP loopback server directly to the internet.

The copied MCP config includes a bearer token. Treat it as a password and only paste it into a trusted MCP client running on the same device. Copying it places the secret on the Android clipboard.

## Android control limitations

The current tools provide app launch, screen tap, text entry, Back, progress updates, and pointer movement. They do not yet provide screen capture/visual understanding, app-specific file workflows, or reliable multi-step task planning. Some Android apps block accessibility actions, and Android may restrict launching activities from the background.

Sensitive-action detection combines AI-supplied risk marking with a heuristic scan of visible clickable labels. This is a safety layer, not a guarantee that every sensitive action will be recognized. The AI should ask before sending messages, deleting data, purchasing, or publishing, and the phone-side approval card must also be accepted when triggered.

Android does not permit unrestricted control of every app. Capabilities depend on Android version, granted permissions, target-app behavior, and system restrictions.

## Build

Open the repository in Android Studio with JDK 17 and Android SDK 35. A GitHub Actions workflow is included to build the debug APK using Gradle 8.9:

```bash
gradle --no-daemon :app:assembleDebug
```

The build workflow uploads `app-debug.apk` as an artifact when a run succeeds. The code has not yet been verified by a successful CI build or on a physical phone.

## Remaining phases

1. Verify the Android build on CI and a physical device.
2. Add secure remote HTTPS relay and device pairing for external AI clients.
3. Add screen capture and AI-readable screen state with user-controlled capture consent.
4. Add reliable multi-step execution, retries, task queue, audit log, and emergency stop.
5. Add app-specific workflows such as archive management and social messaging.
6. Test process survival, reboot persistence, and Android OEM battery restrictions.
