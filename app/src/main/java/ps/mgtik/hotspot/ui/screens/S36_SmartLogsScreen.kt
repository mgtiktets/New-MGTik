package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.logs.EventLevel
import ps.mgtik.hotspot.domain.logs.EventSource
import ps.mgtik.hotspot.domain.logs.LogAnalytics
import ps.mgtik.hotspot.domain.logs.LogEvent
import ps.mgtik.hotspot.domain.logs.LogFilter
import ps.mgtik.hotspot.domain.logs.LogInsight
import ps.mgtik.hotspot.domain.logs.LogPreset
import ps.mgtik.hotspot.domain.logs.LogReport
import ps.mgtik.hotspot.domain.logs.LogExport
import ps.mgtik.hotspot.ui.util.ShareFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.viewmodel.SmartLogsUiState
import ps.mgtik.hotspot.ui.viewmodel.SmartLogsViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private const val PAGE = 50
private val PERIODS = listOf(3_600L, 21_600L, 86_400L, 604_800L)

@Composable
private fun periodLabel(sec: Long): String = stringResource(when (sec) {
    3_600L -> R.string.sl_period_1h
    21_600L -> R.string.sl_period_6h
    86_400L -> R.string.sl_period_24h
    604_800L -> R.string.sl_period_7d
    else -> R.string.sl_period_any
})
/** وظائف مركز السجلات: لكل بطاقة شاشة مستقلة. كلها تعرض نتيجة القراءة الواحدة نفسها ما عدا بحث UM المتقدم. */
internal enum class LogPage(@StringRes val title: Int, @StringRes val description: Int, val icon: ImageVector) {
    ANALYSIS(R.string.hub_log_analysis, R.string.hub_log_analysis_desc, Icons.Default.Insights),
    SYSTEM(R.string.hub_log_system, R.string.hub_log_system_desc, Icons.Default.Router),
    UM(R.string.hub_log_um, R.string.hub_log_um_desc, Icons.Default.Group),
    UM_SEARCH(R.string.hub_log_search, R.string.hub_log_search_desc, Icons.Default.Search),
    TIMELINE(R.string.hub_log_timeline, R.string.hub_log_timeline_desc, Icons.Default.Timeline),
    CONFIG(R.string.hub_log_config, R.string.hub_log_config_desc, Icons.Default.Settings)
}

/**
 * Smart Logs Center: لوحة بطاقات تقود إلى شاشة متخصصة لكل وظيفة ([LogPage]).
 * لا استطلاع دوري: القراءة بطلب المستخدم فقط، ونتيجتها مشتركة بين الشاشات فلا تُعاد. الأحداث الأصلية منفصلة عن الاستنتاجات.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S36_SmartLogsScreen(
    onBack: () -> Unit,
    /** مستخدم User Manager (مُدار ⇒ تفاصيله، وإلا مساحة العمل). */
    onOpenUser: (String) -> Unit,
    /** مستخدم Hotspot: شاشة Hotspot على المستخدم؛ أحداث سجل النظام ذات الاسم مصدرها Hotspot لا UM. */
    onOpenHotspotUser: (String) -> Unit,
    viewModel: SmartLogsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var pageName by rememberSaveable { mutableStateOf(if (viewModel.openedFromHint) LogPage.TIMELINE.name else null) }
    val page = pageName?.let { LogPage.valueOf(it) }
    val states = rememberSaveableStateHolder()
    LaunchedEffect(Unit) {
        viewModel.loadConfig()
        page?.let { viewModel.enterSection(it.name) }
    }
    fun open(p: LogPage, filter: LogFilter? = null) {
        viewModel.enterSection(p.name, filter)
        pageName = p.name
    }
    BackHandler(enabled = page != null) { pageName = null }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(page?.title ?: R.string.sl_title)) },
            navigationIcon = {
                MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), onClick = { if (page != null) pageName = null else onBack() })
            }
        )
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            states.SaveableStateProvider(pageName ?: "home") {
                when (page) {
                    null -> LogsHome(state, viewModel) { open(it) }
                    LogPage.ANALYSIS -> AnalysisPage(state, viewModel) { f, p -> open(p, f) }
                    LogPage.SYSTEM -> EventsPage(state, viewModel, scope = EventSource.SYSTEM)
                    LogPage.UM -> EventsPage(state, viewModel, scope = EventSource.USER_MANAGER)
                    LogPage.UM_SEARCH -> S36_LogsScreen(onBack = {}, embedded = true)
                    LogPage.TIMELINE -> EventsPage(state, viewModel, scope = null)
                    LogPage.CONFIG -> Column(Modifier.fillMaxSize()) {
                        LastChangeCard(state)
                        Box(Modifier.weight(1f)) { ConfigTab(state, viewModel) }
                    }
                }
            }
        }
    }

    state.selected?.let { e ->
        EventInspector(
            e, state, onDismiss = { viewModel.select(null) },
            onOpenUser = { viewModel.select(null); if (e.source == EventSource.SYSTEM) onOpenHotspotUser(it) else onOpenUser(it) }
        )
    }
}

// ───────────── مساعدات العرض ─────────────

@StringRes private fun levelRes(l: EventLevel) = when (l) {
    EventLevel.CRITICAL -> R.string.sl_level_critical
    EventLevel.ERROR -> R.string.sl_level_error
    EventLevel.WARNING -> R.string.sl_level_warning
    EventLevel.INFO -> R.string.sl_level_info
    EventLevel.DEBUG -> R.string.sl_level_debug
    EventLevel.UNKNOWN -> R.string.sl_level_unknown
}

@StringRes private fun sourceRes(s: EventSource) = when (s) {
    EventSource.SYSTEM -> R.string.sl_source_system
    EventSource.USER_MANAGER -> R.string.sl_source_um
    EventSource.NETWORK -> R.string.net_title
}

@Composable
private fun levelColor(l: EventLevel): Color = when (l) {
    EventLevel.CRITICAL, EventLevel.ERROR -> MaterialTheme.colorScheme.error
    EventLevel.WARNING -> LocalMgtikExtendedColors.current.warning
    EventLevel.INFO -> LocalMgtikExtendedColors.current.info
    else -> MaterialTheme.colorScheme.outline
}

private fun timeText(e: LogEvent, zone: ZoneId): String =
    e.epochSeconds?.let { TIME_FMT.format(Instant.ofEpochSecond(it).atZone(zone)) } ?: e.timeRaw

@Composable
private fun titleOf(e: LogEvent): String {
    val kind = e.kind?.let { k -> runCatching { LogEventKind.valueOf(k) }.getOrNull() }
    return when {
        kind != null -> stringResource(kindRes(kind))
        e.service != null -> e.service.replaceFirstChar { it.uppercase() }
        else -> stringResource(R.string.sl_source_system)
    }
}

// ───────────── الرئيسية: بطاقات الوظائف ─────────────

@Composable
private fun LogsHome(state: SmartLogsUiState, vm: SmartLogsViewModel, onOpen: (LogPage) -> Unit) {
    val stats = remember(state.events) { LogAnalytics.overview(state.events) }
    val accents = mapOf(
        LogPage.ANALYSIS to MaterialTheme.colorScheme.tertiary,
        LogPage.SYSTEM to LocalMgtikExtendedColors.current.info,
        LogPage.UM to LocalMgtikExtendedColors.current.success,
        LogPage.UM_SEARCH to MaterialTheme.colorScheme.primary,
        LogPage.TIMELINE to LocalMgtikExtendedColors.current.warning,
        LogPage.CONFIG to MaterialTheme.colorScheme.secondary
    )
    val notRead = stringResource(if (state.logsLoading) R.string.sl_loading else R.string.hub_not_read)
    val unavailable = stringResource(R.string.hub_unavailable)
    val partial = state.systemErrorRes != null || state.umErrorRes != null

    HubGrid(Modifier.fillMaxSize()) {
        hubFullRow("load") { LoadCard(state, vm) }
        items(LogPage.entries.toList(), key = { it.name }) { p ->
            var metric: String? = null
            var status: String? = null
            var error = false
            /** مؤشر يعتمد على القراءة: لا يظهر صفر لمصدر لم يُقرأ أو تعذرت قراءته. */
            fun reading(failed: Boolean, count: Int, label: String) {
                when {
                    failed -> { status = unavailable; error = true }
                    !state.logsLoaded -> status = notRead
                    else -> { metric = count.toString(); status = label }
                }
            }
            when (p) {
                LogPage.ANALYSIS -> reading(state.systemErrorRes != null && state.umErrorRes != null, stats.errors, stringResource(R.string.hub_log_metric_errors))
                LogPage.SYSTEM -> reading(state.systemErrorRes != null, stats.system, stringResource(R.string.hub_log_metric_events))
                LogPage.UM -> reading(state.umErrorRes != null, stats.userManager, stringResource(R.string.hub_log_metric_events))
                LogPage.UM_SEARCH -> status = stringResource(R.string.hub_log_on_demand)
                LogPage.TIMELINE -> reading(
                    state.systemErrorRes != null && state.umErrorRes != null, stats.total,
                    stringResource(if (partial) R.string.hub_log_partial else R.string.hub_log_metric_events)
                )
                LogPage.CONFIG -> {
                    val c = state.config
                    when {
                        state.configLoading -> status = stringResource(R.string.sl_loading)
                        state.configErrorRes != null -> { status = unavailable; error = true }
                        c != null -> { metric = c.rules.size.toString(); status = stringResource(R.string.hub_log_rules_fmt, c.rules.count { it.disabled }) }
                        else -> status = notRead
                    }
                }
            }
            HubCard(
                icon = p.icon, title = stringResource(p.title), description = stringResource(p.description),
                accent = accents.getValue(p), onClick = { onOpen(p) }, metric = metric, status = status, statusIsError = error
            )
        }
    }
}

// ───────────── التحليل والمؤشرات ─────────────

@Composable
private fun AnalysisPage(state: SmartLogsUiState, vm: SmartLogsViewModel, onOpen: (LogFilter, LogPage) -> Unit) {
    val zone = remember { ZoneId.systemDefault() }
    val stats = remember(state.events) { LogAnalytics.overview(state.events) }
    val repeated = remember(state.events) { LogAnalytics.repeated(state.events, limit = 5) }
    val spike = remember(state.events) { LogAnalytics.authFailureSpike(state.events) }
    LazyColumn(
        contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD),
        modifier = Modifier.fillMaxSize()
    ) {
        item { LoadCard(state, vm) }
        if (state.logsLoaded) {
            // مؤشرات الأخطاء والتحذيرات تعدّ كل المصادر، فتفتح الخط الزمني بلا تقييد مصدر ليتطابق العدد
            val tiles = listOf(
                Triple(R.string.sl_stat_total, stats.total, LogFilter() to LogPage.TIMELINE),
                Triple(R.string.sl_stat_system, stats.system, LogFilter() to LogPage.SYSTEM),
                Triple(R.string.sl_stat_um, stats.userManager, LogFilter() to LogPage.UM),
                Triple(R.string.sl_stat_errors, stats.errors, LogPreset.CRITICAL_ERRORS.filter().copy(source = null) to LogPage.TIMELINE),
                Triple(R.string.sl_stat_warnings, stats.warnings, LogPreset.WARNINGS.filter().copy(source = null) to LogPage.TIMELINE),
                Triple(R.string.sl_stat_auth_ok, stats.authOk, LogPreset.UM_AUTH_OK.filter() to LogPage.TIMELINE),
                Triple(R.string.sl_stat_auth_fail, stats.authFail, LogPreset.UM_AUTH_FAIL.filter() to LogPage.TIMELINE),
                Triple(R.string.sl_stat_sessions, stats.sessionEvents, LogPreset.UM_SESSIONS.filter() to LogPage.TIMELINE)
            )
            items(tiles.chunked(2)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { (label, n, target) ->
                        Card(onClick = { onOpen(target.first, target.second) }, modifier = Modifier.weight(1f)) {
                            Column(Modifier.padding(Dimens.SpaceMD)) {
                                Text(n.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (pair.size == 1) Box(Modifier.weight(1f))
                }
            }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        stats.lastEpoch?.let { Text(stringResource(R.string.sl_last_event_fmt, TIME_FMT.format(Instant.ofEpochSecond(it).atZone(zone))), style = MaterialTheme.typography.bodyMedium) }
                        Text(
                            stats.perHour?.let { stringResource(R.string.sl_rate_fmt, it) } ?: stringResource(R.string.sl_rate_unknown),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
            if (spike != null || repeated.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Text(stringResource(R.string.sl_insights_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.sl_insights_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                spike?.let { sp ->
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(R.string.sl_spike_fmt, sp.current, (sp.windowSeconds / 60).toInt(), sp.baselinePerWindow),
                                modifier = Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
                items(repeated, key = { it.sample.id }) { r -> RepeatedCard(r, zone) { vm.select(r.sample) } }
            }
        }
    }
}

@Composable
private fun LastChangeCard(state: SmartLogsUiState) {
    val a = state.lastConfigChange ?: return
    val zone = remember { ZoneId.systemDefault() }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
            Text(stringResource(R.string.sl_last_change_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(TIME_FMT.format(Instant.ofEpochMilli(a.timestamp).atZone(zone)), style = MaterialTheme.typography.bodySmall)
            Text(a.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RepeatedCard(r: LogInsight.Repeated, zone: ZoneId, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
            Text(stringResource(R.string.sl_repeated_fmt, r.count), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text(r.sample.message, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (r.firstSeen != null && r.lastSeen != null) {
                Text(
                    stringResource(R.string.sl_first_last_fmt, TIME_FMT.format(Instant.ofEpochSecond(r.firstSeen).atZone(zone)), TIME_FMT.format(Instant.ofEpochSecond(r.lastSeen).atZone(zone))),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

@Composable
private fun LoadCard(state: SmartLogsUiState, vm: SmartLogsViewModel) {
    val zone = remember { ZoneId.systemDefault() }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            if (!state.logsLoaded && !state.logsLoading) Text(stringResource(R.string.sl_load_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.logsLoading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(stringResource(R.string.sl_loading), style = MaterialTheme.typography.bodySmall) }
            state.systemErrorRes?.let { Text(stringResource(R.string.sl_system_error_fmt, stringResource(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            state.umErrorRes?.let { Text(stringResource(R.string.sl_um_error_fmt, stringResource(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (state.logsLoaded) {
                state.readAtMillis?.let { Text(stringResource(R.string.sl_read_at_fmt, TIME_FMT.format(Instant.ofEpochMilli(it).atZone(zone)), state.systemRows), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                if (state.umTruncated) Text(stringResource(R.string.sl_um_truncated_fmt, state.umTotalRead), style = MaterialTheme.typography.labelSmall, color = LocalMgtikExtendedColors.current.warning)
                if (state.eventsCapped) Text(stringResource(R.string.sl_capped_fmt, state.eventsTotal, state.events.size), style = MaterialTheme.typography.labelSmall, color = LocalMgtikExtendedColors.current.warning)
                if (LogAnalytics.timeUnavailable(state.events, EventSource.SYSTEM)) Text(stringResource(R.string.sl_time_unavailable_system), style = MaterialTheme.typography.labelSmall, color = LocalMgtikExtendedColors.current.warning)
                if (state.truncated) Text(stringResource(R.string.sl_truncated_fmt, ps.mgtik.hotspot.data.logs.LoggingRouterSource.MAX_KEEP, state.systemRows), style = MaterialTheme.typography.labelSmall, color = LocalMgtikExtendedColors.current.warning)
            }
            Button(onClick = { vm.loadLogs(force = state.logsLoaded) }, enabled = !state.logsLoading, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (state.logsLoaded) R.string.sl_refresh else R.string.sl_load))
            }
        }
    }
}

// ───────────── System / Timeline ─────────────

@Composable
private fun EventsPage(state: SmartLogsUiState, vm: SmartLogsViewModel, scope: EventSource?) {
    val zone = remember { ZoneId.systemDefault() }
    val effective = if (scope != null) state.filter.copy(source = scope) else state.filter
    val ctx = LocalContext.current
    val exportScope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val exportFailed = stringResource(R.string.sl_export_failed)
    val list = remember(state.events, effective, state.referenceEpoch) { effective.filterEvents(state.events, state.referenceEpoch) }
    var visible by rememberSaveable(effective.toString()) { mutableIntStateOf(PAGE) }
    LazyColumn(
        contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM),
        modifier = Modifier.fillMaxSize()
    ) {
        item { SnackbarHost(snackbar) }
        item { LoadCard(state, vm) }
        if (state.logsLoaded) {
            item { FilterPanel(state, vm, scope) }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(stringResource(R.string.sl_matched_fmt, list.size, state.events.size), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(enabled = list.isNotEmpty(), onClick = {
                        exportScope.launch {
                            val file = withContext(Dispatchers.IO) {
                                runCatching {
                                    val dir = java.io.File(ctx.cacheDir, "exports").apply { mkdirs() }
                                    java.io.File(dir, "smart-logs-" + System.currentTimeMillis() + ".csv").apply {
                                        // BOM كي يقرأ Excel العربية بترميز UTF-8
                                        writeText("\uFEFF" + LogExport.csv(list) { timeText(it, zone) }, Charsets.UTF_8)
                                    }
                                }.getOrNull()
                            }
                            if (file != null) runCatching { ShareFiles.share(ctx, file, "text/csv") }.onFailure { snackbar.showSnackbar(exportFailed) }
                            else snackbar.showSnackbar(exportFailed)
                        }
                    }) { Text(stringResource(R.string.sl_export_csv)) }
                }
            }
            val period = effective.periodSeconds
            val ref = state.referenceEpoch
            if (period != null && ref != null) item {
                // المقارنة على ما يطابق بقية المرشحات (بدون شرط الفترة نفسه) بين آخر فترة والتي قبلها بالطول نفسه
                val cmp = remember(state.events, effective, ref) { LogAnalytics.comparePeriods(effective.copy(periodSeconds = null).filterEvents(state.events, ref), ref, period) }
                val trend = if (cmp.delta == 0) stringResource(R.string.sl_compare_same) else (if (cmp.delta > 0) "+" else "") + cmp.delta
                Text(stringResource(R.string.sl_compare_fmt, periodLabel(period), cmp.current, cmp.previous, trend), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val sourceFailed = (scope == EventSource.SYSTEM && state.systemErrorRes != null) || (scope == EventSource.USER_MANAGER && state.umErrorRes != null)
            if (list.isEmpty()) item { Text(stringResource(if (sourceFailed) R.string.hub_log_source_unavailable else R.string.sl_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(list.take(visible), key = { it.id }) { e -> EventRow(e, zone) { vm.select(e) } }
            if (list.size > visible) item {
                OutlinedButton(onClick = { visible += PAGE }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sl_show_more_fmt, list.size - visible)) }
            }
        }
    }
}

@Composable
private fun FilterPanel(state: SmartLogsUiState, vm: SmartLogsViewModel, scope: EventSource?) {
    val f = state.filter
    var saveDialog by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    val presets = LogPreset.values().filter { p -> if (scope == EventSource.SYSTEM) !p.umOnly else true }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        OutlinedTextField(value = f.text, onValueChange = { vm.setFilter(f.copy(text = it)) }, label = { Text(stringResource(R.string.sl_search_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(value = f.username, onValueChange = { vm.setFilter(f.copy(username = it)) }, label = { Text(stringResource(R.string.sl_filter_user)) }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = f.ip, onValueChange = { vm.setFilter(f.copy(ip = it)) }, label = { Text(stringResource(R.string.sl_filter_ip)) }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(value = f.service, onValueChange = { vm.setFilter(f.copy(service = it)) }, label = { Text(stringResource(R.string.sl_filter_service)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.sl_period_label), style = MaterialTheme.typography.labelMedium)
            FilterChip(selected = f.periodSeconds == null, onClick = { vm.setFilter(f.copy(periodSeconds = null)) }, label = { Text(stringResource(R.string.sl_period_any)) })
            PERIODS.forEach { sec -> FilterChip(selected = f.periodSeconds == sec, onClick = { vm.setFilter(f.copy(periodSeconds = sec)) }, label = { Text(periodLabel(sec)) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            presets.forEach { p -> FilterChip(selected = f == p.filter() || (scope != null && f.copy(source = scope) == p.filter()), onClick = { vm.applyPreset(p) }, label = { Text(stringResource(presetRes(p))) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            listOf(EventLevel.CRITICAL, EventLevel.ERROR, EventLevel.WARNING, EventLevel.INFO, EventLevel.DEBUG).forEach { l ->
                FilterChip(selected = l in f.levels, onClick = { vm.setFilter(f.copy(levels = if (l in f.levels) f.levels - l else f.levels + l)) }, label = { Text(stringResource(levelRes(l))) })
            }
        }
        if (state.savedFilters.isNotEmpty()) {
            Text(stringResource(R.string.sl_saved_filters), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                state.savedFilters.forEach { s ->
                    FilterChip(selected = false, onClick = { vm.useSaved(s.id) }, label = { Text(s.name) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                state.savedFilters.forEach { s -> TextButton(onClick = { vm.deleteSaved(s.id) }) { Text(stringResource(R.string.sl_delete_saved_fmt, s.name), style = MaterialTheme.typography.labelSmall) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            TextButton(onClick = vm::clearFilter, enabled = f.activeCount > 0) { Text(stringResource(R.string.sl_clear_filter)) }
            TextButton(onClick = { saveName = ""; saveDialog = true }, enabled = f.activeCount > 0) { Text(stringResource(R.string.sl_save_filter)) }
        }
    }
    if (saveDialog) {
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            title = { Text(stringResource(R.string.sl_save_filter)) },
            text = { OutlinedTextField(value = saveName, onValueChange = { saveName = it }, label = { Text(stringResource(R.string.sl_filter_name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.saveCurrentFilter(saveName); saveDialog = false }, enabled = saveName.isNotBlank()) { Text(stringResource(R.string.sl_save)) } },
            dismissButton = { TextButton(onClick = { saveDialog = false }) { Text(stringResource(R.string.sl_cancel)) } }
        )
    }
}

@StringRes private fun presetRes(p: LogPreset) = when (p) {
    LogPreset.CRITICAL_ERRORS -> R.string.sl_preset_critical
    LogPreset.WARNINGS -> R.string.sl_preset_warnings
    LogPreset.CONNECTION_ERRORS -> R.string.sl_preset_connection
    LogPreset.FIREWALL -> R.string.sl_preset_firewall
    LogPreset.CONFIG_CHANGES -> R.string.sl_preset_config
    LogPreset.LAST_HOUR -> R.string.sl_preset_last_hour
    LogPreset.UM_AUTH_OK -> R.string.sl_preset_um_auth_ok
    LogPreset.UM_AUTH_FAIL -> R.string.sl_preset_um_auth_fail
    LogPreset.UM_SESSIONS -> R.string.sl_preset_um_sessions
    LogPreset.UM_EXPIRY -> R.string.sl_preset_um_expiry
}

@Composable
private fun EventRow(e: LogEvent, zone: ZoneId, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(levelColor(e.level)))
            Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                Text(titleOf(e), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(e.message, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = buildList {
                    add(timeText(e, zone)); add(stringResource(sourceRes(e.source)))
                    if (e.level != EventLevel.UNKNOWN) add(stringResource(levelRes(e.level)))
                    e.username?.let { add(it) }; e.ip?.let { add(it) }
                }.joinToString(" • ")
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

// ───────────── Event Inspector ─────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventInspector(e: LogEvent, state: SmartLogsUiState, onDismiss: () -> Unit, onOpenUser: (String) -> Unit) {
    val zone = remember { ZoneId.systemDefault() }
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    val idx = state.events.indexOfFirst { it.id == e.id }
    // القائمة الأحدث أولاً: الأقدم بعد المؤشر، والأحدث قبله. نعرضها زمنياً (الأقدم ← الأحدث)
    val older = if (idx >= 0) state.events.drop(idx + 1).take(2).reversed() else emptyList()
    val newer = if (idx > 0) state.events.subList(maxOf(0, idx - 2), idx) else emptyList()
    val sourceLabel = stringResource(sourceRes(e.source))
    val levelLabel = stringResource(levelRes(e.level))
    val report = remember(e, older, newer) { LogReport.build(e, timeText(e, zone), sourceLabel, levelLabel, older + newer) { timeText(it, zone) } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(titleOf(e), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(e.message, style = MaterialTheme.typography.bodyMedium)
            InspectorField(R.string.sl_f_time, timeText(e, zone) + if (e.timeRaw.isNotBlank() && e.timeRaw != timeText(e, zone)) " (${e.timeRaw})" else "")
            InspectorField(R.string.sl_f_source, sourceLabel)
            InspectorField(R.string.sl_f_level, if (e.level == EventLevel.UNKNOWN) null else levelLabel)
            InspectorField(R.string.sl_f_topics, e.topics.joinToString(",").ifBlank { null })
            InspectorField(R.string.sl_f_type, e.typeRaw)
            InspectorField(R.string.sl_f_user, e.username)
            InspectorField(R.string.sl_f_ip, e.ip)
            InspectorField(R.string.sl_f_session, e.sessionId)
            Text(stringResource(R.string.sl_explain_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (older.isNotEmpty() || newer.isNotEmpty()) {
                Text(stringResource(R.string.sl_nearby), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                (older + newer).forEach { n -> Text("${timeText(n, zone)} — ${n.message}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(report)) }) { Text(stringResource(R.string.sl_copy_report)) }
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, report) }, null))
                }) { Text(stringResource(R.string.sl_share_report)) }
            }
            e.username?.let { u -> Button(onClick = { onOpenUser(u) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(if (e.source == EventSource.SYSTEM) R.string.sl_open_hotspot_user_fmt else R.string.sl_open_user_fmt, u)) } }
        }
    }
}

@Composable
private fun InspectorField(@StringRes label: Int, value: String?) {
    if (value.isNullOrBlank()) return
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
