package ps.mgtik.hotspot.ui.screens.ops

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.IntegrationInstructions
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.LeadingIconTab
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.model.RouterStatus
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.OpsSummaryState
import ps.mgtik.hotspot.ui.viewmodel.OpsSummaryViewModel
import ps.mgtik.hotspot.ops.core.targetsDiagnostics
import ps.mgtik.hotspot.ops.core.targetsMonitor
import ps.mgtik.hotspot.ops.tasks.TaskLink
import ps.mgtik.hotspot.ui.viewmodel.OpsLinkViewModel
import ps.mgtik.hotspot.ui.viewmodel.RouterStatusViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** تبويبات مركز العمليات؛ الترتيب هو ترتيب العرض والفهرس المحفوظ في rememberSaveable. «الآن» هو الافتراضي. */
internal enum class OpsTab(@StringRes val titleRes: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    // مراقبة
    NOW(R.string.ops_tab_now, Icons.Default.Speed),
    MONITOR(R.string.ops_tab_monitor, Icons.Default.Timeline),
    ROUTER_CHANGES(R.string.ops_tab_router_changes, Icons.Default.History),
    DIAGNOSTICS(R.string.ops_tab_diagnostics, Icons.Default.BugReport)
}

/**
 * مركز العمليات للمراقبة والتشخيص فقط: الآن، المراقبة، تغييرات الراوتر، التشخيص. أدوات التنفيذ في شاشة مستقلة.
 * المؤشرات تنقل إلى مصدرها عبر [OpsLinkViewModel]؛ لا رقم بلا مصدر حقيقي.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationsCenterScreen(
    initialTab: Int = 0,
    routerStatusViewModel: RouterStatusViewModel,
    onBack: () -> Unit,
    onOpenConnectionDiagnostics: () -> Unit,
    /** يفتح أدوات التنفيذ المنفصلة؛ templateId/correlationId يوجهان المستخدم إلى محرر الطرفية المناسب. */
    onOpenExecutionTools: (templateId: String?, correlationId: String?) -> Unit = { _, _ -> },
    summaryViewModel: OpsSummaryViewModel = hiltViewModel(),
    linkVm: OpsLinkViewModel = hiltViewModel()
) {
    val status by routerStatusViewModel.status.collectAsState()
    val ops by summaryViewModel.state.collectAsState()
    // rememberSaveable: التبويب يبقى عند الدوران وعند العودة إلى الشاشة؛ كل تبويب يحمل حالته (بحث/فلاتر) في مرحلته
    var tabIndex by rememberSaveable { mutableIntStateOf(initialTab) }
    var showLogs by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    var menu by remember { androidx.compose.runtime.mutableStateOf(false) }
    // يحفظ بحث وفلاتر كل تبويب عند التنقل بينها
    val tabState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val alertsEnabled by summaryViewModel.alertsEnabled.collectAsState()

    // الرأس ينطوي مع التمرير (ويُسحب) ليأخذ المحتوى المساحة، وتبقى التبويبات ظاهرة
    // الرجوع من أي تبويب يعود أولاً إلى التبويب الذي فُتح به المركز؛ ما داخل التبويب (التفاصيل) له الأسبقية
    androidx.activity.compose.BackHandler(enabled = tabIndex != initialTab) { tabIndex = initialTab }

    val scrollBehavior = androidx.compose.material3.TopAppBarDefaults.enterAlwaysScrollBehavior()
    androidx.compose.runtime.LaunchedEffect(tabIndex) { scrollBehavior.state.heightOffset = 0f }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MgtikTopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.drawer_item_ops_center), maxLines = 1)
                        OpsRouterLine(status, onOpenConnectionDiagnostics)
                    }
                },
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    IconButton(onClick = { showLogs = true }) { Icon(Icons.Default.ReceiptLong, contentDescription = stringResource(R.string.ops_logs_action)) }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.hui_more_actions)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.drawer_item_execution_tools)) }, onClick = { menu = false; onOpenExecutionTools(null, null) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.ops_router_diagnostics)) }, onClick = { menu = false; onOpenConnectionDiagnostics() })
                    }
                }
            )
        }
    ) { padding ->
        if (showLogs) LogsSheet(onDismiss = { showLogs = false })
        // روابط بين الأقسام: الوجهة تبدّل التبويب فقط، ويستهلكها التبويب المعني (Monitor أو Diagnostics)
        val link by linkVm.pending.collectAsState()
        androidx.compose.runtime.LaunchedEffect(link) {
            val l = link ?: return@LaunchedEffect
            // نتيجة Terminal: يفتح التبويب ثم العارض بمعرّف الارتباط (الجلسة أولاً ثم السجل الدائم)
            if (l is ps.mgtik.hotspot.ops.core.OpsLink.TerminalEntry) {
                onOpenExecutionTools(null, l.correlationId)
                linkVm.consume(l)
                return@LaunchedEffect
            }
            tabIndex = when {
                l.targetsDiagnostics() -> OpsTab.DIAGNOSTICS
                l.targetsMonitor() -> OpsTab.MONITOR
                else -> return@LaunchedEffect
            }.ordinal
        }
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (scrollBehavior.state.collapsedFraction < 0.5f) OpsHeader(
                ops,
                onErrors = { linkVm.open(ps.mgtik.hotspot.ops.core.OpsLink.Feed(ps.mgtik.hotspot.ops.core.OpsSeverity.ERROR)) },
                onStalled = { onOpenExecutionTools(null, null) }
            )
            ScrollableTabRow(selectedTabIndex = tabIndex.coerceIn(0, OpsTab.entries.lastIndex), edgePadding = Dimens.SpaceSM) {
                OpsTab.entries.forEachIndexed { i, t ->
                    val badge = when (t) {
                        OpsTab.DIAGNOSTICS -> ops.attentionIssues.size
                        OpsTab.JOBS -> ops.jobs.count { it.needsAttention }
                        else -> 0
                    }
                    LeadingIconTab(selected = tabIndex == i, onClick = { tabIndex = i }, text = {
                        BadgedBox(badge = { if (badge > 0) Badge { Text(badge.toString()) } }) { Text(stringResource(t.titleRes), maxLines = 1) }
                    },
                        icon = { Icon(t.icon, contentDescription = null) })
                }
            }
            val current = OpsTab.entries[tabIndex.coerceIn(0, OpsTab.entries.lastIndex)]
            tabState.SaveableStateProvider(current.name) {
            when (current) {
                OpsTab.NOW -> OverviewTab(
                    status = status, ops = ops, onLink = linkVm::open,
                    onOpenConnectionDiagnostics = onOpenConnectionDiagnostics,
                    onOpenLogs = { showLogs = true },
                    onTemplate = { id -> onOpenExecutionTools(id, null) },
                    onOpenTab = { tabIndex = it.ordinal },
                    alertsEnabled = alertsEnabled, onAlertsChange = summaryViewModel::setAlertsEnabled
                )
                OpsTab.DIAGNOSTICS -> DiagnosticsTab(onRemedy = { a ->
                    when (a) {
                        is ps.mgtik.hotspot.ops.diagnostics.RemedyAction.InsertTemplate -> onOpenExecutionTools(a.templateId, null)
                        ps.mgtik.hotspot.ops.diagnostics.RemedyAction.OpenConnectionDiagnostics -> onOpenConnectionDiagnostics()
                    }
                })
                OpsTab.MONITOR -> MonitorTab()
                OpsTab.ROUTER_CHANGES -> SystemHistoryTab(routerKey = "${status.config.username}@${status.config.host}:${status.config.port}")
            }
            }
        }
    }
}

/** وصف المركز ومؤشرات تظهر فقط حين تستدعي الانتباه. */
@Composable
private fun OpsHeader(ops: OpsSummaryState, onErrors: () -> Unit, onStalled: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceXS)) {
        if (ops.errors24h > 0 || ops.stalled > 0) Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            if (ops.errors24h > 0) AssistChip(onClick = onErrors, label = { Text(stringResource(R.string.ops_header_errors_fmt, ops.errors24h)) })
            if (ops.stalled > 0) AssistChip(onClick = onStalled, label = { Text(stringResource(R.string.ops_header_stalled_fmt, ops.stalled)) })
        }
    }
}

/** سطر حالة الراوتر تحت العنوان: حيّ، ويفتح تشخيص الاتصال. */
@Composable
private fun OpsRouterLine(status: RouterStatus, onClick: () -> Unit) {
    val fmt = androidx.compose.runtime.remember { SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
    val color = when {
        status.state == RouterConnectionState.CONNECTED && !status.offlineMode -> MaterialTheme.colorScheme.primary
        status.state == RouterConnectionState.CONNECTION_FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.tertiary
    }
    val line = buildString {
        append("● ").append(stringResource(routerStateRes(status)))
        if (status.lastCheckedAtMillis > 0) append(" · ").append(fmt.format(Date(status.lastCheckedAtMillis)))
        status.errorCode?.let { append(" · ").append(it) }
    }
    Text(line, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1, modifier = Modifier.clickable(onClick = onClick))
}

/** محتوى بطاقة مؤشر؛ تملأ ارتفاع صفها كي تتساوى البطاقتان. */
@Composable
internal fun OpsTileBody(label: String, value: String, caption: String?, alert: Boolean = false) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxHeight()) {
        Column(Modifier.fillMaxWidth().padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                color = if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (!caption.isNullOrEmpty()) Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

@StringRes
private fun routerStateRes(s: RouterStatus): Int = when {
    s.offlineMode -> R.string.ops_router_offline_mode
    else -> when (s.state) {
        RouterConnectionState.CONNECTED -> R.string.ops_router_connected
        RouterConnectionState.CONNECTING, RouterConnectionState.RECONNECTING, RouterConnectionState.CONFIGURING -> R.string.ops_router_connecting
        RouterConnectionState.CONNECTION_FAILED -> R.string.ops_router_failed
        RouterConnectionState.NOT_CONFIGURED -> R.string.ops_router_not_configured
        RouterConnectionState.DISCONNECTED -> R.string.ops_router_disconnected
    }
}