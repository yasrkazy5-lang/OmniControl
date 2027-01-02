# تقرير ترقية OmniControl إلى محرك تحكم وأتمتة متقدم

التاريخ: 2026-12-19
الفرع: `feature/oauth21-cloudflare`
النسخة: 0.3.0 (versionCode 3)

> **ملاحظة صدق مهمة:** كل ما يعتمد على جهاز Android حقيقي (Accessibility، اللمس، MediaProjection، OCR، بث الشاشة) **لم يُختبر على هاتف أو محاكي**، لأن البيئة لا تحتوي أجهزة ولا حساب ChatGPT. الكود مكتوب فعليًا ويُبنى بنجاح، ومنطقه الأساسي مغطى باختبارات JVM، لكن اختبار الشاشات الاثنتي عشرة المطلوب لم يُنفَّذ. لا تُعتبر أي ميزة جهاز "مختبرة" قبل تجربتها على هاتف.

---

## 1. ملخص ما نُفّذ فعليًا

| المجال | التنفيذ | الملفات |
|---|---|---|
| قراءة الشاشة المتقدمة | لقطة بنيوية لكل عنصر: id، نص، وصف، class، package، إحداثيات دقيقة، مركز، clickable/editable/password/focused/scrollable/enabled، نافذة. كشف النوافذ الحوارية (popups) وقائمة النوافذ النشطة، مصفوفة إبهام مستقرة، JSON وfromJson. | `engine/ScreenModel.kt`, `accessibility/OmniAccessibilityService.kt` |
| OCR | ML Kit Text Recognition (نموذج Latin مضمّن) على لقطة MediaProjection، مع إرجاع الأسطر وإحداثياتها. | `capture/OcrProcessor.kt` |
| اللمس والإيماءات | tap، tap على عنصر Accessibility عبر `ACTION_CLICK` ثم مركز العنصر كبديل، long press، double tap، swipe، scroll بالاتجاهات الأربعة، Back/Home/Recents/Notifications. جميع الإيماءات تُرسل بـ GestureDescription مع مهل زمنية. | `OmniAccessibilityService.kt`, `AccessibilityController.kt`, `engine/Gestures.kt` |
| محرك الكيبورد | كتابة عبر `ACTION_SET_TEXT` ثم لصق Clipboard كبديل للحقول التي ترفض SET_TEXT. ENTER (IME action)، BACKSPACE/DELETE، TAB (focusSearch)، ESCAPE (Back)، SPACE. تقسيم النص إلى أجزاء لا تقطع surrogate pairs. رفض الكتابة في حقول كلمات المرور، وإخفاء نص أي حقل كلمة مرور من لقطات الشاشة. | `engine/TextEngine.kt`, `OmniAccessibilityService.kt` |
| بث الشاشة | MediaProjection + VirtualDisplay + ImageReader، مع خدمة أمامية بنوع `mediaProjection`. البث **قائم على التغير**: مهمة التقاط بمعدل 0.2–2 إطار/ثانية، يزداد `seq` فقط عند تغيّر الصورة. العميل يسحب الإطارات عبر `omnicontrol_stream_frame`. | `capture/ScreenCaptureService.kt`, `ScreenCaptureState` |
| اللقطات | التقاط عند الطلب بجودة ومقياس محددين، حفظ في `filesDir/screenshots` مع ملف JSON جانبي (الوقت، الحجم، الأبعاد، SHA-256، taskId، stepId)، تقليم تلقائي إلى 80 ملفًا، إرجاع الصورة كـ MCP `image/jpeg` مع البيانات الوصفية. | `capture/ScreenshotStore.kt`, `mcp/McpServerService.kt` |
| محرك المهام الطويلة | تقسيم المهمة إلى خطوات، تنفيذ مرتب، تحقق من كل خطوة (expectElement/expectText/expectChange)، إعادة محاولة محدودة، توقف نهائي عند الفشل، حفظ الحالة بعد كل انتقال في `filesDir/tasks/state.json`، استكمال من الخطوة التالية عبر `omnicontrol_task_resume`، إلغاء فوري، نسبة تقدم، خيط خلفي واحد لمنع تعارض المهام. | `engine/TaskEngine.kt`, `engine/TaskParser.kt`, `engine/StepVerifier.kt`, `mcp/TaskManager.kt`, `mcp/AndroidStepExecutor.kt` |
| السرعة | لا يوجد Sleep ثابت بين الخطوات؛ الانتظار يعتمد على `ScreenWaiter` (استطلاع كل 80ms افتراضيًا مع مهلة لكل عملية)، ويتوقف فور تحقق الشرط. قراءة الشاشة لا تحدث إلا عند التحقق أو الانتظار. المهل: 3–4 ثوانٍ للإيمياء، 6 ثوانٍ لفتح التطبيق، 7 ثوانٍ للقطة/OCR، 30 ثانية كحد أقصى. | `engine/ScreenWaiter.kt`, `AndroidStepExecutor.kt` |
| بروتوكول MCP | 30 أداة (9 القديمة بأسمائها ومخططاتها + 21 جديدة)، دعم `image` content، `/health` يتضمن مدة التشغيل ووقت آخر طلب وحالة الالتقاط، إصدار الخادم 0.3.0، `toolResultWithImage`. | `mcp/McpToolCatalog.kt`, `mcp/McpProtocol.kt`, `mcp/McpServerService.kt` |
| معالجة الأخطاء | تصنيف الأعطال (ELEMENT_NOT_FOUND، TAP_FAILED، TIMEOUT، SCREEN_UNCHANGED، APP_LEFT_FOREGROUND، PERMISSION_DENIED، NO_SCREEN_DATA، CANCELLED، UNKNOWN) واختيار خطة بديلة مع تباطؤ قصير محدود (120–800ms) وتوقف نهائي عند نفاد المحاولات أو عند رفض الصلاحية. | `engine/Recovery.kt` |
| الأمان | موافقة MediaProjection عبر نافذة Android الرسمية فقط، موافقة على الإجراءات الحساسة (نص/إخفاء)، رفض الكتابة في كلمات المرور، حذف نص حقول كلمات المرور من المراقبة، زر إيقاف فوري يلغي كل المهام ويطفئ التحكم عن بُعد، عدم تغيير مفاتيح/روابط MCP. | `MainActivity.kt`, `mcp/McpServerService.kt`, `TaskManager.kt` |
| الاستقرار | الإيقاف الفوري للمهام عند Emergency stop، عزل الأخطاء داخل المحرك (استثناء المنفّذ يصبح فشل خطوة)، تحرير MediaProjection عند التوقف، تقليم اللقطات، حدود لعدد العناصر المقروءة (700) وحجم النص. | `TaskEngine.kt`, `ScreenCaptureService.kt` |

الأدوات الجديدة في MCP:
`omnicontrol_screen_snapshot`، `omnicontrol_find_element`، `omnicontrol_wait_for_change`، `omnicontrol_screen_ocr`، `omnicontrol_tap_element`، `omnicontrol_long_press`، `omnicontrol_double_tap`، `omnicontrol_swipe`، `omnicontrol_scroll`، `omnicontrol_press_key`، `omnicontrol_capture_status`، `omnicontrol_screenshot`، `omnicontrol_stream_start`، `omnicontrol_stream_frame`، `omnicontrol_stream_stop`، `omnicontrol_task_start`، `omnicontrol_task_status`، `omnicontrol_task_cancel`، `omnicontrol_task_resume`، `omnicontrol_task_list`، `omnicontrol_emergency_stop`.
كما امتدت `omnicontrol_type_text` بمعاملين اختياريين: `submit` و`clear`.

---

## 2. ما تم اختباره فعليًا (نجح)

- **62 اختبار JVM** عبر `gradle :app:testDebugUnitTest` — **BUILD SUCCESSFUL**:
  - `McpProtocolTest` (12 اختبارًا سابقًا): الاكتشاف، الإصدارات، الترويسات، الأخطاء، الأدوات.
  - `McpToolCatalogTest` (6): وجود كل الأدوات القديمة والجديدة، تفرد الأسماء، مخطط JSON مغلق لكل أداة، صورة MCP، إصدار الاكتشاف.
  - `ScreenModelTest` (5)، `ScreenDiffTest` (5)، `ScreenWaiterTest` (4)، `TextEngineTest` (8)، `GesturesTest` (7).
  - `TaskEngineTest` (8): منها مهمة من 20 خطوة تُنفَّذ بالترتيب دون أي انتظار ثابت، حد إعادة المحاولة، عدم إعادة محاولة رفض الصلاحية، الإلغاء، الاستكمال من خطوة محفوظة، تحويل استثناء المنفّذ إلى فشل خطوة، فشل التحقق، خطة التعافي.
  - `TaskParserTest` (6): تحقق المدخلات ورفض الخطوات غير الصالحة.
- **بناء APK Debug** ناجح، موقّع بشهادة debug، وفحص `apksigner verify` صالح.
- **فحص `aapt2`**: الحزمة `com.omnicontrol`، الإصدار 0.3.0، وتحتوي صلاحية `FOREGROUND_SERVICE_MEDIA_PROJECTION`.

## 3. ما لم يُختبر على جهاز حقيقي (يجب تجربته على الهاتف)

اختبارات الشاشة الاثنتا عشرة المطلوبة **لم تُنفَّذ على هاتف**. المغطى منطقيًا مقابل غير المغطى:

| # | الاختبار المطلوب | الحالة |
|---|---|---|
| 1 | فتح تطبيق وقراءة الشاشة | الكود موجود؛ يحتاج هاتفًا |
| 2 | الضغط على زر والتحقق من النتيجة | منطق tap/التحقق مغطى باختبارات المحرك؛ الإيماءة الفعلية تحتاج هاتفًا |
| 3 | الكتابة في حقل نصي | منطق النص مغطى؛ حقن النص يحتاج هاتفًا |
| 4 | الضغط على Enter | منطق المفتاح مغطى؛ `ACTION_IME_ENTER` يحتاج هاتفًا |
| 5 | Swipe وLong Press | منطق الإحداثيات/المدة مغطى؛ التنفيذ يحتاج هاتفًا |
| 6 | التقاط Screenshot وإرجاعها | التقاط وMediaProjection يحتاجان هاتفًا وموافقة المستخدم |
| 7 | بث الشاشة | يحتاج هاتفًا وموافقة MediaProjection |
| 8 | مهمة من 20 خطوة | المحرك اختُبر بمنفّذ وهمي؛ التنفيذ الفعلي يحتاج هاتفًا |
| 9 | انقطاع الإنترنت أثناء المهمة | الحالة تُحفظ بعد كل خطوة والاستكمال مغطى بالاختبارات؛ الاتصال يحتاج بيئة حقيقية |
| 10 | إلغاء المهمة | مغطى باختبار المحرك؛ الإلغاء عبر MCP يحتاج هاتفًا |
| 11 | سرعة الاستجابة | لا توجد قياسات زمنية على جهاز؛ لا أدّعي رقمًا |
| 12 | تطبيق لا يدعم Accessibility بالكامل | مسار OCR موجود؛ يحتاج هاتفًا |

## 4. الميزات المحدودة أو غير المكتملة

- **OCR العربي غير مدعوم**: نموذج ML Kit المضمّن يقرأ اللاتينية فقط. لا توجد بيانات عربية في التطبيق، والأداة تُرجع ملاحظة بذلك بدل التخمين. حجم ML Kit يرفع حجم APK إلى ~54.6MB.
- **البث ليس فيديو مباشرًا**: هو إطارات JPEG عند الطلب تُحدَّث عند تغيّر الشاشة (0.2–2 إطار/ثانية). لا MPEG/H.264 ولا WebRTC.
- **DELETE يحذف من نهاية النص**: لا يوجد تحكم بمؤشر الكتابة، لذا BACKSPACE وDELETE يتصرفان بنفس الطريقة.
- **ESC = Back**: لا يوجد مفتاح Escape في Android.
- **تصحيح الأخطاء داخل الـ APK**: نسخة debug قابلة للتثبيت، ليست نسخة إصدار.
- **لم يُنشر شيء على Cloudflare Production**، ولم يُدمج PR #6، ولم تتغير روابط MCP أو مفاتيح الأجهزة.

## 5. رابط APK

- الملف محلي في مساحة العمل: `OmniControl-debug-0.3.0.apk`
- الحجم: 54,691,108 بايت
- SHA-256: `b4582898171c173b8927838fe65504976c4dd16cc0137fe57901e037b3ca5fca`
- الرابط المباشر (GitHub Release تجريبي، الريبو عام): https://github.com/yasrkazy5-lang/OmniControl/releases/download/test-build-engine-0.3.0/OmniControl-debug-0.3.0.apk

## 6. خطوات التجربة على الهاتف

1. ثبّت `OmniControl-debug-0.3.0.apk` (اسمح بتثبيت التطبيقات غير المعروفة).
2. افتح التطبيق وامنح إذن الإشعارات.
3. Diagnostics → `OPEN ACCESSIBILITY SETTINGS` → فعّل خدمة OmniControl Accessibility.
4. Diagnostics → `ENABLE FLOATING AI BUBBLE` (للأذونات وصندوق الموافقة).
5. Diagnostics → `ENABLE SCREEN CAPTURE` → وافق على نافذة Android الرسمية لتسجيل الشاشة.
6. من ChatGPT استدعِ `omnicontrol_screen_snapshot` ثم `omnicontrol_capture_status` ثم `omnicontrol_screenshot`.
7. جرّب `omnicontrol_task_start` بمهمة صغيرة، ثم اختبر `omnicontrol_task_cancel` و`omnicontrol_emergency_stop`.
8. إن ظهر خطأ، أرسل `adb logcat | grep -i omnicontrol` وسأشخّصه.

## 7. نتائج CI بعد الرفع

- كوميت الميزات: `77f2fbe`.
- تشغيلان لـ **Android CI** على الكوميت نفسه، وكلاهما **نجح**: run `50534186233` و run `50534180360` (يشمل فحص Worker، اختبارات OAuth/E2E على staging محلي، اختبارات JVM، وبناء APK).
- تم تنزيل APK من رابط الإصدار العام والتحقق من أن SHA-256 مطابق.
