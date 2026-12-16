# تصميم محرك الـ VPN والتحكم في الشبكة — `Netpilot` ⚡🛡️

> يجمع `NetpilotVpnService` بين **جدار الحماية**، **حظر الخلفية**، **تحديد السرعة**، و**تسجيل آخر اتصال دقيق** في نفق محلي واحد (`10.111.222.1/32`).

---

## 1) وضعا التشغيل الذكيان (Dual-Mode Engine)

لتحقيق أفضل أداء وأقل استهلاك بطارية، يعمل `NetpilotVpnService` بأحد وضعين تلقائياً:

- **آلة العمل في كل الأوضاع:** يُستثنى تطبيق `Netpilot` نفسه دائماً عبر `addDisallowedApplication(BuildConfig.APPLICATION_ID)` في **جميع** الأوضاع (`Bypass-All`، `Firewall-Only`، و`Shaper`) لمنع الدوران اللانهائي.

### الوضع الأول: وضع التمرير السريع (`Firewall-Only Mode` — تحديد السرعة مغلق)
- **آلية العمل:**
  - التطبيقات **المسموح لها دائماً** على الشبكة الحالية (أي التي **لا** تملك قاعدة منع ولا تملك `blockInBackground = true` — **بشرط أن تكون جميع الحزم المشتركة في نفس الـ `UID` مسموحةً دائماً**) تُضاف إلى `VpnService.Builder.addDisallowedApplication(packageName)`.
  - النتيجة: تمر هذه التطبيقات مباشرة عبر نظام أندرويد **بدون دخول الـ VPN** ← سرعة كاملة 100% واستهلاك بطارية شبه معدوم.
  - التطبيقات **المحظورة** تدخل حزمها إلى واجهة الـ `TUN` ليتم رفضها فوراً بـ **`TCP RST`** (لحزم TCP) أو **`ICMPv4/v6 Unreachable`** (لحزم UDP) بدلاً من الإسقاط الصامت لتجنب تعليق التطبيقات واستنزاف البطارية.
  - التطبيقات التي عليها **`blockInBackground = true`** تدخل هي أيضاً نفق الـ `TUN` وتمر عبر نواة **`Userspace TCP/UDP Forwarder`** (بدون `TokenBucket` في هذا الوضع): إذا كان التطبيق في الخلفية يُرفض اتصاله بـ `TCP RST`/`ICMP Unreachable`، وإذا كان في الواجهة يُمرّر فوراً عبر السوكيت المحمي — وذلك لحظياً من الذاكرة (`ConcurrentHashMap`) دون إعادة بناء الـ `TUN` (`establish()`).
  - *(حالة خاصة)*: إذا فعّل المستخدم `Always-on VPN` من إعدادات النظام مع إيقاف الجدار ومحدد السرعة من داخل التطبيق، يعمل النفق في وضع `Bypass-All` (`addDisallowedApplication` لكل التطبيقات).

### الوضع الثاني: وضع التحكم في السرعة (`Shaper + Firewall Mode` — تحديد السرعة مفعل)
- **آلية العمل:**
  - يُستثنى تطبيق `Netpilot` نفسه فقط عبر `addDisallowedApplication(BuildConfig.APPLICATION_ID)` لمنع الدوران اللانهائي (`Routing Loop`).
  - جميع التطبيقات الأخرى تمر عبر الـ `TUN` إلى **Userspace TCP/UDP Forwarder**:
    - يستخرج المحرك الـ `UID` الخاص بالاتصال عبر:
      - **Android 10+ (API 29+):** `ConnectivityManager.getConnectionOwnerUid()`.
      - **Android 8.0–9.0 (API 26–28):** قراءة وتحليل جداول `/proc/net/tcp` و `/proc/net/tcp6` و `/proc/net/udp` و `/proc/net/udp6` ومطابقة عنوان ومنفذ المصدر/الوجهة (مع تحويل عناوين IPv4-mapped IPv6 بصيغة `0000000000000000FFFF0000xxxxxxxx` بترتيب Little-Endian) واستخدام Cache قصير الأمد لتقليل قراءة `/proc`.
      - **سياسة الـ `UID` غير المعروف (`-1`) و`Private DNS`:** في وضع `Blacklist` يُسمح بالحزمة مؤقتاً؛ وفي `Whitelist` يُسمح لـ `UID -1` / `UID 0` / `AID_DNS (1051)` بحزم DNS (`UDP/53` و`TCP/853` لـ Private DNS DoT) ويُرفض ما عداه.
    - **جدول تقييم القواعد (`Blacklist` vs `Whitelist`):** في `Blacklist` يُسمح بالتطبيق ما لم توجد قاعدة منع صريحة؛ في `Whitelist` يُمنع التطبيق ما لم توجد قاعدة سماح صريحة في `firewall_rules` (أو كان ضمن استثناءات النظام الافتراضية المسموحة).
    - يفحص قواعد جدار الحماية + حالة الخلفية: إذا كان محظوراً ← يُرفض الاتصال بـ `TCP RST` أو `ICMP Unreachable`.
    - إذا كان مسموحاً ← يفتح سوكيت خارجي محمي عبر `VpnService.protect(socket)`.
    - يمرر البيانات عبر خوارزمية **Token Bucket** المستقلة للتحميل والرفع.

---

## 2) خوارزمية تحديد السرعة (`Token Bucket Rate Limiter`)

تعمل الخوارزمية في `domain/engine/TokenBucket.kt` (كود Kotlin نقي قابل للاختبار بـ Unit Tests):

- **المتغيرات:**
  - `rateBytesPerSec`: الحد الأقصى بالبايت/ثانية (`bitsPerSec / 8` وفق المعيار القياسي `1 Kbps = 1,000 bps = 125 B/s`). مثال: `64 Kbps = 8,000 B/s`، `20 Mbps = 2,500,000 B/s`.
  - `capacityBytes`: حجم الدلو (`Burst`، مثلاً `0.5 * rateBytesPerSec` بحد أدنى `4 KB` وحد أقصى `256 KB`) لمنع التقطيع.
  - `availableTokens`: الرصيد المتاح حالياً من البايتات.
- **دالة النواة النقية (`tryConsume`) والضغط العكسي (`Backpressure`):**
  - تأخذ `requestedBytes` وتجدد الرصيد وفق `elapsedNs = maxOf(0L, timeProvider() - lastRefillNs)`.
  - تستهلك بحد أقصى `allowed = minOf(requestedBytes, capacityBytes)` (حتى لا تتوقف القراءة إذا كان `requestedBytes > capacityBytes`).
  - إذا توفرت التوكنات: تخصم وتُرجع `Allowed(bytes = allowed)`.
  - إذا لم تتوفر: تُرجع `Throttled(waitNanos)` دون أي `Thread.sleep`:
    - **للتحميل (`Download`):** يُزيل `NioSelectorThread` إشارة `OP_READ` من `SelectionKey` الخاص بالسوكيت المحمي ويعيد تفعيلها بعد `waitNanos` (مع حساب `Selector.select(nextWakeupMs)` بدقة وتقليص `SO_RCVBUF`/`SO_SNDBUF` نسبياً مع السرعة المضبوطة).
    - **للرفع (`Upload`):** تُستثنى حزم `TCP ACK` الصفرية (`payload == 0`) من التقييد؛ وتُستخدم طوابير محدودة لكل `TcpSession` مع تقليص `receiveWindow (rwnd)` المعلَن في حزم `SYN-ACK`/`ACK` المرسلة إلى `TUN` وإسقاط الزائد فوق الحد الأقصى للطابور حتى يبطئ TCP المحلي تلقائياً دون استهلاك الذاكرة أو تعطيل `TunReaderThread`.
- **تعديل السرعة الفوري:**
  - تحديث `rateBytesPerSec` لحظياً عبر `@Volatile` / `AtomicLong` دون قطع الاتصالات المفتوحة.

---

## 3) آلية حظر الإنترنت في الخلفية (`Background Blocker`)

1. يراقب `ForegroundAppTracker` التطبيق الظاهر حالياً على الشاشة باستخدام `UsageStatsManager.queryEvents()` (بفترة فحص `1000 ms` عند تفعيل الشاشة فقط، مع نافذة استرجاع مبدئية 24 ساعة عند بدء الخدمة أو `SCREEN_ON`، ويتوقف عند `ACTION_SCREEN_OFF`). إذا سُحبت صلاحية `PACKAGE_USAGE_STATS` يتوقف التتبع بأمان.
2. يتجاهل المتتبع حزم النظام العابرة (`com.android.systemui`، `com.android.permissioncontroller`، ولوحات المفاتيح `IME`)، ويطبق مهلة سماح **2–3 ثوانٍ** قبل قطع اتصالات التطبيق بعد خروجه من الواجهة.
3. عند إطفاء الشاشة (`SCREEN_OFF`): يُعتبر **لا يوجد تطبيق في الواجهة**، فتُحظر جميع التطبيقات التي لديها `blockInBackground = true`.
4. عند فتح أي تطبيق له `blockInBackground = true`:
   - يتعرف المتتبع على `ACTIVITY_RESUMED` ← يُرفع الحظر فوراً في جدول الذاكرة (`ConcurrentHashMap`) دون قطع اتصالات التطبيقات الأخرى ودون إعادة استدعاء `Builder.establish()`.

---

## 5) المواصفات البروتوكولية للـ `Userspace TCP/UDP Forwarder`
- **إعداد `VpnService.Builder`:** `setMtu(1500)`، `addAddress("10.111.222.1", 32)`، `addRoute("0.0.0.0", 0)`، وإضافة عنوان ومسار `IPv6` (`fd00:1:fd00:1:fd00:1:fd00:1/128` و`::/0`) **فقط** عندما تدعم الشبكة الفيزيائية النشطة IPv6 في `LinkProperties` (أو إرجاع `ICMPv6 Unreachable` فوراً عند `ENETUNREACH`)، وقراءة DNS الشبكة عبر `LinkProperties.dnsServers` (مع `8.8.8.8` كاحتياطي).
- **تحليل الحزم والـ Checksum:** فحص `IPv4` (`IHL`) و`IPv6` (`40B header`)، وحساب **IPv4 Header Checksum** و**TCP/UDP Pseudo-Header Checksum** و**ICMPv4/v6 Checksum** بدقة قبل الكتابة للـ `TUN`. حزمة الرفض: TCP ← `RST`/`RST+ACK`، UDP ← `ICMPv4 Type 3 Code 13` / `ICMPv6 Type 1 Code 1`.
- **آلة حالات TCP (`TcpSession`):** مفتاح `(protocol=6, srcIp, srcPort, dstIp, dstPort)`، حالات `SYN_RECEIVED -> ESTABLISHED -> FIN_WAIT/CLOSE_WAIT -> CLOSED` عبر `SocketChannel` غير معطل (`protect`)، تتبع `seq/ack/receiveWindow` مع دعم **TCP Window Scale (RFC 7323)** و**MSS clamping** (`1460` لـ IPv4 / `1440` لـ IPv6)، ومهل زمنية (`SYN=10s`, `ESTABLISHED idle=300s`, `FIN=10s`).
- **جدول `UDP NAT`:** مفتاح `(protocol=17, srcIp, srcPort, dstIp, dstPort)` عبر `DatagramChannel` محمي، بمهلة `30s` لـ DNS (`53`) و`60s` لباقي UDP، وبحد أقصى `512` جلسة متزامنة (طرد الأقدم LRU لمنع استنفاد File Descriptors).
- **نموذج الخيوط وإعادة البناء (`Re-establish`):**
  - 3 خيوط متعاونات: `TunReaderThread` (`32 KB` buffer) ← `NioSelectorThread` (`Selector.select(nextWakeupMs)`) ← `TunWriterThread` (`BlockingQueue` تسلسلي).
  - يُستدعى `rebuildTun()` (`establish()`) عند تغيير وضع التشغيل (`Bypass-All` / `Firewall-Only` / `Shaper`)، أو تغيّر مجموعة `disallowedPackages` في `Firewall-Only`، أو تبدّل الشبكة الفيزيائية (`Wi-Fi <-> Mobile`) لتحديث `dnsServers` وحالة IPv6.
  - عند حظر `UID` أو دخوله الخلفية مع `blockInBackground = true`، يُغلق `NioSelectorThread` كل سوكيتاته النشطة فوراً ويرسل `RST` للعميل.
