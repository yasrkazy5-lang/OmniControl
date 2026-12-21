package com.omnicontrol.i18n

import android.content.Context

/** The two languages the app ships with. */
enum class AppLanguage(val tag: String) {
    ENGLISH("en"),
    ARABIC("ar");

    /** Name shown in the settings picker, always in its own script. */
    val displayName: String
        get() = when (this) {
            ENGLISH -> "English"
            ARABIC -> "العربية"
        }

    val isRtl: Boolean
        get() = this == ARABIC

    companion object {
        fun fromTag(value: String?): AppLanguage =
            entries.firstOrNull { it.tag.equals(value, ignoreCase = true) } ?: ENGLISH
    }
}

/** Persists the owner's language choice across restarts. */
class LanguageSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("omni_language", Context.MODE_PRIVATE)

    var language: AppLanguage
        get() = AppLanguage.fromTag(prefs.getString(KEY_LANGUAGE, null))
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value.tag).apply()

    private companion object {
        const val KEY_LANGUAGE = "language"
    }
}

/**
 * Every user-visible string in the app, the bubble and the notifications.
 *
 * `Strings` is Android-free apart from nothing at all, so a JVM test reads each
 * getter by reflection and fails when an Arabic value is still English.
 */
class Strings(val language: AppLanguage = AppLanguage.ENGLISH) {
    private val ar = language == AppLanguage.ARABIC
    private fun pick(en: String, arabic: String): String = if (ar) arabic else en

    // ------------------------------------------------------------- navigation
    val appName get() = pick("Device control", "التحكم بالجهاز")
    val tabHome get() = pick("Home", "الرئيسية")
    val tabTasks get() = pick("Tasks", "المهام")
    val tabActivity get() = pick("Activity", "السجل")
    val tabDoctor get() = pick("Doctor", "الفحص")
    val tabSettings get() = pick("Settings", "الإعدادات")

    // --------------------------------------------------------------- dashboard
    val online get() = pick("Online", "متصل")
    val connecting get() = pick("Connecting", "جارٍ الاتصال")
    val offline get() = pick("Offline", "غير متصل")
    val readyForAi get() = pick("Ready for your AI", "جاهز للذكاء الاصطناعي")
    val relayConnecting get() = pick("Connecting to the relay", "جارٍ الاتصال بالوسيط")
    val relayOffline get() = pick("Relay is offline", "الوسيط غير متصل")
    val remoteOn get() = pick("Remote on", "التحكم مفعّل")
    val remoteOff get() = pick("Remote off", "التحكم متوقف")
    val accessibilityOn get() = pick("Accessibility on", "إمكانية الوصول مفعّلة")
    val accessibilityOff get() = pick("Accessibility off", "إمكانية الوصول متوقفة")
    val mcpBridge get() = pick("MCP bridge", "جسر MCP")
    val approvals get() = pick("Approvals", "الموافقات")
    val lastSync get() = pick("Last sync", "آخر مزامنة")
    val notYet get() = pick("Not yet", "لم يحدث بعد")
    val copyMcpUrl get() = pick("Copy MCP URL", "نسخ رابط MCP")
    val reconnect get() = pick("Reconnect", "إعادة الاتصال")
    val setupNeeded get() = pick("Setup needed", "إعداد مطلوب")
    val setupNeededBody get() = pick(
        "Screen control needs Android Accessibility. The bubble and drawing need display over other apps.",
        "التحكم بالشاشة يحتاج خدمة إمكانية الوصول في أندرويد. الفقاعة والرسم يحتاجان إذن العرض فوق التطبيقات."
    )
    val openAccessibilitySettings get() = pick("Open accessibility settings", "فتح إعدادات إمكانية الوصول")
    val grantOverlayPermission get() = pick("Grant overlay permission", "منح إذن العرض فوق التطبيقات")
    val aiBubble get() = pick("AI bubble", "فقاعة الذكاء")
    val running get() = pick("Running", "يعمل")
    val stopped get() = pick("Stopped", "متوقف")
    val screenDrawing get() = pick("Screen drawing", "الرسم على الشاشة")
    val drawing get() = pick("Drawing", "جارٍ الرسم")
    val open get() = pick("Open", "فتح")
    fun marksCount(count: Int): String =
        if (ar) "$count علامات" else if (count == 1) "1 mark" else "$count marks"
    val tasks get() = pick("Tasks", "المهام")
    fun activeCount(count: Int): String =
        if (ar) "$count نشطة" else "$count active"
    val idle get() = pick("Idle", "خامل")
    val capture get() = pick("Capture", "التقاط الشاشة")
    val active get() = pick("Active", "نشط")
    val off get() = pick("Off", "متوقف")
    val approvalSystem get() = pick("Approval system", "نظام الموافقات")
    val change get() = pick("CHANGE", "تغيير")
    val sensitiveAlways get() = pick(
        "Sensitive actions always stop for an approval in the bubble.",
        "الإجراءات الحساسة تتوقف دائمًا لطلب موافقة في الفقاعة."
    )
    val quickActions get() = pick("Quick actions", "إجراءات سريعة")
    val startCapture get() = pick("Start capture", "بدء الالتقاط")
    val stopCapture get() = pick("Stop capture", "إيقاف الالتقاط")
    val grantOverlay get() = pick("Grant overlay", "منح الإذن")
    val emergencyStop get() = pick("Emergency stop", "إيقاف طارئ")
    val bubbleStopAuto get() = pick("STOP AUTOMATIC", "إيقاف التلقائي")
    val bubbleAutoStopped get() = pick(
        "Automatic execution stopped. No further step will run.",
        "تم إيقاف التنفيذ التلقائي. لن تُنفَّذ أي خطوة تالية."
    )
    val enableRemote get() = pick("Enable remote control", "تفعيل التحكم عن بعد")
    val recentActivity get() = pick("Recent activity", "النشاط الأخير")
    val viewAll get() = pick("VIEW ALL", "عرض الكل")
    val noActivityYet get() = pick("No activity yet. Actions from the AI appear here.", "لا يوجد نشاط بعد. تظهر إجراءات الذكاء الاصطناعي هنا.")
    val connection get() = pick("Connection", "الاتصال")
    val smartRoutines get() = pick("Smart routines", "الروتين الذكي")

    // --------------------------------------------------------- approval reasons
    val modeAutomatic get() = pick("Automatic", "تلقائي")
    val modeEveryAction get() = pick("Approve every action", "موافقة على كل إجراء")
    val modeCustom get() = pick("Custom rules", "قواعد مخصصة")
    val modeNoApproval get() = pick("No approval", "عدم القبول")
    val modeNoApprovalBody get() = pick(
        "Every non-sensitive action runs at once. Sensitive actions still ask.",
        "كل إجراء غير حساس يُنفَّذ فورًا. الإجراءات الحساسة تطلب موافقة دائمًا."
    )
    val noApprovalWarningTitle get() = pick("Run actions with no approval?", "تنفيذ الإجراءات دون موافقة؟")
    val noApprovalWarningBody get() = pick(
        "Actions will run automatically and the approval window will not appear. A quick stop is in the floating bubble. Sending, deleting, purchasing, publishing and security changes still ask for your approval.",
        "ستُنفَّذ الإجراءات تلقائيًا ولن تظهر نافذة الموافقة. زر الإيقاف السريع موجود في الفقاعة العائمة. الإرسال والحذف والشراء والنشر وتغيير إعدادات الأمان تطلب موافقتك دائمًا."
    )
    val noApprovalConfirm get() = pick("Turn it on", "تفعيل الوضع")
    val noApprovalCancel get() = pick("Keep the current mode", "إبقاء الوضع الحالي")
    val autoExecutionTitle get() = pick("Automatic execution", "التنفيذ التلقائي")
    val autoExecutionActive get() = pick(
        "No-approval mode is on. Actions run without a prompt.",
        "وضع عدم القبول مفعّل. تُنفَّذ الإجراءات دون طلب موافقة."
    )
    val autoExecutionStopped get() = pick(
        "Automatic execution is stopped. Select the mode again to turn it back on.",
        "التنفيذ التلقائي متوقف. اختر الوضع مرة أخرى لإعادة تفعيله."
    )
    val stopAutomaticNow get() = pick("Stop automatic execution now", "إيقاف التنفيذ التلقائي الآن")
    val modeAutomaticBody get() = pick(
        "Routine actions run at once. Sensitive actions always ask.",
        "الإجراءات العادية تُنفَّذ فورًا. الإجراءات الحساسة تطلب موافقة دائمًا."
    )
    val modeEveryActionBody get() = pick(
        "Each action that changes the phone stops in the bubble.",
        "كل إجراء يغيّر الهاتف يتوقف في الفقاعة."
    )
    val modeCustomBody get() = pick(
        "You pick which classes of action run without an approval.",
        "أنت تحدد أنواع الإجراءات التي تُنفَّذ دون موافقة."
    )
    val autoRoutine get() = pick("Run routine actions automatically", "تنفيذ الإجراءات العادية تلقائيًا")
    val autoRoutineBody get() = pick(
        "Taps, typing, scrolling and navigation use the approval rules.",
        "اللمس والكتابة والتمرير والتنقل تخضع لقواعد الموافقات."
    )
    val autoConsequential get() = pick("Run consequential actions automatically", "تنفيذ الإجراءات المهمة تلقائيًا")
    val autoConsequentialBody get() = pick(
        "For example submitting text without a separate prompt. Sensitive actions still ask.",
        "مثل إرسال النص دون سؤال منفصل. الإجراءات الحساسة تطلب موافقة دائمًا."
    )
    val approvalSystemBody get() = pick(
        "Choose when the phone asks you before the AI acts. Sensitive actions always ask.",
        "اختر متى يسألك الهاتف قبل أن يعمل الذكاء الاصطناعي. الإجراءات الحساسة تسأل دائمًا."
    )
    val approvalLog get() = pick("Approval log", "سجل الموافقات")
    val approvalLogEmpty get() = pick("No approval request yet.", "لا يوجد أي طلب موافقة بعد.")
    val approvalLogNote get() = pick(
        "Each entry shows the action class, the reason and the mode that was active.",
        "كل سطر يوضح نوع الإجراء والسبب ووضع الموافقات الفعلي."
    )
    val reasonSensitive get() = pick("Sensitive action protection", "حماية الإجراءات الحساسة")
    val reasonEveryAction get() = pick("Approve every action mode", "وضع الموافقة على كل إجراء")
    val reasonConfirmConsequential get() = pick("Consequential confirmation is on", "تأكيد الإجراءات المهمة مفعّل")
    val reasonCustomRoutine get() = pick("Custom rule: routine actions ask", "قاعدة مخصصة: الإجراءات العادية تسأل")
    val reasonCustomConsequential get() = pick("Custom rule: consequential actions ask", "قاعدة مخصصة: الإجراءات المهمة تسأل")
    val reasonAutomatic get() = pick("Automatic mode allows it", "الوضع التلقائي يسمح به")
    val reasonNoApproval get() = pick("No-approval mode runs it", "وضع عدم القبول ينفّذه")
    val reasonNoApprovalStopped get() = pick("Automatic execution was stopped", "تم إيقاف التنفيذ التلقائي")
    val reasonReadOnly get() = pick("Read-only action", "إجراء قراءة فقط")
    val reasonEmergency get() = pick("Emergency stop", "إيقاف طارئ")
    val decisionApproved get() = pick("Approved", "تمت الموافقة")
    val decisionDenied get() = pick("Denied", "تم الرفض")
    val decisionAsk get() = pick("Waiting", "بالانتظار")
    val decisionAuto get() = pick("Ran with no approval", "نُفّذ دون موافقة")
    val decisionStopped get() = pick("Stopped", "تم الإيقاف")

    // ------------------------------------------------------------- risk labels
    val riskReadOnly get() = pick("Read-only", "قراءة فقط")
    val riskRoutine get() = pick("Routine", "عادي")
    val riskConsequential get() = pick("Consequential", "مهم")
    val riskSensitive get() = pick("Sensitive", "حساس")
    val riskEmergency get() = pick("Emergency", "طارئ")

    // ------------------------------------------------------------ pending auth
    val connectionRequests get() = pick("Connection requests", "طلبات الاتصال")
    fun wantsToConnect(client: String): String =
        if (ar) "$client يريد الاتصال" else "$client wants to connect"
    val matchCode get() = pick("Match this code with the browser page", "طابق هذا الرمز مع صفحة المتصفح")
    fun expiresIn(clock: String): String = if (ar) "ينتهي بعد $clock" else "Expires in $clock"
    val expired get() = pick("Expired. The server will close it.", "انتهت الصلاحية. سيغلقها الخادم.")
    val working get() = pick("Working", "جارٍ العمل")
    val approve get() = pick("Approve", "موافقة")
    val deny get() = pick("Deny", "رفض")

    // ---------------------------------------------------------------- connection
    val connectionSubtitle get() = pick("MCP relay and clients", "وسيط MCP والعملاء")
    val mcpEndpoint get() = pick("MCP endpoint", "نقطة اتصال MCP")
    val deviceIdentity get() = pick("Device identity", "هوية الجهاز")
    val mcpServerUrl get() = pick("MCP server URL", "رابط خادم MCP")
    val copyUrl get() = pick("Copy URL", "نسخ الرابط")
    val copyBearerToken get() = pick("Copy Bearer Token", "نسخ رمز Bearer")
    val copyName get() = pick("Copy name", "نسخ الاسم")
    val bearerTokenTitle get() = pick("Bearer token", "رمز Bearer")
    val bearerTokenBody get() = pick(
        "Optional extra access method for clients that support an Authorization header. The MCP URL and OAuth approval stay the same.",
        "طريقة وصول إضافية اختيارية للعملاء الذين يدعمون ترويسة Authorization. يبقى رابط MCP وموافقة OAuth كما هما."
    )
    val bearerTokenNone get() = pick(
        "No token yet. Copy Bearer Token creates one.",
        "لا يوجد رمز بعد. نسخ رمز Bearer ينشئ واحدًا."
    )
    fun bearerTokenActive(preview: String): String =
        if (ar) "رمز نشط ينتهي بـ $preview" else "Active token ending in $preview"
    fun bearerTokenExpiry(time: String): String = if (ar) "ينتهي: $time" else "Expires: $time"
    val reissueBearerToken get() = pick("New token", "رمز جديد")
    val revokeBearerToken get() = pick("Revoke token", "إلغاء الرمز")
    val bearerTokenNote get() = pick(
        "The full token is never shown or logged. Send it only to this device's HTTPS MCP URL.",
        "لا يُعرض الرمز كاملًا ولا يُسجَّل. أرسله فقط إلى رابط MCP الآمن لهذا الجهاز."
    )
    val copiedBearerToken get() = pick("Bearer Token copied", "تم نسخ رمز Bearer")
    val bearerTokenFailed get() = pick("Cannot issue the bearer token", "تعذر إصدار رمز Bearer")
    val bearerTokenReissued get() = pick(
        "New bearer token created. The old token is now invalid.",
        "تم إنشاء رمز Bearer جديد. الرمز القديم أصبح غير صالح."
    )
    val bearerTokenRevoked get() = pick("Bearer token revoked", "تم إلغاء رمز Bearer")
    val connectorSteps get() = pick(
        "1. Add the URL in ChatGPT as a connector.\n2. Approve the request in OmniControl.\n3. No token to copy.",
        "١. أضف الرابط في ChatGPT كموصل.\n٢. وافق على الطلب في OmniControl.\n٣. لا يوجد رمز تنسخه."
    )
    val relayHealth get() = pick("Relay health", "حالة الوسيط")
    val transport get() = pick("Transport", "النقل")
    val connected get() = pick("Connected", "متصل")
    val deviceRegistered get() = pick("Device registered", "الجهاز مسجل")
    val yes get() = pick("Yes", "نعم")
    val no get() = pick("No", "لا")
    val backend get() = pick("Backend", "الخادم")
    val unreachable get() = pick("Unreachable", "غير متاح")
    val checking get() = pick("Checking", "جارٍ الفحص")
    val androidKeystore get() = pick("Android Keystore", "مخزن مفاتيح أندرويد")
    val reconnectRelay get() = pick("Reconnect relay", "إعادة اتصال الوسيط")
    val connectedClients get() = pick("Connected clients", "العملاء المتصلون")
    val noClients get() = pick("No AI client is connected to this device.", "لا يوجد عميل ذكاء اصطناعي متصل بهذا الجهاز.")
    val disconnectAll get() = pick("Disconnect all clients", "فصل كل العملاء")
    val disconnectNote get() = pick(
        "Disconnecting revokes access and refresh tokens immediately.",
        "الفصل يلغي رموز الوصول والتحديث فورًا."
    )
    val connectionHistory get() = pick("Connection history", "سجل الاتصالات")
    val noConnectionEvents get() = pick("No connection events yet.", "لا توجد أحداث اتصال بعد.")
    fun scopes(value: String): String = if (ar) "الصلاحيات: $value" else "Scopes: $value"
    fun accessTokens(access: Int, refresh: Int): String =
        if (ar) "رموز الوصول: $access. جلسات التحديث: $refresh."
        else "Access tokens: $access. Refresh: $refresh."
    fun connectedAt(time: String): String = if (ar) "متصل: $time" else "Connected: $time"
    val disconnect get() = pick("Disconnect", "فصل")

    // --------------------------------------------------------------------- tasks
    val tasksSubtitle get() = pick("Long running actions", "إجراءات طويلة")
    fun runningCount(count: Int): String = if (ar) "$count قيد التنفيذ" else "$count running"
    val completed get() = pick("Completed", "مكتملة")
    val failed get() = pick("Failed", "فاشلة")
    val tasksRoutinesBody get() = pick(
        "Save a task as a reusable sequence, review it, then run it again.",
        "احفظ المهمة كتسلسل قابل لإعادة الاستخدام، راجعها، ثم شغّلها مرة أخرى."
    )
    val openRoutines get() = pick("Open routines", "فتح الروتين")
    val taskHistory get() = pick("Task history", "سجل المهام")
    val noTasks get() = pick("No tasks yet. The AI can start one, or you can run a routine.", "لا توجد مهام بعد. يمكن للذكاء الاصطناعي بدء مهمة، أو تشغيل روتين.")
    val untitledTask get() = pick("Untitled task", "مهمة بلا عنوان")
    fun stepsProgress(done: Int, total: Int, whenText: String): String =
        if (ar) "$done/$total خطوات. $whenText." else "$done/$total steps. $whenText."
    val noMessageYet get() = pick("No message yet.", "لا توجد رسالة بعد.")
    val resume get() = pick("Resume", "استئناف")
    val taskResumed get() = pick("Task resumed", "تم استئناف المهمة")
    val cancel get() = pick("Cancel", "إلغاء")
    val taskCancelled get() = pick("Task cancelled", "تم إلغاء المهمة")

    // ------------------------------------------------------------------ activity
    val activitySubtitle get() = pick("Privacy safe operation history", "سجل عمليات آمن للخصوصية")
    val clear get() = pick("CLEAR", "مسح")
    val filterAll get() = pick("All", "الكل")
    val filterSuccess get() = pick("Success", "ناجح")
    val filterFailed get() = pick("Failed", "فاشل")
    val filterCancelled get() = pick("Cancelled", "ملغى")
    fun entriesCount(count: Int): String = if (ar) "$count سطرًا" else "$count entries"
    val noEntries get() = pick("No entries for this filter. Actions appear here with their result.", "لا توجد سطور لهذا الفلتر. تظهر الإجراءات هنا مع نتيجتها.")
    val activityPrivacy get() = pick(
        "Typed text, passwords and message contents are never written to this log. The newest 500 entries are kept.",
        "النص المكتوب وكلمات المرور ومحتوى الرسائل لا تُكتب في هذا السجل أبدًا. يُحتفظ بأحدث ٥٠٠ سطر."
    )
    val clearLogTitle get() = pick("Clear the activity log?", "مسح سجل النشاط؟")
    val clearLogBody get() = pick(
        "This removes the local operation history. It does not change a task or a setting.",
        "هذا يحذف سجل العمليات المحلي. لا يغيّر أي مهمة أو إعداد."
    )
    val keep get() = pick("KEEP", "إبقاء")
    val activityCleared get() = pick("Activity history cleared", "تم مسح سجل النشاط")
    val outcomeSuccess get() = pick("Success", "نجاح")
    val outcomeFailure get() = pick("Failure", "فشل")
    val outcomeCancelled get() = pick("Cancelled", "إلغاء")
    val outcomeIncomplete get() = pick("Incomplete", "غير مكتمل")

    // -------------------------------------------------------------------- doctor
    val doctorTitle get() = pick("Performance doctor", "فحص الأداء")
    val doctorSubtitle get() = pick("Measured on this phone", "مقاس على هذا الهاتف")
    val measurementsCleared get() = pick("Measurements cleared", "تم مسح القياسات")
    val samples get() = pick("Samples", "القياسات")
    val slow get() = pick("Slow", "بطيء")
    val failing get() = pick("Failing", "فاشل")
    val operations get() = pick("Operations", "العمليات")
    val noMeasurements get() = pick("No measurements yet. Run a tool from the AI client.", "لا توجد قياسات بعد. شغّل أداة من عميل الذكاء الاصطناعي.")
    val recommendations get() = pick("Recommendations", "التوصيات")
    val notMeasured get() = pick("What is not measured", "ما لا يُقاس")
    val notMeasuredBody get() = pick(
        "Relay and network latency are not visible on the phone. Only local request handling is measured, " +
            "from the loopback endpoint to the reply. Durations are real samples, not estimates.",
        "زمن الوسيط والشبكة غير مرئي على الهاتف. يُقاس فقط معالجة الطلب محليًا من نقطة الاتصال المحلية حتى الرد. " +
            "المدد قياسات حقيقية وليست تقديرات."
    )
    fun callsCount(count: Int): String = if (ar) "$count استدعاء" else "$count calls"
    fun statsLine(p50: Long, p95: Long, max: Long, failures: Int): String =
        if (ar) "المتوسط $p50 مللي. ٩٥٪ $p95 مللي. الأقصى $max مللي. فشل $failures."
        else "p50 $p50 ms. p95 $p95 ms. max $max ms. $failures failed."

    // ------------------------------------------------------------------ settings
    val settingsSubtitle get() = pick("Approvals, safety and permissions", "الموافقات والأمان والأذونات")
    val safety get() = pick("Safety", "الأمان")
    val trustedMode get() = pick("Trusted execution mode", "وضع التنفيذ الموثوق")
    val trustedModeBody get() = pick(
        "Removes repeated approvals for non-sensitive actions. Off by default.",
        "يزيل تكرار الموافقات للإجراءات غير الحساسة. متوقف افتراضيًا."
    )
    val confirmConsequential get() = pick("Confirm consequential actions", "تأكيد الإجراءات المهمة")
    val confirmConsequentialBody get() = pick(
        "Ask before an action with a lasting effect. Ignored while trusted mode is on.",
        "اسأل قبل إجراء ذي أثر دائم. يُتجاهل عندما يكون وضع التنفيذ الموثوق مفعّلًا."
    )
    val autoRecovery get() = pick("Resume interrupted tasks", "استئناف المهام المتوقفة")
    val autoRecoveryBody get() = pick(
        "After a restart, resume only safe tasks, at most 3 times, never with a sensitive remaining step.",
        "بعد إعادة التشغيل، استأنف المهام الآمنة فقط، ٣ مرات كحد أقصى، وليس مع خطوة حساسة متبقية."
    )
    val sensitiveNote get() = pick(
        "Sending, deleting, publishing and purchasing always need an explicit approval on the phone.",
        "الإرسال والحذف والنشر والشراء تحتاج دائمًا موافقة صريحة على الهاتف."
    )
    val bubbleAndDrawing get() = pick("Bubble and drawing", "الفقاعة والرسم")
    val overlayPermission get() = pick("Overlay permission", "إذن العرض فوق التطبيقات")
    val granted get() = pick("Granted", "ممنوح")
    val notGranted get() = pick("Not granted", "غير ممنوح")
    val closed get() = pick("Closed", "مغلق")
    val startBubble get() = pick("Start AI bubble", "تشغيل فقاعة الذكاء")
    val openDrawing get() = pick("Open screen drawing", "فتح الرسم على الشاشة")
    val drawingNote get() = pick(
        "Drawing marks the screen; it never taps the app. The AI reads the marks and their target element.",
        "الرسم يعلّم على الشاشة ولا يلمس التطبيق. الذكاء الاصطناعي يقرأ العلامات والعنصر المستهدف."
    )
    val deviceAccess get() = pick("Device access", "وصول الجهاز")
    val accessibility get() = pick("Accessibility", "إمكانية الوصول")
    val enabled get() = pick("Enabled", "مفعّل")
    val notEnabled get() = pick("Not enabled", "غير مفعّل")
    val screenCapture get() = pick("Screen capture", "التقاط الشاشة")
    val remoteControl get() = pick("Remote control", "التحكم عن بعد")
    val accessibilitySettings get() = pick("Accessibility settings", "إعدادات إمكانية الوصول")
    val stopScreenCapture get() = pick("Stop screen capture", "إيقاف التقاط الشاشة")
    val enableScreenCapture get() = pick("Enable screen capture", "تفعيل التقاط الشاشة")
    val about get() = pick("About", "حول")
    val appVersion get() = pick("App version", "إصدار التطبيق")
    val versionCode get() = pick("Version code", "رقم الإصدار")
    val mcpServer get() = pick("MCP server", "خادم MCP")
    val versionSecurityDetails get() = pick("Version and security details", "تفاصيل الإصدار والأمان")
    val languageTitle get() = pick("Language", "اللغة")
    val languageBody get() = pick(
        "The whole app, the bubble and the messages follow this choice. It stays after a restart.",
        "كل التطبيق والفقاعة والرسائل تتبع هذا الاختيار. يبقى بعد إعادة التشغيل."
    )

    // --------------------------------------------------------------------- about
    val aboutSubtitle get() = pick("Version and security", "الإصدار والأمان")
    val version get() = pick("Version", "الإصدار")
    val app get() = pick("App", "التطبيق")
    val mcpServerVersion get() = pick("MCP server version", "إصدار خادم MCP")
    val modernProtocol get() = pick("Modern protocol", "البروتوكول الحديث")
    val securityModel get() = pick("Security model", "نموذج الأمان")
    val securityModelBody get() = pick(
        "Each device has a unique identity and a random credential encrypted with Android Keystore.\n" +
            "OAuth 2.1 Authorization Code with PKCE, short-lived access tokens and rotating refresh tokens.\n" +
            "Only the phone owner can approve a connection request.\n" +
            "Sensitive actions need explicit on-phone approval.\n" +
            "The local MCP bridge listens on 127.0.0.1 only.\n" +
            "Typed text, passwords and message contents are never stored in the activity log.",
        "لكل جهاز هوية فريدة وسر عشوائي مشفّر بمخزن مفاتيح أندرويد.\n" +
            "بروتوكول OAuth 2.1 مع PKCE ورموز وصول قصيرة العمر ورموز تحديث متغيرة.\n" +
            "مالك الهاتف وحده يوافق على طلبات الاتصال.\n" +
            "الإجراءات الحساسة تحتاج موافقة صريحة على الهاتف.\n" +
            "جسر MCP المحلي يستمع على 127.0.0.1 فقط.\n" +
            "النص المكتوب وكلمات المرور ومحتوى الرسائل لا تُخزن في سجل النشاط."
    )
    val limits get() = pick("Limits", "الحدود")
    val limitsBody get() = pick(
        "OCR supports Latin script only.\n" +
            "Streaming is change-driven frame polling, not continuous video.\n" +
            "Capture dimensions are fixed when the session starts.\n" +
            "Drawing understands circles, boxes, arrows and selection points against accessibility elements.",
        "التعرف الضوئي يدعم الحروف اللاتينية فقط.\n" +
            "البث يعتمد على سحب الإطارات عند التغيير وليس فيديو متصلًا.\n" +
            "أبعاد الالتقاط تُثبَّت عند بدء الجلسة.\n" +
            "الرسم يفهم الدوائر والصناديق والأسهم ونقاط التحديد مقابل عناصر إمكانية الوصول."
    )

    // ------------------------------------------------------------------ routines
    val routinesTitle get() = pick("Smart routines", "الروتين الذكي")
    val routinesSubtitle get() = pick("Reusable automation", "أتمتة قابلة لإعادة الاستخدام")
    val savedRoutines get() = pick("Saved routines", "الروتين المحفوظ")
    val noRoutines get() = pick("No routines yet. Save a recent task below, then review and run it.", "لا يوجد روتين بعد. احفظ مهمة حديثة أدناه ثم راجعها وشغّلها.")
    val sensitive get() = pick("Sensitive", "حساس")
    fun routineSteps(count: Int, kinds: String): String =
        if (ar) "$count خطوات. $kinds." else "$count steps. $kinds."
    val thenWord get() = pick(" then ", " ثم ")
    val reviewAndRun get() = pick("Review and run", "مراجعة وتشغيل")
    val steps get() = pick("Steps", "الخطوات")
    val rename get() = pick("Rename", "إعادة تسمية")
    val deleteRoutine get() = pick("Delete routine", "حذف الروتين")
    val routineDeleted get() = pick("Routine deleted", "تم حذف الروتين")
    val saveRecentTask get() = pick("Save a recent task", "حفظ مهمة حديثة")
    val noRecentTask get() = pick("No completed or saved task to copy yet.", "لا توجد مهمة مكتملة أو محفوظة لنسخها بعد.")
    val save get() = pick("Save", "حفظ")
    val savedRoutine get() = pick("Saved routine", "روتين محفوظ")
    val routineSaved get() = pick("Routine saved", "تم حفظ الروتين")
    val routineCannotSave get() = pick("This task cannot be saved as a routine", "لا يمكن حفظ هذه المهمة كروتين")
    val routineValidated get() = pick(
        "A routine is validated before every run. Use Steps to add, edit, reorder or delete steps.",
        "يُتحقق من الروتين قبل كل تشغيل. استخدم الخطوات لإضافة أو تعديل أو ترتيب أو حذف الخطوات."
    )
    val renameRoutine get() = pick("Rename routine", "إعادة تسمية الروتين")
    val name get() = pick("Name", "الاسم")
    val cancelUpper get() = pick("CANCEL", "إلغاء")
    val couldNotSaveRoutine get() = pick("Could not save the routine", "تعذر حفظ الروتين")
    fun reviewTitle(title: String): String = if (ar) "مراجعة: $title" else "Review: $title"
    fun plannedSteps(count: Int): String = if (ar) "$count خطوة مخططة" else "$count planned steps"
    fun targetApps(value: String): String = if (ar) "التطبيقات المستهدفة: $value" else "Target apps: $value"
    val sensitiveStepNote get() = pick(
        "This routine contains a sensitive step. The phone asks for approval when the task starts.",
        "هذا الروتين يحتوي خطوة حساسة. يسأل الهاتف عن الموافقة عند بدء المهمة."
    )
    val approveAndRun get() = pick("APPROVE AND RUN", "موافقة وتشغيل")
    val editRoutine get() = pick("Edit routine", "تعديل الروتين")
    val editRoutineSubtitle get() = pick("Step level editing", "تحرير على مستوى الخطوة")
    val routine get() = pick("Routine", "الروتين")
    val routineName get() = pick("Routine name", "اسم الروتين")
    fun stepsOf(count: Int, max: Int): String =
        if (ar) "$count من $max خطوة" else "$count of $max steps"
    val noSteps get() = pick("This routine has no steps. Add the first step below.", "لا توجد خطوات. أضف الخطوة الأولى أدناه.")
    val up get() = pick("UP", "أعلى")
    val down get() = pick("DOWN", "أسفل")
    val edit get() = pick("EDIT", "تعديل")
    val delete get() = pick("DELETE", "حذف")
    val addStep get() = pick("Add step", "إضافة خطوة")
    val checkBeforeSave get() = pick("Check before saving", "تحقق قبل الحفظ")
    val saveChanges get() = pick("Save changes", "حفظ التغييرات")
    val invalidStepNote get() = pick(
        "An invalid step blocks the save and the run. A routine with a sensitive step asks for approval on the phone when it starts.",
        "الخطوة غير الصحيحة تمنع الحفظ والتشغيل. الروتين الذي يحتوي خطوة حساسة يطلب موافقة على الهاتف عند بدئه."
    )
    fun editStep(id: String): String = if (ar) "تعديل الخطوة $id" else "Edit step $id"
    val packageNameLabel get() = pick("Package name (com.example.app)", "اسم الحزمة (com.example.app)")
    val xLabel get() = pick("x (0..1)", "س (0..1)")
    val yLabel get() = pick("y (0..1)", "ص (0..1)")
    val labelOnScreen get() = pick("Label on screen", "النص على الشاشة")
    val elementIdOptional get() = pick("Element id (optional)", "معرّف العنصر (اختياري)")
    val directionLabel get() = pick("Direction (UP, DOWN, LEFT, RIGHT)", "الاتجاه (UP, DOWN, LEFT, RIGHT)")
    val textToType get() = pick("Text to type", "النص الذي سيُكتب")
    val keyLabel get() = pick("Key (ENTER, BACK, HOME...)", "المفتاح (ENTER, BACK, HOME...)")
    val waitMsLabel get() = pick("Wait time in ms", "مدة الانتظار بالمللي ثانية")
    val textToWaitFor get() = pick("Text to wait for", "النص المنتظر")
    val sensitiveAction get() = pick("Sensitive action", "إجراء حساس")
    val pressEnter get() = pick("Press Enter after typing", "اضغط Enter بعد الكتابة")
    val clearFieldFirst get() = pick("Clear the field first", "امسح الحقل أولًا")
    val saveStep get() = pick("SAVE STEP", "حفظ الخطوة")
    val saveUpper get() = pick("SAVE", "حفظ")

    // ---------------------------------------------------------------- bubble
    val bubbleReady get() = pick("Ready", "جاهز")
    val bubbleWaiting get() = pick("Waiting for an AI client", "بانتظار عميل الذكاء الاصطناعي")
    val bubbleWorking get() = pick("Working on the task", "جارٍ تنفيذ المهمة")
    val bubbleDone get() = pick("Task finished", "انتهت المهمة")
    val bubbleError get() = pick("Task failed", "فشلت المهمة")
    val bubbleWaitingApproval get() = pick("Approval needed before the AI continues", "موافقة مطلوبة قبل أن يكمل الذكاء الاصطناعي")
    val bubbleDenied get() = pick("The action was not performed", "لم يُنفَّذ الإجراء")
    val bubbleApproved get() = pick("Executing the approved action", "جارٍ تنفيذ الإجراء الموافق عليه")
    val bubbleExpired get() = pick("The approval request expired", "انتهت مدة طلب الموافقة")
    val bubbleDrawingHint get() = pick("Draw on the screen, then tap DONE", "ارسم على الشاشة ثم اضغط تم")
    val bubbleStopped get() = pick("All tasks cancelled. Remote control is off.", "أُلغيت كل المهام. التحكم عن بعد متوقف.")
    val bubbleRelayOnline get() = pick("Relay online", "الوسيط متصل")
    val bubbleRelayOffline get() = pick("Relay offline", "الوسيط غير متصل")
    fun stepOf(step: Int, total: Int): String =
        if (ar) "الخطوة $step من $total" else "Step $step of $total"
    val bubbleStateReady get() = pick("READY", "جاهز")
    val bubbleStateWorking get() = pick("WORKING", "يعمل")
    val bubbleStateDone get() = pick("DONE", "تم")
    val bubbleStateError get() = pick("ERROR", "خطأ")
    val bubbleStateWaiting get() = pick("WAITING", "بالانتظار")
    val bubbleStateApproved get() = pick("APPROVED", "تمت الموافقة")
    val bubbleStateDenied get() = pick("DENIED", "مرفوض")
    val bubbleStateExpired get() = pick("EXPIRED", "منتهي")
    val bubbleStateDrawing get() = pick("DRAWING", "رسم")
    val bubbleStateStopped get() = pick("STOPPED", "متوقف")
    val bubbleApprovalTitle get() = pick("CONFIRM SENSITIVE ACTION", "تأكيد إجراء حساس")
    val bubbleApprove get() = pick("APPROVE", "موافقة")
    val bubbleDeny get() = pick("DENY", "رفض")
    val bubbleClose get() = pick("CLOSE", "إغلاق")
    val bubbleDraw get() = pick("DRAW", "رسم")
    val bubbleOpenApp get() = pick("OPEN APP", "فتح التطبيق")
    val bubbleStopAll get() = pick("STOP ALL TASKS", "إيقاف كل المهام")
    val bubbleDescription get() = pick("OmniControl bubble", "فقاعة OmniControl")
    val bubbleNotificationTitle get() = pick("OmniControl bubble", "فقاعة OmniControl")
    val bubbleNotificationBody get() = pick("Status, task progress and approvals", "الحالة وتقدم المهام والموافقات")
    val drawingNotificationTitle get() = pick("Screen drawing", "الرسم على الشاشة")
    val drawingNotificationBody get() = pick("Draw over the screen, then tap DONE", "ارسم على الشاشة ثم اضغط تم")
    val drawPen get() = pick("PEN", "قلم")
    val drawCircle get() = pick("CIRCLE", "دائرة")
    val drawRect get() = pick("RECT", "مستطيل")
    val drawArrow get() = pick("ARROW", "سهم")
    val drawSelect get() = pick("SELECT", "تحديد")
    val drawSize get() = pick("SIZE", "الحجم")
    val drawUndo get() = pick("UNDO", "تراجع")
    val drawRedo get() = pick("REDO", "إعادة")
    val drawClear get() = pick("CLEAR", "مسح")
    val drawDone get() = pick("DONE", "تم")

    fun drawingTool(name: String): String = when (name.uppercase()) {
        "PEN" -> drawPen
        "CIRCLE" -> drawCircle
        "RECT" -> drawRect
        "ARROW" -> drawArrow
        "SELECT" -> drawSelect
        else -> name
    }

    // ----------------------------------------------------- task state and errors
    val statusRunning get() = pick("Running", "قيد التنفيذ")
    val statusPending get() = pick("Pending", "بالانتظار")
    val statusCompleted get() = pick("Completed", "مكتملة")
    val statusFailed get() = pick("Failed", "فاشلة")
    val statusCancelled get() = pick("Cancelled", "ملغاة")
    val failureNone get() = pick("No failure", "لا خطأ")
    val failureElementNotFound get() = pick("Element not found", "العنصر غير موجود")
    val failureTapFailed get() = pick("Tap failed", "فشل اللمس")
    val failureTimeout get() = pick("Timeout", "انتهت المدة")
    val failureScreenUnchanged get() = pick("Screen did not change", "الشاشة لم تتغير")
    val failureAppLeft get() = pick("App left the foreground", "التطبيق خرج من المقدمة")
    val failurePermissionDenied get() = pick("Permission denied", "الإذن مرفوض")
    val failureNoScreenData get() = pick("No screen data", "لا توجد بيانات شاشة")
    val failureCancelled get() = pick("Cancelled", "ملغاة")
    val failureUnknown get() = pick("Unknown error", "خطأ غير معروف")

    // ------------------------------------------------------------ main activity
    val consentDenied get() = pick("Screen capture was not granted", "لم يُمنح التقاط الشاشة")
    val secureKeyReady get() = pick("Secure key ready", "المفتاح الآمن جاهز")
    val keystoreUnavailable get() = pick("Keystore unavailable", "مخزن المفاتيح غير متاح")
    val mcpRunningLocal get() = pick("Running (local bridge)", "يعمل (جسر محلي)")
    val starting get() = pick("Starting…", "جارٍ البدء…")
    val captureNotRunning get() = pick("Not running", "لا يعمل")
    val waitingConsent get() = pick("Waiting for consent…", "بانتظار الموافقة…")
    val bubbleStarted get() = pick("Floating AI bubble started", "تم تشغيل فقاعة الذكاء العائمة")
    val drawingOpened get() = pick("Drawing is open. Tap DONE to close it.", "الرسم مفتوح. اضغط تم لإغلاقه.")
    val finishCapturePrompt get() = pick("Finish the screen-capture prompt first", "أنهِ نافذة التقاط الشاشة أولًا")
    val startCaptureFailed get() = pick("Cannot open capture consent", "تعذر فتح نافذة الموافقة على الالتقاط")
    val startCaptureError get() = pick("Cannot start capture", "تعذر بدء الالتقاط")
    val waitingCurrentTask get() = pick("Wait for the current task to finish", "انتظر انتهاء المهمة الحالية")
    val routineStarted get() = pick("Routine started", "بدأ الروتين")
    val planChanged get() = pick("The plan changed. Review it again.", "تغيرت الخطة. راجعها مرة أخرى.")
    fun labelCopied(label: String): String = if (ar) "تم نسخ $label" else "$label copied"
    val mcpNameLabel get() = pick("MCP name", "اسم MCP")
    val copiedMcpUrl get() = pick("MCP URL", "رابط MCP")
    val languageSaved get() = pick("Language changed", "تم تغيير اللغة")
    val modeChanged get() = pick("Approval mode changed", "تم تغيير وضع الموافقات")

    // --------------------------------------------------------------- formatting
    val relativeNow get() = pick("just now", "الآن")
    fun relativeSeconds(value: Long): String = if (ar) "قبل $value ث" else "${value}s ago"
    fun relativeMinutes(value: Long): String = if (ar) "قبل $value د" else "${value}m ago"
    fun relativeHours(value: Long): String = if (ar) "قبل $value س" else "${value}h ago"
    fun relativeDays(value: Long): String = if (ar) "قبل $value ي" else "${value}d ago"

    /** Localized wording of one action kind for approval prompts. */
    fun action(kind: String, submit: Boolean = false, sensitive: Boolean = false): String = when (kind) {
        "tap", "tap_element" -> if (sensitive) {
            pick("Tap a sensitive control", "لمس عنصر حساس")
        } else {
            pick("Tap an element on the screen", "لمس عنصر على الشاشة")
        }
        "long_press" -> pick("Long press on the screen", "ضغط مطول على الشاشة")
        "double_tap" -> pick("Double tap on the screen", "لمس مزدوج على الشاشة")
        "swipe" -> pick("Swipe on the screen", "سحب على الشاشة")
        "scroll" -> pick("Scroll the screen", "تمرير الشاشة")
        "type_text" -> if (submit) {
            pick("Type text and send it", "كتابة نص وإرساله")
        } else {
            pick("Type text into a field", "كتابة نص في حقل")
        }
        "press_key" -> pick("Press a key", "ضغط مفتاح")
        "back", "home", "recents", "notifications" -> pick("Navigate on the phone", "التنقل على الهاتف")
        "launch_app" -> pick("Open an app", "فتح تطبيق")
        "screenshot", "ocr", "snapshot", "understand_screen" -> pick("Read the screen", "قراءة الشاشة")
        "wait", "wait_change", "wait_element", "verify_element", "verify_text" ->
            pick("Wait for the screen", "انتظار الشاشة")
        else -> pick("Run a step", "تنفيذ خطوة")
    }

    fun stepPrompt(kind: String, submit: Boolean = false, sensitive: Boolean = false): String =
        pick("Next step: ", "الخطوة التالية: ") + action(kind, submit, sensitive)

    fun planPrompt(total: Int, title: String, sensitiveCount: Int): String = buildString {
        if (ar) {
            append("الذكاء الاصطناعي يريد بدء مهمة من ").append(total).append(" خطوة: ")
            append(title.take(60)).append(". ")
            if (sensitiveCount > 0) append("تتضمن ").append(sensitiveCount).append(" خطوة حساسة. ")
            append("راجع الخطة ثم وافق.")
        } else {
            append("The AI wants to start a ").append(total).append("-step task: ")
            append(title.take(60)).append(". ")
            if (sensitiveCount > 0) append("It includes ").append(sensitiveCount).append(" sensitive steps. ")
            append("Review the plan, then approve.")
        }
    }

    fun status(value: String): String = when (value.uppercase()) {
        "RUNNING" -> statusRunning
        "PENDING" -> statusPending
        "COMPLETED" -> statusCompleted
        "FAILED" -> statusFailed
        "CANCELLED" -> statusCancelled
        else -> value
    }

    fun failure(value: String): String = when (value.uppercase()) {
        "NONE", "" -> failureNone
        "ELEMENT_NOT_FOUND" -> failureElementNotFound
        "TAP_FAILED" -> failureTapFailed
        "TIMEOUT" -> failureTimeout
        "SCREEN_UNCHANGED" -> failureScreenUnchanged
        "APP_LEFT_FOREGROUND" -> failureAppLeft
        "PERMISSION_DENIED" -> failurePermissionDenied
        "NO_SCREEN_DATA" -> failureNoScreenData
        "CANCELLED" -> failureCancelled
        else -> failureUnknown
    }

    fun outcome(value: String): String = when (value.uppercase()) {
        "SUCCESS" -> outcomeSuccess
        "FAILURE" -> outcomeFailure
        "CANCELLED" -> outcomeCancelled
        "INCOMPLETE" -> outcomeIncomplete
        else -> value
    }

    fun risk(value: String): String = when (value.uppercase()) {
        "READ_ONLY" -> riskReadOnly
        "ROUTINE" -> riskRoutine
        "CONSEQUENTIAL" -> riskConsequential
        "SENSITIVE" -> riskSensitive
        "EMERGENCY" -> riskEmergency
        else -> value
    }
}
