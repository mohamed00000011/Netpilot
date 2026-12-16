package com.netpilot.app.ui.firewall

import android.app.Activity
import android.content.Context
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextAlign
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
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.service.vpn.VpnStopReason

@Composable
fun FirewallScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as NetpilotApp
    val viewModel: FirewallViewModel = viewModel(
        factory = remember { FirewallViewModel.Factory(app.container) },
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
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onScreenResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    FirewallContent(
        state = state,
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
        onOpenUsageSettings = { PermissionHelper.openUsageAccessSettings(context) },
        onMode = viewModel::setMode,
        onQuery = viewModel::setQuery,
        onFilter = viewModel::setFilter,
        onToggleWifi = viewModel::toggleWifi,
        onToggleMobile = viewModel::toggleMobile,
        onToggleBackground = viewModel::toggleBlockBackground,
    )
}

@Composable
private fun FirewallContent(
    state: FirewallUiState,
    onToggleVpn: () -> Unit,
    onOpenUsageSettings: () -> Unit,
    onMode: (FirewallMode) -> Unit,
    onQuery: (String) -> Unit,
    onFilter: (FirewallFilter) -> Unit,
    onToggleWifi: (String) -> Unit,
    onToggleMobile: (String) -> Unit,
    onToggleBackground: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = stringResource(R.string.firewall_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
        )

        StatusCard(state = state, onToggleVpn = onToggleVpn)
        Spacer(Modifier.height(10.dp))

        if (!state.hasUsageAccess && (state.usagePromptVisible || state.hasBackgroundBlocking)) {
            UsagePermissionCard(onOpenSettings = onOpenUsageSettings)
            Spacer(Modifier.height(10.dp))
        }

        ModeCard(mode = state.mode, onMode = onMode)
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = state.query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.firewall_search_hint)) },
            leadingIcon = {
                Icon(imageVector = Icons.Filled.Search, contentDescription = null)
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val options = listOf(
                FirewallFilter.ALL to stringResource(R.string.firewall_filter_all),
                FirewallFilter.BLOCKED to stringResource(R.string.firewall_filter_blocked),
                FirewallFilter.SYSTEM to stringResource(R.string.firewall_filter_system),
            )
            options.forEach { (option, label) ->
                FilterChip(
                    selected = state.filter == option,
                    onClick = { onFilter(option) },
                    label = { Text(label) },
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(top = 4.dp),
        ) {
            when {
                state.isLoading && state.rows.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(0.5f))
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.firewall_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                state.rows.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.firewall_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.rows, key = { it.packageName }) { row ->
                            FirewallAppRow(
                                row = row,
                                onToggleWifi = { onToggleWifi(row.packageName) },
                                onToggleMobile = { onToggleMobile(row.packageName) },
                                onToggleBackground = { onToggleBackground(row.packageName) },
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            )
                        }
                        item { Spacer(Modifier.height(12.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCard(state: FirewallUiState, onToggleVpn: () -> Unit) {
    val running = state.vpnRunning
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
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = if (running) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (running) R.string.firewall_status_running else R.string.firewall_status_stopped,
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(
                            if (running) R.string.firewall_status_running_body else R.string.firewall_status_stopped_body,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(onClick = onToggleVpn) {
                    Text(
                        stringResource(
                            if (running) R.string.firewall_stop else R.string.firewall_start,
                        ),
                    )
                }
            }

            val stopMessage = when (state.stopReason) {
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
private fun UsagePermissionCard(onOpenSettings: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.firewall_usage_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.firewall_usage_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TextButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.firewall_usage_open))
            }
        }
    }
}

@Composable
private fun ModeCard(mode: FirewallMode, onMode: (FirewallMode) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = stringResource(R.string.firewall_mode_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModeOption(
                    label = stringResource(R.string.firewall_mode_blacklist),
                    selected = mode == FirewallMode.BLACKLIST,
                    onClick = { onMode(FirewallMode.BLACKLIST) },
                    modifier = Modifier.weight(1f),
                )
                ModeOption(
                    label = stringResource(R.string.firewall_mode_whitelist),
                    selected = mode == FirewallMode.WHITELIST,
                    onClick = { onMode(FirewallMode.WHITELIST) },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = stringResource(R.string.firewall_mode_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ModeOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        shape = RoundedCornerShape(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun FirewallAppRow(
    row: FirewallAppRowUi,
    onToggleWifi: () -> Unit,
    onToggleMobile: () -> Unit,
    onToggleBackground: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(row)
            Spacer(Modifier.width(12.dp))
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = row.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.isSystemApp) {
                    Spacer(Modifier.width(6.dp))
                    Badge(
                        text = stringResource(R.string.firewall_badge_system),
                        container = MaterialTheme.colorScheme.surfaceVariant,
                        content = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TogglePill(
                label = stringResource(R.string.firewall_toggle_wifi),
                status = stringResource(
                    if (row.allowWifi) R.string.firewall_state_allowed else R.string.firewall_state_blocked,
                ),
                active = row.allowWifi,
                activeContainer = MaterialTheme.colorScheme.primaryContainer,
                activeContent = MaterialTheme.colorScheme.onPrimaryContainer,
                inverted = false,
                onClick = onToggleWifi,
                modifier = Modifier.weight(1f),
            )
            TogglePill(
                label = stringResource(R.string.firewall_toggle_mobile),
                status = stringResource(
                    if (row.allowMobile) R.string.firewall_state_allowed else R.string.firewall_state_blocked,
                ),
                active = row.allowMobile,
                activeContainer = MaterialTheme.colorScheme.primaryContainer,
                activeContent = MaterialTheme.colorScheme.onPrimaryContainer,
                inverted = false,
                onClick = onToggleMobile,
                modifier = Modifier.weight(1f),
            )
            TogglePill(
                label = stringResource(R.string.firewall_toggle_background),
                status = stringResource(
                    if (row.blockBackground) R.string.firewall_state_enabled else R.string.firewall_state_disabled,
                ),
                active = row.blockBackground,
                activeContainer = MaterialTheme.colorScheme.errorContainer,
                activeContent = MaterialTheme.colorScheme.onErrorContainer,
                inverted = true,
                onClick = onToggleBackground,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TogglePill(
    label: String,
    status: String,
    active: Boolean,
    activeContainer: Color,
    activeContent: Color,
    inverted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val effectiveActive = if (inverted) active else active
    val container = if (effectiveActive) {
        activeContainer
    } else if (inverted) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val content = if (effectiveActive) {
        activeContent
    } else if (inverted) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AppIcon(row: FirewallAppRowUi) {
    val shape = RoundedCornerShape(10.dp)
    if (row.icon != null) {
        Image(
            bitmap = row.icon,
            contentDescription = null,
            modifier = Modifier
                .size(40.dp)
                .clip(shape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = row.label.take(1),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Badge(text: String, container: Color, content: Color) {
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
