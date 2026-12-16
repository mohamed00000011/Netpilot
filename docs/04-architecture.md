# المعمارية التقنية — `Netpilot` 🏗️

---

## 1) النمط المعماري (Clean Architecture + MVVM)
يُبنى التطبيق بفصل صارم للطبقات لضمان قابلية الاختبار، نقاء منطق الحسابات، وسهولة الصيانة:

```
com.netpilot.app
├── domain/                  # Kotlin نقي 100% (بلا Android SDK أو Compose)
│   ├── model/               # AppUsageSummary, DataPackage, FirewallRule, NetworkSpeedRule, SpeedPreset, UpdateInfo
│   ├── engine/              # TokenBucket, PackageCalculator, PackageAttribution, AnomalyDetector, UsageWindowAggregator, FirewallPolicy
│   └── repository/          # Interfaces فقط (UsageRepository, FirewallRepository, PackageRepository, SpeedRepository, NetworkSpeedRuleRepository, SettingsRepository)
│
├── data/                    # تطبيق الواجهات + مصادر البيانات المحلية
│   ├── local/db/            # NetpilotDatabase (Room), Entities, DAOs
│   ├── local/prefs/         # SettingsDataStore (إعدادات السرعة، الوضع العام، آخر مسح)
│   ├── system/              # SystemUsageCollector, TrafficStatsSampler, AppCatalogProvider, NetworkStateProvider, PermissionHelper
│   ├── update/              # AppUpdateManager, UpdateStateHolder
│   └── repository/          # Implementations + TrafficSyncManager + NetworkSpeedCoordinator
│
├── service/                 # خدمات أندرويد الخلفية
│   ├── vpn/                 # NetpilotVpnService, TunForwarder, TokenBucketTrafficShaper, ForegroundAppTracker, ConnectionUidResolver
│   ├── worker/              # TrafficSyncWorker (WorkManager كل 15 دقيقة + فحص الشذوذ + تنظيف الاحتفاظ)
│   ├── receiver/            # BootReceiver, ScreenStateReceiver, PackageAddedReceiver, FirewallAlertActionReceiver, NewNetworkSpeedActionReceiver, WifiDropGuardActionReceiver
│   ├── tile/                # NetpilotTileService (Quick Settings Tile في شريط النظام)
│   ├── widget/              # NetpilotWidgetProvider (ودجت الشاشة الرئيسية)
│   └── notification/        # NotificationHelper (قنوات: vpn_status [MIN] و alerts [DEFAULT])
│
└── ui/                      # Jetpack Compose + Material 3 + ViewModels
    ├── theme/               # Color, Theme, Type (دعم RTL والوضعين الفاتح والداكن)
    ├── navigation/          # MainScaffold, TopLevelDestination (BottomNavigationBar + SnackbarHost)
    ├── dashboard/           # الشاشة الرئيسية
    ├── monitor/             # شاشة مراقبة الاستهلاك + سارقي الخلفية
    ├── speed/               # شاشة التحكم في السرعة + قواعد الشبكات
    ├── firewall/            # شاشة جدار الحماية
    ├── packages/            # شاشة إدارة الباقات
    ├── settings/            # شاشة الإعدادات والخصوصية وحذف السجلات والتحديثات
    └── components/          # NetpilotComponents, CategoryFilterRow
```

---

## 2) تدفق البيانات الرئيسي (Data Flow)

### أ) المراقبة والتقارير (`Monitor` + `Packages`) — منع مضاعفة العدّ
1. `TrafficSyncWorker` (كل 15 دقيقة عبر `WorkManager`) أو فتح المستخدم للشاشة أو حدث تغيير الشبكة يستدعي `TrafficSyncManager` (مسار كتابة وحيد محمي بـ `Mutex` لمنع مضاعفة العدّ).
2. يستخدم `TrafficSyncManager` آلية **Bucket-Aligned Upsert** مع `SystemUsageCollector` (`NetworkStatsManager.queryDetails()` + `querySummary()` للمفقودين) بحدود محاذاة للـ Epoch (`from = max(alignBucketStart(lastSyncMs), logs_cleared_at_ms)`، مع تفريع API 26–28 لقراءة `subscriberId` لكل شريحة): تُوزَّع البايتات داخل الحاويات المتقاطعة بنسبة تداخلها مع حاويات الساعتين الثابتة، وتُحول المعرفات المشتركة أو السالبة إلى مفتاح موحد `"uid:$uid"`.
3. `TrafficSyncManager` لا يحسب فروقات عدادات؛ استهلاك الباقات (`data_packages.trackedDeltaBytes`) يُعاد حسابه في كل مزامنة بجمع `usage_snapshots` المطابقة لنوع الشبكة ومعرّفها خلال الدورة الحالية عبر `PackageAttribution.sumBytes` (مع إضافة `initialUsedBytes` في الدورة الأولى فقط وفق `docs/02-requirements.md`). في API 26–28 تُقرأ بيانات الموبايل لكل شريحة عبر `subscriberId` وتُحفظ بمعرف `SUB_<subId>`؛ في API 29+ تُنسب النافذة كاملةً إلى الشريحة النشطة وقت المزامنة (حد موثق في `docs/03-android-feasibility.md` §ب).
4. عرض الاستهلاك (`UsageRepository.queryUsage`) يتم عبر `UsageWindowAggregator` مع تمرير `nowMs` الصريح لتوزين الحاويات الجارية والتاريخية دون مضاعفة العدّ عند حدود النطاق (v1.0.7 / التدقيق العميق).
5. طبقة `domain/` (`PackageCalculator`، `PackageAttribution`، `AnomalyDetector`) تحسب:
   - المتبقي من كل باقة، المتوسط اليومي، وتاريخ الانتهاء المتوقع.
   - الاستهلاك غير المعتاد لإرسال إشعار محلي فوري (مع فترة تهدئة 6 ساعات).
6. `ViewModel` يعرض `StateFlow` جاهزاً لـ `Jetpack Compose` (قائمة مرتبة تنازلياً من الأعلى للأقل).

### ب) التحكم في السرعة وجدار الحماية (`VpnService`)
1. عند تفعيل **جدار الحماية** أو **محدد السرعة**، يستدعي التطبيق `NetpilotVpnService`.
2. عند تعديل أي قاعدة جدار أو سرعة في الواجهة:
   - تُحفظ في `Room` / `DataStore`.
   - يُرسل تحديث فوري عبر `StateFlow` أو `Intent` إلى `NetpilotVpnService` لتحديث الذاكرة (`ConcurrentHashMap` / `AtomicLong`) بدون إعادة تشغيل الخدمة إذا لم تتغير قائمة `addDisallowedApplication`.
3. `ConnectivityManager.NetworkCallback` داخل `NetpilotVpnService` و`NetworkStateProvider` يراقب التبديل بين `Wi-Fi` و`Mobile` وتغيّر `LinkProperties` ويُخطر محرك الـ VPN فوراً لتطبيق قواعد الشبكة الجديدة.

---

## 3) استراتيجية التشغيل الدائم والبطارية
- **عند الإقلاع (`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`):** `BootReceiver` يجدول `WorkManager` ويحاول إطلاق `NetpilotVpnService` فقط إذا كان `VpnService.prepare(context) == null` ومفعلاً قبل إعادة التشغيل، مع إحاطة الاستدعاء بمعالجة `ForegroundServiceStartNotAllowedException` (لقيود Android 12–15): إذا رفض النظام التشغيل التلقائي من الخلفية أو كان الإذن ملغى (`establish() == null`)، يرسل إشعاراً محلياً بضغطة واحدة لإعادة التفعيل، مع إرشاد المستخدم لتفعيل `Always-on VPN` في إعدادات النظام كضمان استمرارية رسمي.
- **الاستهلاك الصفري في الخلفية:**
  - المؤشر اللحظي (`1s` timer) يعمل **فقط** عندما تكون الشاشة مرئية (`Lifecycle.State.STARTED`) أو أثناء عمل `NetpilotVpnService` مع تفعيل خيار "عرض السرعة في شريط الإشعارات".
  - حلقة الـ VPN تستخدم `Selector` / `NIO` غير معطل (`non-blocking`) لتجنب استيقاظ المعالج بلا داعٍ (`Busy-waiting`).
