# OmniControl 0.8.0 — OC Live Engine and screen vision report

Date: 2026-12-22
Version: 0.8.0 (versionCode 12)
Base: 0.7.0 bearer-token release
Branch: `feature/oauth21-cloudflare`

## Final rule

The old connection system is unchanged. OAuth 2.1, the bearer token, device
registration, device credentials, approval cards, MCP tool names and the relay
URLs keep their existing behavior. 0.8.0 only adds fields and tools; no existing
field or tool was removed or renamed.

## What was actually broken

I traced the vision path in this order: MediaProjection -> ImageReader -> JPEG
encoder -> local MCP server -> OkHttp WebSocket -> Cloudflare Durable Object ->
MCP client. Four real defects were found.

1. **Frame size against the relay message limit.**
   A 1080 x 2400 JPEG at quality 85 can exceed 1 MiB after base64 (+33%). The
   relay forwards each MCP reply as one WebSocket message. Cloudflare rejects a
   message above 1 MiB. `McpRelayService` ignored the boolean result of
   `webSocket.send`, so the reply could be lost and the HTTP request waited for
   the 30 s relay timeout. This matches "the AI sometimes cannot see the screen".
   Fix:
   - the capture encoder now shrinks and re-encodes until the raw JPEG is within
     budget (default 700 KB, base64 about 934 KB);
   - `ScreenImage` computes base64 size and checks the 1 MiB limit;
   - the budget is reduced when the same reply also carries a long accessibility
     tree;
   - the relay service now returns a clear JSON-RPC tool error (502) instead of
     silently dropping an oversized reply.

2. **Wrong image dimensions in the metadata.**
   `screenshotTool` reported `displayMetrics * scale`. That is not the size of
   the JPEG bytes. On a static screen the capture request timed out and returned
   `ScreenCaptureState.latest`, which may have been encoded at a different scale.
   Fix: a frame now carries its own `width`, `height`, `quality`, `scale`,
   `captureMs`, `encodeMs`, `fresh` and `capturedAt`. The reply reports the real
   JPEG size and a coordinate report with `scaleX`/`scaleY`.

3. **Rotation never resized the virtual display.**
   The MediaProjection virtual display was created once with the launch metrics.
   After rotation, frames and accessibility bounds disagreed.
   Fix: a `DisplayManager.DisplayListener` recreates the `ImageReader` and the
   virtual display on the default display size change, and clears the stale
   frame.

4. **The recommended perception tools had no image.**
   Only `omnicontrol_screenshot` returned MCP image content. The tools the AI is
   told to use first (`screen_snapshot`, `understand_screen`) returned text only.
   Fix: both accept `includeImage=true` and return the structured text together
   with a real `image` content block in one result. If capture fails, the reply
   says `imageError`; it never claims that an image was sent.

## MCP image format

The image is a real MCP content block, not base64 inside a text field:

```json
"content": [
  { "type": "text", "text": "{...metadata...}" },
  { "type": "image", "mimeType": "image/jpeg", "data": "<base64>" }
]
```

`McpToolCatalogTest` asserts this exact shape. A client that cannot render
`image` blocks still gets the accessibility tree, but no claim is made that the
AI saw pixels.

## Execution changes

- **`omnicontrol_task_wait`** (new): waits on the phone until the task ends or
  the timeout (max 20 s, under the relay's 30 s request timeout). It returns the
  final status and the measured wait. One call replaces repeated polling.
- **`commandId`** on `omnicontrol_task_start`: `CommandLedger` maps command id to
  task id and persists it in `files/tasks/commands.json`. A retried request after
  a reconnect returns the existing task and does not start a second run.
- **Action batching**: `ActionBatcher` groups up to five consecutive plain
  gestures (tap, tap_element, long press, double tap, swipe, scroll, key, back,
  home, recents). Verification, waits, typing, screen reads and steps marked
  sensitive always break the batch. The task engine still saves state after
  every step, so resume stays step-accurate; only the overlay/broadcast update
  is reduced.
- **Cancellation** remains a flag checked before every step and retry.
  `omnicontrol_task_cancel`, `omnicontrol_emergency_stop` and the bubble Stop
  buttons are unchanged.

## Safety

No safety rule was weakened:

- manual, trusted and no-approval modes are unchanged;
- sensitive taps, message sending, payments and dangerous settings still ask;
- a plan approval still covers only its exact fingerprint;
- deny and stop still win over a running plan;
- 208 pre-existing Android tests, including the approval and no-approval suites,
  still pass.

The new tools are read-only (`task_wait`) or use the same approval gates as
before (`screen_snapshot` with an image reads the screen only).

## Performance — measured and not measured

Only local, reproducible measurements are listed here. No device or network
number is invented.

| Item | Before | After | How it was derived |
|---|---|---|---|
| Overlay/broadcast updates for a 20-gesture task | 42 | 10 | Deterministic callback count: start + 2 per step + finish, versus start + 2 per batch + finish (4 batches). JVM test asserts <= 10 and 20 completed steps. |
| JPEG frames that can reach the relay | Unbounded; >1 MiB possible | Raw <= 700 KB, base64 <= ~934 KB, JSON-aware budget | `ScreenImageTest` checks base64 math and the 1 MiB ceiling. |
| Screenshot dimension source | `displayMetrics * scale` (guess) | Real encoder output (`imageWidth`/`imageHeight`) | `CapturedFrame` is filled by the encoder; JPEG header parser is unit tested. |
| Final task result | Poll `task_status` repeatedly | One `task_wait` call | Code path; no device latency claimed. |
| Duplicate plan after retry | Possible second run | Same task returned | `CommandLedgerTest` (4 tests). |

What is **not** measured: Wi-Fi/mobile latency, Cloudflare round-trip time, AI
reasoning time, real MediaProjection capture time, and real gesture latency.
Those need a physical phone and a real MCP client. The phone records its own
timings and exposes them through `omnicontrol_performance_report`
(`screenshot_capture`, `screenshot_encode`, `step_*`), so the after numbers can
be collected on a device without code changes.

## Tests

Final local result: **227 Android tests, 0 failures, 0 errors, 0 skipped**,
and `lintDebug` reports no issues. The final build runs:

- 34 relay tests: `node --test cloudflare/oauth.test.mjs cloudflare/bearer.test.mjs`
  (OAuth and bearer behavior unchanged).
- Android JVM tests, including the new:
  - `ScreenImageTest` (10): JPEG dimensions, truncated frames, base64 math, relay
    budget, text-aware budget, coordinate mapping, scale report.
  - `ActionBatcherTest` (5): 20 gestures -> 4 batches, verification breaks,
    sensitive/wait/typing/screen reads are not batched, update reduction,
    failure stops the rest of the batch.
  - `CommandLedgerTest` (4): duplicate id, blank id, JSON persistence, broken
    stored JSON.
  - existing TaskEngine tests: 1, 5, 10 and 20 consecutive steps, retries,
    cancellation, resume.
- `lintDebug`: no issues.

The exact command and result are in the build log summary of the release
message.

## What still needs a real phone

There is no `adb` and no emulator in this environment, so these are **not**
verified and must not be reported as working:

1. Install 0.8.0 and grant Accessibility + screen capture.
2. Call `omnicontrol_screenshot` and confirm the MCP client shows an image and
   the AI names visible elements.
3. Rotate the phone and repeat: the image size must change and tap coordinates
   must still land.
4. Run a 20-step task and compare `performance_report` with the old APK.
5. Send the same `commandId` twice and confirm one task.
6. Cancel from the bubble and by tool during a running task.
7. Confirm a sensitive step still asks in every mode.

If the client hides `image` content, the fallback is the structured tree plus
OCR (`omnicontrol_screen_ocr`); the engine will not pretend that the screen was
seen.

## Files

- `app/src/main/java/com/omnicontrol/capture/ScreenImage.kt` (new)
- `app/src/main/java/com/omnicontrol/capture/ScreenCaptureService.kt`
- `app/src/main/java/com/omnicontrol/mcp/McpServerService.kt`
- `app/src/main/java/com/omnicontrol/mcp/McpRelayService.kt`
- `app/src/main/java/com/omnicontrol/mcp/McpToolCatalog.kt`
- `app/src/main/java/com/omnicontrol/mcp/TaskManager.kt`
- `app/src/main/java/com/omnicontrol/mcp/CommandLedger.kt` (new)
- `app/src/main/java/com/omnicontrol/engine/ActionBatcher.kt` (new)
- `app/src/main/java/com/omnicontrol/engine/TaskEngine.kt`
- `app/src/main/java/com/omnicontrol/mcp/AndroidStepExecutor.kt`
- tests: `ScreenImageTest.kt`, `ActionBatcherTest.kt`, `CommandLedgerTest.kt`
- `README.md`, version `0.8.0` / code `12`
