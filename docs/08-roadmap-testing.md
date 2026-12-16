# خارطة الطريق وخطة الاختبار الفعلي — `Netpilot` 🗺️🧪

> **تنبيه إلزامي:** ممنوع أي تحميل من الإنترنت (مكتبات Gradle، أدوات Android SDK، أو أي ملفات) إلا بعد أن يعرض الإيجنت تفاصيل التحميل وحجمه على المالك ويوافق المالك صراحةً. التطوير والبناء يتمان على الكمبيوتر **بدون محاكي أندرويد**، والاختبار الفعلي يتم عبر جهاز حقيقي (`adb`) ومتابعة المالك على `dev`.

---

## 1) مراحل التنفيذ (`M0 .. M5`)

### المرحلة `M0`: تأسيس المشروع والبيئة (Foundation)
- إنشاء هيكل مشروع Android (`namespace = "com.netpilot.app"`, `applicationId = "com.netpilot.app"`) بالإصدارات المحددة في `gradle/libs.versions.toml`:
  - `Gradle 8.10.2` + `AGP 8.7.3` + `Kotlin 2.0.21` + `JavaVersion.VERSION_17` (`jvmTarget = "17"`).
  - `org.jetbrains.kotlin.plugin.compose` + `KSP 2.0.21-1.0.28` + `buildFeatures { compose = true; buildConfig = true }`.
  - `Compose BOM 2024.12.01`، `Activity Compose 1.9.3`، `Navigation Compose 2.8.5`، `Lifecycle Compose 2.8.7`، `Room 2.6.1`، `WorkManager 2.10.0`، `DataStore Preferences 1.1.1`، `Coroutines 1.9.0`.
  - الاختبارات: `junit:4.13.2`، `kotlinx-coroutines-test:1.9.0`، `androidx.room:room-testing:2.6.1`.
- إعداد `AndroidManifest.xml` بالصلاحيات والـ Receivers الموثقة في [03-android-feasibility.md](03-android-feasibility.md) مع `android:allowBackup="false"` و`android:supportsRtl="true"`.
- إنشاء الهيكل الطبقي (`domain/`, `data/`, `service/`, `ui/`) + `AppContainer` (Manual DI).
- **معيار القبول:** بناء المشروع بنجاح (`assembleDebug`) وتشغيل شاشة فارغة تدعم `RTL`.

### المرحلة `M1`: طبقة الدومين وقاعدة البيانات (`Domain + Room`)
- تنفيذ نماذج `domain/model/` وخوارزميات `TokenBucket`، `QuotaCalculator`، `CycleCalculator`، و`AnomalyDetector` بلغة Kotlin نقية.
- تنفيذ `NetpilotDatabase` (`Room`) والـ Entities والـ DAOs، مع إضافة `ksp { arg("room.schemaLocation", "$projectDir/schemas") }` في `app/build.gradle.kts` لدعم `exportSchema = true`.
- **معيار القبول:** نجاح 100% من اختبارات الوحدة (`Unit Tests`) لحسابات الباقات، الدورات (بما فيها شهور 28/29/30)، الـ Token Bucket، واكتشاف الشذوذ.

### المرحلة `M2`: محرك المراقبة وإدارة الباقات (`NetworkStatsManager + WorkManager`)
- تنفيذ `NetworkStatsDataSource` (قراءة استهلاك الواي فاي والموبايل، الواجهة مقابل الخلفية، تطبيقات النظام، آخر اتصال).
- تنفيذ `UsageSnapshotWorker` كل 15 دقيقة و`TrafficStatsSampler` للسرعة اللحظية.
- ربط شاشات `Dashboard`، `Monitor`، و`Packages` ببيانات حقيقية + شاشة الصلاحيات.
- **معيار القبول:** مطابقة أرقام استهلاك التطبيقات مع إعدادات النظام في Android، وعمل تنبيهات الباقة والاستهلاك غير المعتاد فعلياً.

### المرحلة `M3`: محرك الـ VPN الموحد — جدار الحماية ونواة التمرير (`Firewall Engine`)
- بناء `NetpilotVpnService` مع نواة `Userspace TCP/UDP Forwarder` (واستخراج الـ `UID` لـ API 26–28 وAPI 29+)، ووضع `Firewall-Only` (`addDisallowedApplication` للمسموحين دائماً، و`TCP RST`/`ICMP Unreachable` للمحظورين).
- تنفيذ `ForegroundAppTracker` (`UsageStatsManager` + `ScreenStateReceiver`) لحظر الخلفية لحظياً عبر الذاكرة (`ConcurrentHashMap`) دون إعادة بناء الـ `TUN`، مع `PackageAddedReceiver` لتنبيه التطبيقات الجديدة.
- ربط `FirewallScreen` (Whitelist مع استثناء الخدمات الأساسية / Blacklist + Wi-Fi / Mobile / Background).
- **معيار القبول:** حظر تطبيق فعلياً يمنع تحميله في المتصفح/التطبيق، وحظر الخلفية يمنعه عند الخروج منه ويعيده عند فتحه فوراً دون قطع اتصالات التطبيقات الأخرى.

### المرحلة `M4`: محرك تحديد السرعة (`Speed Shaper`)
- دمج `TokenBucket` المستقل للتحميل والرفع (`64 Kbps .. 20 Mbps`) داخل `Userspace TCP/UDP Forwarder`.
- ربط `SpeedControlScreen` (السلايدرات المستقلة + Presets + التبديل الفوري).
- **معيار القبول:** قياس سرعة فعلي (عبر تنزيل ملف أو اختبار سرعة حقيقي) يثبت التزام التنزيل والرفع بالحد المضبوط (مثلاً `512 Kbps` أو `1 Mbps`).

### المرحلة `M5`: الاستمرارية، الاختبار الشامل، والتلميع (`Boot, Battery, QA`)
- تفعيل واختبار `BootReceiver` عند إعادة تشغيل الجهاز + دليل `Battery Optimization`.
- اختبار زر **حذف كل سجلات الاستهلاك** والتحقق من خلو الجداول.
- مراجعة الأداء، استهلاك الذاكرة/البطارية، وتوثيق نتائج الاختبار.

### المرحلة `M6`: المحدّث الداخلي للتطبيق (`In-App OTA Updater`)
- قرار المالك المعتمد: إضافة ميزة التحقق من التحديثات وتنزيل ملف الـ `APK` وتثبيته من داخل التطبيق عبر **GitHub Releases** (مجاناً 100% — اتصال **قراءة فقط Read-Only** لملف `version.json` وملف الـ `APK` بدون إرسال أي بيانات عن المستخدم أو جهازه، كاستثناء صريح ومحدود في ميثاق الخصوصية).
- **نظام ترقيم الإصدارات المعتمد (`Versioning`):**
  - الصيغة: `MAJOR.MINOR.PATCH` حيث يبدأ من `1.0.0` حتى `1.0.99` ثم ينتقل إلى `1.1.0` حتى `1.1.99` ثم `1.2.0` وهكذا (`PATCH` من `0` إلى `99` فقط).
  - معادلة `versionCode` لضمان التزايد الصارم في أندرويد: `versionCode = major * 10000 + minor * 100 + patch` (مثال: `1.0.0` ⇐ `10000`، `1.0.99` ⇐ `10099`، `1.1.0` ⇐ `10100`، `1.2.0` ⇐ `10200`).
- إضافة صلاحية `REQUEST_INSTALL_PACKAGES`، ودعم `FileProvider` + `PackageInstaller` لتثبيت التحديث بموافقة المستخدم مع الحفاظ على التوقيع الموحّد (`Release Keystore`) وبيانات `Room`.
- إضافة زر **"التحقق من التحديثات"** في شاشة الإعدادات مع عرض رقم الإصدار الحالي، وملاحظات الإصدار، وشريط تقدم التنزيل.
- **معيار القبول:** اختبار تثبيت نسخة أقدم (`1.0.0` / `versionCode = 10000`) ثم تحديثها لنسخة أحدث (`1.0.1` / `versionCode = 10001`) عبر الـ `In-App Updater` مع بقاء قواعد جدار الحماية والباقات وسجلات الاستهلاك سليمة.

---

## 2) مصفوفة الاختبار الفعلي (`Verification Matrix`)

| الوظيفة | نوع الاختبار | كيف نتحقق أنها حقيقية 100%؟ |
|---|---|---|
| **حسابات الباقة والدورات** | Unit Test | اختبار شهور 28/29/30/31، التوقع اليومي، وعدم تكرار التنبيه |
| **Token Bucket** | Unit Test | محاكاة تدفق بايتات والتحقق من عدم تجاوز `rateBytesPerSec` |
| **مراقبة الاستهلاك** | Real Device (`adb`) | مقارنة أرقام التطبيق لـ YouTube/Chrome مع `Settings -> Network -> App data usage` |
| **استهلاك الخلفية** | Real Device (`adb`) | تشغيل تحميل في الخلفية والتحقق من ظهوره في عمود `خلفية` |
| **جدار الحماية (Wi-Fi / Mobile)** | Real Device (`adb`) | حظر متصفح على Wi-Fi والتأكد من فشل فتح الصفحات، ثم السماح على Mobile والتأكد من عمله |
| **حظر الخلفية** | Real Device (`adb`) | تفعيل حظر الخلفية لتطبيق، الخروج منه، التحقق من انقطاع اتصاله، ثم فتحه وعودته فوراً |
| **تحديد السرعة** | Real Device (`adb`) | ضبط `1 Mbps` للتحميل و`256 Kbps` للرفع والتحقق عبر قياس سرعة فعلي |
| **البدء عند الإقلاع** | Real Device (`adb`) | تنفيذ `adb reboot` (وليس `am broadcast BOOT_COMPLETED` المحمي بدون روت) والتأكد من عودة الخدمة |
| **الخصوصية وحذف السجلات** | Instrumented Test | التحقق من إفراغ `usage_snapshots` و`app_last_seen` وعدم وجود أي طلبات شبكة من التطبيق نفسه (باستثناء طلب قراءة التحديث اليدوي في `M6` عند طلبه) |
| **التحديث الداخلي (`M6`)** | Real Device (`adb`) | تثبيت نسخة برقم إصدار قديم، جلب التحديث من GitHub Releases، وتحديث الـ APK مع بقاء بيانات `Room` سليمة |
