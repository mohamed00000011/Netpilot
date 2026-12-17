package com.netpilot.app.ui.firewall

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import com.netpilot.app.domain.engine.FirewallPolicy
import com.netpilot.app.service.vpn.VpnStopReason
import com.netpilot.app.ui.components.EmptyState
import com.netpilot.app.ui.components.ErrorBanner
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
import kotlinx.coroutines.delay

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
        onQuery = viewModel::setQuery,
        onFilter = viewModel::setFilter,
        onPolicy = viewModel::setNetworkPolicy,
        onBackgroundBlock = viewModel::setBackgroundBlock,
        onAllowAll = viewModel::allowAllApps,
        onBlockAll = viewModel::blockAllApps,
        onBlockBackgroundAll = viewModel::blockAllBackground,
        onSmartControl = viewModel::smartControl,
        onRetryLoad = viewModel::retryLoad,
    )
}

@Composable
private fun FirewallContent(
    state: FirewallUiState,
    onToggleVpn: () -> Unit,
    onOpenUsageSettings: () -> Unit,
    onQuery: (String) -> Unit,
    onFilter: (FirewallFilter) -> Unit,
    onPolicy: (String, Boolean, Boolean) -> Unit,
    onBackgroundBlock: (String, Boolean) -> Unit,
    onAllowAll: () -> Unit,
    onBlockAll: () -> Unit,
    onBlockBackgroundAll: () -> Unit,
    onSmartControl: () -> Unit,
    onRetryLoad: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = stringResource(R.string.firewall_title),
                iconRes = R.drawable.ic_shield,
            )
        }

        item { StatusCard(state = state, onToggleVpn = onToggleVpn) }

        item {
            AnimatedVisibility(
                visible = !state.hasUsageAccess && (state.usagePromptVisible || state.hasBackgroundBlocking),
            ) {
                UsagePermissionCard(onOpenSettings = onOpenUsageSettings)
            }
        }

        item {
            RulesControlsCard(
                state = state,
                onQuery = onQuery,
                onFilter = onFilter,
                onAllowAll = onAllowAll,
                onBlockAll = onBlockAll,
                onBlockBackgroundAll = onBlockBackgroundAll,
                onSmartControl = onSmartControl,
            )
        }

        item {
            AnimatedVisibility(visible = state.loadError) {
                ErrorBanner(
                    message = stringResource(R.string.common_load_error),
                    onRetry = onRetryLoad,
                )
            }
        }

        when {
            state.isLoading && state.rows.isEmpty() -> {
                item { LoadingCard(text = stringResource(R.string.firewall_loading)) }
            }

            state.rows.isEmpty() -> {
                item {
                    NetpilotCard {
                        EmptyState(
                            text = stringResource(R.string.firewall_empty),
                            icon = Icons.Filled.Search,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                }
            }

            else -> {
                items(
                    items = state.rows,
                    key = { it.packageName },
                    contentType = { "firewall_app" },
                ) { row ->
                    FirewallAppRow(
                        row = row,
                        onPolicy = { allowWifi, allowMobile ->
                            onPolicy(row.packageName, allowWifi, allowMobile)
                        },
                        onBackgroundBlock = { blocked ->
                            onBackgroundBlock(row.packageName, blocked)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusCard(state: FirewallUiState, onToggleVpn: () -> Unit) {
    val running = state.vpnRunning
    val buttonContainer by animateColorAsState(
        targetValue = if (running) HeroStopContainer else Color.White,
        animationSpec = tween(350),
        label = "firewallButtonContainer",
    )
    val buttonContent by animateColorAsState(
        targetValue = if (running) HeroStopContent else NavyDeep,
        animationSpec = tween(350),
        label = "firewallButtonContent",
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
                Text(
                    text = stringResource(
                        if (running) R.string.firewall_status_running else R.string.firewall_status_stopped,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    text = stringResource(
                        if (running) R.string.firewall_status_running_body else R.string.firewall_status_stopped_body,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (running) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (running) HeroSuccessText else Color.White.copy(alpha = 0.90f),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onToggleVpn,
            modifier = Modifier.fillMaxWidth(),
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
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(
                    if (running) R.string.firewall_stop else R.string.firewall_start,
                ),
            )
        }

        val stopMessage = when (state.stopReason) {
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
private fun UsagePermissionCard(onOpenSettings: () -> Unit) {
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
                    text = stringResource(R.string.firewall_usage_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onWarningContainer,
                )
                Text(
                    text = stringResource(R.string.firewall_usage_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onWarningContainer.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onOpenSettings) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.firewall_usage_open))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RulesControlsCard(
    state: FirewallUiState,
    onQuery: (String) -> Unit,
    onFilter: (FirewallFilter) -> Unit,
    onAllowAll: () -> Unit,
    onBlockAll: () -> Unit,
    onBlockBackgroundAll: () -> Unit,
    onSmartControl: () -> Unit,
) {
    var filtersExpanded by rememberSaveable { mutableStateOf(false) }
    var hintRes by remember { mutableStateOf<Int?>(null) }
    var hintTick by remember { mutableStateOf(0) }
    LaunchedEffect(hintTick) {
        if (hintRes != null) {
            delay(4_000L)
            hintRes = null
        }
    }
    val filtersStateText = stringResource(
        if (filtersExpanded) R.string.common_state_expanded else R.string.common_state_collapsed,
    )
    val colors = statusColors
    NetpilotCard(
        modifier = Modifier.animateContentSize(),
        contentPadding = PaddingValues(12.dp),
    ) {
        SectionHeader(
            title = stringResource(R.string.firewall_rules_title),
            iconRes = R.drawable.ic_shield,
        )
        Spacer(Modifier.height(8.dp))
        val clearQueryIcon: (@Composable () -> Unit)? = if (state.query.isNotEmpty()) {
            {
                IconButton(onClick = { onQuery("") }) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.common_clear_search),
                    )
                }
            }
        } else {
            null
        }
        OutlinedTextField(
            value = state.query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.firewall_search_hint)) },
            leadingIcon = {
                Icon(imageVector = Icons.Filled.Search, contentDescription = null)
            },
            trailingIcon = clearQueryIcon,
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics { stateDescription = filtersStateText }
                .clickable { filtersExpanded = !filtersExpanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.firewall_filters_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                val summaryParts = buildList {
                    if (state.filter != FirewallFilter.ALL) add(stringResource(state.filter.labelRes()))
                }
                if (summaryParts.isNotEmpty()) {
                    Text(
                        text = summaryParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = if (filtersExpanded) {
                    Icons.Filled.KeyboardArrowUp
                } else {
                    Icons.Filled.KeyboardArrowDown
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = filtersExpanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FirewallFilter.entries.forEach { option ->
                    FilterChip(
                        selected = state.filter == option,
                        onClick = { onFilter(option) },
                        label = { Text(stringResource(option.labelRes())) },
                    )
                }
            }
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BulkActionButton(
                label = stringResource(R.string.firewall_bulk_allow_all),
                icon = Icons.Filled.Check,
                containerColor = colors.successContainer,
                contentColor = colors.onSuccessContainer,
                enabled = !state.isLoading,
                onClick = {
                    onAllowAll()
                    hintRes = R.string.firewall_action_allow_all_hint
                    hintTick++
                },
            )
            BulkActionButton(
                label = stringResource(R.string.firewall_bulk_block_all),
                icon = Icons.Filled.Close,
                containerColor = colors.dangerContainer,
                contentColor = colors.onDangerContainer,
                enabled = !state.isLoading,
                onClick = {
                    onBlockAll()
                    hintRes = R.string.firewall_action_block_all_hint
                    hintTick++
                },
            )
            BulkActionButton(
                label = stringResource(R.string.firewall_bulk_block_background_all),
                icon = Icons.Filled.Lock,
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                enabled = !state.isLoading,
                onClick = {
                    onBlockBackgroundAll()
                    hintRes = R.string.firewall_action_block_background_hint
                    hintTick++
                },
            )
            BulkActionButton(
                label = stringResource(R.string.firewall_bulk_smart_control),
                icon = Icons.Filled.CheckCircle,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                enabled = !state.isLoading,
                onClick = {
                    onSmartControl()
                    hintRes = R.string.firewall_action_smart_hint
                    hintTick++
                },
            )
        }
        hintRes?.let { res ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(res),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun BulkActionButton(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FirewallAppRow(
    row: FirewallAppRowUi,
    onPolicy: (Boolean, Boolean) -> Unit,
    onBackgroundBlock: (Boolean) -> Unit,
) {
    var expanded by rememberSaveable(row.packageName) { mutableStateOf(false) }
    val colors = statusColors
    val rowStateText = stringResource(
        if (expanded) R.string.common_state_expanded else R.string.common_state_collapsed,
    )
    NetpilotCard(
        modifier = Modifier.animateContentSize(),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics { stateDescription = rowStateText }
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(row)
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = row.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (row.isSystemApp) {
                Spacer(Modifier.width(6.dp))
                TagBadge(text = stringResource(R.string.firewall_badge_system))
            }
            val blockedWifi = !row.allowWifi
            val blockedMobile = !row.allowMobile
            if (blockedWifi || blockedMobile) {
                Spacer(Modifier.width(6.dp))
                TagBadge(
                    text = stringResource(
                        when {
                            blockedWifi && blockedMobile -> R.string.firewall_badge_blocked
                            blockedWifi -> R.string.firewall_badge_wifi_blocked
                            else -> R.string.firewall_badge_mobile_blocked
                        },
                    ),
                    containerColor = colors.dangerContainer,
                    contentColor = colors.onDangerContainer,
                )
            }
            if (row.blockBackground) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.firewall_toggle_background),
                    tint = colors.warning,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .padding(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val wifi = row.allowWifi
                val mobile = row.allowMobile
                NetworkPolicyOption(
                    label = stringResource(R.string.firewall_option_allow_both),
                    wifiAllowed = true,
                    mobileAllowed = true,
                    selected = wifi && mobile,
                    onClick = { onPolicy(true, true) },
                )
                NetworkPolicyOption(
                    label = stringResource(R.string.firewall_option_block_wifi),
                    wifiAllowed = false,
                    mobileAllowed = true,
                    selected = !wifi && mobile,
                    onClick = { onPolicy(false, true) },
                )
                NetworkPolicyOption(
                    label = stringResource(R.string.firewall_option_block_mobile),
                    wifiAllowed = true,
                    mobileAllowed = false,
                    selected = wifi && !mobile,
                    onClick = { onPolicy(true, false) },
                )
                NetworkPolicyOption(
                    label = stringResource(R.string.firewall_option_block_both),
                    wifiAllowed = false,
                    mobileAllowed = false,
                    selected = !wifi && !mobile,
                    onClick = { onPolicy(false, false) },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                BackgroundBlockOption(
                    selected = row.blockBackground,
                    // Always-exempt system services are allowed by the engine no matter
                    // what, so the switch would only lie to the user.
                    enabled = row.packageName !in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES &&
                        row.uid !in FirewallPolicy.DEFAULT_EXEMPT_UIDS,
                    onClick = { onBackgroundBlock(!row.blockBackground) },
                )
            }
        }
    }
}

@Composable
private fun NetworkPolicyOption(
    label: String,
    wifiAllowed: Boolean,
    mobileAllowed: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                } else {
                    Color.Transparent
                },
            )
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetworkStateMark(iconRes = R.drawable.ic_wifi, allowed = wifiAllowed)
        Spacer(Modifier.width(3.dp))
        NetworkStateMark(iconRes = R.drawable.ic_mobile, allowed = mobileAllowed)
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Independent fifth option: block this app's traffic while it is in the background. */
@Composable
private fun BackgroundBlockOption(
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = statusColors
    val tint = if (selected) colors.danger else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.dangerContainer.copy(alpha = 0.45f) else Color.Transparent)
            .toggleable(value = selected, enabled = enabled, role = Role.Switch, onValueChange = { onClick() })
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Lock,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.firewall_option_block_background),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = colors.danger,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Small network icon with a green check (allowed) or red cross (blocked) mark. */
@Composable
private fun NetworkStateMark(iconRes: Int, allowed: Boolean) {
    val colors = statusColors
    val tint = if (allowed) colors.success else colors.danger
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Icon(
            imageVector = if (allowed) Icons.Filled.Check else Icons.Filled.Close,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(10.dp),
        )
    }
}

private fun FirewallFilter.labelRes(): Int = when (this) {
    FirewallFilter.ALL -> R.string.firewall_filter_all
    FirewallFilter.BLOCKED -> R.string.firewall_filter_blocked
    FirewallFilter.ALLOWED -> R.string.firewall_filter_allowed
    FirewallFilter.SYSTEM -> R.string.firewall_filter_system
}

@Composable
private fun AppIcon(row: FirewallAppRowUi) {
    val shape = RoundedCornerShape(IconBadgeDefaults.CompactAppIconCorner)
    val size = IconBadgeDefaults.CompactAppIconSize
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
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
