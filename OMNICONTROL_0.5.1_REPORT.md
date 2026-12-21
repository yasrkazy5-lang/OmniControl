# OmniControl 0.5.1 — approval fixes and full Arabic

Build: versionName 0.5.1, versionCode 8, minSdk 26, targetSdk 35.
APK: `releases/OmniControl-0.5.1.apk`, 51,288,047 bytes, SHA-256 `06b72b198738986e87c5c18d0149f040c9e2e01eb61390839afe30f17c65e519`.

## 1. Approval system

### Root causes found
1. `ApprovalRules.requiresApproval` returned `false` for every non-sensitive action as
   soon as trusted mode was on, before it looked at the owner's mode. This silently
   turned "Approve every action" into automatic execution. Trusted mode now only
   relaxes the optional consequential confirmation in Automatic mode; the owner mode
   always wins.
2. One action was approved up to three times. A plan with a sensitive step was approved
   at `task_start`, then every sensitive step asked again in `AndroidStepExecutor`, and a
   tap on sensitive coordinates asked a third time. The bubble therefore said
   "Approval needed before the AI continues" even after the plan was approved.
   `TaskManager` now passes a plan scope to the executor, but only after it re-checks that
   the plan hash still matches and that `PreviewApprovalRegistry` still holds it. Covered
   steps are logged as `PLAN_APPROVED` and never asked again inside the same task.
3. `tap` always used the wording "potentially sensitive control", even when the prompt came
   from the approval mode and not from a sensitive target. The prompt now states the real
   action and the real reason.

### Behaviour after the fix
| Mode | Routine | Consequential | Sensitive |
|---|---|---|---|
| Automatic | runs | runs; asks only if "confirm consequential" is on and trusted mode is off | always asks |
| Approve every action | asks | asks | always asks |
| Custom rules | follows "run routine automatically" | follows "run consequential automatically" | always asks |

- Sending text with submit, a step flagged `sensitive`, a tap on a sensitive control,
  delete/publish/purchase semantics stay sensitive in every mode.
- A read-only step never asks.
- Plan approval is bound to the plan fingerprint and expires; a changed plan needs a new
  approval.

### Approval log
`security/ApprovalAudit.kt` records every gate decision with the action, risk, effective
mode, reason (`SENSITIVE_PROTECTED`, `MODE_EVERY_ACTION`, `CUSTOM_ROUTINE_ASKS`, ...),
decision and source (tool, step, plan). It is written to `files/approvals/log.json`
(newest 200) and to the activity log. Settings shows the newest 8 entries.

## 2. Arabic and English

- `i18n/Strings.kt`: one typed string table for the whole app, bubble, drawing toolbar,
  notifications and Toasts, plus `AppLanguage` and `LanguageSettings` (preference
  `omni_language`).
- Settings has a Language / اللغة section with العربية and English. The choice is saved
  and read at start, so it survives a restart.
- `OmniApp` provides `LocalLayoutDirection` from the language, so every screen flips to
  RTL. The bubble and the drawing toolbar set `View.LAYOUT_DIRECTION_RTL` themselves.
- The bubble reads the language when it paints and rebuilds its open panel on
  `com.omnicontrol.action.LANGUAGE_CHANGED`, so buttons and messages do not overlap or
  disappear.
- Internal status values stay English in state; only their display is translated, so
  permission and capture checks keep working.
- Added `res/values-ar/strings.xml` for the manifest strings.

## 3. Tests

`gradle :app:testDebugUnitTest :app:lintDebug :app:assembleRelease`

- 186 tests, 26 classes, 0 failures, 0 errors, 0 skipped.
- New: `ApprovalAuditTest` (JSON round trip, safe fallbacks, no repeated asks in Automatic),
  `StringsTest` (reflection over every Arabic getter, English mode has no Arabic, tags,
  bubble strings), extended `ApprovalModesTest` (reasons, trusted mode regression).
- Lint: "No issues found."
- Release APK: `apksigner verify` ok (v2, RSA 4096, same key as 0.5.0 release),
  `zipalign -c 4` ok, `aapt2` reports versionCode 8 / versionName 0.5.1.

## 4. Not verified

No phone and no emulator were available (`adb devices` empty, no system image).
These items were **not run**: installing the APK, opening the screens, switching to
Arabic on the device, reading RTL layout, the bubble buttons and drag, a real task under
each mode, Logcat. The decision logic and the string tables are covered by JVM tests;
the visual and touch behaviour is not.

## 5. Files

Changed: `security/ApprovalModes.kt`, `security/ApprovalAudit.kt` (new),
`security/ActionApprovalManager.kt` (unchanged API), `mcp/AndroidStepExecutor.kt`,
`mcp/TaskManager.kt`, `mcp/McpServerService.kt`, `overlay/FloatingControlService.kt`,
`overlay/OverlayCommandBus.kt`, `drawing/DrawingOverlayService.kt`, `i18n/Strings.kt`
(new), `ui/OmniScreens.kt`, `ui/OmniApp.kt`, `MainActivity.kt`, `res/values/strings.xml`,
`res/values-ar/strings.xml` (new), `OmniVersion.kt`, `app/build.gradle.kts`, tests.

Release artifacts are in `releases/` and stay out of git (`.gitignore`). The signing
key stays in `keystore/` with `keystore.properties`, both ignored.
