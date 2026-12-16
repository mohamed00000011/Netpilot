# دراسة الجدوى والقيود التقنية على أندرويد بدون روت — `Netpilot` 🔍⚙️

> **القاعدة الحاكمة:** لا نَعِد بميزة لا يدعمها أندرويد بدون روت، ونوثق هنا كيف تعمل كل ميزة فعلياً وما هي حدود النظام.

---

## 1) مصفوفة الصلاحيات المطلوبة (Android 8.0 – 15)

| الصلاحية | الغرض الفعلي | طريقة المنح | ماذا يحدث إذا رفضها المستخدم؟ |
|---|---|---|---|
| `PACKAGE_USAGE_STATS` | قراءة `NetworkStatsManager` (استهلاك كل تطبيق + واجهة/خلفية) و `UsageStatsManager` (معرفة التطبيق النشط لحظر الخلفية) | شاشة إعدادات النظام (`Usage Access`) | تتوقف إحصائيات التطبيقات التاريخية وحظر الخلفية؛ نعرض بطاقة إرشادية واضحة لفتح الإعدادات |
| `BIND_VPN_SERVICE` (عبر `VpnService.prepare()`) | إنشاء نفق `TUN` محلي لتطبيق جدار الحماية وتحديد السرعة | نافذة موافقة النظام القياسية | يعمل التطبيق كمراقب استهلاك وباقات فقط؛ وتكون أزرار الجدار والسرعة موقوفة مع زر تفعيل واضح |
| `POST_NOTIFICATIONS` (Android 13+) | عرض إشعار الخدمة الدائم وتنبيهات الباقة والاستهلاك غير المعتاد | نافذة صلاحية وقت التشغيل | تعمل الخدمة لكن بدون تنبيهات مرئية للمستخدم |
| `RECEIVE_BOOT_COMPLETED` | تشغيل المراقبة واستعادة الـ VPN عند إعادة تشغيل الهاتف | تلقائية في المانيفست | يجب فتح التطبيق يدوياً بعد إعادة التشغيل (ملاحظة: Android يسمح باستئناف الـ VPN تلقائياً عبر خيار `Always-on VPN` في إعدادات النظام) |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` (Android 14+) | إبقاء خدمة المراقبة/الـ VPN حية في الخلفية | تلقائية في المانيفست مع إضافة `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="local_vpn_firewall_and_bandwidth_manager" />` الإلزامية في API 34+ | قد يوقف النظام الخدمة أو يرفض البناء في Android 14+ |
| `QUERY_ALL_PACKAGES` (Android 11+) | قراءة قائمة جميع التطبيقات المثبتة وأيقوناتها للمراقبة والجدار | تلقائية في المانيفست (مطلوبة لأدوات الجدار والمراقبة) | لن يرى `PackageManager` أغلب تطبيقات المستخدم في API 30+ |
| `INTERNET` | فتح السوكيتات المحمية داخل `Userspace Forwarder` لتمرير حركة تطبيقات المستخدم فقط، بالإضافة إلى قراءة ملفي التحديث (`version.json` والـ `APK`) من GitHub Releases عند طلب المستخدم اليدوي فقط (استثناء `M6`) | تلقائية في المانيفست (التطبيق لا يتصل بأي خادم آخر) | يفشل تمرير الإنترنت في `Shaper` وحظر الخلفية، ويفشل التحقق من التحديثات اليدوي |
| `REQUEST_INSTALL_PACKAGES` | السماح بفتح مثبّت النظام لتثبيت تحديث Netpilot الجديد الذي نزّله المستخدم يدوياً من داخل التطبيق (`M6`) | شاشة نظام «تثبيت تطبيقات غير معروفة» عبر `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` (يفحصها التطبيق بـ `PackageManager.canRequestPackageInstalls()`) | يُنزَّل التحديث لكن لا يُفتح مثبّت النظام؛ يظهر زر لفتح إعدادات السماح |
| `ACCESS_NETWORK_STATE` + `ACCESS_WIFI_STATE` | رصد نوع الشبكة الحالية (`Wi-Fi`/`Mobile`) والـ `SSID` | تلقائية في المانيفست | تتعطل مراقبة تبدّل الشبكات وربط الباقات |
| `READ_PHONE_STATE` (إلزامية في API 26–28، اختيارية في API 29+) | في Android 8–9 (`API 26–28`) يُشترط تمرير `subscriberId` حقيقي إلى `NetworkStatsManager` لقراءة بيانات الموبايل (`null` يُرجع أصفاراً). في API 29+ تُستخدم لقراءة أسماء الشرائح (`SubscriptionInfo`) لباقات الموبايل المتعددة | نافذة صلاحية وقت التشغيل | في API 26–28 بدونها تتوقف إحصائيات الموبايل ويظهر تنبيه في الشاشة؛ في API 29+ نكتفي بباقة موبايل عامة واحدة |
| `ACCESS_FINE_LOCATION` (اختياري؛ و`ACCESS_BACKGROUND_LOCATION` اختياري عند القراءة من الخلفية) | قراءة اسم شبكة الواي فاي (`SSID`) في Android 10–15 (يتطلب أيضاً تفعيل خدمة الموقع في النظام؛ `NEARBY_WIFI_DEVICES` وحدها لا تكفي لقراءة الـ `SSID`). يُقرأ الـ `SSID` عبر `ConnectivityManager.NetworkCallback` داخل الخدمة الحية وتُزال علامات التنصيص المحيطة | نافذة صلاحية وقت التشغيل | يتم التبديل بين باقات الواي فاي يدوياً أو تتبع باقة واي فاي واحدة عامة (`"<unknown ssid>"` يُعامل كواي فاي عام) |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | منع الشركات المصنعة (Xiaomi/Samsung/Oppo) من قتل الخدمة | نافذة نظام اختيارية | قد تتأخر التنبيهات أو تتوقف الخدمة بعد ساعات من إغلاق الشاشة |

---

## 2) الحقائق التقنية المهمة (بدون تجميل)

### أ) تعارض الـ VPN الوحيد في Android
- نظام أندرويد يسمح بتشغيل **تطبيق VPN واحد فقط** في نفس الوقت.
- **الأثر:** إذا قام المستخدم بتشغيل تطبيق VPN آخر (مثل ProtonVPN أو Cloudflare 1.1.1.1)، سيستدعي النظام `onRevoke()` في `NetpilotVpnService` ويوقفه.
- **الحل المعتمد:** التعامل مع `onRevoke()` بتحديث الحالة فوراً وإرسال إشعار محلي يوضح للمستخدم أن الـ VPN توقف بسبب تشغيل تطبيق VPN آخر.

### ب) استهلاك الشريحتين (Dual-SIM) في Android 8–15
- **في Android 8.0–9.0 (API 26–28):** تمرير `subscriberId = null` إلى `NetworkStatsManager.queryDetails(TYPE_MOBILE, ...)` يُرجع بيانات فارغة؛ لذا يلزم الحصول على `READ_PHONE_STATE` وقراءة `subscriberId` لكل شريحة نشطة عبر `SubscriptionManager` + `TelephonyManager.createForSubscriptionId(subId).subscriberId` (وهو ما يعطي فصلاً دقيقاً للشريحتين أيضاً).
- **في Android 10+ (API 29+):** منع النظام قراءة `IMSI (subscriberId)` للتطبيقات العادية، ويقبل `NetworkStatsManager` تمرير `subscriberId = null` لإجمالي الموبايل.
- **الحل الواقعي المدعوم لـ API 29+:**
  1. `NetworkStatsManager` يُرجع إجمالي استهلاك الموبايل داتا على الجهاز (`subscriberId = null`).
  2. نستخدم `SubscriptionManager.getActiveDataSubscriptionId()` لمراقبة أي شريحة نشطة حالياً للبيانات؛ وعند حدوث حدث `onActiveDataSubscriptionIdChanged` (أو في المزامنة الدورية)، نأخذ لقطة فورية ونحسب **الفروقات (Deltas)** من عدادات `TrafficStats` / `querySummaryForDevice` مقابل جدول `traffic_sync_cursors` في `Room` (مع كشف إعادة التشغيل `Boot`)، منسوبةً للشريحة النشطة وقت حدوث الاستهلاك!
  3. هذا يعطي تتبعاً حقيقياً ودقيقاً لكل شريحة بمجرد تثبيت التطبيق.

### ج) آخر وقت اتصال لكل تطبيق بالإنترنت
- `NetworkStatsManager` يجمّع البيانات في فترات (`Buckets`) مدتها غالباً ~ساعتين في النظام.
- **الحل المعتمد:**
  - عندما يكون `NetpilotVpnService` مفعلاً: يسجل المحرك التوقيت الفعلي بالثانية (`epochMillis`) عند مرور أي حزمة تخص الـ `UID` ويخزنه في `Room`.
  - عندما يكون الـ VPN مطفأً: نعتمد على أحدث `bucket.endTimeStamp` غير صفري من `NetworkStatsManager` ونعرض بوضوح أنه تقريبي.

### د) استهلاك الـ Hotspot (نقطة الاتصال) والـ Tethering
- على أجهزة أندرويد غير المروتة، حركة بيانات الأجهزة المتصلة بالـ Hotspot لا تمر عبر `VpnService` الخاص بالتطبيق، كما أن `NetworkStatsManager` يسجلها غالباً تحت `UID_TETHERING` (`-5`) في إجمالي الجهاز.
- **القرار:** نعرض استهلاك الـ Tethering في قائمة المراقبة كعنصر مستقل إذا وُجد في `NetworkStatsManager`، ولا ندّعي إمكانية تحديد سرعته أو حجبه بدون روت.

### هـ) تجنب مضاعفة عدّ الاستهلاك اللحظي (`Double Counting`) مع `VpnService`
- على بعض إصدارات أندرويد، قد تشمل دالة `TrafficStats.getTotalRxBytes()` كلاً من الواجهة الفيزيائية (`wlan0`/`rmnet0`) وواجهة النفق (`tun0`) معاً، مما يضاعف رقم السرعة اللحظية.
- **الحل المعتمد:** عند تشغيل الـ VPN في وضع التوجيه الكامل (`Shaper Mode`)، تُقرأ السرعة اللحظية وإجمالي الجلسة الحالية مباشرة من عدادات المحرك الداخلية (`AtomicLong`) لتفادي أي مضاعفة، بينما يُستخدم فرق `TrafficStats` منذ بدء الـ VPN عند إيقاف الـ VPN أو في وضع التمرير السريع (`Firewall-Only Mode`). يُعاد تصفير عداد الجلسة عند كل تشغيل جديد للـ VPN.

### و) تحديد السرعة على مستوى كل تطبيق vs الجهاز بالكامل
- المتطلب الأساسي هو تحديد سرعة التحميل والرفع **للموبايل بالكامل** (`Global Throttle`)؛ وهذا مدعوم بدقة عالية عبر `Token Bucket` داخل محرك `VpnService` المحلي.
- المعمارية تسمح مستقبلاً بإضافة حد سرعة لكل تطبيق بسهولة دون تغيير الهيكل.

### ز) التطبيقات المشتركة في نفس المعرف (`Shared UIDs`)
- بعض تطبيقات النظام تتشارك في نفس الـ `UID` (مثل `android.uid.system` / `1000`). ولأن `VpnService` يفلتر على مستوى الـ `UID`، فإن أي قاعدة جدار حماية تُطبَّق على `UID` مشترك تسري على كل الحزم التابعة له.
- **الحل المعتمد:** تجميع الحزم ذات الـ `UID` المشترك في المراقبة تحت معرف موحد (`"uid:$uid"`) لمنع تضاعف الأرقام، وفي وضع `Firewall-Only` لا يُمرَّر `addDisallowedApplication(pkg)` إلا إذا كانت **جميع** الحزم المشتركة في نفس الـ `UID` مسموحةً دائماً، مع إظهار تنبيه واضح للمستخدم في شاشة جدار الحماية بأن التعديل يشمل مجموعة النظام المشتركة.

### ح) المحدّث الداخلي (`In-App OTA Updater` — `M6`)
- **قراءة فقط ويدوية:** لا يوجد أي فحص تلقائي في الخلفية؛ يبدأ الطلب فقط بضغط المستخدم على «التحقق من التحديثات». تُقرأ `version.json` من `BuildConfig.UPDATE_MANIFEST_URL` (رابط GitHub Releases) ثم تُنزَّل النسخة الجديدة من الـ `APK` إلى `cacheDir/updates/netpilot-update.apk` بعد حذف أي ملفات تحديث قديمة، مع التحقق من `SHA-256` إذا كان موجوداً في `version.json` وقبول الروابط فقط عبر `HTTPS` ومن نطاقات GitHub Releases الموثوقة (`github.com` / `objects.githubusercontent.com` / `release-assets.githubusercontent.com`) مع فحص كل إعادة توجيه (`Redirect`) يدوياً.
- **التثبيت بموافقة المستخدم:** لا تثبيت صامت؛ يُمرَّر ملف الـ APK عبر `androidx.core.content.FileProvider` (مسار `cache-path="updates/"`) إلى مثبّت النظام مع `FLAG_GRANT_READ_URI_PERMISSION`. إذا لم يكن `REQUEST_INSTALL_PACKAGES` ممنوحاً يُفتح `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES`، وبعد منحه يُفتح مثبّت النظام.
- **التوقيع والحفاظ على البيانات:** يجب أن تُبنى كل الإصدارات المنشورة بنفس `Release Keystore` (اختياري عبر `keystore.properties` في جذر المشروع) حتى يقبل أندرويد التحديث فوق النسخة القديمة وتحتفظ بيانات `Room` (قواعد الجدار والباقات والسجلات) بكل سلامتها.

---

## 3) مكونات `AndroidManifest.xml` الإلزامية
- **خدمة الـ VPN (`NetpilotVpnService`):**
  - `android:permission="android.permission.BIND_VPN_SERVICE"`
  - `android:foregroundServiceType="specialUse"`
  - `<intent-filter><action android:name="android.net.VpnService" /></intent-filter>`
  - `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="local_vpn_firewall_and_bandwidth_manager" />`
- **المستقبلات الثابتة (`Static Receivers` في المانيفست):**
  - `BootReceiver`: `android.intent.action.BOOT_COMPLETED`، `android.intent.action.QUICKBOOT_POWERON`، `android.intent.action.MY_PACKAGE_REPLACED`، و`android.intent.action.LOCKED_BOOT_COMPLETED` (بـ `android:directBootAware="true"`؛ يُتجاهل الحدث الأخير قبل فتح قفل الجهاز لأن إعدادات التطبيق مشفّرة، ثم يُنفَّذ الاستئناف الحقيقي عند `BOOT_COMPLETED` بعد الفتح).
  - `PackageAddedReceiver`: `android.intent.action.PACKAGE_ADDED` و`android.intent.action.PACKAGE_REMOVED` مع `<data android:scheme="package" />`.
- **المستقبلات الديناميكية (تُسجل داخل `NetpilotVpnService`):**
  - `ScreenStateReceiver` (`ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF`) و`ConnectivityManager.NetworkCallback`.
- **مزوّد الملفات (`FileProvider`) للمحدّث الداخلي `M6`:**
  - `androidx.core.content.FileProvider` مع `android:authorities="${applicationId}.fileprovider"` و`android:exported="false"` و`android:grantUriPermissions="true"`، و`res/xml/file_paths.xml` يحتوي `<cache-path name="updates" path="updates/" />` لمشاركة ملف الـ APK المُنزَّل مع مثبّت النظام فقط عبر `FLAG_GRANT_READ_URI_PERMISSION`.
