package com.netpilot.app.ui.packages

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("d/M/yyyy")
private const val MB_FACTOR = 1024.0 * 1024.0
private const val GB_FACTOR = 1024.0 * 1024.0 * 1024.0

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

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onScreenResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var editorOpen by remember { mutableStateOf(false) }
    var editingPackage by remember { mutableStateOf<DataPackage?>(null) }
    var deletingPackage by remember { mutableStateOf<PackageCardUi?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.packages_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
            )

            when {
                state.isLoading && state.packages.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.packages_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                state.packages.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.packages_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = {
                            editingPackage = null
                            editorOpen = true
                        }) {
                            Text(stringResource(R.string.packages_add_first))
                        }
                    }
                }

                else -> {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.packages, key = { it.pkg.id }) { card ->
                            PackageCard(
                                card = card,
                                onEdit = {
                                    editingPackage = card.pkg
                                    editorOpen = true
                                },
                                onResetCycle = { viewModel.resetCycle(card.pkg) },
                                onDelete = { deletingPackage = card },
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        item { Spacer(Modifier.height(72.dp)) }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                editingPackage = null
                editorOpen = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = stringResource(R.string.packages_add),
            )
        }
    }

    if (editorOpen) {
        PackageEditorDialog(
            initial = editingPackage,
            onDismiss = {
                editorOpen = false
                editingPackage = null
            },
            onSuggestNetwork = viewModel::suggestCurrentNetwork,
            onSave = { name, type, identifier, limitBytes, day, alertPercent ->
                viewModel.savePackage(
                    existing = editingPackage,
                    name = name,
                    networkType = type,
                    networkIdentifier = identifier,
                    limitBytes = limitBytes,
                    cycleStartDay = day,
                    alertPercent = alertPercent,
                )
                editorOpen = false
                editingPackage = null
            },
        )
    }

    val deleteTarget = deletingPackage
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deletingPackage = null },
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
                    deletingPackage = null
                }) {
                    Text(stringResource(R.string.packages_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingPackage = null }) {
                    Text(stringResource(R.string.packages_cancel))
                }
            },
        )
    }
}

@Composable
private fun PackageCard(
    card: PackageCardUi,
    onEdit: () -> Unit,
    onResetCycle: () -> Unit,
    onDelete: () -> Unit,
) {
    val pkg = card.pkg
    val forecast = card.forecast
    val exhausted = forecast.remainingBytes <= 0L
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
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
                    val identifier = pkg.networkIdentifier.orEmpty()
                    Text(
                        text = if (identifier.isBlank()) {
                            networkLabel
                        } else {
                            stringResource(R.string.packages_network_with_id, networkLabel, identifier)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "${forecast.usedPercent.roundToLong()}%",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (exhausted) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }

            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { (forecast.usedPercent / 100.0).coerceIn(0.0, 1.0).toFloat() },
                modifier = Modifier.fillMaxWidth(),
                color = if (exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))

            Text(
                text = stringResource(
                    R.string.packages_used_of,
                    ByteFormatters.formatBytes(forecast.usedBytes),
                    ByteFormatters.formatBytes(pkg.limitBytes),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(
                    R.string.packages_remaining,
                    ByteFormatters.formatBytes(forecast.remainingBytes),
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.packages_daily_avg,
                    ByteFormatters.formatBytes(forecast.dailyAvgBytesPerDay.roundToLong()),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = expiryText(card),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.packages_renewal_day, pkg.cycleStartDay),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onEdit) {
                    Text(stringResource(R.string.packages_edit))
                }
                TextButton(onClick = onResetCycle) {
                    Text(stringResource(R.string.packages_reset_cycle))
                }
                TextButton(onClick = onDelete) {
                    Text(
                        text = stringResource(R.string.packages_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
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
    onSave: (
        name: String,
        networkType: NetworkType,
        networkIdentifier: String,
        limitBytes: Long,
        cycleStartDay: Int,
        alertPercent: Int,
    ) -> Unit,
) {
    val initialUnit = remember(initial?.id) {
        if (initial != null && initial.limitBytes < GB_FACTOR) SizeUnit.MB else SizeUnit.GB
    }
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var networkType by remember(initial?.id) {
        mutableStateOf(initial?.networkType ?: NetworkType.WIFI)
    }
    var identifier by remember(initial?.id) {
        mutableStateOf(initial?.networkIdentifier.orEmpty())
    }
    var sizeUnit by remember(initial?.id) { mutableStateOf(initialUnit) }
    var sizeValue by remember(initial?.id) {
        mutableStateOf(formatSizeValue(initial?.limitBytes, initialUnit))
    }
    var renewalDay by remember(initial?.id) {
        mutableStateOf((initial?.cycleStartDay ?: 1).toString())
    }
    var alertPercent by remember(initial?.id) {
        mutableStateOf(initialAlertPercent(initial).toString())
    }
    var errorRes by remember(initial?.id) { mutableStateOf<Int?>(null) }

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
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.packages_field_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = stringResource(R.string.packages_field_network),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = networkType == NetworkType.WIFI,
                        onClick = { networkType = NetworkType.WIFI },
                        label = { Text(stringResource(R.string.packages_network_wifi)) },
                    )
                    FilterChip(
                        selected = networkType == NetworkType.MOBILE,
                        onClick = { networkType = NetworkType.MOBILE },
                        label = { Text(stringResource(R.string.packages_network_mobile)) },
                    )
                }

                OutlinedTextField(
                    value = identifier,
                    onValueChange = { identifier = it },
                    label = { Text(stringResource(R.string.packages_field_identifier)) },
                    supportingText = { Text(stringResource(R.string.packages_identifier_note)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = {
                    val (suggestedType, suggestedId) = onSuggestNetwork()
                    if (suggestedType != null) networkType = suggestedType
                    if (suggestedId.isNotBlank()) identifier = suggestedId
                }) {
                    Text(stringResource(R.string.packages_suggest_current))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = sizeValue,
                        onValueChange = { sizeValue = it },
                        label = { Text(stringResource(R.string.packages_field_size)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = sizeUnit == SizeUnit.MB,
                        onClick = { sizeUnit = SizeUnit.MB },
                        label = { Text(stringResource(R.string.packages_unit_mb)) },
                    )
                    FilterChip(
                        selected = sizeUnit == SizeUnit.GB,
                        onClick = { sizeUnit = SizeUnit.GB },
                        label = { Text(stringResource(R.string.packages_unit_gb)) },
                    )
                }

                OutlinedTextField(
                    value = renewalDay,
                    onValueChange = { renewalDay = it },
                    label = { Text(stringResource(R.string.packages_field_renewal_day)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = alertPercent,
                    onValueChange = { alertPercent = it },
                    label = { Text(stringResource(R.string.packages_field_alert_percent)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                val error = errorRes
                if (error != null) {
                    Text(
                        text = stringResource(error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = save@{
                val cleanName = name.trim()
                val size = sizeValue.trim().replace(',', '.').toDoubleOrNull()
                val day = renewalDay.trim().toIntOrNull()
                val alert = alertPercent.trim().toIntOrNull()
                val validation = when {
                    cleanName.isEmpty() -> R.string.packages_error_name
                    size == null || size <= 0.0 -> R.string.packages_error_size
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
                onSave(
                    cleanName,
                    networkType,
                    identifier.trim(),
                    limitBytes,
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
