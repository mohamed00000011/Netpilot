# تصميم محرك الـ VPN والتحكم في الشبكة — `Netpilot` ⚡🛡️

> يجمع `NetpilotVpnService` بين **جدار الحماية**، **حظر الخلفية**، و**تحديد السرعة** في نفق محلي واحد (`10.111.222.1/32`).

---

## 1) وضعا التشغيل الذكيان (Dual-Mode Engine)

لتحقيق أفضل أداء وأقل استهلاك بطارية، يعمل `NetpilotVpnService` بأحد وضعين تلقائياً:

- **آلة العمل في كل الأوضاع:** يُستثنى تطبيق `Netpilot` نفسه دائماً عبر `addDisallowedApplication(packageName)` في **جميع** الأوضاع (`Bypass-All`، `Firewall-Only`، و`Shaper`) لمنع الدوران اللانهائي، كما يُستثنى `FirewallPolicy.SELF_PACKAGE_NAME` في تقييم الجدار ويربط `AppUpdateManager` طلبات التحديث بالشبكة الفيزيائية غير الـ VPN المتحقَّق منها عند توفرها حتى يعمل التحقق والتنزيل حتى عند حظر كل التطبيقات (مثل وضع القائمة البيضاء `Whitelist`). وأثناء فتح مثبّت النظام لتحديث التطبيق فقط (`TemporaryInstallerBypass` في الذاكرة فقط)، تُضاف حزم مثبّت الحزم وفاحص الأمان المكتشَفة على الجهاز مؤقتاً إلى استثناء الجدار و`addDisallowedApplication` (حتى عند تفعيل محدد السرعة، مع إعفاء `UID 1000` مؤقتاً من التقييد بالسرعة داخل `TunForwarder` طوال نافذة التثبيت) وتُنتظر جاهزية النفق قبل إطلاق المثبّت حتى لا يتعطّل فحص الأمان (`Scanning...`)، ثم يُعاد تطبيق القواعد الأصلية فور العودة للتطبيق أو انتهاء المهلة أو التحديث.

### الوضع الأول: وضع التمرير السريع (`Firewall-Only Mode` — تحديد السرعة مغلق)
- **آلية العمل:**
  - التطبيقات **المسموح لها دائماً** على الشبكة الحالية (أي التي **لا** تملك قاعدة منع ولا تملك `blockInBackground = true` — **بشرط أن تكون جميع الحزم المشتركة في نفس الـ `UID` مسموحةً دائماً**) تُضاف إلى `VpnService.Builder.addDisallowedApplication(packageName)`. وإذا كانت إحدى حزم الـ `UID` المشترك ضمن استثناءات النظام الافتراضية (`DEFAULT_EXEMPT_PACKAGES`) أو الاستثناء المؤقت للتثبيت، تُعامل كل حزم ذلك الـ `UID` كمسموحة ومستثناة من النفق في وضع الجدار فقط، مثل `com.google.android.gms` و`com.android.vending` اللذين يشاركان الـ `UID` مع حزم أخرى.
  - النتيجة: تمر هذه التطبيقات مباشرة عبر نظام أندرويد **بدون دخول الـ VPN** ← سرعة كاملة 100% واستهلاك بطارية شبه معدوم.
  - التطبيقات **المحظورة** تدخل حزمها إلى واجهة الـ `TUN` ليتم رفضها فوراً بـ **`TCP RST`** (لحزم TCP) أو **`ICMPv4/v6 Unreachable`** (لحزم UDP) بدلاً من الإسقاط الصامت لتجنب تعليق التطبيقات واستنزاف البطارية.
  - التطبيقات التي عليها **`blockInBackground = true`** تدخل هي أيضاً نفق الـ `TUN` وتمر عبر نواة **`Userspace TCP/UDP Forwarder`** (بدون `TokenBucket` في هذا الوضع): إذا كان التطبيق في الخلفية يُرفض اتصاله بـ `TCP RST`/`ICMP Unreachable`، وإذا كان في الواجهة يُمرّر فوراً عبر السوكيت المحمي — وذلك لحظياً من الذاكرة (`ConcurrentHashMap`) دون إعادة بناء الـ `TUN` (`establish()`).
  - *(حالة خاصة)*: إذا فعّل المستخدم `Always-on VPN` من إعدادات النظام (`VpnService.isAlwaysOn` على API 29+) مع إيقاف الجدار ومحدد السرعة من داخل التطبيق، يبقى النفق في وضع `Bypass-All` (`addDisallowedApplication` لكل التطبيقات المسموحة) حتى لا ينقطع الإنترنت مع قفل Always-On.
  - لا تُمرَّر المعرفات الصناعية للتطبيقات المستنسخة (`clone:<uid>:<pkg>`) إلى `addDisallowedApplication`، وتُحلَّ حزم الـ `UID` الثانوي عبر `AppCatalogProvider` حتى تُطبَّق قواعد الملف الثانوي عند مرور حزمه داخل النفق.

### الوضع الثاني: وضع التحكم في السرعة (`Shaper + Firewall Mode` — تحديد السرعة مفعل)
- **آلية العمل:**
  - يُستثنى تطبيق `Netpilot` نفسه فقط عبر `addDisallowedApplication(packageName)` لمنع الدوران اللانهائي (`Routing Loop`).
  - جميع التطبيقات الأخرى تمر عبر الـ `TUN` إلى **Userspace TCP/UDP Forwarder**:
    - يستخرج المحرك الـ `UID` الخاص بالاتصال عبر:
      - **Android 10+ (API 29+):** `ConnectivityManager.getConnectionOwnerUid()`.
      - **Android 8.0–9.0 (API 26–28):** قراءة وتحليل جداول `/proc/net/tcp` و `/proc/net/tcp6` و `/proc/net/udp` و `/proc/net/udp6` ومطابقة عنوان ومنفذ المصدر/الوجهة (مع تحويل عناوين IPv4-mapped IPv6 بصيغة `0000000000000000FFFF0000xxxxxxxx` بترتيب Little-Endian) واستخدام Cache قصير الأمد لتقليل قراءة `/proc`.
      - **سياسة الـ `UID` غير المعروف (`-1`) و`Private DNS`:** في وضع `Blacklist` (وهو الوضع الوحيد المستخدم في التطبيق الآن) يُسمح بالحزمة مؤقتاً؛ ويبقى دعم `Whitelist` في الطبقة النقية فقط: يُسمح لـ `UID -1` / `UID 0` / `UID_DNS (1051)` بحزم DNS (`UDP/53` و`TCP/53` و`TCP/853` لـ Private DNS DoT) ويُرفض ما عداه.
    - **جدول تقييم القواعد (`Blacklist` vs `Whitelist`):** في `Blacklist` يُسمح بالتطبيق ما لم توجد قاعدة منع صريحة؛ في `Whitelist` يُمنع التطبيق ما لم توجد قاعدة سماح صريحة في `firewall_rules` (أو كان ضمن استثناءات النظام الافتراضية المسموحة). **ملاحظة (v1.0.19):** أُزيل اختيار الوضع من الواجهة والتنفيذ — الخدمة تشغّل `Blacklist` دائماً، ويبقى جدول القرار يدعم الوضعين كطبقة نقية مختبَرة.
    - يفحص قواعد جدار الحماية + حالة الخلفية: إذا كان محظوراً ← يُرفض الاتصال بـ `TCP RST` أو `ICMP Unreachable`.
    - إذا كان مسموحاً ← يفتح سوكيت خارجي محمي عبر `VpnService.protect(socket)`.
    - يمرر البيانات عبر خوارزمية **Token Bucket** المستقلة للتحميل والرفع.

---

## 2) خوارزمية تحديد السرعة (`Token Bucket Rate Limiter`)

تعمل الخوارزمية في `domain/engine/TokenBucket.kt` (كود Kotlin نقي قابل للاختبار بـ Unit Tests):

- **المتغيرات:**
  - `rateBytesPerSec`: الحد الأقصى بالبايت/ثانية (`kbps * 125` وفق المعيار القياسي `1 Kbps = 1,000 bps = 125 B/s`). مثال: `64 Kbps = 8,000 B/s`، `20 Mbps = 2,500,000 B/s`.
  - `capacityBytes`: حجم الدلو (`Burst`) = ثانية كاملة من المعدل: `maxOf(4 KB, rateBytesPerSec)` بدون سقف أعلى، لمنع التقطيع.
  - `availableTokens`: الرصيد المتاح حالياً من البايتات.
- **دالة النواة النقية (`consume`) والضغط العكسي (`Backpressure`):**
  - تأخذ `bytes` وتجدد الرصيد وفق `elapsedNs = maxOf(0L, nowNanos - lastRefillNs)`.
  - تستهلك بحد أقصى `allowed = minOf(bytes, capacityBytes)` (حتى لا تتوقف القراءة إذا كان `bytes > capacityBytes`).
  - إذا توفرت التوكنات: تخصم وتُرجع `Allowed(bytes = allowed)`.
  - إذا لم تتوفر: تُرجع `Throttled(waitNanos)` دون أي `Thread.sleep`:
    - **للتحميل (`Download`):** يُزيل خيط الـ Selector (`Netpilot-Selector`) إشارة `OP_READ` من `SelectionKey` الخاص بالسوكيت المحمي ويعيد تفعيلها بعد `waitNanos` (مع ضبط مهلة `Selector.select` بدقة عبر `TunLoopPolicy.selectTimeoutMs` اعتماداً على `nextWakeupDelayMs()`).
    - **للرفع (`Upload`):** تُستثنى حزم `TCP ACK` الصفرية (`payload == 0`) من التقييد؛ وتُستخدم طوابير محدودة لكل `TcpSession` مع تقليص `receiveWindow (rwnd)` المعلَن في حزم `SYN-ACK`/`ACK` المرسلة إلى `TUN` وإسقاط الزائد فوق الحد الأقصى للطابور حتى يبطئ TCP المحلي تلقائياً دون استهلاك الذاكرة أو تعطيل خيط القراءة (`Netpilot-TunReader`).
- **تعديل السرعة الفوري:**
  - تحديث `rateBytesPerSec` لحظياً عبر `@Volatile` / `AtomicLong` دون قطع الاتصالات المفتوحة.
- **قيد بافرات الشبكة:** عند تفعيل تحديد السرعة تُضبط `SO_RCVBUF` على السوكيتات الصادرة (TCP وUDP) على `clamp(rate/4, 16 KB, 256 KB)` (القيمة المطلوبة؛ نواة النظام تضاعفها وتقصّها عند `net.core.rmem_max`) حتى لا تقرأ نواة النظام بيانات أكثر مما يستوعبه الدلو: بافرات أندرويد الافتراضية كبيرة (مئات الكيلوبايتات، وقد تتوسع لعدة ميجابايت) فكانت حركة الشبكة الفعلية تسبق الحد بكثير ويظهر عداد النظام أعلى من السرعة المحددة رغم التقييد. تُعاد القيمة على السوكيتات المفتوحة عند أي تغيير للحد، وعند إيقاف التحديد أو عدم وجود حد للتحميل يبقى الوضع الافتراضي للنظام كما هو.
- **منع الدوران الفارغ لخيط القراءة:** قراءة `TUN` غير محجوبة على أندرويد، فإرجاع `0` بايت معناه أن الطابور فارغ: ينام `Netpilot-TunReader` نومًا متزايدًا (`2 ms` يتضاعف حتى `20 ms` عند الخمول ويُعاد للحد الأدنى عند أول حزمة) بدل الدوران المستمر باستهلاك معالج كامل (كان الخيط يستهلك نواة معالج كاملة عند الخمول).

---

## 3) آلية حظر الإنترنت في الخلفية (`Background Blocker`)

1. يراقب `ForegroundAppTracker` التطبيق الظاهر حالياً على الشاشة باستخدام `UsageStatsManager.queryEvents()` (بفترة فحص `1000 ms` عند تفعيل الشاشة فقط، مع نافذة استرجاع مبدئية 24 ساعة عند بدء الخدمة أو `SCREEN_ON`، ويتوقف عند `ACTION_SCREEN_OFF`). إذا سُحبت صلاحية `PACKAGE_USAGE_STATS` يتوقف التتبع بأمان، وتعيد الخدمة فحص الصلاحية دورياً كل 5 ثوانٍ أثناء عملها لاستئناف التتبع تلقائياً عند إعادة منح الصلاحية دون الحاجة لإطفاء الشاشة أو إعادة تشغيل الحماية. حالة المقدمة لتطبيقات الملفات الثانوية (Work / Clone، أي `uid >= 100_000`) غير قابلة للرصد لأن `UsageStatsManager` يعرض أحداث المستخدم الحالي فقط، فتُعامل كـ«في المقدمة» ما دامت الشاشة مضيئة (وعند إطفائها تُحظر في الخلفية كالمعتاد) عبر `ForegroundEventFolder.isUnobservableProfileUid`.
2. يتجاهل المتتبع حزم النظام العابرة (`com.android.systemui`، `com.android.permissioncontroller`، ولوحات المفاتيح `IME`)، ويطبق مهلة سماح **2–3 ثوانٍ** قبل قطع اتصالات التطبيق بعد خروجه من الواجهة.
3. عند إطفاء الشاشة (`SCREEN_OFF`): يُعتبر **لا يوجد تطبيق في الواجهة**، فتُحظر جميع التطبيقات التي لديها `blockInBackground = true`.
4. عند فتح أي تطبيق له `blockInBackground = true`:
   - يتعرف المتتبع على `ACTIVITY_RESUMED` ← يُرفع الحظر فوراً في جدول الذاكرة (`ConcurrentHashMap`) دون قطع اتصالات التطبيقات الأخرى ودون إعادة استدعاء `Builder.establish()`.

---

## 5) المواصفات البروتوكولية للـ `Userspace TCP/UDP Forwarder`
- **إعداد `VpnService.Builder`:** `setMtu(1500)`، `addAddress("10.111.222.1", 32)`، `addRoute("0.0.0.0", 0)`، وإضافة عنوان ومسار `IPv6` (`fd00:1:fd00:1:fd00:1:fd00:1/128` و`::/0`) **فقط** عندما تدعم الشبكة الفيزيائية النشطة IPv6 في `LinkProperties`، وقراءة DNS الشبكة عبر `LinkProperties.dnsServers` (مع `8.8.8.8` كاحتياطي).
- **تحليل الحزم والـ Checksum:** فحص `IPv4` (`IHL`) و`IPv6` (`40B header`)، وحساب **IPv4 Header Checksum** و**TCP/UDP Pseudo-Header Checksum** و**ICMPv4/v6 Checksum** بدقة قبل الكتابة للـ `TUN`. حزمة الرفض: TCP ← `RST`/`RST+ACK`، UDP ← `ICMPv4 Type 3 Code 13` / `ICMPv6 Type 1 Code 1`.
- **آلة حالات TCP (`TcpSession`):** مفتاح `(protocol=6, srcIp, srcPort, dstIp, dstPort)`، حالات `SYN_RECEIVED -> ESTABLISHED -> FIN_WAIT/CLOSE_WAIT -> CLOSED` عبر `SocketChannel` غير معطل (`protect`)، تتبع `seq/ack/receiveWindow` مع دعم **TCP Window Scale (RFC 7323)** و**MSS clamping** (`1460` لـ IPv4 / `1440` لـ IPv6)، ومهل زمنية (`SYN=10s`, `ESTABLISHED idle=300s`, `FIN=10s`). الحد الأقصى للجلسات المتزامنة `512` (تُرفض الزيادة بـ `RST`)، ومقاطع `unacked` محدودة بـ `256 KB` لكل جلسة (v1.0.9).
- **جدول `UDP NAT`:** مفتاح `(protocol=17, srcIp, srcPort, dstIp, dstPort)` عبر `DatagramChannel` محمي، بمهلة `30s` لـ DNS (`53`) و`60s` لباقي UDP، وبحد أقصى `512` جلسة متزامنة (طرد الأقدم LRU لمنع استنفاد File Descriptors)، وطابور انتظار لكل اتجاه محدود بـ `32` حزمة (v1.0.9).
- **نموذج الخيوط وإعادة البناء (`Re-establish`):**
  - 3 خيوط متعاونات: `Netpilot-TunReader` (`32 KB` buffer، نوم قصير عند فراغ الطابور بدل الدوران الفارغ) ← `Netpilot-Selector` (`Selector.select(timeout)`) ← `Netpilot-TunWriter` (`BlockingQueue` تسلسلي).
  - يُستدعى `rebuildTun()` (`establish()`) عند تغيير وضع التشغيل (`Bypass-All` / `Firewall-Only` / `Shaper`)، أو تغيّر مجموعة `disallowedPackages` في `Firewall-Only`، أو تبدّل الشبكة الفيزيائية (`Wi-Fi <-> Mobile`) لتحديث `dnsServers` وحالة IPv6.
  - عند حظر `UID` أو دخوله الخلفية مع `blockInBackground = true`، يُغلق خيط الـ Selector (`Netpilot-Selector`) كل سوكيتاته النشطة فوراً ويرسل `RST` للعميل.

---

## 6) تحديثات v1.0.5 (ثبات المحرك وإعادة بناء الـ DNS)

### 6.1 إنهاء تعليق محدد السرعة (`TokenBucketTrafficShaper`)
- تتحقق `isDownloadThrottled()` و`isUploadThrottled()` و`nextWakeupDelayMs()` من `timeProvider() >= wakeAtNs` وتصفّر `wakeAtNs = 0L` تلقائياً عند انتهاء المهلة، حتى لو لم يصل أي استهلاك جديد.
- يمنع ذلك بقاء جلسات TCP/UDP معلّقة بعد انقضاء `waitNanos` عندما لا يعيد المحرك جدولة القراءة/الكتابة في اللحظة نفسها.

### 6.2 إعادة بناء النفق عند تغيّر DNS أو دعم IPv6
- يتتبع `NetpilotVpnService` قيمتي `currentDnsServers` و`currentIpv6Supported` من آخر `establish()`.
- عند تبدّل الشبكة (`onAvailable` / `onLost` / `onCapabilitiesChanged` / `onLinkPropertiesChanged`) يستبعد `detectNetworkInfo()` شبكات `TRANSPORT_VPN` دائماً لقراءة الشبكة الفيزيائية الحقيقية لا واجهة `tun0`، ويعيد بناء النفق إذا تغيّرت خوادم DNS أو تغيّرت أهلية IPv6 حتى لا تنقطع ترجمة الأسماء أو يتسرب IPv6 بعد التبديل.
- يُحسب قرار الإيقاف (`shouldStop`) قبل `rebuildTunnel()`؛ فإذا أغلق المستخدم تحديد السرعة ولم تبقَ قواعد حظر نشطة (ولم يكن `Always-On` مفعلاً)، تُتخطى إعادة البناء ويُوقف النفق مباشرة (ويُمرَّر `lastStartId` إلى `stopSelf(startId)` لتجنب سباق إعادة التشغيل، ويُستدعى `stopSelfResult(startId)` دائماً حتى لو وصل أمر إيقاف جديد أثناء إغلاق قائم كي لا تبقى الخدمة معلّقة).

### 6.3 استمرار الحماية بعد إعادة تشغيل الخدمة
- لا تُصفَّر `vpnWasActive` / `vpnEnabledDesired` في `onDestroy()` إلا عند إيقاف صريح من المستخدم (`ACTION_STOP`). إعادة إنشاء الخدمة أو إيقافها من النظام لا يمحو رغبة المستخدم، فيستطيع `BootReceiver` استعادة الحماية.
- `BootReceiver` يفعّل الاستعادة أيضاً عند وجود قواعد جدار حماية نشطة (منع Wi-Fi أو الموبايل أو الخلفية)، وليس فقط عند تفعيل تحديد السرعة.

### 6.5 استهلاك البطارية واستقرار الخدمة (v1.0.6 + التدقيق العميق)
- **مهلة انتظار ديناميكية لحلقة `Selector`:** (`TunLoopPolicy.selectTimeoutMs`) عند وجود حزم واردة في `inbound` يُستدعى `sel.selectNow()` فوراً دون تعليق؛ وعند خلو الجلسات تماماً ينتظر الـ `Selector` دون مؤقت دوري (`select(0)` حتى `wakeup()` من خيط القراءة) وخيط الكتابة ينتظر عبر `outbound.take()` أثناء التشغيل لمنع استيقاظ المعالج في Doze. وعند وجود جلسات نشطة بمؤقتات تكون المهلة `200ms` (أو `nextWakeupDelayMs()` عند تقييد السرعة)، مع إغلاق الجلسات والـ `Selector` داخل `finally` وتدوير الجلسات (Round-Robin) مع أولوية حزم DNS (`53`) لمنع تجويعها عند `64 Kbps`.
- **تشغيل متكرر للخدمة بأمان:** إذا وصَلَ `ACTION_START` ثانيةً والمحرك يعمل بالفعل، تستدعي `startVpn()` أيضاً `startForeground()` بإشعار الحالة الحالية قبل الخروج؛ لأن Android يفرض استدعاءها خلال 5 ثوانٍ من كل `startForegroundService()` وإلا أوقف الخدمة بخطأ.
- **عرض السرعة اللحظية في الإشعار (`show_speed_in_notification`):** عند تفعيله يقرأ `NetpilotVpnService` عيّنات `TrafficStatsSampler` خاصة به كل ثانية أثناء نشاط الشاشة فقط (ويتوقف مؤقتاً عند إطفاء الشاشة لتوفير البطارية في Doze)، ويحمي استدعاء `postVpnStatusNotification` بقفل الإغلاق حتى لا يُعاد نشر الإشعار بعد `stopForeground`. عند تعطيله يعود نص الإشعار إلى «الحماية مفعّلة».
- **حزم ICMPv6 وغير المدعومة:** تُسقط بأمان في `handleInboundPacket` (بما فيها Echo وNeighbor Discovery) دون تعليق أو تسريب؛ اتصالات TCP/UDP عبر IPv6 تُمرَّر عبر نفس الـ Forwarder أو تُرفض بـ `TCP RST` / `ICMPv6 Unreachable`.

### 6.4 سلامة إغلاق TCP واسترداد التوكنات (v1.0.6)
- **عدم قطع البيانات المخزّنة عند إغلاق الطرف الآخر:** في مهلة `FIN=10s` لا تُغلق الجلسة (`TcpFlowPolicy.shouldCloseFinSession`) ما دام في `downloadQueue` بيانات لم تُرسل أو في `unacked` مقاطع لم يُؤكّدها التطبيق؛ تُمنح مهلة تصريف قصوى `120s` (`FIN_DRAIN_TIMEOUT_MS`) ثم تُغلق الجلسة، ويظل حد إعادة الإرسال (`MAX_RETRIES`) يحمي من جلسة معلّقة. هذا يمنع اقتطاع تنزيل بطيء عند إرسال الخادم `FIN` قبل انتهاء البيانات.
- **استرداد التوكنات عند الكتابة الجزئية/الصفرية:** `flushUpload` و`flushUdpUpload` يستردّان (`refundUpload`) التوكنات المحجوزة للبايتات التي لم يقبلها سوكيت الوجهة (كتابة غير معطّلة جزئية أو `0`)، فلا تُحتسب مرتين ولا يحدث تجويع للرفع.
- **نافذة الاستقبال المعلَنة مع Window Scale:** تُقرَّب النافذة المعلَنة للأسفل (`TcpFlowPolicy.advertisedWindowField`) ولا تُقرَّب لأعلى أبداً، فلا تتجاوز الحد المتاح في طابور الرفع.
- **ثبات خيط مراقبة الواجهة:** `ForegroundAppTracker.runScan` محاط بحماية `RuntimeException` حتى لا يوقف استثناء غير متوقع المهمة الدورية طوال عمر الخدمة.

### 6.6 سلامة الإيقاف وإعادة التشغيل (v1.0.8)
- **إيقاف واحد فقط (Idempotent Shutdown):** قرار بدء الإيقاف يُتخذ ذرّياً داخل `lifecycleLock`؛ أي استدعاء ثانٍ لـ `stopVpn()` أو `onDestroy()` أثناء الإيقاف لا يعيد تنظيف الخدمة مرتين. وإذا فشل `startService(ACTION_STOP)` (مثل قيود الخلفية عند الإيقاف من الودجت أو البلاط) يُسجَّل `USER_STOPPED` قبل `stopService`، فيحتفظ `onDestroy` بسبب الإيقاف الصريح ويمسح `vpnWasActive`/`vpnEnabledDesired` بدلاً من اعتباره إيقافاً من النظام.
- **مقاومة التطبيقات المحذوفة أثناء بناء النفق:** `establishTunnel` يتجاهل `NameNotFoundException` و`RuntimeException` لكل من اسم حزمة التطبيق نفسه وحزم `disallowed`، فلا يفشل النفق بسبب تطبيق أُزيل في نفس اللحظة.
- **فشل `protect(socket)`:** يُغلق السوكيت المحمي فوراً ويُرسل `TCP RST` أو يُسقط حزمة UDP دون فتح اتصال غير محمي.
- **حزم DNS/IPv6 غير القياسية:** تُفلتر خوادم DNS غير الصالحة ويُتجاهل `addDnsServer` الفاشل مع الاحتفاظ بـ `8.8.8.8` كاحتياطي، وتُرفض الحزم المشوّهة أو المقطوعة في `IpParser`/`Udp.parse`/`Tcp.parse` بأمان.
- **إلغاء المهام المجدولة:** `ForegroundAppTracker` يستخدم `ScheduledThreadPoolExecutor` مع `removeOnCancelPolicy = true` حتى لا تتراكم مهام ملغاة عند تكرار فتح/إغلاق الشاشة.

### 6.7 تدقيق الضغط الطويل وتبدّل الشبكة (v1.0.9)
- **حدود الذاكرة:** سقف `512` جلسة TCP متزامنة (رفض الجديد بـ `RST`)، وسقف `256 KB` لمقاطع `unacked` لكل جلسة عبر `TcpSession.unackedBytes` (يتوقف `pumpDownload` عند بلوغه)، وتقليص طابور انتظار UDP لكل اتجاه إلى `32` حزمة؛ جلسات UDP تُطرد LRU عند بلوغ `512`.
- **عدم قطع الرفع عند FIN:** `maybeCloseIfDone` لا يغلق الجلسة إلا بعد تفريغ `uploadQueue` وإغلاق الإرسال (`uploadShutdown`)، ويُحسب طابور الرفع ضمن `TcpFlowPolicy.hasPendingDelivery` فلا تُقطع بيانات الرفع أثناء الخنق.
- **تبدّل الشبكة الفوري:** `NetpilotVpnService` يستمع إلى `registerDefaultNetworkCallback` ويعيد حساب القواعد وخوادم DNS/دعم IPv6 عبر `applyConfiguration` فور `onAvailable`/`onLost`/`onCapabilitiesChanged`؛ و`MonitorViewModel` و`DashboardViewModel` يشتركان في `NetworkStateProvider.observeNetworkChanges()` (يمسك `NetworkCallback` ويرسل فقط عند تغيّر النوع أو المعرّف) لتحديث البيانات والاسم فوراً.

### 6.8 استجابة فورية عند رفع السرعة (v1.0.10)
- **تحديث السرعة للأعلى وإلغاء التقييد:** في `TokenBucket.updateRate` عند رفع المعدل يُضبط `availableTokens = capacityBytes` بعد تحديث السعة، وفي `TokenBucketTrafficShaper.updateRates` تُصفَّر `downloadWakeAtNs`/`uploadWakeAtNs` عند تغيّر الحد، وفي `setEnabled(false)` تُصفَّر المؤقتات وتُجدَّد سعة الدلوين فوراً؛ إلى جانب ذلك يستدعي `NetpilotVpnService` بعد كل `updateRates(...)` دالة `engine?.wakeUp()`، وكذلك في `applyConfiguration` عند تغيير `speedLimitEnabled` إلى `false`.
- **wakeUp في Forwarder:** `TunForwarder.wakeUp()` يستدعي `selector?.wakeup()` ويرفع علماً يُعالجه خيط الـ Selector فوراً بإعادة فحص `updateTcpInterest`/`updateUdpInterest` لكل الجلسات النشطة (`refreshAllInterests`) دون لمس حالة الجلسات من خيوط أخرى، ثم تُستأنف المضخة (`pumpShapedSessions`) بالرصيد الجديد.
- **«بدون حدود»:** إطفاء التقييد مع عدم وجود قواعد حظر نشطة يُوقف الـ VPN فوراً (`shouldStop`)، ومع وجود حظر نشط يُعاد بناء النفق بإضافة التطبيقات المسموح بها إلى `addDisallowedApplication` لتتجاوز النفق بسرعة كاملة فوراً.
- **حظر صامت:** رفض الاتصال لا يُصدر أي إشعار؛ يبقى التطبيق محظوراً حتى يغيّر المستخدم قاعدته من شاشة الجدار.

### 6.9 تطبيق قواعد السرعة حسب الشبكة وتنبيه الشبكة الجديدة (v1.0.13)
- عند تغيّر الشبكة (`onAvailable` / `onCapabilitiesChanged` / `onLost`) أو عند بدء الخدمة/المزامنة:
  - تُقرأ هوية الشبكة الحالية عبر `NetworkSpeedPolicy.buildNetworkKey(networkType, identifier)` (`WIFI:<ssid>` أو `MOBILE:<subId>`؛ مع تجاهل المعرّفات غير المتاحة أو `<unknown ssid>`).
  - إذا وُجدت قاعدة محفوظة في `network_speed_rules` بـ `configuredByUser = true`، تُحدَّث قيم `speedLimitEnabled` و`downloadLimitKbps` و`uploadLimitKbps` في `SettingsDataStore` فوراً، فيلتقطها مجمّع الإعدادات في `NetpilotVpnService` ويطبّقها لحظياً.
  - إذا كانت الشبكة جديدة (`rule == null`) ولم يُكتم تنبيهها، لا تُعدَّل السرعة تلقائياً، ويُرسل إشعار غير مزعج عبر `NotificationHelper` بمهلة/عدم تكرار لنفس `networkKey` مع زرّي «تحديد السرعة» و«بدون حدود».

### 6.10 حارس انقطاع الواي فاي المفاجئ (`Wi-Fi Drop -> Mobile Guard` — v1.0.14)
- **الكشف النقي (`WifiDropGuardPolicy` في `domain/`):** يراقب الانتقال الفعلي من `NetworkType.WIFI` إلى `NetworkType.MOBILE` عندما تكون ميزة «حماية عند انقطاع الواي فاي» مفعّلة والحماية نشطة.
- **التطبيق المؤقت بدون إفساد قاعدة الواي فاي:** يضبط خفض السرعة فوراً إلى `64 Kbps` للتحميل والرفع في `SettingsDataStore` (ويستقبله المحرك لحظياً) مع الإبقاء على قاعدة الواي فاي المحفوظة في `network_speed_rules` دون أي تعديل عليها.
- **إشعار تفاعلي:** يُرسل إشعار على `CHANNEL_ALERTS`: «انقطع الواي فاي وتحولت لبيانات الهاتف — تم خفض السرعة إلى 64 Kbps لحماية الباقة» مع زرّي «إلغاء الخفض» (يعيد السرعة لوضع بلا حدود `0/0`) و«الوضع العادي للموبايل» (يطبق قاعدة بيانات الهاتف المحفوظة أو يعيد التقييم العادي دون خفض الحارس) عبر `WifiDropGuardActionReceiver` (`exported = false`).

### 6.11 سماح مؤقت للتطبيق المحظور أثناء الفتح (اختياري)
- **المصدر:** `foreground_override_enabled` في `DataStore` (مطفي افتراضياً) يُقرأ في `NetpilotVpnService` ويوضع في `FirewallSnapshot.foregroundOverrideEnabled`، ويُحدَّث لحظياً عبر `applyConfiguration`.
- **القرار (`FirewallPolicy.isAllowed(..., allowForegroundOverride)`):** عند تفعيل المفتاح يُرفع أي حظر شبكي للتطبيق الموجود فعلياً في المقدمة (`ForegroundAppTracker` عبر `FirewallEvaluator`) — سواء كان بقاعدة صريحة أو بأي حظر آخر — لأن المستخدم يستخدم التطبيق أمام عينيه الآن. المفتاح المطفأ يُبقي السلوك الصارم تماماً كما كان.
- **العودة الفورية:** بمجرد خروج التطبيق من المقدمة يعود `isAllowed` للحظر الطبيعي، وتُقطع جلساته في `sweepSessions` كأي جلسة أصبحت محظورة.
