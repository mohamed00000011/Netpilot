package com.netpilot.app.ui.dashboard

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.netpilot.app.domain.engine.QuickSetupPlanner
import com.netpilot.app.domain.engine.QuickSetupStep
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UpdateInfo
import com.netpilot.app.service.vpn.VpnStopReason
import com.netpilot.app.ui.components.AnimatedProgressBar
import com.netpilot.app.ui.components.EmptyState
import com.netpilot.app.ui.components.ErrorBanner
import com.netpilot.app.ui.components.HeaderIconButton
import com.netpilot.app.ui.components.HeroCard
import com.netpilot.app.ui.components.IconBadge
import com.netpilot.app.ui.components.IconBadgeDefaults
import com.netpilot.app.ui.components.LoadingCard
import com.netpilot.app.ui.components.NetpilotCard
import com.netpilot.app.ui.components.ScreenHeader
import com.netpilot.app.ui.components.SectionHeader
import com.netpilot.app.ui.components.TagBadge
import com.netpilot.app.ui.theme.HeroStopContainer
import com.netpilot.app.ui.theme.HeroStopContent
import com.netpilot.app.ui.theme.HeroSuccessText
import com.netpilot.app.ui.theme.HeroWarningText
import com.netpilot.app.ui.theme.NavyDeep
import com.netpilot.app.ui.theme.statusColors
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(
    onOpenSettings: () -> Unit = {},
    onOpenMonitor: () -> Unit = {},
    onOpenSpeed: () -> Unit = {},
    onOpenPackages: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext as NetpilotApp
    val viewModel: DashboardViewModel = viewModel(
        factory = remember { DashboardViewModel.Factory(app.container) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var setupRunning by rememberSaveable { mutableStateOf(false) }
    var setupAttempted by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var setupTick by rememberSaveable { mutableStateOf(0) }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startVpn()
        }
        viewModel.refreshPermissions()
        setupTick++
    }

    val notificationSetupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshPermissions()
        setupTick++
    }

    val batterySetupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        viewModel.refreshPermissions()
        setupTick++
    }

    val locationSetupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshPermissions()
        setupTick++
    }

    LaunchedEffect(setupRunning, setupTick) {
        if (!setupRunning) return@LaunchedEffect
        val permissions = viewModel.uiState.value.setupPermission
        val next = QuickSetupPlanner.missingSteps(permissions)
            .firstOrNull { it.name !in setupAttempted }
        if (next == null) {
            setupRunning = false
            return@LaunchedEffect
        }
        setupAttempted = ArrayList(setupAttempted).apply { add(next.name) }
        when (next) {
            QuickSetupStep.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationSetupLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    setupTick++
                }
            }
            QuickSetupStep.BATTERY_OPTIMIZATION -> {
                val intent = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${context.packageName}"),
                )
                try {
                    batterySetupLauncher.launch(intent)
                } catch (_: RuntimeException) {
                    try {
                        batterySetupLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: RuntimeException) {
                        viewModel.refreshPermissions()
                        setupTick++
                    }
                }
            }
            QuickSetupStep.VPN_PERMISSION -> {
                val prepareIntent = try {
                    VpnService.prepare(context)
                } catch (_: RuntimeException) {
                    null
                }
                if (prepareIntent != null) {
                    vpnPermissionLauncher.launch(prepareIntent)
                } else {
                    viewModel.startVpn()
                    viewModel.refreshPermissions()
                    setupTick++
                }
            }
            QuickSetupStep.LOCATION -> {
                locationSetupLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            QuickSetupStep.USAGE_ACCESS -> {
                PermissionHelper.openUsageAccessSettings(context)
                setupRunning = false
            }
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onLiveSpeedActive(true)
                Lifecycle.Event.ON_RESUME -> viewModel.onScreenResumed()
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

    DashboardContent(
        state = state,
        setupRunning = setupRunning,
        onQuickSetup = {
            setupAttempted = arrayListOf()
            setupRunning = true
        },
        onOpenSettings = onOpenSettings,
        onOpenMonitor = onOpenMonitor,
        onOpenSpeed = onOpenSpeed,
        onOpenPackages = onOpenPackages,
        onToggleVpn = {
            if (state.vpnRunning) {
                viewModel.stopVpn()
            } else {
                val prepareIntent = try {
                    VpnService.prepare(context)
                } catch (_: RuntimeException) {
                    null
                }
                if (prepareIntent != null) {
                    vpnPermissionLauncher.launch(prepareIntent)
                } else {
                    viewModel.startVpn()
                }
            }
        },
        onGrantUsageAccess = { PermissionHelper.openUsageAccessSettings(context) },
        onOpenInstallSettings = {
            val opened = try {
                app.container.appUpdateManager.openInstallPermissionSettings()
            } catch (_: RuntimeException) {
                false
            }
            if (!opened) PermissionHelper.openAppDetailsSettings(context)
        },
        onUpdateApp = viewModel::downloadAndInstallUpdate,
        onDismissUpdate = viewModel::dismissUpdateBanner,
    )
}

@Composable
private fun DashboardContent(
    state: DashboardUiState,
    setupRunning: Boolean,
    onQuickSetup: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMonitor: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenPackages: () -> Unit,
    onToggleVpn: () -> Unit,
    onGrantUsageAccess: () -> Unit,
    onOpenInstallSettings: () -> Unit,
    onUpdateApp: () -> Unit,
    onDismissUpdate: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 8.dp,
            bottom = 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = stringResource(R.string.app_name),
                iconRes = R.drawable.ic_shield,
                action = {
                    HeaderIconButton(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.dashboard_settings),
                        onClick = onOpenSettings,
                    )
                },
            )
        }
        item {
            AnimatedVisibility(visible = state.availableUpdate != null) {
                val info = state.availableUpdate
                if (info != null) {
                    UpdateBanner(
                        info = info,
                        downloading = state.updateDownloading,
                        progress = state.updateProgress,
                        error = state.updateError,
                        permissionNeeded = state.updatePermissionNeeded,
                        onOpenInstallSettings = onOpenInstallSettings,
                        onUpdate = onUpdateApp,
                        onDismiss = onDismissUpdate,
                    )
                }
            }
        }
        item {
            val missingSteps = QuickSetupPlanner.missingSteps(state.setupPermission)
            AnimatedVisibility(visible = missingSteps.isNotEmpty()) {
                QuickSetupCard(running = setupRunning, onQuickSetup = onQuickSetup)
            }
        }
        item { StatusCard(state = state, onToggleVpn = onToggleVpn) }
        item {
            SummaryRow(
                state = state,
                onOpenSpeed = onOpenSpeed,
                onOpenPackages = onOpenPackages,
            )
        }
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                AnimatedVisibility(visible = state.hasUsageAccess) {
                    if (state.isLoading && state.topApps.isEmpty()) {
                        LoadingCard(text = stringResource(R.string.dashboard_loading))
                    } else {
                        TopAppsCard(
                            state = state,
                            onOpenMonitor = onOpenMonitor,
                        )
                    }
                }
                AnimatedVisibility(visible = !state.hasUsageAccess) {
                    UsagePermissionCard(
                        onOpenMonitor = onOpenMonitor,
                        onGrant = onGrantUsageAccess,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickSetupCard(
    running: Boolean,
    onQuickSetup: () -> Unit,
) {
    val colors = statusColors
    NetpilotCard(containerColor = colors.warningContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                resId = R.drawable.ic_shield,
                containerColor = colors.warning.copy(alpha = 0.18f),
                contentColor = colors.onWarningContainer,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.dashboard_quick_setup_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onWarningContainer,
                )
                Text(
                    text = stringResource(R.string.dashboard_quick_setup_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onWarningContainer.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = onQuickSetup, enabled = !running) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.dashboard_quick_setup_button))
        }
    }
}

@Composable
private fun UpdateBanner(
    info: UpdateInfo,
    downloading: Boolean,
    progress: Float,
    error: Boolean,
    permissionNeeded: Boolean,
    onOpenInstallSettings: () -> Unit,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    NetpilotCard(
        modifier = Modifier.animateContentSize(),
        containerColor = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                imageVector = Icons.Filled.Refresh,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.dashboard_update_available, info.versionName),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                if (!downloading && !error && !permissionNeeded && info.releaseNotes.isNotBlank()) {
                    Text(
                        text = info.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!downloading) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.dashboard_update_later),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
        if (downloading) {
            Spacer(Modifier.height(10.dp))
            AnimatedProgressBar(
                progress = progress,
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(
                    R.string.dashboard_update_downloading,
                    (progress.coerceIn(0f, 1f) * 100f).roundToInt(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        } else {
            if (error) {
                Spacer(Modifier.height(6.dp))
                ErrorBanner(message = stringResource(R.string.dashboard_update_error))
            } else if (permissionNeeded) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.dashboard_update_permission),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (permissionNeeded) {
                    Button(onClick = onOpenInstallSettings) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_update_open_settings))
                    }
                } else {
                    Button(onClick = onUpdate) {
                        Icon(
                            painter = painterResource(R.drawable.ic_download),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.dashboard_update_now))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.dashboard_update_later))
                }
            }
        }
    }
}

@Composable
private fun StatusCard(state: DashboardUiState, onToggleVpn: () -> Unit) {
    val running = state.vpnRunning
    val buttonContainer by animateColorAsState(
        targetValue = if (running) HeroStopContainer else Color.White,
        animationSpec = tween(350),
        label = "vpnButtonContainer",
    )
    val buttonContent by animateColorAsState(
        targetValue = if (running) HeroStopContent else NavyDeep,
        animationSpec = tween(350),
        label = "vpnButtonContent",
    )

    HeroCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                resId = R.drawable.ic_shield,
                containerColor = Color.White.copy(alpha = 0.14f),
                contentColor = if (running) HeroSuccessText else Color.White.copy(alpha = 0.85f),
                size = IconBadgeDefaults.HeroSize,
                iconSize = IconBadgeDefaults.HeroIconSize,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val networkIcon = when (state.networkType) {
                        NetworkType.WIFI -> R.drawable.ic_wifi
                        NetworkType.MOBILE -> R.drawable.ic_mobile
                        null -> null
                    }
                    if (networkIcon != null) {
                        Icon(
                            painter = painterResource(networkIcon),
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = networkLabel(state),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val statusDot by animateColorAsState(
                    targetValue = if (running) HeroSuccessText else Color.White.copy(alpha = 0.45f),
                    animationSpec = tween(300),
                    label = "vpnStatusDot",
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(statusDot),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(
                            if (running) R.string.dashboard_vpn_running else R.string.dashboard_vpn_stopped,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (running) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (running) HeroSuccessText else Color.White.copy(alpha = 0.90f),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onToggleVpn,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = buttonContainer,
                    contentColor = buttonContent,
                ),
            ) {
                Icon(
                    imageVector = if (running) Icons.Filled.Close else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        if (running) R.string.dashboard_vpn_stop else R.string.dashboard_vpn_start,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 14.dp),
            color = Color.White.copy(alpha = 0.15f),
        )

        Text(
            text = stringResource(R.string.dashboard_speed_now),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.90f),
        )
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            HeroSpeedColumn(
                label = stringResource(R.string.dashboard_download),
                value = ByteFormatters.formatSpeed(state.liveRxBytesPerSec),
                iconRes = R.drawable.ic_download,
                modifier = Modifier.weight(1f),
            )
            HeroSpeedColumn(
                label = stringResource(R.string.dashboard_upload),
                value = ByteFormatters.formatSpeed(state.liveTxBytesPerSec),
                iconRes = R.drawable.ic_upload,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))
        Surface(
            color = Color.White.copy(alpha = 0.1f),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_monitor),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.dashboard_today_usage),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.90f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = ByteFormatters.formatBytes(state.todayTotalBytes, state.displayUnit),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.DateRange,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.dashboard_cycle_usage),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.90f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = ByteFormatters.formatBytes(state.cycleTotalBytes, state.displayUnit),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        }

        val stopMessage = when (state.vpnStopReason) {
            VpnStopReason.REVOKED_BY_OTHER_VPN -> stringResource(R.string.firewall_stopped_revoked)
            VpnStopReason.PERMISSION_DENIED -> stringResource(R.string.firewall_stopped_permission)
            VpnStopReason.ERROR -> stringResource(R.string.firewall_stopped_error)
            else -> null
        }
        AnimatedVisibility(visible = !running && stopMessage != null) {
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
private fun HeroSpeedColumn(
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
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.90f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun networkLabel(state: DashboardUiState): String {
    val base = when (state.networkType) {
        NetworkType.WIFI -> stringResource(R.string.dashboard_network_wifi)
        NetworkType.MOBILE -> stringResource(R.string.dashboard_network_mobile)
        null -> stringResource(R.string.dashboard_network_offline)
    }
    return if (state.networkType != null && state.networkName.isNotBlank()) {
        "$base • ${state.networkName}"
    } else {
        base
    }
}

@Composable
private fun SummaryRow(
    state: DashboardUiState,
    onOpenSpeed: () -> Unit,
    onOpenPackages: () -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth < 330.dp || fontScale >= 1.3f) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SpeedSummaryTile(
                    state = state,
                    onClick = onOpenSpeed,
                    modifier = Modifier.fillMaxWidth(),
                )
                PackageSummaryTile(
                    state = state,
                    onClick = onOpenPackages,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SpeedSummaryTile(
                    state = state,
                    onClick = onOpenSpeed,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                PackageSummaryTile(
                    state = state,
                    onClick = onOpenPackages,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun SpeedSummaryTile(
    state: DashboardUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val speed = state.speed
    val colors = statusColors
    val unlimited = stringResource(R.string.speed_unlimited)
    NetpilotCard(
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick),
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(resId = R.drawable.ic_speed)
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.dashboard_speed_limit_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(
                if (speed.enabled) R.string.dashboard_speed_limit_on else R.string.dashboard_speed_limit_off,
            ),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = if (speed.enabled) colors.success else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (speed.hasLimit) {
                stringResource(
                    R.string.dashboard_speed_limit_summary,
                    ByteFormatters.formatKbps(speed.downloadKbps, unlimited),
                    ByteFormatters.formatKbps(speed.uploadKbps, unlimited),
                )
            } else {
                unlimited
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PackageSummaryTile(
    state: DashboardUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Same selection as the home-screen widget: the package that needs attention first.
    val card = state.packages.minByOrNull { it.remainingPercent }
    val colors = statusColors
    NetpilotCard(
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick),
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(resId = R.drawable.ic_packages)
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.dashboard_packages_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        if (card == null) {
            Text(
                text = stringResource(R.string.dashboard_packages_none_short),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.dashboard_packages_add),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = if (state.packages.size > 1) {
                    card.name + " " + stringResource(R.string.dashboard_packages_more, state.packages.size - 1)
                } else {
                    card.name
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.dashboard_packages_remaining,
                    ByteFormatters.formatBytes(card.remainingBytes, state.displayUnit),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (card.exhausted) colors.danger else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (card.exhausted) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            AnimatedProgressBar(
                progress = card.usedPercent,
                color = if (card.exhausted) colors.danger else MaterialTheme.colorScheme.primary,
                height = 5.dp,
            )
        }
    }
}

@Composable
private fun UsagePermissionCard(
    onOpenMonitor: () -> Unit,
    onGrant: () -> Unit,
) {
    val colors = statusColors
    NetpilotCard(containerColor = colors.warningContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                imageVector = Icons.Filled.Lock,
                containerColor = colors.warning.copy(alpha = 0.18f),
                contentColor = colors.onWarningContainer,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.dashboard_usage_permission_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onWarningContainer,
                )
                Text(
                    text = stringResource(R.string.dashboard_usage_permission_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onWarningContainer.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onGrant) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.dashboard_usage_permission_grant))
            }
            TextButton(onClick = onOpenMonitor) {
                Text(stringResource(R.string.dashboard_top_apps_view_all))
            }
        }
    }
}

@Composable
private fun TopAppsCard(
    state: DashboardUiState,
    onOpenMonitor: () -> Unit,
) {
    NetpilotCard(modifier = Modifier.animateContentSize()) {
        SectionHeader(
            title = stringResource(R.string.dashboard_top_apps_title),
            iconRes = R.drawable.ic_monitor,
            trailing = {
                TextButton(onClick = onOpenMonitor) {
                    Text(stringResource(R.string.dashboard_top_apps_view_all))
                }
            },
        )
        if (state.topApps.isEmpty()) {
            Spacer(Modifier.height(10.dp))
            EmptyState(
                text = stringResource(R.string.dashboard_top_apps_empty),
                iconRes = R.drawable.ic_monitor,
            )
        } else {
            for (row in state.topApps) {
                TopAppRow(row = row, unit = state.displayUnit)
            }
        }
    }
}

@Composable
private fun TopAppRow(row: DashboardTopAppUi, unit: DisplayUnit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopAppIcon(row)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.isSystemApp) {
                    Spacer(Modifier.width(6.dp))
                    TagBadge(text = stringResource(R.string.monitor_badge_system))
                }
                if (row.isDeleted) {
                    Spacer(Modifier.width(6.dp))
                    TagBadge(text = stringResource(R.string.monitor_badge_deleted))
                }
            }
            Spacer(Modifier.height(6.dp))
            AnimatedProgressBar(
                progress = row.progress,
                height = 6.dp,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = ByteFormatters.formatBytes(row.totalBytes, unit),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun TopAppIcon(row: DashboardTopAppUi) {
    val shape = RoundedCornerShape(IconBadgeDefaults.AppIconCorner)
    val size = IconBadgeDefaults.AppIconSize
    if (row.icon != null) {
        Image(
            bitmap = row.icon,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(shape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = row.label.take(1),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
