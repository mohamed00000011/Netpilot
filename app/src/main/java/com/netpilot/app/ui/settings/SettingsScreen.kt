package com.netpilot.app.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.DrawableRes
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.netpilot.app.BuildConfig
import com.netpilot.app.NetpilotApp
import com.netpilot.app.R
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.service.notification.NotificationHelper
import com.netpilot.app.ui.components.AnimatedProgressBar
import com.netpilot.app.ui.components.ErrorBanner
import com.netpilot.app.ui.components.HeaderIconButton
import com.netpilot.app.ui.components.IconBadge
import com.netpilot.app.ui.components.NetpilotCard
import com.netpilot.app.ui.components.ScreenHeader
import com.netpilot.app.ui.components.SectionHeader
import com.netpilot.app.ui.theme.statusColors
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NetpilotApp
    val viewModel: SettingsViewModel = viewModel(
        factory = remember { SettingsViewModel.Factory(app.container) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.onScreenResumed()
    }

    val ensureNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !PermissionHelper.hasNotificationPermission(context)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onScreenResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val messageText = state.messageRes?.let { stringResource(it) }
    LaunchedEffect(state.messageRes) {
        if (messageText != null) {
            try {
                snackbarHostState.showSnackbar(messageText)
            } finally {
                viewModel.consumeMessage(state.messageRes)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)) {
                ScreenHeader(
                    title = stringResource(R.string.settings_title),
                    leadingAction = {
                        HeaderIconButton(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_back),
                            onClick = onBack,
                        )
                    },
                )
            }

            SettingsSection(
                icon = Icons.Filled.PlayArrow,
                title = stringResource(R.string.settings_boot_title),
            ) {
                SwitchRow(
                    title = stringResource(R.string.settings_auto_start),
                    checked = state.autoStartOnBoot,
                    onCheckedChange = viewModel::setAutoStartOnBoot,
                )
                OutlinedButton(onClick = { PermissionHelper.openVpnSettings(context) }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_shield),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_always_on_vpn))
                }
            }

            SettingsSection(
                icon = Icons.Filled.Notifications,
                title = stringResource(R.string.settings_alerts_title),
            ) {
                if (!state.hasNotificationPermission) {
                    val colors = statusColors
                    Text(
                        text = stringResource(R.string.settings_notifications_disabled_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                    Button(onClick = { PermissionHelper.openNotificationSettings(context) }) {
                        Icon(
                            imageVector = Icons.Filled.Notifications,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_update_open_settings))
                    }
                }
                SwitchRow(
                    title = stringResource(R.string.settings_package_alerts),
                    checked = state.packageAlertsEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) ensureNotificationPermission()
                        viewModel.setPackageAlertsEnabled(enabled)
                    },
                )
                SwitchRow(
                    title = stringResource(R.string.settings_anomaly_alerts),
                    checked = state.anomalyAlertsEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) ensureNotificationPermission()
                        viewModel.setAnomalyAlertsEnabled(enabled)
                    },
                )
                SwitchRow(
                    title = stringResource(R.string.settings_foreground_override),
                    checked = state.foregroundOverrideEnabled,
                    onCheckedChange = viewModel::setForegroundOverrideEnabled,
                )
                Text(
                    text = stringResource(R.string.settings_foreground_override_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.foregroundOverrideEnabled && !state.hasUsageAccess) {
                    Text(
                        text = stringResource(R.string.settings_foreground_override_usage_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(
                        onClick = { PermissionHelper.openUsageAccessSettings(context) },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_foreground_override_usage_open))
                    }
                }
                SwitchRow(
                    title = stringResource(R.string.settings_wifi_drop_guard),
                    checked = state.wifiDropGuardEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) ensureNotificationPermission()
                        viewModel.setWifiDropGuardEnabled(enabled)
                    },
                )
                Text(
                    text = stringResource(R.string.settings_wifi_drop_guard_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SwitchRow(
                    title = stringResource(R.string.settings_show_speed_notification),
                    checked = state.showSpeedInNotification,
                    onCheckedChange = viewModel::setShowSpeedInNotification,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_hide_vpn_notification_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        PermissionHelper.openNotificationChannelSettings(
                            context,
                            NotificationHelper.CHANNEL_VPN_STATUS,
                        )
                    },
                ) {
                    Icon(
                        imageVector = Icons.Filled.Notifications,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_hide_vpn_notification))
                }
            }

            SettingsSection(
                iconRes = R.drawable.ic_data_units,
                title = stringResource(R.string.settings_display_unit_title),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val options = listOf(
                        DisplayUnit.AUTO to stringResource(R.string.settings_unit_auto),
                        DisplayUnit.KB to stringResource(R.string.settings_unit_kb),
                        DisplayUnit.MB to stringResource(R.string.settings_unit_mb),
                        DisplayUnit.GB to stringResource(R.string.settings_unit_gb),
                    )
                    for ((unit, label) in options) {
                        FilterChip(
                            selected = state.displayUnit == unit,
                            onClick = { viewModel.setDisplayUnit(unit) },
                            label = { Text(label) },
                        )
                    }
                }
            }

            SettingsSection(
                iconRes = R.drawable.ic_battery,
                title = stringResource(R.string.settings_battery_title),
            ) {
                val optimized = state.ignoringBatteryOptimizations
                val colors = statusColors
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (optimized) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                        contentDescription = null,
                        tint = if (optimized) colors.success else colors.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            if (optimized) {
                                R.string.settings_battery_optimized
                            } else {
                                R.string.settings_battery_not_optimized
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (optimized) colors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(onClick = { PermissionHelper.openBatteryOptimizationSettings(context) }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_battery),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_battery_open))
                }
            }

            SettingsSection(
                icon = Icons.Filled.Lock,
                title = stringResource(R.string.settings_privacy_title),
            ) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_privacy_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { confirmDelete = true },
                    enabled = !state.isDeletingLogs,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    if (state.isDeletingLogs) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onError,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_delete_logs))
                }
            }

            NetpilotCard(modifier = Modifier.animateContentSize()) {
                SectionHeader(
                    title = stringResource(R.string.settings_update_title),
                    icon = Icons.Filled.Refresh,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_update_current_version, state.currentVersionName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.settings_update_silent_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = viewModel::checkForUpdates,
                    enabled = state.updateState !is UpdateUiState.Checking &&
                        state.updateState !is UpdateUiState.Downloading,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_update_check))
                }
                val updateState = state.updateState
                AnimatedVisibility(visible = updateState !is UpdateUiState.Idle) {
                    Column(
                        modifier = Modifier.padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when (updateState) {
                            UpdateUiState.Idle -> Unit
                            UpdateUiState.Checking -> Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = stringResource(R.string.settings_update_checking),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            UpdateUiState.UpToDate -> Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = statusColors.success,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.settings_update_up_to_date),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = statusColors.success,
                                )
                            }
                            is UpdateUiState.Available -> Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.settings_update_available,
                                        updateState.info.versionName,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (updateState.info.releaseNotes.isNotBlank()) {
                                    Text(
                                        text = stringResource(R.string.settings_update_release_notes_title),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = updateState.info.releaseNotes,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Button(onClick = viewModel::downloadAndInstallUpdate) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_download),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.settings_update_download_install))
                                }
                            }
                            is UpdateUiState.Downloading -> Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val progress = updateState.progress.coerceIn(0f, 1f)
                                val percent = (progress * 100f).roundToInt().coerceIn(0, 100)
                                AnimatedProgressBar(progress = progress)
                                Text(
                                    text = stringResource(R.string.settings_update_downloading, percent),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            is UpdateUiState.PermissionRequired -> Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_update_permission_needed),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(onClick = viewModel::openInstallPermissionSettings) {
                                    Text(stringResource(R.string.settings_update_open_settings))
                                }
                            }
                            is UpdateUiState.Error -> ErrorBanner(
                                message = stringResource(updateState.messageRes),
                                onRetry = viewModel::retryDownloadUpdate,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBadge(
                    imageVector = Icons.Filled.Info,
                    size = 24.dp,
                    iconSize = 14.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(24.dp))
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp),
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.settings_delete_confirm_title)) },
            text = { Text(stringResource(R.string.settings_delete_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteAllUsageLogs()
                }) {
                    Text(
                        text = stringResource(R.string.settings_delete_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.settings_cancel))
                }
            },
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    icon: ImageVector? = null,
    @DrawableRes iconRes: Int? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    NetpilotCard(modifier = Modifier.animateContentSize()) {
        SectionHeader(
            title = title,
            icon = icon,
            iconRes = iconRes,
        )
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .defaultMinSize(minHeight = 48.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}
