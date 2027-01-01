package ps.mgtik.hotspot.ui.screens.dbcenter

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.dbcenter.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.DbcUi
import ps.mgtik.hotspot.ui.viewmodel.LocalDatabaseCenterViewModel

@Composable
fun OverviewSection(s: DbcUi, busy: Boolean, onGo: (String) -> Unit, vm: LocalDatabaseCenterViewModel) {
    val report = s.report
    if (report == null) {
        if (!s.loading) ps.mgtik.hotspot.ui.designsystem.MgtikErrorState(stringResource(R.string.dbc_load_failed), onRetry = { vm.refresh() })
        return
    }
    HealthHero(report)
    Recommendations(report, busy, onGo, vm)
    StorageDistribution(report)
    ClassDistribution(report)
    ps.mgtik.hotspot.ui.designsystem.MgtikCollapsibleSection(
        title = stringResource(R.string.dbc_all_findings, report.health.findings.size), stateKey = "dbc_all_findings", initiallyExpanded = false
    ) {
        if (report.health.findings.isEmpty()) Text(stringResource(R.string.dbc_no_findings), style = MaterialTheme.typography.bodySmall)
        report.health.findings.forEach { FindingRow(it) }
    }
}

@Composable
private fun HealthHero(r: AnalysisReport) {
    val level = r.health.level
    val color = when (level) { HealthLevel.GOOD -> MaterialTheme.colorScheme.primary; HealthLevel.ATTENTION -> MaterialTheme.colorScheme.tertiary; HealthLevel.CRITICAL -> MaterialTheme.colorScheme.error }
    val track = MaterialTheme.colorScheme.surfaceVariant
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceLG)) {
            Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round)
                    val inset = 5.dp.toPx(); val sz = Size(size.width - inset * 2, size.height - inset * 2)
                    drawArc(track, 0f, 360f, false, topLeft = androidx.compose.ui.geometry.Offset(inset, inset), size = sz, style = stroke)
                    drawArc(color, -90f, 360f * r.health.score / 100f, false, topLeft = androidx.compose.ui.geometry.Offset(inset, inset), size = sz, style = stroke)
                }
                Text("${r.health.score}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Text(stringResource(when (level) { HealthLevel.GOOD -> R.string.dbc_health_good; HealthLevel.ATTENTION -> R.string.dbc_health_attention; HealthLevel.CRITICAL -> R.string.dbc_health_critical }),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
                Text(stringResource(R.string.dbc_health_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()
        KeyValue(stringResource(R.string.dbc_total_size), formatBytes(r.totalBytes))
        KeyValue(stringResource(R.string.dbc_total_rows), formatCount(r.totalRows))
        val reclaim = r.health.reclaimableBytes
        if (reclaim > 0) KeyValue(stringResource(R.string.dbc_reclaimable), "≈ " + formatBytes(reclaim))
        val core = r.lastBackupAt[DbId.CORE]
        KeyValue(stringResource(R.string.dbc_last_backup_core), core?.let { formatTime(it) } ?: stringResource(R.string.dbc_never))
    }
}

@Composable
private fun Recommendations(r: AnalysisReport, busy: Boolean, onGo: (String) -> Unit, vm: LocalDatabaseCenterViewModel) {
    val top = r.health.findings.filter { it.severity != Severity.INFO || it.cleanupRuleId != null || it.maintenanceAction != null }.take(5)
    Text(stringResource(R.string.dbc_recommendations), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    if (top.isEmpty()) { SectionCard { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary); Text(stringResource(R.string.dbc_all_good), style = MaterialTheme.typography.bodyMedium) } }; return }
    top.forEach { f ->
        SectionCard {
            FindingRow(f)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                f.cleanupRuleId?.let { id -> FilledTonalButton(enabled = !busy, onClick = { vm.previewCleanup(id); onGo("CLEANUP") }) { Icon(Icons.Default.CleaningServices, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.dbc_act_preview_cleanup)) } }
                f.maintenanceAction?.let { a ->
                    when (a) {
                        MaintenanceAction.CREATE_BACKUP -> FilledTonalButton(enabled = !busy, onClick = { vm.createBackup(f.db) }) { Icon(Icons.Default.Backup, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.dbc_act_backup_now)) }
                        else -> OutlinedButton(onClick = { onGo("MAINTAIN") }) { Text(stringResource(R.string.dbc_act_open_maintenance)) }
                    }
                }
            }
        }
    }
}

@Composable
fun FindingRow(f: Finding) {
    val c = severityColor(f.severity)
    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Icon(when (f.severity) { Severity.CRITICAL -> Icons.Default.Error; Severity.WARNING -> Icons.Default.Warning; Severity.INFO -> Icons.Default.Info }, null, tint = c, modifier = Modifier.size(20.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.title.text(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(f.reason.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(f.expected.text(), style = MaterialTheme.typography.bodySmall, color = c)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Chip(dbName(f.db), MaterialTheme.colorScheme.outline)
                f.table?.let { Chip(it, MaterialTheme.colorScheme.outline) }
            }
        }
    }
}

@Composable
private fun StorageDistribution(r: AnalysisReport) {
    Text(stringResource(R.string.dbc_storage), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    val max = r.stats.values.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1L) ?: 1L
    r.stats.values.forEach { st ->
        SectionCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(dbName(st.db), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(dbRole(st.db), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(formatBytes(st.totalBytes), style = MaterialTheme.typography.titleSmall)
            }
            RatioBar(st.totalBytes.toFloat() / max, MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Chip(stringResource(R.string.dbc_rows_n, formatCount(st.totalRows)))
                if (st.freeBytes > 0) Chip(stringResource(R.string.dbc_free_n, formatBytes(st.freeBytes)), MaterialTheme.colorScheme.tertiary)
                r.growthBytesPerDay[st.db]?.let { g -> Chip(stringResource(R.string.dbc_growth_n, (if (g >= 0) "+" else "-") + formatBytes(kotlin.math.abs(g))), MaterialTheme.colorScheme.secondary) }
            }
            val top = st.tables.take(4)
            val tmax = top.maxOfOrNull { it.bytes + it.indexBytes }?.coerceAtLeast(1L) ?: 1L
            top.forEach { t ->
                val p = TableCatalog.profile(t.db, t.table)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(p?.title?.text() ?: t.table, style = MaterialTheme.typography.bodySmall)
                        Text("${formatBytes(t.bytes + t.indexBytes)}${if (!t.sizeExact) " ≈" else ""} · ${formatCount(t.rows)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    RatioBar(((t.bytes + t.indexBytes).toFloat() / tmax), classColor(p?.dataClass), height = 5)
                }
            }
        }
    }
}

@Composable
private fun ClassDistribution(r: AnalysisReport) {
    val by = r.bytesByClass().filterValues { it > 0 }
    if (by.isEmpty()) return
    val total = by.values.sum().coerceAtLeast(1L)
    SectionCard {
        Text(stringResource(R.string.dbc_by_class), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        by.entries.sortedByDescending { it.value }.forEach { (c, b) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Chip(classLabel(c), classColor(c)); Text("${formatBytes(b)} · ${b * 100 / total}%", style = MaterialTheme.typography.labelSmall)
            }
            RatioBar(b.toFloat() / total, classColor(c), height = 5)
        }
    }
}
