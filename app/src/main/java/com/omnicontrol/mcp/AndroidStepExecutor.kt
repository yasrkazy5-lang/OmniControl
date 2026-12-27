package com.omnicontrol.mcp

import android.content.Context
import android.content.Intent
import com.omnicontrol.accessibility.AccessibilityController
import com.omnicontrol.capture.ScreenCaptureService
import com.omnicontrol.capture.ScreenCaptureState
import com.omnicontrol.capture.ScreenshotStore
import com.omnicontrol.capture.ScreenshotStoreHolder
import com.omnicontrol.engine.FailureKind
import com.omnicontrol.engine.Gestures
import com.omnicontrol.engine.ScreenSnapshot
import com.omnicontrol.engine.ScreenWaiter
import com.omnicontrol.engine.StepExecutor
import com.omnicontrol.engine.StepOutcome
import com.omnicontrol.engine.StepVerifier
import com.omnicontrol.engine.TaskStep
import com.omnicontrol.engine.TextEngine
import com.omnicontrol.security.ActionApprovalManager
import org.json.JSONObject

/**
 * Executes one task step on the phone: gestures, typing, verification,
 * screenshots, OCR and app launches.
 *
 * Screen reads happen only when a step verifies its result or waits for
 * something, so an idle task does not poll the accessibility tree.
 */
/**
 * @param planApproved true only when the owner already approved the whole plan
 *   that contains these steps. Such a plan covers its steps, so the same action
 *   is not asked twice inside one task.
 */
class AndroidStepExecutor(
    private val context: Context,
    private val planApproved: Boolean = false,
    /** Returns true the moment the owner or the client stops the run. */
    private val cancelled: () -> Boolean = { false },
    /** Sleeper in small slices so a long wait can see a cancel. */
    private val sleepSlice: (Long) -> Unit = { Thread.sleep(it) }
) : StepExecutor {
    private val waiter = ScreenWaiter()

    /** Steps the owner already approved, so one step never asks twice. */
    private val approvedSensitiveSteps: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun approvalSettings() = com.omnicontrol.security.ApprovalSettings(context)
    private fun approvalStrings() =
        com.omnicontrol.i18n.Strings(com.omnicontrol.i18n.LanguageSettings(context).language)

    /**
     * One gate for every step kind. It follows the owner's approval mode, the
     * custom rules and trusted mode. Sending text is always sensitive. A plan
     * the owner already approved is not asked again step by step.
     */
    private fun stepApproved(step: TaskStep): Boolean {
        val rules = approvalSettings().rules
        val stopped = com.omnicontrol.security.AutoExecutionState.stopped
        val decision = com.omnicontrol.security.StepApprovalPolicy.decision(
            step = step,
            rules = rules,
            trustedMode = com.omnicontrol.security.TrustedExecutionMode(context).enabled,
            confirmConsequential = com.omnicontrol.security.SafetySettings(context).confirmConsequential,
            stopped = stopped
        )
        val risk = com.omnicontrol.security.StepApprovalPolicy.riskOf(step)
        val sensitive = risk == com.omnicontrol.security.ActionRisk.SENSITIVE
        val submit = step.kind == "type_text" && step.paramBool("submit", false)
        val action = approvalStrings().action(step.kind, submit, sensitive)
        val audit = com.omnicontrol.security.ApprovalAuditLog(context)
        // A sensitive step is never covered by a plan approval in no-approval
        // mode: it asks at the moment it runs.
        val planCoversStep = planApproved &&
            !(rules.mode == com.omnicontrol.security.ApprovalMode.NO_APPROVAL &&
                risk == com.omnicontrol.security.ActionRisk.SENSITIVE)
        if (planCoversStep) {
            audit.record(planCovered(action, risk, rules.mode))
            return true
        }
        // The owner pressed the stop switch: no further step runs at all.
        if (decision.reason == com.omnicontrol.security.ApprovalReason.NO_APPROVAL_STOPPED) {
            audit.record(
                com.omnicontrol.security.ApprovalAuditEntry(
                    at = System.currentTimeMillis(),
                    action = action,
                    risk = risk,
                    mode = rules.mode,
                    reason = decision.reason,
                    decision = "stopped",
                    source = "step"
                )
            )
            return false
        }
        if (!decision.required) {
            // No-approval mode keeps a record of each action it ran silently.
            if (rules.mode == com.omnicontrol.security.ApprovalMode.NO_APPROVAL &&
                risk != com.omnicontrol.security.ActionRisk.READ_ONLY
            ) {
                audit.record(
                    com.omnicontrol.security.ApprovalAuditEntry(
                        at = System.currentTimeMillis(),
                        action = action,
                        risk = risk,
                        mode = rules.mode,
                        reason = decision.reason,
                        decision = "auto",
                        source = "step"
                    )
                )
            }
            return true
        }
        val approved = ActionApprovalManager.request(
            context,
            approvalStrings().stepPrompt(step.kind, submit, sensitive)
        )
        if (approved && sensitive) approvedSensitiveSteps.add(step.id)
        audit.record(
            com.omnicontrol.security.ApprovalAuditEntry(
                at = System.currentTimeMillis(),
                action = action,
                risk = risk,
                mode = rules.mode,
                reason = decision.reason,
                decision = if (approved) "approved" else "denied",
                source = "step"
            )
        )
        return approved
    }

    private fun planCovered(
        action: String,
        risk: com.omnicontrol.security.ActionRisk,
        mode: com.omnicontrol.security.ApprovalMode
    ) = com.omnicontrol.security.ApprovalAuditEntry(
        at = System.currentTimeMillis(),
        action = action,
        risk = risk,
        mode = mode,
        reason = com.omnicontrol.security.ApprovalReason.PLAN_APPROVED,
        decision = "approved",
        source = "plan"
    )

    override fun execute(step: TaskStep): StepOutcome {
        if (!stepApproved(step)) {
            return StepOutcome.failure(FailureKind.PERMISSION_DENIED, "The step was denied or no approval overlay is active")
        }
        // wait_element / verify_element / verify_text carry their label in `text`.
        val derived = when (step.kind) {
            "wait_element", "verify_element", "verify_text" -> step.param("text").takeIf { it.isNotBlank() }
            else -> null
        }
        val effective = if (step.expectElement == null && step.expectText == null && derived != null) {
            step.copy(expectElement = derived)
        } else step
        val needsBefore = effective.expectElement != null || effective.expectText != null ||
            effective.expectChange || step.kind == "wait_change" || step.kind == "wait_element"
        val before: ScreenSnapshot? = if (needsBefore) AccessibilityController.snapshot() else null
        val tokenBefore = AccessibilityController.changeToken()

        val outcome = perform(step)
        if (!outcome.ok) return outcome
        if (!needsBefore) {
            // A dispatched gesture is not proof of an effect. Report what the
            // accessibility tree observed, without failing the step.
            if (step.kind in gestureKinds) {
                val changed = AccessibilityController.awaitScreenChange(tokenBefore, 700L)
                return outcome.copy(screenChanged = changed)
            }
            return outcome
        }

        val after = awaitVerified(effective, before)
        val verification = StepVerifier.verify(effective, before, after)
        if (verification != null && !verification.ok) return verification
        return StepOutcome.success(
            outcome.message,
            screenChanged = verification?.screenChanged,
            data = verification?.data ?: outcome.data
        )
    }

    private val gestureKinds = setOf("tap", "tap_element", "long_press", "double_tap", "swipe", "scroll")

    private fun awaitVerified(step: TaskStep, before: ScreenSnapshot?): ScreenSnapshot? {
        val timeout = step.timeoutMs
        if (step.kind == "wait_change" && before != null) {
            return waiter.awaitChange(before, timeout) { AccessibilityController.snapshot() }.snapshot
        }
        val expected = step.expectElement ?: step.expectText
        if (expected != null) {
            val immediate = AccessibilityController.snapshot()
            if (immediate?.findElement(expected) != null) return immediate
            return waiter.awaitElement(expected, timeoutMs = timeout) { AccessibilityController.snapshot() }.snapshot
        }
        if (step.expectChange && before != null) {
            val change = waiter.awaitChange(before, timeout) { AccessibilityController.snapshot() }
            return change.snapshot ?: AccessibilityController.snapshot()
        }
        return AccessibilityController.snapshot()
    }

    private fun perform(step: TaskStep): StepOutcome {
        val width = context.resources.displayMetrics.widthPixels
        val height = context.resources.displayMetrics.heightPixels
        fun accessibilityReady(): StepOutcome? =
            if (AccessibilityController.isConnected()) null
            else StepOutcome.failure(FailureKind.PERMISSION_DENIED, "Enable OmniControl Accessibility in Android settings first")

        return when (step.kind) {
            "launch_app" -> {
                val packageName = step.param("packageName")
                if (!packageName.matches(Regex("[A-Za-z0-9_.]+"))) {
                    return StepOutcome.failure(FailureKind.UNKNOWN, "Invalid Android package name")
                }
                val intent = context.packageManager.getLaunchIntentForPackage(packageName)
                    ?: return StepOutcome.failure(FailureKind.UNKNOWN, "App is not installed: $packageName")
                runCatching {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }.fold(
                    onSuccess = { StepOutcome.success("launched $packageName", screenChanged = true) },
                    onFailure = { StepOutcome.failure(FailureKind.UNKNOWN, "Android blocked the launch: ${it.message}") }
                )
            }
            "tap" -> {
                accessibilityReady() ?: run {
                    val x = step.paramDouble("x", 0.5)
                    val y = step.paramDouble("y", 0.5)
                    val sensitive = AccessibilityController.isSensitiveTarget(x, y, width, height)
                    if (sensitive && !planApproved && step.id !in approvedSensitiveSteps) {
                        val rules = approvalSettings().rules
                        val approved = ActionApprovalManager.request(
                            context,
                            approvalStrings().action("tap", sensitive = true)
                        )
                        com.omnicontrol.security.ApprovalAuditLog(context).record(
                            com.omnicontrol.security.ApprovalAuditEntry(
                                at = System.currentTimeMillis(),
                                action = approvalStrings().action("tap", sensitive = true),
                                risk = com.omnicontrol.security.ActionRisk.SENSITIVE,
                                mode = rules.mode,
                                reason = com.omnicontrol.security.ApprovalReason.SENSITIVE_PROTECTED,
                                decision = if (approved) "approved" else "denied",
                                source = "step"
                            )
                        )
                        if (!approved) {
                            return StepOutcome.failure(FailureKind.PERMISSION_DENIED, "Sensitive tap was denied on the phone")
                        }
                    } else if (sensitive) {
                        com.omnicontrol.security.ApprovalAuditLog(context).record(
                            planCovered(
                                approvalStrings().action("tap", sensitive = true),
                                com.omnicontrol.security.ActionRisk.SENSITIVE,
                                approvalSettings().rules.mode
                            )
                        )
                    }
                    if (AccessibilityController.tap(x, y, width, height)) StepOutcome.success("tap at $x,$y")
                    else StepOutcome.failure(FailureKind.TAP_FAILED)
                }
            }
            "tap_element" -> {
                accessibilityReady() ?: run {
                    val id = step.param("elementId")
                    val text = step.param("text")
                    if (id.isNotBlank() && AccessibilityController.tapElementById(id)) {
                        StepOutcome.success("tapped element $id")
                    } else if (text.isNotBlank() && AccessibilityController.tapText(text, step.paramBool("exact", false))) {
                        StepOutcome.success("tapped '$text'")
                    } else {
                        StepOutcome.failure(FailureKind.ELEMENT_NOT_FOUND, "Element '${id.ifBlank { text }}' was not found")
                    }
                }
            }
            "long_press" -> {
                accessibilityReady() ?: run {
                    if (AccessibilityController.longPress(
                            step.paramDouble("x", 0.5), step.paramDouble("y", 0.5), width, height,
                            step.paramDouble("durationMs", Gestures.LONG_PRESS_MS.toDouble()).toLong()
                        )
                    ) StepOutcome.success("long press dispatched") else StepOutcome.failure(FailureKind.TAP_FAILED)
                }
            }
            "double_tap" -> {
                accessibilityReady() ?: run {
                    if (AccessibilityController.doubleTap(
                            step.paramDouble("x", 0.5), step.paramDouble("y", 0.5), width, height
                        )
                    ) StepOutcome.success("double tap dispatched") else StepOutcome.failure(FailureKind.TAP_FAILED)
                }
            }
            "swipe" -> {
                accessibilityReady() ?: run {
                    val duration = step.paramDouble("durationMs", Gestures.DEFAULT_SWIPE_MS.toDouble()).toLong()
                    if (AccessibilityController.swipe(
                            step.paramDouble("startX", 0.5), step.paramDouble("startY", 0.8),
                            step.paramDouble("endX", 0.5), step.paramDouble("endY", 0.2),
                            width, height, duration
                        )
                    ) StepOutcome.success("swipe dispatched") else StepOutcome.failure(FailureKind.TAP_FAILED)
                }
            }
            "scroll" -> {
                accessibilityReady() ?: run {
                    if (AccessibilityController.scroll(
                            step.param("direction", "DOWN"),
                            step.paramDouble("amount", 0.6),
                            width, height
                        )
                    ) StepOutcome.success("scrolled") else StepOutcome.failure(FailureKind.TAP_FAILED)
                }
            }
            "type_text" -> typeText(step)
            "press_key" -> {
                accessibilityReady() ?: run {
                    val key = TextEngine.normalizeKey(step.param("key")) ?: step.param("key").uppercase()
                    if (AccessibilityController.pressKey(key)) StepOutcome.success("pressed $key")
                    else StepOutcome.failure(FailureKind.UNKNOWN, "Key '$key' was not handled")
                }
            }
            "back" -> if (AccessibilityController.goBack()) StepOutcome.success("back") else StepOutcome.failure(FailureKind.UNKNOWN)
            "home" -> if (AccessibilityController.goHome()) StepOutcome.success("home") else StepOutcome.failure(FailureKind.UNKNOWN)
            "recents" -> if (AccessibilityController.openRecents()) StepOutcome.success("recents") else StepOutcome.failure(FailureKind.UNKNOWN)
            "notifications" -> if (AccessibilityController.openNotifications()) StepOutcome.success("notifications") else StepOutcome.failure(FailureKind.UNKNOWN)
            "wait" -> {
                val ms = step.paramDouble("ms", 500.0).toLong().coerceIn(50L, 30_000L)
                // Sleep in short slices: a cancel takes effect in ~100 ms, not
                // after the whole wait.
                var left = ms
                while (left > 0) {
                    if (cancelled()) return StepOutcome.failure(FailureKind.CANCELLED, "cancelled during wait")
                    val slice = left.coerceAtMost(100L)
                    sleepSlice(slice)
                    left -= slice
                }
                if (cancelled()) StepOutcome.failure(FailureKind.CANCELLED, "cancelled during wait")
                else StepOutcome.success("waited $ms ms")
            }
            "wait_change", "wait_element", "verify_element", "verify_text" -> {
                // Verification happens in execute(); a bare wait/verify needs the snapshot.
                if (AccessibilityController.snapshot() == null) StepOutcome.failure(FailureKind.NO_SCREEN_DATA)
                else StepOutcome.success("screen read")
            }
            "snapshot" -> {
                val snapshot = AccessibilityController.snapshot()
                    ?: return StepOutcome.failure(FailureKind.NO_SCREEN_DATA)
                StepOutcome.success(
                    "screen read: ${snapshot.elements.size} elements",
                    data = JSONObject().put("snapshot", snapshot.toJson())
                )
            }
            "understand_screen" -> {
                val snapshot = AccessibilityController.snapshot()
                    ?: return StepOutcome.failure(FailureKind.NO_SCREEN_DATA)
                val insight = com.omnicontrol.engine.ScreenUnderstanding.analyze(snapshot)
                StepOutcome.success("screen understood: ${insight.summary()}", data = JSONObject().put("understanding", insight.toJson()))
            }
            "screenshot" -> {
                val quality = step.paramInt("quality", 80)
                val frame = ScreenCaptureService.captureFrame(context, quality, 1f)
                    ?: return StepOutcome.failure(
                        FailureKind.PERMISSION_DENIED,
                        "Screen capture is not running. Ask the phone owner to grant screen capture in OmniControl."
                    )
                val meta = ScreenshotStoreHolder.store(context).save(
                    frame.jpeg,
                    frame.width,
                    frame.height,
                    taskId = ScreenCaptureState.taskId,
                    stepId = step.id
                )
                StepOutcome.success("screenshot saved", data = JSONObject()
                    .put("screenshot", meta ?: JSONObject())
                    .put("sha256", ScreenshotStore.sha256(frame.jpeg))
                    .put("bytes", frame.jpeg.size)
                    .put("width", frame.width)
                    .put("height", frame.height)
                    .put("captureMs", frame.captureMs)
                    .put("encodeMs", frame.encodeMs))
            }
            "ocr" -> {
                val bytes = ScreenCaptureService.decodeScreenshot(context, step.paramInt("quality", 80), 1f)
                    ?: return StepOutcome.failure(
                        FailureKind.PERMISSION_DENIED,
                        "Screen capture is not running, so OCR has no image"
                    )
                val ocr = com.omnicontrol.capture.OcrProcessor.recognise(context, bytes)
                if (ocr.optBoolean("ok")) StepOutcome.success("OCR found ${ocr.optInt("lineCount")} lines", data = ocr)
                else StepOutcome.failure(FailureKind.NO_SCREEN_DATA, ocr.optString("error", "OCR failed"))
            }
            else -> StepOutcome.failure(FailureKind.UNKNOWN, "Unsupported step kind '${step.kind}'")
        }
    }

    private fun typeText(step: TaskStep): StepOutcome {
        if (!AccessibilityController.isConnected()) {
            return StepOutcome.failure(FailureKind.PERMISSION_DENIED, "Enable OmniControl Accessibility in Android settings first")
        }
        val text = step.param("text")
        val snapshot = AccessibilityController.snapshot()
            ?: return StepOutcome.failure(FailureKind.NO_SCREEN_DATA)
        val fieldId = step.param("fieldId")
        val target = if (fieldId.isNotBlank()) snapshot.findById(fieldId) else snapshot.editableField()
        val secret = target?.password == true || step.paramBool("secret", false)
        if (secret) {
            return StepOutcome.failure(
                FailureKind.PERMISSION_DENIED,
                "OmniControl does not type into password fields"
            )
        }
        if (target == null) {
            return StepOutcome.failure(FailureKind.ELEMENT_NOT_FOUND, "No focused editable field was found")
        }
        val clear = step.paramBool("clear", false)
        val ok = if (target.clickable || target.editable) {
            AccessibilityController.typeIntoField(target.id, text, clear)
        } else false
        if (!ok) return StepOutcome.failure(FailureKind.TAP_FAILED, "The field refused the text")
        if (step.paramBool("submit", false)) AccessibilityController.pressKey("ENTER")
        return StepOutcome.success(
            "typed ${TextEngine.displayLength(text)} characters",
            screenChanged = true
        )
    }
}
