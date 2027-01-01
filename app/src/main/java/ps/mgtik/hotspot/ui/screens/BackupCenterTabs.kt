@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.backuppolicy.AlertText
import ps.mgtik.hotspot.data.backuppolicy.TemplateText
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.CenterUiState
import java.time.ZoneId

private val MaxWidth = 640.dp

// ═══════════════════════════ الرئيسية ═══════════════════════════

@Composable
internal fun BackupHomeTab(
    s: CenterUiState, onQuick: (String) -> Unit, onNewPolicy: () -> Unit, onPickFolder: () -> Unit, onOpenPolicies: () -> Unit, onRunPolicy: (String) -> Unit
) {
    val zone = ZoneId.systemDefault()
    val inv = s.inventory
    val connected = s.connection == RouterConnectionState.CONNECTED
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = MaxWidth).fillMaxSize(), contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            if (!connected) item(key = "offline") { InfoCard(stringResource(R.string.bkc_offline_banner), warn = true) }
            if (s.alerts.isNotEmpty()) item(key = "alerts") { AlertsCard(s.alerts, s.policies, s.nowMillis) }
            item(key = "domains") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    BackupDomain.entries.forEach { d -> DomainCard(d, s, zone) }
                }
            }
            item(key = "quick_t") { BkcSectionTitle(stringResource(R.string.bkc_quick_title)) }
            item(key = "quick") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    (BackupTemplates.builtIn + s.userTemplates).forEach { t -> TemplateTile(t) { onQuick(t.id) } }
                }
            }
            item(key = "storage") { StorageCard(s, onPickFolder) }
            val upcoming = s.policies.mapNotNull { p -> PolicyMath.nextRun(p, s.nowMillis, zone)?.let { p to it } }.sortedBy { it.second }.take(3)
            item(key = "upcoming_t") { BkcSectionTitle(stringResource(R.string.bkc_upcoming_title)) }
            if (upcoming.isEmpty()) item(key = "upcoming_empty") {
                MgtikEmptyStateWithAction(icon = Icons.Default.Backup, title = stringResource(R.string.bkc_no_schedule), hint = stringResource(R.string.bkc_no_schedule_hint), modifier = Modifier.fillMaxWidth())
            } else items(upcoming, key = { "up_" + it.first.id }) { (p, at) ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(bkcFormatDate(at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onRunPolicy(p.id) }, enabled = connected && !s.busy) { Icon(Icons.Default.PlayArrow, stringResource(R.string.bkc_run_now)) }
                    }
                }
            }
            item(key = "new_policy") {
                OutlinedButton(onClick = onNewPolicy, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bkc_new_policy)) }
            }
            if (s.runs.isNotEmpty()) {
                item(key = "runs_t") { BkcSectionTitle(stringResource(R.string.bkc_recent_runs)) }
                items(s.runs.take(5), key = { "run_${it.startedAtMillis}_${it.policyId}_${it.status}" }) { r -> RunRow(r) }
                item(key = "runs_more") { TextButton(onClick = onOpenPolicies) { Text(stringResource(R.string.bkc_all_policies)) } }
            }
        }
    }
}

@Composable
private fun InfoCard(text: String, warn: Boolean = false) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (warn) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Icon(if (warn) Icons.Default.Warning else Icons.Default.Info, null)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun AlertsCard(alerts: List<BackupAlert>, policies: List<BackupPolicy>, now: Long) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Text(stringResource(R.string.bkc_alerts_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            alerts.take(6).forEach { a ->
                val color = when (a.severity) { AlertSeverity.ERROR -> MaterialTheme.colorScheme.error; AlertSeverity.WARNING -> MaterialTheme.colorScheme.tertiary; AlertSeverity.INFO -> MaterialTheme.colorScheme.primary }
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Icon(if (a.severity == AlertSeverity.INFO) Icons.Default.Info else if (a.severity == AlertSeverity.ERROR) Icons.Default.Error else Icons.Default.Warning, null, tint = color)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(AlertText.title(a.code)), fontWeight = FontWeight.Bold, color = color)
                        policies.firstOrNull { it.id == a.subject }?.let { Text(it.name, style = MaterialTheme.typography.labelMedium) }
                        if (a.code == AlertCode.STALE_BACKUP) Text(bkcAge(now, now - a.arg), style = MaterialTheme.typography.labelMedium)
                        Text(stringResource(AlertText.body(a.code)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (a.detail.isNotBlank()) Text(a.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** بطاقة حماية لمجال واحد (User Manager أو إعدادات الراوتر): آخر نسخة سليمة وأماكن وجودها والموعد القادم. */
@Composable
private fun DomainCard(d: BackupDomain, s: CenterUiState, zone: ZoneId) {
    val items = s.inventory.items.filter { it.kind.domain == d && it.status == ItemStatus.OK }
    val last = items.maxByOrNull { it.createdAtMillis }
    val locations = last?.copies?.map { it.location }?.distinct().orEmpty()
    val next = s.policies.filter { p -> p.kinds.any { it.domain == d } }.mapNotNull { PolicyMath.nextRun(it, s.nowMillis, zone) }.minOrNull()
    val ageDays = last?.let { (s.nowMillis - it.createdAtMillis).coerceAtLeast(0) / 86_400_000L }
    val dot = when { ageDays == null -> MaterialTheme.colorScheme.error; ageDays <= 2 -> MaterialTheme.colorScheme.primary; ageDays <= 8 -> MaterialTheme.colorScheme.tertiary; else -> MaterialTheme.colorScheme.error }
    val container = if (d == BackupDomain.USER_MANAGER) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = container.copy(alpha = 0.35f))) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                Text(stringResource(if (d == BackupDomain.USER_MANAGER) R.string.bkc_domain_um else R.string.bkc_domain_router), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(stringResource(if (d == BackupDomain.USER_MANAGER) R.string.bkc_domain_um_d else R.string.bkc_domain_router_d), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BkcMetric(stringResource(R.string.bkc_last_good), last?.let { bkcAge(s.nowMillis, it.createdAtMillis) } ?: stringResource(R.string.rb_never))
            BkcMetric(stringResource(R.string.bkc_count), items.size.toString())
            BkcMetric(stringResource(R.string.bkc_next_run), next?.let { bkcFormatDate(it) } ?: stringResource(R.string.bkc_not_scheduled))
            if (locations.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                locations.forEach { MgtikStatusChip(stringResource(bkcLocRes(it)), StatusTone.INFO) }
            }
        }
    }
}

@Composable
private fun TemplateTile(t: BackupTemplate, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.widthIn(min = 150.dp, max = 190.dp)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Icon(Icons.Default.Backup, null, tint = MaterialTheme.colorScheme.primary)
            Text(TemplateText.name(t.id)?.let { stringResource(it) } ?: t.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(TemplateText.desc(t.id)?.let { stringResource(it) } ?: bkcScheduleText(t.schedule), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StorageCard(s: CenterUiState, onPickFolder: () -> Unit) {
    val info = s.inventory.routerInfo
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.bkc_storage_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            BkcMetric(stringResource(R.string.bkc_loc_router), info?.freeBytes?.let { stringResource(R.string.bkc_free_fmt, bkcSize(it)) } ?: "--")
            BkcMetric(stringResource(R.string.bkc_loc_vault), stringResource(R.string.bkc_vault_note))
            val f = s.defaultFolder
            val ok = f.treeUri.isNotBlank() && s.inventory.folders[f.treeUri] != false
            BkcMetric(stringResource(R.string.bkc_loc_phone), if (f.treeUri.isBlank()) stringResource(R.string.bkc_folder_none) else f.label.ifBlank { "…" } + if (ok) " ✓" else " ✗")
            if (f.treeUri.isNotBlank() && !ok) Text(stringResource(R.string.bkal_folder_b), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = onPickFolder, Modifier.fillMaxWidth()) {
                Icon(Icons.Default.FolderOpen, null); Text(stringResource(if (f.treeUri.isBlank()) R.string.bkc_choose_folder else R.string.bkc_change_folder), Modifier.padding(start = Dimens.SpaceSM))
            }
        }
    }
}

@Composable
internal fun RunRow(r: PolicyRun) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.policyName, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                MgtikStatusChip(stringResource(bkcRunStatusRes(r.status)), bkcRunTone(r.status))
            }
            Text(bkcFormatDate(r.startedAtMillis), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            r.outcomes.forEach { o ->
                Text(
                    (if (o.ok) "✓ " else "✗ ") + stringResource(bkcKindRes(o.kind)) + " → " + stringResource(bkcLocRes(o.location)) + if (!o.ok && o.error.isNotBlank()) " — ${o.error}" else "",
                    style = MaterialTheme.typography.labelSmall, color = if (o.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            if (r.outcomes.isEmpty() && r.message.isNotBlank()) Text(r.message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ═══════════════════════════ المكتبة ═══════════════════════════

private enum class KindFilter { ALL, UM, CFG, RSC }
private enum class LocFilter { ALL, ROUTER, PHONE, VAULT }

@Composable
internal fun BackupLibraryTab(
    s: CenterUiState, canCopyToPhone: Boolean,
    onRestore: (CatalogItem) -> Unit, onCopyToPhone: (CatalogItem) -> Unit, onExport: (CatalogItem) -> Unit, onDelete: (CatalogItem) -> Unit
) {
    var kind by rememberSaveable { mutableStateOf(KindFilter.ALL) }
    var loc by rememberSaveable { mutableStateOf(LocFilter.ALL) }
    var failedOnly by rememberSaveable { mutableStateOf(false) }
    val connected = s.connection == RouterConnectionState.CONNECTED
    val items = s.inventory.items.filter { i ->
        (kind == KindFilter.ALL || (kind == KindFilter.UM && i.kind == BackupKind.UM_DATABASE) || (kind == KindFilter.CFG && i.kind == BackupKind.ROUTER_BINARY) || (kind == KindFilter.RSC && i.kind == BackupKind.ROUTER_SCRIPT)) &&
            (loc == LocFilter.ALL || i.copies.any { c -> (loc == LocFilter.ROUTER && c.location == CopyLocation.ROUTER) || (loc == LocFilter.PHONE && c.location == CopyLocation.LOCAL_FOLDER) || (loc == LocFilter.VAULT && c.location == CopyLocation.DEVICE_VAULT) }) &&
            (!failedOnly || i.status == ItemStatus.FAILED)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = MaxWidth).fillMaxSize(), contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            if (!s.inventory.routerLive) item(key = "stale") {
                InfoCard(if (s.inventory.routerReadAtMillis > 0) stringResource(R.string.bkc_router_stale, bkcFormatDate(s.inventory.routerReadAtMillis)) else stringResource(R.string.bkc_router_unknown), warn = true)
            }
            item(key = "filters") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        KindFilter.entries.forEach { k ->
                            FilterChip(selected = kind == k, onClick = { kind = k }, label = {
                                Text(stringResource(when (k) { KindFilter.ALL -> R.string.bkc_f_all; KindFilter.UM -> R.string.bkc_kind_um; KindFilter.CFG -> R.string.bkc_kind_cfg; KindFilter.RSC -> R.string.bkc_kind_rsc }))
                            })
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        LocFilter.entries.forEach { l ->
                            FilterChip(selected = loc == l, onClick = { loc = l }, label = {
                                Text(stringResource(when (l) { LocFilter.ALL -> R.string.bkc_f_anywhere; LocFilter.ROUTER -> R.string.bkc_loc_router; LocFilter.PHONE -> R.string.bkc_loc_phone; LocFilter.VAULT -> R.string.bkc_loc_vault }))
                            })
                        }
                        FilterChip(selected = failedOnly, onClick = { failedOnly = !failedOnly }, label = { Text(stringResource(R.string.bkc_f_failed)) })
                    }
                }
            }
            if (items.isEmpty() && !s.loading) item(key = "empty") {
                MgtikEmptyStateWithAction(icon = Icons.Default.Backup, title = stringResource(R.string.bkc_lib_empty), hint = stringResource(R.string.bkc_lib_empty_hint), modifier = Modifier.fillMaxWidth())
            }
            items(items, key = { it.key }, contentType = { "bk_item" }) { i ->
                ItemCard(i, s.nowMillis, connected && !s.busy, !s.busy, canCopyToPhone, onRestore, onCopyToPhone, onExport, onDelete)
            }
        }
    }
}

@Composable
private fun ItemCard(
    i: CatalogItem, now: Long, canRouterOps: Boolean, canLocalOps: Boolean, canCopyToPhone: Boolean,
    onRestore: (CatalogItem) -> Unit, onCopyToPhone: (CatalogItem) -> Unit, onExport: (CatalogItem) -> Unit, onDelete: (CatalogItem) -> Unit
) {
    val failed = i.status == ItemStatus.FAILED
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(i.baseName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                MgtikStatusChip(stringResource(bkcKindRes(i.kind)), if (i.kind == BackupKind.UM_DATABASE) StatusTone.INFO else StatusTone.NEUTRAL)
                MgtikStatusChip(stringResource(bkcOriginRes(i.origin)), StatusTone.NEUTRAL)
                when {
                    failed -> MgtikStatusChip(stringResource(R.string.bkc_run_failed), StatusTone.ERROR)
                    i.status == ItemStatus.RUNNING -> MgtikStatusChip(stringResource(R.string.bkc_running), StatusTone.WARNING)
                    i.anyCorrupt -> MgtikStatusChip(stringResource(R.string.bkc_corrupt), StatusTone.ERROR)
                    else -> MgtikStatusChip(stringResource(R.string.bkc_ok), StatusTone.SUCCESS)
                }
            }
            Text(
                listOfNotNull(i.createdAtMillis.takeIf { it > 0 }?.let { bkcFormatDate(it) }, i.sizeBytes.takeIf { it > 0 }?.let { bkcSize(it) }, i.userCount?.let { stringResource(R.string.bkc_users_fmt, it) }).joinToString(" · ").ifBlank { "--" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (failed) Text(i.error.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else {
                // أين توجد كل نسخة: وضوح تام لمكان التخزين
                i.copies.forEach { c ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                        MgtikStatusChip("✓ " + stringResource(bkcLocRes(c.location)), if (c.corrupt) StatusTone.ERROR else StatusTone.SUCCESS)
                        Text(c.displayName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    TextButton(onClick = { onRestore(i) }, enabled = canRouterOps) { Icon(Icons.Default.Restore, null); Text(stringResource(R.string.rb_restore), Modifier.padding(start = Dimens.SpaceXS)) }
                    if (i.kind.isRouterFile && i.copy(CopyLocation.ROUTER) != null && i.copy(CopyLocation.LOCAL_FOLDER) == null && canCopyToPhone)
                        TextButton(onClick = { onCopyToPhone(i) }, enabled = canRouterOps) { Icon(Icons.Default.Download, null); Text(stringResource(R.string.bkc_copy_phone), Modifier.padding(start = Dimens.SpaceXS)) }
                    if (i.copy(CopyLocation.ROUTER) != null || i.copy(CopyLocation.DEVICE_VAULT) != null)
                        IconButton(onClick = { onExport(i) }, enabled = canLocalOps) { Icon(Icons.Default.Download, stringResource(R.string.bkc_export)) }
                    IconButton(onClick = { onDelete(i) }, enabled = canLocalOps) { Icon(Icons.Default.Delete, stringResource(R.string.umdb_delete), tint = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

// ═══════════════════════════ السياسات ═══════════════════════════

@Composable
internal fun BackupPoliciesTab(
    s: CenterUiState, onNew: () -> Unit, onEdit: (String) -> Unit, onToggle: (String, Boolean) -> Unit, onRun: (String) -> Unit, onDeleteTemplate: (String) -> Unit
) {
    val zone = ZoneId.systemDefault()
    val connected = s.connection == RouterConnectionState.CONNECTED
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = MaxWidth).fillMaxSize(), contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            item(key = "new") { Button(onClick = onNew, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bkc_new_policy)) } }
            item(key = "precision") { Text(stringResource(R.string.bkc_precision_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (s.policies.isEmpty()) item(key = "empty") {
                MgtikEmptyStateWithAction(icon = Icons.Default.Backup, title = stringResource(R.string.bkc_pol_empty), hint = stringResource(R.string.bkc_pol_empty_hint), modifier = Modifier.fillMaxWidth())
            }
            items(s.policies, key = { it.id }, contentType = { "bk_policy" }) { p ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Switch(checked = p.enabled, onCheckedChange = { onToggle(p.id, it) })
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                            p.kinds.sortedBy { it.ordinal }.forEach { MgtikStatusChip(stringResource(bkcKindRes(it)), if (it == BackupKind.UM_DATABASE) StatusTone.INFO else StatusTone.NEUTRAL) }
                        }
                        BkcMetric(stringResource(R.string.bkc_when), bkcScheduleText(p.schedule))
                        BkcMetric(stringResource(R.string.bkc_where), bkcDestinationText(p))
                        BkcMetric(stringResource(R.string.bkc_keep), stringResource(R.string.bkc_keep_fmt, p.retention.keepLast) + if (p.retention.keepDays > 0) " · " + stringResource(R.string.bkc_keep_days_fmt, p.retention.keepDays) else "")
                        BkcMetric(stringResource(R.string.bkc_next_run), PolicyMath.nextRun(p, s.nowMillis, zone)?.let { bkcFormatDate(it) } ?: stringResource(R.string.bkc_not_scheduled))
                        p.lastStatus?.let { st ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                                MgtikStatusChip(stringResource(bkcRunStatusRes(st)), bkcRunTone(st))
                                Text(if (p.lastRunMillis > 0) bkcFormatDate(p.lastRunMillis) else "", style = MaterialTheme.typography.labelSmall)
                            }
                            if (p.lastMessage.isNotBlank() && st != PolicyRunStatus.SUCCESS) Text(p.lastMessage, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            OutlinedButton(onClick = { onRun(p.id) }, enabled = connected && !s.busy, modifier = Modifier.weight(1f)) { Icon(Icons.Default.PlayArrow, null); Text(stringResource(R.string.bkc_run_now), Modifier.padding(start = Dimens.SpaceXS), maxLines = 1) }
                            OutlinedButton(onClick = { onEdit(p.id) }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Edit, null); Text(stringResource(R.string.bkc_edit), Modifier.padding(start = Dimens.SpaceXS), maxLines = 1) }
                        }
                    }
                }
            }
            if (s.userTemplates.isNotEmpty()) {
                item(key = "tpl_t") { BkcSectionTitle(stringResource(R.string.bkc_my_templates)) }
                items(s.userTemplates, key = { "tpl_" + it.id }) { t ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(bkcScheduleText(t.schedule), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onDeleteTemplate(t.id) }) { Icon(Icons.Default.Delete, stringResource(R.string.umdb_delete), tint = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
}

