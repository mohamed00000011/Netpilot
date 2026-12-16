package com.netpilot.app.ui.dashboard

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.netpilot.app.NetpilotApp
import com.netpilot.app.R
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.ByteFormatters
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.service.vpn.VpnStopReason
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

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startVpn()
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
    )
}

@Composable
private fun DashboardContent(
    state: DashboardUiState,
    onOpenSettings: () -> Unit,
    onOpenMonitor: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenPackages: () -> Unit,
    onToggleVpn: () -> Unit,
    onGrantUsageAccess: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.dashboard_settings),
                    )
                }
            }
        }
        item { StatusCard(state = state, onToggleVpn = onToggleVpn) }
        item { SpeedLimitCard(state = state, onEdit = onOpenSpeed) }
        item { PackagesCard(state = state, onAddPackage = onOpenPackages) }
        item {
            if (state.hasUsageAccess) {
                TopAppsCard(
                    state = state,
                    onOpenMonitor = onOpenMonitor,
                )
            } else {
                UsagePermissionCard(
                    onOpenMonitor = onOpenMonitor,
                    onGrant = onGrantUsageAccess,
                )
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun StatusCard(state: DashboardUiState, onToggleVpn: () -> Unit) {
    val running = state.vpnRunning
    val contentColor = if (running) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (running) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = networkLabel(state),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                    )
                    Text(
                        text = stringResource(
                            if (running) R.string.dashboard_vpn_running else R.string.dashboard_vpn_stopped,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.8f),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onToggleVpn) {
                    Text(
                        stringResource(
                            if (running) R.string.dashboard_vpn_stop else R.string.dashboard_vpn_start,
                        ),
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = contentColor.copy(alpha = 0.15f),
            )

            Text(
                text = stringResource(R.string.dashboard_speed_now),
                style = MaterialTheme.typography.labelMedium,
                color = contentColor.copy(alpha = 0.8f),
            )
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                LiveSpeedColumn(
                    label = stringResource(R.string.dashboard_download),
                    value = ByteFormatters.formatSpeed(state.liveRxBytesPerSec),
                    color = contentColor,
                    modifier = Modifier.weight(1f),
                )
                LiveSpeedColumn(
                    label = stringResource(R.string.dashboard_upload),
                    value = ByteFormatters.formatSpeed(state.liveTxBytesPerSec),
                    color = contentColor,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.dashboard_today_usage),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.8f),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = ByteFormatters.formatBytes(state.todayTotalBytes, state.displayUnit),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                )
            }

            val stopMessage = when (state.vpnStopReason) {
                VpnStopReason.REVOKED_BY_OTHER_VPN -> stringResource(R.string.firewall_stopped_revoked)
                VpnStopReason.PERMISSION_DENIED -> stringResource(R.string.firewall_stopped_permission)
                VpnStopReason.ERROR -> stringResource(R.string.firewall_stopped_error)
                else -> null
            }
            if (!running && stopMessage != null) {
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
private fun LiveSpeedColumn(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color.copy(alpha = 0.75f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

@Composable
private fun SpeedLimitCard(state: DashboardUiState, onEdit: () -> Unit) {
    val speed = state.speed
    val unlimited = stringResource(R.string.speed_unlimited)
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
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.dashboard_speed_limit_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(
                        if (speed.enabled) R.string.dashboard_speed_limit_on else R.string.dashboard_speed_limit_off,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (speed.enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (speed.hasLimit) {
                    Text(
                        text = stringResource(
                            R.string.dashboard_speed_limit_download,
                            ByteFormatters.formatKbps(speed.downloadKbps, unlimited),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        text = stringResource(
                            R.string.dashboard_speed_limit_upload,
                            ByteFormatters.formatKbps(speed.uploadKbps, unlimited),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = onEdit) {
                Text(stringResource(R.string.dashboard_speed_limit_edit))
            }
        }
    }
}

@Composable
private fun PackagesCard(state: DashboardUiState, onAddPackage: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = stringResource(R.string.dashboard_packages_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (state.packages.isEmpty()) {
                Text(
                    text = stringResource(R.string.dashboard_packages_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = onAddPackage) {
                    Text(stringResource(R.string.dashboard_packages_add))
                }
            } else {
                for (card in state.packages) {
                    Column(modifier = Modifier.padding(top = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = card.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${(card.usedPercent * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (card.exhausted) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { card.usedPercent.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = if (card.exhausted) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(
                                R.string.dashboard_packages_remaining,
                                ByteFormatters.formatBytes(card.remainingBytes, state.displayUnit),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = if (card.exhausted) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = packageDaysText(card),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun packageDaysText(card: DashboardPackageCard): String = when {
    card.exhausted -> stringResource(R.string.dashboard_packages_exhausted)
    card.estimatedDaysLeft == null -> stringResource(R.string.dashboard_packages_no_usage)
    card.willLastUntilRenewal -> stringResource(R.string.dashboard_packages_lasts_until_renewal)
    else -> stringResource(R.string.dashboard_packages_days_left, card.estimatedDaysLeft)
}

@Composable
private fun UsagePermissionCard(
    onOpenMonitor: () -> Unit,
    onGrant: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = stringResource(R.string.dashboard_usage_permission_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.dashboard_usage_permission_body),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onGrant) {
                    Text(stringResource(R.string.dashboard_usage_permission_grant))
                }
                TextButton(onClick = onOpenMonitor) {
                    Text(stringResource(R.string.dashboard_top_apps_view_all))
                }
            }
        }
    }
}

@Composable
private fun TopAppsCard(
    state: DashboardUiState,
    onOpenMonitor: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.dashboard_top_apps_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onOpenMonitor) {
                    Text(stringResource(R.string.dashboard_top_apps_view_all))
                }
            }
            when {
                state.isLoading && state.topApps.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.dashboard_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state.topApps.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.dashboard_top_apps_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    for (row in state.topApps) {
                        TopAppRow(row = row, unit = state.displayUnit)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopAppRow(row: DashboardTopAppUi, unit: DisplayUnit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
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
                    Badge(text = stringResource(R.string.monitor_badge_system))
                }
                if (row.isDeleted) {
                    Spacer(Modifier.width(6.dp))
                    Badge(text = stringResource(R.string.monitor_badge_deleted))
                }
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { row.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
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
    val shape = RoundedCornerShape(9.dp)
    if (row.icon != null) {
        Image(
            bitmap = row.icon,
            contentDescription = null,
            modifier = Modifier
                .size(36.dp)
                .clip(shape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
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

@Composable
private fun Badge(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
