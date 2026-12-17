package com.netpilot.app.ui.speed

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.ByteFormatters
import com.netpilot.app.domain.model.NetworkSpeedRule
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.SpeedPreset
import com.netpilot.app.service.vpn.VpnStopReason
import com.netpilot.app.ui.components.ErrorBanner
import com.netpilot.app.ui.components.HeroCard
import com.netpilot.app.ui.components.IconBadge
import com.netpilot.app.ui.components.IconBadgeDefaults
import com.netpilot.app.ui.components.LoadingCard
import com.netpilot.app.ui.components.NetpilotCard
import com.netpilot.app.ui.components.ScreenHeader
import com.netpilot.app.ui.components.SectionHeader
import com.netpilot.app.ui.theme.HeroSuccessText
import com.netpilot.app.ui.theme.HeroWarningText
import com.netpilot.app.ui.theme.NavyDeep
import com.netpilot.app.ui.theme.statusColors
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MIN_KBPS = 64f
private const val MAX_KBPS = 20_000f
private const val VPN_TOGGLE_ACTION_KEY = Long.MIN_VALUE
private const val NETWORK_RULE_ACTION_KEY = Long.MIN_VALUE + 1L

@Composable
fun SpeedScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as NetpilotApp
    val viewModel: SpeedViewModel = viewModel(
        factory = remember { SpeedViewModel.Factory(app.container) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var pendingKey by rememberSaveable { mutableStateOf<Long?>(null) }
    var readyPendingKey by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingNetworkRuleKey by rememberSaveable { mutableStateOf<String?>(null) }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshCurrentNetwork()
    }

    val phoneStatePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshCurrentNetwork()
    }

    val runPendingAction: (Long) -> Boolean = { key ->
        when (key) {
            VPN_TOGGLE_ACTION_KEY -> {
                viewModel.enableSpeedLimitAndStart()
                true
            }
            NETWORK_RULE_ACTION_KEY -> {
                val ruleKey = pendingNetworkRuleKey
                val match = state.networkRules.firstOrNull { it.networkKey == ruleKey }
                if (match != null) {
                    pendingNetworkRuleKey = null
                    viewModel.applyNetworkRule(match, startVpnIfLimited = true)
                    true
                } else {
                    ruleKey == null
                }
            }
            else -> {
                val match = state.presets.firstOrNull { it.id == key }
                if (match != null) {
                    viewModel.applyPreset(match, startVpn = true)
                    true
                } else {
                    false
                }
            }
        }
    }

    LaunchedEffect(readyPendingKey, state.presets, state.networkRules) {
        val key = readyPendingKey ?: return@LaunchedEffect
        if (runPendingAction(key)) {
            readyPendingKey = null
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val key = pendingKey
        pendingKey = null
        if (result.resultCode == Activity.RESULT_OK) {
            permissionDenied = false
            if (key != null && !runPendingAction(key)) {
                readyPendingKey = key
            }
        } else if (key != null) {
            pendingNetworkRuleKey = null
            readyPendingKey = null
            permissionDenied = true
        }
    }

    val requestVpnThen: (Long) -> Unit = { key ->
        permissionDenied = false
        val prepareIntent = try {
            VpnService.prepare(context)
        } catch (_: RuntimeException) {
            null
        }
        if (prepareIntent != null) {
            pendingKey = key
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            pendingKey = null
            if (!runPendingAction(key)) {
                readyPendingKey = key
            }
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onLiveSpeedActive(true)
                Lifecycle.Event.ON_RESUME -> viewModel.refreshCurrentNetwork()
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
        onRetryLoad = viewModel::retryLoad,
        onToggleSpeed = { enabled ->
            if (enabled) {
                requestVpnThen(VPN_TOGGLE_ACTION_KEY)
            } else {
                viewModel.setSpeedLimitEnabled(false)
            }
        },
        onPresetClick = { preset ->
            if (preset.downloadKbps <= 0 && preset.uploadKbps <= 0) {
                viewModel.applyPreset(preset, startVpn = false)
            } else {
                requestVpnThen(preset.id)
            }
        },
        onLimits = viewModel::setLimits,
        onLinkedChange = viewModel::setSlidersLinked,
        onSaveForNetwork = viewModel::saveCurrentSpeedForNetwork,
        onRequestWifiLocation = {
            if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            } else {
                PermissionHelper.openLocationSettings(context)
            }
        },
        onRequestMobilePhoneState = {
            if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                phoneStatePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
            } else {
                PermissionHelper.openAppDetailsSettings(context)
            }
        },
        onApplyNetworkRule = { rule ->
            if (rule.speedLimitEnabled) {
                pendingNetworkRuleKey = rule.networkKey
                requestVpnThen(NETWORK_RULE_ACTION_KEY)
            } else {
                viewModel.applyNetworkRule(rule, startVpnIfLimited = false)
            }
        },
        onDeleteNetworkRule = viewModel::deleteNetworkRule,
    )
}

@Composable
private fun SpeedContent(
    state: SpeedUiState,
    permissionDenied: Boolean,
    onRetryLoad: () -> Unit,
    onToggleSpeed: (Boolean) -> Unit,
    onPresetClick: (SpeedPreset) -> Unit,
    onLimits: (Int, Int) -> Unit,
    onLinkedChange: (Boolean) -> Unit,
    onSaveForNetwork: () -> Unit,
    onRequestWifiLocation: () -> Unit,
    onRequestMobilePhoneState: () -> Unit,
    onApplyNetworkRule: (NetworkSpeedRule) -> Unit,
    onDeleteNetworkRule: (String) -> Unit,
) {
    var downloadFraction by remember { mutableFloatStateOf(kbpsToFraction(state.downloadLimitKbps)) }
    var uploadFraction by remember { mutableFloatStateOf(kbpsToFraction(state.uploadLimitKbps)) }
    var draggingDownload by remember { mutableStateOf(false) }
    var draggingUpload by remember { mutableStateOf(false) }
    var pendingDeleteRule by remember { mutableStateOf<NetworkSpeedRule?>(null) }

    LaunchedEffect(state.downloadLimitKbps) {
        if (!draggingDownload) downloadFraction = kbpsToFraction(state.downloadLimitKbps)
    }
    LaunchedEffect(state.uploadLimitKbps) {
        if (!draggingUpload) uploadFraction = kbpsToFraction(state.uploadLimitKbps)
    }

    val downloadDisplayKbps = if (draggingDownload || (state.slidersLinked && draggingUpload)) {
        fractionToKbps(downloadFraction)
    } else {
        state.downloadLimitKbps
    }
    val uploadDisplayKbps = if (draggingUpload || (state.slidersLinked && draggingDownload)) {
        fractionToKbps(uploadFraction)
    } else {
        state.uploadLimitKbps
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = stringResource(R.string.speed_title),
                iconRes = R.drawable.ic_speed,
            )
        }

        item { StatusCard(state = state, onToggleSpeed = onToggleSpeed) }

        item {
            AnimatedVisibility(visible = permissionDenied) {
                val colors = statusColors
                NetpilotCard(containerColor = colors.dangerContainer) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = colors.onDangerContainer,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.speed_permission_denied),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onDangerContainer,
                        )
                    }
                }
            }
        }

        item {
            AnimatedVisibility(visible = state.loadError) {
                ErrorBanner(
                    message = stringResource(R.string.common_load_error),
                    onRetry = onRetryLoad,
                )
            }
        }

        item {
            if (state.isLoading) {
                LoadingCard(text = stringResource(R.string.speed_loading))
            } else {
                PresetsCard(
                    presets = state.presets,
                    state = state,
                    onPresetClick = onPresetClick,
                )
            }
        }

        item {
            ManualControlsCard(
                state = state,
                downloadDisplayKbps = downloadDisplayKbps,
                uploadDisplayKbps = uploadDisplayKbps,
                downloadFraction = downloadFraction,
                uploadFraction = uploadFraction,
                onLinkedChange = onLinkedChange,
                onDownloadFractionChange = { fraction ->
                    draggingDownload = true
                    downloadFraction = fraction
                    if (state.slidersLinked) uploadFraction = fraction
                },
                onDownloadFinish = {
                    draggingDownload = false
                    val downloadKbps = fractionToKbps(downloadFraction)
                    val uploadKbps = when {
                        state.slidersLinked -> downloadKbps
                        state.uploadLimitKbps <= 0 -> 0
                        else -> fractionToKbps(uploadFraction)
                    }
                    onLimits(downloadKbps, uploadKbps)
                },
                onUploadFractionChange = { fraction ->
                    draggingUpload = true
                    uploadFraction = fraction
                    if (state.slidersLinked) downloadFraction = fraction
                },
                onUploadFinish = {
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
        }

        item {
            NetworkSpeedRulesCard(
                state = state,
                onSaveForNetwork = onSaveForNetwork,
                onRequestWifiLocation = onRequestWifiLocation,
                onRequestMobilePhoneState = onRequestMobilePhoneState,
                onApplyRule = onApplyNetworkRule,
                onDeleteRuleRequest = { rule -> pendingDeleteRule = rule },
            )
        }
    }

    val ruleToDelete = pendingDeleteRule
    if (ruleToDelete != null) {
        val displayName = networkRuleDisplayName(ruleToDelete)
        AlertDialog(
            onDismissRequest = { pendingDeleteRule = null },
            title = { Text(stringResource(R.string.speed_delete_rule_title)) },
            text = { Text(stringResource(R.string.speed_delete_rule_body, displayName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteRule = null
                        onDeleteNetworkRule(ruleToDelete.networkKey)
                    },
                ) {
                    Text(
                        text = stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRule = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun networkRuleDisplayName(rule: NetworkSpeedRule): String =
    rule.displayName
        .takeUnless {
            it.isBlank() ||
                it == rule.networkKey ||
                it.startsWith("WIFI:") ||
                it.startsWith("MOBILE:") ||
                it.startsWith("SUB_")
        }
        ?: stringResource(
            if (rule.networkType == NetworkType.WIFI) {
                R.string.packages_network_wifi
            } else {
                R.string.packages_network_mobile
            },
        )

@Composable
private fun NetworkSpeedRulesCard(
    state: SpeedUiState,
    onSaveForNetwork: () -> Unit,
    onRequestWifiLocation: () -> Unit,
    onRequestMobilePhoneState: () -> Unit,
    onApplyRule: (NetworkSpeedRule) -> Unit,
    onDeleteRuleRequest: (NetworkSpeedRule) -> Unit,
) {
    val unlimitedLabel = stringResource(R.string.speed_unlimited)
    NetpilotCard {
        SectionHeader(
            title = stringResource(R.string.speed_network_rules_title),
            icon = Icons.Filled.Settings,
        )
        Spacer(Modifier.height(8.dp))
        val networkLabel = when {
            state.currentNetworkType == null -> stringResource(R.string.dashboard_network_offline)
            state.currentNetworkKey == null -> stringResource(R.string.speed_network_unknown)
            state.currentNetworkType == NetworkType.WIFI ->
                "${stringResource(R.string.packages_network_wifi)} • ${state.currentNetworkName}"
            else ->
                "${stringResource(R.string.packages_network_mobile)} • ${state.currentNetworkName}"
        }
        Text(
            text = stringResource(R.string.speed_current_network, networkLabel),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        if (state.currentNetworkType == NetworkType.WIFI && state.currentNetworkKey == null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.speed_location_permission_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onRequestWifiLocation) {
                Icon(
                    imageVector = Icons.Filled.LocationOn,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.speed_grant_location))
            }
        }
        if (state.currentNetworkType == NetworkType.MOBILE && state.currentNetworkKey == null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.speed_phone_permission_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onRequestMobilePhoneState) {
                Icon(
                    painter = painterResource(R.drawable.ic_mobile),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.speed_grant_phone_state))
            }
        }
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = onSaveForNetwork,
            enabled = state.currentNetworkKey != null,
        ) {
            Text(stringResource(R.string.speed_save_for_network))
        }

        if (state.networkRules.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.speed_saved_networks_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            for (rule in state.networkRules) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val safeDisplayName = networkRuleDisplayName(rule)
                        Text(
                            text = safeDisplayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val summary = if (!rule.speedLimitEnabled || (rule.downloadLimitKbps <= 0 && rule.uploadLimitKbps <= 0)) {
                            unlimitedLabel
                        } else {
                            stringResource(
                                R.string.dashboard_speed_limit_summary,
                                ByteFormatters.formatKbps(rule.downloadLimitKbps, unlimitedLabel),
                                ByteFormatters.formatKbps(rule.uploadLimitKbps, unlimitedLabel),
                            )
                        }
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { onApplyRule(rule) }) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.speed_network_apply))
                    }
                    IconButton(onClick = { onDeleteRuleRequest(rule) }) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.speed_network_delete),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCard(state: SpeedUiState, onToggleSpeed: (Boolean) -> Unit) {
    val active = state.speedLimitEnabled
    HeroCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = active,
                    role = Role.Switch,
                    onValueChange = onToggleSpeed,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(
                resId = R.drawable.ic_speed,
                containerColor = Color.White.copy(alpha = 0.14f),
                contentColor = if (active) HeroSuccessText else Color.White.copy(alpha = 0.85f),
                size = IconBadgeDefaults.HeroSize,
                iconSize = IconBadgeDefaults.HeroIconSize,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.speed_toggle_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                val statusText = when {
                    active && state.vpnRunning -> stringResource(R.string.speed_status_on)
                    active -> stringResource(R.string.speed_vpn_waiting)
                    else -> stringResource(R.string.speed_status_off)
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.90f),
                )
            }
            Switch(
                checked = active,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = NavyDeep,
                    checkedTrackColor = HeroSuccessText,
                    uncheckedThumbColor = Color.White.copy(alpha = 0.85f),
                    uncheckedTrackColor = Color.White.copy(alpha = 0.16f),
                    uncheckedBorderColor = Color.White.copy(alpha = 0.35f),
                ),
            )
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.speed_live_now),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.90f),
        )
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            LiveSpeedColumn(
                label = stringResource(R.string.speed_live_download),
                value = ByteFormatters.formatSpeed(state.liveRxBytesPerSec),
                iconRes = R.drawable.ic_download,
                modifier = Modifier.weight(1f),
            )
            LiveSpeedColumn(
                label = stringResource(R.string.speed_live_upload),
                value = ByteFormatters.formatSpeed(state.liveTxBytesPerSec),
                iconRes = R.drawable.ic_upload,
                modifier = Modifier.weight(1f),
            )
        }

        val stopMessage = when (state.vpnStopReason) {
            VpnStopReason.REVOKED_BY_OTHER_VPN -> stringResource(R.string.firewall_stopped_revoked)
            VpnStopReason.PERMISSION_DENIED -> stringResource(R.string.firewall_stopped_permission)
            VpnStopReason.ERROR -> stringResource(R.string.firewall_stopped_error)
            else -> null
        }
        AnimatedVisibility(visible = active && !state.vpnRunning && stopMessage != null) {
            if (stopMessage != null) {
                Row(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = HeroWarningText,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stopMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = HeroWarningText,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveSpeedColumn(
    label: String,
    value: String,
    iconRes: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color.White.copy(alpha = 0.12f),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier
                    .padding(7.dp)
                    .size(18.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.90f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
        }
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
    NetpilotCard {
        SectionHeader(
            title = stringResource(R.string.speed_presets_title),
            icon = Icons.Filled.Star,
        )
        Spacer(Modifier.height(10.dp))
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

@Composable
private fun ManualControlsCard(
    state: SpeedUiState,
    downloadDisplayKbps: Int,
    uploadDisplayKbps: Int,
    downloadFraction: Float,
    uploadFraction: Float,
    onLinkedChange: (Boolean) -> Unit,
    onDownloadFractionChange: (Float) -> Unit,
    onDownloadFinish: () -> Unit,
    onUploadFractionChange: (Float) -> Unit,
    onUploadFinish: () -> Unit,
) {
    NetpilotCard(modifier = Modifier.animateContentSize()) {
        SectionHeader(
            title = stringResource(R.string.speed_manual_title),
            icon = Icons.Filled.Settings,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = state.slidersLinked,
                    role = Role.Switch,
                    onValueChange = onLinkedChange,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.speed_link_sliders),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = state.slidersLinked, onCheckedChange = null)
        }
        Spacer(Modifier.height(12.dp))
        SliderSection(
            title = stringResource(R.string.speed_download_title),
            valueKbps = downloadDisplayKbps,
            fraction = downloadFraction,
            iconRes = R.drawable.ic_download,
            onFractionChange = onDownloadFractionChange,
            onFinish = onDownloadFinish,
        )
        Spacer(Modifier.height(12.dp))
        SliderSection(
            title = stringResource(R.string.speed_upload_title),
            valueKbps = uploadDisplayKbps,
            fraction = uploadFraction,
            iconRes = R.drawable.ic_upload,
            onFractionChange = onUploadFractionChange,
            onFinish = onUploadFinish,
        )
    }
}

@Composable
private fun SliderSection(
    title: String,
    valueKbps: Int,
    fraction: Float,
    iconRes: Int,
    onFractionChange: (Float) -> Unit,
    onFinish: () -> Unit,
) {
    val unlimitedLabel = stringResource(R.string.speed_unlimited)
    val valueLabel = ByteFormatters.formatKbps(valueKbps, unlimitedLabel)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.End,
            )
        }
        if (valueKbps > 0) {
            Text(
                text = stringResource(R.string.speed_equivalent, ByteFormatters.formatSpeed(valueKbps * 125L)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 26.dp),
            )
        } else {
            Text(
                text = stringResource(R.string.speed_unlimited_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 26.dp),
            )
        }
        Spacer(Modifier.height(2.dp))
        Slider(
            value = fraction.coerceIn(0f, 1f),
            onValueChange = onFractionChange,
            onValueChangeFinished = onFinish,
            valueRange = 0f..1f,
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = valueLabel
            },
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = unlimitedLabel,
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

private fun kbpsToFraction(kbps: Int): Float {
    if (kbps <= 0) return 0f
    val clamped = kbps.coerceIn(MIN_KBPS.toInt(), MAX_KBPS.toInt()).toFloat()
    return (ln(clamped / MIN_KBPS) / ln(MAX_KBPS / MIN_KBPS)).coerceIn(0f, 1f)
}

private fun fractionToKbps(fraction: Float): Int {
    if (fraction <= 0f) return 0
    val raw = MIN_KBPS * (MAX_KBPS / MIN_KBPS).pow(fraction.coerceIn(0f, 1f))
    return raw.roundToInt().coerceIn(MIN_KBPS.toInt(), MAX_KBPS.toInt())
}
