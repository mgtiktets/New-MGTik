@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.dbbackup.*
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.rememberIsOnline
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.DbBackupUiState
import ps.mgtik.hotspot.ui.viewmodel.DbBackupViewModel
import ps.mgtik.hotspot.ui.viewmodel.Notice
import ps.mgtik.hotspot.ui.viewmodel.UiNotice
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** S38 - User Manager ← Database Backup & Maintenance: دورة حياة قاعدة بيانات User Manager (نسخ، جدولة، رفع، استعادة، صيانة). */
@Composable
fun S38_UmDatabaseScreen(
    onBack: () -> Unit,
    /** true = مضمَّنة كتبويب «User Manager» داخل وحدة Backup: الشريط العلوي والتنقل للمركز، وتبقى هنا أزرار السجل والإعدادات فقط. */
    embedded: Boolean = false,
    viewModel: DbBackupViewModel = hiltViewModel()
) {
    val s by viewModel.ui.collectAsState()
    val isOnline by rememberIsOnline()
    val snackbar = remember { SnackbarHostState() }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = exportId
        if (uri != null && id != null) viewModel.exportTo(id, uri)
        exportId = null
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFrom(uri)
    }

    val noticeText = s.notice?.let { noticeMessage(it) }
    LaunchedEffect(s.notice) {
        if (noticeText != null) { snackbar.showSnackbar(noticeText); viewModel.consumeNotice() }
    }

    val busy = s.active != null
    val connected = s.connection == RouterConnectionState.CONNECTED
    val selectedRecords = s.backups.filter { it.id in s.selected }

    Scaffold(
        topBar = {
            if (embedded) {
                Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.umdb_title), Modifier.weight(1f).padding(start = Dimens.SpaceSM), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ps.mgtik.hotspot.ui.designsystem.MgtikIconButton(icon = Icons.Default.History, contentDescription = stringResource(R.string.umdb_history), onClick = { showHistory = true })
                    ps.mgtik.hotspot.ui.designsystem.MgtikIconButton(icon = Icons.Default.Settings, contentDescription = stringResource(R.string.umdb_settings), onClick = { showSettings = true })
                }
            } else MgtikTopAppBar(
                title = { Text(stringResource(R.string.umdb_title)) },
                navigationIcon = { ps.mgtik.hotspot.ui.designsystem.MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.umdb_back), onClick = onBack) },
                actions = {
                    IconButton(onClick = { showHistory = true }) { Icon(Icons.Default.History, stringResource(R.string.umdb_history)) }
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, stringResource(R.string.umdb_settings)) }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            if (!isOnline) item(key = "offline") { MgtikOfflineBanner() }
            item(key = "overview") { OverviewCard(s, onRefresh = viewModel::refresh) }
            item(key = "actions") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Button(onClick = viewModel::createBackup, enabled = connected && !busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Backup, null); Text(stringResource(R.string.umdb_create_now), Modifier.padding(start = Dimens.SpaceSM), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = { showSettings = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Schedule, null); Text(stringResource(R.string.umdb_schedule), Modifier.padding(start = Dimens.SpaceSM), maxLines = 1)
                    }
                }
            }
            item(key = "import") {
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.UploadFile, null); Text(stringResource(R.string.umdb_import), Modifier.padding(start = Dimens.SpaceSM))
                }
            }
            item(key = "stats") { StatsCard(s) }
            s.active?.let { a -> item(key = "progress") { ProgressCard(a) } }

            item(key = "timeline_header") {
                Text(stringResource(R.string.umdb_timeline), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (s.selected.isNotEmpty()) item(key = "bulk") {
                BulkBar(
                    count = s.selected.size, busy = busy, connected = connected, single = s.selected.size == 1,
                    onUpload = viewModel::uploadSelected,
                    onRestore = { selectedRecords.firstOrNull()?.let { viewModel.requestRestore(it.id) } },
                    onExport = { selectedRecords.firstOrNull()?.let { exportId = it.id; exportLauncher.launch(it.name + ".umb") } },
                    onDelete = viewModel::requestDelete,
                    onClear = viewModel::clearSelection
                )
            }
            if (s.backups.isEmpty()) item(key = "empty") {
                MgtikEmptyStateWithAction(
                    icon = Icons.Default.Backup, title = stringResource(R.string.umdb_empty), hint = stringResource(R.string.umdb_empty_hint),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            val today = LocalDate.now(); val zone = ZoneId.systemDefault()
            var lastGroup = -1
            s.backups.forEach { b ->
                val d = Instant.ofEpochMilli(b.createdAtMillis).atZone(zone).toLocalDate()
                val group = when { d == today -> 0; d == today.minusDays(1) -> 1; else -> 2 }
                if (group != lastGroup) {
                    lastGroup = group
                    item(key = "group_$group") {
                        Text(
                            stringResource(when (group) { 0 -> R.string.umdb_today; 1 -> R.string.umdb_yesterday; else -> R.string.umdb_previous }),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                item(key = b.id) { BackupRow(b, checked = b.id in s.selected, enabled = !busy) { viewModel.toggle(b.id) } }
            }

            item(key = "maintenance") { MaintenanceCard(s, busy, connected, viewModel::optimize, viewModel::healthCheck) }
            item(key = "ftp_note") {
                Text(stringResource(R.string.umdb_ftp_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (showSettings) SettingsSheet(s.settings, onUpdate = viewModel::updateSettings, onDismiss = { showSettings = false })
    if (showHistory) HistorySheet(s.operations, onDismiss = { showHistory = false })

    s.restoreConfirm?.let { c ->
        var understood by remember(c.record.id) { mutableStateOf(false) }
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(R.string.umdb_restore_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Text(c.record.name, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.umdb_restore_info, formatDate(c.record.createdAtMillis), c.record.routerOsVersion.ifBlank { "?" }, c.record.generation?.name ?: "?"))
                    if (c.blockedCode != null) {
                        Text(stringResource(umDbErrorRes(c.blockedCode)), color = MaterialTheme.colorScheme.error)
                    } else {
                        c.warnings.forEach { w -> Text("• " + stringResource(warningRes(w)), style = MaterialTheme.typography.bodySmall) }
                        Text(stringResource(R.string.umdb_restore_warning), color = MaterialTheme.colorScheme.error)
                        Text(stringResource(R.string.umdb_restore_safety_note), style = MaterialTheme.typography.bodySmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = understood, onCheckedChange = { understood = it })
                            Text(stringResource(R.string.umdb_restore_understand))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::confirmRestore, enabled = understood && c.blockedCode == null) { Text(stringResource(R.string.umdb_restore_confirm)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }
    s.overwriteConfirm?.let { c ->
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(R.string.umdb_overwrite_title)) },
            text = { Text(stringResource(R.string.umdb_overwrite_body, c.names.joinToString(", "))) },
            confirmButton = { TextButton(onClick = viewModel::confirmOverwrite) { Text(stringResource(R.string.umdb_overwrite_confirm)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }
    if (s.deleteConfirm) {
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(R.string.umdb_delete_title)) },
            text = { Text(stringResource(R.string.umdb_delete_body, s.selected.size)) },
            confirmButton = { TextButton(onClick = viewModel::confirmDelete) { Text(stringResource(R.string.umdb_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }
    s.health?.let { h ->
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(R.string.umdb_health_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    h.items.forEach { i -> Text((if (i.ok) "✔ " else "✖ ") + stringResource(healthRes(i.key)) + "  " + i.detail, style = MaterialTheme.typography.bodySmall) }
                    Text(stringResource(R.string.umdb_health_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.umdb_close)) } }
        )
    }
}

// ───────────────────────── مكوّنات ─────────────────────────

@Composable
private fun OverviewCard(s: DbBackupUiState, onRefresh: () -> Unit) {
    val ctx = LocalContext.current
    val probe = s.probe
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.umdb_overview), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val connText = when (s.connection) {
                        RouterConnectionState.CONNECTED -> R.string.umdb_connected
                        null -> R.string.umdb_unknown
                        else -> R.string.umdb_disconnected
                    }
                    Text(
                        stringResource(connText), style = MaterialTheme.typography.labelLarge,
                        color = if (s.connection == RouterConnectionState.CONNECTED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                }
                IconButton(onClick = onRefresh, enabled = !s.probeLoading) { Icon(Icons.Default.Refresh, stringResource(R.string.umdb_refresh)) }
            }
            if (s.probeLoading) MgtikLinearProgress(Modifier.fillMaxWidth())
            if (probe != null) {
                Metric(R.string.umdb_db_size, probe.info.sizeBytes?.let { Formatter.formatShortFileSize(ctx, it) } ?: "--")
                Metric(R.string.umdb_free_disk, probe.info.freeDiskBytes?.let { Formatter.formatShortFileSize(ctx, it) } ?: "--")
                Metric(R.string.umdb_users, probe.info.userCount?.toString() ?: "--")
                Metric(R.string.umdb_version, probe.routerOsVersion.ifBlank { "--" } + " · " + probe.generation.name)
                probe.info.path?.let { Metric(R.string.umdb_db_path, it) }
            } else if (s.probeError != null) {
                Text(stringResource(umDbErrorRes(s.probeError)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                s.probeMessage?.takeIf { it.isNotBlank() }?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
            }
            Metric(R.string.umdb_last_backup, s.lastBackupMillis?.let { formatDate(it) } ?: "--")
            Metric(R.string.umdb_last_maintenance, s.lastMaintenanceMillis?.let { formatDate(it) } ?: "--")
        }
    }
}

@Composable
private fun Metric(@StringRes label: Int, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = Dimens.SpaceMD))
    }
}

@Composable
private fun StatsCard(s: DbBackupUiState) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Metric(R.string.umdb_stat_total, s.backups.count { it.status == BackupStatus.READY }.toString())
            Metric(R.string.umdb_stat_storage, Formatter.formatShortFileSize(ctx, s.usedBytes))
        }
    }
}

@Composable
private fun ProgressCard(a: OpProgress) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(opTypeRes(a.type)) + " · " + stringResource(stageRes(a.stage)), fontWeight = FontWeight.Bold)
            a.label?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            MgtikLinearProgress(Modifier.fillMaxWidth(), if (a.total > 0) a.done.toFloat() / a.total.toFloat() else null)
        }
    }
}

@Composable
private fun BulkBar(
    count: Int, busy: Boolean, connected: Boolean, single: Boolean,
    onUpload: () -> Unit, onRestore: () -> Unit, onExport: () -> Unit, onDelete: () -> Unit, onClear: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.umdb_selected_count, count), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton(onClick = onClear) { Text(stringResource(R.string.umdb_clear)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = onUpload, enabled = connected && !busy, modifier = Modifier.weight(1f)) { Icon(Icons.Default.CloudUpload, stringResource(R.string.umdb_upload)) }
                OutlinedButton(onClick = onRestore, enabled = connected && !busy && single, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Restore, stringResource(R.string.umdb_restore)) }
                OutlinedButton(onClick = onExport, enabled = !busy && single, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Download, stringResource(R.string.umdb_export)) }
                OutlinedButton(onClick = onDelete, enabled = !busy, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Delete, stringResource(R.string.umdb_delete)) }
            }
            Text(stringResource(R.string.umdb_bulk_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BackupRow(b: BackupRecord, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() }, enabled = enabled && b.status != BackupStatus.RUNNING)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                Text(b.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatDate(b.createdAtMillis) + " · " + stringResource(typeRes(b.type)), style = MaterialTheme.typography.bodySmall)
                Text(
                    listOf(b.deviceHost, Formatter.formatShortFileSize(ctx, b.sizeBytes), b.routerOsVersion).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    Text(stringResource(statusRes(b.status)), style = MaterialTheme.typography.labelMedium,
                        color = if (b.status == BackupStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Text(stringResource(integrityRes(b.integrity)), style = MaterialTheme.typography.labelMedium,
                        color = if (b.integrity == IntegrityState.CORRUPT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (b.status == BackupStatus.FAILED && !b.error.isNullOrBlank())
                    Text(b.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MaintenanceCard(s: DbBackupUiState, busy: Boolean, connected: Boolean, onOptimize: () -> Unit, onHealth: () -> Unit) {
    val caps = s.probe?.caps
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.umdb_maintenance), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = onOptimize, enabled = connected && !busy && caps?.canOptimize == true, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.umdb_optimize), maxLines = 1) }
                OutlinedButton(onClick = onHealth, enabled = connected && !busy && caps?.canHealthCheck == true, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.umdb_health), maxLines = 1) }
            }
            if (caps != null && !caps.canOptimize) Text(stringResource(R.string.umdb_optimize_unsupported, caps.generation.name), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.umdb_rebuild_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ───────────────────────── الإعدادات والسجل ─────────────────────────

@Composable
private fun SettingsSheet(st: BackupSettings, onUpdate: ((BackupSettings) -> BackupSettings) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Text(stringResource(R.string.umdb_settings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            // الجدولة صارت من تبويب «السياسات» (توقيت وقوالب ووجهات في مكان واحد)؛ هنا إعدادات المخزن المشفّر على الجهاز فقط
            Text(stringResource(R.string.bkc_legacy_schedule_moved), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            NumberField(R.string.umdb_set_retention, st.retentionCount) { v -> onUpdate { it.copy(retentionCount = v) } }
            NumberField(R.string.umdb_set_max_storage, st.maxStorageMb) { v -> onUpdate { it.copy(maxStorageMb = v) } }
            SwitchRow(R.string.umdb_set_cleanup, st.autoCleanup) { v -> onUpdate { it.copy(autoCleanup = v) } }
            Text(stringResource(R.string.umdb_set_cleanup_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var pattern by remember(st.namePattern) { mutableStateOf(st.namePattern) }
            OutlinedTextField(
                value = pattern, onValueChange = { pattern = it; if (it.isNotBlank()) onUpdate { s -> s.copy(namePattern = it) } },
                label = { Text(stringResource(R.string.umdb_set_naming)) }, supportingText = { Text(stringResource(R.string.umdb_set_naming_hint)) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            NumberField(R.string.umdb_set_ftp_port, st.ftpPort) { v -> onUpdate { it.copy(ftpPort = v) } }
            SwitchRow(R.string.umdb_set_delete_router_copy, st.deleteRouterCopyAfterDownload) { v -> onUpdate { it.copy(deleteRouterCopyAfterDownload = v) } }
            SwitchRow(R.string.umdb_set_safety, st.backupBeforeRiskyOps) { v -> onUpdate { it.copy(backupBeforeRiskyOps = v) } }
            Text(stringResource(R.string.umdb_set_safety_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SwitchRow(@StringRes label: Int, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun NumberField(@StringRes label: Int, value: Int, onValue: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t.filter { it.isDigit() }.take(6); text.toIntOrNull()?.let(onValue) },
        label = { Text(stringResource(label)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun HistorySheet(ops: List<DbOperation>, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.umdb_history), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (ops.isEmpty()) Text(stringResource(R.string.umdb_history_empty))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
                items(ops, key = { it.id }) { o ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                            Row {
                                Text(stringResource(opTypeRes(o.type)), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                Text(stringResource(resultRes(o.result)), color = if (o.result == OpResult.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            }
                            Text(formatDate(o.startedAtMillis) + " · " + formatDuration(o.durationMs), style = MaterialTheme.typography.bodySmall)
                            val sub = listOfNotNull(o.backupName, o.deviceHost.takeIf { it.isNotBlank() }).joinToString(" · ")
                            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!o.error.isNullOrBlank()) Text(o.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────── مساعدات ─────────────────────────

private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
private fun formatDate(ms: Long): String = dateFmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
private fun formatDuration(ms: Long): String = if (ms < 1000) "${ms}ms" else "${ms / 1000}s"

@Composable
private fun noticeMessage(n: UiNotice): String = when (n.kind) {
    Notice.BACKUP_DONE -> stringResource(R.string.umdb_n_backup_done, n.arg.orEmpty())
    Notice.BACKUP_EXISTS -> stringResource(R.string.umdb_n_backup_exists, n.arg.orEmpty())
    Notice.UPLOAD_DONE -> stringResource(R.string.umdb_n_upload_done, n.arg.orEmpty())
    Notice.UPLOAD_PARTIAL -> stringResource(R.string.umdb_n_upload_partial, n.arg.orEmpty())
    Notice.RESTORE_DONE -> stringResource(R.string.umdb_n_restore_done, n.arg.orEmpty())
    Notice.DELETED -> stringResource(R.string.umdb_n_deleted, n.arg.orEmpty())
    Notice.EXPORTED -> stringResource(R.string.umdb_n_exported)
    Notice.IMPORTED -> stringResource(R.string.umdb_n_imported, n.arg.orEmpty())
    Notice.OPTIMIZED -> stringResource(R.string.umdb_n_optimized)
    Notice.HEALTH_OK -> stringResource(R.string.umdb_n_health_ok)
    Notice.HEALTH_BAD -> stringResource(R.string.umdb_n_health_bad)
    Notice.ERROR -> stringResource(umDbErrorRes(n.code)) + n.arg?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
}

@StringRes private fun umDbErrorRes(code: String?): Int = when (code) {
    DbErr.BUSY -> R.string.umdb_e_busy
    DbErr.NOT_CONNECTED -> R.string.umdb_e_not_connected
    DbErr.UNSUPPORTED -> R.string.umdb_e_unsupported
    DbErr.NO_SPACE_LOCAL -> R.string.umdb_e_no_space_local
    DbErr.NO_SPACE_ROUTER -> R.string.umdb_e_no_space_router
    DbErr.NAME_EXISTS -> R.string.umdb_e_name_exists
    DbErr.TRANSFER -> R.string.umdb_e_transfer
    DbErr.FTP_UNREACHABLE -> R.string.umdb_e_ftp
    DbErr.VERIFY -> R.string.umdb_e_verify
    DbErr.CORRUPT -> R.string.umdb_e_corrupt
    DbErr.INCOMPATIBLE -> R.string.umdb_e_incompatible
    DbErr.ROUTER -> R.string.umdb_e_router
    DbErr.NOT_FOUND -> R.string.umdb_e_not_found
    DbErr.SAFETY_FAILED -> R.string.umdb_e_safety
    DbErr.NEEDS_CONFIRM -> R.string.umdb_e_needs_confirm
    else -> R.string.umdb_e_generic
}

@StringRes private fun warningRes(w: String): Int = when (w) {
    "generation-unknown" -> R.string.umdb_w_generation_unknown
    "routeros-version-differs" -> R.string.umdb_w_version_differs
    else -> R.string.umdb_e_generic
}

@StringRes private fun healthRes(key: String): Int = when (key) {
    "db-readable" -> R.string.umdb_h_readable
    "free-space" -> R.string.umdb_h_free
    "local-backups" -> R.string.umdb_h_local
    else -> R.string.umdb_e_generic
}

@StringRes private fun typeRes(t: BackupType): Int = when (t) {
    BackupType.MANUAL -> R.string.umdb_type_manual; BackupType.SCHEDULED -> R.string.umdb_type_scheduled
    BackupType.UPLOADED -> R.string.umdb_type_uploaded; BackupType.SAFETY -> R.string.umdb_type_safety
}

@StringRes private fun statusRes(s: BackupStatus): Int = when (s) {
    BackupStatus.RUNNING -> R.string.umdb_status_running; BackupStatus.READY -> R.string.umdb_status_ready; BackupStatus.FAILED -> R.string.umdb_status_failed
}

@StringRes private fun integrityRes(i: IntegrityState): Int = when (i) {
    IntegrityState.UNKNOWN -> R.string.umdb_int_unknown; IntegrityState.VERIFIED -> R.string.umdb_int_verified; IntegrityState.CORRUPT -> R.string.umdb_int_corrupt
}

@StringRes internal fun opTypeRes(t: OpType): Int = when (t) {
    OpType.BACKUP -> R.string.umdb_op_backup; OpType.SCHEDULED_BACKUP -> R.string.umdb_op_scheduled; OpType.SAFETY_BACKUP -> R.string.umdb_op_safety
    OpType.UPLOAD -> R.string.umdb_op_upload; OpType.RESTORE -> R.string.umdb_op_restore; OpType.DELETE -> R.string.umdb_op_delete
    OpType.EXPORT -> R.string.umdb_op_export; OpType.OPTIMIZE -> R.string.umdb_op_optimize; OpType.HEALTH_CHECK -> R.string.umdb_op_health
    OpType.MISSED_BACKUP -> R.string.umdb_op_missed; OpType.CLEANUP -> R.string.umdb_op_cleanup
}

@StringRes internal fun resultRes(r: OpResult): Int = when (r) {
    OpResult.RUNNING -> R.string.umdb_status_running; OpResult.SUCCESS -> R.string.umdb_res_success
    OpResult.FAILED -> R.string.umdb_status_failed; OpResult.CANCELLED -> R.string.umdb_res_cancelled
}

@StringRes private fun stageRes(stage: String): Int = when (stage) {
    "save" -> R.string.umdb_stage_save; "download" -> R.string.umdb_stage_download; "verify" -> R.string.umdb_stage_verify
    "check" -> R.string.umdb_stage_check; "safety" -> R.string.umdb_stage_safety; "upload" -> R.string.umdb_stage_upload
    "load" -> R.string.umdb_stage_load; "optimize" -> R.string.umdb_stage_optimize; "import" -> R.string.umdb_stage_import
    else -> R.string.umdb_stage_working
}

@StringRes private fun freqRes(f: Frequency): Int = when (f) {
    Frequency.DAILY -> R.string.umdb_freq_daily; Frequency.WEEKLY -> R.string.umdb_freq_weekly; Frequency.CUSTOM -> R.string.umdb_freq_custom
}

@StringRes private fun missedRes(m: MissedPolicy): Int = when (m) {
    MissedPolicy.RUN_ON_RECONNECT -> R.string.umdb_missed_run; MissedPolicy.SKIP -> R.string.umdb_missed_skip
}
