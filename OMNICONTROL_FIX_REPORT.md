# تقرير إصلاح OmniControl: فشل تحديث الأدوات في ChatGPT

- الفرع: `feature/oauth21-cloudflare`
- التزام الإصلاح: `3dc4e778625655f2fbc2d2222bba430dc588538c`
- تاريخ التنفيذ: 2026-12-19
- Pull Request: #6 (لم يُدمج في `main`، ولم أدمجه)

---

## 1. المشكلة التي اكتشفتها

عند إضافة رابط MCP إلى ChatGPT والضغط على «تحديث الأدوات» تظهر «تعذّر تحديث التطبيق. حاول مرة أخرى»، ولا تظهر الأدوات. وكانت Cloudflare Logs تُظهر `502 Bad Gateway` داخل عملية `server/discover`.

هناك سببان حقيقيان منفصلان، وكل واحد منهما كافٍ لإفشال الاكتشاف:

1. **حجب Android لاتصال HTTP المحلي**: التطبيق يوجّه طلبات MCP من خدمة الريلاي إلى خادم MCP محلي عبر `http://127.0.0.1:8765/mcp`. تطبيق Android يستهدف `targetSdk 35`، وسياسة الشبكة الافتراضية تحجب HTTP غير المشفّر لكل المضيفين، بما فيها `127.0.0.1`. لم يكن في الـAPK أي `networkSecurityConfig` ولا `usesCleartextTraffic`. لذلك كان كل طلب MCP يفشل قبل قراءة JSON، والكود يرد على الريلاي بحالة **502** مع `detail` و`exception`. هذا هو مصدر 502 بالضبط، ويحدث قبل أي معالجة لـ`server/discover`.
2. **شكل رد `server/discover` غير مطابق للمواصفة**: الكوميت السابق `253b44b` أضاف المعالجة لكنه أعاد `{"result":{"tools":[...]}}`. في MCP 2026-07-28 يجب أن يكون `DiscoverResult` ويحتوي `resultType` و`supportedVersions` و`capabilities` و`_meta` مع `serverInfo` و`ttlMs` و`cacheScope`. ChatGPT يستخدم هذا الرد للتفاوض على إصدار البروتوكول قبل `tools/list`، فلا يستطيع إكمال الاكتشاف بهذا الشكل.

سبب مساعد: الريلاي كان يمرّر جسم JSON-RPC فقط ويسقط ترويسات `MCP-Protocol-Version` و`Mcp-Method` و`Mcp-Name`، وهي ترويسات مطلوبة في الإصدار الحديث.

## 2. السبب الحقيقي بالتفصيل

مسار الطلب:

```
ChatGPT → POST https://omnicontrol-relay-staging.../mcp/<DEVICE_ID>
        → Cloudflare Worker + Durable Object (يتحقق من توكن OAuth)
        → WebSocket للهاتف  {type:"request", body}
        → McpRelayService (OkHttp إلى 127.0.0.1:8765/mcp)
        → McpServerService (NanoHTTPD) → رد JSON-RPC → عودة بنفس المسار
```

- عند حجب HTTP المحلي يفشل اتصال OkHttp داخل `handleMcpForward`، فيُنشأ رد بحالة 502. الـWorker ينقل هذه الحالة كما هي إلى ChatGPT. لا يصل أي شيء إلى `McpServerService`.
- بعد تجاوز هذه العقبة، كان الخادم المحلي يعيد لـ`server/discover` قائمة أدوات فقط، بدون `supportedVersions`، فيرفضه عميل MCP الحديث. كما أن `initialize` كان يعيد `requestedProtocolVersion` كما هي دون قائمة إصدارات مدعومة، ونتائج `tools/list` و`tools/call` كانت تفتقد `resultType`.

## 3. الملفات التي عدّلتها

| الملف | التغيير |
|---|---|
| `app/src/main/res/xml/network_security_config.xml` | **جديد**: السماح بـHTTP فقط لـ`127.0.0.1` و`localhost`، ومنعه لكل ما عدا ذلك |
| `app/src/main/AndroidManifest.xml` | ربط `android:networkSecurityConfig` |
| `app/src/main/java/com/omnicontrol/mcp/McpProtocol.kt` | **جديد**: طبقة بروتوكول MCP نقية (بدون Android) تدعم العصرين: الحديث 2026-07-28 والقديم `initialize` |
| `app/src/main/java/com/omnicontrol/mcp/McpServerService.kt` | استخدام `McpProtocol.dispatch`، والتحقق من ترويسات MCP، والرد 202 للإشعارات |
| `app/src/main/java/com/omnicontrol/mcp/McpRelayService.kt` | تمرير ترويسات MCP الواردة من الريلاي إلى الخادم المحلي |
| `cloudflare/worker.js` | تمرير `mcp-protocol-version` و`mcp-method` و`mcp-name` و`accept` و`content-type` مع كل طلب إلى الهاتف |
| `cloudflare/e2e.mjs` | خطوتان جديدتان (16 و17) لاختبار الاكتشاف الحديث وتمرير الترويسات |
| `app/src/test/java/com/omnicontrol/mcp/McpProtocolTest.kt` | **جديد**: 12 اختبار وحدة لشكل الردود والتحقق من الترويسات |
| `app/build.gradle.kts` | تبعيات اختبار `junit` و`org.json` |
| `.github/workflows/android-ci.yml` | تشغيل `:app:testDebugUnitTest` في CI قبل بناء APK |

## 4. ما الذي غيّرته تحديدًا

### الإصلاح الأول: السماح بالاتصال المحلي فقط

```xml
<base-config cleartextTrafficPermitted="false" />
<domain-config cleartextTrafficPermitted="true">
    <domain includeSubdomains="false">127.0.0.1</domain>
    <domain includeSubdomains="false">localhost</domain>
</domain-config>
```

كل حركة الريلاي تبقى HTTPS. لا يُسمح بأي HTTP لمضيف آخر.

### الإصلاح الثاني: `server/discover` صحيح

```json
{
  "jsonrpc": "2.0", "id": "discover-1",
  "result": {
    "resultType": "complete",
    "supportedVersions": ["2026-07-28"],
    "capabilities": { "tools": { "listChanged": false } },
    "_meta": { "io.modelcontextprotocol/serverInfo": { "name": "OmniControl", "version": "0.2.0" } },
    "instructions": "…",
    "ttlMs": 0,
    "cacheScope": "private"
  }
}
```

- `tools/list` و`tools/call` و`ping` تعيد الآن `resultType: "complete"`.
- `initialize` يتفاوض على إصدار قديم مدعوم بدل تكرار أي قيمة.
- التحقق من تطابق `MCP-Protocol-Version` مع `_meta`، و`Mcp-Method` مع `method`، و`Mcp-Name` مع `params.name`. عدم التطابق يعيد 400 ورمز `-32020`.
- إصدار غير مدعوم يعيد 400 ورمز `-32022` مع قائمة `supported`.
- طريقة حديثة غير معروفة تعيد 404 ورمز `-32601` حسب المواصفة.
- `prompts/list` و`resources/list` تعيدان قائمتين فارغتين بدل خطأ، حتى لا تتوقف عملية التحديث.
- الإشعارات تعيد 202 بدون جسم.

### الإصلاح الثالث: الترويسات من طرف إلى طرف

الـWorker يجمع ترويسات MCP القياسية ويرسلها داخل حزمة WebSocket، و`McpRelayService` يعيد إرسالها إلى `127.0.0.1` بعد فحص بسيط يمنع حقن أسطر جديدة.

### التحقق من هوية الجهاز

لم أغيّر أي مفاتيح أو روابط. ما زال:
- معرّف الجهاز `OC-` + 16 بايت من `SecureRandom`، يُحفظ بـ`commit()` ولا يتغير بعد إعادة التشغيل.
- اعتماد الجهاز 32 بايت عشوائية، مشفّر بمفتاح AES في Android Keystore.
- كل جهاز له Durable Object مستقل، والتوكنات مرتبطة بجهازه. اختبارات الخطوات 1 و11 و12 تثبت عزل الأجهزة ورفض اعتماد جهاز آخر.

## 5. الاختبارات التي نفذتها ونتائجها

| الاختبار | الأمر | النتيجة |
|---|---|---|
| اختبارات بروتوكول MCP (JVM) | `gradle :app:testDebugUnitTest` | **12 اختبارًا، 0 فشل** |
| اختبارات OAuth والريلاي | `node --test cloudflare/oauth.test.mjs` | **23 اختبارًا، 0 فشل** |
| اختبار حي للريلاي (Worker محلي + Durable Objects + WebSocket) | `BASE_URL=http://127.0.0.1:8787 node cloudflare/e2e.mjs` | **17 خطوة، 0 فشل** |
| بناء APK | `gradle :app:assembleDebug` | **BUILD SUCCESSFUL** |
| تحقق من سياسة الشبكة داخل APK | `aapt2 dump xmltree` | `cleartextTrafficPermitted=false` عام، و`true` لـ`127.0.0.1` و`localhost` فقط |
| توقيع APK | `apksigner verify --print-certs` | صالح، شهادة debug `2f7e8573…d60d` |
| GitHub Actions | [run 50517543723](https://github.com/yasrkazy5-lang/OmniControl/actions/runs/50517543723) | **success**: `backend` و`build`، وخطوة اختبار MCP نجحت |
| Pull Request #6 | [run 50517547105](https://github.com/yasrkazy5-lang/OmniControl/actions/runs/50517547105) | **success** |

الخطوتان 16 و17 في الاختبار الحي تثبتان أن الريلاي:
- يمرّر `server/discover` مع `Mcp-Method` و`MCP-Protocol-Version` و`Accept` إلى الجهاز؛
- يعيد `DiscoverResult` كاملًا بدون حقل `tools` عام؛
- يعيد `tools/list` مع `resultType` و`inputSchema` لكل أداة.

## 6. هل نجح MCP discovery الفعلي؟

**جزئيًا، وبصراحة:**

- نجح على مستوى البروتوكول: الاختبارات تتحقق من JSON الفعلي الذي سيقرأه ChatGPT.
- نجح على مستوى الريلاي: طلب `server/discover` و`tools/list` عادا 200 مع الشكل الصحيح عبر Worker حقيقي وDurable Object حقيقي وWebSocket.
- **لم أنفّذ الاتصال الفعلي من ChatGPT إلى هاتف حقيقي**، لأنه لا يوجد جهاز Android ولا محاكي في بيئة العمل، ولا صلاحية للوصول إلى حساب ChatGPT أو هاتفك. لذلك لا أستطيع القول إن «تحديث الأدوات» نجح في واجهة ChatGPT.
- لم أستطع قراءة logcat للتحقق من اختفاء استثناء `CLEARTEXT communication ... not permitted`. هذا الاستنتاج مبني على: (أ) لا يوجد في الكود أي مسار آخر يعيد 502 غير فشل الاتصال المحلي، (ب) إعدادات APK السابقة كانت تحجب HTTP المحلي بحكم `targetSdk 35`.

## 7. هل تم بناء APK جديد؟

نعم.

- الملف: `app/build/outputs/apk/debug/app-debug.apk`
- الحجم: **10,550,003 بايت**
- SHA-256: `2eeb29f6ebc1d6c5c1690fb7c13823269cbf045dcd8f193ddffd471bb48a6be5`
- نسخة في مساحة العمل: `OmniControl-debug.apk` مع `OmniControl-debug.apk.sha256`
- Artifact من CI: **OmniControl-debug** (id `17320679727`، 9,727,984 بايت مضغوطًا)، صفحة التنزيل: [هنا](https://github.com/yasrkazy5-lang/OmniControl/actions/runs/50517543723/artifacts/17320679727) (تتطلب تسجيل الدخول إلى GitHub).
- ملاحظة: APK المرفوع في الـArtifact أُعيد بناؤه في CI، لذلك SHA الخاص به يختلف عن SHA للملف المحلي. استخدم قيمة `app-debug.apk.sha256` المرفقة مع الـArtifact للتحقق.

## 8. Commit SHA الجديد

`3dc4e778625655f2fbc2d2222bba430dc588538c`

## 9. ما الذي ما زال يحتاج إلى عمل

1. **اختبار على هاتف حقيقي**: تثبيت APK الجديد، ثم «تحديث الأدوات» في ChatGPT. هذه هي الخطوة الوحيدة التي تثبت حل المشكلة من طرف العميل.
2. **نشر الـWorker على staging** ليصل تمرير الترويسات إلى البيئة المستضافة. لم أنشر: تحتاج `CLOUDFLARE_API_TOKEN` وموافقة صريحة. الخادم المحلي يتسامح مع غياب الترويسات، لذلك الإصلاح يعمل حتى قبل النشر، لكن التحقق الكامل من الترويسات يحتاج النشر.
3. التحقق من Cloudflare Logs بعد الاختبار أن `server/discover` يعيد 200 ولا يعيد 502.
4. دمج PR #6 في `main` يبقى قرارك أنت. لم أدمجه.

## 10. خطوات الاختبار التالية

1. ثبّت APK من الـArtifact أو من `OmniControl-debug.apk`.
2. افتح التطبيق، وامنح إذن الإشعارات، وتأكد من: RELAY ONLINE، Device registered: Yes، Backend Online (v2.0.0).
3. في ChatGPT: أضف/حدّث رابط MCP:
   `https://omnicontrol-relay-staging.yasrkazy5.workers.dev/mcp/<DEVICE_ID>`
4. وافق على طلب التفويض داخل التطبيق (رمز التحقق يجب أن يطابق صفحة المتصفح).
5. اضغط «تحديث الأدوات». المتوقع: تظهر 9 أدوات تبدأ بـ`omnicontrol_device_status`.
6. شغّل `omnicontrol_device_status` وتأكد أن الرد يعيد معرّف الهاتف الصحيح، ثم `omnicontrol_read_screen` بعد تمكين إمكانية الوصول.
7. إذا فشل التحديث: افتح logcat وابحث عن `CLEARTEXT` و`Local MCP request failed` و`502`، وشارك الناتج. هذه أهم إشارة للتشخيص التالي.
8. اختبر خطوات الأمان القديمة: الرفض من الهاتف، قتل العملية، إعادة تشغيل الجهاز، وفصل العميل من لوحة «العميلات المتصلة».
