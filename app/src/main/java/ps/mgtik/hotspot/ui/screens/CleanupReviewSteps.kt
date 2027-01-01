package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.cleanup.LogsClearResult
import ps.mgtik.hotspot.domain.cleanup.AgeBucket
import ps.mgtik.hotspot.domain.cleanup.Breakdown
import ps.mgtik.hotspot.domain.cleanup.BreakdownKind
import ps.mgtik.hotspot.domain.cleanup.CleanupAnalyzer
import ps.mgtik.hotspot.domain.cleanup.CleanupField
import ps.mgtik.hotspot.domain.cleanup.CleanupFilterEngine
import ps.mgtik.hotspot.domain.cleanup.CleanupItem
import ps.mgtik.hotspot.domain.cleanup.CleanupPresets
import ps.mgtik.hotspot.domain.cleanup.CleanupReport
import ps.mgtik.hotspot.domain.cleanup.CleanupScope
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.CleanupUnits
import ps.mgtik.hotspot.domain.cleanup.ConditionDraft
import ps.mgtik.hotspot.domain.cleanup.FieldType
import ps.mgtik.hotspot.domain.cleanup.FilterCondition
import ps.mgtik.hotspot.domain.cleanup.OutcomeKind
import ps.mgtik.hotspot.domain.cleanup.PresetRisk
import ps.mgtik.hotspot.domain.cleanup.StopReason
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.CleanupPhase
import ps.mgtik.hotspot.ui.viewmodel.CleanupStep
import ps.mgtik.hotspot.ui.viewmodel.CleanupUiState
import ps.mgtik.hotspot.ui.viewmodel.CleanupViewModelBase
import java.util.Locale

private const val MAX_REPORT_ROWS = 300

// ───────────── الخطوة 3: المعاينة والتحليل والاستثناء (قراءة فقط، لا حذف هنا) ─────────────

@Composable
internal fun ReviewStep(s: CleanupUiState, vm: CleanupViewModelBase) {
    var showSave by remember { mutableStateOf(false) }
    val preview = s.preview
    if (s.phase == CleanupPhase.LOADING || preview == null) {
        StepFrame {
            item(key = "reading") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.clw_reading), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        return
    }
    val analysis = s.analysis
    val query = s.resultQuery.trim()
    val shown = remember(preview, query) {
        if (query.isEmpty()) preview.matched else preview.matched.filter { it.label.contains(query, ignoreCase = true) || it.key.contains(query, ignoreCase = true) }
    }
    StepFrame(bottom = {
        s.errorRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (!s.hasSomethingToDelete) Text(stringResource(R.string.clw_nothing_selected), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            OutlinedButton(onClick = { vm.goTo(CleanupStep.CRITERIA) }) { Text(stringResource(R.string.clw_back_criteria)) }
            Button(onClick = { vm.goTo(CleanupStep.CONFIRM) }, enabled = s.canOpenConfirm, modifier = Modifier.weight(1f)) {
                Text(if (s.clearsWholeBuffer) stringResource(R.string.clw_continue_confirm_logs) else stringResource(R.string.clw_continue_confirm, s.selectedItems.size))
            }
        }
    }) {
        item(key = "summary") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Text(stringResource(R.string.clw_review_found, preview.matched.size, preview.total), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.clw_review_eligible, preview.eligible.size))
                    if (preview.protectedMatched.isNotEmpty()) Text(stringResource(R.string.clw_review_protected, preview.protectedMatched.size), color = MaterialTheme.colorScheme.error)
                    if (!s.clearsWholeBuffer) {
                        if (preview.eligible.size > ps.mgtik.hotspot.ui.viewmodel.MANUAL_MAX_ITEMS) Text(stringResource(R.string.umc_manual_limit, ps.mgtik.hotspot.ui.viewmodel.MANUAL_MAX_ITEMS))
                        if (s.excludedCount > 0) Text(stringResource(R.string.clw_review_excluded, s.excludedCount))
                        Text(stringResource(R.string.clw_review_selected, s.selectedItems.size), fontWeight = FontWeight.Medium)
                    }
                    val usage = analysis?.usageBytes
                    if (usage != null && usage > 0L) Text(stringResource(R.string.clw_usage, formatBytes(usage)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (s.drafts.isNotEmpty()) TextButton(onClick = { showSave = true }) { Text(stringResource(R.string.clw_save_template)) }
                }
            }
        }
        if (analysis != null) analysis.breakdowns.forEach { b ->
            item(key = "bd_" + b.kind.name) { BreakdownCard(b, analysis.eligibleCount) }
        }
        item(key = "results_header") {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.umc_results_title), fontWeight = FontWeight.Bold)
                    if (!s.clearsWholeBuffer) Row {
                        TextButton(onClick = vm::selectAll) { Text(stringResource(R.string.umc_select_all)) }
                        TextButton(onClick = vm::selectNone) { Text(stringResource(R.string.umc_select_none)) }
                    }
                }
                if (preview.matched.size > 5) OutlinedTextField(
                    value = s.resultQuery, onValueChange = vm::setResultQuery, singleLine = true,
                    label = { Text(stringResource(R.string.clw_search_results)) }, modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (shown.isEmpty()) item(key = "empty") {
            MgtikEmptyStateWithAction(icon = Icons.Default.SearchOff, title = stringResource(R.string.umc_results_empty), modifier = Modifier.fillMaxWidth())
        }
        items(shown, key = { it.key }, contentType = { "result" }) { item ->
            ResultRow(item, s, vm)
        }
    }
    if (showSave) SaveTemplateDialog(vm, s.loadedTemplateName.orEmpty()) { showSave = false }
}

@Composable
internal fun bucketLabel(kind: BreakdownKind, key: String): String = when {
    key == CleanupAnalyzer.UNKNOWN -> stringResource(R.string.clw_unknown)
    kind == BreakdownKind.AGE -> stringResource(
        when (key) {
            AgeBucket.D7 -> R.string.clw_age_d7
            AgeBucket.D30 -> R.string.clw_age_d30
            AgeBucket.D90 -> R.string.clw_age_d90
            else -> R.string.clw_age_d90p
        }
    )
    kind == BreakdownKind.STATE || kind == BreakdownKind.LEVEL -> cleanupStateRes(key)?.let { stringResource(it) } ?: key
    else -> key
}

private fun breakdownTitle(kind: BreakdownKind): Int = when (kind) {
    BreakdownKind.STATE -> R.string.clw_breakdown_state
    BreakdownKind.PROFILE -> R.string.clw_breakdown_profile
    BreakdownKind.AGE -> R.string.clw_breakdown_age
    BreakdownKind.LEVEL -> R.string.clw_breakdown_level
}

@Composable
private fun BreakdownCard(b: Breakdown, total: Int) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(breakdownTitle(b.kind)), fontWeight = FontWeight.Bold)
            b.buckets.forEach { bucket ->
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(bucketLabel(b.kind, bucket.key), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(bucket.count.toString(), style = MaterialTheme.typography.labelLarge)
                    }
                    LinearProgressIndicator(progress = { if (total <= 0) 0f else (bucket.count.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** نص شرط مقروء بوحدات المستخدم (أيام/GiB…) لا بالقيم الخام. */
@Composable
internal fun conditionText(c: FilterCondition): String {
    val d = ConditionDraft.fromCondition(0, c)
    val value = when (c.field.type) {
        FieldType.BYTES -> d.text + " " + stringResource(cleanupDataUnitRes(d.dataUnit))
        FieldType.SECONDS -> d.text + " " + stringResource(cleanupSpanUnitRes(d.spanUnit))
        FieldType.STATE -> cleanupStateRes(c.value)?.let { stringResource(it) } ?: c.value
        else -> d.text
    }
    return stringResource(cleanupFieldRes(c.field)) + " " + stringResource(cleanupOpRes(c.op)) + " " + value
}

@Composable
private fun ResultRow(item: CleanupItem, s: CleanupUiState, vm: CleanupViewModelBase) {
    val selectable = !s.clearsWholeBuffer
    val checked = item.key in s.selectedKeys
    val reasons = remember(item.key, s.previewFilter) { if (s.previewShowsAll) emptyList<FilterCondition>() else CleanupFilterEngine.matchedConditions(item, s.previewFilter) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        if (selectable) Checkbox(checked = checked && !item.isProtected, onCheckedChange = { vm.toggle(item.key) }, enabled = s.phase == CleanupPhase.PREVIEWED && !item.isProtected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
            Text(item.label.ifBlank { item.key }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(summaryLine(item), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            val why = reasons.map { conditionText(it) }
            if (!item.isProtected) {
                if (s.previewShowsAll) Text(stringResource(R.string.clw_why_whole_log), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else if (why.isNotEmpty()) Text(stringResource(R.string.clw_why) + " " + why.joinToString(" • "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            item.protectedReason?.let {
                Text(stringResource(R.string.umc_protected_badge, stringResource(cleanupProtectRes(it))), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            if (selectable && !item.isProtected && !checked) Text(stringResource(R.string.clw_excluded_badge), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}

@Composable
private fun summaryLine(item: CleanupItem): String {
    val parts = mutableListOf<String>()
    if (item.target == CleanupTarget.ROUTER_LOGS) {
        item.state(CleanupField.LOG_LEVEL)?.let { parts += it }
        item.text(CleanupField.LOG_TOPICS)?.let { parts += it }
        item.num(CleanupField.LOG_TIME)?.let { parts += CleanupUnits.formatRouterTime(it) }
        return parts.joinToString(" • ")
    }
    if (item.target == CleanupTarget.HOTSPOT_USERS) {
        item.state(CleanupField.HS_USER_STATE)?.let { st -> parts += cleanupStateRes(st)?.let { stringResource(it) } ?: st }
        item.text(CleanupField.HS_USER_PROFILE)?.let { parts += it }
        item.num(CleanupField.HS_USER_TOTAL_BYTES)?.let { parts += formatBytes(it) }
        return parts.joinToString(" • ")
    }
    val stateField = if (item.target == CleanupTarget.USERS) CleanupField.USER_STATE else CleanupField.SESSION_STATE
    item.state(stateField)?.let { st -> parts += cleanupStateRes(st)?.let { stringResource(it) } ?: st }
    if (item.target == CleanupTarget.USERS) {
        item.text(CleanupField.USER_PROFILE)?.let { parts += it }
        item.num(CleanupField.USER_TOTAL_BYTES)?.let { parts += formatBytes(it) }
        item.num(CleanupField.USER_LAST_SEEN_AGE)?.let { parts += formatDays(it) }
    } else {
        item.num(CleanupField.SESSION_BYTES)?.let { parts += formatBytes(it) }
        (item.num(CleanupField.SESSION_ENDED_AGE) ?: item.num(CleanupField.SESSION_AGE))?.let { parts += formatDays(it) }
    }
    return parts.joinToString(" • ")
}

private fun formatDays(sec: Long): String = if (sec >= 86_400L) "${sec / 86_400L} d" else "${sec / 3_600L} h"

// ───────────── الخطوة 4: التأكيد والتنفيذ والتقرير (الحذف هنا فقط) ─────────────

@Composable
internal fun ConfirmStep(s: CleanupUiState, vm: CleanupViewModelBase) {
    val preview = s.preview
    when {
        s.phase == CleanupPhase.RUNNING -> StepFrame {
            item(key = "progress") { ProgressCard(s, vm) }
        }
        s.phase == CleanupPhase.DONE -> {
            val report = s.report
            val logs = s.logsResult
            StepFrame(bottom = {
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    OutlinedButton(onClick = vm::newPreview) { Text(stringResource(R.string.umc_report_new_preview)) }
                    Button(onClick = vm::restart, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.clw_new_cleanup)) }
                }
            }) {
                if (logs != null) item(key = "logs_result") { LogsResultCard(logs) }
                if (report != null) {
                    item(key = "report") { ReportSummary(report) }
                    val problems = report.results.filter { it.second.kind != OutcomeKind.DELETED }
                    items(problems.take(MAX_REPORT_ROWS), key = { it.first.key }, contentType = { "problem" }) { (item, outcome) ->
                        Column(Modifier.fillMaxWidth()) {
                            Text(item.label, fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(cleanupOutcomeRes(outcome.kind)) + if (outcome.detail.isNotBlank()) " — ${outcome.detail}" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        preview == null -> StepFrame(bottom = {
            OutlinedButton(onClick = { vm.goTo(CleanupStep.CRITERIA) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clw_back_criteria)) }
        }) {}
        else -> StepFrame(bottom = {
            OutlinedButton(onClick = { vm.goTo(CleanupStep.REVIEW) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clw_back_review)) }
        }) {
            item(key = "confirm") { ConfirmCard(s, vm) }
        }
    }
}

@Composable
private fun ConfirmCard(s: CleanupUiState, vm: CleanupViewModelBase) {
    val preview = s.preview ?: return
    val count = if (s.clearsWholeBuffer) preview.total else s.selectedItems.size
    val highRisk = s.presetId?.let { CleanupPresets.byId(it).risk == PresetRisk.HIGH } == true
    val firstBreakdown = s.analysis?.breakdowns?.firstOrNull()
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.clw_confirm_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (s.clearsWholeBuffer) Text(stringResource(R.string.cl_logs_summary, preview.total, preview.matched.size), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
            else {
                Text(stringResource(R.string.clw_confirm_will_delete, count, stringResource(targetRes(s.target))), fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.clw_confirm_excluded, s.excludedCount, preview.protectedMatched.size), style = MaterialTheme.typography.bodySmall)
                if (firstBreakdown != null) Text(
                    firstBreakdown.buckets.map { bucketLabel(firstBreakdown.kind, it.key) + ": " + it.count }.joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                stringResource(when (s.target) {
                    CleanupTarget.USERS -> R.string.umc_effect_users
                    CleanupTarget.HOTSPOT_USERS -> R.string.cl_effect_hs_users
                    CleanupTarget.ROUTER_LOGS -> R.string.cl_effect_logs
                    else -> R.string.umc_effect_sessions
                }),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (highRisk) Text(stringResource(R.string.clw_confirm_high_risk), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (s.target.scope == CleanupScope.UM && !s.clearsWholeBuffer) Text(stringResource(R.string.clw_confirm_backup), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.clw_confirm_irreversible), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = s.confirmText, onValueChange = vm::setConfirmText, singleLine = true,
                label = { Text(stringResource(R.string.umc_confirm_hint, count)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth()
            )
            s.errorRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (s.clearsWholeBuffer && s.errorRes != null) s.errorDetail?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            Button(
                onClick = vm::execute, enabled = s.canDelete, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
            ) { Text(if (s.clearsWholeBuffer) stringResource(R.string.cl_clear_logs_button) else stringResource(R.string.umc_delete_button, count)) }
        }
    }
}

@Composable
private fun ProgressCard(s: CleanupUiState, vm: CleanupViewModelBase) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            if (s.clearsWholeBuffer) {
                // مسح السجل أمر واحد لا يتجزأ ولا يُوقف: شريط غير محدد المدى وبلا زر إيقاف
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.cl_logs_running))
            } else {
                LinearProgressIndicator(progress = { if (s.progressTotal == 0) 0f else s.progressDone.toFloat() / s.progressTotal }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.umc_progress, s.progressDone, s.progressTotal))
                OutlinedButton(onClick = vm::requestStop) { Text(stringResource(R.string.umc_stop)) }
            }
        }
    }
}

@Composable
private fun ReportSummary(r: CleanupReport) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.umc_report_title), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.umc_report_duration, ((r.finishedAtMillis - r.startedAtMillis) / 1000).toInt()), style = MaterialTheme.typography.bodySmall)
            OutcomeKind.entries.forEach { k ->
                val n = r.results.count { it.second.kind == k }
                if (n > 0) Text("${stringResource(cleanupOutcomeRes(k))}: $n")
            }
            r.stopReason?.let {
                Text(
                    stringResource(
                        when (it) {
                            StopReason.USER_REQUESTED -> R.string.umc_stop_user_requested
                            StopReason.CONNECTION_LOST -> R.string.umc_stop_connection_lost
                            StopReason.REPEATED_FAILURES -> R.string.umc_stop_repeated_failures
                        }
                    ),
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (r.deleted == r.selected && r.selected > 0) Text(stringResource(R.string.umc_report_all_ok))
            if (r.results.count { it.second.kind != OutcomeKind.DELETED } > 0) Text(stringResource(R.string.umc_report_errors), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun LogsResultCard(r: LogsClearResult) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.umc_report_title), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.cl_logs_result, r.before, r.after?.toString() ?: "?", r.removed))
            if (!r.restored) Text(stringResource(R.string.cl_logs_not_restored, r.originalLines), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            if (r.after == null) Text(stringResource(R.string.cl_logs_verify_failed), color = MaterialTheme.colorScheme.error)
            if (r.unchanged) Text(stringResource(R.string.cl_logs_unchanged), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
    }
}
