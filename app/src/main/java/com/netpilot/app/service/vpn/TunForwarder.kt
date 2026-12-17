package com.netpilot.app.service.vpn

import com.netpilot.app.domain.engine.ReadIdleBackoff
import com.netpilot.app.domain.engine.TcpFlowPolicy
import com.netpilot.app.domain.engine.TunLoopPolicy
import com.netpilot.app.service.vpn.packet.Icmp
import com.netpilot.app.service.vpn.packet.IpParser
import com.netpilot.app.service.vpn.packet.IpPacket
import com.netpilot.app.service.vpn.packet.IpProtocol
import com.netpilot.app.service.vpn.packet.Tcp
import com.netpilot.app.service.vpn.packet.TcpFlags
import com.netpilot.app.service.vpn.packet.TcpSegment
import com.netpilot.app.service.vpn.packet.Udp
import com.netpilot.app.service.vpn.packet.UdpDatagram
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.CancelledKeyException
import java.nio.channels.DatagramChannel
import java.nio.channels.NetworkChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.ArrayDeque
import java.util.Random
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Userspace TCP/UDP forwarder for the local TUN interface (docs/05-vpn-engine.md §5).
 * Three cooperative threads: TUN reader -> selector loop -> TUN writer.
 * All session state is touched only by the selector thread.
 */
class TunForwarder(
    private val tunInput: FileInputStream,
    private val tunOutput: FileOutputStream,
    private val protector: SocketProtector,
    private val uidResolver: ConnectionUidResolver,
    private val evaluator: FirewallEvaluator,
    private val tracker: ForegroundAppTracker,
    private val trafficShaper: TrafficShaper = NoOpTrafficShaper,
    private val isSpeedShapingExempt: (Int) -> Boolean = { false },
) {

    private val running = AtomicBoolean(false)
    private val wakeUpRequested = AtomicBoolean(false)
    private val inbound = LinkedBlockingQueue<ByteArray>(INBOUND_CAPACITY)
    private val outbound = LinkedBlockingQueue<ByteArray>(OUTBOUND_CAPACITY)

    @Volatile
    private var selector: Selector? = null
    private var readerThread: Thread? = null
    private var selectorThread: Thread? = null
    private var writerThread: Thread? = null

    private val tcpSessions = HashMap<FlowKey, TcpSession>()
    private val udpSessions = HashMap<FlowKey, UdpSession>()
    private var tcpRoundRobinCursor = 0
    private var udpRoundRobinCursor = 0
    private val random = Random()
    private val readBuffer: ByteBuffer = ByteBuffer.allocate(READ_CHUNK_BYTES)
    private val udpReadBuffer: ByteBuffer = ByteBuffer.allocate(MAX_UDP_DATAGRAM)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val sel = Selector.open()
        selector = sel
        readerThread = Thread({ runReaderLoop() }, "Netpilot-TunReader").apply {
            isDaemon = true
            start()
        }
        selectorThread = Thread({ runSelectorLoop(sel) }, "Netpilot-Selector").apply {
            isDaemon = true
            start()
        }
        writerThread = Thread({ runWriterLoop() }, "Netpilot-TunWriter").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Stops the forwarder. With [awaitThreads] true the caller waits (bounded) for the
     * selector thread to send RSTs and for the writer to drain them; shutdown passes false
     * so the Android main thread is never blocked by joins.
     */
    /**
     * Wakes the selector thread immediately and asks it to re-evaluate TCP/UDP interest
     * for all active sessions (used after live rate updates or disabling shaping, v1.0.10).
     */
    fun wakeUp() {
        wakeUpRequested.set(true)
        selector?.wakeup()
    }

    fun stop(awaitThreads: Boolean = true) {
        if (!running.compareAndSet(true, false)) return
        selector?.wakeup()
        selectorThread?.interrupt()
        readerThread?.interrupt()
        if (!awaitThreads) {
            writerThread?.interrupt()
            return
        }
        // The selector thread's finally block enqueues RSTs for open TCP sessions; wait for
        // it before interrupting the writer so those RSTs can still be flushed to the TUN.
        try {
            selectorThread?.join(600L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        writerThread?.interrupt()
        try {
            writerThread?.join(300L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        try {
            tunInput.close()
        } catch (_: IOException) {
            // Unblock readerThread after writerThread has flushed queued RSTs.
        }
        try {
            readerThread?.join(200L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun runReaderLoop() {
        val buffer = ByteArray(TUN_READ_BUFFER_BYTES)
        // The TUN fd is non-blocking on Android, so a plain read() returns 0 when the queue is
        // empty. Sleep with exponential backoff instead of spinning a full CPU core.
        var idleSleepMs = ReadIdleBackoff.afterData()
        try {
            while (running.get()) {
                val read = tunInput.read(buffer)
                if (read < 0) break
                if (read == 0) {
                    try {
                        Thread.sleep(idleSleepMs)
                    } catch (_: InterruptedException) {
                        if (!running.get()) break
                    }
                    idleSleepMs = ReadIdleBackoff.afterIdle(idleSleepMs)
                    continue
                }
                idleSleepMs = ReadIdleBackoff.afterData()
                val copy = buffer.copyOf(read)
                if (!inbound.offer(copy)) {
                    // Bounded queue: drop if the selector cannot keep up.
                } else {
                    selector?.wakeup()
                }
            }
        } catch (_: IOException) {
            // Tunnel closed / revoked.
        } catch (_: RuntimeException) {
            // Never crash the process from the reader thread.
        }
    }

    private fun runWriterLoop() {
        try {
            while (true) {
                val packet = try {
                    if (running.get()) {
                        outbound.take()
                    } else {
                        outbound.poll(WRITER_POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    }
                } catch (_: InterruptedException) {
                    if (!running.get()) break else continue
                }
                if (packet == null) {
                    // Keep draining briefly after stop() so queued TCP RSTs are delivered.
                    if (!running.get()) break else continue
                }
                try {
                    tunOutput.write(packet)
                } catch (_: IOException) {
                    break
                }
            }
            while (true) {
                val remaining = outbound.poll() ?: break
                try {
                    tunOutput.write(remaining)
                } catch (_: IOException) {
                    break
                }
            }
        } catch (_: RuntimeException) {
            // Writer failure only stops the tunnel output.
        }
    }

    private fun runSelectorLoop(sel: Selector) {
        try {
            while (running.get()) {
                try {
                    drainInbound()
                    if (inbound.isNotEmpty()) {
                        // Never call sel.select(0L) here: 0L means infinite wait, whereas
                        // selectNow() polls ready channels immediately before draining inbound.
                        try {
                            sel.selectNow()
                        } catch (_: IOException) {
                            break
                        }
                    } else {
                        val timeout = if (tcpSessions.isEmpty() && udpSessions.isEmpty()) {
                            // Zero sessions active: sleep indefinitely until reader calls wakeup().
                            0L
                        } else {
                            computeSelectTimeoutMs()
                        }
                        try {
                            sel.select(timeout)
                        } catch (_: IOException) {
                            break
                        }
                    }
                    if (!running.get()) break
                    if (wakeUpRequested.getAndSet(false)) {
                        refreshAllInterests()
                    }
                    val nowMs = System.currentTimeMillis()
                    processSelectedKeys(sel)
                    pumpShapedSessions(nowMs)
                    sweepSessions(nowMs)
                } catch (_: RuntimeException) {
                    // Never let one bad iteration kill the selector thread silently.
                }
            }
        } finally {
            closeAllSessions()
            try {
                sel.close()
            } catch (_: IOException) {
                // Ignore.
            }
        }
    }

    private fun computeSelectTimeoutMs(): Long {
        // Foreground/background policy transitions must react quickly; when nothing needs
        // attention the loop sleeps for a full second to save battery (docs/05 §6.5).
        return TunLoopPolicy.selectTimeoutMs(
            shaperDelayMs = trafficShaper.nextWakeupDelayMs(),
            hasUrgentTimers = hasUrgentTimers(),
        )
    }

    /** Re-evaluates selector interest for every active session (selector thread only). */
    private fun refreshAllInterests() {
        for (session in tcpSessions.values) {
            if (session.state == TcpState.CLOSED) continue
            // Live rate updates must also retune the kernel receive buffer of open sockets,
            // otherwise a raised limit stays pinned to the old small window.
            if (!isSpeedShapingExempt(session.uid)) applyRemoteReceiveBuffer(session.channel)
            updateTcpInterest(session)
        }
        for (session in udpSessions.values) {
            if (!isSpeedShapingExempt(session.uid)) applyRemoteReceiveBuffer(session.channel)
            updateUdpInterest(session)
        }
    }

    /** True when a session has a pending handshake, unacknowledged data or queued bytes. */
    private fun hasUrgentTimers(): Boolean {
        for (session in tcpSessions.values) {
            if (session.state == TcpState.CLOSED) continue
            if (session.state == TcpState.CONNECTING || session.state == TcpState.SYN_RECEIVED) return true
            if (session.unacked.isNotEmpty()) return true
            if (!session.uploadQueue.isEmpty || !session.downloadQueue.isEmpty) return true
        }
        for (session in udpSessions.values) {
            if (session.pendingUpload.isNotEmpty() || session.pendingDownload.isNotEmpty()) return true
        }
        return false
    }

    /** Retries throttled upload/download queues when the shaper wake timer fires. */
    private fun pumpShapedSessions(nowMs: Long) {
        // Process DNS UDP sessions first so name resolution is never starved at 64 Kbps,
        // then rotate remaining UDP and TCP sessions round-robin.
        val udpSnapshot = ArrayList(udpSessions.values)
        if (udpSnapshot.isNotEmpty()) {
            val dnsFirst = ArrayList<UdpSession>(udpSnapshot.size)
            val otherUdp = ArrayList<UdpSession>(udpSnapshot.size)
            for (s in udpSnapshot) {
                if (s.isDns) dnsFirst.add(s) else otherUdp.add(s)
            }
            for (session in dnsFirst) {
                flushUdpUpload(session, nowMs)
                flushUdpDownload(session, nowMs)
                updateUdpInterest(session)
            }
            if (otherUdp.isNotEmpty()) {
                val start = udpRoundRobinCursor % otherUdp.size
                for (offset in otherUdp.indices) {
                    val session = otherUdp[(start + offset) % otherUdp.size]
                    flushUdpUpload(session, nowMs)
                    flushUdpDownload(session, nowMs)
                    updateUdpInterest(session)
                }
                udpRoundRobinCursor = (start + 1) % otherUdp.size
            }
        }

        // TCP queues must be pumped even while shaping is disabled: when the shaper was turned
        // off mid-transfer the upload/download queues still hold data and OP_WRITE may have
        // been dropped, so skipping this loop would leave the connection stuck forever.
        val tcpSnapshot = ArrayList(tcpSessions.values)
        if (tcpSnapshot.isNotEmpty()) {
            val start = tcpRoundRobinCursor % tcpSnapshot.size
            for (offset in tcpSnapshot.indices) {
                val session = tcpSnapshot[(start + offset) % tcpSnapshot.size]
                if (session.state == TcpState.CLOSED) continue
                flushUpload(session, nowMs)
                if (session.state == TcpState.CLOSED) continue
                pumpDownload(session, nowMs)
                updateTcpInterest(session)
            }
            tcpRoundRobinCursor = (start + 1) % tcpSnapshot.size
        }
    }

    private fun drainInbound() {
        while (true) {
            val packet = inbound.poll() ?: break
            try {
                handleInboundPacket(packet, System.currentTimeMillis())
            } catch (_: RuntimeException) {
                // Malformed packet must never kill the selector loop.
            }
        }
    }

    private fun processSelectedKeys(sel: Selector) {
        val iterator = sel.selectedKeys().iterator()
        while (iterator.hasNext()) {
            val key = iterator.next()
            iterator.remove()
            if (!key.isValid) continue
            try {
                when (val attachment = key.attachment()) {
                    is ChannelAttachment.Tcp -> handleTcpKey(key, attachment.session)
                    is ChannelAttachment.Udp -> handleUdpKey(key, attachment.session)
                    else -> Unit
                }
            } catch (_: CancelledKeyException) {
                // Session closed concurrently.
            } catch (_: IOException) {
                when (val attachment = key.attachment()) {
                    is ChannelAttachment.Tcp -> abortTcpSession(attachment.session, sendRst = true)
                    is ChannelAttachment.Udp -> {
                        closeUdpSession(attachment.session)
                        udpSessions.remove(attachment.session.flowKey)
                    }
                    else -> Unit
                }
            } catch (_: RuntimeException) {
                // Keep the selector alive.
            }
        }
    }

    private fun handleInboundPacket(bytes: ByteArray, nowMs: Long) {
        val ip = IpParser.parse(bytes) ?: return
        if (ip.isFragmented) return
        when (ip.protocol) {
            IpProtocol.TCP -> {
                val tcp = Tcp.parse(ip) ?: return
                handleIncomingTcp(ip, tcp, nowMs)
            }
            IpProtocol.UDP -> {
                val udp = Udp.parse(ip) ?: return
                handleIncomingUdp(ip, udp, nowMs)
            }
            else -> Unit
        }
    }

    // ---------------------------------------------------------------- TCP

    private fun handleIncomingTcp(ip: IpPacket, tcp: TcpSegment, nowMs: Long) {
        val key = FlowKey(
            protocol = IpProtocol.TCP,
            srcIp = ipKey(ip.srcIp),
            srcPort = tcp.srcPort,
            dstIp = ipKey(ip.dstIp),
            dstPort = tcp.dstPort,
        )
        val existing = tcpSessions[key]
        // A previously unresolved UID (-1) is retried so a rule is never missed for the whole
        // lifetime of the connection just because the socket was not readable on the first SYN.
        val uid = when {
            existing != null && existing.uid >= 0 -> existing.uid
            existing != null && nowMs - existing.lastUidResolveMs < UID_RETRY_INTERVAL_MS -> existing.uid
            else -> {
                val resolved = uidResolver.resolve(
                    IpProtocol.TCP, ip.srcIp, tcp.srcPort, ip.dstIp, tcp.dstPort,
                )
                if (existing != null) {
                    existing.lastUidResolveMs = nowMs
                    if (resolved >= 0) existing.uid = resolved
                }
                resolved
            }
        }
        val allowed = evaluator.isAllowed(uid, IpProtocol.TCP, tcp.dstPort, nowMs)
        if (!allowed) {
            if (existing != null) {
                abortTcpSession(existing, sendRst = true)
            } else {
                Tcp.buildRstFor(ip, tcp)?.let { enqueue(it) }
            }
            return
        }

        if (existing == null) {
            if (tcp.hasRst) return
            if (tcp.hasSyn && !tcp.hasAck) {
                createTcpSession(key, uid, ip, tcp, nowMs)
            } else {
                Tcp.buildRstFor(ip, tcp)?.let { enqueue(it) }
            }
            return
        }

        existing.lastActiveMs = nowMs
        if (tcp.hasRst) {
            closeTcpSession(existing, sendRst = false)
            return
        }
        if (tcp.hasSyn && !tcp.hasAck) {
            // Duplicate SYN from the app: resend SYN-ACK once connected/opening.
            if (existing.state == TcpState.CONNECTING) return
            sendSynAck(existing, nowMs)
            return
        }
        if (existing.state == TcpState.CONNECTING) return
        if (existing.state == TcpState.SYN_RECEIVED) {
            if (!tcp.hasAck) return
            if (tcp.ack != Tcp.seqAdd(existing.ourIsn, 1L)) {
                sendSynAck(existing, nowMs)
                return
            }
            existing.state = TcpState.ESTABLISHED
            existing.stateChangedAtMs = nowMs
        }
        if (existing.state == TcpState.CLOSED) return

        if (tcp.hasAck) {
            handleAppAck(existing, tcp, nowMs)
        }
        handleAppPayloadAndFin(existing, tcp, nowMs)
        pumpDownload(existing, nowMs)
        maybeTransitionFinStates(existing)
        maybeCloseIfDone(existing)
        updateTcpInterest(existing)
    }

    private fun createTcpSession(
        key: FlowKey,
        uid: Int,
        ip: IpPacket,
        syn: TcpSegment,
        nowMs: Long,
    ) {
        val sel = selector ?: return
        if (tcpSessions.size >= MAX_TCP_SESSIONS) {
            Tcp.buildRstFor(ip, syn)?.let { enqueue(it) }
            return
        }
        val channel = try {
            SocketChannel.open()
        } catch (_: IOException) {
            Tcp.buildRstFor(ip, syn)?.let { enqueue(it) }
            return
        }
        try {
            channel.configureBlocking(false)
            channel.setOption(StandardSocketOptions.TCP_NODELAY, true)
            if (!isSpeedShapingExempt(uid)) applyRemoteReceiveBuffer(channel)
            if (!protector.protect(channel.socket())) {
                closeQuietly(channel)
                Tcp.buildRstFor(ip, syn)?.let { enqueue(it) }
                return
            }
            val address = InetSocketAddress(InetAddress.getByAddress(ip.dstIp), syn.dstPort)
            val clientWs = syn.windowScaleOption
            val wsNegotiated = clientWs != null
            val appScale = clientWs ?: 0
            val ourScale = if (wsNegotiated) OUR_WINDOW_SCALE else 0
            val mss = if (ip.version == 4) MSS_IPV4 else MSS_IPV6
            val appIsn = syn.seq
            val ourIsn = random.nextInt().toLong() and 0xFFFFFFFFL
            val session = TcpSession(
                flowKey = key,
                uid = uid,
                srcIp = ip.srcIp.copyOf(),
                dstIp = ip.dstIp.copyOf(),
                srcPort = syn.srcPort,
                dstPort = syn.dstPort,
                appIsn = appIsn,
                ourIsn = ourIsn,
                mss = mss,
                wsNegotiated = wsNegotiated,
                appScale = appScale,
                ourScale = ourScale,
                channel = channel,
                lastActiveMs = nowMs,
                stateChangedAtMs = nowMs,
            )
            val immediate = channel.connect(address)
            tcpSessions[key] = session
            if (immediate) {
                val selectionKey = channel.register(sel, SelectionKey.OP_READ, ChannelAttachment.Tcp(session))
                session.selectionKey = selectionKey
                session.state = TcpState.SYN_RECEIVED
                session.stateChangedAtMs = nowMs
                sendSynAck(session, nowMs)
                updateTcpInterest(session)
            } else {
                val selectionKey = channel.register(sel, SelectionKey.OP_CONNECT, ChannelAttachment.Tcp(session))
                session.selectionKey = selectionKey
                session.state = TcpState.CONNECTING
            }
        } catch (_: IOException) {
            closeQuietly(channel)
            tcpSessions.remove(key)
            Tcp.buildRstFor(ip, syn)?.let { enqueue(it) }
        } catch (_: RuntimeException) {
            closeQuietly(channel)
            tcpSessions.remove(key)
            Tcp.buildRstFor(ip, syn)?.let { enqueue(it) }
        }
    }

    private fun handleTcpKey(key: SelectionKey, session: TcpSession) {
        val now = System.currentTimeMillis()
        if (session.state == TcpState.CLOSED) return
        if (key.isConnectable) {
            try {
                if (session.channel.finishConnect()) {
                    session.state = TcpState.SYN_RECEIVED
                    session.stateChangedAtMs = now
                    session.lastActiveMs = now
                    sendSynAck(session, now)
                    updateTcpInterest(session)
                }
            } catch (_: IOException) {
                abortTcpSession(session, sendRst = true)
                return
            } catch (_: RuntimeException) {
                abortTcpSession(session, sendRst = true)
                return
            }
        }
        if (!key.isValid || session.state == TcpState.CLOSED) return
        if (key.isWritable) {
            flushUpload(session, now)
            if (session.state == TcpState.CLOSED) return
        }
        if (key.isValid && key.isReadable) {
            readRemote(session, now)
            if (session.state == TcpState.CLOSED) return
        }
        updateTcpInterest(session)
    }

    private fun sendSynAck(session: TcpSession, nowMs: Long) {
        if (session.state == TcpState.CLOSED) return
        val packet = Tcp.buildPacket(
            srcIp = session.dstIp,
            dstIp = session.srcIp,
            srcPort = session.dstPort,
            dstPort = session.srcPort,
            seq = session.ourIsn,
            ack = session.expectedAppSeq,
            flags = TcpFlags.SYN or TcpFlags.ACK,
            window = advertisedWindowField(session, unscaled = true),
            mss = session.mss,
            windowScale = if (session.wsNegotiated) session.ourScale else null,
        )
        enqueue(packet)
        session.synAckSentAtMs = nowMs
    }

    private fun sendAck(session: TcpSession, nowMs: Long) {
        if (session.state == TcpState.CLOSED) return
        val packet = Tcp.buildPacket(
            srcIp = session.dstIp,
            dstIp = session.srcIp,
            srcPort = session.dstPort,
            dstPort = session.srcPort,
            seq = session.nextSendSeq,
            ack = session.expectedAppSeq,
            flags = TcpFlags.ACK,
            window = advertisedWindowField(session),
        )
        enqueue(packet)
        session.lastActiveMs = nowMs
    }

    private fun handleAppAck(session: TcpSession, tcp: TcpSegment, nowMs: Long) {
        updateAppWindow(session, tcp)
        val ack = tcp.ack
        val diff = Tcp.seqDiff(ack, session.sendBaseSeq)
        if (diff > 0 && Tcp.seqDiff(ack, session.nextSendSeq) <= 0) {
            session.sendBaseSeq = ack
            while (session.unacked.isNotEmpty()) {
                val segment = session.unacked.first()
                val totalLength = segment.data.size.toLong() + if (segment.fin) 1L else 0L
                val segmentEnd = Tcp.seqAdd(segment.seq, totalLength)
                if (Tcp.seqDiff(segmentEnd, ack) <= 0) {
                    session.unacked.removeFirst()
                    session.unackedBytes -= segment.data.size.toLong()
                    if (segment.fin) session.finAckedByApp = true
                } else {
                    val ackedInSegment = Tcp.seqDiff(ack, segment.seq)
                    if (ackedInSegment > 0) {
                        val dropBytes = minOf(ackedInSegment, segment.data.size.toLong()).toInt()
                        val newSeq = Tcp.seqAdd(segment.seq, dropBytes.toLong())
                        val rest = if (dropBytes < segment.data.size) {
                            segment.data.copyOfRange(dropBytes, segment.data.size)
                        } else {
                            ByteArray(0)
                        }
                        val finConsumed = segment.fin && dropBytes == segment.data.size &&
                            ackedInSegment > segment.data.size.toLong()
                        session.unacked.removeFirst()
                        session.unackedBytes -= dropBytes.toLong()
                        if (finConsumed) {
                            session.finAckedByApp = true
                        } else {
                            session.unacked.addFirst(
                                SentSegment(
                                    seq = newSeq,
                                    data = rest,
                                    fin = segment.fin,
                                    sentAtMs = segment.sentAtMs,
                                    retries = segment.retries,
                                ),
                            )
                        }
                    }
                    break
                }
            }
            session.dupAckCount = 0
        } else if (diff == 0L && tcp.payload.isEmpty() && !tcp.hasSyn && !tcp.hasFin) {
            if (session.unacked.isNotEmpty()) {
                session.dupAckCount++
                if (session.dupAckCount == 3) {
                    retransmitOldest(session, nowMs)
                }
            }
        }
    }

    private fun updateAppWindow(session: TcpSession, tcp: TcpSegment) {
        val raw = tcp.window.toLong() and 0xFFFFL
        val actual = if (session.wsNegotiated) raw shl session.appScale else raw
        session.appWindow = actual.coerceAtMost(MAX_APP_WINDOW.toLong()).toInt()
    }

    private fun handleAppPayloadAndFin(session: TcpSession, tcp: TcpSegment, nowMs: Long) {
        val data = tcp.payload
        if (data.isNotEmpty()) {
            val diff = Tcp.seqDiff(tcp.seq, session.expectedAppSeq)
            if (diff > 0) {
                // Gap: request retransmission with duplicate ACK.
                sendAck(session, nowMs)
            } else {
                if (diff > -data.size.toLong()) {
                    val skip = (-diff).toInt()
                    val accepted = if (skip > 0) data.copyOfRange(skip, data.size) else data
                    val queueLimit = if (isSpeedShapingExempt(session.uid)) MAX_UPLOAD_BUFFER else trafficShaper.maxUploadQueueBytes(MAX_UPLOAD_BUFFER)
                    if (session.uploadQueue.size + accepted.size <= queueLimit) {
                        session.uploadQueue.append(accepted)
                        EngineTrafficCounters.addUpload(accepted.size)
                        session.expectedAppSeq = Tcp.seqAdd(session.expectedAppSeq, accepted.size.toLong())
                        session.lastActiveMs = nowMs
                    }
                }
                sendAck(session, nowMs)
                flushUpload(session, nowMs)
            }
        }
        if (tcp.hasFin) {
            val finSeq = Tcp.seqAdd(tcp.seq, data.size.toLong())
            val diff = Tcp.seqDiff(finSeq, session.expectedAppSeq)
            if (diff == 0L) {
                session.expectedAppSeq = Tcp.seqAdd(session.expectedAppSeq, 1L)
                session.appFinReceived = true
                session.stateChangedAtMs = nowMs
                sendAck(session, nowMs)
                flushUpload(session, nowMs)
            } else if (diff < 0) {
                // Retransmitted FIN: re-ack.
                sendAck(session, nowMs)
            }
        }
    }

    private fun flushUpload(session: TcpSession, nowMs: Long) {
        if (!session.channel.isConnected) return
        val exempt = isSpeedShapingExempt(session.uid)
        val maxWindow = if (exempt) RECEIVE_WINDOW_BYTES else trafficShaper.advertisedReceiveWindowBytes(RECEIVE_WINDOW_BYTES)
        val wasWindowZero = (maxWindow - session.uploadQueue.size) < session.mss
        var discardedBytes = 0
        while (!session.uploadQueue.isEmpty) {
            val transferLimit = if (exempt) {
                UPLOAD_CHUNK_BYTES
            } else {
                minOf(
                    UPLOAD_CHUNK_BYTES,
                    trafficShaper.maxTransferChunkBytes(UPLOAD_CHUNK_BYTES),
                )
            }
            val chunk = session.uploadQueue.peek(minOf(transferLimit, session.uploadQueue.size))
            if (chunk.isEmpty()) break
            if (!exempt && !trafficShaper.consumeUpload(session.flowKey.keyString(), chunk.size)) break
            val buffer = ByteBuffer.wrap(chunk)
            val written = try {
                session.channel.write(buffer)
            } catch (_: IOException) {
                abortTcpSession(session, sendRst = true)
                return
            }
            if (written <= 0) {
                // Nothing was accepted by the socket: give the reserved tokens back.
                if (!exempt && written == 0) trafficShaper.refundUpload(chunk.size)
                break
            }
            if (written < chunk.size && !exempt) {
                trafficShaper.refundUpload(chunk.size - written)
            }
            session.uploadQueue.discard(written)
            discardedBytes += written
            session.lastActiveMs = nowMs
        }
        if (wasWindowZero && discardedBytes > 0 && (maxWindow - session.uploadQueue.size) >= session.mss) {
            sendAck(session, nowMs)
        }
        if (session.uploadQueue.isEmpty && session.appFinReceived && !session.uploadShutdown) {
            try {
                session.channel.shutdownOutput()
                session.uploadShutdown = true
            } catch (_: IOException) {
                abortTcpSession(session, sendRst = true)
            } catch (_: RuntimeException) {
                abortTcpSession(session, sendRst = true)
            }
        }
    }

    private fun readRemote(session: TcpSession, nowMs: Long) {
        var totalRead = 0
        val bufferLimit = if (isSpeedShapingExempt(session.uid)) MAX_DOWNLOAD_BUFFER else downloadBufferLimit()
        while (totalRead < MAX_READ_PER_EVENT && session.downloadQueue.size < bufferLimit) {
            val remainingSpace = bufferLimit - session.downloadQueue.size
            readBuffer.clear()
            if (remainingSpace < readBuffer.capacity()) {
                readBuffer.limit(remainingSpace)
            }
            val read = try {
                session.channel.read(readBuffer)
            } catch (_: IOException) {
                abortTcpSession(session, sendRst = true)
                return
            }
            if (read > 0) {
                readBuffer.flip()
                val bytes = ByteArray(read)
                readBuffer.get(bytes)
                session.downloadQueue.append(bytes)
                session.lastActiveMs = nowMs
                totalRead += read
            } else if (read < 0) {
                session.remoteFinReceived = true
                session.stateChangedAtMs = nowMs
                session.lastActiveMs = nowMs
                break
            } else {
                break
            }
        }
        pumpDownload(session, nowMs)
        updateTcpInterest(session)
    }

    private fun pumpDownload(session: TcpSession, nowMs: Long) {
        if (session.state == TcpState.CONNECTING ||
            session.state == TcpState.SYN_RECEIVED ||
            session.state == TcpState.CLOSED
        ) {
            return
        }
        while (true) {
            val outstanding = Tcp.seqDiff(session.nextSendSeq, session.sendBaseSeq).coerceAtLeast(0L)
            val available = session.appWindow.toLong() - outstanding
            if (available <= 0L) break
            if (!session.downloadQueue.isEmpty) {
                if (session.unackedBytes >= MAX_UNACKED_BYTES) break
                val transferLimit = if (isSpeedShapingExempt(session.uid)) {
                    session.mss
                } else {
                    minOf(
                        session.mss,
                        trafficShaper.maxTransferChunkBytes(session.mss),
                    )
                }
                val size = minOf(
                    transferLimit.toLong(),
                    session.downloadQueue.size.toLong(),
                    available,
                ).toInt()
                if (size <= 0) break
                val chunk = session.downloadQueue.peek(size)
                if (!isSpeedShapingExempt(session.uid) && !trafficShaper.consumeDownload(session.flowKey.keyString(), chunk.size)) break
                session.downloadQueue.discard(chunk.size)
                val seq = session.nextSendSeq
                session.nextSendSeq = Tcp.seqAdd(session.nextSendSeq, chunk.size.toLong())
                val packet = Tcp.buildPacket(
                    srcIp = session.dstIp,
                    dstIp = session.srcIp,
                    srcPort = session.dstPort,
                    dstPort = session.srcPort,
                    seq = seq,
                    ack = session.expectedAppSeq,
                    flags = TcpFlags.PSH or TcpFlags.ACK,
                    window = advertisedWindowField(session),
                    payload = chunk,
                )
                enqueue(packet)
                EngineTrafficCounters.addDownload(chunk.size)
                session.unacked.addLast(
                    SentSegment(seq = seq, data = chunk, fin = false, sentAtMs = nowMs, retries = 0),
                )
                session.unackedBytes += chunk.size.toLong()
                session.lastActiveMs = nowMs
            } else if (session.remoteFinReceived && !session.finSentToApp) {
                val seq = session.nextSendSeq
                session.nextSendSeq = Tcp.seqAdd(session.nextSendSeq, 1L)
                session.finSeq = seq
                session.finSentToApp = true
                val packet = Tcp.buildPacket(
                    srcIp = session.dstIp,
                    dstIp = session.srcIp,
                    srcPort = session.dstPort,
                    dstPort = session.srcPort,
                    seq = seq,
                    ack = session.expectedAppSeq,
                    flags = TcpFlags.FIN or TcpFlags.ACK,
                    window = advertisedWindowField(session),
                )
                enqueue(packet)
                session.unacked.addLast(
                    SentSegment(seq = seq, data = ByteArray(0), fin = true, sentAtMs = nowMs, retries = 0),
                )
                session.lastActiveMs = nowMs
            } else {
                break
            }
        }
    }

    private fun retransmitOldest(session: TcpSession, nowMs: Long) {
        if (session.state == TcpState.CLOSED) return
        val segment = session.unacked.firstOrNull() ?: return
        if (segment.retries >= MAX_RETRIES) {
            abortTcpSession(session, sendRst = true)
            return
        }
        val flags = if (segment.fin) TcpFlags.FIN or TcpFlags.ACK else TcpFlags.PSH or TcpFlags.ACK
        val packet = Tcp.buildPacket(
            srcIp = session.dstIp,
            dstIp = session.srcIp,
            srcPort = session.dstPort,
            dstPort = session.srcPort,
            seq = segment.seq,
            ack = session.expectedAppSeq,
            flags = flags,
            window = advertisedWindowField(session),
            payload = segment.data,
        )
        enqueue(packet)
        segment.sentAtMs = nowMs
        segment.retries++
    }

    private fun updateTcpInterest(session: TcpSession) {
        val key = session.selectionKey ?: return
        if (!key.isValid || session.state == TcpState.CLOSED) return
        try {
            val ops = if (session.state == TcpState.CONNECTING) {
                SelectionKey.OP_CONNECT
            } else {
                var value = 0
                if (!session.remoteFinReceived &&
                    session.downloadQueue.size < (if (isSpeedShapingExempt(session.uid)) MAX_DOWNLOAD_BUFFER else downloadBufferLimit()) &&
                    (isSpeedShapingExempt(session.uid) || !trafficShaper.isDownloadThrottled())
                ) {
                    value = value or SelectionKey.OP_READ
                }
                if (!session.uploadQueue.isEmpty && (isSpeedShapingExempt(session.uid) || !trafficShaper.isUploadThrottled())) {
                    value = value or SelectionKey.OP_WRITE
                }
                value
            }
            if (key.interestOps() != ops) {
                key.interestOps(ops)
            }
        } catch (_: CancelledKeyException) {
            // Session already closed.
        }
    }

    private fun maybeTransitionFinStates(session: TcpSession) {
        if (session.state == TcpState.ESTABLISHED) {
            if (session.appFinReceived && session.remoteFinReceived) {
                session.state = TcpState.CLOSING
            } else if (session.appFinReceived) {
                session.state = TcpState.FIN_WAIT
            } else if (session.remoteFinReceived) {
                session.state = TcpState.CLOSE_WAIT
            }
        }
    }

    private fun maybeCloseIfDone(session: TcpSession) {
        if (session.state == TcpState.CLOSED) return
        val downloadDone = session.remoteFinReceived &&
            session.downloadQueue.isEmpty &&
            session.finSentToApp &&
            session.finAckedByApp
        val uploadDone = session.uploadQueue.isEmpty && session.uploadShutdown
        if (downloadDone && session.appFinReceived && uploadDone) {
            closeTcpSession(session, sendRst = false)
        }
    }

    private fun abortTcpSession(session: TcpSession, sendRst: Boolean) {
        if (session.state == TcpState.CLOSED) return
        if (sendRst) {
            val packet = Tcp.buildSessionRst(
                srcIp = session.dstIp,
                dstIp = session.srcIp,
                srcPort = session.dstPort,
                dstPort = session.srcPort,
                seq = session.nextSendSeq,
                ack = session.expectedAppSeq,
            )
            enqueue(packet)
        }
        closeTcpSession(session, sendRst = false)
    }

    private fun closeTcpSession(session: TcpSession, sendRst: Boolean) {
        if (session.state == TcpState.CLOSED) return
        if (sendRst) {
            val packet = Tcp.buildSessionRst(
                srcIp = session.dstIp,
                dstIp = session.srcIp,
                srcPort = session.dstPort,
                dstPort = session.srcPort,
                seq = session.nextSendSeq,
                ack = session.expectedAppSeq,
            )
            enqueue(packet)
        }
        session.state = TcpState.CLOSED
        try {
            session.selectionKey?.cancel()
        } catch (_: RuntimeException) {
            // Ignore.
        }
        session.selectionKey = null
        closeQuietly(session.channel)
        tcpSessions.remove(session.flowKey)
    }

    // ---------------------------------------------------------------- UDP

    private fun handleIncomingUdp(ip: IpPacket, datagram: UdpDatagram, nowMs: Long) {
        val key = FlowKey(
            protocol = IpProtocol.UDP,
            srcIp = ipKey(ip.srcIp),
            srcPort = datagram.srcPort,
            dstIp = ipKey(ip.dstIp),
            dstPort = datagram.dstPort,
        )
        val existing = udpSessions[key]
        val uid = when {
            existing != null && existing.uid >= 0 -> existing.uid
            existing != null && nowMs - existing.lastUidResolveMs < UID_RETRY_INTERVAL_MS -> existing.uid
            else -> {
                val resolved = uidResolver.resolve(
                    IpProtocol.UDP, ip.srcIp, datagram.srcPort, ip.dstIp, datagram.dstPort,
                )
                if (existing != null) {
                    existing.lastUidResolveMs = nowMs
                    if (resolved >= 0) existing.uid = resolved
                }
                resolved
            }
        }
        val allowed = evaluator.isAllowed(uid, IpProtocol.UDP, datagram.dstPort, nowMs)
        if (!allowed) {
            if (existing != null) {
                closeUdpSession(existing)
                udpSessions.remove(key)
            }
            Icmp.buildUnreachable(ip)?.let { enqueue(it) }
            return
        }

        val session = existing ?: createUdpSession(
            key = key,
            uid = uid,
            ip = ip,
            datagram = datagram,
            nowMs = nowMs,
        ) ?: return
        session.lastActiveMs = nowMs
        if (datagram.payload.isNotEmpty()) {
            if (session.pendingUpload.size >= MAX_UDP_PENDING_QUEUE) {
                session.pendingUpload.removeFirst()
            }
            session.pendingUpload.addLast(datagram.payload)
            flushUdpUpload(session, nowMs)
        }
    }

    private fun flushUdpUpload(session: UdpSession, nowMs: Long) {
        val flowKey = session.flowKey.keyString()
        val exempt = isSpeedShapingExempt(session.uid)
        while (session.pendingUpload.isNotEmpty()) {
            val payload = session.pendingUpload.first()
            if (!exempt && !trafficShaper.consumeUpload(flowKey, payload.size)) break
            val written = try {
                session.channel.write(ByteBuffer.wrap(payload))
            } catch (_: IOException) {
                closeUdpSession(session)
                udpSessions.remove(session.flowKey)
                return
            }
            if (written <= 0) {
                if (written == 0 && !exempt) trafficShaper.refundUpload(payload.size)
                break
            }
            if (written < payload.size && !exempt) {
                trafficShaper.refundUpload(payload.size - written)
            }
            EngineTrafficCounters.addUpload(written)
            session.pendingUpload.removeFirst()
            session.lastActiveMs = nowMs
        }
    }

    private fun flushUdpDownload(session: UdpSession, nowMs: Long) {
        val flowKey = session.flowKey.keyString()
        while (session.pendingDownload.isNotEmpty()) {
            val payload = session.pendingDownload.first()
            if (!isSpeedShapingExempt(session.uid) && !trafficShaper.consumeDownload(flowKey, payload.size)) break
            val packet = Udp.buildPacket(
                srcIp = session.dstIp,
                dstIp = session.srcIp,
                srcPort = session.dstPort,
                dstPort = session.srcPort,
                payload = payload,
            )
            enqueue(packet)
            EngineTrafficCounters.addDownload(payload.size)
            session.pendingDownload.removeFirst()
            session.lastActiveMs = nowMs
        }
    }

    private fun createUdpSession(
        key: FlowKey,
        uid: Int,
        ip: IpPacket,
        datagram: UdpDatagram,
        nowMs: Long,
    ): UdpSession? {
        val sel = selector ?: return null
        if (udpSessions.size >= MAX_UDP_SESSIONS) {
            evictOldestUdpSession()
        }
        val channel = try {
            DatagramChannel.open()
        } catch (_: IOException) {
            return null
        }
        try {
            channel.configureBlocking(false)
            if (!isSpeedShapingExempt(uid)) applyRemoteReceiveBuffer(channel)
            if (!protector.protect(channel.socket())) {
                closeQuietly(channel)
                return null
            }
            val address = InetSocketAddress(InetAddress.getByAddress(ip.dstIp), datagram.dstPort)
            channel.connect(address)
            val session = UdpSession(
                flowKey = key,
                uid = uid,
                srcIp = ip.srcIp.copyOf(),
                dstIp = ip.dstIp.copyOf(),
                srcPort = datagram.srcPort,
                dstPort = datagram.dstPort,
                channel = channel,
                lastActiveMs = nowMs,
                isDns = datagram.dstPort == DNS_PORT,
            )
            val selectionKey = channel.register(sel, SelectionKey.OP_READ, ChannelAttachment.Udp(session))
            session.selectionKey = selectionKey
            udpSessions[key] = session
            return session
        } catch (_: IOException) {
            closeQuietly(channel)
            return null
        } catch (_: RuntimeException) {
            closeQuietly(channel)
            return null
        }
    }

    private fun evictOldestUdpSession() {
        var oldest: UdpSession? = null
        for (session in udpSessions.values) {
            if (oldest == null || session.lastActiveMs < oldest.lastActiveMs) oldest = session
        }
        if (oldest != null) {
            closeUdpSession(oldest)
            udpSessions.remove(oldest.flowKey)
        }
    }

    private fun handleUdpKey(key: SelectionKey, session: UdpSession) {
        if (!key.isReadable) return
        val now = System.currentTimeMillis()
        var processed = 0
        while (processed < MAX_UDP_READS_PER_EVENT &&
            (isSpeedShapingExempt(session.uid) || !trafficShaper.isDownloadThrottled()) &&
            session.pendingDownload.size < MAX_UDP_PENDING_QUEUE
        ) {
            udpReadBuffer.clear()
            val read = try {
                session.channel.read(udpReadBuffer)
            } catch (_: IOException) {
                closeUdpSession(session)
                udpSessions.remove(session.flowKey)
                return
            }
            if (read <= 0) break
            udpReadBuffer.flip()
            // A datagram larger than the TUN MTU cannot be represented as a single IP packet;
            // writing an oversized packet would be rejected, so drop it explicitly.
            val maxPayload = if (session.dstIp.size == 16) {
                TUN_MTU_BYTES - IPV6_UDP_HEADER_BYTES
            } else {
                TUN_MTU_BYTES - IPV4_UDP_HEADER_BYTES
            }
            if (read > maxPayload) {
                udpReadBuffer.clear()
                processed++
                continue
            }
            val payload = ByteArray(read)
            udpReadBuffer.get(payload)
            if (session.pendingDownload.size >= MAX_UDP_PENDING_QUEUE) {
                session.pendingDownload.removeFirst()
            }
            session.pendingDownload.addLast(payload)
            flushUdpDownload(session, now)
            session.lastActiveMs = now
            processed++
        }
        updateUdpInterest(session)
    }

    private fun updateUdpInterest(session: UdpSession) {
        val key = session.selectionKey ?: return
        if (!key.isValid) return
        try {
            val ops = if ((isSpeedShapingExempt(session.uid) || !trafficShaper.isDownloadThrottled()) &&
                session.pendingDownload.size < MAX_UDP_PENDING_QUEUE
            ) {
                SelectionKey.OP_READ
            } else {
                0
            }
            if (key.interestOps() != ops) {
                key.interestOps(ops)
            }
        } catch (_: CancelledKeyException) {
            // Session already closed.
        }
    }

    private fun closeUdpSession(session: UdpSession) {
        try {
            session.selectionKey?.cancel()
        } catch (_: RuntimeException) {
            // Ignore.
        }
        session.selectionKey = null
        closeQuietly(session.channel)
    }

    // ---------------------------------------------------------------- Sweep

    private fun sweepSessions(nowMs: Long) {
        val tcpSnapshot = ArrayList(tcpSessions.values)
        for (session in tcpSnapshot) {
            if (session.state == TcpState.CLOSED) continue
            val allowed = evaluator.isAllowed(session.uid, IpProtocol.TCP, session.dstPort, nowMs)
            if (!allowed) {
                abortTcpSession(session, sendRst = true)
                continue
            }
            when {
                session.state == TcpState.CONNECTING || session.state == TcpState.SYN_RECEIVED -> {
                    val synBackoffMs = SYN_RETRANSMIT_MS shl session.synAckRetries.coerceAtMost(3)
                    if (session.state == TcpState.SYN_RECEIVED &&
                        nowMs - session.synAckSentAtMs >= synBackoffMs
                    ) {
                        if (nowMs - session.stateChangedAtMs > SYN_TIMEOUT_MS ||
                            session.synAckRetries >= MAX_SYN_RETRIES
                        ) {
                            abortTcpSession(session, sendRst = true)
                        } else {
                            session.synAckRetries++
                            sendSynAck(session, nowMs)
                        }
                    } else if (nowMs - session.stateChangedAtMs > SYN_TIMEOUT_MS) {
                        abortTcpSession(session, sendRst = true)
                    }
                }
                session.appFinReceived || session.remoteFinReceived || session.finSentToApp -> {
                    val hasPendingDelivery = TcpFlowPolicy.hasPendingDelivery(
                        downloadQueueBytes = session.downloadQueue.size,
                        unackedSegments = session.unacked.size,
                        uploadQueueBytes = session.uploadQueue.size,
                    )
                    if (TcpFlowPolicy.shouldCloseFinSession(
                            stateChangedAtMs = session.stateChangedAtMs,
                            nowMs = nowMs,
                            finTimeoutMs = FIN_TIMEOUT_MS,
                            finDrainTimeoutMs = FIN_DRAIN_TIMEOUT_MS,
                            hasPendingDelivery = hasPendingDelivery,
                        )
                    ) {
                        closeTcpSession(session, sendRst = false)
                    } else {
                        retransmitDue(session, nowMs)
                    }
                }
                else -> {
                    if (nowMs - session.lastActiveMs > ESTABLISHED_IDLE_MS) {
                        abortTcpSession(session, sendRst = true)
                    } else {
                        retransmitDue(session, nowMs)
                    }
                }
            }
        }

        val udpSnapshot = ArrayList(udpSessions.values)
        for (session in udpSnapshot) {
            val timeout = if (session.isDns) UDP_DNS_TIMEOUT_MS else UDP_TIMEOUT_MS
            val allowed = evaluator.isAllowed(session.uid, IpProtocol.UDP, session.dstPort, nowMs)
            if (!allowed || nowMs - session.lastActiveMs > timeout) {
                closeUdpSession(session)
                udpSessions.remove(session.flowKey)
            }
        }
    }

    private fun retransmitDue(session: TcpSession, nowMs: Long) {
        val oldest = session.unacked.firstOrNull() ?: return
        val backoffMs = RETRANSMIT_INTERVAL_MS shl oldest.retries.coerceAtMost(4)
        if (nowMs - oldest.sentAtMs >= backoffMs) {
            retransmitOldest(session, nowMs)
        }
    }

    private fun closeAllSessions() {
        val tcpSnapshot = ArrayList(tcpSessions.values)
        for (session in tcpSnapshot) {
            // Tell the app its connection is gone instead of leaving a socket that thinks it
            // is ESTABLISHED with stale sequence numbers.
            closeTcpSession(session, sendRst = true)
        }
        tcpSessions.clear()
        val udpSnapshot = ArrayList(udpSessions.values)
        for (session in udpSnapshot) {
            closeUdpSession(session)
        }
        udpSessions.clear()
    }

    // ---------------------------------------------------------------- Utilities

    private fun advertisedWindowField(session: TcpSession, unscaled: Boolean = false): Int {
        val maxWindow = if (isSpeedShapingExempt(session.uid)) {
            RECEIVE_WINDOW_BYTES
        } else {
            trafficShaper.advertisedReceiveWindowBytes(RECEIVE_WINDOW_BYTES)
        }
        val available = (maxWindow - session.uploadQueue.size).coerceAtLeast(0)
        return TcpFlowPolicy.advertisedWindowField(
            availableBytes = available,
            windowScale = if (unscaled) 0 else session.ourScale,
            wsNegotiated = !unscaled && session.wsNegotiated,
        )
    }

    private fun downloadBufferLimit(): Int =
        trafficShaper.downloadBufferBytes(MAX_DOWNLOAD_BUFFER).coerceAtLeast(MSS_IPV4)

    private fun applyRemoteReceiveBuffer(channel: NetworkChannel) {
        val size = trafficShaper.remoteReceiveBufferBytes()
        if (size <= 0) return
        try {
            // A small receive buffer keeps the kernel from reading megabytes ahead of the
            // shaper, which would let the physical interface exceed the configured limit.
            // The effective buffer is roughly twice this value (the kernel doubles it) and
            // may be clamped by net.core.rmem_max, so it bounds the read-ahead rather than
            // matching the limit exactly.
            channel.setOption(StandardSocketOptions.SO_RCVBUF, size)
        } catch (_: IOException) {
            // Keep the platform default.
        } catch (_: RuntimeException) {
            // Option unsupported on this socket: keep the platform default.
        }
    }

    private fun enqueue(packet: ByteArray) {
        if (!outbound.offer(packet)) {
            // Bounded outbound queue; drop when saturated.
        }
    }

    private fun closeQuietly(channel: SocketChannel) {
        try {
            channel.close()
        } catch (_: IOException) {
            // Ignore.
        } catch (_: RuntimeException) {
            // Ignore.
        }
    }

    private fun closeQuietly(channel: DatagramChannel) {
        try {
            channel.close()
        } catch (_: IOException) {
            // Ignore.
        } catch (_: RuntimeException) {
            // Ignore.
        }
    }

    private fun ipKey(ip: ByteArray): String {
        val chars = CharArray(ip.size * 2)
        val digits = "0123456789abcdef"
        for (i in ip.indices) {
            val value = ip[i].toInt() and 0xFF
            chars[i * 2] = digits[value ushr 4]
            chars[i * 2 + 1] = digits[value and 0x0F]
        }
        return String(chars)
    }

    // ---------------------------------------------------------------- Models

    private data class FlowKey(
        val protocol: Int,
        val srcIp: String,
        val srcPort: Int,
        val dstIp: String,
        val dstPort: Int,
    ) {
        fun keyString(): String = "$protocol:$srcIp:$srcPort:$dstIp:$dstPort"
    }

    private sealed interface ChannelAttachment {
        data class Tcp(val session: TcpSession) : ChannelAttachment
        data class Udp(val session: UdpSession) : ChannelAttachment
    }

    private enum class TcpState {
        CONNECTING,
        SYN_RECEIVED,
        ESTABLISHED,
        FIN_WAIT,
        CLOSE_WAIT,
        CLOSING,
        CLOSED,
    }

    private data class SentSegment(
        val seq: Long,
        val data: ByteArray,
        val fin: Boolean,
        var sentAtMs: Long,
        var retries: Int,
    )

    private class TcpSession(
        val flowKey: FlowKey,
        var uid: Int,
        val srcIp: ByteArray,
        val dstIp: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val appIsn: Long,
        val ourIsn: Long,
        val mss: Int,
        val wsNegotiated: Boolean,
        val appScale: Int,
        val ourScale: Int,
        val channel: SocketChannel,
        var lastActiveMs: Long,
        var stateChangedAtMs: Long,
    ) {
        var selectionKey: SelectionKey? = null
        var lastUidResolveMs: Long = 0L
        var state: TcpState = TcpState.CONNECTING
        var expectedAppSeq: Long = Tcp.seqAdd(appIsn, 1L)
        var sendBaseSeq: Long = Tcp.seqAdd(ourIsn, 1L)
        var nextSendSeq: Long = Tcp.seqAdd(ourIsn, 1L)
        var appWindow: Int = 0xFFFF
        var synAckSentAtMs: Long = 0L
        var synAckRetries: Int = 0
        var appFinReceived: Boolean = false
        var uploadShutdown: Boolean = false
        var remoteFinReceived: Boolean = false
        var finSentToApp: Boolean = false
        var finSeq: Long = 0L
        var finAckedByApp: Boolean = false
        var dupAckCount: Int = 0
        var unackedBytes: Long = 0L
        val uploadQueue = ByteQueue()
        val downloadQueue = ByteQueue()
        val unacked = ArrayDeque<SentSegment>()
    }

    private class UdpSession(
        val flowKey: FlowKey,
        var uid: Int,
        val srcIp: ByteArray,
        val dstIp: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val channel: DatagramChannel,
        var lastActiveMs: Long,
        val isDns: Boolean,
    ) {
        var selectionKey: SelectionKey? = null
        var lastUidResolveMs: Long = 0L
        val pendingUpload = ArrayDeque<ByteArray>()
        val pendingDownload = ArrayDeque<ByteArray>()
    }

    companion object {
        const val MSS_IPV4 = 1460
        const val MSS_IPV6 = 1440
        const val DNS_PORT = 53
        const val MAX_UDP_SESSIONS = 512
        const val MAX_TCP_SESSIONS = 512
        private const val TUN_READ_BUFFER_BYTES = 32 * 1024
        private const val INBOUND_CAPACITY = 1_024
        private const val OUTBOUND_CAPACITY = 2_048
        private const val WRITER_POLL_TIMEOUT_MS = 500L
        private const val TUN_MTU_BYTES = 1500
        private const val IPV4_UDP_HEADER_BYTES = 20 + 8
        private const val IPV6_UDP_HEADER_BYTES = 40 + 8
        private const val READ_CHUNK_BYTES = 16 * 1024
        private const val MAX_READ_PER_EVENT = 64 * 1024
        private const val UPLOAD_CHUNK_BYTES = 16 * 1024
        private const val MAX_UDP_DATAGRAM = 65_535
        private const val MAX_UDP_READS_PER_EVENT = 16
        private const val MAX_UDP_PENDING_QUEUE = 32
        private const val MAX_DOWNLOAD_BUFFER = 256 * 1024
        private const val MAX_UPLOAD_BUFFER = 256 * 1024
        private const val MAX_UNACKED_BYTES = 256 * 1024
        private const val RECEIVE_WINDOW_BYTES = 256 * 1024
        private const val OUR_WINDOW_SCALE = 7
        private const val MAX_APP_WINDOW = 16 * 1024 * 1024
        private const val RETRANSMIT_INTERVAL_MS = 300L
        private const val MAX_RETRIES = 10
        private const val SYN_RETRANSMIT_MS = 1_000L
        private const val MAX_SYN_RETRIES = 4
        private const val SYN_TIMEOUT_MS = 10_000L
        private const val FIN_TIMEOUT_MS = 10_000L
        private const val FIN_DRAIN_TIMEOUT_MS = 120_000L
        private const val ESTABLISHED_IDLE_MS = 300_000L
        private const val UDP_DNS_TIMEOUT_MS = 30_000L
        private const val UDP_TIMEOUT_MS = 60_000L
        private const val UID_RETRY_INTERVAL_MS = 250L
    }
}
