# قاعدة البيانات والخصوصية — `Netpilot` 🗄️🔒

---

## 1) مخطط قاعدة بيانات `Room` (`netpilot.db`)

### جدول 1: `firewall_rules` (قواعد جدار الحماية لكل تطبيق)
| العمود | النوع | الوصف |
|---|---|---|
| `packageName` (PK) | `String` | معرف حزمة التطبيق |
| `uid` | `Int` | معرف المستخدم في النظام |
| `allowWifi` | `Boolean` | السماح على الواي فاي |
| `allowMobile` | `Boolean` | السماح على الموبايل داتا |
| `blockBackground` | `Boolean` | حظر الاتصال في الخلفية (افتراضي `false`) |
| `whitelistAllowed` | `Boolean` | سماح صريح في وضع `Whitelist` |
| `isSystemApp` | `Boolean` | هل التطبيق من تطبيقات النظام |
| `updatedAt` | `Long` | طابع زمني لآخر تعديل |

> **ملاحظة وضع `Whitelist` / `Blacklist` وتحديث الـ `UID`:** يُحفظ الوضع العام (`FIREWALL_MODE`) في `DataStore`. في `Blacklist` يُسمح بالتطبيق في غياب صف، وفي `Whitelist` يُحظر في غياب صف سماح صريح (مع بذر استثناءات تلقائية قابلة للتعديل للخدمات النظامية الأساسية في `onCreate`: `com.android.systemui`, `com.android.providers.downloads`, `com.google.android.gms`, `com.android.vending`، بالإضافة إلى `UID 0`/`1000`/`1051`). عند التبديل بين الوضعين تبقى القواعد الصريحة محفوظة دون مسح. كما يُحدَّث `uid` عند `PACKAGE_ADDED`/`PACKAGE_REPLACED` ويُحذف الصف عند `PACKAGE_REMOVED` (`EXTRA_REPLACING == false`).

### جدول 2: `data_packages` (باقات الإنترنت المتعددة)
| العمود | النوع | الوصف |
|---|---|---|
| `id` (PK) | `Long` | معرف تلقائي |
| `name` | `String` | اسم الباقة (مثال: "باقة البيت"، "فودافون") |
| `networkType` | `String` | `WIFI` أو `MOBILE` |
| `networkIdentifier` | `String?` | `SSID` للواي فاي أو `subscriptionId` للشريحة (أو `null` للكل) |
| `limitBytes` | `Long` | حجم الباقة الكلي بالبايت |
| `initialUsedBytes` | `Long` | رصيد مستهلك مسبقاً عند إضافة الباقة يدوياً |
| `cycleStartDay` | `Int` | يوم التجديد الشهري (`1..31`) |
| `alertThresholds` | `String` | نسب التنبيه مفصولة بفاصلة (افتراضي `"50,80,90,100"`) |
| `cycleResetAt` | `Long?` | طابع زمني عند التصفير اليدوي للدورة (اختياري) |
| `trackedDeltaBytes` | `Long` | فروقات الاستهلاك المنسوبة مباشرة لهذه الباقة (لـ `Dual-SIM` و`SSID`، افتراضي `0L`) |
| `trackedCycleKey` | `String` | مفتاح الدورة لآخر تصفير لـ `trackedDeltaBytes` (افتراضي `""`) |
| `isActive` | `Boolean` | هل الباقة مفعلة حالياً (يدعم تفعيل أكثر من باقة معاً؛ التنبيهات تعمل للمفعلة فقط) |
| `createdAt` | `Long` | تاريخ الإنشاء |

### جدول 3: `package_alert_logs` (منع تكرار تنبيهات الباقة)
- **المفتاح الأجنبي:** `ForeignKey(entity = DataPackageEntity::class, parentColumns = ["id"], childColumns = ["packageId"], onDelete = ForeignKey.CASCADE)`
- **الفهرس الفريد:** `@Index(value = ["packageId", "cycleKey", "thresholdPercent"], unique = true)`

| العمود | النوع | الوصف |
|---|---|---|
| `id` (PK) | `Long` | معرف تلقائي |
| `packageId` (FK) | `Long` | مرجع للباقة |
| `cycleKey` | `String` | مفتاح الدورة الحالية (مثال: `2026-12-01_0`) |
| `thresholdPercent` | `Int` | العتبة المُنبَّه بها (`50`, `80`, `90`, `100`) |
| `triggeredAt` | `Long` | وقت التنبيه |

### جدول 4: `usage_snapshots` (لقطات الاستهلاك المحاذاة للـ Bucket)
- **الفهارس الإلزامية:**
  - `@Index(value = ["uid", "packageName", "networkType", "networkIdentifier", "bucketStart"], unique = true)` (لضمان `UPSERT` ومنع مضاعفة العدّ)
  - `@Index(value = ["bucketStart", "networkType"])` و `@Index(value = ["packageName", "bucketStart"])` (لتسريع استعلامات المراقبة والباقات)
| العمود | النوع | الوصف |
|---|---|---|
| `id` (PK) | `Long` | معرف تلقائي |
| `bucketStart` | `Long` | وقت بداية اللقطة/الـ Bucket (مقرب لفترات زمنية) |
| `packageName` | `String` | اسم حزمة التطبيق |
| `uid` | `Int` | معرف الـ UID |
| `networkType` | `String` | `WIFI` أو `MOBILE` |
| `networkIdentifier` | `String` (غير قابل للـ `null`؛ الافتراضي `""`) | معرف الشبكة/الشريحة (`SSID` أو `SUB_<id>` أو `""` للعام — ممنوع `null` لضمان عمل فهرس `UNIQUE` في SQLite) |
| `rxForegroundBytes` | `Long` | تحميل في الواجهة |
| `txForegroundBytes` | `Long` | رفع في الواجهة |
| `rxBackgroundBytes` | `Long` | تحميل في الخلفية |
| `txBackgroundBytes` | `Long` | رفع في الخلفية |

> **استبعاد سطر `UID_ALL` التجميعي (`uid:-1`):**
> - يتجاهل `SystemUsageCollector` أي Bucket يكون فيه `uid == NetworkStats.Bucket.UID_ALL (-1)` في كل من القراءة التفصيلية (`queryDetails`) والقراءة الملخصة (`querySummary`) حتى لا يُسجَّل سطر «إجمالي الاستهلاك» بجانب التطبيقات ونقطة الاتصال.
> - تُحذف تلقائياً أثناء `TrafficSyncManager.sync()` أي سجلات قديمة محفوظة بـ `packageName = 'uid:-1'` لتنظيف قاعدة بيانات المستخدمين الحاليين.
> - كحماية إضافية تستبعد `MonitorListBuilder` و`DashboardSummaryBuilder` المفتاح `uid:-1` من القوائم والمجاميع، ويستبعده أيضاً `PackageAttribution.sumBytes` عند حساب استهلاك الباقة حتى لا يتضاعف الإجمالي فوق استهلاك التطبيقات.
>
> **محاذاة استهلاك الباقات (`alignBucketStart`):**
> - لقطات `usage_snapshots` محفوظة ببداية فترة الساعتين (`bucketStart`). عند احتساب استهلاك الباقة تُحاذى قيمتا `createdAt` و`cycleResetAt` إلى بداية فترة الساعتين عبر `UsageAggregator.alignBucketStart(...)`، ثم تُحاذى بداية الاحتساب الفعلية بنفس الطريقة مع عدم النزول قبل `cycleStartMs` (إذا أُعيد تعيين الدورة في نفس الدورة الحالية).
> - بهذا تُحتسب لقطة الفترة الحالية (مثلاً 14:00..16:00) فوراً عند إنشاء باقة في 14:40، ويُستخدم نفس نطاق الاستعلام في `TrafficSyncManager.updateTrackedPackages()`.
>
> **نافذة المزامنة v1.0.5 (`UsageSyncWindow`):**
> - تبدأ مزامنة كل شبكة من `alignBucketStart(lastSyncMs)` (بداية حاوية الساعتين التي تحتوي آخر مزامنة) بدلاً من `lastSyncMs - OVERLAP_MS`.
> - بذلك يُعاد استعلام `queryDetails` لكامل حاوية الساعتين الحالية قبل كتابة النتائج، فلا تبقى أجزاء قديمة من الحاوية بجانب القيم الجديدة.
> - بعد قراءة `queryDetails` تُقرأ `querySummary` لنفس النافذة الزمنية دائماً (أولية أو تالية)، وتُضاف **فقط** الـ `UID` التي ظهرت في `querySummary` ولم تظهر إطلاقاً في `queryDetails` لنفس النافذة (مثل `UID_TETHERING` = `-5` على أجهزة تتجاهلها القراءة التفصيلية) عبر `UsageSampleReconciler`.
> - لا تُضاف أي `UID` موجودة أصلاً في `queryDetails` حتى لا تتضاعف البايتات، ويُتجاهل `UID_ALL` (`-1`) دائماً.
> - تُقصّ `bucket.startTimeStamp` إلى بداية النافذة عبر `UsageSyncWindow.clampToWindow(...)` قبل التجميع، لأن حذف الحاوية يستبدلها بالكامل (`deleteBucket` ثم `upsertAll`)، فأي بايت يُنسب لحاوية أقدم من النافذة كان سيُكتب فوق بياناتها القديمة ويُفقد.
>
> **منع تضاعف `networkIdentifier` التاريخي:**
> - قبل كل كتابة، تُحذف صفوف الحاوية نفسها لنفس (`networkType` + `bucketStart`) عندما يكون الاستعلام عاماً (`subscriberId == null` مثل الواي فاي وبيانات الهاتف في API 29+)، وتُقيَّد بالمعرّف (`networkIdentifier`) فقط عند القراءة المفصولة للشريحتين عبر `subscriberId` في API 26–28، حتى لا تتضاعف الصفوف عند تبدّل `SSID` أو `SUB_<id>` أو تبديل الصلاحيات داخل الفترة نفسها.
> - تُوزَّع حاويات `NetworkStatsManager` العابرة لحدود الساعتين بنسبة تداخلها على حاويات الساعتين الثابتة داخل `[startMs, nowMs)` حتى لا تتضاعف البايتات عند الحدود.
> - تُنظَّف الصفوف التاريخية المكررة مرة واحدة لكل جلسة تشغيل عبر إبقاء أحدث صف لكل (`uid` + `packageName` + `networkType` + `bucketStart`) وحذف الباقي.
> - استعلام العرض (v1.0.7) يجلب الصفوف عبر `getBetweenFiltered(alignBucketStart(startMs), endMs, networkType)` ثم يجمّعها في الذاكرة عبر `UsageWindowAggregator` بـ `packageName` فقط (مع `MIN(uid)`) لضمان مفتاح واحد لكل تطبيق في `LazyColumn`، ويدمج `MonitorListBuilder` أي صفوف متبقية بنفس المفتاح كحماية إضافية. هذا يحل محل استعلام `aggregateBetween` السابق.
>
> **محاذاة الحاويات وتوزين الحدود (v1.0.7):** الحاويات مقسمة كل ساعتين ببداية الحقبة (UTC)، بينما يبدأ اليوم/الدورة عند منتصف الليل المحلي. بدل إسقاط الحاوية المتداخلة أو احتسابها كاملةً في يومين، توزن كل حاوية بنسبة تداخلها مع النطاق في `UsageWindowAggregator` (للعرض في الرئيسية والمراقبة) وفي `PackageAttribution.sumBytes` (للباقات عند حدود الدورة)، مع مراعاة أن الحاوية الجارية تحمل بياناتها حتى `nowMs` فقط. ما زال التوزيع داخل الحاوية موحداً (تقديري) لأن `usage_snapshots` يخزن كل ساعتين.
>
> **حساب خط الأساس للشذوذ (v1.0.6):** `TrafficSyncManager` يستخدم `AnomalyBaseline.split` المبني على `BucketWindowEstimator` لوزن الحاويات المتداخلة، فتُحسب ساعة الأخيرة بدقة `[now-1h, now)` وخط الأساس بدقة `[now-1h-7d, now-1h)` لكل تطبيق بدلاً من جمع حاويات كاملة.

### جدول 5: `app_last_seen` (آخر وقت اتصال بالإنترنت + تهدئة الشذوذ)
| العمود | النوع | الوصف |
|---|---|---|
| `packageName` (PK) | `String` | اسم حزمة التطبيق |
| `lastConnectedAt` | `Long` | آخر وقت اتصال بالمللي ثانية |
| `source` | `String` | `VPN_EXACT` أو `SYSTEM_BUCKET` |
| `firstSeenAt` | `Long` | أول وقت رُصد فيه التطبيق (شرط مرور 24 ساعة قبل كشف الشذوذ) |
| `lastAnomalyAlertAt` | `Long?` | آخر وقت إرسال تنبيه استهلاك غير معتاد (لتطبيق تهدئة 6 ساعات، يُصفَّر عند حذف السجلات) |

### جدول 6: `traffic_sync_cursors` (مؤشرات المزامنة ومنع مضاعفة الـ Deltas)
| العمود | النوع | الوصف |
|---|---|---|
| `cursorKey` (PK) | `String` | مفتاح المؤشر (`TOTAL_MOBILE` / `TOTAL_WIFI` / `SUB_<id>`) |
| `lastCumulativeRx` | `Long` | آخر قراءة تراكمية للتحميل |
| `lastCumulativeTx` | `Long` | آخر قراءة تراكمية للرفع |
| `lastElapsedRealtimeMs` | `Long` | وقت تشغيل الجهاز لكشف إعادة التشغيل (`Reboot`) وتصفير العدادات |
| `updatedAt` | `Long` | آخر وقت مزامنة |

### جدول 7: `speed_presets` (إعدادات السرعة المحفوظة)
- يُبذر تلقائياً بالإعدادات السبعة الافتراضية (`256 Kbps`, `512 Kbps`, `1 Mbps`, `5 Mbps`, `10 Mbps`, `15 Mbps`, `بدون حدود`) **تزامنياً** داخل `RoomDatabase.Callback.onCreate(db)` عبر `db.execSQL(...)` لمنع سباق القراءة الفارغة (`version = 2`، `exportSchema = true` مع `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`).

| العمود | النوع | الوصف |
|---|---|---|
| `id` (PK) | `Long` | معرف تلقائي |
| `label` | `String` | الاسم المعروض (مثل `256 Kbps`, `1 Mbps`, `بدون حدود`) |
| `downloadKbps` | `Int` | حد التحميل (`0` = بدون حدود) |
| `uploadKbps` | `Int` | حد الرفع (`0` = بدون حدود) |
| `isDefault` | `Boolean` | هل هو من الإعدادات الافتراضية السبعة |

### جدول 8: `anomaly_events` (سجل أحداث الاستهلاك غير المعتاد)
| العمود | النوع | الوصف |
|---|---|---|
| `id` (PK) | `Long` | معرف تلقائي |
| `packageName` | `String` | اسم حزمة التطبيق |
| `detectedAt` | `Long` | وقت الكشف بالمللي ثانية |
| `windowBytes` | `Long` | استهلاك آخر ساعة |
| `baselineHourlyAvgBytes` | `Double` | متوسط الساعة في آخر 7 أيام |
| `ratio` | `Double?` | نسبة الاستهلاك للمتوسط (`null` إذا كان المتوسط صفراً) |

### جدول 9: `network_speed_rules` (قواعد السرعة حسب الشبكة — v1.0.13)
- أُضيف في إصدار قاعدة البيانات `version = 2` مع ترحيل صريح `Migration(1, 2)` (ممنوع `fallbackToDestructiveMigration`) وتصدير مخطط `2.json`.
- **يبقى هذا الجدول محفوظاً** عند تنفيذ «حذف كل سجلات الاستهلاك» (`deleteAllUsageLogs`).

| العمود | النوع | الوصف |
|---|---|---|
| `networkKey` (PK) | `String` | مفتاح الشبكة (`WIFI:<ssid>` أو `MOBILE:<subId>`) |
| `displayName` | `String` | اسم الشبكة المقروء للعرض |
| `networkType` | `String` | `WIFI` أو `MOBILE` |
| `speedLimitEnabled` | `Boolean` | هل التقييد مفعّل لهذه الشبكة |
| `downloadLimitKbps` | `Int` | حد التحميل بالـ Kbps (`0` = بدون حدود) |
| `uploadLimitKbps` | `Int` | حد الرفع بالـ Kbps (`0` = بدون حدود) |
| `configuredByUser` | `Boolean` | هل ضبطها المستخدم (لتطبيقها تلقائياً) |
| `updatedAt` | `Long` | طابع زمني لآخر تعديل |

---

## 2) مفاتيح `Preferences DataStore` (`netpilot_prefs`)
| المفتاح | النوع | القيمة الافتراضية |
|---|---|---|
| `firewall_mode` | `String` | `"BLACKLIST"` |
| `speed_limit_enabled` | `Boolean` | `false` |
| `download_limit_kbps` | `Int` | `0` |
| `upload_limit_kbps` | `Int` | `0` |
| `vpn_enabled_desired` | `Boolean` | `false` |
| `vpn_was_active` | `Boolean` | `false` |
| `auto_start_on_boot` | `Boolean` | `true` |
| `anomaly_alerts_enabled` | `Boolean` | `true` |
| `package_alerts_enabled` | `Boolean` | `true` |
| `blocked_attempt_alerts_enabled` | `Boolean` | `true` |
| `wifi_drop_guard_enabled` | `Boolean` | `true` |
| `wifi_drop_guard_active` | `Boolean` | `false` |
| `wifi_drop_guard_prev_enabled` | `Boolean` | `false` |
| `wifi_drop_guard_prev_down_kbps` | `Int` | `0` |
| `wifi_drop_guard_prev_up_kbps` | `Int` | `0` |
| `show_speed_in_notification` | `Boolean` | `false` |
| `speed_sliders_linked` | `Boolean` | `true` |
| `display_unit` | `String` | `"AUTO"` (`AUTO`/`KB`/`MB`/`GB`) |
| `logs_cleared_at_ms` | `Long` | `0L` |

---

## 3) ضمانات الخصوصية، الاحتفاظ، وحذف السجلات
1. **تخزين محلي مغلق:** قاعدة البيانات موجودة حصراً في مجلد التطبيق الداخلي المحمي بنظام أندرويد (`allowBackup="false"` في `AndroidManifest.xml` لمنع رفع السجلات إلى Google Drive Backup!).
2. **عدم تخزين أي بيانات تصفح:** لا توجد أعمدة لـ IP الوجهات، ولا أسماء نطاقات، ولا روابط URL.
3. **سياسة الاحتفاظ (`Retention Policy`):** يحذف `TrafficSyncWorker` دورياً لقطات `usage_snapshots` وأحداث `anomaly_events` وسجلات `app_last_seen` الأقدم من **90 يوماً** وسجلات `package_alert_logs` الأقدم من **180 يوماً** لمنع تضخم القاعدة.
4. **زر «حذف كل سجلات الاستهلاك»:**
   - يستحوذ على `TrafficSyncManager.syncMutex` لمنع تداخل `UsageSnapshotWorker` أثناء الحذف، ثم ينفذ `DELETE` شامل على `usage_snapshots`، `app_last_seen`، `anomaly_events`، `package_alert_logs`، و`traffic_sync_cursors` داخل `Transaction` واحدة، ويُسجل `logs_cleared_at_ms = System.currentTimeMillis()` في `DataStore` لمنع إعادة استيراد Buckets ما قبل الحذف، **مع الإبقاء على قواعد جدار الحماية وإعدادات الباقات الحالية** وتصفير `trackedDeltaBytes` فوراً عند الحذف.
5. **تنبيه الاستهلاك غير المعتاد:**
   - يعتمد كلياً على مقارنة استهلاك **الساعة الأخيرة** لكل تطبيق بـ **متوسط الساعة في آخر 7 أيام** المخزن محلياً في `usage_snapshots` (بحد أدنى `10 MB/ساعة`، وكشف القفزة عند تجاوز `3x` المتوسط الساعي، ومرور `>= 24` ساعة من `firstSeenAt`، وفترة تهدئة 6 ساعات مخزنة في `app_last_seen.lastAnomalyAlertAt`).
6. **المحدّث الداخلي والخصوصية (`M6`):**
   - **الاستثناء الصريح والمحدود الوحيد للاتصال الصادر:** يجري التطبيق طلب قراءة فقط (`HTTPS GET`) لملف `version.json` من GitHub Releases (النطاقات الموثوقة: `github.com` / `objects.githubusercontent.com` / `release-assets.githubusercontent.com`) تلقائياً وبصمت عند فتح التطبيق والعودة للرئيسية بفاصل لا يقل عن 15 دقيقة من آخر فحص ناجح، وعند ضغط المستخدم يدوياً على «التحقق من التحديثات» أو «تنزيل وتثبيت» (وعندها فقط يُسمح بتنزيل ملف الـ `APK`).
   - **التحقق التلقائي الصامت:** لا يُرسل أي بيانات عن المستخدم أو الجهاز، ويُتجاهل الفشل بصمت عند انقطاع الإنترنت أو عدم وجود إصدار أحدث. وقت آخر فحص ناجح (`lastSuccessfulCheckElapsedMs`) ومهلة 15 دقيقة محفوظان في الذاكرة فقط بالزمن الرتيب (`elapsedRealtime`)؛ الفشل لا يبدأ المهلة فيُعاد الفحص تلقائياً، ولا توجد أي فحوصات دورية في الخلفية.
   - **لا تخزين لسجل التحديثات وتحقق SHA-256 إلزامي عند التثبيت:** لا يُحفظ أي سجل للتحقق من التحديثات في `Room` أو `DataStore`؛ يُخزَّن ملف الـ APK المؤقت في `cacheDir/updates/netpilot-update.apk` فقط، وتُحذف ملفات التحديث المؤقتة في `finally` وقبل كل تنزيل جديد مع التحقق من `SHA-256` عند التنزيل وقبل فتح مثبّت النظام. حالة وجود تحديث متاح تُحفظ في الذاكرة فقط خلال جلسة التشغيل الحالية وتُصفَّر عند إغلاق التطبيق.
   - **توقيع موحّد:** يجب توقيع كل الإصدارات بنفس `Release Keystore` لضمان قبول التحديث فوق النسخة المثبتة وبقاء بيانات `Room` سليمة.

---

## 4) تزامن الكتابة والحذف (v1.0.8)
1. **مسار كتابة وحيد:** كل من `TrafficSyncManager.sync()` و`deleteAllUsageLogs()` يستخدم `syncMutex` نفسه، فلا يمكن أن تتداخل مزامنة دورية مع الحذف الفوري أو مع تغيير الباقات/قواعد الجدار.
2. **حذف متحقق داخل القفل:** يُرجع `deleteAllUsageLogs()` نتيجة تحقق (`Boolean`) تُحسب قبل تحرير `syncMutex`، فلا يعتبر حذف السجلات فاشلاً بسبب مزامنة جديدة بدأت بعد الحذف.
3. **حماية الباقة المحذوفة أثناء المزامنة:** `updateTrackedDelta` يعيد عدد الصفوف المتأثرة؛ إذا حُذفت الباقة في نفس لحظة المزامنة يُتجاهل تحديثها ولا تُقيَّم تنبيهاتها. كما يلتقط `PackageAlertEvaluator` أي خطأ مفتاح أجنبي عند إدراج سجل تنبيه لباقة محذوفة فلا تفشل المزامنة كلها.

---

## 5) دلالة ربط الباقة بالشبكة (v1.0.9)
- `data_packages.networkIdentifier` غير الفارغ يعني أن الباقة **مرتبطة بشبكة محددة فقط** (`SSID` للواي فاي أو `SUB_<id>` للشريحة).
- `networkIdentifier = null` (أو سلسلة فارغة قديمة) تعني **كل الشبكات من نفس النوع**، ولا تُكتب هذه القيمة إلا عند اختيار المستخدم الصريح «كل شبكات الواي فاي / كل الشرائح».
- `PackageAttribution.matches` يرفض أي لقطة يكون `networkIdentifier` فيها مختلفاً أو فارغاً عندما تكون الباقة مرتبطة بمعرّف غير فارغ، وبالتالي لا تتداخل باقات الواي فاي المختلفة في `trackedDeltaBytes` ولا في التنبيهات.
- لا تُضاف أي حقول أو مفاتيح تخزين جديدة في `Room` أو `DataStore` لهذه الميزة؛ حالة الإعداد السريع وحالة «أوقف المستخدم الحماية في هذه الجلسة» في الذاكرة فقط.

---

## 6) خصوصية إشعارات محاولات الاتصال المحظورة (v1.0.10)
- لا يُضاف أي جدول أو عمود جديد في `Room`؛ تُحفظ مهلة التهدئة والكتم (`BlockedAttemptAlertGate`) في الذاكرة فقط وتُفقد عند إغلاق العملية.
- الإشعار يعرض اسم التطبيق الحقيقي ونوع الشبكة فقط دون عنوان IP أو منفذ أو وجهة الاتصال.
- زر «سماح» يحدّث صف التطبيق الموجود في `firewall_rules` (أو ينشئ صفاً جديداً بالسماح على الشبكة الحالية و`whitelistAllowed = true`)؛ زر «رفض» لا يغير قاعدة الجدار ويكتفي بإلغاء الإشعار وكتم التنبيه مؤقتاً في الذاكرة.
- مفتاح `blocked_attempt_alerts_enabled` يُخزَّن في `DataStore` ضمن `netpilot_prefs` فقط.
