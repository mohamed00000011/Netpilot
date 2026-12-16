package com.netpilot.app.service.vpn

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
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.ArrayDeque
import java.util.Random
import java.util.concurrent.LinkedBlockingQueue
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
) {

    private val running = AtomicBoolean(false)
    private val inbound = LinkedBlockingQueue<ByteArray>(INBOUND_CAPACITY)
    private val outbound = LinkedBlockingQueue<ByteArray>(OUTBOUND_CAPACITY)

    @Volatile
    private var selector: Selector? = null
    private var readerThread: Thread? = null
    private var selectorThread: Thread? = null
    private var writerThread: Thread? = null

    private val tcpSessions = HashMap<FlowKey, TcpSession>()
    private val udpSessions = HashMap<FlowKey, UdpSession>()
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

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        selector?.wakeup()
        writerThread?.interrupt()
        readerThread?.interrupt()
        selectorThread?.interrupt()
        try {
            selectorThread?.join(600L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        try {
            writerThread?.join(300L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        try {
            readerThread?.join(200L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun runReaderLoop() {
        val buffer = ByteArray(TUN_READ_BUFFER_BYTES)
        try {
            while (running.get()) {
                val read = tunInput.read(buffer)
                if (read < 0) break
                if (read == 0) continue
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
            while (running.get()) {
                val packet = try {
                    outbound.take()
                } catch (_: InterruptedException) {
                    break
                }
                try {
                    tunOutput.write(packet)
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
                drainInbound()
                if (inbound.isNotEmpty()) continue
                try {
                    val timeout = computeSelectTimeoutMs()
                    sel.select(timeout)
                } catch (_: IOException) {
                    break
                }
                if (!running.get()) break
                val nowMs = System.currentTimeMillis()
                processSelectedKeys(sel)
                pumpShapedSessions(nowMs)
                sweepSessions(nowMs)
            }
        } catch (_: RuntimeException) {
            // Loop exit is handled by finally cleanup.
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
        // Foreground/background policy transitions must react quickly.
        val shaperDelay = trafficShaper.nextWakeupDelayMs()
        return if (shaperDelay > 0L) {
            minOf(SELECT_TIMEOUT_MS, shaperDelay.coerceAtLeast(1L))
        } else {
            SELECT_TIMEOUT_MS
        }
    }

    /** Retries throttled upload/download queues when the shaper wake timer fires. */
    private fun pumpShapedSessions(nowMs: Long) {
        if (!trafficShaper.enabled) {
            // Drain any queue left over right after shaping was disabled.
            for (session in ArrayList(udpSessions.values)) {
                if (session.pendingUpload.isNotEmpty()) flushUdpUpload(session, nowMs)
                if (session.pendingDownload.isNotEmpty()) flushUdpDownload(session, nowMs)
                updateUdpInterest(session)
            }
            return
        }
        val tcpSnapshot = ArrayList(tcpSessions.values)
        for (session in tcpSnapshot) {
            if (session.state == TcpState.CLOSED) continue
            flushUpload(session, nowMs)
            if (session.state == TcpState.CLOSED) continue
            pumpDownload(session, nowMs)
            updateTcpInterest(session)
        }
        val udpSnapshot = ArrayList(udpSessions.values)
        for (session in udpSnapshot) {
            flushUdpUpload(session, nowMs)
            flushUdpDownload(session, nowMs)
            updateUdpInterest(session)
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
        val uid = existing?.uid ?: uidResolver.resolve(
            IpProtocol.TCP, ip.srcIp, tcp.srcPort, ip.dstIp, tcp.dstPort,
        )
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
        val channel = try {
            SocketChannel.open()
        } catch (_: IOException) {
            Tcp.buildRstFor(ip, syn)?.let { enqueue(it) }
            return
        }
        try {
            channel.configureBlocking(false)
            channel.setOption(StandardSocketOptions.TCP_NODELAY, true)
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
            window = advertisedWindowField(session),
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
                val skip = (-diff).toInt()
                if (skip < data.size) {
                    val accepted = if (skip > 0) data.copyOfRange(skip, data.size) else data
                    val queueLimit = trafficShaper.maxUploadQueueBytes(MAX_UPLOAD_BUFFER)
                    if (session.uploadQueue.size + accepted.size <= queueLimit) {
                        session.uploadQueue.append(accepted)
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
        while (!session.uploadQueue.isEmpty) {
            val transferLimit = minOf(
                UPLOAD_CHUNK_BYTES,
                trafficShaper.maxTransferChunkBytes(UPLOAD_CHUNK_BYTES),
            )
            val chunk = session.uploadQueue.peek(minOf(transferLimit, session.uploadQueue.size))
            if (chunk.isEmpty()) break
            if (!trafficShaper.consumeUpload(session.flowKey.keyString(), chunk.size)) break
            val buffer = ByteBuffer.wrap(chunk)
            val written = try {
                session.channel.write(buffer)
            } catch (_: IOException) {
                abortTcpSession(session, sendRst = true)
                return
            }
            if (written <= 0) break
            session.uploadQueue.discard(written)
            session.lastActiveMs = nowMs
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
        val bufferLimit = downloadBufferLimit()
        while (totalRead < MAX_READ_PER_EVENT && session.downloadQueue.size < bufferLimit) {
            readBuffer.clear()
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
                val transferLimit = minOf(
                    session.mss,
                    trafficShaper.maxTransferChunkBytes(session.mss),
                )
                val size = minOf(
                    transferLimit.toLong(),
                    session.downloadQueue.size.toLong(),
                    available,
                ).toInt()
                if (size <= 0) break
                val chunk = session.downloadQueue.peek(size)
                if (!trafficShaper.consumeDownload(session.flowKey.keyString(), chunk.size)) break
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
                session.unacked.addLast(
                    SentSegment(seq = seq, data = chunk, fin = false, sentAtMs = nowMs, retries = 0),
                )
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
                    session.downloadQueue.size < downloadBufferLimit() &&
                    !trafficShaper.isDownloadThrottled()
                ) {
                    value = value or SelectionKey.OP_READ
                }
                if (!session.uploadQueue.isEmpty && !trafficShaper.isUploadThrottled()) {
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
        if (downloadDone && session.appFinReceived) {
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
        val uid = existing?.uid ?: uidResolver.resolve(
            IpProtocol.UDP, ip.srcIp, datagram.srcPort, ip.dstIp, datagram.dstPort,
        )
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
        while (session.pendingUpload.isNotEmpty()) {
            val payload = session.pendingUpload.first()
            if (!trafficShaper.consumeUpload(flowKey, payload.size)) break
            val written = try {
                session.channel.write(ByteBuffer.wrap(payload))
            } catch (_: IOException) {
                closeUdpSession(session)
                udpSessions.remove(session.flowKey)
                return
            }
            if (written <= 0) break
            session.pendingUpload.removeFirst()
            session.lastActiveMs = nowMs
        }
    }

    private fun flushUdpDownload(session: UdpSession, nowMs: Long) {
        val flowKey = session.flowKey.keyString()
        while (session.pendingDownload.isNotEmpty()) {
            val payload = session.pendingDownload.first()
            if (!trafficShaper.consumeDownload(flowKey, payload.size)) break
            val packet = Udp.buildPacket(
                srcIp = session.dstIp,
                dstIp = session.srcIp,
                srcPort = session.dstPort,
                dstPort = session.srcPort,
                payload = payload,
            )
            enqueue(packet)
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
        while (processed < MAX_UDP_READS_PER_EVENT) {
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
            val ops = if (!trafficShaper.isDownloadThrottled() &&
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
                    if (session.state == TcpState.SYN_RECEIVED &&
                        nowMs - session.synAckSentAtMs >= SYN_RETRANSMIT_MS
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
                    if (nowMs - session.stateChangedAtMs > FIN_TIMEOUT_MS) {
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
        if (nowMs - oldest.sentAtMs >= RETRANSMIT_INTERVAL_MS) {
            retransmitOldest(session, nowMs)
        }
    }

    private fun closeAllSessions() {
        val tcpSnapshot = ArrayList(tcpSessions.values)
        for (session in tcpSnapshot) {
            closeTcpSession(session, sendRst = false)
        }
        tcpSessions.clear()
        val udpSnapshot = ArrayList(udpSessions.values)
        for (session in udpSnapshot) {
            closeUdpSession(session)
        }
        udpSessions.clear()
    }

    // ---------------------------------------------------------------- Utilities

    private fun advertisedWindowField(session: TcpSession): Int {
        val windowBytes = trafficShaper.advertisedReceiveWindowBytes(RECEIVE_WINDOW_BYTES)
        return if (session.wsNegotiated) {
            (windowBytes ushr session.ourScale).coerceAtLeast(1).coerceAtMost(0xFFFF)
        } else {
            minOf(windowBytes, 0xFFFF)
        }
    }

    private fun downloadBufferLimit(): Int =
        trafficShaper.downloadBufferBytes(MAX_DOWNLOAD_BUFFER).coerceAtLeast(MSS_IPV4)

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
        val uid: Int,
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
        val pendingUpload = ArrayDeque<ByteArray>()
        val pendingDownload = ArrayDeque<ByteArray>()
    }

    companion object {
        const val MSS_IPV4 = 1460
        const val MSS_IPV6 = 1440
        const val DNS_PORT = 53
        const val MAX_UDP_SESSIONS = 512
        private const val TUN_READ_BUFFER_BYTES = 32 * 1024
        private const val INBOUND_CAPACITY = 1_024
        private const val OUTBOUND_CAPACITY = 2_048
        private const val SELECT_TIMEOUT_MS = 200L
        private const val READ_CHUNK_BYTES = 16 * 1024
        private const val MAX_READ_PER_EVENT = 64 * 1024
        private const val UPLOAD_CHUNK_BYTES = 16 * 1024
        private const val MAX_UDP_DATAGRAM = 65_535
        private const val MAX_UDP_READS_PER_EVENT = 16
        private const val MAX_UDP_PENDING_QUEUE = 64
        private const val MAX_DOWNLOAD_BUFFER = 256 * 1024
        private const val MAX_UPLOAD_BUFFER = 256 * 1024
        private const val RECEIVE_WINDOW_BYTES = 256 * 1024
        private const val OUR_WINDOW_SCALE = 7
        private const val MAX_APP_WINDOW = 16 * 1024 * 1024
        private const val RETRANSMIT_INTERVAL_MS = 300L
        private const val MAX_RETRIES = 10
        private const val SYN_RETRANSMIT_MS = 1_000L
        private const val MAX_SYN_RETRIES = 4
        private const val SYN_TIMEOUT_MS = 10_000L
        private const val FIN_TIMEOUT_MS = 10_000L
        private const val ESTABLISHED_IDLE_MS = 300_000L
        private const val UDP_DNS_TIMEOUT_MS = 30_000L
        private const val UDP_TIMEOUT_MS = 60_000L
    }
}
