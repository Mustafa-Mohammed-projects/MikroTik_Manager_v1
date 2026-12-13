# MikroTik Manager

Kotlin + Jetpack Compose + Material 3 app for managing MikroTik routers (RouterOS v6 / v7 API, ports 8728 / 8729-SSL).
Clean Architecture + MVVM, Coroutines/StateFlow, Room, Android Keystore, Arabic (RTL) / English, dark mode.

## بناء التطبيق بدون GitHub Secrets

1. ارفع المشروع كما هو إلى مستودع GitHub (مجلد `keystore/` يجب أن يُرفع أيضاً).
2. شغّل Actions ← **Android Build (Debug + Release)** (يعمل تلقائياً عند أي push).
3. حمّل من Artifacts:
   - `MikroTikManager-debug-apk`  → `com.mikrotik.manager.debug` باسم **MikroTik Manager [Debug]**
   - `MikroTikManager-release-apk` → `com.mikrotik.manager` (موقّع، R8 + shrinkResources)
   النسختان تُثبّتان معاً على نفس الجهاز.

### التوقيع
- `keystore/release.jks` (alias `mtm`، كلمة السر `mtm-release-2026`) مرفوع في المستودع، فالتوقيع ثابت بين كل البنايات ويمكن التحديث فوق النسخة القديمة.
- إن حذفت الملف يولّد الـ workflow واحداً جديداً على الـ Runner تلقائياً.
- **تنبيه:** بما أن المفتاح داخل المستودع، لا تستخدمه لنشر التطبيق على Google Play، ولا ترفع المستودع عاماً إن كنت تريد حماية هوية التوقيع. لنسخة للنشر ولّد keystore خاصاً بك واحتفظ به خارج المستودع.

## الهيكل

```
.github/workflows/android-build.yml   # debug + release منفصلان، بدون secrets
keystore/release.jks
app/build.gradle.kts                  # buildTypes: debug (.debug) / release (R8)
app/proguard-rules.pro
app/src/main/java/com/mikrotik/manager/
  data/api/MikroTikApiClient.kt       # بروتوكول API كامل (v6/v7، !trap، SSL)
  data/remote/                        # ConnectionManager + MikroTikRepositoryImpl
  data/local/                         # Room (راوترات، دفعات، كروت، قوالب، أسعار)
  domain/                             # models, repository interfaces, use cases
  print/                              # CardRenderer, PDF A4, ESC/POS حراري
  work/MonitorWorker.kt               # تنبيهات الخلفية
  ui/                                 # Compose: theme, common, screens
```

## ملاحظات تقنية مهمة
- **الدخول:** يدعم v6.43+ و v7 (دخول مباشر) وv6 القديم (challenge MD5).
- **SSL (8729):** يلزم تعيين شهادة لخدمة `api-ssl` على الراوتر. خيار "قبول الشهادة الذاتية" مفعّل افتراضياً (التشفير يعمل لكن الهوية لا تُتحقق).
- **كروت "رقم فقط":** يُنشأ المستخدم وكلمة المرور بنفس القيمة، ويُطبع رقم واحد.
- **السعر:** MikroTik لا يخزّن سعراً للباقة، لذلك يُحفظ محلياً في Room لكل راوتر.
- **النسخ الاحتياطي:** الـ API لا ينزّل ملفات؛ التطبيق يبني ملف RSC محلياً (باقات/كروت/Bindings/Walled Garden) ويشاركه، ويُنشئ `.backup` و`.rsc` على الراوتر نفسه.
- **التأمين:** حظر DNS القادم من WAN عبر قواعد firewall (آمن لعملاء الهوتسبوت)، وتعطيل Telnet/FTP. خيار `allow-remote-requests=no` يقطع DNS عن العملاء إن كان الراوتر خادمهم، لذلك هو اختياري مع تحذير.
- **الطباعة الحرارية:** تُرسم البطاقة كصورة وتُرسل Raster (GS v 0) ليظهر العربي سليماً على أي طابعة ESC/POS (58/80mm) عبر Bluetooth SPP.
- **الواجهة ثنائية اللغة:** النصوص عبر `tr(en, ar)`، واللغة عبر AppCompat per-app locales (تغيير فوري وحفظ تلقائي).
