package com.netpilot.app.service.vpn

import java.net.DatagramSocket
import java.net.Socket

/**
 * Thin abstraction over VpnService.protect() so sockets are always protected
 * before connect() (docs/05-vpn-engine.md §1).
 */
interface SocketProtector {
    fun protect(socket: Socket): Boolean
    fun protect(datagramSocket: DatagramSocket): Boolean
}
