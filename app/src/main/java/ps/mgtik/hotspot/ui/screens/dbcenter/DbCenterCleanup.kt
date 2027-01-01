package ps.mgtik.hotspot.ui.screens.dbcenter

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
fun CleanupSection(s: DbcUi, busy: Boolean, vm: LocalDatabaseCenterViewModel) {
    var orphanTarget by remember { mutableStateOf<CleanupEngine.OrphanCheck?>(null) }
    Text(stringResource(R.string.dbc_cleanup_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val findings = s.report?.health?.findings.orEmpty()

    DbId.entries.forEach { db ->
        val rules = TableCatalog.rulesOf(db)
        MgtikCollapsibleSection(title = dbName(db), stateKey = "dbc_cleanup_${db.name}", initiallyExpanded = db != DbId.CACHE) {
            Text(dbRole(db), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            rules.forEach { rule ->
                val f = findings.firstOrNull { it.cleanupRuleId == rule.id }
                val value = s.retention[rule.id] ?: if (rule.mode == RuleMode.AGE) rule.defaultDays else rule.defaultKeep
                SectionCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(rule.title.text(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (rule.risk != Severity.INFO) Chip(stringResource(R.string.dbc_needs_review), severityColor(rule.risk))
                    }
                    Text(rule.why.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Chip(rule.table, MaterialTheme.colorScheme.outline)
                    if (f != null) Text(stringResource(R.string.dbc_candidates, formatCount(f.affectedRows), formatBytes(f.reclaimableBytes)), style = MaterialTheme.typography.labelMedium, color = severityColor(f.severity))
                    Text(stringResource(if (rule.mode == RuleMode.AGE) R.string.dbc_retention_days else R.string.dbc_retention_keep, value), style = MaterialTheme.typography.labelMedium)
                    val presets = (if (rule.mode == RuleMode.AGE) listOf(1, 2, 7, 14, 30, 60, 90, 180, 365).filter { it >= rule.minDays } else listOf(50, 100, 500, 1000, 2000).filter { it >= rule.minKeep })
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        presets.forEach { v -> FilterChip(selected = v == value, onClick = { vm.setRetention(rule.id, v) }, label = { Text("$v") }, enabled = !busy) }
                    }
                    Button(onClick = { vm.previewCleanup(rule.id) }, enabled = !busy) {
                        Icon(Icons.Default.CleaningServices, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.dbc_act_preview))
                    }
                }
            }
            // يتامى منطقية (جداول بلا مفتاح أجنبي)
            vm.orphanChecks().filter { it.db == db }.forEach { o ->
                val f = findings.firstOrNull { it.kind == FindingKind.ORPHAN && it.table == o.child && it.affectedRowsPositive() }
                if (f != null) SectionCard {
                    Text(o.title.text(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(f.reason.text(), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { orphanTarget = o }, enabled = !busy) { Text(stringResource(R.string.dbc_act_delete_orphans, formatCount(f.affectedRows))) }
                }
            }
        }
    }

    MgtikCollapsibleSection(title = stringResource(R.string.dbc_protected_tables), stateKey = "dbc_protected", initiallyExpanded = false) {
        Text(stringResource(R.string.dbc_protected_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TableCatalog.profiles.filter { it.protection == Protection.PROTECTED }.forEach { p ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(p.title.text(), style = MaterialTheme.typography.bodySmall)
                Chip(classLabel(p.dataClass), classColor(p.dataClass))
            }
        }
    }

    orphanTarget?.let { target ->
        val count = findings.firstOrNull { it.kind == FindingKind.ORPHAN && it.table == target.child }?.affectedRows ?: 0L
        MgtikConfirmSheet(
            title = target.title.text(),
            confirmLabel = stringResource(R.string.dbc_act_delete_orphans, formatCount(count)),
            onConfirm = { vm.cleanOrphans(target); orphanTarget = null },
            onDismiss = { orphanTarget = null },
            body = "سيتم حذف السجلات اليتيمة بعد إنشاء نسخة أمان من الجدول. لا تتابع إذا كنت لا تريد حذف هذه البيانات.",
            summary = listOf("الجدول" to target.child, "السجلات المرشحة" to formatCount(count)),
            destructive = true,
            confirmEnabled = !busy && count > 0L
        )
    }

    s.cleanupPreview?.let { p -> CleanupPreviewSheet(p, busy, vm) }
}

private fun Finding.affectedRowsPositive() = affectedRows > 0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupPreviewSheet(p: CleanupPreview, busy: Boolean, vm: LocalDatabaseCenterViewModel) {
    val rule = TableCatalog.rule(p.ruleId) ?: return
    val blocked = p.blockedReason
    MgtikConfirmSheet(
        title = rule.title.text(),
        confirmLabel = stringResource(R.string.dbc_act_run_cleanup),
        onConfirm = { vm.confirmCleanup() },
        onDismiss = { vm.dismissCleanup() },
        body = blocked?.text() ?: if (p.rows == 0L) stringResource(R.string.dbc_preview_nothing) else rule.impact.text(),
        summary = listOfNotNull(
            stringResource(R.string.dbc_pv_db) to dbName(p.db),
            stringResource(R.string.dbc_pv_table) to p.table,
            stringResource(R.string.dbc_pv_rows) to formatCount(p.rows),
            stringResource(R.string.dbc_pv_bytes) to "≈ " + formatBytes(p.estimatedBytes),
            p.retentionDays?.let { stringResource(R.string.dbc_pv_older_than) to stringResource(R.string.dbc_days_n, it) }
        ),
        destructive = true,
        confirmEnabled = !busy && blocked == null && p.rows > 0
    ) {
        if (rule.safetyBackup && !p.db.rebuildable) Text(stringResource(R.string.dbc_pv_safety), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        if (rule.cascadeTables.isNotEmpty()) Text(stringResource(R.string.dbc_pv_cascade, rule.cascadeTables.joinToString()), style = MaterialTheme.typography.bodySmall)
        if (p.sample.isNotEmpty()) {
            Text(stringResource(R.string.dbc_pv_sample), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            p.sample.forEach { row -> Text(row.values.joinToString(" · ") { it.take(40) }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(stringResource(R.string.dbc_pv_report_after), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}
