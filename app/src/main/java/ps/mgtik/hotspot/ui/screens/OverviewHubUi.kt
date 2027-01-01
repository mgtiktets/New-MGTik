@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import androidx.compose.material3.LocalContentColor
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.ActiveSessionKind
import ps.mgtik.hotspot.domain.overview.Finding
import ps.mgtik.hotspot.domain.overview.FindingAction
import ps.mgtik.hotspot.domain.overview.FindingKind
import ps.mgtik.hotspot.domain.overview.FindingSeverity
import ps.mgtik.hotspot.domain.overview.OverviewVerdict
import ps.mgtik.hotspot.domain.overview.QuickAction
import ps.mgtik.hotspot.domain.usage.BucketStatus
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.LiveSessionsUiState
import ps.mgtik.hotspot.ui.viewmodel.UsageStatsUiState

/*
 * مكونات «مركز القيادة» في Overview. كلها بلا منطق أعمال: تستقبل نتائج محرك التشخيص الجاهزة وتعرضها.
 * الحالة لا تعتمد على اللون وحده: أيقونة + نص لكل حكم وكل خطورة.
 */

// ───────── نصوص النتائج ─────────

@Composable
internal fun findingTitle(f: Finding): String = stringResource(
    when (f.kind) {
        FindingKind.ROUTER_NOT_CONFIGURED -> R.string.ov_f_not_configured_t
        FindingKind.ROUTER_DISCONNECTED -> R.string.ov_f_disconnected_t
        FindingKind.ROUTER_UNSTABLE -> R.string.ov_f_unstable_t
        FindingKind.GENERATION_FAILED -> R.string.ov_f_generation_t
        FindingKind.QUEUE_FAILED -> R.string.ov_f_queue_t
        FindingKind.CLOCK_NOT_SET -> R.string.ov_f_clock_not_set_t
        FindingKind.CLOCK_DRIFT -> R.string.ov_f_clock_drift_t
        FindingKind.BACKUP_FAILED -> R.string.ov_f_backup_failed_t
        FindingKind.CLOUD_FAILED -> R.string.ov_f_cloud_t
        FindingKind.LIVE_READ_FAILED -> R.string.ov_f_live_read_t
        FindingKind.HIGH_CPU -> R.string.ov_f_cpu_t
        FindingKind.LOW_MEMORY -> R.string.ov_f_mem_t
        FindingKind.LIVE_DROP -> R.string.ov_f_drop_t
        FindingKind.HOTSPOT_PARTIAL -> R.string.ov_f_hotspot_partial_t
        FindingKind.LOGS_READ_FAILED -> R.string.ov_f_logs_t
        FindingKind.BACKUP_STALE -> R.string.ov_f_backup_stale_t
    }
)

@Composable
internal fun findingBody(f: Finding): String {
    val n = f.count ?: 0L
    return when (f.kind) {
        FindingKind.ROUTER_NOT_CONFIGURED -> stringResource(R.string.ov_f_not_configured_b)
        FindingKind.ROUTER_DISCONNECTED -> stringResource(R.string.ov_f_disconnected_b)
        FindingKind.ROUTER_UNSTABLE -> stringResource(R.string.ov_f_unstable_b, n)
        FindingKind.GENERATION_FAILED -> stringResource(R.string.ov_f_generation_b, n)
        FindingKind.QUEUE_FAILED -> stringResource(R.string.ov_f_queue_b, n)
        FindingKind.CLOCK_NOT_SET -> stringResource(R.string.ov_f_clock_not_set_b)
        FindingKind.CLOCK_DRIFT -> stringResource(R.string.ov_f_clock_drift_b, n)
        FindingKind.BACKUP_FAILED -> stringResource(R.string.ov_f_backup_failed_b)
        FindingKind.CLOUD_FAILED -> stringResource(R.string.ov_f_cloud_b, n)
        FindingKind.LIVE_READ_FAILED -> stringResource(R.string.ov_f_live_read_b)
        FindingKind.HIGH_CPU -> stringResource(R.string.ov_f_cpu_b)
        FindingKind.LOW_MEMORY -> stringResource(R.string.ov_f_mem_b, n)
        FindingKind.LIVE_DROP -> stringResource(R.string.ov_f_drop_b, n)
        FindingKind.HOTSPOT_PARTIAL -> stringResource(R.string.ov_f_hotspot_partial_b)
        FindingKind.LOGS_READ_FAILED -> stringResource(R.string.ov_f_logs_b)
        FindingKind.BACKUP_STALE -> stringResource(R.string.ov_f_backup_stale_b, n)
    }
}

@Composable
internal fun findingActionLabel(a: FindingAction): String = stringResource(
    when (a) {
        FindingAction.OPEN_DIAGNOSTICS -> R.string.ov_a_diagnose
        FindingAction.OPEN_ROUTER_SETUP -> R.string.ov_a_setup_router
        FindingAction.SYNC_CLOCK -> R.string.ov_a_sync_clock
        FindingAction.OPEN_GENERATION_HISTORY -> R.string.ov_a_generation_history
        FindingAction.OPEN_QUEUE -> R.string.ov_a_queue
        FindingAction.OPEN_BACKUPS -> R.string.ov_a_backups
        FindingAction.RETRY_REFRESH -> R.string.overview_retry
        FindingAction.OPEN_ACTIVE_USERS -> R.string.ov_a_active
        FindingAction.OPEN_LOGS -> R.string.ov_a_logs
    }
)

// ───────── شريط النبض ─────────

private data class VerdictStyle(val icon: ImageVector, val container: Color, val content: Color, val textRes: Int)

@Composable
private fun verdictStyle(v: OverviewVerdict): VerdictStyle {
    val s = MaterialTheme.colorScheme
    return when (v) {
        OverviewVerdict.HEALTHY -> VerdictStyle(Icons.Default.CheckCircle, s.primaryContainer, s.onPrimaryContainer, R.string.ov_verdict_healthy)
        OverviewVerdict.ATTENTION -> VerdictStyle(Icons.Default.Warning, s.tertiaryContainer, s.onTertiaryContainer, R.string.ov_verdict_attention)
        OverviewVerdict.PROBLEM -> VerdictStyle(Icons.Default.Error, s.errorContainer, s.onErrorContainer, R.string.ov_verdict_problem)
        OverviewVerdict.OFFLINE -> VerdictStyle(Icons.Default.CloudOff, s.errorContainer, s.onErrorContainer, R.string.ov_verdict_offline)
        OverviewVerdict.NOT_CONFIGURED -> VerdictStyle(Icons.Default.Settings, s.surfaceContainerHigh, s.onSurface, R.string.ov_verdict_not_configured)
        OverviewVerdict.CHECKING -> VerdictStyle(Icons.Default.HourglassTop, s.surfaceContainerHigh, s.onSurface, R.string.ov_verdict_checking)
    }
}

/**
 * ملخص الشبكة: حكم واحد + أعلى نتيجة + ثلاثة مؤشرات حيّة. التفاصيل (بطاقة الراوتر بساعتها) تنفتح في مكانها.
 * [liveCount]/[cpu]/[freeMemPercent] null = غير متاح فتظهر «—».
 */
@Composable
internal fun PulseHeader(
    verdict: OverviewVerdict,
    lead: Finding?,
    liveCount: String,
    cpu: Int?,
    freeMemPercent: Int?,
    sourceLine: String,
    sourceColor: Color,
    detailsExpanded: Boolean,
    onToggleDetails: () -> Unit,
    onOpenActiveUsers: () -> Unit,
    details: @Composable () -> Unit
) {
    val style = verdictStyle(verdict)
    val dash = stringResource(R.string.dashboard_value_unavailable)
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = style.container, contentColor = style.content),
        modifier = Modifier.fillMaxWidth().animateContentSize()
    ) {
        Column(Modifier.padding(Dimens.SpaceLG)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(style.icon, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeLarge))
                Spacer(Modifier.width(Dimens.SpaceMD))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(style.textRes), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        text = lead?.let { findingTitle(it) } ?: sourceLine,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(Dimens.SpaceMD))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                PulseMetric(Modifier.weight(1f).clickable(onClick = onOpenActiveUsers), stringResource(R.string.ov_live_total), liveCount)
                PulseMetric(Modifier.weight(1f), stringResource(R.string.dashboard_cpu_label), cpu?.let { "$it%" } ?: dash)
                PulseMetric(Modifier.weight(1f), stringResource(R.string.ov_free_ram_pct), freeMemPercent?.let { "$it%" } ?: dash)
            }
            // مصدر الأرقام وعمرها دائماً ظاهر: مباشر/مخزَّن/تعذّر
            if (lead != null) {
                Spacer(Modifier.height(Dimens.SpaceXS))
                Text(sourceLine, style = MaterialTheme.typography.labelSmall, color = if (sourceColor == Color.Unspecified) style.content else sourceColor)
            }
            TextButton(onClick = onToggleDetails, contentPadding = PaddingValues(0.dp)) {
                Text(stringResource(R.string.ov_router_details))
                Icon(if (detailsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            AnimatedVisibility(detailsExpanded) { details() }
        }
    }
}

@Composable
private fun PulseMetric(modifier: Modifier, label: String, value: String) {
    Column(
        Modifier
            .then(modifier)
            .background(LocalContentColor.current.copy(alpha = 0.08f), MaterialTheme.shapes.medium)
            .padding(Dimens.SpaceMD)
    ) {
        Text(value, style = MaterialTheme.typography.headlineLarge, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2)
    }
}

// ───────── ما الذي يحتاج انتباهك؟ ─────────

@Composable
internal fun AttentionSection(
    verdict: OverviewVerdict,
    findings: List<Finding>,
    showAll: Boolean,
    onToggleAll: () -> Unit,
    onAction: (FindingAction) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
        Text(stringResource(R.string.ov_attention_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (findings.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val healthy = verdict == OverviewVerdict.HEALTHY
                Icon(
                    if (healthy) Icons.Default.CheckCircle else Icons.Default.HourglassTop, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(Dimens.IconSizeSmall)
                )
                Spacer(Modifier.width(Dimens.SpaceSM))
                Text(
                    stringResource(if (healthy) R.string.ov_attention_none else R.string.ov_verdict_checking),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }
        val shown = if (showAll) findings else findings.take(VISIBLE_FINDINGS)
        shown.forEach { f -> FindingCard(f, onAction) }
        if (findings.size > VISIBLE_FINDINGS) {
            TextButton(onClick = onToggleAll) {
                Text(if (showAll) stringResource(R.string.ov_attention_less) else stringResource(R.string.ov_attention_all, findings.size))
            }
        }
    }
}

private const val VISIBLE_FINDINGS = 3

@Composable
private fun FindingCard(f: Finding, onAction: (FindingAction) -> Unit) {
    val s = MaterialTheme.colorScheme
    val (container, sevRes, icon) = when (f.severity) {
        FindingSeverity.CONFIRMED -> Triple(s.errorContainer.copy(alpha = 0.55f), R.string.ov_sev_confirmed, Icons.Default.Error)
        FindingSeverity.SUSPECTED -> Triple(s.tertiaryContainer.copy(alpha = 0.55f), R.string.ov_sev_suspected, Icons.Default.Warning)
        FindingSeverity.INFO -> Triple(s.surfaceContainerLow, R.string.ov_sev_info, Icons.Default.Info)
    }
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = container),
        border = BorderStroke(1.dp, s.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeSmall))
                Spacer(Modifier.width(Dimens.SpaceSM))
                Text(stringResource(sevRes), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
            Text(findingTitle(f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(findingBody(f), style = MaterialTheme.typography.bodySmall, color = s.onSurfaceVariant)
            if (f.severity == FindingSeverity.INFO) {
                TextButton(onClick = { onAction(f.action) }, contentPadding = PaddingValues(0.dp)) { Text(findingActionLabel(f.action)) }
            } else {
                FilledTonalButton(onClick = { onAction(f.action) }) { Text(findingActionLabel(f.action)) }
            }
        }
    }
}

// ───────── الآن (حي) ─────────

@Composable
internal fun LiveSection(
    live: LiveSessionsUiState,
    sourceLine: String,
    sourceColor: Color,
    cpuHistory: List<Int>,
    onOpenActiveUsers: () -> Unit
) {
    val s = MaterialTheme.colorScheme
    val hotspot = live.active.count { it.kind == ActiveSessionKind.HOTSPOT }
    val um = live.active.count { it.kind == ActiveSessionKind.USER_MANAGER }
    val isLive = live.isFullyLive
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
        SectionHeader(stringResource(R.string.ov_live_title), stringResource(if (isLive) R.string.ov_badge_live else R.string.ov_badge_cached), isLive)
        Card(
            onClick = onOpenActiveUsers,
            shape = RoundedCornerShape(Dimens.RadiusLG),
            colors = CardDefaults.cardColors(containerColor = s.surfaceContainerLow),
            border = BorderStroke(1.dp, s.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(live.activeCount?.toString() ?: "—", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(R.string.ov_live_total), style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant)
                }
                // شريط التوزيع: لا يُرسم إلا مع بيانات؛ وإلا مسار فارغ
                Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(s.surfaceVariant)) {
                    if (hotspot > 0) Box(Modifier.weight(hotspot.toFloat()).fillMaxHeight().background(s.primary))
                    if (um > 0) Box(Modifier.weight(um.toFloat()).fillMaxHeight().background(s.tertiary))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceLG)) {
                    LegendDot(s.primary, "${stringResource(R.string.ov_live_hotspot)} $hotspot")
                    LegendDot(s.tertiary, "${stringResource(R.string.ov_live_um)} $um")
                }
                Text(sourceLine, style = MaterialTheme.typography.labelSmall, color = sourceColor)
            }
        }
        LoadSparkline(cpuHistory)
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(color = color, shape = CircleShape, modifier = Modifier.size(8.dp)) {}
        Spacer(Modifier.width(Dimens.SpaceXS))
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

/** منحنى حمل المعالج منذ فتح التطبيق؛ أقل من قراءتين = لا رسم (لا خط وهمي). */
@Composable
private fun LoadSparkline(history: List<Int>) {
    val s = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = s.surfaceContainerLow),
        border = BorderStroke(1.dp, s.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Text(stringResource(R.string.ov_cpu_trend), style = MaterialTheme.typography.labelMedium, color = s.onSurfaceVariant)
            if (history.size < 2) {
                Text(stringResource(R.string.ov_cpu_collecting), style = MaterialTheme.typography.bodySmall, color = s.onSurfaceVariant)
            } else {
                val line = s.primary
                val track = s.outlineVariant
                Canvas(Modifier.fillMaxWidth().height(48.dp)) {
                    // المحور ثابت 0..100% فلا يضلل تكبير تذبذب صغير
                    drawLine(track, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
                    val step = size.width / (history.size - 1)
                    val path = Path()
                    history.forEachIndexed { i, v ->
                        val x = i * step
                        val y = size.height - (v.coerceIn(0, 100) / 100f) * size.height
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, line, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
    }
}

// ───────── اليوم والتاريخ ─────────

@Composable
internal fun SectionHeader(title: String, badge: String, active: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Surface(
            shape = RoundedCornerShape(Dimens.RadiusFull),
            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        ) {
            Text(
                badge, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXXS)
            )
        }
    }
}

/** استهلاك آخر 24 ساعة (تحميل) من خانات Room المخزَّنة: خانة ناقصة تُرسم باهتة، ومفقودة تُرسم خطاً رفيعاً، لا أصفار. */
@Composable
internal fun UsageMiniChart(usage: UsageStatsUiState, onOpen: () -> Unit) {
    val s = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = s.surfaceContainerLow),
        border = BorderStroke(1.dp, s.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Text(stringResource(R.string.ov_usage_24h), style = MaterialTheme.typography.labelMedium, color = s.onSurfaceVariant)
            val pts = usage.points
            if (usage.neverCollected || pts.none { it.hasData }) {
                Text(stringResource(R.string.ov_usage_none), style = MaterialTheme.typography.bodySmall, color = s.onSurfaceVariant)
            } else {
                val max = pts.maxOf { it.downloadBytes }.coerceAtLeast(1L)
                Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                    pts.forEach { p ->
                        val frac = if (p.hasData) (p.downloadBytes.toFloat() / max).coerceIn(0.04f, 1f) else 0.02f
                        val color = when (p.status) {
                            BucketStatus.COMPLETE -> s.primary
                            BucketStatus.PARTIAL -> s.primary.copy(alpha = 0.45f)
                            BucketStatus.MISSING -> s.outlineVariant
                        }
                        Box(Modifier.weight(1f).fillMaxHeight(frac).clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)).background(color))
                    }
                }
                val total = Formatter.formatShortFileSize(ctx, pts.filter { it.hasData }.sumOf { it.downloadBytes })
                Text(
                    stringResource(R.string.ov_usage_total, total) +
                        if (usage.summary.incompletePoints > 0) " · " + stringResource(R.string.ov_usage_incomplete) else "",
                    style = MaterialTheme.typography.labelSmall, color = s.onSurfaceVariant
                )
            }
        }
    }
}

/** شريط مالي واحد بدل ثلاث بطاقات تفتح الشاشة نفسها. لا رقم إلا بعد تحميل ناجح؛ الفشل يظهر نصاً. */
@Composable
internal fun FinanceStrip(
    items: List<Triple<String, String, Boolean>>, // (label, value, failed)
    onOpen: () -> Unit
) {
    val s = MaterialTheme.colorScheme
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = s.surfaceContainerLow),
        border = BorderStroke(1.dp, s.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(Dimens.SpaceLG), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            items.forEach { (label, value, failed) ->
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = s.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (failed) Text(stringResource(R.string.overview_data_unavailable), style = MaterialTheme.typography.labelSmall, color = s.error)
                }
            }
        }
    }
}

// ───────── إجراءات سياقية ─────────

internal data class QuickActionUi(val action: QuickAction, val icon: ImageVector, val label: String, val onClick: () -> Unit, val loading: Boolean = false)

@Composable
internal fun ContextualActionsRow(actions: List<QuickActionUi>, onMore: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
        Text(stringResource(R.string.ov_actions_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        actions.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
                row.forEach { a ->
                    FilledTonalButton(
                        onClick = a.onClick, enabled = !a.loading, modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(Dimens.RadiusMD)
                    ) {
                        Icon(a.icon, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeSmall))
                        Spacer(Modifier.width(Dimens.SpaceSM))
                        Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        OutlinedButton(onClick = onMore, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)) {
            Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeSmall))
            Spacer(Modifier.width(Dimens.SpaceSM))
            Text(stringResource(R.string.ov_all_actions))
        }
    }
}
