@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.RefreshNote
import ps.mgtik.hotspot.ui.viewmodel.UsagePeriod
import ps.mgtik.hotspot.ui.viewmodel.UsageStatsUiState
import ps.mgtik.hotspot.ui.viewmodel.UsageStatsViewModel
import ps.mgtik.hotspot.domain.usage.BucketStatus
import ps.mgtik.hotspot.domain.usage.UsageMetric
import ps.mgtik.hotspot.domain.usage.UsagePoint
import ps.mgtik.hotspot.domain.usage.UsageSeries
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale

/**
 * S43 - إحصائيات الاستهلاك: شاشة واحدة بثلاثة تبويبات (24 ساعة / 7 أيام / شهر) تعرض خانات محرك القياس الواحد.
 * الرسم يميّز ثلاث حالات: خانة مكتملة (عمود كامل)، ناقصة (عمود شفاف بإطار: رُصد جزء منها أو تخلّلتها فجوة)، ولا بيانات (علامة رفيعة محايدة).
 * الصفر الحقيقي (مرصود بلا استهلاك) عمود رفيع بلون البيانات، لا يُخلَط بغياب القياس.
 */
@Composable
fun S43_UsageStatsScreen(onBack: () -> Unit, viewModel: UsageStatsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    var confirmReset by remember { mutableStateOf(false) }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.usage_reset_title)) },
            text = { Text(stringResource(R.string.usage_reset_body)) },
            confirmButton = { TextButton(onClick = { confirmReset = false; viewModel.resetData() }) { Text(stringResource(R.string.usage_reset_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.usage_reset_cancel)) } }
        )
    }
    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.usage_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.umdb_back)) } },
                actions = {
                    if (state.refreshing) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = viewModel::refresh) { Icon(Icons.Default.Refresh, stringResource(R.string.usage_refresh)) }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val tabs = UsagePeriod.values()
            TabRow(selectedTabIndex = state.period.ordinal) {
                tabs.forEach { p ->
                    Tab(selected = state.period == p, onClick = { viewModel.setPeriod(p) },
                        text = { Text(stringResource(periodLabel(p))) })
                }
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
            ) {
                MetricChips(state.metric, viewModel::setMetric)
                if (state.period == UsagePeriod.MONTH) MonthNavigator(state, viewModel::previousMonth, viewModel::nextMonth)
                if (state.neverCollected) NeverCollectedCard() else {
                    SummaryRow(state)
                    ChartCard(state)
                    Legend()
                    state.comparison?.let { ComparisonCard(it) }
                }
                state.refreshNote?.let { n ->
                    Text(stringResource(noteLabel(n)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!state.neverCollected) {
                    TextButton(onClick = { confirmReset = true }) { Text(stringResource(R.string.usage_reset_action)) }
                }
                state.lastCollectionMs?.let { ms ->
                    Text(
                        stringResource(R.string.usage_last_collected, formatClock(ms, state.offsetSeconds)),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricChips(current: UsageMetric, onSelect: (UsageMetric) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        UsageMetric.values().forEach { m ->
            FilterChip(selected = current == m, onClick = { onSelect(m) }, label = { Text(stringResource(metricLabel(m))) })
        }
    }
}

@Composable
private fun MonthNavigator(state: UsageStatsUiState, onPrev: () -> Unit, onNext: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        IconButton(onClick = onPrev) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.usage_prev_month)) }
        Text(
            state.month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + state.month.year,
            style = MaterialTheme.typography.titleSmall
        )
        IconButton(onClick = onNext, enabled = state.canGoNextMonth) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.usage_next_month)) }
    }
}

@Composable
private fun NeverCollectedCard() {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.usage_never_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.usage_never_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SummaryRow(state: UsageStatsUiState) {
    val s = state.summary
    val perLabel = if (state.period == UsagePeriod.DAY) R.string.usage_avg_hour else R.string.usage_avg_day
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        StatCard(Modifier.weight(1f), stringResource(R.string.usage_total), formatBytes(s.totalBytes))
        StatCard(
            Modifier.weight(1f), stringResource(R.string.usage_peak),
            s.peak?.let { formatBytes(UsageSeries.valueOf(it, state.metric)) } ?: "—",
            sub = s.peak?.let { pointLabel(it, state) }
        )
        StatCard(Modifier.weight(1f), stringResource(perLabel), s.averageBytes?.let(::formatBytes) ?: "—")
    }
}

@Composable
private fun StatCard(modifier: Modifier, label: String, value: String, sub: String? = null) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
        Column(Modifier.padding(Dimens.SpaceMD)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall)
            if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun ChartCard(state: UsageStatsUiState) {
    val points = state.points
    if (points.isEmpty()) return
    val max = points.filter { it.hasData }.maxOfOrNull { UsageSeries.valueOf(it, state.metric) } ?: 0L
    val every = when { points.size <= 8 -> 1; points.size <= 24 -> 4; else -> 5 }
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outlineVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD)) {
            Row(Modifier.fillMaxWidth().height(160.dp), verticalAlignment = Alignment.Bottom) {
                points.forEach { p ->
                    val value = UsageSeries.valueOf(p, state.metric)
                    Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 1.dp), contentAlignment = Alignment.BottomCenter) {
                        when {
                            // لا بيانات: علامة رفيعة محايدة (ليست صفراً)
                            p.status == BucketStatus.MISSING ->
                                Box(Modifier.fillMaxWidth().height(2.dp).background(outline.copy(alpha = 0.6f)))
                            // صفر حقيقي: خط رفيع بلون البيانات
                            value == 0L -> Box(Modifier.fillMaxWidth().height(2.dp).background(primary))
                            else -> {
                                val fraction = if (max > 0) (value.toDouble() / max).toFloat().coerceIn(0.03f, 1f) else 0.03f
                                val shape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
                                if (p.status == BucketStatus.COMPLETE) {
                                    Box(Modifier.fillMaxWidth().fillMaxHeight(fraction).background(primary, shape))
                                } else {
                                    // ناقص: عمود شفاف بإطار (بيانات جزئية أو تخلّلتها فجوة)
                                    androidx.compose.material3.Surface(
                                        modifier = Modifier.fillMaxWidth().fillMaxHeight(fraction), shape = shape,
                                        color = primary.copy(alpha = 0.35f), border = BorderStroke(1.dp, primary)
                                    ) {}
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Dimens.SpaceXS))
            Row(Modifier.fillMaxWidth()) {
                points.forEachIndexed { i, p ->
                    Text(
                        text = if (i % every == 0 || i == points.lastIndex && points.size <= 8) axisLabel(p, state) else "",
                        modifier = Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1,
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ComparisonCard(c: ps.mgtik.hotspot.domain.usage.MonthComparison) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Text(stringResource(R.string.usage_compare_title, c.days), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.usage_compare_current, formatBytes(c.currentBytes)), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.usage_compare_previous, formatBytes(c.previousBytes)), style = MaterialTheme.typography.bodySmall)
            val pct = c.percentChange
            Text(
                if (pct == null) stringResource(R.string.usage_compare_na)
                else stringResource(R.string.usage_compare_change, String.format(Locale.ROOT, "%+.0f", pct)),
                style = MaterialTheme.typography.labelLarge
            )
            if (!c.comparable) Text(stringResource(R.string.usage_compare_incomplete), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun Legend() {
    val primary = MaterialTheme.colorScheme.primary
    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceLG), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(stringResource(R.string.usage_legend_complete)) { Box(Modifier.size(10.dp).background(primary)) }
        LegendItem(stringResource(R.string.usage_legend_partial)) {
            Box(Modifier.size(10.dp).background(primary.copy(alpha = 0.35f)))
        }
        LegendItem(stringResource(R.string.usage_legend_missing)) {
            Box(Modifier.width(10.dp).height(2.dp).background(MaterialTheme.colorScheme.outlineVariant))
        }
    }
}

@Composable
private fun LegendItem(text: String, swatch: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        swatch()
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ───────────── تنسيق ─────────────

private fun periodLabel(p: UsagePeriod) = when (p) {
    UsagePeriod.DAY -> R.string.usage_tab_day
    UsagePeriod.WEEK -> R.string.usage_tab_week
    UsagePeriod.MONTH -> R.string.usage_tab_month
}

private fun metricLabel(m: UsageMetric) = when (m) {
    UsageMetric.DOWNLOAD -> R.string.usage_metric_download
    UsageMetric.UPLOAD -> R.string.usage_metric_upload
    UsageMetric.TOTAL -> R.string.usage_metric_total
}

private fun noteLabel(n: RefreshNote) = when (n) {
    RefreshNote.NOT_CONNECTED -> R.string.usage_note_not_connected
    RefreshNote.FAILED -> R.string.usage_note_failed
    RefreshNote.NO_NEW_DATA -> R.string.usage_note_no_new
}

/** تسمية محور الخانة: ساعة (24س)، يوم الأسبوع المختصر (7أ)، أو رقم اليوم (الشهر). */
private fun axisLabel(p: UsagePoint, state: UsageStatsUiState): String = when (state.period) {
    UsagePeriod.DAY -> String.format(Locale.ROOT, "%02d", hourOf(p.start, state.offsetSeconds))
    UsagePeriod.WEEK -> LocalDate.ofEpochDay(p.start).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    UsagePeriod.MONTH -> LocalDate.ofEpochDay(p.start).dayOfMonth.toString()
}

private fun pointLabel(p: UsagePoint, state: UsageStatsUiState): String = when (state.period) {
    UsagePeriod.DAY -> String.format(Locale.ROOT, "%02d:00", hourOf(p.start, state.offsetSeconds))
    else -> LocalDate.ofEpochDay(p.start).let { it.dayOfMonth.toString() + "/" + it.monthValue }
}

private fun hourOf(startEpochSec: Long, offsetSeconds: Long): Int =
    Instant.ofEpochSecond(startEpochSec).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds.toInt())).hour

private fun formatClock(ms: Long, offsetSeconds: Long): String =
    Instant.ofEpochMilli(ms).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds.toInt())).let {
        String.format(Locale.ROOT, "%02d:%02d", it.hour, it.minute)
    }

internal fun formatBytes(b: Long): String = when {
    b >= 1L shl 40 -> String.format(Locale.ROOT, "%.2f TiB", b / 1099511627776.0)
    b >= 1L shl 30 -> String.format(Locale.ROOT, "%.2f GiB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format(Locale.ROOT, "%.1f MiB", b / 1048576.0)
    b >= 1L shl 10 -> String.format(Locale.ROOT, "%.0f KiB", b / 1024.0)
    else -> "$b B"
}
