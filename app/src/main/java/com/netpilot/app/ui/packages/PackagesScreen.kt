package com.netpilot.app.ui.packages

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.annotation.DrawableRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
import com.netpilot.app.domain.engine.ByteTotals
import com.netpilot.app.domain.engine.PackageInputValidator
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.ui.components.AnimatedProgressBar
import com.netpilot.app.ui.components.EmptyState
import com.netpilot.app.ui.components.ErrorBanner
import com.netpilot.app.ui.components.HeroCard
import com.netpilot.app.ui.components.IconBadge
import com.netpilot.app.ui.components.IconBadgeDefaults
import com.netpilot.app.ui.components.LoadingCard
import com.netpilot.app.ui.components.NetpilotCard
import com.netpilot.app.ui.components.ScreenHeader
import com.netpilot.app.ui.theme.statusColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("d/M/yyyy")
private const val MB_FACTOR = 1024.0 * 1024.0
private const val GB_FACTOR = 1024.0 * 1024.0 * 1024.0
private const val DEFAULT_ALERT_PERCENT = 80

private enum class SizeUnit(val factor: Double) {
    MB(MB_FACTOR),
    GB(GB_FACTOR),
}

@Composable
fun PackagesScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as NetpilotApp
    val viewModel: PackagesViewModel = viewModel(
        factory = remember { PackagesViewModel.Factory(app.container) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val messageText = state.messageRes?.let { stringResource(it) }
    LaunchedEffect(state.messageRes) {
        if (messageText != null) {
            snackbarHostState.showSnackbar(messageText)
            viewModel.consumeMessage()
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

    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var editingPackageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingPackageId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editingPackage = editingPackageId?.let { id ->
        state.packages.firstOrNull { it.pkg.id == id }?.pkg
    }
    val deletingPackage = deletingPackageId?.let { id ->
        state.packages.firstOrNull { it.pkg.id == id }
    }
    val activePackages = state.packages.filter { it.pkg.isActive }
    val activeCount = activePackages.size
    val totalRemaining = ByteTotals.sumSaturated(activePackages.map { it.forecast.remainingBytes })
    val activeUsedBytes = ByteTotals.sumSaturated(activePackages.map { it.forecast.usedBytes })

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ScreenHeader(
                    title = stringResource(R.string.packages_title),
                    iconRes = R.drawable.ic_packages,
                )
            }

            item {
                AnimatedVisibility(visible = !state.hasUsageAccess) {
                    val colors = statusColors
                    NetpilotCard(containerColor = colors.warningContainer) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.packages_usage_permission_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onWarningContainer,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = { PermissionHelper.openUsageAccessSettings(context) }) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = null,
                                    tint = colors.onWarningContainer,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.dashboard_usage_permission_grant),
                                    color = colors.onWarningContainer,
                                )
                            }
                        }
                    }
                }
            }

            item {
                AnimatedVisibility(visible = state.loadError) {
                    ErrorBanner(
                        message = stringResource(R.string.common_load_error),
                        onRetry = viewModel::retryLoad,
                    )
                }
            }

            when {
                state.isLoading && state.packages.isEmpty() -> {
                    item { LoadingCard(text = stringResource(R.string.packages_loading)) }
                }

                state.packages.isEmpty() -> {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            EmptyState(
                                text = stringResource(R.string.packages_empty),
                                iconRes = R.drawable.ic_packages,
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = {
                                editingPackageId = null
                                editorOpen = true
                            }) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.packages_add_first))
                            }
                        }
                    }
                }

                else -> {
                    item {
                        PackagesSummaryHero(
                            totalCount = state.packages.size,
                            activeCount = activeCount,
                            totalRemaining = totalRemaining,
                            activeUsedBytes = activeUsedBytes,
                            displayUnit = state.displayUnit,
                        )
                    }
                    items(
                        items = state.packages,
                        key = { it.pkg.id },
                        contentType = { "package" },
                    ) { card ->
                        PackageCard(
                            card = card,
                            displayUnit = state.displayUnit,
                            onEdit = {
                                editingPackageId = card.pkg.id
                                editorOpen = true
                            },
                            onResetCycle = { viewModel.resetCycle(card.pkg) },
                            onDelete = { deletingPackageId = card.pkg.id },
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                editingPackageId = null
                editorOpen = true
            },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = stringResource(R.string.packages_add),
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = 88.dp),
        )
    }

    if (editorOpen && (editingPackageId == null || editingPackage != null)) {
        PackageEditorDialog(
            initial = editingPackage,
            onDismiss = {
                editorOpen = false
                editingPackageId = null
            },
            onSuggestNetwork = viewModel::suggestCurrentNetwork,
            onIdentifierForNetwork = viewModel::identifierForNetwork,
            onSave = { name, type, identifier, limitBytes, initialUsedBytes, day, alertPercent ->
                viewModel.savePackage(
                    existing = editingPackage,
                    name = name,
                    networkType = type,
                    networkIdentifier = identifier,
                    limitBytes = limitBytes,
                    initialUsedBytes = initialUsedBytes,
                    cycleStartDay = day,
                    alertPercent = alertPercent,
                )
                editorOpen = false
                editingPackageId = null
            },
        )
    }

    val deleteTarget = deletingPackage
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deletingPackageId = null },
            title = { Text(stringResource(R.string.packages_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.packages_delete_confirm_body,
                        deleteTarget.pkg.name,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePackage(deleteTarget.pkg.id)
                    deletingPackageId = null
                }) {
                    Text(stringResource(R.string.packages_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingPackageId = null }) {
                    Text(stringResource(R.string.packages_cancel))
                }
            },
        )
    }
}

@Composable
private fun PackagesSummaryHero(
    totalCount: Int,
    activeCount: Int,
    totalRemaining: Long,
    activeUsedBytes: Long,
    displayUnit: DisplayUnit,
) {
    HeroCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                resId = R.drawable.ic_packages,
                containerColor = Color.White.copy(alpha = 0.14f),
                contentColor = Color.White.copy(alpha = 0.85f),
                size = IconBadgeDefaults.HeroSize,
                iconSize = IconBadgeDefaults.HeroIconSize,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.packages_summary_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                Text(
                    text = stringResource(R.string.packages_active_count, activeCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f),
                )
            }
            Text(
                text = stringResource(R.string.packages_total_count, totalCount),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.85f),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.packages_total_remaining),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.75f),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = ByteFormatters.formatBytes(totalRemaining, displayUnit),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White,
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.packages_usage_total),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.90f),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = ByteFormatters.formatBytes(activeUsedBytes, displayUnit),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun PackageCard(
    card: PackageCardUi,
    displayUnit: DisplayUnit,
    onEdit: () -> Unit,
    onResetCycle: () -> Unit,
    onDelete: () -> Unit,
) {
    val pkg = card.pkg
    val forecast = card.forecast
    val exhausted = forecast.remainingBytes <= 0L
    val usedPercent = if (forecast.usedPercent.isFinite()) {
        forecast.usedPercent.coerceAtLeast(0.0)
    } else {
        0.0
    }
    val colors = statusColors
    // The first threshold the user chose is when the card starts warning them.
    val alertThreshold = pkg.alertThresholds
        .filter { it in 1..100 }
        .minOrNull()
        ?: DEFAULT_ALERT_PERCENT
    val barColor by animateColorAsState(
        targetValue = when {
            exhausted -> colors.danger
            usedPercent >= alertThreshold -> colors.warning
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(350),
        label = "packageCardBar",
    )
    val networkIcon = if (pkg.networkType == NetworkType.WIFI) R.drawable.ic_wifi else R.drawable.ic_mobile
    NetpilotCard(modifier = Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.Top) {
            IconBadge(resId = networkIcon)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = pkg.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                val networkLabel = stringResource(
                    if (pkg.networkType == NetworkType.WIFI) {
                        R.string.packages_network_wifi
                    } else {
                        R.string.packages_network_mobile
                    },
                )
                val identifier = card.networkDisplayName
                Text(
                    text = if (identifier.isBlank()) {
                        stringResource(
                            if (pkg.networkType == NetworkType.WIFI) {
                                R.string.packages_network_all_wifi
                            } else {
                                R.string.packages_network_all_mobile
                            },
                        )
                    } else {
                        stringResource(R.string.packages_network_with_id, networkLabel, identifier)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "${usedPercent.roundToLong()}%",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = barColor,
            )
        }

        Spacer(Modifier.height(12.dp))
        AnimatedProgressBar(
            progress = (usedPercent / 100.0).toFloat(),
            color = barColor,
        )
        Spacer(Modifier.height(10.dp))

        InfoLine(
            iconRes = R.drawable.ic_packages,
            text = stringResource(
                R.string.packages_used_of,
                ByteFormatters.formatBytes(forecast.usedBytes, displayUnit),
                ByteFormatters.formatBytes(pkg.limitBytes, displayUnit),
            ),
        )
        InfoLine(
            icon = Icons.Filled.CheckCircle,
            text = stringResource(
                R.string.packages_remaining,
                ByteFormatters.formatBytes(forecast.remainingBytes, displayUnit),
            ),
            color = if (exhausted) colors.danger else MaterialTheme.colorScheme.onSurface,
            bold = true,
        )
        InfoLine(
            iconRes = R.drawable.ic_monitor,
            text = stringResource(
                R.string.packages_daily_avg,
                ByteFormatters.formatBytes(forecast.dailyAvgBytesPerDay.roundToLong(), displayUnit),
            ),
        )
        InfoLine(icon = Icons.Filled.DateRange, text = expiryText(card))
        InfoLine(
            icon = Icons.Filled.Refresh,
            text = stringResource(R.string.packages_renewal_day, pkg.cycleStartDay),
        )

        Spacer(Modifier.height(6.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextButton(
                onClick = onEdit,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.packages_edit))
            }
            TextButton(
                onClick = onResetCycle,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.packages_reset_cycle))
            }
            TextButton(
                onClick = onDelete,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.danger,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.packages_delete),
                    color = colors.danger,
                )
            }
        }
    }
}

@Composable
private fun InfoLine(
    text: String,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    bold: Boolean = false,
    icon: ImageVector? = null,
    @DrawableRes iconRes: Int? = null,
) {
    Row(
        modifier = Modifier.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val iconTint = if (bold) color else MaterialTheme.colorScheme.onSurfaceVariant
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(15.dp),
            )
        } else if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(15.dp),
            )
        }
        Spacer(Modifier.width(7.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            color = color,
        )
    }
}

@Composable
private fun expiryText(card: PackageCardUi): String {
    val forecast = card.forecast
    val daysLeft = forecast.estimatedDaysLeft
    return when {
        forecast.remainingBytes <= 0L -> stringResource(R.string.packages_exhausted)
        daysLeft == null -> stringResource(R.string.packages_no_usage_yet)
        forecast.willLastUntilRenewal -> stringResource(
            R.string.packages_lasts_until_renewal,
            forecast.cycleEndDate.format(dateFormatter),
        )
        else -> {
            val endDate: LocalDate = card.today.plusDays(daysLeft.toLong())
            stringResource(
                R.string.packages_expected_expiry,
                daysLeft,
                endDate.format(dateFormatter),
            )
        }
    }
}

@Composable
private fun PackageEditorDialog(
    initial: DataPackage?,
    onDismiss: () -> Unit,
    onSuggestNetwork: () -> Pair<NetworkType?, String>,
    onIdentifierForNetwork: (NetworkType) -> String,
    onSave: (
        name: String,
        networkType: NetworkType,
        networkIdentifier: String,
        limitBytes: Long,
        initialUsedBytes: Long,
        cycleStartDay: Int,
        alertPercent: Int,
    ) -> Unit,
) {
    val initialUnit = remember(initial?.id) {
        if (initial != null && initial.limitBytes < GB_FACTOR) SizeUnit.MB else SizeUnit.GB
    }
    var name by rememberSaveable(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var networkType by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.networkType ?: NetworkType.WIFI)
    }
    var linkToNetwork by rememberSaveable(initial?.id) {
        mutableStateOf(initial == null || !initial.networkIdentifier.isNullOrBlank())
    }
    var identifier by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.networkIdentifier.orEmpty())
    }
    var sizeUnit by rememberSaveable(initial?.id) { mutableStateOf(initialUnit) }
    var sizeValue by rememberSaveable(initial?.id) {
        mutableStateOf(formatSizeValue(initial?.limitBytes, initialUnit))
    }
    var initialUsedValue by rememberSaveable(initial?.id) { mutableStateOf("") }
    var renewalDay by rememberSaveable(initial?.id) {
        mutableStateOf((initial?.cycleStartDay ?: 1).toString())
    }
    var alertPercent by rememberSaveable(initial?.id) {
        mutableStateOf(initialAlertPercent(initial).toString())
    }
    var errorRes by rememberSaveable(initial?.id) { mutableStateOf<Int?>(null) }
    val dialogContext = LocalContext.current
    val suggestPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && linkToNetwork) {
            val suggestedId = onIdentifierForNetwork(networkType)
            if (suggestedId.isNotBlank()) identifier = suggestedId
        }
    }

    fun requestIdentifierIfNeeded() {
        if (!linkToNetwork) return
        val currentId = onIdentifierForNetwork(networkType)
        if (currentId.isNotBlank()) {
            identifier = currentId
            return
        }
        val needed = when (networkType) {
            NetworkType.WIFI -> Manifest.permission.ACCESS_FINE_LOCATION
            NetworkType.MOBILE -> Manifest.permission.READ_PHONE_STATE
        }
        if (dialogContext.checkSelfPermission(needed) != PackageManager.PERMISSION_GRANTED) {
            suggestPermissionLauncher.launch(needed)
        }
    }

    // Switching MB/GB re-expresses the typed numbers in the new unit instead of
    // silently reinterpreting them (500 MB must not become 500 GB).
    fun selectUnit(unit: SizeUnit) {
        if (unit == sizeUnit) return
        PackageInputValidator.convertSizeText(sizeValue, sizeUnit.factor, unit.factor)
            ?.let { sizeValue = it }
        PackageInputValidator.convertSizeText(initialUsedValue, sizeUnit.factor, unit.factor)
            ?.let { initialUsedValue = it }
        sizeUnit = unit
    }

    LaunchedEffect(initial?.id) {
        if (initial == null && identifier.isBlank()) {
            val (suggestedType, suggestedId) = onSuggestNetwork()
            if (suggestedType != null) networkType = suggestedType
            if (suggestedId.isNotBlank()) {
                identifier = suggestedId
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.packages_dialog_add_title else R.string.packages_dialog_edit_title,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        errorRes = null
                    },
                    label = { Text(stringResource(R.string.packages_field_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = stringResource(R.string.packages_field_network),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = networkType == NetworkType.WIFI,
                        onClick = {
                            if (networkType != NetworkType.WIFI) {
                                networkType = NetworkType.WIFI
                                errorRes = null
                                if (linkToNetwork) {
                                    identifier = ""
                                    requestIdentifierIfNeeded()
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.packages_network_wifi)) },
                    )
                    FilterChip(
                        selected = networkType == NetworkType.MOBILE,
                        onClick = {
                            if (networkType != NetworkType.MOBILE) {
                                networkType = NetworkType.MOBILE
                                errorRes = null
                                if (linkToNetwork) {
                                    identifier = ""
                                    requestIdentifierIfNeeded()
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.packages_network_mobile)) },
                    )
                }

                Text(
                    text = stringResource(R.string.packages_link_title),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = linkToNetwork,
                        onClick = {
                            if (!linkToNetwork) {
                                linkToNetwork = true
                                errorRes = null
                                requestIdentifierIfNeeded()
                            }
                        },
                        label = { Text(stringResource(R.string.packages_link_this_network)) },
                    )
                    FilterChip(
                        selected = !linkToNetwork,
                        onClick = {
                            if (linkToNetwork) {
                                linkToNetwork = false
                                errorRes = null
                            }
                        },
                        label = {
                            Text(
                                stringResource(
                                    if (networkType == NetworkType.WIFI) {
                                        R.string.packages_link_all_wifi
                                    } else {
                                        R.string.packages_link_all_mobile
                                    },
                                ),
                            )
                        },
                    )
                }

                if (linkToNetwork) {
                    OutlinedTextField(
                        value = identifier,
                        onValueChange = {
                            identifier = it
                            errorRes = null
                        },
                        label = { Text(stringResource(R.string.packages_field_identifier)) },
                        supportingText = { Text(stringResource(R.string.packages_identifier_note)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = { requestIdentifierIfNeeded() }) {
                        Text(stringResource(R.string.packages_suggest_current))
                    }
                }

                @OptIn(ExperimentalLayoutApi::class)
                val useCompactSizeRow = LocalDensity.current.fontScale >= 1.3f
                if (useCompactSizeRow) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = sizeValue,
                            onValueChange = {
                                sizeValue = it
                                errorRes = null
                            },
                            label = { Text(stringResource(R.string.packages_field_size)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = sizeUnit == SizeUnit.MB,
                                onClick = { selectUnit(SizeUnit.MB) },
                                label = { Text(stringResource(R.string.packages_unit_mb)) },
                            )
                            FilterChip(
                                selected = sizeUnit == SizeUnit.GB,
                                onClick = { selectUnit(SizeUnit.GB) },
                                label = { Text(stringResource(R.string.packages_unit_gb)) },
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = sizeValue,
                            onValueChange = {
                                sizeValue = it
                                errorRes = null
                            },
                            label = { Text(stringResource(R.string.packages_field_size)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = sizeUnit == SizeUnit.MB,
                            onClick = { selectUnit(SizeUnit.MB) },
                            label = { Text(stringResource(R.string.packages_unit_mb)) },
                        )
                        FilterChip(
                            selected = sizeUnit == SizeUnit.GB,
                            onClick = { selectUnit(SizeUnit.GB) },
                            label = { Text(stringResource(R.string.packages_unit_gb)) },
                        )
                    }
                }

                if (initial == null) {
                    OutlinedTextField(
                        value = initialUsedValue,
                        onValueChange = {
                            initialUsedValue = it
                            errorRes = null
                        },
                        label = { Text(stringResource(R.string.packages_field_initial_used)) },
                        supportingText = { Text(stringResource(R.string.packages_initial_used_note)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                OutlinedTextField(
                    value = renewalDay,
                    onValueChange = {
                        renewalDay = it
                        errorRes = null
                    },
                    label = { Text(stringResource(R.string.packages_field_renewal_day)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = alertPercent,
                    onValueChange = {
                        alertPercent = it
                        errorRes = null
                    },
                    label = { Text(stringResource(R.string.packages_field_alert_percent)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                val error = errorRes
                if (error != null) {
                    ErrorBanner(message = stringResource(error))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = save@{
                val cleanName = name.trim()
                val cleanIdentifier = if (linkToNetwork) identifier.trim() else ""
                val size = sizeValue.trim().replace(',', '.').toDoubleOrNull()
                val initialUsedText = initialUsedValue.trim()
                val initialUsedParsed = initialUsedText.replace(',', '.').toDoubleOrNull()
                val day = renewalDay.trim().toIntOrNull()
                val alert = alertPercent.trim().toIntOrNull()
                val validation = when {
                    cleanName.isEmpty() -> R.string.packages_error_name
                    linkToNetwork && cleanIdentifier.isEmpty() -> R.string.packages_error_identifier
                    !PackageInputValidator.isValidPositiveSize(size) -> R.string.packages_error_size
                    initial == null && initialUsedText.isNotEmpty() &&
                        (initialUsedParsed == null || !PackageInputValidator.isValidInitialUsed(initialUsedParsed)) ->
                        R.string.packages_error_initial_used
                    day == null || day !in 1..31 -> R.string.packages_error_day
                    alert == null || alert !in 1..100 -> R.string.packages_error_alert
                    else -> null
                }
                errorRes = validation
                if (validation != null) return@save
                val safeSize = size ?: return@save
                val safeDay = day ?: return@save
                val safeAlert = alert ?: return@save
                val limitBytes = (safeSize * sizeUnit.factor).roundToLong().coerceAtLeast(1L)
                val initialUsedBytes = if (initial == null) {
                    val safeInitialUsed = initialUsedParsed ?: 0.0
                    PackageInputValidator.clampInitialUsed(
                        (safeInitialUsed * sizeUnit.factor).roundToLong(),
                        limitBytes,
                    )
                } else {
                    PackageInputValidator.clampInitialUsed(
                        initial?.initialUsedBytes ?: 0L,
                        limitBytes,
                    )
                }
                onSave(
                    cleanName,
                    networkType,
                    cleanIdentifier,
                    limitBytes,
                    initialUsedBytes,
                    safeDay,
                    safeAlert,
                )
            }) {
                Text(stringResource(R.string.packages_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.packages_cancel))
            }
        },
    )
}

private fun initialAlertPercent(pkg: DataPackage?): Int {
    if (pkg == null) return 80
    val thresholds = pkg.alertThresholds
    return thresholds.firstOrNull { it in 1..99 }
        ?: thresholds.firstOrNull { it in 1..100 }
        ?: 80
}

private fun formatSizeValue(limitBytes: Long?, unit: SizeUnit): String {
    if (limitBytes == null || limitBytes <= 0L) return ""
    val value = limitBytes / unit.factor
    val formatted = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    return formatted
}
