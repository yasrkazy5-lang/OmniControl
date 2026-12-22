# OmniControl 0.8.1 — تقرير أداة الصورة المرئية

التاريخ: 2026-12-22 · versionName 0.8.1 · versionCode 13

## 1. سبب المشكلة التي ظهرت في الاختبار

النسخة التي اختُبرت (0.7.x) لم يكن فيها أي أداة تُرجع الصورة. أما 0.8.0 فقد أضافت
`omnicontrol_screenshot` بصيغة Image Content. في هذه النسخة صار للصورة أداة
مستقلة باسم واضح، وأُضيف فحص حجم حقيقي قبل الإرسال.

## 2. الملفات التي تغيّرت

| الملف | التغيير |
| --- | --- |
| `app/src/main/java/com/omnicontrol/mcp/McpToolCatalog.kt` | أداة `omnicontrol_get_screenshot` جديدة بوصف صريح للـAI، و`omnicontrol_screenshot` بقيت كأداة متوافقة. |
| `app/src/main/java/com/omnicontrol/mcp/McpServerService.kt` | مسار `omnicontrol_get_screenshot`، فحص حجم الرد الكامل (نص + base64) قبل الإرسال، إعادة محاولة بميزانية أصغر، أخطاء صريحة عند الفشل، وتسجيل مرحلي آمن. |
| `app/src/main/java/com/omnicontrol/security/TrustedExecutionMode.kt` | قراءة الشاشة (`get_screenshot`، `screenshot`، `stream_frame`، …) صارت READ_ONLY في سجل الموافقات. |
| `app/src/test/java/com/omnicontrol/mcp/McpToolCatalogTest.kt` | اختبار أن الأداة موجودة وأن وصفها ومخططها صحيحان، وأن `read_screen` باقية. |
| `app/src/test/java/com/omnicontrol/mcp/McpScreenshotResultTest.kt` | اختبارات شكل الرد على JPEG حقيقي 720×1600، والمرور عبر `dispatch`، وتقليص الصورة الكبيرة. |
| `app/src/test/resources/screen-720x1600.jpg` | إطار اختبار حقيقي 720×1600 (ليس صورة شاشة هاتف). |
| `cloudflare/e2e.mjs` | خطوة 18: تمرير كتلة صورة 826,668 حرف base64 عبر Relay الحقيقي ومقارنة البايتات. |
| `README.md`, `OmniVersion.kt`, `app/build.gradle.kts` | تحديث الوصف والإصدار 0.8.1 (13). |

لم يُعدّل `cloudflare/worker.js`: الفحص أثبت أنه يمرّر جسم الرد كما هو دون تحويل.

## 3. الأداة الجديدة

`omnicontrol_get_screenshot`

- تلتقط إطارًا جديدًا من جلسة Screen Capture الحالية (MediaProjection).
- المعاملات: `quality` (30..100)، `scale` (0.1..1)، `maxBytes` (90000..700000).
- تُرجع كتلتين: `text` فيه بيانات الصورة، و`image` فيها الصورة الفعلية.
- لا تُرجع base64 داخل حقل نصي.
- `omnicontrol_read_screen` لم تُحذف: تقرأ النص وشجرة Accessibility.

## 4. شكل رد MCP الفعلي

```json
{
  "jsonrpc": "2.0",
  "id": 7,
  "result": {
    "resultType": "complete",
    "content": [
      {
        "type": "text",
        "text": "{\"mimeType\":\"image/jpeg\",\"bytes\":148213,\"base64Bytes\":197620,\"width\":720,\"height\":1600,\"imageWidth\":720,\"imageHeight\":1600,\"displayWidth\":720,\"displayHeight\":1600,\"coordinates\":{...},\"quality\":85,\"scale\":1.0,\"fresh\":true,\"ageMs\":12,\"capturedAt\":1766...,\"captureMs\":41,\"encodeMs\":57,\"sha256\":\"…\",\"savedFile\":\"…\",\"streamSeq\":3,\"imageContentIndex\":1}"
      },
      {
        "type": "image",
        "mimeType": "image/jpeg",
        "data": "/9j/4AAQSkZJRgABAQ…"
      }
    ],
    "isError": false
  }
}
```

الأرقام في المثال شكلية؛ القيم الحقيقية تأتي من الإطار الملتقط.

## 5. الحمايات في Relay

- `worker.js`: يمرّر `packet.body` كما هو (`new Response(packet.body)`). لا يفكّ JSON ولا يعيد بناءه.
- حجم رسالة WebSocket الأقصى 1 MiB. لذلك:
  - الميزانية الافتراضية 700 KB JPEG خام ≈ 933 KB base64.
  - الهاتف يقيس الرد الكامل قبل الإرسال؛ إذا تجاوز 1,000,000 بايت يعيد الالتقاط بميزانية أصغر (3 محاولات).
  - `McpRelayService` يرفض أي رد أكبر من 1,000,000 بايت ويعيد خطأ 502 واضحًا بدل الإسقاط الصامت.
- انتهاء المهلة: 30 ثانية في Relay، ثم 504 للعميل؛ انقطاع الجهاز يعيد 503.
- الصورة لا تُخزَّن في Relay ولا تُرسل إلا للعميل المصرّح له بجهاز هذا المعرّف (نفس مسار OAuth/Bearer الحالي).

## 6. نتائج الاختبارات

| الاختبار | النتيجة |
| --- | --- |
| اختبارات JVM (Android) | **231 ناجح، 0 فشل، 0 تخطي** |
| Lint | لا ملاحظات |
| اختبارات Relay (Node) | 34 ناجح |
| E2E حقيقي على staging | **18 ناجح، 0 فشل** |
| صورة 826,668 حرف base64 عبر Relay | وصلت مطابقة بايت ببايت |
| Image Content داخل `tools/call` | مؤكد في اختبار الوحدة عبر `McpProtocol.dispatch` |
| إطار 720×1600 | مقروء من رأس JPEG بأبعاد صحيحة |
| `read_screen` | ما زالت موجودة ومختبرة |

## 7. هل استلم AI الصورة فعلاً؟

**لا، ليس بعد.** لم أستطع إثبات ذلك:

- لا يوجد هاتف متصل ولا `adb` في هذه البيئة.
- لم أستطع تشغيل عميل MCP حقيقي (ChatGPT/Claude) على شاشة هاتف.
- ما أُثبت: الرد يحتوي Image Content صحيحًا، والـRelay ينقل 826 KB دون تغيير.
- ما لم يُثبت: عرض العميل للصورة، ووصف AI لعناصر مرئية حقيقية.

أي ادعاء بأن "AI يرى الشاشة الآن" قبل هذا الاختبار غير صحيح.

## 8. المطلوب اختباره على الهاتف

1. ثبّت `OmniControl-0.8.1.apk`.
2. امنح Accessibility وScreen Capture، ثم شغّل Capture.
3. في قائمة أدوات العميل، تأكد من ظهور `omnicontrol_get_screenshot` و`omnicontrol_read_screen`.
4. استدعِ `omnicontrol_get_screenshot` وتأكد أن العميل يعرض الصورة.
5. اطلب من AI وصف عناصر مرئية في الصورة (عنوان، زر، أيقونة) وقارنها بالشاشة.
6. دوّر الشاشة وأعد الاستدعاء: يجب أن يتغير `imageWidth`/`imageHeight`.
7. استدعِ `omnicontrol_read_screen` بعده وتأكد أنه ما زال يعمل.
8. اختبر صورة كبيرة (`quality=100`, `scale=1`): يجب أن تصل أو يعود خطأ واضح، لا رد صامت.
9. اقطع الشبكة أثناء الاستدعاء: يجب أن يعود خطأ 503/504 واضح.

## 9. Streaming

موجود بالفعل واختياري: `omnicontrol_stream_start` / `stream_frame` / `stream_stop`.
Streaming يعمل بالتغيّر (polling) وليس فيديو، وليس شرطًا لأداة الصورة. لم يُغيّر
في 0.8.1، ولم يُختبر على هاتف.

## 10. الحزمة

- `releases/OmniControl-0.8.1.apk` — 51,304,431 بايت
- SHA-256: `d82a0675ab85805e32b0918e88a93887d88cc1a48312fc40f5d5128db6d0df59`
- موقّع بنفس مفتاح 0.8.0 (`4d78e419…f5f7d2`)، zipalign ناجح، versionCode 13.
- لم يُنشر Release ولم يُحدّث الموقع: ينتظر نتيجة اختبار الهاتف.
