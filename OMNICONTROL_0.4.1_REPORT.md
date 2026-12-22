# OmniControl 0.4.1 — Completion Report

- **Version:** 0.4.1 (versionCode 6)
- **Branch:** `freebuff/23197383c8a4124d1c937da2` (continues 0.4.0 work, no rebuild from scratch)
- **APK:** `OmniControl-debug-0.4.1.apk` (workspace root), 55,631,312 bytes
- **SHA-256:** `a0d7e9e127e85eba947fe014c5894f86b21dfe7f100b674417261f3636eadb52`
- **Signature:** `apksigner verify` passed; certificate SHA-256 `2f7e8573ad567dc4e148651bc5f3175d4ac3108003438aaa566d3c4c7120d60d` (same debug key as 0.4.0)
- **Build:** JDK 17, SDK 35, Gradle 8.9, `assembleDebug` passed
- **Device / emulator:** not available in this environment. No emulator binary, no system image and `adb devices` is empty. Every device-dependent check below is **NOT RUN**.

---

## 1. Smart Screen Understanding (done)

New `engine/ScreenUnderstanding.kt` (Android-free, unit tested) reads a snapshot and returns:

- app package and short app name;
- screen title;
- screen kind: `HOME`, `APP`, `FORM`, `LIST`, `DIALOG`, `PERMISSION`, `KEYBOARD`, `LOCKED`, `EMPTY`, `UNKNOWN`;
- visible dialogs (from windows);
- actions with element id, label, role (`primary`, `navigation`, `sensitive`, `destructive`, `action`) and a sensitive flag;
- input fields (password fields are labelled "password field" and their text is never read);
- risks (password field, sensitive labels, dialog on top);
- concrete next-step suggestions that name the element id to tap or type into;
- confidence score and fingerprint.

Wiring:

- New MCP tool `omnicontrol_understand_screen`.
- `omnicontrol_screen_snapshot` now also returns an `understanding` object (additive, existing fields unchanged).
- New task/routine step kind `understand_screen`, accepted by `TaskParser`, the executor and the routine validator.

Tests: `ScreenUnderstandingTest` (7 tests) covers form, permission dialog, locked password screen (also asserts no secret leaks into JSON), list, label roles, empty screen and the JSON contract.

## 2. Mandatory Smart Action Preview (done)

- `security/PreviewApprovalRegistry.kt`: plan-bound approvals keyed by the SHA-256 plan fingerprint, with an expiry and revoke.
- `ExecutionApprovalPolicy.riskForDefinition`: a plan takes the highest risk of its steps.
- `TaskManager.start(definition, approvedPlanHash)`: throws `TaskApprovalRequiredException` unless a valid approval exists for the exact plan fingerprint. `resume` applies the same check to the saved `approvedPlanHash` (persisted in `TaskRun`).
- MCP `omnicontrol_task_start`: if the plan needs approval, the phone shows the plan and sensitive step names first. Denial or timeout returns an error and nothing starts. Only after approval is the fingerprint registered and the task started.
- Routine screen: passes a registry approval through the same gate.
- Automatic recovery: passes the persisted hash, so a sensitive plan that has no live approval is not resumed.
- `type_text` with `submit` is now gated by the same policy (consequential), not only `sensitive=true`.

Every path that can start a task (MCP, routines, auto recovery) goes through `TaskManager`, so no path can skip the gate. Sensitive steps still ask for their own on-phone approval during execution, as before.

Tests: `PlanApprovalTest` (6 tests) covers plan risk, trusted-mode rules, fingerprint binding, expiry, blank/unknown hashes and revoke.

## 3. Step-level routine editing (done)

- `RoutineEditing`: add, update, remove, move up/down, move, renumber, and validation (name, step count, kind, unique ids, required text/package).
- UI: each routine has a `STEPS` button that opens a full screen editor with:
  - name field;
  - step list with number, readable description, kind, and UP / DOWN / EDIT / DELETE per step;
  - ADD STEP dialog with a kind picker and kind-specific fields (package, coordinates, label, element id, swipe points, direction, text, key, wait ms, wait-for text), plus sensitive/submit/clear switches;
  - live validation list shown before saving; save is blocked while invalid;
  - `REVIEW & RUN` validates before it builds the preview.

Tests: `RoutineEditingTest` (8 tests) covers every operation, invalid indexes, each validation rule and the new `understand_screen` step.

## 4. UI testing on an emulator (NOT RUN)

Not possible here: no `emulator` package, no system image under `/tmp/tc/sdk`, and no attached device. The new editor and screens compile and the APK builds, but **no screen, button, navigation or state was exercised**. This must be done on a phone or an emulator before release.

## 5. Lint (done)

Before: 25 warnings. After: **0 errors, 0 warnings** ("No issues found").

| Warning | Fix |
|---|---|
| `ApplySharedPref` ×2 | Synchronous write kept on purpose (identity/credential durability), suppressed with a written reason. |
| `InlinedApi` ×2 (media projection type) | Suppressed at class level with the API 29+ guard reason; value is a compile-time int. |
| `GradleDependency` ×2 | `app/lint.xml` ignores it with a comment: versions are pinned and upgrades need device testing. |
| `ModifierParameter` | `SectionCard` parameter order corrected. |
| `DataExtractionRules` | Added `data_extraction_rules.xml` + `backup_rules.xml`; all domains excluded from backup and transfer. |
| `ObsoleteSdkInt` ×7 | Redundant SDK checks removed (minSdk 26). |
| `StaticFieldLeak` | `TaskRuntime` documents app-context only and is suppressed with that reason. |
| `AutoboxingStateCreation` ×2 | Switched to `mutableLongStateOf`. |
| `UnusedResources` (`app_name`) | Manifest now uses `@string/app_name`. |
| `ClickableViewAccessibility` ×2 | Bubble root is a custom view with `performClick`; touch-up calls it. |
| `SetTextI18n` ×6 | Bubble strings moved to `strings.xml` and read with `getString`. |

## 6. Regression review (done by inspection + tests)

- `TaskManager.start` keeps a default argument, so existing call sites still compile and behave the same for ordinary plans.
- Existing MCP tool names and schemas are unchanged; `task_start` only adds `planApproved` and can refuse.
- 0.4.0 features (activity log, performance doctor, trusted mode, auto recovery, preview, routines, redesigned screens) are untouched in behaviour; their tests still pass.
- `OmniVersionConsistencyTest` keeps Gradle and 0.4.1 / 6 in sync.

## 7. Feature test matrix

| Area | Result |
|---|---|
| JVM unit tests | **PASSED** — 152 tests, 0 failures, 0 errors, 0 skipped (was 131) |
| Compile + lint + APK build | **PASSED** |
| APK signature + version metadata | **PASSED** (0.4.1, code 6) |
| Screen understanding logic | **PASSED** (unit tests) |
| Plan approval gate logic | **PASSED** (unit tests) |
| Routine editing logic | **PASSED** (unit tests) |
| UI screens, navigation, buttons, dialogs | **NOT RUN** — no device/emulator |
| Accessibility service on a real app | **NOT RUN** |
| Gestures, long press, swipe, scroll | **NOT RUN** |
| Screen capture, screenshot, streaming | **NOT RUN** |
| Floating bubble + approval panel | **NOT RUN** |
| MCP over loopback with a real client | **NOT RUN** |
| Relay / OAuth end to end | **NOT RUN** (code and URLs unchanged) |
| Performance comparison | **NOT RUN** — no device measurements |

## 8. What remains

1. Run the app on a phone or emulator: open every screen (Home, Connection, Tasks, Activity, Doctor, Settings, About, Routines, routine editor), check back navigation, add/edit/reorder/delete a step, save, review and run.
2. Device MCP flow: read screen, understand screen, start a plan with a sensitive step, deny it, approve it, complete the task, resume after a restart.
3. Capture / streaming / bubble / OCR / relay checks on a real device; the relay and OAuth URLs were not changed.
4. Optional next features (not started, not approved): Shizuku bridge, accessibility watchdog, per-app allow/block list, scoped snapshots, routine recorder, token/cost estimate, privacy panel.

## 9. Rules respected

- No merge of PR #6, no Production deploy.
- MCP credentials and Relay URLs unchanged.
- No sensitive permissions added; no user data deleted.
- No real-device test claimed.
- Local commits only; nothing pushed.

---

## 10. Intensive test sprint (no device)

Run date: 2026-12-20, same branch.

| Check | Command / scope | Result |
|---|---|---|
| JVM unit + regression tests | `:app:testDebugUnitTest` (21 classes) | **159 tests, 0 failures, 0 errors, 0 skipped** (was 152) |
| Lint | `:app:lintDebug` | **0 errors, 0 warnings** ("No issues found") |
| Build | `:app:assembleDebug` | **PASSED** |
| APK signature | `apksigner verify --print-certs` | **PASSED**, certificate `2f7e8573…d60d` |
| APK metadata | `aapt2 dump badging` | **PASSED**, 0.4.1 (code 6) |
| Relay / OAuth local suite | `node --test cloudflare/oauth.test.mjs` | **23 tests, 23 passed** |
| Relay live e2e (`cloudflare/e2e.mjs`) | needs a deployed relay | **NOT RUN** (no deploy allowed) |
| Device behaviours (UI, accessibility, gestures, capture, streaming, bubble) | needs a phone or emulator | **NOT RUN** |

New critical tests added this run:

- `TaskEngineTest`: resume keeps the saved `approvedPlanHash`; a fresh run stores the given hash.
- `FileTaskStateStoreTest`: the hash survives a save/load round trip; an old saved run without the field loads as empty.
- `PlanApprovalTest`: consequential plan follows the owner setting and trusted mode; an ordinary plan never needs a preview approval.
- `TaskParserTest`: `understand_screen` is an accepted step kind.

No critical defect appeared, so no production code changed in this run. The APK is therefore identical to the 0.4.1 build above (same SHA-256).
