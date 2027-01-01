@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens.ops

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import ps.mgtik.hotspot.ui.viewmodel.MonitorFilters
import ps.mgtik.hotspot.ui.viewmodel.TimelineFilters
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.monitor.MonitorThresholds
import ps.mgtik.hotspot.ops.monitor.OperationLabel
import ps.mgtik.hotspot.ops.monitor.OperationVerb
import ps.mgtik.hotspot.ui.viewmodel.OpKindFilter
import ps.mgtik.hotspot.ops.monitor.PendingCall
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.MinDuration
import ps.mgtik.hotspot.ui.viewmodel.MonitorLayer
import ps.mgtik.hotspot.ui.viewmodel.MonitorMode
import ps.mgtik.hotspot.ui.viewmodel.TlSeverity
import ps.mgtik.hotspot.ui.viewmodel.TlSource
import ps.mgtik.hotspot.ops.timeline.Chain
import ps.mgtik.hotspot.ops.timeline.Layer
import ps.mgtik.hotspot.ops.timeline.TimelineItem
import ps.mgtik.hotspot.ops.timeline.layerOf
import ps.mgtik.hotspot.ui.viewmodel.MonitorViewModel
import ps.mgtik.hotspot.ui.viewmodel.MonitorWindow
import ps.mgtik.hotspot.ui.viewmodel.RequestDetail
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** تبويب Monitor: سجل الطلبات أو الخط الزمني الموحد، وفاحص الطلب الواحد، وسلسلة العملية بمعرّف الارتباط. */
@Composable
internal fun MonitorTab(vm: MonitorViewModel = hiltViewModel()) {
    val selected by vm.selected.collectAsState()
    val detail by vm.detail.collectAsState()
    val mode by vm.mode.collectAsState()
    val chainId by vm.chainId.collectAsState()
    // تبقى هنا كي لا تضيع عند فتح طلب ثم الرجوع
    val log = remember { ListControls<MonitorFilters, OpsEvent>() }
    val timeline = remember { ListControls<TimelineFilters, TimelineItem>() }
    val logScroll = rememberLazyListState()
    val timelineScroll = rememberLazyListState()
    // زر الرجوع في الهاتف يغلق التفاصيل/السلسلة أولاً بدل الخروج من مركز العمليات
    BackHandler(enabled = selected != null || chainId != null) { if (selected != null) vm.select(null) else vm.openChain(null) }
    Column(Modifier.fillMaxSize()) {
        if (selected == null && chainId == null) {
            Row(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = mode == MonitorMode.LOG, onClick = { vm.setMode(MonitorMode.LOG) }, label = { Text(stringResource(R.string.ops_mon_mode_log)) })
                FilterChip(selected = mode == MonitorMode.TIMELINE, onClick = { vm.setMode(MonitorMode.TIMELINE) }, label = { Text(stringResource(R.string.ops_mon_mode_timeline)) })
            }
        }
        Column(Modifier.weight(1f)) {
            when {
                selected != null -> {
                    val d = detail
                    if (d == null) TextButton(onClick = { vm.select(null) }) { Text(stringResource(R.string.ops_mon_back)) }
                    else RequestInspector(d, onBack = { vm.select(null) }, onOpen = { vm.select(it) }, onOpenIssue = vm::openIssue, onOpenChain = vm::openChain, onOpenTerminal = vm::openTerminal)
                }
                mode == MonitorMode.TIMELINE && chainId != null -> ChainView(vm)
                mode == MonitorMode.TIMELINE -> TimelineView(vm, timeline, timelineScroll)
                else -> RequestLog(vm, log, logScroll)
            }
        }
    }
}

/** حالة العرض: فتح المرشحات، ولقطة مجمّدة تسقط تلقائياً عند تغيير أي مرشح. */
private class ListControls<F, T> {
    var expanded by mutableStateOf(false)
    var frozen by mutableStateOf<Pair<F, List<T>>?>(null)
    fun shown(filters: F, live: List<T>): List<T> = frozen?.takeIf { it.first == filters }?.second ?: live
    fun paused(filters: F): Boolean = frozen?.first == filters
    fun toggle(filters: F, live: List<T>) { frozen = if (paused(filters)) null else filters to live }
}

@Composable
private fun ControlRow(paused: Boolean, onPause: () -> Unit, expanded: Boolean, active: Int, onExpand: () -> Unit, onReset: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(selected = !paused, onClick = onPause, label = { Text(stringResource(if (paused) R.string.ops_mon_paused else R.string.ops_mon_live)) })
        FilterChip(selected = expanded, onClick = onExpand, label = {
            Text(if (active > 0) stringResource(R.string.ops_mon_filters_fmt, active) else stringResource(R.string.ops_mon_filters))
        })
        Spacer(Modifier.weight(1f))
        if (active > 0) TextButton(onClick = onReset) { Text(stringResource(R.string.ops_mon_reset)) }
    }
}

@Composable
private fun FilterGroup(@StringRes title: Int, content: @Composable () -> Unit) {
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun DayHeader(day: String) {
    Text(day, Modifier.padding(top = 8.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, fontFamily = MgtikMono, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
}

/** سطر سردي: شريط لون الحالة، ثم الوقت والعملية، ثم ما حدث، ثم سبب الفشل. */
@Composable
private fun StoryRow(barColor: Color, time: String, title: String, summary: String, failure: String?, onClick: () -> Unit, highlighted: Boolean = false) {
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small,
        color = if (highlighted) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(barColor))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(time, fontFamily = MgtikMono, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(title, Modifier.weight(1f), fontFamily = MgtikMono, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(summary, style = MaterialTheme.typography.labelMedium)
                failure?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
private fun eventSummary(e: OpsEvent): String = listOfNotNull(
    stringResource(layerRes(layerOf(e))),
    stringResource(if (e.status == OpsStatus.NONE) opsSeverityRes(e.severity) else opsStatusRes(e.status)),
    e.durationMs?.let { stringResource(R.string.ops_latency_ms_fmt, it) },
    if (e.attempts > 1) stringResource(R.string.ops_mon_attempts_fmt, e.attempts) else null
).joinToString(" · ")

@Composable
internal fun operationTitle(operation: String): String {
    val (verb, path) = OperationLabel.parse(operation) ?: return operation
    val res = when (verb) {
        OperationVerb.READ -> R.string.ops_mon_verb_read
        OperationVerb.ADD -> R.string.ops_mon_verb_add
        OperationVerb.UPDATE -> R.string.ops_mon_verb_update
        OperationVerb.REMOVE -> R.string.ops_mon_verb_remove
        OperationVerb.COMMAND -> R.string.ops_mon_verb_command
    }
    // عزل المسار كي لا ينعكس ترتيبه داخل السطر العربي
    return stringResource(res) + " \u2066" + path + "\u2069"
}

@StringRes private fun kindRes(k: OpKindFilter) = when (k) {
    OpKindFilter.ALL -> R.string.ops_mon_layer_all; OpKindFilter.CHANGES -> R.string.ops_mon_kind_changes; OpKindFilter.READS -> R.string.ops_mon_kind_reads
}

/** الوقت وحده لأحداث اليوم، ومع التاريخ لما قبله: نافذتا 24 ساعة و7 أيام تخلطان الأيام. */
private fun stamp(ms: Long, timeFmt: SimpleDateFormat): String {
    val time = timeFmt.format(Date(ms))
    return if (android.text.format.DateUtils.isToday(ms)) time else SimpleDateFormat("MM-dd", Locale.ENGLISH).format(Date(ms)) + " " + time
}

private fun failureText(e: OpsEvent): String? =
    listOfNotNull(e.errorCode, e.errorMessage?.lineSequence()?.firstOrNull()).joinToString(" — ").ifEmpty { null }

@Composable
private fun barColor(s: OpsStatus, sev: OpsSeverity): Color = when {
    s == OpsStatus.FAILED || s == OpsStatus.TIMEOUT || sev >= OpsSeverity.ERROR -> MaterialTheme.colorScheme.error
    sev == OpsSeverity.WARN -> MaterialTheme.colorScheme.tertiary
    s == OpsStatus.SUCCESS -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.outlineVariant
}

@Composable
private fun RequestLog(vm: MonitorViewModel, controls: ListControls<MonitorFilters, OpsEvent>, scroll: LazyListState) {
    val f by vm.filters.collectAsState()
    val live by vm.requests.collectAsState()
    val pending by vm.pending.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    // عدّاد الثواني يعمل فقط حين توجد طلبات جارية
    LaunchedEffect(pending.isNotEmpty()) { while (pending.isNotEmpty()) { now = System.currentTimeMillis(); delay(1_000) } }
    val dayFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
    val items = controls.shown(f, live)
    val days = remember(items) { items.groupBy { dayFmt.format(Date(it.timestampMs)) } }
    val failed = remember(items) { items.count { it.status == OpsStatus.FAILED || it.status == OpsStatus.TIMEOUT } }
    val average = remember(items) { items.mapNotNull { it.durationMs }.takeIf { it.isNotEmpty() }?.average()?.toLong() }
    val ctx = LocalContext.current
    val d = MonitorFilters()
    val active = listOf(f.layer != d.layer, f.failuresOnly, f.minDuration != d.minDuration, f.window != d.window).count { it }

    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Dimens.ScreenHorizontalPadding, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (pending.isNotEmpty()) item(key = "pending") { PendingCard(pending, now) }
        item(key = "search") {
            OutlinedTextField(value = f.query, onValueChange = { q -> vm.update { it.copy(query = q) } }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.ops_mon_search_hint)) })
        }
        item(key = "kind") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OpKindFilter.entries.forEach { k -> FilterChip(selected = f.kind == k, onClick = { vm.update { it.copy(kind = k) } }, label = { Text(stringResource(kindRes(k))) }) }
                TextButton(enabled = items.isNotEmpty(), onClick = {
                    val full = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH)
                    shareText(ctx, items.joinToString("\n") { e ->
                        listOfNotNull(full.format(Date(e.timestampMs)), e.status.name, e.operation, e.module, e.durationMs?.let { "${it}ms" }, e.errorCode).joinToString("  ")
                    })
                }) { Text(stringResource(R.string.ops_mon_share)) }
            }
        }
        if (f.kind == OpKindFilter.CHANGES) item(key = "kind-note") {
            Text(stringResource(R.string.ops_mon_changes_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item(key = "controls") {
            ControlRow(paused = controls.paused(f), onPause = { controls.toggle(f, live) }, expanded = controls.expanded, active = active,
                onExpand = { controls.expanded = !controls.expanded }, onReset = { vm.update { MonitorFilters(query = it.query) } })
        }
        if (controls.expanded) item(key = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterGroup(R.string.ops_mon_group_layer) {
                    MonitorLayer.entries.forEach { l -> FilterChip(selected = f.layer == l, onClick = { vm.update { it.copy(layer = l) } }, label = { Text(stringResource(layerRes(l))) }) }
                }
                FilterGroup(R.string.ops_mon_group_result) {
                    FilterChip(selected = f.failuresOnly, onClick = { vm.update { it.copy(failuresOnly = !it.failuresOnly) } }, label = { Text(stringResource(R.string.ops_mon_failed_only)) })
                }
                FilterGroup(R.string.ops_mon_group_duration) {
                    MinDuration.entries.forEach { m -> FilterChip(selected = f.minDuration == m, onClick = { vm.update { it.copy(minDuration = m) } }, label = { Text(stringResource(durationRes(m))) }) }
                }
                FilterGroup(R.string.ops_mon_group_window) {
                    MonitorWindow.entries.forEach { w -> FilterChip(selected = f.window == w, onClick = { vm.update { it.copy(window = w) } }, label = { Text(stringResource(windowRes(w))) }) }
                }
            }
        }
        if (controls.paused(f)) item(key = "paused") { Text(stringResource(R.string.ops_mon_paused_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
        if (items.isNotEmpty()) item(key = "summary") {
            val avg = average
            Text(if (avg == null) stringResource(R.string.ops_mon_summary_fmt, items.size, failed) else stringResource(R.string.ops_mon_summary_avg_fmt, items.size, failed, avg),
                style = MaterialTheme.typography.labelLarge, color = if (failed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (items.isEmpty()) item(key = "empty") { Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) { Text(stringResource(R.string.ops_mon_empty), Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodySmall) } }
        days.forEach { (day, list) ->
            item(key = "day-$day") { DayHeader(day) }
            items(list, key = { it.id }) { e ->
                StoryRow(barColor(e.status, e.severity), stamp(e.timestampMs, timeFmt), operationTitle(e.operation), listOfNotNull(eventSummary(e), e.module).joinToString(" · "), failureText(e), onClick = { vm.select(e.id) })
            }
        }
    }
}

@Composable
private fun PendingCard(pending: List<PendingCall>, now: Long) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.ops_mon_pending_title), style = MaterialTheme.typography.labelLarge)
            pending.take(10).forEach { p ->
                val stalled = p.elapsedMs(now) >= MonitorThresholds.STALLED_MS
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(p.operation, Modifier.weight(1f, fill = false), fontFamily = MgtikMono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.ops_mon_elapsed_fmt, p.elapsedMs(now) / 1000), fontFamily = MgtikMono, fontSize = 12.sp, color = if (stalled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    if (stalled) Text(stringResource(R.string.ops_mon_stalled), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun RequestInspector(d: RequestDetail, onBack: () -> Unit, onOpen: (Long) -> Unit, onOpenIssue: (String) -> Unit, onOpenChain: (String) -> Unit, onOpenTerminal: (String) -> Unit) {
    val ctx = LocalContext.current
    val e = d.event
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ENGLISH) }
    val none = stringResource(R.string.ops_mon_no_body)
    val fields = listOf(
        R.string.ops_mon_f_time to fmt.format(Date(e.timestampMs)), R.string.ops_mon_f_operation to e.operation, R.string.ops_mon_f_status to stringResource(opsStatusRes(e.status)),
        R.string.ops_mon_f_severity to stringResource(opsSeverityRes(e.severity)), R.string.ops_mon_f_duration to (e.durationMs?.let { stringResource(R.string.ops_latency_ms_fmt, it) } ?: "—"),
        R.string.ops_mon_f_target to (e.target ?: "—"), R.string.ops_mon_f_transport to (e.transport ?: "—"), R.string.ops_mon_f_module to (e.module ?: "—"),
        R.string.ops_mon_f_corr to (e.correlationId ?: "—")
    )
    val fieldLabels = fields.map { stringResource(it.first) to it.second }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.ops_mon_back)) }
        Block(R.string.ops_mon_sec_overview) {
            fieldLabels.forEach { (k, v) -> Text("$k: $v", fontFamily = MgtikMono, fontSize = 12.sp) }
            if (e.attempts > 1) Text(stringResource(R.string.ops_mon_attempts_fmt, e.attempts), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        if (e.errorCode != null || e.errorMessage != null || e.stackTrace != null) Block(R.string.ops_mon_sec_error) {
            e.errorCode?.let { Text(stringResource(R.string.ops_mon_f_code) + ": " + it, fontFamily = MgtikMono, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            e.errorMessage?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            e.stackTrace?.let { SelectionContainer { Text(it, fontFamily = MgtikMono, fontSize = 11.sp, modifier = Modifier.horizontalScroll(rememberScrollState())) } }
        }
        Block(R.string.ops_mon_sec_request) { Body(e.requestBody ?: none) }
        Block(R.string.ops_mon_sec_response) { Body(e.responseBody ?: none) }
        Text(stringResource(R.string.ops_mon_body_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { copy(ctx, e.requestBody.orEmpty()) }) { Text(stringResource(R.string.ops_mon_copy_request)) }
            OutlinedButton(onClick = { copy(ctx, e.responseBody.orEmpty()) }) { Text(stringResource(R.string.ops_mon_copy_response)) }
        }
        Button(onClick = { copy(ctx, report(e, fmt)) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_mon_copy_all)) }
        // روابط فعلية: المشكلة بالبصمة، والسلسلة بمعرّف الارتباط
        e.fingerprint?.let { fp -> OutlinedButton(onClick = { onOpenIssue(fp) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_tl_open_issue)) } }
        e.correlationId?.let { c -> OutlinedButton(onClick = { onOpenChain(c) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_tl_open_chain)) } }
        // أحداث Terminal وصفية: الأمر ونتيجته في سجل Terminal، يُفتحان من هنا
        if (e.module == "terminal" && e.correlationId != null) {
            OutlinedButton(onClick = { onOpenTerminal(e.correlationId) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_mon_open_terminal)) }
        }
        val others = d.related.filter { it.id != e.id }
        if (others.isNotEmpty()) Block(R.string.ops_mon_sec_related) {
            others.forEach { r ->
                TextButton(onClick = { onOpen(r.id) }) {
                    Text("${fmt.format(Date(r.timestampMs))}  ${stringResource(opsStatusRes(r.status))}  ${r.operation}", fontFamily = MgtikMono, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private fun report(e: OpsEvent, fmt: SimpleDateFormat) = buildString {
    appendLine("time: ${fmt.format(Date(e.timestampMs))}")
    appendLine("operation: ${e.operation}  status: ${e.status}  severity: ${e.severity}")
    e.durationMs?.let { appendLine("duration_ms: $it") }
    e.target?.let { appendLine("target: $it") }; e.transport?.let { appendLine("transport: $it") }; e.module?.let { appendLine("module: $it") }
    e.correlationId?.let { appendLine("correlation_id: $it") }
    if (e.attempts > 1) appendLine("attempts: ${e.attempts}")
    e.errorCode?.let { appendLine("error_code: $it") }; e.errorMessage?.let { appendLine("error_message: $it") }
    e.requestBody?.let { appendLine("--- request ---"); appendLine(it) }
    e.responseBody?.let { appendLine("--- response ---"); appendLine(it) }
    e.stackTrace?.let { appendLine("--- stack ---"); appendLine(it) }
}

private fun copy(ctx: Context, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("request", text))
    Toast.makeText(ctx, R.string.ops_mon_copied, Toast.LENGTH_SHORT).show()
}

@Composable
private fun Block(@StringRes title: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun Body(text: String) {
    SelectionContainer { Text(text, fontFamily = MgtikMono, fontSize = 11.sp, modifier = Modifier.horizontalScroll(rememberScrollState())) }
}

@StringRes private fun layerRes(l: MonitorLayer) = when (l) { MonitorLayer.ALL -> R.string.ops_mon_layer_all; MonitorLayer.ROUTER_API -> R.string.ops_mon_layer_api; MonitorLayer.TERMINAL -> R.string.ops_mon_layer_terminal; MonitorLayer.CLOUD -> R.string.ops_mon_layer_cloud }
@StringRes private fun durationRes(m: MinDuration) = when (m) { MinDuration.ANY -> R.string.ops_mon_dur_any; MinDuration.S1 -> R.string.ops_mon_dur_1s; MinDuration.S3 -> R.string.ops_mon_dur_3s; MinDuration.S10 -> R.string.ops_mon_dur_10s }
@StringRes private fun windowRes(w: MonitorWindow) = when (w) { MonitorWindow.HOUR -> R.string.ops_mon_window_1h; MonitorWindow.DAY -> R.string.ops_diag_window_24h; MonitorWindow.WEEK -> R.string.ops_diag_window_7d }

// ───────────────────────── الخط الزمني الموحد ─────────────────────────

@Composable
private fun TimelineView(vm: MonitorViewModel, controls: ListControls<TimelineFilters, TimelineItem>, scroll: LazyListState) {
    val f by vm.timelineFilters.collectAsState()
    val live by vm.timeline.collectAsState()
    val dayFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
    val items = controls.shown(f, live)
    val days = remember(items) {
        items.groupBy { dayFmt.format(Date(when (it) { is TimelineItem.Single -> it.event.timestampMs; is TimelineItem.ChainItem -> it.chain.startMs })) }
    }
    val failed = remember(items) {
        items.count { when (it) { is TimelineItem.Single -> it.event.status == OpsStatus.FAILED || it.event.status == OpsStatus.TIMEOUT; is TimelineItem.ChainItem -> it.chain.hasFailure } }
    }
    val d = TimelineFilters()
    val active = listOf(f.severity != d.severity, f.source != d.source, f.window != d.window, f.inBodies).count { it }

    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Dimens.ScreenHorizontalPadding, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "search") {
            OutlinedTextField(value = f.query, onValueChange = { q -> vm.updateTimeline { it.copy(query = q) } }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.ops_tl_search_hint)) })
        }
        item(key = "controls") {
            ControlRow(paused = controls.paused(f), onPause = { controls.toggle(f, live) }, expanded = controls.expanded, active = active,
                onExpand = { controls.expanded = !controls.expanded }, onReset = { vm.updateTimeline { TimelineFilters(query = it.query) } })
        }
        if (controls.expanded) item(key = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterGroup(R.string.ops_mon_group_severity) {
                    TlSeverity.entries.forEach { v -> FilterChip(selected = f.severity == v, onClick = { vm.updateTimeline { it.copy(severity = v) } }, label = { Text(stringResource(tlSeverityRes(v))) }) }
                }
                FilterGroup(R.string.ops_mon_group_source) {
                    TlSource.entries.forEach { v -> FilterChip(selected = f.source == v, onClick = { vm.updateTimeline { it.copy(source = v) } }, label = { Text(stringResource(tlSourceRes(v))) }) }
                }
                FilterGroup(R.string.ops_mon_group_window) {
                    MonitorWindow.entries.forEach { w -> FilterChip(selected = f.window == w, onClick = { vm.updateTimeline { it.copy(window = w) } }, label = { Text(stringResource(windowRes(w))) }) }
                }
                FilterGroup(R.string.ops_mon_group_search) {
                    FilterChip(selected = f.inBodies, onClick = { vm.updateTimeline { it.copy(inBodies = !it.inBodies) } }, label = { Text(stringResource(R.string.ops_tl_search_bodies)) })
                }
            }
        }
        if (controls.paused(f)) item(key = "paused") { Text(stringResource(R.string.ops_mon_paused_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
        if (items.isNotEmpty()) item(key = "summary") {
            Text(stringResource(R.string.ops_tl_summary_fmt, items.size, failed), style = MaterialTheme.typography.labelLarge,
                color = if (failed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (items.isEmpty()) item(key = "empty") { Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) { Text(stringResource(R.string.ops_tl_empty), Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodySmall) } }
        days.forEach { (day, list) ->
            item(key = "day-$day") { DayHeader(day) }
            items(list, key = { when (it) { is TimelineItem.Single -> "e${it.event.id}"; is TimelineItem.ChainItem -> "c${it.chain.correlationId}" } }) { item ->
                when (item) {
                    is TimelineItem.Single -> {
                        val e = item.event
                        val summary = eventSummary(e) + if (e.fingerprint != null) " · " + stringResource(R.string.ops_tl_issue_badge) else ""
                        StoryRow(barColor(e.status, e.severity), timeFmt.format(Date(e.timestampMs)), e.operation, summary, failureText(e), onClick = { vm.select(e.id) })
                    }
                    is TimelineItem.ChainItem -> ChainCard(item.chain, timeFmt) { vm.openChain(item.chain.correlationId) }
                }
            }
        }
    }
}

@Composable
private fun ChainCard(c: Chain, fmt: SimpleDateFormat, onClick: () -> Unit) {
    val summary = stringResource(if (c.hasFailure) R.string.ops_tl_chain_failed else R.string.ops_tl_chain_ok) + " · " +
        stringResource(R.string.ops_tl_chain_steps_fmt, c.events.size, c.durationMs)
    val failure = c.firstFailure?.let { stringResource(R.string.ops_tl_first_failure_fmt, it.operation + (it.errorCode?.let { code -> " [$code]" } ?: "")) }
    StoryRow(if (c.hasFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, fmt.format(Date(c.startMs)), c.root.operation, summary, failure, onClick = onClick)
}

@Composable
private fun ChainView(vm: MonitorViewModel) {
    val chain by vm.chain.collectAsState()
    val id by vm.chainId.collectAsState()
    val fmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.ENGLISH) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        TextButton(onClick = { vm.openChain(null) }) { Text(stringResource(R.string.ops_tl_back)) }
        Text(stringResource(R.string.ops_tl_chain_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(id.orEmpty(), fontFamily = MgtikMono, fontSize = 11.sp)
        Text(stringResource(R.string.ops_tl_chain_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val c = chain
        if (c == null) { Text(stringResource(R.string.ops_tl_empty), style = MaterialTheme.typography.bodySmall); return@Column }
        c.firstFailure?.let { Text(stringResource(R.string.ops_tl_first_failure_fmt, it.operation + (it.errorCode?.let { code -> " [$code]" } ?: "")), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge) }
        c.events.forEach { e ->
            val offset = stringResource(R.string.ops_tl_offset_fmt, e.timestampMs - c.startMs)
            StoryRow(barColor(e.status, e.severity), offset, e.operation, eventSummary(e) + " · " + fmt.format(Date(e.timestampMs)), failureText(e),
                onClick = { vm.select(e.id) }, highlighted = e.id == c.firstFailure?.id)
        }
        val fps = c.events.mapNotNull { it.fingerprint }.distinct()
        if (fps.isNotEmpty()) {
            Text(stringResource(R.string.ops_tl_chain_issues), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            fps.forEach { fp -> OutlinedButton(onClick = { vm.openIssue(fp) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_tl_open_issue) + "  ($fp)", fontSize = 12.sp) } }
        }
    }
}

@StringRes private fun layerRes(l: Layer) = when (l) {
    Layer.COMMAND -> R.string.ops_tl_layer_command; Layer.TRANSPORT -> R.string.ops_tl_layer_transport; Layer.CLOUD -> R.string.ops_tl_layer_cloud
    Layer.APP -> R.string.ops_tl_layer_app; Layer.SYSTEM -> R.string.ops_tl_layer_system
}
@StringRes private fun tlSeverityRes(v: TlSeverity) = when (v) { TlSeverity.ALL -> R.string.ops_diag_sev_all; TlSeverity.WARN -> R.string.ops_tl_sev_warn; TlSeverity.ERROR -> R.string.ops_diag_sev_errors; TlSeverity.CRITICAL -> R.string.ops_tl_sev_critical }
@StringRes private fun tlSourceRes(v: TlSource) = when (v) {
    TlSource.ALL -> R.string.ops_tl_src_all; TlSource.ROUTER -> R.string.ops_tl_src_router; TlSource.CLOUD -> R.string.ops_tl_src_cloud
    TlSource.SYSTEM -> R.string.ops_tl_src_android; TlSource.APP -> R.string.ops_tl_src_app
}
