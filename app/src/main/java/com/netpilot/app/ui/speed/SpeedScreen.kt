package com.netpilot.app.ui.speed

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.netpilot.app.NetpilotApp
import com.netpilot.app.R
import com.netpilot.app.domain.engine.ByteFormatters
import com.netpilot.app.domain.model.SpeedPreset
import com.netpilot.app.service.vpn.VpnStopReason
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MIN_KBPS = 64f
private const val MAX_KBPS = 20_000f

@Composable
fun SpeedScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as NetpilotApp
    val viewModel: SpeedViewModel = viewModel(
        factory = remember { SpeedViewModel.Factory(app.container) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var permissionDenied by remember { mutableStateOf(false) }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            permissionDenied = false
            pendingAction?.invoke()
        } else {
            permissionDenied = true
        }
        pendingAction = null
    }

    val requestVpnThen: (() -> Unit) -> Unit = { action ->
        permissionDenied = false
        val prepareIntent = try {
            VpnService.prepare(context)
        } catch (_: RuntimeException) {
            null
        }
        if (prepareIntent != null) {
            pendingAction = action
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            action()
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onLiveSpeedActive(true)
                Lifecycle.Event.ON_STOP -> viewModel.onLiveSpeedActive(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onLiveSpeedActive(false)
        }
    }

    SpeedContent(
        state = state,
        permissionDenied = permissionDenied,
        onToggleSpeed = { enabled ->
            if (enabled) {
                requestVpnThen { viewModel.enableSpeedLimitAndStart() }
            } else {
                viewModel.setSpeedLimitEnabled(false)
            }
        },
        onPresetClick = { preset ->
            if (preset.downloadKbps <= 0 && preset.uploadKbps <= 0) {
                viewModel.applyPreset(preset, startVpn = false)
            } else {
                requestVpnThen { viewModel.applyPreset(preset, startVpn = true) }
            }
        },
        onLimits = viewModel::setLimits,
        onLinkedChange = viewModel::setSlidersLinked,
    )
}

@Composable
private fun SpeedContent(
    state: SpeedUiState,
    permissionDenied: Boolean,
    onToggleSpeed: (Boolean) -> Unit,
    onPresetClick: (SpeedPreset) -> Unit,
    onLimits: (Int, Int) -> Unit,
    onLinkedChange: (Boolean) -> Unit,
) {
    var downloadFraction by remember { mutableFloatStateOf(kbpsToFraction(state.downloadLimitKbps)) }
    var uploadFraction by remember { mutableFloatStateOf(kbpsToFraction(state.uploadLimitKbps)) }
    var draggingDownload by remember { mutableStateOf(false) }
    var draggingUpload by remember { mutableStateOf(false) }

    LaunchedEffect(state.downloadLimitKbps) {
        if (!draggingDownload) downloadFraction = kbpsToFraction(state.downloadLimitKbps)
    }
    LaunchedEffect(state.uploadLimitKbps) {
        if (!draggingUpload) uploadFraction = kbpsToFraction(state.uploadLimitKbps)
    }

    val downloadDisplayKbps = if (draggingDownload) {
        fractionToKbps(downloadFraction)
    } else {
        state.downloadLimitKbps
    }
    val uploadDisplayKbps = if (draggingUpload || (state.slidersLinked && draggingDownload)) {
        fractionToKbps(uploadFraction)
    } else {
        state.uploadLimitKbps
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = stringResource(R.string.speed_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
        )

        StatusCard(state = state, onToggleSpeed = onToggleSpeed)
        if (permissionDenied) {
            Text(
                text = stringResource(R.string.speed_permission_denied),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))

        PresetsCard(
            presets = state.presets,
            state = state,
            onPresetClick = onPresetClick,
        )
        Spacer(Modifier.height(12.dp))

        LinkCard(
            linked = state.slidersLinked,
            onLinkedChange = onLinkedChange,
        )
        Spacer(Modifier.height(12.dp))

        SliderCard(
            title = stringResource(R.string.speed_download_title),
            valueKbps = downloadDisplayKbps,
            fraction = downloadFraction,
            onFractionChange = { fraction ->
                draggingDownload = true
                downloadFraction = fraction
                if (state.slidersLinked) uploadFraction = fraction
            },
            onFinish = {
                draggingDownload = false
                val downloadKbps = fractionToKbps(downloadFraction)
                val uploadKbps = when {
                    state.slidersLinked -> downloadKbps
                    state.uploadLimitKbps <= 0 -> 0
                    else -> fractionToKbps(uploadFraction)
                }
                onLimits(downloadKbps, uploadKbps)
            },
        )
        Spacer(Modifier.height(12.dp))

        SliderCard(
            title = stringResource(R.string.speed_upload_title),
            valueKbps = uploadDisplayKbps,
            fraction = uploadFraction,
            onFractionChange = { fraction ->
                draggingUpload = true
                uploadFraction = fraction
                if (state.slidersLinked) downloadFraction = fraction
            },
            onFinish = {
                draggingUpload = false
                val uploadKbps = fractionToKbps(uploadFraction)
                val downloadKbps = when {
                    state.slidersLinked -> uploadKbps
                    state.downloadLimitKbps <= 0 -> 0
                    else -> fractionToKbps(downloadFraction)
                }
                onLimits(downloadKbps, uploadKbps)
            },
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun StatusCard(state: SpeedUiState, onToggleSpeed: (Boolean) -> Unit) {
    val active = state.speedLimitEnabled
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (active) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.speed_toggle_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val statusText = when {
                        active && state.vpnRunning -> stringResource(R.string.speed_status_on)
                        active -> stringResource(R.string.speed_vpn_waiting)
                        else -> stringResource(R.string.speed_status_off)
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = active,
                    onCheckedChange = onToggleSpeed,
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.speed_live_now),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                LiveSpeedColumn(
                    label = stringResource(R.string.speed_live_download),
                    value = ByteFormatters.formatSpeed(state.liveRxBytesPerSec),
                    modifier = Modifier.weight(1f),
                )
                LiveSpeedColumn(
                    label = stringResource(R.string.speed_live_upload),
                    value = ByteFormatters.formatSpeed(state.liveTxBytesPerSec),
                    modifier = Modifier.weight(1f),
                )
            }

            val stopMessage = when (state.vpnStopReason) {
                VpnStopReason.REVOKED_BY_OTHER_VPN -> stringResource(R.string.firewall_stopped_revoked)
                VpnStopReason.PERMISSION_DENIED -> stringResource(R.string.firewall_stopped_permission)
                VpnStopReason.ERROR -> stringResource(R.string.firewall_stopped_error)
                else -> null
            }
            if (active && !state.vpnRunning && stopMessage != null) {
                Text(
                    text = stopMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun LiveSpeedColumn(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetsCard(
    presets: List<SpeedPreset>,
    state: SpeedUiState,
    onPresetClick: (SpeedPreset) -> Unit,
) {
    if (presets.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = stringResource(R.string.speed_presets_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (preset in presets) {
                    val selected = if (preset.downloadKbps <= 0 && preset.uploadKbps <= 0) {
                        !state.speedLimitEnabled &&
                            state.downloadLimitKbps <= 0 &&
                            state.uploadLimitKbps <= 0
                    } else {
                        state.speedLimitEnabled &&
                            state.downloadLimitKbps == preset.downloadKbps &&
                            state.uploadLimitKbps == preset.uploadKbps
                    }
                    FilterChip(
                        selected = selected,
                        onClick = { onPresetClick(preset) },
                        label = { Text(preset.label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LinkCard(linked: Boolean, onLinkedChange: (Boolean) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.speed_link_sliders),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = linked, onCheckedChange = onLinkedChange)
        }
    }
}

@Composable
private fun SliderCard(
    title: String,
    valueKbps: Int,
    fraction: Float,
    onFractionChange: (Float) -> Unit,
    onFinish: () -> Unit,
) {
    val unlimitedLabel = stringResource(R.string.speed_unlimited)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = ByteFormatters.formatKbps(valueKbps, unlimitedLabel),
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.End,
                )
            }
            if (valueKbps > 0) {
                Text(
                    text = stringResource(R.string.speed_equivalent, formatKiloBytesPerSecond(valueKbps)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            Slider(
                value = fraction.coerceIn(0f, 1f),
                onValueChange = onFractionChange,
                onValueChangeFinished = onFinish,
                valueRange = 0f..1f,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = ByteFormatters.formatKbps(MIN_KBPS.toInt()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = ByteFormatters.formatKbps(MAX_KBPS.toInt()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun kbpsToFraction(kbps: Int): Float {
    if (kbps <= 0) return 0f
    val clamped = kbps.coerceIn(MIN_KBPS.toInt(), MAX_KBPS.toInt()).toFloat()
    return (ln(clamped / MIN_KBPS) / ln(MAX_KBPS / MIN_KBPS)).coerceIn(0f, 1f)
}

private fun fractionToKbps(fraction: Float): Int {
    val raw = MIN_KBPS * (MAX_KBPS / MIN_KBPS).pow(fraction.coerceIn(0f, 1f))
    return raw.roundToInt().coerceIn(MIN_KBPS.toInt(), MAX_KBPS.toInt())
}

private fun formatKiloBytesPerSecond(kbps: Int): String {
    val value = kbps / 8.0
    val formatted = String.format(Locale.US, "%.1f", value)
    return if (formatted.endsWith(".0")) formatted.dropLast(2) else formatted
}
