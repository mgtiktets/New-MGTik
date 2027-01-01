@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens.ops

import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.RouterStatus
import ps.mgtik.hotspot.ops.core.AttentionItem
import ps.mgtik.hotspot.ops.core.AttentionKind
import ps.mgtik.hotspot.ops.core.OpsAttention
import ps.mgtik.hotspot.ops.core.OpsLink
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.work.jobTitleRes
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.designsystem.MgtikStatTile
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.OpsSummaryState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** مؤشر قابل للنقر: الرقم يفتح القائمة المفلترة التي تفسّره. [onClick] = null حين لا وجهة (مثلاً لا مشكلة بعد). */
/** بطاقات العدّ التي تُلوَّن قيمتها عند وجود ما يستدعي الانتباه. */
private val countTiles = setOf(R.string.ops_tile_errors, R.string.ops_tile_critical, R.string.ops_tile_failed)

private class OverviewTile(val label: Int, val value: String, val caption: String?, val onClick: (() -> Unit)?)

/**
 * تبويب «الآن»: ما يحتاج تدخّلك أولاً، ثم مؤشرات 24 ساعة (كل مؤشر ينقل إلى مصدره)، ثم إجراءات سريعة.
 * لا رقم بلا مصدر حقيقي: كل ما يُعرض هنا يأتي من قاعدة الأحداث أو حالة الراوتر الحية.
 */
@Composable
internal fun OverviewTab(
    status: RouterStatus,
    ops: OpsSummaryState,
    onLink: (OpsLink) -> Unit,
    onOpenConnectionDiagnostics: () -> Unit,
    onOpenLogs: () -> Unit,
    /** يُدرج قالب Terminal (للقراءة) ويفتح التبويب؛ لا يُنفَّذ تلقائياً. */
    onTemplate: (String) -> Unit,
    onOpenTab: (OpsTab) -> Unit,
    alertsEnabled: Boolean,
    onAlertsChange: (Boolean) -> Unit
) {
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
    val none = stringResource(R.string.ops_value_none)
    val window = stringResource(R.string.ops_window_24h)
    val rec = ops.recorder
    val last = ops.lastEvent
    val attention = OpsAttention.build(OpsAttention.routerNeedsAttention(status), ops.stalled, rec, ops.attentionIssues, jobs = ops.jobs)

    val cloudValue = when {
        ops.cloudEvents24h == 0 -> stringResource(R.string.ops_cloud_idle)
        ops.cloudFailed24h == 0 -> stringResource(R.string.ops_cloud_ok)
        else -> stringResource(R.string.ops_cloud_failed_fmt, ops.cloudFailed24h)
    }
    val h = status.health
    val healthLive = h.isOnline && !h.isChecking
    val tiles = listOf(
        OverviewTile(
            R.string.ops_tile_router_health,
            if (healthLive) stringResource(R.string.ops_health_value_fmt, h.cpuLoadPercent, h.freeMemoryMb) else none,
            h.uptimeString.takeIf { healthLive && it.isNotBlank() }?.let { stringResource(R.string.ops_health_uptime_fmt, it) }
        ) { onTemplate("sys-resource") },
        OverviewTile(R.string.ops_tile_cloud, cloudValue, window) { onLink(OpsLink.Feed(OpsSeverity.WARN, OpsSource.CLOUD)) },
        OverviewTile(
            R.string.ops_tile_logging,
            stringResource(if (rec.failures == 0L && rec.dropped == 0L) R.string.ops_logging_ok else R.string.ops_logging_degraded),
            stringResource(R.string.ops_logging_stats_fmt, rec.written, rec.dropped, rec.failures), onOpenLogs
        ),
        OverviewTile(R.string.ops_tile_errors, ops.errors24h.toString(), window) { onLink(OpsLink.Feed(OpsSeverity.ERROR)) },
        OverviewTile(R.string.ops_tile_critical, ops.critical24h.toString(), window) { onLink(OpsLink.Feed(OpsSeverity.CRITICAL)) },
        OverviewTile(R.string.ops_tile_failed, ops.failed24h.toString(), window) { onLink(OpsLink.Requests(failuresOnly = true)) },
        OverviewTile(
            R.string.ops_tile_pending, ops.pending.toString(),
            if (ops.stalled > 0) stringResource(R.string.ops_pending_stalled_fmt, ops.stalled) else null
        ) { onLink(OpsLink.Requests()) },
        OverviewTile(R.string.ops_tile_latency, ops.avgLatencyMs?.let { stringResource(R.string.ops_latency_ms_fmt, it) } ?: none, window) {
            onLink(OpsLink.Requests(minDurationMs = 1_000))
        },
        OverviewTile(
            R.string.ops_tile_last_issue, ops.lastIssue?.title ?: none, ops.lastIssue?.let { stringResource(R.string.ops_diag_occurrences_fmt, it.occurrences) },
            ops.lastIssue?.let { i -> { onLink(OpsLink.Issue(i.fingerprint)) } }
        ),
        OverviewTile(
            R.string.ops_tile_last_op, last?.let { operationTitle(it.operation) } ?: none, last?.let { "${stringResource(opsStatusRes(it.status))} · ${fmt.format(Date(it.timestampMs))}" },
            last?.takeIf { it.id > 0 }?.let { e -> { onLink(OpsLink.Event(e.id)) } }
        )
    )

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
    ) {
        item { SectionTitle(R.string.ops_now_attention) }
        if (attention.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Text(stringResource(R.string.ops_now_all_clear), Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        items(attention, key = { it.key }) { a -> AttentionRow(a, onLink, onOpenConnectionDiagnostics, onOpenLogs) }

        item { SectionTitle(R.string.ops_now_health) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                tiles.chunked(2).forEach { rowItems ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        rowItems.forEach { t ->
                            MgtikStatTile(selected = false, onClick = t.onClick, modifier = Modifier.weight(1f).fillMaxHeight()) {
                                OpsTileBody(stringResource(t.label), t.value, t.caption, alert = t.label in countTiles && t.value != "0")
                            }
                        }
                        if (rowItems.size < 2) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        item { SectionTitle(R.string.ops_now_sections) }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OpsTab.entries.filter { it != OpsTab.NOW }.forEach { t -> AssistChip(onClick = { onOpenTab(t) }, label = { Text(stringResource(t.titleRes)) }, leadingIcon = { Icon(t.icon, contentDescription = null) }) }
            }
        }

        item { SectionTitle(R.string.ops_now_quick) }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // الفحص الصحي: يُدرَج في المحرر ويُفتح Terminal للمراجعة؛ لا يُنفَّذ تلقائياً (نفس سياسة القوالب)
                OutlinedButton(onClick = { onTemplate("sys-health") }) { Text(stringResource(R.string.ops_now_action_health)) }
                OutlinedButton(onClick = onOpenConnectionDiagnostics) { Text(stringResource(R.string.ops_now_action_conn)) }
                OutlinedButton(onClick = onOpenLogs) { Text(stringResource(R.string.ops_logs_action)) }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = Dimens.SpaceSM), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ops_now_alerts_switch), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.ops_now_alerts_hint), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = alertsEnabled, onCheckedChange = onAlertsChange)
            }
        }
    }
}

@Composable
private fun SectionTitle(res: Int) {
    Text(stringResource(res), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = Dimens.SpaceSM))
}

private class AttentionView(val title: String, val caption: String?, val onClick: () -> Unit)

@Composable
private fun AttentionRow(a: AttentionItem, onLink: (OpsLink) -> Unit, onOpenConnectionDiagnostics: () -> Unit, onOpenLogs: () -> Unit) {
    val issue = a.issue
    // تعبير when (لا إسناد متفرّع) كي لا يعتمد الترجمة على تحليل الإسناد النهائي لقيم val
    val view = when (a.kind) {
        AttentionKind.ROUTER_DOWN -> AttentionView(stringResource(R.string.ops_now_router_down), stringResource(R.string.ops_now_router_down_hint), onOpenConnectionDiagnostics)
        AttentionKind.JOB_PROBLEM -> {
            val js = a.job
            val name = js?.let { stringResource(jobTitleRes(it.job)) }.orEmpty()
            val stale = js?.health == ps.mgtik.hotspot.ops.core.JobHealth.STALE
            AttentionView(
                if (stale) stringResource(R.string.ops_now_job_stale_fmt, name) else stringResource(R.string.ops_now_job_retry_fmt, name, js?.consecutiveFailures ?: 0),
                js?.lastError?.take(80)
            ) { js?.let { onLink(OpsLink.Feed(OpsSeverity.DEBUG, OpsSource.APP, query = it.job.operation)) } }
        }
        AttentionKind.STALLED -> AttentionView(stringResource(R.string.ops_now_stalled_fmt, a.count), null) { onLink(OpsLink.Requests()) }
        AttentionKind.LOGGING_DEGRADED -> AttentionView(stringResource(R.string.ops_now_logging_degraded), null, onOpenLogs)
        AttentionKind.ISSUE -> AttentionView(
            issue?.title.orEmpty(), issue?.let { stringResource(R.string.ops_diag_occurrences_fmt, it.occurrences) }
        ) { issue?.let { onLink(OpsLink.Issue(it.fingerprint)) } }
    }
    val title = view.title
    val caption = view.caption
    val onClick = view.onClick
    val sevColor = if (a.severity >= OpsSeverity.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(opsSeverityRes(a.severity)), style = MaterialTheme.typography.labelMedium, color = sevColor, fontFamily = MgtikMono)
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            if (!caption.isNullOrEmpty()) Text(caption, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
