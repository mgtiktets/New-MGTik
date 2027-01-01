package ps.mgtik.hotspot.ui.screens.dbcenter

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.dbcenter.*
import ps.mgtik.hotspot.ui.designsystem.MgtikConfirmSheet
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.ShareFiles
import ps.mgtik.hotspot.ui.viewmodel.DbcUi
import ps.mgtik.hotspot.ui.viewmodel.LocalDatabaseCenterViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSection(s: DbcUi, busy: Boolean, vm: LocalDatabaseCenterViewModel) {
    val ctx = LocalContext.current
    var db by rememberSaveable { mutableStateOf(DbId.CORE) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.JSON) }
    var sinceDays by rememberSaveable { mutableStateOf(0) }
    var sensitive by rememberSaveable { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var picking by remember { mutableStateOf(false) }
    val tables = s.report?.stats?.get(db)?.tables?.map { it.table }.orEmpty().sorted()

    SectionCard {
        Text(stringResource(R.string.dbc_export_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SectionCard {
        Text(stringResource(R.string.dbc_export_db), style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) { DbId.entries.forEach { d -> FilterChip(selected = db == d, onClick = { db = d; picked = emptySet() }, label = { Text(dbName(d)) }) } }
        Text(stringResource(R.string.dbc_export_format), style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) { ExportFormat.entries.forEach { f -> FilterChip(selected = format == f, onClick = { format = f }, label = { Text(f.name) }) } }
        Text(stringResource(R.string.dbc_export_scope), style = MaterialTheme.typography.labelMedium)
        OutlinedButton(onClick = { picking = true }, enabled = tables.isNotEmpty()) {
            Text(if (picked.isEmpty()) stringResource(R.string.dbc_export_all_tables) else stringResource(R.string.dbc_tables_n, picked.size))
        }
        Text(stringResource(R.string.dbc_export_since), style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            listOf(0, 7, 30, 90).forEach { d -> FilterChip(selected = sinceDays == d, onClick = { sinceDays = d }, label = { Text(if (d == 0) stringResource(R.string.dbc_export_any_time) else stringResource(R.string.dbc_days_n, d)) }) }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.dbc_export_sensitive), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.dbc_export_sensitive_hint), style = MaterialTheme.typography.labelSmall, color = if (sensitive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline)
            }
            Switch(checked = sensitive, onCheckedChange = { sensitive = it })
        }
        Button(enabled = !busy, onClick = {
            vm.previewExport(ExportRequest(db, picked.toList(), format, if (sinceDays > 0) System.currentTimeMillis() - sinceDays * 86_400_000L else null, sensitive))
        }) { Icon(Icons.Default.FileDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.dbc_act_preview)) }
    }

    if (picking) TablePickerDialog(stringResource(R.string.dbc_pick_tables), db, tables, picked, stringResource(R.string.dbc_act_continue), onDismiss = { picking = false }, onConfirm = { picked = it; picking = false })

    s.exportPreview?.let { pv ->
        MgtikConfirmSheet(
            title = stringResource(R.string.dbc_export_preview_title), confirmLabel = stringResource(R.string.dbc_act_export_now),
            onConfirm = { vm.runExport() }, onDismiss = { vm.dismissExport() }, destructive = false, confirmEnabled = !busy,
            body = pv.suggestedFileName,
            summary = listOf(stringResource(R.string.dbc_pv_rows) to formatCount(pv.rowsByTable.values.sum()), stringResource(R.string.dbc_pv_bytes) to "≈ " + formatBytes(pv.estimatedBytes), stringResource(R.string.dbc_tables_label) to pv.rowsByTable.size.toString())
        ) {
            pv.rowsByTable.entries.forEach { (t, n) -> KeyValue(t, formatCount(n)) }
            pv.notes.forEach { Text("• " + it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

    s.exportResult?.let { r ->
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(r.format.mime)) { uri -> if (uri != null) ShareFiles.copyTo(ctx, r.file, uri) }
        SectionCard {
            Text(stringResource(R.string.dbc_export_ready), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(r.file.name, style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.dbc_export_result_fmt, formatCount(r.rows), formatBytes(r.bytes)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Button(onClick = { ShareFiles.share(ctx, r.file, r.format.mime) }) { Icon(Icons.Default.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.dbc_act_share)) }
                OutlinedButton(onClick = { save.launch(r.file.name) }) { Icon(Icons.Default.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.dbc_act_save_copy)) }
                TextButton(onClick = { vm.consumeExportResult() }) { Text(stringResource(R.string.dbc_act_done)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaintainSection(s: DbcUi, busy: Boolean, vm: LocalDatabaseCenterViewModel) {
    var confirmVacuum by remember { mutableStateOf<DbId?>(null) }
    SectionCard { Text(stringResource(R.string.dbc_maint_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

    DbId.entries.forEach { db ->
        val st = s.report?.stats?.get(db)
        SectionCard {
            Text(dbName(db), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (st != null) {
                KeyValue(stringResource(R.string.dbc_m_file), formatBytes(st.fileBytes))
                KeyValue(stringResource(R.string.dbc_m_wal), formatBytes(st.walBytes))
                KeyValue(stringResource(R.string.dbc_m_free), "${formatBytes(st.freeBytes)} (${(st.fragmentation * 100).toInt()}%)")
                KeyValue(stringResource(R.string.dbc_m_journal), "${st.journalMode} · page ${st.pageSize} · v${st.userVersion}")
            }
            Text(stringResource(R.string.dbc_m_checks), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = { vm.maintain(MaintenanceAction.QUICK_CHECK, db) }, enabled = !busy) { Text(stringResource(R.string.dbc_act_quick_check)) }
                OutlinedButton(onClick = { vm.maintain(MaintenanceAction.FULL_INTEGRITY_CHECK, db) }, enabled = !busy) { Text(stringResource(R.string.dbc_act_full_check)) }
            }
            Text(stringResource(R.string.dbc_m_optimize), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = { vm.maintain(MaintenanceAction.ANALYZE, db) }, enabled = !busy) { Text(stringResource(R.string.dbc_act_stats)) }
                if (st?.journalMode.equals("wal", true)) OutlinedButton(onClick = { vm.maintain(MaintenanceAction.WAL_CHECKPOINT, db) }, enabled = !busy && (st?.walBytes ?: 0) > 0) { Text(stringResource(R.string.dbc_act_checkpoint)) }
            }
            val el = s.eligibility[db]
            if (el != null) Text(el.reason.text(), style = MaterialTheme.typography.labelSmall, color = if (el.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            Button(onClick = { confirmVacuum = db }, enabled = !busy && el?.ok == true) { Text(stringResource(R.string.dbc_act_vacuum)) }
        }
    }

    s.lastOutcome?.let { o ->
        SectionCard {
            Text(stringResource(R.string.dbc_m_last_result), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            KeyValue(stringResource(R.string.dbc_m_action), "${o.action.name} · ${dbName(o.db)}")
            KeyValue(stringResource(R.string.dbc_m_before_after), "${formatBytes(o.bytesBefore)} → ${formatBytes(o.bytesAfter)}")
            if (o.savedBytes > 0) KeyValue(stringResource(R.string.dbc_m_saved), formatBytes(o.savedBytes))
            KeyValue(stringResource(R.string.dbc_m_duration), formatDuration(o.durationMs))
            Text(o.detail, style = MaterialTheme.typography.labelSmall, color = if (o.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        }
    }

    confirmVacuum?.let { db ->
        MgtikConfirmSheet(
            title = stringResource(R.string.dbc_vacuum_title), confirmLabel = stringResource(R.string.dbc_act_vacuum),
            onConfirm = { vm.maintain(MaintenanceAction.VACUUM, db); confirmVacuum = null }, onDismiss = { confirmVacuum = null },
            body = stringResource(R.string.dbc_vacuum_body), destructive = false,
            summary = listOf(stringResource(R.string.dbc_pv_db) to dbName(db), stringResource(R.string.dbc_m_free) to formatBytes(s.report?.stats?.get(db)?.freeBytes ?: 0))
        )
    }
}

@Composable
fun ActivitySection(s: DbcUi) {
    SectionCard { Text(stringResource(R.string.dbc_activity_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (s.activity.isEmpty()) { Text(stringResource(R.string.dbc_activity_empty), style = MaterialTheme.typography.bodySmall); return }
    s.activity.forEach { a ->
        val color = when (a.result) { ActivityResult.SUCCESS -> MaterialTheme.colorScheme.primary; ActivityResult.WARNING -> MaterialTheme.colorScheme.tertiary; ActivityResult.FAILED, ActivityResult.INTERRUPTED -> MaterialTheme.colorScheme.error; ActivityResult.CANCELLED -> MaterialTheme.colorScheme.outline }
        SectionCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(formatTime(a.startedAt) + " · " + formatDuration(a.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Chip(stringResource(when (a.result) { ActivityResult.SUCCESS -> R.string.dbc_res_success; ActivityResult.WARNING -> R.string.dbc_res_warning; ActivityResult.FAILED -> R.string.dbc_res_failed; ActivityResult.CANCELLED -> R.string.dbc_res_cancelled; ActivityResult.INTERRUPTED -> R.string.dbc_res_interrupted }), color)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Chip(stringResource(when (a.type) {
                    ActivityType.CLEANUP -> R.string.dbc_ty_cleanup; ActivityType.BACKUP -> R.string.dbc_ty_backup; ActivityType.RESTORE -> R.string.dbc_ty_restore; ActivityType.EXPORT -> R.string.dbc_ty_export
                    ActivityType.IMPORT -> R.string.dbc_ty_import; ActivityType.INTEGRITY_CHECK -> R.string.dbc_ty_integrity; ActivityType.MAINTENANCE -> R.string.dbc_ty_maint
                    ActivityType.BACKUP_VERIFY -> R.string.dbc_ty_verify; ActivityType.BACKUP_DELETE -> R.string.dbc_ty_delete; ActivityType.ANALYSIS -> R.string.dbc_ty_analysis }), MaterialTheme.colorScheme.secondary)
                a.db?.let { Chip(dbName(it), MaterialTheme.colorScheme.outline) }
            }
            if (a.bytesBefore != null && a.bytesAfter != null) KeyValue(stringResource(R.string.dbc_m_before_after), "${formatBytes(a.bytesBefore)} → ${formatBytes(a.bytesAfter)}")
            a.rowsAffected?.let { KeyValue(stringResource(R.string.dbc_act_rows), formatCount(it)) }
            a.freedBytes?.takeIf { it > 0 }?.let { KeyValue(stringResource(R.string.dbc_act_freed), "≈ " + formatBytes(it)) }
            a.detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
        }
    }
}
