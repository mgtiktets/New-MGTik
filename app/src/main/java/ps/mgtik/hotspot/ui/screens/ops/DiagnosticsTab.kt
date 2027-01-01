@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens.ops

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.data.IssueDetail
import ps.mgtik.hotspot.ops.diagnostics.Confidence
import ps.mgtik.hotspot.ops.diagnostics.Diagnoser
import ps.mgtik.hotspot.ops.diagnostics.IssueAggregator
import ps.mgtik.hotspot.ops.diagnostics.IssueCategory
import ps.mgtik.hotspot.ops.diagnostics.IssueDomain
import ps.mgtik.hotspot.ops.diagnostics.IssueLifecycle
import ps.mgtik.hotspot.ops.diagnostics.IssueReportFormatter
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary
import ps.mgtik.hotspot.ops.diagnostics.Trend
import ps.mgtik.hotspot.ops.timeline.CrashContext
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.DiagnosticsViewModel
import ps.mgtik.hotspot.ui.viewmodel.StatusMode
import ps.mgtik.hotspot.ui.viewmodel.TimeWindow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** تبويب Diagnostics: قائمة مشكلات مجمَّعة بالبصمة، ثم تفاصيل المشكلة مع تشخيص مبني على الأدلة. */
@Composable
internal fun DiagnosticsTab(onRemedy: (ps.mgtik.hotspot.ops.diagnostics.RemedyAction) -> Unit = {}, vm: DiagnosticsViewModel = hiltViewModel()) {
    val selected by vm.selected.collectAsState()
    val detail by vm.detail.collectAsState()
    androidx.activity.compose.BackHandler(enabled = selected != null) { vm.select(null) }
    if (selected != null) {
        val d = detail
        // التفاصيل تُحمَّل بعد الاختيار: حتى تصل نعرض زر الرجوع فقط (لا نلغي الاختيار)
        if (d == null) { TextButton(onClick = { vm.select(null) }) { Text(stringResource(R.string.ops_diag_back)) }; return }
        IssueDetailView(d, onBack = { vm.select(null) }, onStatus = { vm.changeStatus(d.issue.fingerprint, it) }, onSaveNote = { vm.saveNote(d.issue.fingerprint, it) }, onOpenChain = vm::openChain, onRemedy = onRemedy)
    } else {
        IssueList(vm)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IssueList(vm: DiagnosticsViewModel) {
    val f by vm.filters.collectAsState()
    val issues by vm.issues.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            item { Note(stringResource(R.string.ops_diag_api_note)) }
        }
        item {
            OutlinedTextField(
                value = f.query, onValueChange = { q -> vm.update { it.copy(query = q) } }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.ops_diag_search_hint)) }
            )
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusMode.entries.forEach { m ->
                    FilterChip(selected = f.status == m, onClick = { vm.update { it.copy(status = m) } }, label = { Text(stringResource(statusModeRes(m))) })
                }
                FilterChip(selected = f.domain == null, onClick = { vm.update { it.copy(domain = null) } }, label = { Text(stringResource(R.string.ops_diag_domain_all)) })
                IssueDomain.entries.forEach { d ->
                    FilterChip(selected = f.domain == d, onClick = { vm.update { it.copy(domain = d) } }, label = { Text(stringResource(domainRes(d))) })
                }
                FilterChip(selected = f.errorsOnly, onClick = { vm.update { it.copy(errorsOnly = !it.errorsOnly) } }, label = { Text(stringResource(R.string.ops_diag_sev_errors)) })
                TimeWindow.entries.forEach { w ->
                    FilterChip(selected = f.window == w, onClick = { vm.update { it.copy(window = w) } }, label = { Text(stringResource(windowRes(w))) })
                }
            }
        }
        if (issues.isEmpty()) item { Note(stringResource(R.string.ops_diag_empty)) }
        items(issues, key = { it.fingerprint }) { IssueCard(it, onClick = { vm.select(it.fingerprint) }) }
    }
}

@Composable
private fun IssueCard(i: IssueSummary, onClick: () -> Unit) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.ENGLISH) }
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(i.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(categoryRes(i.category)) + " · " + stringResource(domainRes(i.category.domain)),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(opsSeverityRes(i.severity)), style = MaterialTheme.typography.labelMedium, color = severityColor(i.severity), fontFamily = MgtikMono)
                Text(stringResource(statusRes(i.status)), style = MaterialTheme.typography.labelMedium)
                Text(stringResource(R.string.ops_diag_occurrences_fmt, i.occurrences), style = MaterialTheme.typography.labelMedium)
                Text(fmt.format(Date(i.lastSeenMs)), style = MaterialTheme.typography.labelMedium, fontFamily = MgtikMono)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IssueDetailView(d: IssueDetail, onBack: () -> Unit, onStatus: (IssueStatus) -> Unit, onSaveNote: (String) -> Unit, onOpenChain: (String) -> Unit, onRemedy: (ps.mgtik.hotspot.ops.diagnostics.RemedyAction) -> Unit) {
    val ctx = LocalContext.current
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH) }
    val diagnosis = remember(d.latest) { d.latest?.let(Diagnoser::diagnose) }
    var note by remember(d.issue.fingerprint) { mutableStateOf(d.issue.note.orEmpty()) }
    val issue = d.issue
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.ops_diag_back)) }
        Text(issue.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            stringResource(categoryRes(issue.category)) + " · " + stringResource(domainRes(issue.category.domain)) + " · " + stringResource(opsSeverityRes(issue.severity)),
            style = MaterialTheme.typography.labelLarge, color = severityColor(issue.severity)
        )
        // الحالة: الانتقالات المسموحة فقط؛ لا حلّ تلقائياً
        Text(stringResource(statusRes(issue.status)), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IssueLifecycle.allowedTransitions(issue.status).forEach { to ->
                AssistChip(onClick = { onStatus(to) }, label = { Text(stringResource(statusRes(to))) })
            }
        }
        Section(R.string.ops_diag_first_seen) { Mono(fmt.format(Date(issue.firstSeenMs))) }
        Section(R.string.ops_diag_last_seen) { Mono(fmt.format(Date(issue.lastSeenMs))) }
        Section(R.string.ops_diag_occurrences_fmt, issue.occurrences) {
            Text(stringResource(trendRes(d.trend)) + " · " + stringResource(R.string.ops_diag_recent_fmt, d.recentCount, d.previousCount), style = MaterialTheme.typography.bodyMedium)
        }
        if (d.versions.isNotEmpty()) Section(R.string.ops_diag_sec_versions) { d.versions.forEach { (v, c) -> Mono("$v  ×$c") } }

        if (diagnosis != null) {
            val cause = DiagnosticsText.causes[diagnosis.causeCode]?.let { stringResource(it) } ?: diagnosis.causeCode
            Section(R.string.ops_diag_sec_diagnosis) {
                Text(cause, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(confidenceRes(diagnosis.confidence)), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Section(R.string.ops_diag_sec_evidence) {
                diagnosis.evidence.forEach { e ->
                    val label = DiagnosticsText.evidence[e.kind]?.let { stringResource(it) } ?: e.kind
                    Mono("$label: ${e.value}")
                }
            }
            Section(R.string.ops_diag_sec_steps) {
                diagnosis.stepCodes.forEachIndexed { n, s ->
                    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("${n + 1}. " + (DiagnosticsText.steps[s]?.let { stringResource(it) } ?: s), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        ps.mgtik.hotspot.ops.diagnostics.Remedies.forStep(s)?.let { a ->
                            TextButton(onClick = { onRemedy(a) }) {
                                Text(stringResource(if (a is ps.mgtik.hotspot.ops.diagnostics.RemedyAction.InsertTemplate) R.string.ops_remedy_insert_template else R.string.ops_remedy_open_conn))
                            }
                        }
                    }
                }
            }
        }
        d.latest?.stackTrace?.let { st ->
            Section(R.string.ops_diag_sec_stack) {
                SelectionContainer { Text(st, fontFamily = MgtikMono, fontSize = 11.sp, modifier = Modifier.horizontalScroll(rememberScrollState())) }
            }
        }
        d.latest?.takeIf { it.kind.name == "CRASH" }?.responseBody?.let { ctxText ->
            Section(R.string.ops_diag_sec_context) { SelectionContainer { Text(ctxText, fontFamily = MgtikMono, fontSize = 11.sp, modifier = Modifier.horizontalScroll(rememberScrollState())) } }
        }
        Section(R.string.ops_diag_sec_related) {
            val corr = d.latest?.correlationId
            if (corr == null || d.related.size <= 1) Text(stringResource(R.string.ops_diag_no_related), style = MaterialTheme.typography.bodySmall)
            else { Mono(corr); d.related.forEach { Mono(relatedLine(it, fmt)) } }
            corr?.let { OutlinedButton(onClick = { onOpenChain(it) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_tl_open_monitor)) } }
        }
        // سياق الانهيار: عمليات سُجّلت قبله مباشرة (تجاور زمني فقط، وليس إثبات سببية)
        d.latest?.takeIf { it.kind.name == "CRASH" }?.let { c ->
            val ids = remember(c.responseBody) { CrashContext.correlationIds(c.responseBody) }
            if (ids.isNotEmpty()) Section(R.string.ops_tl_crash_ctx_title) {
                Text(stringResource(R.string.ops_tl_crash_ctx_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ids.forEach { id -> OutlinedButton(onClick = { onOpenChain(id) }, modifier = Modifier.fillMaxWidth()) { Text(id, fontFamily = MgtikMono, fontSize = 11.sp) } }
            }
        }
        if (d.timeline.isNotEmpty()) Section(R.string.ops_diag_sec_timeline) {
            d.timeline.forEach { t ->
                Mono(fmt.format(Date(t.timestampMs)) + "  " + (t.from?.let { stringResource(statusRes(it)) + " → " } ?: "") + stringResource(statusRes(t.to)) + "  (" + stringResource(reasonRes(t.reason)) + ")")
            }
        }
        Section(R.string.ops_diag_sec_note) {
            OutlinedTextField(value = note, onValueChange = { note = it }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            OutlinedButton(onClick = { onSaveNote(note) }) { Text(stringResource(R.string.ops_diag_save_note)) }
        }
        val causeText = diagnosis?.let { DiagnosticsText.causes[it.causeCode]?.let { r -> stringResource(r) } }
        val stepTexts = diagnosis?.stepCodes?.mapNotNull { DiagnosticsText.steps[it]?.let { r -> stringResource(r) } }.orEmpty()
        val confText = diagnosis?.let { stringResource(confidenceRes(it.confidence)) }
        Button(onClick = {
            val report = IssueReportFormatter.format(issue, d.latest, diagnosis, causeText, stepTexts, confText, d.versions.toMap(), d.trend, d.related)
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("issue", report))
            Toast.makeText(ctx, R.string.ops_diag_copied, Toast.LENGTH_SHORT).show()
        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_diag_copy_report)) }
    }
}

private fun relatedLine(e: OpsEvent, fmt: SimpleDateFormat) =
    "${fmt.format(Date(e.timestampMs))} ${e.source} ${e.kind} ${e.status} ${e.operation}" + (e.errorCode?.let { " [$it]" } ?: "")

@Composable
private fun Section(@StringRes title: Int, vararg args: Any, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(title, *args), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable private fun Mono(text: String) = Text(text, fontFamily = MgtikMono, fontSize = 12.sp)

@Composable private fun Note(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Text(text, Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun severityColor(s: OpsSeverity) = when (s) {
    OpsSeverity.CRITICAL, OpsSeverity.ERROR -> MaterialTheme.colorScheme.error
    OpsSeverity.WARN -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@StringRes private fun statusModeRes(m: StatusMode) = when (m) { StatusMode.OPEN -> R.string.ops_diag_filter_open; StatusMode.RESOLVED -> R.string.ops_diag_filter_resolved; StatusMode.ALL -> R.string.ops_diag_filter_all }
@StringRes private fun windowRes(w: TimeWindow) = when (w) { TimeWindow.DAY -> R.string.ops_diag_window_24h; TimeWindow.WEEK -> R.string.ops_diag_window_7d; TimeWindow.ALL -> R.string.ops_diag_window_all }
@StringRes private fun domainRes(d: IssueDomain) = when (d) { IssueDomain.APP -> R.string.ops_diag_domain_app; IssueDomain.SYSTEM -> R.string.ops_diag_domain_system; IssueDomain.NETWORK -> R.string.ops_diag_domain_network }
@StringRes private fun statusRes(s: IssueStatus) = when (s) {
    IssueStatus.NEW -> R.string.ops_diag_status_new; IssueStatus.INVESTIGATING -> R.string.ops_diag_status_investigating; IssueStatus.IDENTIFIED -> R.string.ops_diag_status_identified
    IssueStatus.RESOLVED -> R.string.ops_diag_status_resolved; IssueStatus.RECURRING -> R.string.ops_diag_status_recurring
}
@StringRes private fun trendRes(t: Trend) = when (t) { Trend.RISING -> R.string.ops_diag_trend_rising; Trend.STABLE -> R.string.ops_diag_trend_stable; Trend.FALLING -> R.string.ops_diag_trend_falling; Trend.NEW -> R.string.ops_diag_trend_new }
@StringRes private fun confidenceRes(c: Confidence) = when (c) { Confidence.CONFIRMED -> R.string.ops_diag_conf_confirmed; Confidence.PROBABLE -> R.string.ops_diag_conf_probable; Confidence.POSSIBLE -> R.string.ops_diag_conf_possible }
@StringRes private fun reasonRes(r: String) = when (r) { IssueAggregator.REASON_CREATED -> R.string.ops_diag_reason_created; IssueAggregator.REASON_REGRESSION -> R.string.ops_diag_reason_regression; else -> R.string.ops_diag_reason_manual }
@StringRes private fun categoryRes(c: IssueCategory) = when (c) {
    IssueCategory.APP_CRASH -> R.string.ops_diag_cat_app_crash; IssueCategory.APP_ANR -> R.string.ops_diag_cat_app_anr; IssueCategory.APP_ERROR -> R.string.ops_diag_cat_app_error
    IssueCategory.ROUTER_COMMAND -> R.string.ops_diag_cat_router_command; IssueCategory.ROUTER_CONNECTION -> R.string.ops_diag_cat_router_connection
    IssueCategory.ROUTER_TIMEOUT -> R.string.ops_diag_cat_router_timeout; IssueCategory.CLOUD_ERROR -> R.string.ops_diag_cat_cloud_error
    IssueCategory.NETWORK_ERROR -> R.string.ops_diag_cat_network_error; IssueCategory.SYSTEM_KILL -> R.string.ops_diag_cat_system_kill; IssueCategory.UNKNOWN_EXIT -> R.string.ops_diag_cat_unknown_exit
}
