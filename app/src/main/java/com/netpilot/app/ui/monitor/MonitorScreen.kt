package com.netpilot.app.ui.monitor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.netpilot.app.domain.engine.ByteFormatters
import com.netpilot.app.domain.engine.RelativeTimeAr
import com.netpilot.app.domain.model.AppCategory
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.ui.components.AnimatedProgressBar
import com.netpilot.app.ui.components.CategoryFilterRow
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
import com.netpilot.app.ui.theme.statusColors
import kotlin.math.roundToInt

@Composable
fun MonitorScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as NetpilotApp
    val viewModel: MonitorViewModel = viewModel(
        factory = remember { MonitorViewModel.Factory(app.container) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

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

    MonitorContent(
        state = state,
        onGrantPermission = { PermissionHelper.openUsageAccessSettings(context) },
        onRefresh = viewModel::onScreenResumed,
        onNetworkFilter = viewModel::setNetworkFilter,
        onRange = viewModel::setRange,
        onQuery = viewModel::setQuery,
        onSortMode = viewModel::setSortMode,
        onCategory = viewModel::setCategory,
        onToggleBackgroundBlock = viewModel::toggleBackgroundBlock,
    )
}

@Composable
private fun MonitorContent(
    state: MonitorUiState,
    onGrantPermission: () -> Unit,
    onRefresh: () -> Unit,
    onNetworkFilter: (MonitorNetworkFilter) -> Unit,
    onRange: (MonitorRange) -> Unit,
    onQuery: (String) -> Unit,
    onSortMode: (MonitorSortMode) -> Unit,
    onCategory: (AppCategory?) -> Unit,
    onToggleBackgroundBlock: (String, Int, Boolean) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            val refreshRotation = remember { Animatable(0f) }
            LaunchedEffect(state.isLoading) {
                if (state.isLoading) {
                    refreshRotation.snapTo(0f)
                    refreshRotation.animateTo(360f, tween(durationMillis = 800))
                }
            }
            ScreenHeader(
                title = stringResource(R.string.monitor_title),
                icon = Icons.AutoMirrored.Filled.List,
                action = {
                    HeaderIconButton(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.monitor_refresh),
                        onClick = onRefresh,
                        iconModifier = Modifier.rotate(refreshRotation.value),
                    )
                },
            )
        }

        item {
            AnimatedVisibility(visible = !state.hasUsageAccess) {
                PermissionCard(onGrant = onGrantPermission)
            }
        }

        item { SummaryCard(state) }

        item {
            FiltersCard(
                state = state,
                onNetworkFilter = onNetworkFilter,
                onRange = onRange,
                onQuery = onQuery,
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.sortMode == MonitorSortMode.TOTAL_USAGE,
                    onClick = { onSortMode(MonitorSortMode.TOTAL_USAGE) },
                    label = { Text(stringResource(R.string.monitor_mode_total)) },
                )
                FilterChip(
                    selected = state.sortMode == MonitorSortMode.BACKGROUND_DRAINERS,
                    onClick = { onSortMode(MonitorSortMode.BACKGROUND_DRAINERS) },
                    label = { Text(stringResource(R.string.monitor_mode_drainers)) },
                )
            }
        }

        item {
            CategoryFilterRow(
                selected = state.selectedCategory,
                onSelect = onCategory,
            )
        }

        item {
            SectionHeader(
                title = stringResource(
                    if (state.sortMode == MonitorSortMode.BACKGROUND_DRAINERS) {
                        R.string.monitor_mode_drainers
                    } else {
                        R.string.monitor_list_title
                    },
                ),
                icon = Icons.AutoMirrored.Filled.List,
            )
        }

        item {
            AnimatedVisibility(visible = state.loadError) {
                ErrorBanner(
                    message = stringResource(R.string.common_load_error),
                    onRetry = onRefresh,
                )
            }
        }

        when {
            state.isLoading && state.items.isEmpty() -> {
                item { LoadingCard(text = stringResource(R.string.monitor_loading)) }
            }

            state.sortMode == MonitorSortMode.BACKGROUND_DRAINERS -> {
                if (state.drainers.isEmpty()) {
                    item {
                        NetpilotCard {
                            EmptyState(
                                text = stringResource(R.string.monitor_drainers_empty),
                                icon = Icons.Filled.Info,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                    }
                } else {
                    items(
                        items = state.drainers,
                        key = { "drainer_${it.packageName}" },
                        contentType = { "drainer" },
                    ) { row ->
                        BackgroundDrainerRow(
                            row = row,
                            unit = state.displayUnit,
                            onToggleBlock = {
                                onToggleBackgroundBlock(row.packageName, row.uid, row.isSystemApp)
                            },
                        )
                    }
                }
            }

            state.items.isEmpty() -> {
                item {
                    NetpilotCard {
                        EmptyState(
                            text = stringResource(R.string.monitor_empty),
                            icon = Icons.Filled.Info,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                }
            }

            else -> {
                items(
                    items = state.items,
                    key = { it.key },
                    contentType = { "usage" },
                ) { row ->
                    AppUsageRow(row = row, unit = state.displayUnit, nowMs = state.nowMs)
                }
            }
        }
    }
}

@Composable
private fun PermissionCard(onGrant: () -> Unit) {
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
                    text = stringResource(R.string.monitor_permission_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onWarningContainer,
                )
                Text(
                    text = stringResource(R.string.monitor_permission_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onWarningContainer.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = onGrant) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.monitor_grant_permission))
        }
    }
}

@Composable
private fun SummaryCard(state: MonitorUiState) {
    HeroCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                resId = R.drawable.ic_download,
                containerColor = Color.White.copy(alpha = 0.14f),
                contentColor = Color.White.copy(alpha = 0.85f),
                size = IconBadgeDefaults.HeroSize,
                iconSize = IconBadgeDefaults.HeroIconSize,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.monitor_speed_now),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.90f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
        ) {
            SpeedValue(
                label = stringResource(R.string.monitor_download),
                value = ByteFormatters.formatSpeed(state.speedRxBytesPerSec),
                modifier = Modifier.weight(1f),
            )
            SpeedValue(
                label = stringResource(R.string.monitor_upload),
                value = ByteFormatters.formatSpeed(state.speedTxBytesPerSec),
                modifier = Modifier.weight(1f),
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 14.dp),
            color = Color.White.copy(alpha = 0.15f),
        )

        Text(
            text = stringResource(R.string.monitor_period_total),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.90f),
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = ByteFormatters.formatBytes(state.totalBytes, state.displayUnit),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.weight(1f),
            )
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_download),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = ByteFormatters.formatBytes(state.totalRxBytes, state.displayUnit),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_upload),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = ByteFormatters.formatBytes(state.totalTxBytes, state.displayUnit),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.90f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
    }
}

@Composable
private fun FiltersCard(
    state: MonitorUiState,
    onNetworkFilter: (MonitorNetworkFilter) -> Unit,
    onRange: (MonitorRange) -> Unit,
    onQuery: (String) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val expandedStateText = stringResource(
        if (expanded) R.string.firewall_state_enabled else R.string.firewall_state_disabled,
    )
    NetpilotCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics { stateDescription = expandedStateText }
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(
                imageVector = Icons.Filled.Search,
                size = IconBadgeDefaults.SectionSize,
                iconSize = IconBadgeDefaults.SectionIconSize,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.monitor_filters_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQuery,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.monitor_search_hint)) },
                    leadingIcon = {
                        Icon(imageVector = Icons.Filled.Search, contentDescription = null)
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(4.dp))
                FilterLabel(stringResource(R.string.monitor_network_label))
                NetworkFilterRow(state.networkFilter, onNetworkFilter)
                FilterLabel(stringResource(R.string.monitor_range_label))
                RangeRow(state.range, onRange)
            }
        }
    }
}

@Composable
private fun FilterLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
    )
}

@Composable
private fun NetworkFilterRow(
    selected: MonitorNetworkFilter,
    onSelect: (MonitorNetworkFilter) -> Unit,
) {
    val options = listOf(
        Triple(MonitorNetworkFilter.ALL, stringResource(R.string.monitor_network_all), null),
        Triple(MonitorNetworkFilter.WIFI, stringResource(R.string.monitor_network_wifi), R.drawable.ic_wifi),
        Triple(MonitorNetworkFilter.MOBILE, stringResource(R.string.monitor_network_mobile), R.drawable.ic_mobile),
    )
    ChipRow {
        options.forEach { (option, label, iconRes) ->
            FilterChip(
                selected = selected == option,
                onClick = { onSelect(option) },
                label = { Text(label) },
                leadingIcon = if (iconRes != null) {
                    {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun RangeRow(selected: MonitorRange, onSelect: (MonitorRange) -> Unit) {
    val options = listOf(
        MonitorRange.HOUR to stringResource(R.string.monitor_range_hour),
        MonitorRange.DAY to stringResource(R.string.monitor_range_day),
        MonitorRange.WEEK to stringResource(R.string.monitor_range_week),
        MonitorRange.MONTH to stringResource(R.string.monitor_range_month),
        MonitorRange.CURRENT_CYCLE to stringResource(R.string.monitor_range_cycle),
    )
    ChipRow {
        options.forEach { (option, label) ->
            FilterChip(
                selected = selected == option,
                onClick = { onSelect(option) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppUsageRow(row: MonitorAppRow, unit: DisplayUnit, nowMs: Long) {
    val lastConnected = remember(row.lastConnectedAt, nowMs) {
        RelativeTimeAr.format(row.lastConnectedAt, nowMs)
    }
    val colors = statusColors
    val backgroundHigh = row.backgroundBytes > row.foregroundBytes && row.backgroundBytes > 0L
    NetpilotCard(
        modifier = Modifier.animateContentSize(),
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(icon = row.icon, label = row.label)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = row.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (row.isSystemApp) {
                        TagBadge(text = stringResource(R.string.monitor_badge_system))
                    }
                    if (row.isCloned) {
                        TagBadge(text = stringResource(R.string.monitor_badge_cloned))
                    }
                    if (row.isDeleted) {
                        TagBadge(text = stringResource(R.string.monitor_badge_deleted))
                    }
                }
                if (row.hasAnomaly) {
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = colors.warning,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.monitor_badge_anomaly),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.warning,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = ByteFormatters.formatBytes(row.totalBytes, unit),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(10.dp))
        AnimatedProgressBar(
            progress = row.progress,
            height = 7.dp,
            color = if (row.hasAnomaly) colors.warning else MaterialTheme.colorScheme.primary,
        )

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "${stringResource(R.string.monitor_foreground)}: " +
                    ByteFormatters.formatBytes(row.foregroundBytes, unit),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${stringResource(R.string.monitor_background)}: " +
                    ByteFormatters.formatBytes(row.backgroundBytes, unit),
                style = MaterialTheme.typography.bodySmall,
                color = if (backgroundHigh) colors.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (backgroundHigh) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (lastConnected != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = lastConnected,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackgroundDrainerRow(
    row: MonitorDrainerRow,
    unit: DisplayUnit,
    onToggleBlock: () -> Unit,
) {
    val colors = statusColors
    val percentInt = row.backgroundPercent.roundToInt().coerceIn(0, 100)
    NetpilotCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(icon = row.icon, label = row.label)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    if (row.isSystemApp) {
                        TagBadge(
                            text = stringResource(R.string.monitor_badge_system),
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (row.isCloned) {
                        TagBadge(text = stringResource(R.string.monitor_badge_cloned))
                    }
                    Text(
                        text = stringResource(R.string.monitor_drainer_percent, percentInt),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (percentInt >= 50) colors.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = ByteFormatters.formatBytes(row.backgroundBytes, unit),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = colors.warning,
            )
        }

        Spacer(Modifier.height(10.dp))
        AnimatedProgressBar(
            progress = (row.backgroundPercent / 100.0).coerceIn(0.0, 1.0).toFloat(),
            height = 7.dp,
            color = colors.warning,
        )

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            if (row.blockableInFirewall) {
                if (row.isBlockedInBackground) {
                    OutlinedButton(onClick = onToggleBlock) {
                        Text(stringResource(R.string.monitor_drainer_allow))
                    }
                } else {
                    FilledTonalButton(onClick = onToggleBlock) {
                        Text(stringResource(R.string.monitor_drainer_block))
                    }
                }
            } else {
                Text(
                    text = stringResource(
                        when {
                            row.isDeleted -> R.string.monitor_badge_deleted
                            row.isCloned -> R.string.monitor_badge_cloned
                            else -> R.string.monitor_drainer_system_exempt
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AppIcon(icon: androidx.compose.ui.graphics.ImageBitmap?, label: String) {
    val shape = RoundedCornerShape(IconBadgeDefaults.AppIconCorner)
    val size = IconBadgeDefaults.AppIconSize
    if (icon != null) {
        Image(
            bitmap = icon,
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
                text = label.take(1),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
