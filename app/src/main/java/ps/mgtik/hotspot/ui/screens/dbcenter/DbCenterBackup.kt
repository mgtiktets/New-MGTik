package ps.mgtik.hotspot.ui.screens.dbcenter

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.dbcenter.*
import ps.mgtik.hotspot.ui.designsystem.MgtikCollapsibleSection
import ps.mgtik.hotspot.ui.designsystem.MgtikConfirmSheet
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.DbcUi
import ps.mgtik.hotspot.ui.viewmodel.LocalDatabaseCenterViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSection(s: DbcUi, busy: Boolean, vm: LocalDatabaseCenterViewModel) {
    val ctx = LocalContext.current
    var selectiveFor by remember { mutableStateOf<DbId?>(null) }
    var restoreScope by remember { mutableStateOf<LocalBackupRecord?>(null) }
    var deleteTarget by remember { mutableStateOf<LocalBackupRecord?>(null) }

    PortableSection(s, busy, vm)

    Text(stringResource(R.string.dbc_local_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    SectionCard {
        Text(stringResource(R.string.dbc_backup_vs_export), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.dbc_backup_local_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }

    // سياسة النسخ المجدول
    val policy = s.policy
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.dbc_sched_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.dbc_sched_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = policy.enabled, onCheckedChange = { vm.setPolicy(policy.copy(enabled = it), ctx.applicationContext) })
        }
        if (policy.enabled) {
            Text(stringResource(R.string.dbc_sched_every), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                listOf(1, 3, 7).forEach { d -> FilterChip(selected = policy.intervalDays == d, onClick = { vm.setPolicy(policy.copy(intervalDays = d), ctx.applicationContext) }, label = { Text(stringResource(R.string.dbc_days_n, d)) }) }
            }
            Text(stringResource(R.string.dbc_sched_keep, policy.keepScheduled), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                listOf(3, 5, 10).forEach { k -> FilterChip(selected = policy.keepScheduled == k, onClick = { vm.setPolicy(policy.copy(keepScheduled = k), ctx.applicationContext) }, label = { Text("$k") }) }
            }
            Text(stringResource(R.string.dbc_sched_dbs), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                DbId.entries.forEach { d -> FilterChip(selected = d in policy.dbs, onClick = { vm.setPolicy(policy.copy(dbs = if (d in policy.dbs) policy.dbs - d else policy.dbs + d), ctx.applicationContext) }, label = { Text(dbName(d)) }) }
            }
        }
    }

    // إنشاء نسخ
    DbId.entries.forEach { db ->
        val last = s.report?.lastBackupAt?.get(db)
        SectionCard {
            Text(dbName(db), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.dbc_last_backup_n, last?.let { formatTime(it) } ?: stringResource(R.string.dbc_never)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (db.rebuildable) Text(stringResource(R.string.dbc_cache_backup_optional), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Button(onClick = { vm.createBackup(db) }, enabled = !busy) { Icon(Icons.Default.Backup, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.dbc_act_full_backup)) }
                OutlinedButton(onClick = { selectiveFor = db }, enabled = !busy) { Text(stringResource(R.string.dbc_act_selective_backup)) }
            }
        }
    }

    // مكتبة النسخ
    Text(stringResource(R.string.dbc_library, s.backups.size), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    if (s.backups.isEmpty()) Text(stringResource(R.string.dbc_library_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    s.backups.forEach { b -> BackupCard(b, busy, onVerify = { vm.verifyBackup(b.id) }, onRestore = { restoreScope = b }, onDelete = { deleteTarget = b }) }

    if (s.suggestions.isNotEmpty()) MgtikCollapsibleSection(title = stringResource(R.string.dbc_suggestions, s.suggestions.size), stateKey = "dbc_suggestions", initiallyExpanded = true) {
        s.suggestions.forEach { sg ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${dbName(sg.backup.db)} · ${formatTime(sg.backup.createdAt)}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text(sg.reason.text(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { deleteTarget = sg.backup }, enabled = !busy) { Text(stringResource(R.string.dbc_act_delete)) }
            }
        }
    }

    selectiveFor?.let { db ->
        val tables = s.report?.stats?.get(db)?.tables?.map { it.table }.orEmpty().sorted()
        TablePickerDialog(stringResource(R.string.dbc_pick_tables), db, tables, emptySet(), stringResource(R.string.dbc_act_selective_backup), onDismiss = { selectiveFor = null },
            onConfirm = { sel -> selectiveFor = null; vm.createBackup(db, sel.toList()) })
    }

    restoreScope?.let { b ->
        RestoreScopeDialog(b, onDismiss = { restoreScope = null }, onPick = { tables -> restoreScope = null; vm.planRestore(b.id, tables) })
    }

    deleteTarget?.let { b ->
        MgtikConfirmSheet(
            title = stringResource(R.string.dbc_delete_backup_title), confirmLabel = stringResource(R.string.dbc_act_delete),
            onConfirm = { vm.deleteBackup(b.id, force = b.health != BackupHealth.VERIFIED); deleteTarget = null }, onDismiss = { deleteTarget = null },
            body = stringResource(R.string.dbc_delete_backup_body), destructive = true,
            summary = listOf(stringResource(R.string.dbc_pv_db) to dbName(b.db), stringResource(R.string.dbc_bk_created) to formatTime(b.createdAt), stringResource(R.string.dbc_bk_size) to formatBytes(b.sizeBytes))
        )
    }

    s.restorePlan?.let { plan -> RestorePlanSheet(plan, busy, vm) }
}

@Composable
private fun BackupCard(b: LocalBackupRecord, busy: Boolean, onVerify: () -> Unit, onRestore: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    SectionCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dbName(b.db), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(formatTime(b.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val (label, color) = when (b.health) {
                BackupHealth.VERIFIED -> R.string.dbc_health_verified to MaterialTheme.colorScheme.primary
                BackupHealth.UNVERIFIED -> R.string.dbc_health_unverified to MaterialTheme.colorScheme.outline
                BackupHealth.CORRUPT -> R.string.dbc_health_corrupt to MaterialTheme.colorScheme.error
                BackupHealth.MISSING_FILE -> R.string.dbc_health_missing to MaterialTheme.colorScheme.error
            }
            Chip(stringResource(label), color)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Chip(stringResource(when (b.kind) { BackupKind.FULL -> R.string.dbc_kind_full; BackupKind.SELECTIVE -> R.string.dbc_kind_selective; BackupKind.SAFETY_BEFORE_RESTORE -> R.string.dbc_kind_safety_restore; BackupKind.SAFETY_BEFORE_CLEANUP -> R.string.dbc_kind_safety_cleanup }), MaterialTheme.colorScheme.secondary)
            Chip(formatBytes(b.sizeBytes), MaterialTheme.colorScheme.outline)
            Chip(stringResource(R.string.dbc_rows_n, formatCount(b.totalRows)), MaterialTheme.colorScheme.outline)
            Chip(stringResource(R.string.dbc_tables_n, b.tables.size), MaterialTheme.colorScheme.outline)
            if (b.note == LocalDatabaseCenter.SCHEDULED_NOTE) Chip(stringResource(R.string.dbc_kind_scheduled), MaterialTheme.colorScheme.tertiary)
        }
        TextButton(onClick = { open = !open }) { Text(stringResource(if (open) R.string.dbc_hide_contents else R.string.dbc_show_contents)) }
        if (open) {
            b.rowsByTable.entries.sortedByDescending { it.value }.forEach { (t, n) -> KeyValue(TableCatalog.profile(b.db, t)?.title?.text() ?: t, formatCount(n)) }
            KeyValue(stringResource(R.string.dbc_bk_schema), "v${b.schemaVersion} · ${b.appVersion}")
            b.verifiedAt?.let { KeyValue(stringResource(R.string.dbc_bk_verified_at), formatTime(it)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            OutlinedButton(onClick = onVerify, enabled = !busy && b.health != BackupHealth.MISSING_FILE) { Icon(Icons.Default.Verified, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.dbc_act_verify)) }
            Button(onClick = onRestore, enabled = !busy && b.health != BackupHealth.CORRUPT && b.health != BackupHealth.MISSING_FILE) { Icon(Icons.Default.Restore, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.dbc_act_restore)) }
            IconButton(onClick = onDelete, enabled = !busy) { Icon(Icons.Default.Delete, stringResource(R.string.dbc_act_delete), tint = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun RestoreScopeDialog(b: LocalBackupRecord, onDismiss: () -> Unit, onPick: (List<String>?) -> Unit) {
    var choose by remember { mutableStateOf(false) }
    if (choose) {
        TablePickerDialog(stringResource(R.string.dbc_pick_tables), b.db, b.tables.sorted(), emptySet(), stringResource(R.string.dbc_act_continue), onDismiss = onDismiss, onConfirm = { onPick(it.toList()) })
        return
    }
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.dbc_restore_scope)) },
        text = { Text(stringResource(R.string.dbc_restore_scope_hint)) },
        confirmButton = { TextButton(onClick = { onPick(null) }) { Text(stringResource(R.string.dbc_restore_all)) } },
        dismissButton = { Row { if (b.tables.size > 1) TextButton(onClick = { choose = true }) { Text(stringResource(R.string.dbc_restore_choose)) }; TextButton(onClick = onDismiss) { Text(stringResource(R.string.dbc_cancel)) } } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestorePlanSheet(plan: RestorePlan, busy: Boolean, vm: LocalDatabaseCenterViewModel) {
    MgtikConfirmSheet(
        title = stringResource(R.string.dbc_restore_title, dbName(plan.backup.db)),
        confirmLabel = stringResource(R.string.dbc_act_restore_now), onConfirm = { vm.confirmRestore() }, onDismiss = { vm.dismissRestore() },
        body = stringResource(R.string.dbc_restore_body, formatTime(plan.backup.createdAt)),
        destructive = true, confirmEnabled = plan.canRestore && !busy,
        summary = listOf(stringResource(R.string.dbc_bk_size) to formatBytes(plan.backup.sizeBytes), stringResource(R.string.dbc_pv_rows) to formatCount(plan.backup.totalRows))
    ) {
        plan.blockers.forEach { Text("⛔ " + it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        plan.warnings.forEach { Text("⚠ " + it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
        Text(stringResource(R.string.dbc_restore_impact), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        plan.tables.forEach { t ->
            KeyValue(t.table, stringResource(R.string.dbc_restore_row_fmt, formatCount(t.currentRows), formatCount(t.backupRows)) + if (!t.schemaCompatible) " ⛔" else "")
        }
        Text(stringResource(R.string.dbc_restore_steps), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}
