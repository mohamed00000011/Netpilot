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
| `ACCESS_FINE_LOCATION` (اختياري) | قراءة اسم شبكة الواي فاي (`SSID`) في Android 10–15 (يتطلب أيضاً تفعيل خدمة الموقع في النظام). يُقرأ الـ `SSID` عبر `WifiManager.connectionInfo` وتُزال علامات التنصيص المحيطة | نافذة صلاحية وقت التشغيل | يتم التبديل بين باقات الواي فاي يدوياً أو تتبع باقة واي فاي واحدة عامة (`"<unknown ssid>"` يُعامل كواي فاي عام) |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | منع الشركات المصنعة (Xiaomi/Samsung/Oppo) من قتل الخدمة | نافذة نظام اختيارية | قد تتأخر التنبيهات أو تتوقف الخدمة بعد ساعات من إغلاق الشاشة |

---

## 2) الحقائق التقنية المهمة (بدون تجميل)

### أ) تعارض الـ VPN الوحيد في Android
- نظام أندرويد يسمح بتشغيل **تطبيق VPN واحد فقط** في نفس الوقت.
- **الأثر:** إذا قام المستخدم بتشغيل تطبيق VPN آخر (مثل ProtonVPN أو Cloudflare 1.1.1.1)، سيستدعي النظام `onRevoke()` في `NetpilotVpnService` ويوقفه.
- **الحل المعتمد:** التعامل مع `onRevoke()` بتحديث الحالة فوراً وإرسال إشعار محلي يوضح للمستخدم أن الـ VPN توقف بسبب تشغيل تطبيق VPN آخر.

### ب) استهلاك الشريحتين (Dual-SIM) في Android 8–15
- **في Android 8.0–9.0 (API 26–28):** تمرير `subscriberId = null` إلى `NetworkStatsManager.queryDetails(TYPE_MOBILE, ...)` يُرجع بيانات فارغة؛ لذا يلزم الحصول على `READ_PHONE_STATE` وقراءة `subscriberId` لكل شريحة نشطة عبر `SubscriptionManager` + `TelephonyManager.createForSubscriptionId(subId).subscriberId` (v1.0.7: يُنفَّذ هذا فعلياً في `SystemUsageCollector` لكل شريحة نشطة ويُحفظ الاستهلاك بمعرف `SUB_<subId>`، وهو ما يعطي فصلاً دقيقاً للشريحتين أيضاً).
- **في Android 10+ (API 29+):** منع النظام قراءة `IMSI (subscriberId)` للتطبيقات العادية، ويقبل `NetworkStatsManager` تمرير `subscriberId = null` لإجمالي الموبايل.
- **الحد الفعلي المنفذ في API 29+ (موثّق بصدق من v1.0.7):**
  1. `NetworkStatsManager` يُرجع إجمالي استهلاك الموبايل داتا على الجهاز (`subscriberId = null`) ولا يمكن تقسيمه تاريخياً بين شريحتين.
  2. لذلك يُنسب استهلاك نافذة المزامنة كاملةً إلى معرف الشريحة النشطة وقت المزامنة فقط (`SUB_<activeSubscriptionId>`). إذا كانت هناك باقات لشريحتين مختلفتين فستُحسب البيانات في باقة الشريحة النشطة عند المزامنة، ولا يُدّعى فصل دقيق للتاريخ السابق للمزامنة.
  3. جدول `traffic_sync_cursors` يحفظ أوقات آخر مزامنة لكل شبكة (ويُستخدم لتحديد نافذة القراءة)، ولا تُستخدم فروقات عدادات لعزو البايتات إلى الشرائح.
- **الواي فاي حسب الـ `SSID`:** نفس المبدأ؛ الحاويات تُستبدل كاملة وتحمل الـ `SSID` النشط وقت المزامنة، فإذا تغيّر الـ `SSID` داخل الحاوية نُسبت بايتات تلك الحاوية كلها إلى الـ `SSID` الأحدث عند إعادة الكتابة.

### ج) آخر وقت اتصال لكل تطبيق بالإنترنت
- `NetworkStatsManager` يجمّع البيانات في فترات (`Buckets`) مدتها غالباً ~ساعتين في النظام.
- **الحل المعتمد:** نعتمد على أحدث `bucket.endTimeStamp` (مقيداً بـ `nowMs`) من `NetworkStatsManager` أثناء المزامنة الدورية ونحفظه في `app_last_seen` (`SOURCE_SYSTEM_BUCKET`) مع عرض زمن نسبي واضح للمستخدم.

### د) استهلاك الـ Hotspot (نقطة الاتصال) والـ Tethering
- على أجهزة أندرويد غير المروتة، حركة بيانات الأجهزة المتصلة بالـ Hotspot لا تمر عبر `VpnService` الخاص بالتطبيق، كما أن `NetworkStatsManager` يسجلها غالباً تحت `UID_TETHERING` (`-5`) في إجمالي الجهاز.
- **القرار:** نعرض استهلاك الـ Tethering في قائمة المراقبة كعنصر مستقل إذا وُجد في `NetworkStatsManager`، ولا ندّعي إمكانية تحديد سرعته أو حجبه بدون روت.
- **التنفيذ:** بعض الأجهزة تعيد التطبيقات في `queryDetails()` وتستبعد `UID_TETHERING` منها أو تعيد جزءاً فقط من بايتاتها رغم وجود الإجمالي الحقيقي في `querySummary()`. لذلك يقارن `SystemUsageCollector` دائماً بين نتيجتي الاستعلامين لنفس النافذة (عبر `UsageSampleReconciler.reconcileDeficit`) ويضيف أي عجز `(summary - details)` لكل `UID` (سواء كان غائباً تماماً أو ناقصاً في `queryDetails()` مثل `-5`) بدون مضاعفة، ويوزّع كل Bucket متقاطع من `NetworkStatsManager` بنسبة تداخله داخل `[startMs, nowMs)` على حاويات الساعتين الثابتة (`UsageSyncWindow.prorateToBuckets`) حتى لا تتضاعف بايتات الحاوية العابرة للحدود. عند تقسيم النافذة إلى شرائح زمنية يُسقَّف مجموع عجز الشرائح لكل `UID` بسقف العجز الكلي من `querySummary()` (عبر `UsageSampleReconciler.applyDeficitBudget`) حتى لا يتجاوز المجموع العجز الحقيقي، وأي فشل أثناء قراءة ملخص شريحة يُرجع `null` فيُبطل نجاح النافذة ويُبقي مؤشر المزامنة لإعادة المحاولة بدل تقديم ملخص جزئي.

### هـ) تجنب مضاعفة عدّ الاستهلاك اللحظي (`Double Counting`) مع `VpnService`
- على بعض إصدارات أندرويد، قد تشمل دالة `TrafficStats.getTotalRxBytes()` كلاً من الواجهة الفيزيائية (`wlan0`/`rmnet0`) وواجهة النفق (`tun0`) معاً، مما يضاعف رقم السرعة اللحظية.
- **الحل المعتمد (v1.0.7):** عند تشغيل الـ VPN مع تفعيل تحديد السرعة (كل حركة التطبيقات تمر عبر `tun0`)، تُقرأ السرعة اللحظية من عدادات المحرك الداخلية `EngineTrafficCounters` (`AtomicLong` للتحميل والرفع تُحدَّث في `TunForwarder` عند تسليم بايتات التطبيق فقط، بلا احتساب إعادة إرسال TCP) لتفادي أي مضاعفة. يُستخدم فرق `TrafficStats` عند إيقاف الـ VPN أو في وضع جدار الحماية فقط (تحديد السرعة متوقف، لأن `tun0` لا يحمل حينها إلا الحزم المحظورة). يُعاد تصفير العدادات عند كل تشغيل جديد للـ VPN، وعند تبديل المصدر يُصفَّر خط الأساس فلا تظهر قفزة في القراءة.

### و) تحديد السرعة على مستوى كل تطبيق vs الجهاز بالكامل
- المتطلب الأساسي هو تحديد سرعة التحميل والرفع **للموبايل بالكامل** (`Global Throttle`)؛ وهذا مدعوم بدقة عالية عبر `Token Bucket` داخل محرك `VpnService` المحلي.
- المعمارية تسمح مستقبلاً بإضافة حد سرعة لكل تطبيق بسهولة دون تغيير الهيكل.

### ز) التطبيقات المشتركة في نفس المعرف (`Shared UIDs`)
- بعض تطبيقات النظام تتشارك في نفس الـ `UID` (مثل `android.uid.system` / `1000`). ولأن `VpnService` يفلتر على مستوى الـ `UID`، فإن أي قاعدة جدار حماية تُطبَّق على `UID` مشترك تسري على كل الحزم التابعة له.
- **الحل المعتمد:** تجميع الحزم ذات الـ `UID` المشترك في المراقبة تحت معرف موحد (`"uid:$uid"`) لمنع تضاعف الأرقام، وفي وضع `Firewall-Only` لا يُمرَّر `addDisallowedApplication(pkg)` إلا إذا كانت **جميع** الحزم المشتركة في نفس الـ `UID` مسموحةً دائماً.

### ح) المحدّث الداخلي (`In-App OTA Updater` — `M6`)
- **فحص صامت بفاصل 15 دقيقة في الذاكرة + قراءة يدوية فقط:** لا يوجد أي فحص دوري في الخلفية ولا من `Application`/`BootReceiver`/Workers؛ يجري طلب `version.json` تلقائياً عند فتح واجهة التطبيق (`MainActivity`) وعند العودة للرئيسية، ثم لا يُعاد الطلب قبل مرور 15 دقيقة من آخر فحص ناجح (`lastSuccessfulCheckAtMs` في الذاكرة فقط، بلا أي تخزين في `Room` أو `DataStore`)، ويُعاد تلقائياً بعد فشل الشبكة، وأي طلب آخر يبدأ فقط بضغط المستخدم على «التحقق من التحديثات». تُقرأ `version.json` من `BuildConfig.UPDATE_MANIFEST_URL` (رابط GitHub Releases) ثم تُنزَّل النسخة الجديدة من الـ `APK` إلى `cacheDir/updates/netpilot-update.apk` بعد حذف أي ملفات تحديث قديمة، مع التحقق الإلزامي من `SHA-256` الموجود في `version.json` ورفض أي بيان بدون بصمة صالحة وقبول الروابط فقط عبر `HTTPS` ومن نطاقات GitHub Releases الموثوقة (`github.com` / `objects.githubusercontent.com` / `release-assets.githubusercontent.com`) مع فحص كل إعادة توجيه (`Redirect`) يدوياً.
- **التثبيت بموافقة المستخدم والاستثناء المؤقت لمثبّت وفاحص الأمان:** لا تثبيت صامت؛ يُمرَّر ملف الـ APK عبر `androidx.core.content.FileProvider` (مسار `cache-path="updates/"`) إلى مثبّت النظام مع `FLAG_GRANT_READ_URI_PERMISSION`. إذا لم يكن `REQUEST_INSTALL_PACKAGES` ممنوحاً يُفتح `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES`، وبعد منحه يُفتح مثبّت النظام. وبما أن مثبّت أندرويد وخدمات فحص الأمان في أنظمة الشركات المصنّعة (مثل `com.miui.packageinstaller` و`com.miui.guardprovider` و`com.miui.securitycenter` و`com.google.android.packageinstaller` و`com.android.packageinstaller` وغيرها، والتي تُكتشف ديناميكياً عبر `PackageManager` وبصلاحية `PACKAGE_VERIFICATION_AGENT` وبصلاحية `INSTALL_PACKAGES` وعبر `queryIntentActivities` لمعالج تثبيت الـ APK الفعلي على الجهاز) تُجري فحصاً عبر الإنترنت (`Scanning...`) قبل إتمام التثبيت، يُفعِّل التطبيق عبر `TemporaryInstallerBypass` سماحاً مؤقتاً في الذاكرة فقط لهذه الحزم قبل فتح المثبّت (مع انتظار إعادة بناء النفق عبر `NetpilotVpnService` حتى تمر مباشرة دون حظر أو حظر خلفية أو تقييد سرعة)، ودون أي تعديل على قواعد `firewall_rules` المحفوظة في `Room`؛ ثم يُزال الاستثناء تلقائياً ويعود الحظر الأصلي فور إتمام التحديث (إعادة تشغيل العملية بـ `ACTION_MY_PACKAGE_REPLACED`) أو عند العودة إلى التطبيق بعد إغلاق المثبّت أو إيقاف الـ VPN أو بعد مهلة أمان قصوى (3 دقائق)، كما يُفضَّل في `AppUpdateManager.findUnderlyingNetwork()` اختيار الشبكة الفعلية المتحقَّق منها (`NET_CAPABILITY_VALIDATED`).
- **التوقيع والحفاظ على البيانات:** يجب أن تُبنى كل الإصدارات المنشورة بنفس `Release Keystore` (اختياري عبر `keystore.properties` في جذر المشروع) حتى يقبل أندرويد التحديث فوق النسخة القديمة وتحتفظ بيانات `Room` (قواعد الجدار والباقات والسجلات) بكل سلامتها.

---

## 3) مكونات `AndroidManifest.xml` الإلزامية
- **خدمة الـ VPN (`NetpilotVpnService`):**
  - `android:permission="android.permission.BIND_VPN_SERVICE"`
  - `android:foregroundServiceType="specialUse"`
  - `<intent-filter><action android:name="android.net.VpnService" /></intent-filter>`
  - `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="local_vpn_firewall_and_bandwidth_manager" />`
- **المستقبلات الثابتة (`Static Receivers` في المانيفست):**
  - `BootReceiver`: `android.intent.action.BOOT_COMPLETED`، `android.intent.action.QUICKBOOT_POWERON`، و`android.intent.action.MY_PACKAGE_REPLACED` (يتحقق برمجياً من قائمة الإجراءات المسموحة ويتجاهل أي Intent غير مصرح به).
  - `PackageAddedReceiver`: `android.intent.action.PACKAGE_ADDED` و`android.intent.action.PACKAGE_REMOVED` مع `<data android:scheme="package" />` (يتحقق من حالة الحزمة عبر `PackageManager` قبل التحديث أو الحذف).
  - `NewNetworkSpeedActionReceiver`: `android:exported="false"` بدون Intent Filter؛ لحفظ قاعدة «بدون حدود» من إشعار الشبكة الجديدة (v1.0.13).
  - `WifiDropGuardActionReceiver`: `android:exported="false"` بدون Intent Filter؛ لأزرار إشعار حارس انقطاع الواي فاي (v1.0.14).
- **بلاط الإعدادات السريعة (`Quick Settings Tile` — v1.0.12):**
  - `NetpilotTileService`: `android:permission="android.permission.BIND_QUICK_SETTINGS_TILE"` و`android:exported="true"` مع `<intent-filter><action android:name="android.service.quicksettings.action.QS_TILE" /></intent-filter>`.
  - على Android 14+ (`API 34+`)، يُستخدم `startActivityAndCollapse(PendingIntent)` بدلاً من النسخة المهملة `startActivityAndCollapse(Intent)` عند فتح `MainActivity` لطلب إذن VPN.
- **ودجت الشاشة الرئيسية (`AppWidgetProvider` — v1.0.12):**
  - `NetpilotWidgetProvider`: `android:exported="false"` مع `<intent-filter><action android:name="android.appwidget.action.APPWIDGET_UPDATE" /></intent-filter>` و`<meta-data android:name="android.appwidget.provider" android:resource="@xml/netpilot_widget_info" />`.
  - زر التشغيل/الإيقاف في الودجت يستخدم `PendingIntent.getBroadcast` لإجراء داخلي صريح موجّه إلى `NetpilotWidgetProvider` (`exported = false`) أو يفتح `MainActivity` مباشرة إذا لم يكن إذن `VpnService.prepare` ممنوحاً.
- **المستقبلات الديناميكية (تُسجل داخل `NetpilotVpnService`):**
  - `ScreenStateReceiver` (`ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF`) و`ConnectivityManager.NetworkCallback`.
- **مزوّد الملفات (`FileProvider`) للمحدّث الداخلي `M6`:**
  - `androidx.core.content.FileProvider` مع `android:authorities="${applicationId}.fileprovider"` و`android:exported="false"` و`android:grantUriPermissions="true"`، و`res/xml/file_paths.xml` يحتوي `<cache-path name="updates" path="updates/" />` لمشاركة ملف الـ APK المُنزَّل مع مثبّت النظام فقط عبر `FLAG_GRANT_READ_URI_PERMISSION`.

---

## 4) تيسير الصلاحيات وربط الباقات بالشبكة (v1.0.9)
- **حدود بدون روت:** لا يمكن منح أي صلاحية برمجياً؛ الإعداد السريع يفتح فقط نوافذ النظام الرسمية بالترتيب: `POST_NOTIFICATIONS` (Android 13+)، `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (نافذة الموافقة المباشرة)، `VpnService.prepare()` (نافذة موافقة الـ VPN)، ثم `Settings.ACTION_USAGE_ACCESS_SETTINGS` عند الحاجة. إذا رفض المستخدم خطوة ينتقل الإعداد للخطوة التالية وتبقى البطاقة ظاهرة للصلاحيات الناقصة.
- **التشغيل التلقائي:** `VpnService.prepare(context) == null` تعني أن موافقة الـ VPN ممنوحة مسبقاً. عند فتح التطبيق مع تفعيل «التشغيل التلقائي» وعدم إيقاف المستخدم للحماية يدوياً في نفس الجلسة تُستدعى خدمة الحماية تلقائياً؛ لا يُحفظ أي علم إضافي في `DataStore`.
- **ربط الباقة بالشبكة:** قراءة `SSID` تتطلب `ACCESS_FINE_LOCATION` وخدمة الموقع مفعّلة (وإلا يبقى الحقل فارغاً ويُطلب من المستخدم إدخاله أو اختيار «كل شبكات الواي فاي»). معرّف الشريحة `SUB_<id>` يتطلب `READ_PHONE_STATE`؛ عند رفض الإذن يبقى الحقل فارغاً ويُمنع حفظ باقة مرتبطة بشبكة محددة. لا يُدّعى فصل تاريخي دقيق بين شبكات واي فاي داخل نفس حاوية الساعتين؛ الربط يمنع احتساب لقطات المعرّفات الأخرى أو الفارغة فقط.
- **تبدّل الشبكة:** `NetpilotVpnService` يستمع إلى `NetworkCallback` ويحدّث لقطة قواعد الجدار ويعيد بناء النفق عند تغيّر قائمة التطبيقات المستثناة أو DNS/IPv6؛ `MonitorViewModel` و`DashboardViewModel` يستمعان أيضاً لتغيّر الشبكة لتحديث البيانات والاسم فوراً.

### ط) التطبيقات المستنسخة والملفات الثانوية (`Work / Clone Profiles` — v1.0.14)
- **المراقبة:** يقرأ `AppCatalogProvider` تطبيقات الملفات المرتبطة عبر `UserManager.userProfiles` و`LauncherApps.getActivityList(null, profile)`، ويربط `uid >= 100_000` بهويته الحقيقية وشارة «مستنسخ»؛ وإذا منعت واجهة الشركة المصنعة كشف اسم الحزمة في الملف الثانوي، يُعرض باسم واضح «تطبيق مستنسخ / ملف ثانوي» بدلاً من «تطبيق محذوف».
- **قيد `VpnService` لكل مستخدم في الجدار (بصدق وشفافية):** في Android بدون روت يعمل `VpnService` على مستوى ملف المستخدم (`UserHandle`) الذي شغّل الخدمة. لذلك تظهر التطبيقات المستنسخة وتُحسب في المراقبة، أما التحكم الفعلي في حركة الشبكة عبر `VpnService` فيسري على تطبيقات نفس الملف الذي يعمل فيه `Netpilot` (ما لم يُثبّت ويُفعّل داخل الملف الثانوي نفسه).
- **شمول التطبيقات:** جميع تطبيقات المستخدم والنظام التي تملك إذن `android.permission.INTERNET` تظهر في المراقبة وجدار الحماية دون استثناء، ولا يُستبعد إلا التطبيق الذي لا يملك إذن `INTERNET` أصلاً.
