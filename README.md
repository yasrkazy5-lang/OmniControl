# OmniControl

OmniControl is an Android-side agent that exposes a device-specific MCP endpoint to a compatible AI client.

## Current implementation

- Native Android app using Kotlin and Jetpack Compose.
- Dark black/green dashboard.
- Stable per-installation device ID.
- EC signing key generated and retained in Android Keystore.
- Random MCP bearer token encrypted with an Android Keystore AES-GCM key; it survives normal app and phone restarts.
- Separate **Copy MCP config** and **Copy MCP name** actions. The config copy contains the local endpoint and its bearer authorization header.
- Embedded MCP Streamable HTTP-style JSON-RPC endpoint on `127.0.0.1:8765/mcp`.
- Authenticated `initialize`, `ping`, `tools/list`, and `tools/call` handling.
- Initial read-only tool: `omnicontrol_device_status`.
- Actual Android permission-state checks for Accessibility and display-over-other-apps.
- User-enabled Accessibility Service declaration.
- Draggable green floating AI status bubble with a simple status panel.
- Foreground notifications for the MCP and floating-overlay services.

## Important connection limitation

The current MCP endpoint binds to **127.0.0.1**. It is reachable only by software running on the same Android device. It is **not yet reachable by ChatGPT or another remote AI service over the internet**. Remote access requires a separate authenticated HTTPS relay/tunnel and a device-pairing flow. Do not expose the current plain-HTTP loopback server directly to the internet.

The copied MCP config includes a bearer token. Treat it as a password and only paste it into a trusted MCP client running on the same device. Copying it places the secret on the Android clipboard.

## Android control limitations

The Accessibility Service is currently a permission-ready passive bridge; it does not yet perform taps, typing, app navigation, or messaging. The floating bubble is functional as a draggable overlay, but it currently displays generic OmniControl status rather than a live AI avatar or live task stream.

Android does not permit unrestricted control of every app. Capabilities depend on Android version, granted permissions, target-app behavior, and user confirmation. Sensitive actions must require explicit confirmation.

## Build

Open the repository in Android Studio with JDK 17 and Android SDK 35. A GitHub Actions workflow is included to build the debug APK using Gradle 8.9:

```bash
gradle --no-daemon :app:assembleDebug
```

The build workflow uploads `app-debug.apk` as an artifact when a run succeeds.

## Planned phases

1. Complete and verify the Android build on CI and a physical device.
2. Add secure remote HTTPS relay and device pairing for external AI clients.
3. Implement accessibility-based screen inspection and safe interaction.
4. Add real pointer visualization and live task-status updates from the AI client.
5. Add app launching, file workflows, and user-confirmed messaging workflows.
6. Add task queue, emergency stop, audit log, and recovery handling.
7. Test process survival, reboot persistence, and Android OEM battery restrictions.
