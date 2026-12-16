# المعمارية التقنية — `Netpilot` 🏗️

---

## 1) النمط المعماري (Clean Architecture + MVVM)
يُبنى التطبيق بفصل صارم للطبقات لضمان قابلية الاختبار، نقاء منطق الحسابات، وسهولة الصيانة:

```
com.netpilot.app
├── domain/                  # Kotlin نقي 100% (بلا Android SDK أو Compose)
│   ├── model/               # AppTrafficInfo, SpeedConfig, FirewallRule, DataPackage, CycleWindow
│   ├── engine/              # TokenBucket, QuotaCalculator, AnomalyDetector, CycleCalculator
│   └── repository/          # Interfaces فقط (TrafficRepository, FirewallRepository, PackageRepository, SettingsRepository)
│
├── data/                    # تطبيق الواجهات + مصادر البيانات المحلية
│   ├── local/db/            # Room Database, Entities, DAOs
│   ├── local/prefs/         # Preferences DataStore (إعدادات السرعة، الوضع العام، آخر تزامن)
│   ├── system/              # NetworkStatsDataSource, TrafficStatsSampler, PackageInfoDataSource, ForegroundAppTracker
│   └── repository/          # Implementations
│
├── service/                 # خدمات أندرويد الخلفية
│   ├── vpn/                 # NetpilotVpnService, TunPacketLoop, TcpUdpForwarder, SpeedShaper
│   ├── worker/              # UsageSnapshotWorker (WorkManager كل 15 دقيقة + فحص الشذوذ)
│   ├── receiver/            # BootReceiver, NetworkChangeReceiver, ScreenStateReceiver, PackageAddedReceiver
│   └── notification/        # NotificationHelper (قنوات: vpn_status [LOW] و alerts [DEFAULT/HIGH])
│
└── ui/                      # Jetpack Compose + Material 3 + ViewModels
    ├── theme/               # الألوان، الخطوط، دعم RTL
    ├── navigation/          # BottomNavigationBar (Dashboard + 4 أقسام + Settings)
    ├── dashboard/           # الشاشة الرئيسية
    ├── monitor/             # شاشة مراقبة الاستهلاك
    ├── speed/               # شاشة التحكم في السرعة
    ├── firewall/            # شاشة جدار الحماية
    ├── packages/            # شاشة إدارة الباقات
    ├── settings/            # شاشة الإعدادات والخصوصية وحذف السجلات
    └── components/          # مكونات مشتركة (AppUsageRow, PermissionBanner, SpeedGauge)
```

---

## 2) تدفق البيانات الرئيسي (Data Flow)

### أ) المراقبة والتقارير (`Monitor` + `Packages`) — منع مضاعفة العدّ
1. `UsageSnapshotWorker` (كل 15 دقيقة عبر `WorkManager`) أو فتح المستخدم للشاشة أو حدث تغيير الشريحة النشطة يستدعي `TrafficSyncManager` (مسار كتابة وحيد محمي بـ `Mutex` لمنع مضاعفة العدّ).
2. يستخدم `TrafficSyncManager` آلية **Bucket-Aligned Upsert** مع `NetworkStatsManager.queryDetails()` بحدود ثابتة محاذاة للـ Epoch (`from = max(lastBucketTimestamp - 2h, logs_cleared_at_ms)` بحد أقصى 30 يوماً، مع تفريع API 26–28 لقراءة `subscriberId` لكل شريحة): يُجمّع الـ Buckets التي تشترك في `(timestamp = bucket.startTimeStamp, uid, networkType, networkIdentifier = "")` في الذاكرة (`STATE_FOREGROUND` مقابل `STATE_DEFAULT`) قبل الـ `UPSERT`، وتُحول المعرفات المشتركة أو السالبة إلى مفتاح موحد `"uid:$uid"`.
3. لشرائح `Dual-SIM` (API 29+) وباقات الواي فاي حسب الـ `SSID`، يحسب `TrafficSyncManager` فروقات (`Deltas`) عداد الجهاز (`NetworkStatsManager.querySummaryForDevice` / `TrafficStats` مع استثناء `tun0`) مقابل `traffic_sync_cursors` (مع كشف إعادة التشغيل عبر `elapsedRealtime`) ويضيفها إلى `data_packages.trackedDeltaBytes` للباقة النشطة المطابقة للمعرف (مع تصفيرها تلقائياً عند تغير `trackedCycleKey`).
4. طبقة `domain/` (`QuotaCalculator`، `CycleCalculator`، `AnomalyDetector`) تحسب:
   - المتبقي من كل باقة، المتوسط اليومي، وتاريخ الانتهاء المتوقع.
   - الاستهلاك غير المعتاد لإرسال إشعار محلي فوري (مع فترة تهدئة 6 ساعات).
5. `ViewModel` يعرض `StateFlow` جاهزاً لـ `Jetpack Compose` (قائمة مرتبة تنازلياً من الأعلى للأقل).

### ب) التحكم في السرعة وجدار الحماية (`VpnService`)
1. عند تفعيل **جدار الحماية** أو **محدد السرعة**، يستدعي التطبيق `NetpilotVpnService`.
2. عند تعديل أي قاعدة جدار أو سرعة في الواجهة:
   - تُحفظ في `Room` / `DataStore`.
   - يُرسل تحديث فوري عبر `StateFlow` أو `Intent` إلى `NetpilotVpnService` لتحديث الذاكرة (`ConcurrentHashMap` / `AtomicLong`) بدون إعادة تشغيل الخدمة إذا لم تتغير قائمة `addDisallowedApplication`.
3. `NetworkChangeReceiver` (`ConnectivityManager.NetworkCallback`) يراقب التبديل بين `Wi-Fi` و`Mobile` ويُخطر محرك الـ VPN فوراً لتطبيق قواعد الشبكة الجديدة.

---

## 3) استراتيجية التشغيل الدائم والبطارية
- **عند الإقلاع (`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`):** `BootReceiver` يجدول `WorkManager` ويحاول إطلاق `NetpilotVpnService` فقط إذا كان `VpnService.prepare(context) == null` ومفعلاً قبل إعادة التشغيل، مع إحاطة الاستدعاء بمعالجة `ForegroundServiceStartNotAllowedException` (لقيود Android 12–15): إذا رفض النظام التشغيل التلقائي من الخلفية أو كان الإذن ملغى (`establish() == null`)، يرسل إشعاراً محلياً بضغطة واحدة لإعادة التفعيل، مع إرشاد المستخدم لتفعيل `Always-on VPN` في إعدادات النظام كضمان استمرارية رسمي.
- **الاستهلاك الصفري في الخلفية:**
  - المؤشر اللحظي (`1s` timer) يعمل **فقط** عندما تكون الشاشة مرئية (`Lifecycle.State.STARTED`) أو أثناء عمل `NetpilotVpnService` مع تفعيل خيار "عرض السرعة في شريط الإشعارات".
  - حلقة الـ VPN تستخدم `Selector` / `NIO` غير معطل (`non-blocking`) لتجنب استيقاظ المعالج بلا داعٍ (`Busy-waiting`).
