# OmniControl 0.5.0

Release date: 2026-12-20
Branch: feature/oauth21-cloudflare work tree

## What changed

### 1. New interface

- Rebuilt the visual language: near-black surfaces, one green accent, one radius and spacing scale.
- Redesigned Dashboard, Connection, Tasks, Activity, Doctor, Settings, About, Smart Routines and the routine editor.
- New bottom navigation with real icons and a clear selected state.
- Every card, pill, button, tile and progress bar shares one component set in `OmniTheme.kt`.
- Removed decorative em dashes from the new copy. Text is plain and specific.

### 2. Approval system

Three owner-selectable modes, persisted in `omni_approval`:

| Mode | Routine actions | Consequential actions | Sensitive actions |
| --- | --- | --- | --- |
| Automatic | run | follow the safety switch | always ask |
| Approve every action | ask | ask | always ask |
| Custom rules | owner switch | owner switch | always ask |

- `ApprovalRules.requiresApproval` is Android-free and covered by a truth table.
- `StepApprovalPolicy` classifies each task step. Sending text with submit is now **sensitive**: the AI cannot send a message without an explicit approval.
- The plan gate in `TaskManager` still binds an approval to the exact SHA-256 plan fingerprint.
- Direct MCP tools follow the selected mode through `modeApprovalPrompt`; tap and text entry keep their own sensitive checks.
- Trusted mode removes repeated approvals for non-sensitive actions only. It never approves a sensitive action.

### 3. Floating bubble

- Small draggable badge with a live status dot.
- Panel shows client name, relay state, task title, step `n of m`, percent, progress bar, message and error.
- Approvals appear inside the bubble with ACCEPT and DENY. Nothing runs before ACCEPT.
- Panel actions: DRAW, OPEN APP, STOP ALL TASKS, CLOSE.
- Status updates come from `TaskManager` with the real task title, step index and percent.

### 4. Screen drawing

- Real overlay canvas above other apps with PEN, CIRCLE, BOX, ARROW and SELECT.
- Five colors, three widths, UNDO, REDO, CLEAR, DONE.
- `DrawingInterpreter` maps marks to screen elements: an enclosed clickable element, the element near an arrow head with direction, or the element under a select point. It never invents an element and ignores password fields.
- New MCP tools: `omnicontrol_read_drawing` (read annotations and meaning) and `omnicontrol_draw_marks` (show AI marks; visual only, never a touch).
- Screen snapshot and screen understanding include the drawing interpretation when marks exist.
- Coordinates are normalised, so rotation and screen size do not change the meaning.

### 5. Task execution and safety

- The single step gate now covers plan approval, per-step approval and dynamic sensitive targets.
- Emergency stop remains available in the app and in the bubble.
- Activity log, auto recovery, plan preview and routine validation are unchanged in behaviour.
- Version is 0.5.0 (code 7).

## Verification

| Check | Result |
| --- | --- |
| JVM unit and regression tests (`:app:testDebugUnitTest`) | **177 tests, 0 failures, 0 errors, 0 skipped** (24 classes) |
| Lint (`:app:lintDebug`) | **0 errors, 0 warnings** ("No issues found") |
| Build (`:app:assembleDebug`) | **PASSED** |
| APK signature (`apksigner verify`) | **PASSED**, certificate `2f7e8573ad567dc4e148651bc5f3175d4ac3108003438aaa566d3c4c7120d60d` |
| APK metadata (`aapt2 dump badging`) | **PASSED**, 0.5.0, versionCode 7, minSdk 26 |

New tests:

- `ApprovalModesTest` (6): truth table for all three modes, sensitive always asks, trusted mode limits, safe name parsing.
- `StepApprovalPolicyTest` (4): send is sensitive, plain typing follows the mode, read-only never asks, sensitive flag wins.
- `DrawingTest` (8): circle/box/arrow/select meaning, no invented element, password exclusion, JSON round trip, repository.

## Not verified

There is no phone and no emulator in this environment (no `emulator` package, no system images, `adb devices` empty).

- No screen was opened visually. The redesigned Compose screens compile only.
- Bubble drag, approval buttons, drawing gestures and AI marks were not exercised on Android.
- MCP relay end-to-end and accessibility behaviour were not exercised on a device.

The APK is built and signed, but the interface and overlay flows still need a hands-on check on a real Android 8+ device.

## Files

- Local APK: `OmniControl-debug-0.5.0.apk` (outside the repo)
- APK size: 55,068,139 bytes
- SHA-256: `ce8774e409fc146c35648f32daecda5d89496d537ac3292914ca3a24fa8c437e`
