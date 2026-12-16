package com.netpilot.app.service.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VpnStopReason {
    NONE,
    USER_STOPPED,
    REVOKED_BY_OTHER_VPN,
    PERMISSION_DENIED,
    ERROR,
}

data class VpnRuntimeState(
    val running: Boolean = false,
    val stopReason: VpnStopReason = VpnStopReason.NONE,
)

/** Process-wide observable VPN state shared by the service and UI. */
object VpnStateHolder {
    private val _state = MutableStateFlow(VpnRuntimeState())
    val state: StateFlow<VpnRuntimeState> = _state.asStateFlow()

    fun setRunning() {
        _state.value = VpnRuntimeState(running = true, stopReason = VpnStopReason.NONE)
    }

    fun setStopped(reason: VpnStopReason) {
        _state.value = VpnRuntimeState(running = false, stopReason = reason)
    }

    fun clearStopReason() {
        _state.value = _state.value.copy(stopReason = VpnStopReason.NONE)
    }
}
