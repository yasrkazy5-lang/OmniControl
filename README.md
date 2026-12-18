# OmniControl

OmniControl is an Android-side control agent that exposes a device-specific MCP endpoint to an external AI client.

## Product decisions

- No command composer in OmniControl; commands originate in the connected AI client.
- Each Android installation has its own persistent device identity and cryptographic key.
- Device keys are generated once and protected by Android Keystore. They are not rotated on ordinary app or device restarts.
- The home screen provides separate **Copy MCP URL** and **Copy MCP name** actions.
- Connection diagnostics report actual server, client-authentication, permission, and accessibility-service states.
- A draggable floating bubble uses the connected AI client's identity/avatar and can show short action-status messages.
- Android Accessibility Service is used only for user-authorized UI interaction. Other Android capabilities use their dedicated APIs and runtime permissions.
- Sensitive actions require confirmation; a persistent emergency stop is available.

## Technical direction

Native Android with Kotlin is the primary implementation because overlays, Accessibility Service, foreground execution, Android Keystore, and Storage Access Framework require direct Android integration. Rust may be introduced later for isolated performance-sensitive components, but it is not a replacement for Android platform APIs.

## Development phases

1. Android app foundation and dark green/black visual system.
2. Device identity and secure persistent key storage.
3. MCP transport, authentication, health checks, and copy actions.
4. Permission onboarding and diagnostics.
5. Floating draggable AI bubble and action-status channel.
6. Accessibility-based UI execution, task safety, logging, and emergency stop.
7. End-to-end testing on a physical Android device.

## Important platform limits

OmniControl cannot promise unrestricted control of every Android app or system setting. Capabilities depend on Android version, user-granted permissions, app behavior, and platform security restrictions. A visible overlay or accessibility service does not bypass those restrictions.

## Build

Open the project in Android Studio with a compatible Android SDK installed. The Android application module is under `app/`.
