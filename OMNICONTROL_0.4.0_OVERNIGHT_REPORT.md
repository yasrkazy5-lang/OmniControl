# OmniControl 0.4.0 — Overnight Development Report

- **Version:** 0.4.0 (versionCode 5)
- **Branch:** `freebuff/23197383c8a4124d1c937da2` (branched from `feature/oauth21-cloudflare` at `a1e3197`)
- **Build:** debug APK, JDK 17, Android SDK 35, Gradle 8.9
- **Scope of this session:** one work session. No background work continued after it ended.
- **Physical device / emulator:** not available. Every device-dependent item below is **NOT RUN**.

---

## A. What was inspected (baseline)

Full repository read before any edit: 35 Kotlin source files, manifest, Gradle build, Cloudflare Worker tests, previous reports, Git history and working tree.

Findings recorded at baseline:

| # | Finding | Severity |
|---|---------|----------|
| 1 | `McpProtocol.SERVER_VERSION = "0.3.0"` while `versionName = "0.3.1"`. `/health`, `serverInfo` and `device_status` reported a different version than the APK. No test guarded it. | Confirmed bug |
| 2 | The relay `serverInfo` is the only protocol version. Two independent version literals existed. | Root cause of 1 |
| 3 | No operation history: tool calls, durations and task outcomes were not recorded anywhere. | Missing feature |
| 4 | No latency visibility. The only timings were old physical-device measurements in a report. | Missing feature |
| 5 | No routine storage or preview; the only reusable unit was a task sent by the client. | Missing feature |
| 6 | Restart recovery required the AI client to call `task_resume` explicitly. No safe automatic path existed. | Missing feature |
| 7 | Sensitive-action approval had no trusted-mode policy and no audit record. | Missing feature |
| 8 | The dashboard was a single long scroll. Connection, tasks, diagnostics and history shared one page; there were no task, activity, routine or doctor screens. | UI problem |
| 9 | `TaskManager` existed only inside `McpServerService`; the UI could not see tasks. | Structural blocker for UI |
| 10 | Task definitions were saved but never previewed before execution. | Missing feature |

Already fixed before this session (0.3.1, commit `cf8d831`): capture FGS type crash, main-thread gesture deadlock, `wait_for_change` events, task resume state, active-task counts. Those fixes were not reverted or rewritten.

---

## B. Changes and fixes

### B1. Version consistency (root cause)

- New `OmniVersion.kt` is the only place that holds `NAME` and `CODE`.
- `McpProtocol.SERVER_VERSION` now reads `OmniVersion.NAME`; `/health`, `serverInfo`, `device_status` and the About screen use the same source.
- Gradle `versionName` / `versionCode` set to 0.4.0 / 5.
- New `OmniVersionConsistencyTest` parses `app/build.gradle.kts` and fails if Gradle, the runtime constants or `serverInfo` drift.

### B2. Smart Activity Log

- `diagnostics/ActivityLog.kt`: durable, bounded (500 entries), failure-safe JSON history.
- Privacy by construction: `ActivityRedaction` never stores typed text, passwords, message contents or screen labels. Typed text becomes a character count; quoted labels in failure messages are replaced with `…`.
- Records action, timestamp, duration, target, outcome (success / failure / cancelled / incomplete), failure reason and task id.
- Failures of the log itself are swallowed; a corrupt file is replaced on the next record.
- Wired into every MCP tool call, task completion/cancellation and trusted-mode changes.
- New screen: Activity (filter chips, clear control). New read-only MCP tool `omnicontrol_activity_log`.

### B3. Performance Doctor

- `diagnostics/PerformanceDoctor.kt`: ring buffer of real measurements, nearest-rank p50/p95, success rate, slow-operation and recurring-failure detection, safe recommendations, persistence of the last 200 samples.
- Only local handling time is measured (loopback request → reply). Relay latency is explicitly reported as **not measured on the phone**.
- New screen: Doctor (samples, slow, failing, per-operation table, recommendations). New read-only MCP tool `omnicontrol_performance_report`.

### B4. Smart Action Preview

- `engine/ActionPreview.kt`: readable plan (step kind, description, target app, sensitive flag), SHA-256 plan fingerprint and a time-limited `PreviewApproval` that becomes invalid when the plan changes.
- `omnicontrol_task_start` now returns the full preview with the accepted task.
- Smart Routines always show the plan and require Approve / Deny before the task starts.
- Typed text is never placed in the preview (length only).
- **Limit:** preview approval is enforced for routines started in the app. AI-started tasks cannot show an in-app dialog; their sensitive steps keep the existing on-phone approval flow.

### B5. Smart Routines

- `routines/Routines.kt`: routine model, validation (name, step count, supported step kinds), durable store.
- UI: create from a saved task, rename, delete, review plan, run.
- One active task at a time is enforced before a routine starts.
- **Not implemented:** editing individual steps of a routine. A routine can be created from a task and renamed, not re-authored step by step.

### B6. Safe Auto Recovery

- `engine/AutoRecovery.kt`: only a task interrupted by a restart is eligible; at most 3 resumes; any sensitive remaining step blocks recovery; `TaskRun.resumeCount` is persisted and bounded.
- `TaskManager.recoverInterrupted()` is single-flight (atomic guard) and runs at startup only when the owner enables the setting (default off).
- Completed steps are preserved by the existing `resumeFrom` path.

### B7. Trusted Execution Mode

- `security/TrustedExecutionMode.kt`: default off, owner-only, timestamped; `ExecutionApprovalPolicy` is a pure truth table.
- Sensitive actions always require approval in every mode. Trusted mode never relaxes them.
- Audit: enable/disable events go to the Activity log.
- Optional `confirmConsequential` setting (default off) asks before consequential actions such as submitting typed text. Trusted mode removes that extra confirmation.
- **Limit, stated plainly:** routine low-risk actions already ran without prompts in 0.3.x, so trusted mode mostly formalises that behaviour and adds an audit trail. It does not remove any existing safety prompt.

### B8. UI/UX redesign

Rewritten `MainActivity` into a Compose host plus:

- `ui/OmniTheme.kt`: deep charcoal/black surfaces, green accent, high contrast, one card/button/pill system, compact typography.
- `ui/OmniApp.kt`: bottom navigation (Home, Tasks, Activity, Doctor, Settings) with in-app detail routes and predictable back handling.
- `ui/OmniScreens.kt`: Home, Connection, Tasks, Activity, Performance Doctor, Settings, About, Smart Routines.

Screens show real state only: relay status, device identity, pending approvals, clients, tasks and progress, activity, measurements, permissions, capture and trusted-mode settings. Every button maps to a real callback.

Not viewed: no emulator or device was available, so no screenshot or runtime check of the new UI was made.

### B9. Supporting refactor

- `TaskRuntime` gives the service and the UI one `TaskManager`.
- `TaskManager` now logs task results and exposes guarded recovery.

---

## C. Testing

| Check | Result |
|-------|--------|
| JVM unit tests | **PASS** — 131 tests, 0 failures, 0 errors, 0 skipped |
| Android lint (`lintDebug`) | **PASS** — 0 errors, 25 warnings (same non-blocking warning classes as 0.3.1) |
| `assembleDebug` | **PASS** |
| APK signature (`apksigner verify`) | **PASS** — debug certificate `2f7e8573…d60d` |
| APK metadata (`aapt2 dump badging`) | **PASS** — `com.omnicontrol`, versionCode 5, versionName 0.4.0, minSdk 26, targetSdk 35 |
| App launch, every screen opens, navigation, orientation, long text | **NOT RUN** — no device/emulator |
| MCP on-device calls, relay, OAuth, gestures, capture, streaming, bubble, OCR | **NOT RUN** — physical device required |
| Cloudflare Worker tests / e2e | **NOT RUN** — Worker code unchanged this session |

New test classes: `OmniVersionConsistencyTest`, `ActivityLogTest`, `PerformanceDoctorTest`, `ActionPreviewTest`, `ApprovalPolicyTest`, `AutoRecoveryTest`, `RoutinesTest`; existing 11 suites still pass.

No test result in this report is inferred. Failures found during this session were fixed before the final build:
- corrupt activity file blocked new records → fixed;
- percentile expectation in a new test was wrong (nearest-rank p50 of 6 values) → test corrected.

---

## D. Performance

Real before/after comparison is **not possible in this session**:

- The only previous numbers come from a physical phone (device_status 401 ms, read_screen 496 ms, screen_snapshot 1212 ms, tap 1084 ms, swipe 1385 ms).
- This environment has no phone, so no new end-to-end measurement exists.
- New instrumentation now records every local MCP call (p50/p95/max, failures) and persists it. On a device, open **Doctor** after a few tool calls for real numbers.

No speed claim is made.

---

## E. Research: what users ask for

Sources are real threads and issues; wording is paraphrased.

**Recurring requests**

1. Privileged actions without root, through Shizuku/ADB — [Tasker request](https://tasker.helprace.com/i1550-use-shizuku-as-background-alternative-to-adb-and-or-root), [MacroDroid thread](https://www.macrodroidforum.com/index.php?threads/shizuku-implementation.3989/)
2. Keep the Accessibility service alive automatically — [r/tasker](https://www.reddit.com/r/tasker/comments/1uf3ok7/autoinput_accessibility_service_disables_itself)
3. Deterministic, reusable macros from natural language or recording — [blindandroidusers](https://groups.io/g/blindandroidusers/topic/deterministic_macro_maker/118723314)
4. Screen content/OCR for apps that hide accessibility nodes — [MacroDroid forum](https://www.macrodroidforum.com/index.php?threads/screen-content.5356/)
5. Per-app scoping, confirmation and a stop button for AI agents — [OpenAI community](https://community.openai.com/t/give-chatgpt-real-agency-on-mobile/1401085)
6. Revocation from the controlled phone — [r/mcp](https://www.reddit.com/r/mcp/comments/1wxmdgl/phone_use_control_your_own_android_phone_through)
7. Cheaper screen reads (UI tree, deltas, scoped queries) — [iPhone-use issue](https://github.com/leeguooooo/iphone-use/issues/463)

**Common complaints**

- Accessibility service turns itself off; automations break after OS/OEM updates — [r/tasker](https://www.reddit.com/r/tasker/comments/syhzr7/taskers_accessibility_service_keeps_disabling_on/), [Tasker group](https://groups.google.com/g/tasker/c/pUsqk1MnfzY)
- Banking apps refuse to run when an automation service is enabled — [r/tasker](https://www.reddit.com/r/tasker/comments/1uel6sc/banking_apps_not_working_due_to_tasker)
- Wrong coordinates and incomplete element lists from screen tooling — [mobile-mcp #163](https://github.com/mobile-next/mobile-mcp/issues/163), [#399](https://github.com/mobile-next/mobile-mcp/issues/399)
- Remote agents fail on flaky transport and duplicate actions — [android-remote-control-mcp #209](https://github.com/danielealbano/android-remote-control-mcp/issues/209)
- High token cost of screenshot-driven control — [PhoneDriver comparison](https://phonedriver.dev/blog/phonedriver-vs-mobile-mcp-vs-phone-harness-vs-adb-real-phone-jobs/)

**Privacy and security concerns**

- Accessibility is near-total trust and is abused by malware — [Android StackExchange](https://android.stackexchange.com/questions/248171/is-it-safe-to-give-accessibility-permission-to-an-app)
- Screen/tool output sent to a cloud model without clear consent — [opendroid #163](https://github.com/JMAN730/opendroid/issues/163)
- Hidden telemetry in phone-agent tools — [field notes](https://greenlitbooks.com/field-notes/is-mobilerun-safe)
- Prompt injection through on-screen content — [security summary](https://www.abakus-securite.fr/en//veille/agents-ia-smartphone.html)
- No way to tell an agent's taps from the owner's — [Opposable](https://getopposable.com/blog/how-ready-is-android-for-ai-agents)

Full research notes with more quotes were produced by the research agent during this session.

---

## F. Five proposals (not implemented — need approval)

1. **Shizuku action bridge.** Optional ADB-level taps for canvas apps that expose no nodes. Requires the user to install Shizuku; no new manifest permission. High value, medium complexity; must be opt-in and logged.
2. **Accessibility watchdog and guided repair.** Detect that the service is disabled, show a single clear repair action and a notification, then verify reconnection. Low complexity, high value; no new permission.
3. **Per-app allow/block list.** Enforce allowed packages on the phone for every action, with a visible blocked-action result. Security-positive, medium complexity, no new permission.
4. **Scoped screen queries and delta snapshots.** `query`, `maxElements`, `sinceSnapshotId` parameters to cut payload size and stale references. Directly addresses token cost complaints. Medium complexity; needs schema additions only.
5. **Routine step editor and recorder.** Author or record multi-step routines on the phone with a step list, reorder and delete. Medium complexity; no new permission. Completes what Smart Routines started.

Two more worth approval later: a session cost/token estimate in the Doctor, and a privacy panel listing exactly what leaves the device.

---

## G. APK

- File: `OmniControl-debug-0.4.0.apk` (workspace root)
- Size: 54,813,816 bytes
- SHA-256: `36f4a2a242f87329deed4fb28e7400084b08f01766e134141df3388523ace4ee`
- versionName `0.4.0`, versionCode `5`
- Signature: verified, Android debug certificate
- Installation: **NOT TESTED** (no device)

---

## H. Git

- Branch: `freebuff/23197383c8a4124d1c937da2`
- Base: `feature/oauth21-cloudflare` @ `a1e3197`
- Commits: code commit and this report commit (hashes in the final chat message)
- PR #6: untouched. Production: not deployed. MCP credentials, Relay URLs, tool names and existing schemas: unchanged.

---

## I. Remaining work

1. Physical-device run of the new UI: every screen, rotation, long text, back behaviour, capture lifecycle.
2. Device measurement for the Doctor and a real before/after performance table.
3. Step-level routine editor.
4. Enforced preview approval for AI-started tasks (needs a remote approval channel).
5. Streaming, OCR, bubble and long-press verification on hardware.
6. Decision on proposals F1–F5.

The 0.3.x known limits remain: Latin-only OCR, change-driven streaming, capture dimensions fixed at session start.
