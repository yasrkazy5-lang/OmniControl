# OmniControl 0.3.1 — تقرير الإصلاح والاستقرار

- **الإصدار:** 0.3.1 (versionCode 4)
- **الالتزام الذي يحتوي الإصلاحات:** `cf8d831`
- **الفرع:** `feature/oauth21-cloudflare`
- **APK:** `OmniControl-debug-0.3.1.apk`
- **SHA-256:** `beaf102b000231ee4886fb529530e95d273537eda2391c8af2ee40c46f4e59ad`
- **تاريخ البناء:** 2026-12-19

---

## 1. ملخص تنفيذي

عولجت ثلاث مشكلات حقيقية في الكود:

1. **انهيار Screen Capture:** خدمة الالتقاط كانت تبدأ الإشعار الأمامي بنوع `specialUse` بينما المانيفست يعلن `mediaProjection`. أندرويد 14 يرفض هذا الاختلاف ويرمي `SecurityException`، فينهار التطبيق. الإصلاح يستخدم النوع المعلن نفسه، ويحوّل أي فشل إلى رسالة في `lastError` بدل الانهيار.
2. **فشل Swipe و Scroll و Double Tap:** الكود كان ينتظر callback الإيماءة **على الخيط الرئيسي**. الـcallback يصل على الخيط الرئيسي نفسه، فيحدث جمود حتى انتهاء المهلة، ثم يُعاد «Android did not complete the gesture». Tap و Long Press نجحا لأنهما استخدما مسار انتظار خارج الخيط الرئيسي. أُعيد بناء مسار الإيماءات كلها على قاعدة واحدة: الإرسال على الخيط الرئيسي، والانتظار على خيط الاستدعاء.
3. **عداد Active Tasks:** كان `activeTasks` في `/health` و`device_status` يساوي **عدد كل سجلات المهام**، بما فيها COMPLETED وCANCELLED وFAILED. الآن يحسب المهام الحية فقط، ويعرض التاريخ في `taskCounts` منفصلًا.

لم تُنفَّذ اختبارات جهاز حقيقي (لا هاتف ولا محاكي في البيئة). كل ما يلي من اختبارات JVM والتحليل الساكن وفحص APK. لا يُدَّعى أن انهيار MediaProjection أُعيد إنتاجه على جهاز.

---

## 2. المشاكل والسبب الجذري والإصلاح

### 2.1 انهيار Screen Capture (خطير)

**الأعراض:** الخروج من التطبيق عند طلب إذن الالتقاط، رسالة «يتوقف تطبيق OmniControl»، وأحيانًا إغلاق التطبيق الآخر.

**السبب الجذري المؤكد من الكود:** `ServiceNotifications.showOngoingControlNotification` كانت تستدعي دائمًا:

```kotlin
startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
```

بينما `ScreenCaptureService` معلن في المانيفست بـ `android:foregroundServiceType="mediaProjection"` (القيمة 0x20 في APK). أندرويد 14 (targetSdk 35) يتحقق من تطابق النوع مع المانيفست ويرمي `SecurityException` عند عدم التطابق. النتيجة: انهيار عند بدء الالتقاط.

**عوامل مساعدة عولجت معه:**

- `MediaProjection.Callback.onStop` كان يستدعي `release()` التي تستدعي `projection.stop()` مرة أخرى.
- `createVirtualDisplay` و`ImageReader` بلا معالجة استثناءات.
- إعادة استخدام نتيجة موافقة واحدة أو بدء الخدمة مرتين.
- `stop()` كانت تستخدم `startService` من الخلفية (مقيّد في أندرويد 12+).
- زر الالتقاط كان يفتح حوارات موافقة متعددة عند النقر السريع.
- حالة «Starting…» تبقى ظاهرة حتى العودة إلى التطبيق.

**الإصلاح:**

- `ServiceNotifications`: دالة تقبل `foregroundType`، وتستخدم `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` لخدمة الالتقاط، مع إنشاء قناة الإشعار مرة واحدة فقط.
- `ScreenCaptureService`: استدعاء `startForeground` بالنوع الصحيح في `onCreate` **وقبل** `getMediaProjection` (شرط أندرويد 14)، ومعالجة `Exception` وتحويلها إلى `ScreenCaptureState.lastError` ثم `stopSelf`.
- `release()` محمية بـ `released` و`@Synchronized`، وتُلغي تسجيل callback قبل الإيقاف، ولا تستدعي `stop()` من داخل `onStop`.
- التقاط الاستثناءات حول `getMediaProjection` و`createVirtualDisplay`، ورفض البدء إذا كانت الخدمة محررة أو تعمل بالفعل.
- `stop()` → `stopService`، و`setStream()` لا تبدأ الخدمة إن لم تكن تعمل.
- `CaptureRequestGate` (جديد، Kotlin خالص): يمنع فتح أكثر من حوار موافقة، ويسمح بإعادة المحاولة بعد الرفض أو الإلغاء أو فشل الفتح.
- تسجيل أخطاء واضح بوسم `OmniControlCapture` و`OmniControlService`.
- واجهة: حالة التقاط حيّة، رسائل «Consent denied» و«Cannot open capture consent…»، وزر التوقف لا يعلّق النص.

**ملاحظة صدق:** لم يتوفر جهاز، لذا لم يُختبر Grant/Deny/Cancel/Retry على أندرويد فعلي. اختبارات `CaptureRequestGateTest` تغطي منطق الحالات، وفحص APK يؤكد أن نوع الخدمة في المانيفست `mediaProjection`.

### 2.2 الإيماءات: Swipe / Scroll / Double Tap

**السبب الجذري المؤكد:** في `AccessibilityController`:

```kotlin
return withService(4000L, false) {
    ...
    latch.await(3, TimeUnit.SECONDS) && completed   // على الخيط الرئيسي
}
```

`withService` ينفّذ الكتلة على `mainHandler`، والـ`GestureResultCallback` يُسلَّم أيضًا على الخيط الرئيسي. النتيجة: الخيط الرئيسي محجوب بانتظار callback لا يمكن أن يصل. بعد 3 ثوانٍ يعود `false` فتظهر رسالة «Android did not complete the gesture». Tap و Long Press استخدما `awaitGesture` من خيط الاستدعاء فعملا.

`tapElementById` كان يعاني المشكلة نفسها: يستدعي `tap()` داخل `withService`.

**الإصلاح:**

- `dispatchAndAwait`: يُرسل الإيماءة إلى الخيط الرئيسي وينتظر على خيط الاستدعاء. كل الإيماءات (tap, long press, double tap, swipe, scroll) تستخدمه الآن.
- `tapElementById`: يحلّ العقدة على الخيط الرئيسي، وينفّذ `ACTION_CLICK`، وإلا يرجع الإحداثيات المركزية ويُنفّذ tap خارج الخيط الرئيسي.
- `OmniAccessibilityService`: عدّاد التغيّر أصبح `AtomicLong`، والسحب بطول صفر يُرفض بصراحة، والفاصل بين نقري Double Tap صار 120ms (داخل نافذة النظام).
- **لم يعد الإرسال وحده نجاحًا:** كل أداة إيماءة ترجع الآن:

```json
{"tool":"swipe","completed":true,"screenChanged":false,"note":"..."}
```

`completed` يعني أن أندرويد أكد الإيماءة. `screenChanged` يعني أن شجرة إمكانية الوصول تغيّرت بعدها. الرسالة تشرح أن عدم التغيّر قد يعني نقرة على فراغ أو تطبيقًا يرسم دون أحداث وصول.

### 2.3 Wait for Change

**التقييم:** نتيجة `satisfied=false` مع `timeoutMs=1200` ليست خطأ بذاتها. الكود كان يقارن بصمة شجرة العناصر فقط. أي إعادة رسم لا تغيّر الشجرة (فيديو، Canvas، WebGL) تُنتج `changed=false` رغم تغيّر الشاشة فعليًا.

**الإصلاح:**

- `ScreenWaiter` يقبل إشارة ثانية `changedSignal` (عدّاد أحداث إمكانية الوصول)، و`cancelled` للإلغاء.
- `wait_for_change` يمرر فرق عدّاد الأحداث، ويضيف `changedByAccessibilityEvent` إلى النتيجة.
- انتهاء المهلة يعود كنتيجة عادية `satisfied=false` وليس خطأ بروتوكول MCP؛ ليقرأ العميل الحقول ويقرر.
- `WaitResult` يحمل سببًا صريحًا (`screen changed` / `accessibility change event` / `timeout…` / `cancelled`).

### 2.4 Task Engine و Recovery

**السبب الجذري:**

- `resume` كان ينشئ `TaskRun` جديدًا عبر `engine.run(startAt=…)` فيفقد `attempts` و`startedAt`، ويعيد ضبط الحالة.
- فحص «المهمة تعمل» لم يكن ذريًا: استدعاءَا `resume` متزامنان يمكن أن يمرا معًا.
- المهام المحفوظة كـ RUNNING بعد إعادة تشغيل التطبيق تبقى RUNNING بلا خيط، فتبدو نشطة ولا تُستأنف بشكل صحيح.
- `cancelAll` عدّ كل الأعلام حتى المنتهية.

**الإصلاح:**

- `TaskEngine.run(..., resumeFrom: TaskRun?)`: يبدأ من `completedSteps` المحفوظة، ويحتفظ بـ`attempts` و`startedAt`، ولا يعيد تنفيذ خطوة مكتملة. اختبارات تغطي الاستئناف بعد الإلغاء وبعد الفشل.
- `TaskManager.resume`: قرار ذري داخل `lifecycleLock`؛ استئناف ثانٍ يُرفض بـ“Task is already running”. وبعد تحديث الحالة إلى RUNNING يبدأ التنفيذ.
- `cancels.remove(taskId, cancelFlag)` لا يحذف علم تشغيل أحدث.
- `TaskLifecycle.markInterrupted`: يحوّل RUNNING/PENDING المحفوظة بعد إعادة تشغيل إلى PENDING مع رسالة، ويترك COMPLETED/FAILED/CANCELLED كما هي.
- `TaskParser` والتحقق من الخطوات لم يتغيرا.

### 2.5 عداد Active Tasks

**السبب المؤكد:** في `McpServerService.deviceStatus()`:

```kotlin
.put("activeTasks", tasks.status(null).optJSONArray("tasks")?.length() ?: 0)
```

أي عدد كل السجلات، ومنها COMPLETED وCANCELLED.

**الإصلاح:**

- `TaskManager.activeCount()` = المهام الحية في الذاكرة فقط (RUNNING/PENDING فعلية).
- `device_status` يعرض `activeTasks` (حي) و`taskCounts` يحتوي `active`, `resumable`, `total`, `running`, `pending`, `completed`, `failed`, `cancelled`.
- `task_list` يعرض المهام مع `counts`.
- اختبارات `TaskLifecycle` تغطي كل الحالات: COMPLETED/CANCELLED/FAILED لا تُحتسب نشطة.

### 2.6 MCP ودقة النتائج

- لا أداة إيماءة تعيد نجاحًا من الإرسال وحده.
- `wait_for_change` يعيد مهلة كنتيجة لا كخطأ.
- `task_list` و`device_status` يعيدان أعدادًا صحيحة.
- `handleToolCall` يبقى محاطًا بـ`runCatching` فلا ينهار الخادم من استثناء أداة.
- مخططات الأدوات لم تتغير، والإصدار `0.3.0` للبروتوكول وروابط MCP ومفاتيح الأجهزة لم تتغير.

### 2.7 الأداء واستهلاك الموارد

- خدمة الالتقاط كانت تُرمّز كل إطار يصل إلى JPEG حتى لو لا أحد يطلبه. الآن تُرمّز فقط عند وجود طلب لقطة أو عند حلول موعد البث (0.2–2 إطار/ثانية).
- عند عدم وصول إطار جديد لشاشة ساكنة، اللقطة تعيد آخر إطار بدل الفشل بعد المهلة.
- `ScreenshotStoreHolder` يحمل `applicationContext` فقط (تحذير Lint تم توضيحه بك suppression مقصود).
- لا تغييرات عشوائية في الأداء.

### 2.8 Lint والتحليل الساكن

كان هناك خطأ Lint واحد: `registerReceiver` بدون `RECEIVER_NOT_EXPORTED` في `FloatingControlService` لمسارات ما قبل أندرويد 13. عولج بـ`@SuppressLint` موثّق لأن العلم غير موجود قبل API 33. النتيجة النهائية: **صفر أخطاء Lint**. التحذيرات المتبقية (23) تخص أسلوبًا أو إصدارات مكتبات أو نصوصًا، وليست أخطاء بناء.

---

## 3. الملفات المعدلة

| الملف | التغيير |
|---|---|
| `app/src/main/java/com/omnicontrol/ServiceNotifications.kt` | نوع الخدمة الأمامية كمعامل، قناة إشعار واحدة |
| `app/src/main/java/com/omnicontrol/capture/ScreenCaptureService.kt` | إصلاح نوع FGS، تحرير آمن، معالجة أخطاء، ترميز عند الطلب فقط، سجل أخطاء |
| `app/src/main/java/com/omnicontrol/capture/CaptureRequestGate.kt` (جديد) | حارس طلبات موافقة الالتقاط |
| `app/src/main/java/com/omnicontrol/MainActivity.kt` | منع تكرار الحوار، معالجة النتيجة، حالة حيّة، رسائل واضحة |
| `app/src/main/java/com/omnicontrol/accessibility/AccessibilityController.kt` | إزالة الجمود، `dispatchAndAwait`, `awaitScreenChange`، إصلاح `tapElementById` |
| `app/src/main/java/com/omnicontrol/accessibility/OmniAccessibilityService.kt` | عدّاد ذري، رفض السحب الصفري، فاصل Double Tap |
| `app/src/main/java/com/omnicontrol/engine/ScreenWaiter.kt` | إشارة أحداث الوصول، الإلغاء، سبب النتيجة |
| `app/src/main/java/com/omnicontrol/engine/TaskEngine.kt` | `resumeFrom`، `TaskLifecycle`، مهمة فارغة |
| `app/src/main/java/com/omnicontrol/mcp/TaskManager.kt` | استئناف ذري، عدادات دقيقة، معالجة RUNNING القديمة |
| `app/src/main/java/com/omnicontrol/mcp/McpServerService.kt` | نتائج إيماءات دقيقة، wait غير خطأ، عدادات المهام |
| `app/src/main/java/com/omnicontrol/mcp/AndroidStepExecutor.kt` | الإبلاغ عن أثر الإيماءة |
| `app/src/main/java/com/omnicontrol/overlay/FloatingControlService.kt` | إصلاح خطأ Lint للمستقبل |
| `app/build.gradle.kts` | 0.3.1 / versionCode 4 |
| `.github/workflows/android-ci.yml` | إضافة `lintDebug` |
| الاختبارات | `CaptureRequestGateTest` (8)، `FileTaskStateStoreTest` (3)، وإضافات في `GesturesTest` (4)، `ScreenWaiterTest` (5)، `TaskEngineTest` (6) |

---

## 4. الاختبارات التي شُغّلت فعليًا

**الأمر:** `gradle --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`

| الاختبار | النتيجة |
|---|---|
| 88 اختبار JVM (Unit) | **PASS** — 0 فشل، 0 خطأ |
| `CaptureRequestGateTest` (Grant, Deny, Cancel, Retry, Repeated, Launch failure, Stop, Restart) | **PASS** |
| `FileTaskStateStoreTest` (حفظ/تحميل/قائمة/حذف/ملف تالف) | **PASS** |
| `ScreenWaiterTest` (نص، عنصر يظهر/يختفي، تطبيق آخر، لا تغيير، مهلة، إلغاء، حدث وصول) | **PASS** |
| `TaskEngineTest` (استئناف، فشل ثم استئناف، إلغاء، مهمة فارغة، عدّاد، مهمة قديمة) | **PASS** |
| `GesturesTest` (هندسة، حدود، مدة، سحب صفري) | **PASS** |
| `McpToolCatalogTest` و`McpProtocolTest` (المخططات والإصدار) | **PASS** |
| Android Lint (`lintDebug`) | **PASS** — 0 أخطاء، 23 تحذيرًا، 2 معلومات |
| بناء APK Debug | **PASS** |
| `apksigner verify` | **PASS** — شهادة debug `2f7e8573…d60d` |
| فحص المانيفست في APK | **PASS** — `ScreenCaptureService` = `mediaProjection` (0x20)، الإصدار 0.3.1 |

### اختبارات لم تُشغَّل (NOT RUN)

لا يوجد هاتف ولا محاكي في البيئة. لذلك **لم تُنفَّذ**:

- Grant / Deny / Cancel / Retry لـMediaProjection على جهاز.
- بدء/إيقاف خدمة الالتقاط الحقيقية، وإنهاؤها من النظام، وتحرير الموارد الفعلي.
- Swipe / Scroll / Double Tap / Long Press الحقيقية، والتحقق من أثرها على تطبيق فعلي.
- البث، اللقطات، وOCR على جهاز.
- إعادة تشغيل خدمة Accessibility، والفقاعة العائمة، والزر العائم.
- اختبارات المحاكي (لا emulator في البيئة).

هذه العناصر تحتاج تجربة الهاتف المرفقة. سجّل `adb logcat | grep -i omnicontrol` عند أي فشل.

---

## 5. نتائج CI

- سابقًا على `3f26559`: نجح (run `50534828255`).
- على `cf8d831`: **PASS** — run `50542432014` (Android CI: tests + lint + APK + backend/OAuth/e2e).

---

## 6. المشاكل التي لم يمكن التحقق منها

1. **السبب المباشر للانهيار على جهازك:** التحليل الساكن يؤكد تعارض نوع الخدمة الأمامية، وهو سبب انهيار معروف على أندرويد 14، لكن لم يُعَد إنتاجه هنا. إذا استمر الانهيار فالمطلوب logcat عند لحظة البدء.
2. **سلوك OEM:** بعض الشركات تفرض ترتيبًا مختلفًا لبدء `mediaProjection` أو تقتل الخدمة؛ لا يمكن التحقق دون أجهزة.
3. **أثر الإيماءة:** `screenChanged` يعتمد على أحداث إمكانية الوصول؛ التطبيقات التي ترسم دون أحداث ستعطي `false` حتى لو تحركت.
4. **OCR العربي:** ما زال غير مدعوم (ML Kit Latin فقط) كما في 0.3.0.
5. **البث:** قائم على تغيّر الإطارات وليس فيديو مباشرًا.
6. **الدوران أثناء الالتقاط:** أبعاد الالتقاط تُثبت عند البدء؛ قد تحتاج إعادة بدء بعد تغيير الاتجاه.

---

## 7. التسليم

- **APK:** `OmniControl-debug-0.3.1.apk` (54,711,844 بايت)
- **SHA-256:** `beaf102b000231ee4886fb529530e95d273537eda2391c8af2ee40c46f4e59ad`
- **Commit:** `cf8d831`
- **لم يُدمج PR #6، ولم يُنشر Cloudflare Production، ولم تتغير مفاتيح MCP أو روابط Relay.**
