package com.netpilot.app.ui.firewall

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import com.netpilot.app.domain.model.AppCategory
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.service.vpn.VpnStopReason
import com.netpilot.app.ui.components.CategoryFilterRow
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
        onCategory = viewModel::setCategory,
        onCategoryMobileAllowed = viewModel::setCategoryMobileAllowed,
        onToggleWifi = viewModel::toggleWifi,
        onToggleMobile = viewModel::toggleMobile,
        onToggleBackground = viewModel::toggleBlockBackground,
        onRetryLoad = viewModel::retryLoad,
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
    onCategory: (AppCategory?) -> Unit,
    onCategoryMobileAllowed: (Boolean) -> Unit,
    onToggleWifi: (String) -> Unit,
    onToggleMobile: (String) -> Unit,
    onToggleBackground: (String) -> Unit,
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
                onMode = onMode,
                onQuery = onQuery,
                onFilter = onFilter,
                onCategory = onCategory,
                onCategoryMobileAllowed = onCategoryMobileAllowed,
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
                        onToggleWifi = { onToggleWifi(row.packageName) },
                        onToggleMobile = { onToggleMobile(row.packageName) },
                        onToggleBackground = { onToggleBackground(row.packageName) },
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
        TextButton(onClick = onOpenSettings) {
            Text(stringResource(R.string.firewall_usage_open))
        }
    }
}

@Composable
private fun RulesControlsCard(
    state: FirewallUiState,
    onMode: (FirewallMode) -> Unit,
    onQuery: (String) -> Unit,
    onFilter: (FirewallFilter) -> Unit,
    onCategory: (AppCategory?) -> Unit,
    onCategoryMobileAllowed: (Boolean) -> Unit,
) {
    NetpilotCard(
        modifier = Modifier.animateContentSize(),
        contentPadding = PaddingValues(12.dp),
    ) {
        SectionHeader(
            title = stringResource(R.string.firewall_rules_title),
            icon = Icons.Filled.Settings,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.firewall_mode_title),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModeOption(
                label = stringResource(R.string.firewall_mode_blacklist),
                selected = state.mode == FirewallMode.BLACKLIST,
                onClick = { onMode(FirewallMode.BLACKLIST) },
                modifier = Modifier.weight(1f),
            )
            ModeOption(
                label = stringResource(R.string.firewall_mode_whitelist),
                selected = state.mode == FirewallMode.WHITELIST,
                onClick = { onMode(FirewallMode.WHITELIST) },
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = stringResource(R.string.firewall_mode_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.height(8.dp))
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
                .padding(top = 8.dp),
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
        CategoryFilterRow(
            selected = state.selectedCategory,
            onSelect = onCategory,
            modifier = Modifier.padding(top = 4.dp),
        )
        AnimatedVisibility(visible = state.selectedCategory != null) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = { onCategoryMobileAllowed(false) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.firewall_category_block_mobile),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = { onCategoryMobileAllowed(true) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.firewall_category_allow_mobile),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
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
    val container by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = tween(300),
        label = "modeContainer",
    )
    val content by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(300),
        label = "modeContent",
    )
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            }
            .clickable(onClick = onClick),
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun FirewallAppRow(
    row: FirewallAppRowUi,
    onToggleWifi: () -> Unit,
    onToggleMobile: () -> Unit,
    onToggleBackground: () -> Unit,
) {
    NetpilotCard(
        modifier = Modifier.animateContentSize(),
        contentPadding = PaddingValues(14.dp),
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
                    TagBadge(text = stringResource(R.string.firewall_badge_system))
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compact = maxWidth < 300.dp || LocalDensity.current.fontScale >= 1.3f
            if (compact) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WifiTogglePill(row, onToggleWifi, Modifier.weight(1f))
                        MobileTogglePill(row, onToggleMobile, Modifier.weight(1f))
                    }
                    BackgroundTogglePill(row, onToggleBackground, Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WifiTogglePill(row, onToggleWifi, Modifier.weight(1f))
                    MobileTogglePill(row, onToggleMobile, Modifier.weight(1f))
                    BackgroundTogglePill(row, onToggleBackground, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun WifiTogglePill(
    row: FirewallAppRowUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TogglePill(
        label = stringResource(R.string.firewall_toggle_wifi),
        status = stringResource(
            if (row.allowWifi) R.string.firewall_state_allowed else R.string.firewall_state_blocked,
        ),
        active = row.allowWifi,
        activeMeansAllowed = true,
        iconRes = R.drawable.ic_wifi,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun MobileTogglePill(
    row: FirewallAppRowUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TogglePill(
        label = stringResource(R.string.firewall_toggle_mobile),
        status = stringResource(
            if (row.allowMobile) R.string.firewall_state_allowed else R.string.firewall_state_blocked,
        ),
        active = row.allowMobile,
        activeMeansAllowed = true,
        iconRes = R.drawable.ic_mobile,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun BackgroundTogglePill(
    row: FirewallAppRowUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TogglePill(
        label = stringResource(R.string.firewall_toggle_background),
        status = stringResource(
            if (row.blockBackground) R.string.firewall_state_enabled else R.string.firewall_state_disabled,
        ),
        active = row.blockBackground,
        activeMeansAllowed = false,
        iconRes = null,
        iconVector = Icons.Filled.Lock,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun TogglePill(
    label: String,
    status: String,
    active: Boolean,
    activeMeansAllowed: Boolean,
    iconRes: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconVector: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val colors = statusColors
    val container by animateColorAsState(
        targetValue = when {
            activeMeansAllowed && active -> colors.successContainer
            activeMeansAllowed && !active -> colors.dangerContainer
            !activeMeansAllowed && active -> colors.dangerContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = tween(300),
        label = "pillContainer",
    )
    val content by animateColorAsState(
        targetValue = when {
            activeMeansAllowed && active -> colors.onSuccessContainer
            activeMeansAllowed && !active -> colors.onDangerContainer
            !activeMeansAllowed && active -> colors.onDangerContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(300),
        label = "pillContent",
    )
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .semantics {
                role = Role.Switch
                stateDescription = "$label: $status"
            }
            .clickable(onClick = onClick),
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (iconRes != null) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                } else if (iconVector != null) {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Spacer(Modifier.width(3.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AppIcon(row: FirewallAppRowUi) {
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
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
