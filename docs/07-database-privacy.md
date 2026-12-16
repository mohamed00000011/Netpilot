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

> **ملاحظة وضع `Whitelist` / `Blacklist` وتحديث الـ `UID`:** يُحفظ الوضع العام (`FIREWALL_MODE`) في `DataStore`. في `Blacklist` يُسمح بالتطبيق في غياب صف، وفي `Whitelist` يُحظر في غياب صف سماح صريح (مع بذر استثناءات تلقائية قابلة للتعديل للخدمات النظامية الأساسية في `onCreate`: `com.android.providers.downloads`, `com.google.android.gms`, `com.android.vending`، بالإضافة إلى `UID 0`/`1000`/`1051`). عند التبديل بين الوضعين تبقى القواعد الصريحة محفوظة دون مسح. كما يُحدَّث `uid` عند `PACKAGE_ADDED`/`PACKAGE_REPLACED` ويُحذف الصف عند `PACKAGE_REMOVED` (`EXTRA_REPLACING == false`).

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
- يُبذر تلقائياً بالإعدادات السبعة الافتراضية (`256 Kbps`, `512 Kbps`, `1 Mbps`, `5 Mbps`, `10 Mbps`, `15 Mbps`, `بدون حدود`) **تزامنياً** داخل `RoomDatabase.Callback.onCreate(db)` عبر `db.execSQL(...)` لمنع سباق القراءة الفارغة (`version = 1`, `exportSchema = true` مع `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`).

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
| `show_speed_in_notification` | `Boolean` | `false` |
| `speed_sliders_linked` | `Boolean` | `true` |
| `display_unit` | `String` | `"AUTO"` (`AUTO`/`KB`/`MB`/`GB`) |
| `logs_cleared_at_ms` | `Long` | `0L` |

---

## 3) ضمانات الخصوصية، الاحتفاظ، وحذف السجلات
1. **تخزين محلي مغلق:** قاعدة البيانات موجودة حصراً في مجلد التطبيق الداخلي المحمي بنظام أندرويد (`allowBackup="false"` في `AndroidManifest.xml` لمنع رفع السجلات إلى Google Drive Backup!).
2. **عدم تخزين أي بيانات تصفح:** لا توجد أعمدة لـ IP الوجهات، ولا أسماء نطاقات، ولا روابط URL.
3. **سياسة الاحتفاظ (`Retention Policy`):** يحذف `UsageSnapshotWorker` يومياً لقطات `usage_snapshots` الأقدم من **90 يوماً** وسجلات `package_alert_logs` الأقدم من **180 يوماً** لمنع تضخم القاعدة.
4. **زر «حذف كل سجلات الاستهلاك»:**
   - يستحوذ على `TrafficSyncManager.syncMutex` لمنع تداخل `UsageSnapshotWorker` أثناء الحذف، ثم ينفذ `DELETE` شامل على `usage_snapshots`، `app_last_seen`، و`traffic_sync_cursors` داخل `Transaction` واحدة، ويُسجل `logs_cleared_at_ms = System.currentTimeMillis()` في `DataStore` لمنع إعادة استيراد Buckets ما قبل الحذف، **مع الإبقاء على قواعد جدار الحماية وإعدادات الباقات الحالية وعداداتها**.
5. **تنبيه الاستهلاك غير المعتاد:**
   - يعتمد كلياً على مقارنة استهلاك **الساعة الأخيرة** لكل تطبيق بـ **متوسط الساعة في آخر 7 أيام** المخزن محلياً في `usage_snapshots` (بحد أدنى `10 MB/ساعة`، وكشف القفزة عند تجاوز `3x` المتوسط الساعي، ومرور `>= 24` ساعة من `firstSeenAt`، وفترة تهدئة 6 ساعات مخزنة في `app_last_seen.lastAnomalyAlertAt`).
6. **المحدّث الداخلي والخصوصية (`M6`):**
   - **الاستثناء الصريح والمحدود الوحيد للاتصال الصادر:** عند ضغط المستخدم يدوياً على «التحقق من التحديثات» أو «تنزيل وتثبيت»، يجري التطبيق طلب قراءة فقط (`HTTPS GET`) لملف `version.json` ثم ملف الـ `APK` من GitHub Releases (النطاقات الموثوقة: `github.com` / `objects.githubusercontent.com` / `release-assets.githubusercontent.com`) فقط.
   - **لا إرسال أي بيانات:** لا تُرسل أي بيانات عن المستخدم أو الجهاز أو الاستهلاك أو سجلات التصفح، ولا توجد حسابات أو تحليلات أو تتبع، ولا يوجد أي فحص تلقائي في الخلفية.
   - **لا تخزين لسجل التحديثات:** لا يُحفظ أي سجل للتحقق من التحديثات في `Room` أو `DataStore`؛ يُخزَّن ملف الـ APK المؤقت في `cacheDir/updates/netpilot-update.apk` فقط، وتُحذف ملفات التحديث القديمة تلقائياً قبل كل تنزيل جديد.
   - **توقيع موحّد:** يجب توقيع كل الإصدارات بنفس `Release Keystore` لضمان قبول التحديث فوق النسخة المثبتة وبقاء بيانات `Room` سليمة.
