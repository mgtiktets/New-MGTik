package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Storage
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.cleanup.CleanupPreset
import ps.mgtik.hotspot.domain.cleanup.CleanupPresets
import ps.mgtik.hotspot.domain.cleanup.CleanupScope
import ps.mgtik.hotspot.domain.cleanup.PresetId
import ps.mgtik.hotspot.domain.cleanup.CleanupSuggestion
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.CleanupTemplate
import ps.mgtik.hotspot.domain.cleanup.FilterLogic
import ps.mgtik.hotspot.domain.cleanup.PresetRisk
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.rememberIsOnline
import ps.mgtik.hotspot.ui.theme.Dimens
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.ui.viewmodel.CleanupPhase
import ps.mgtik.hotspot.ui.viewmodel.CleanupScanState
import ps.mgtik.hotspot.ui.viewmodel.CleanupStep
import ps.mgtik.hotspot.ui.viewmodel.CleanupUiState
import ps.mgtik.hotspot.ui.viewmodel.CleanupViewModel
import ps.mgtik.hotspot.ui.viewmodel.CleanupViewModelBase
import ps.mgtik.hotspot.ui.viewmodel.RouterCleanupScheduleViewModel
import ps.mgtik.hotspot.ui.viewmodel.RouterCleanupViewModel
import ps.mgtik.hotspot.ui.viewmodel.UmCleanupScheduleViewModel

/**
 * S37 - مركز التنظيف: لوحة بطاقات، ولكل وظيفة شاشة مستقلة ([CleanupPage]).
 * شاشات التنظيف لكل منها ViewModel خاص مقيد بنوع واحد، فلا تختلط معايير أو معاينة أو نتيجة وظيفة بأخرى،
 * ويبقى سياقها محفوظاً عند الرجوع إلى الرئيسية. التنظيف اليدوي: البداية ← المعايير ← المعاينة ← التأكيد، والحذف في الأخيرة فقط.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S37_UserManCleanupScreen(onBack: () -> Unit, onOpenFiles: () -> Unit = {}) {
    // فتح من مركز المهام: شاشة الجدولة على القسم المقصود؛ وإلا تبدأ الشاشة بالرئيسية
    val hint = remember { ps.mgtik.hotspot.ui.navigation.TaskTabHint.consumeCleanup() }
    var pageName by rememberSaveable { mutableStateOf(if (hint == null) null else CleanupPage.SCHEDULES.name) }
    var schedulesRouter by rememberSaveable { mutableStateOf(hint == true) }
    val page = pageName?.let { CleanupPage.valueOf(it) }
    val states = rememberSaveableStateHolder()

    val usersVm = hiltViewModel<CleanupViewModel>(key = "cleanup_um_users")
    val sessionsVm = hiltViewModel<CleanupViewModel>(key = "cleanup_um_sessions")
    val duplicatesVm = hiltViewModel<CleanupViewModel>(key = "cleanup_um_duplicates")
    val hotspotVm = hiltViewModel<RouterCleanupViewModel>(key = "cleanup_hs_users")
    val logsVm = hiltViewModel<RouterCleanupViewModel>(key = "cleanup_router_logs")
    fun vmOf(p: CleanupPage): CleanupViewModelBase? = when (p) {
        CleanupPage.UM_USERS -> usersVm
        CleanupPage.UM_SESSIONS -> sessionsVm
        CleanupPage.DUPLICATES -> duplicatesVm
        CleanupPage.HOTSPOT_USERS -> hotspotVm
        CleanupPage.ROUTER_LOGS -> logsVm
        else -> null
    }
    remember(usersVm, sessionsVm, duplicatesVm, hotspotVm, logsVm) {
        CleanupPage.entries.forEach { p -> p.target?.let { vmOf(p)?.bind(it) } }
        true
    }

    val isOnline by rememberIsOnline()
    val usersState by usersVm.ui.collectAsState()
    val sessionsState by sessionsVm.ui.collectAsState()
    val hotspotState by hotspotVm.ui.collectAsState()
    val logsState by logsVm.ui.collectAsState()
    val duplicatesState by duplicatesVm.ui.collectAsState()
    // شاشتا الجلسات والمكررة تقرآن البيانات نفسها: الحذف من إحداهما يُبطل عدّاد الأخرى
    LaunchedEffect(sessionsState.phase) { if (sessionsState.phase == CleanupPhase.DONE) duplicatesVm.invalidateScan() }
    LaunchedEffect(duplicatesState.phase) { if (duplicatesState.phase == CleanupPhase.DONE) sessionsVm.invalidateScan() }

    fun open(p: CleanupPage) { if (p == CleanupPage.FILES) onOpenFiles() else pageName = p.name }
    // الرجوع: من خطوة متقدمة إلى التي قبلها، ثم إلى الرئيسية، ثم خارج المركز
    fun goBack() {
        val current = page ?: return onBack()
        val vm = vmOf(current)
        val s = vm?.ui?.value
        if (vm != null && s != null && s.step != CleanupStep.TYPE && s.phase != CleanupPhase.LOADING && s.phase != CleanupPhase.RUNNING) {
            vm.goTo(if (s.phase == CleanupPhase.DONE || s.step == CleanupStep.CRITERIA) CleanupStep.TYPE else CleanupStep.entries[s.step.ordinal - 1])
        } else pageName = null
    }
    BackHandler(enabled = page != null) { goBack() }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(page?.title ?: R.string.cl_title)) },
            navigationIcon = {
                MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), onClick = { goBack() })
            }
        )
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            states.SaveableStateProvider(pageName ?: "home") {
                val vm = page?.let { vmOf(it) }
                when {
                    page == null -> CleanupHome(
                        scans = mapOf(
                            CleanupPage.UM_USERS to usersState.scan,
                            CleanupPage.UM_SESSIONS to sessionsState.scan,
                            CleanupPage.DUPLICATES to sessionsState.scan,
                            CleanupPage.HOTSPOT_USERS to hotspotState.scan,
                            CleanupPage.ROUTER_LOGS to logsState.scan
                        ),
                        scanEnabled = isOnline,
                        // قراءات متتابعة لا متزامنة حفاظاً على موارد الراوتر
                        onScanAll = { usersVm.scan { sessionsVm.scan { hotspotVm.scan { logsVm.scan() } } } },
                        onOpen = { open(it) }
                    )
                    vm != null -> CleanupWorkspace(page, vm)
                    page == CleanupPage.SCHEDULES -> Column(Modifier.fillMaxSize()) {
                        ScopeChips(schedulesRouter) { schedulesRouter = it }
                        if (schedulesRouter) CleanupSchedulesSection(CleanupScope.ROUTER, hiltViewModel<RouterCleanupScheduleViewModel>(key = "cleanup_router_sched"), Modifier.weight(1f))
                        else CleanupSchedulesSection(CleanupScope.UM, hiltViewModel<UmCleanupScheduleViewModel>(key = "cleanup_um_sched"), Modifier.weight(1f))
                    }
                    page == CleanupPage.HISTORY -> CleanupHistoryPage(usersVm)
                    else -> CleanupInfoPage(
                        page,
                        onOpenRouterLogs = if (page == CleanupPage.HOTSPOT_SESSIONS) null else ({ open(CleanupPage.ROUTER_LOGS) })
                    )
                }
            }
        }
    }
}

@Composable
private fun ScopeChips(router: Boolean, onSelect: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        FilterChip(selected = !router, onClick = { onSelect(false) }, label = { Text(stringResource(R.string.cl_tab_um)) }, leadingIcon = { Icon(Icons.Default.Storage, null) })
        FilterChip(selected = router, onClick = { onSelect(true) }, label = { Text(stringResource(R.string.cl_tab_router)) }, leadingIcon = { Icon(Icons.Default.Router, null) })
    }
}

/** شرح سبب عدم توفر الحذف، مع الباب العملي البديل إن وُجد. */
@Composable
private fun CleanupInfoPage(page: CleanupPage, onOpenRouterLogs: (() -> Unit)?) {
    StepFrame {
        item(key = "info") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Text(stringResource(R.string.clh_badge_info), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    page.impact?.let { Text(stringResource(it)) }
                    if (onOpenRouterLogs != null) OutlinedButton(onClick = onOpenRouterLogs) { Text(stringResource(R.string.clh_open_router_logs)) }
                }
            }
        }
    }
}

@Composable
private fun CleanupWorkspace(page: CleanupPage, viewModel: CleanupViewModelBase) {
    val s by viewModel.ui.collectAsState()
    val isOnline by rememberIsOnline()

    // الفحص قراءة فقط: يجري عند عرض البداية متصلاً، ويُعاد بعد أي حذف
    LaunchedEffect(isOnline, s.step, page) {
        if (isOnline && s.step == CleanupStep.TYPE) viewModel.scanIfNeeded()
    }

    Column(Modifier.fillMaxSize()) {
        if (!isOnline) Box(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding)) { MgtikOfflineBanner() }
        CleanupStepper(s, viewModel)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            when (s.step) {
                CleanupStep.TYPE -> StartStep(page, s, viewModel)
                CleanupStep.CRITERIA -> CriteriaStep(s, viewModel)
                CleanupStep.REVIEW -> ReviewStep(s, viewModel)
                CleanupStep.CONFIRM -> ConfirmStep(s, viewModel)
            }
        }
    }
}

internal fun targetRes(t: CleanupTarget): Int = when (t) {
    CleanupTarget.USERS -> R.string.umc_target_users
    CleanupTarget.SESSIONS -> R.string.umc_target_sessions
    CleanupTarget.LOGS -> R.string.umc_target_logs
    CleanupTarget.HOTSPOT_USERS -> R.string.cl_target_hs_users
    CleanupTarget.ROUTER_LOGS -> R.string.cl_target_router_logs
}

// ───────────── مؤشر الخطوات وإطارها ─────────────

@Composable
private fun CleanupStepper(s: CleanupUiState, vm: CleanupViewModelBase) {
    val steps = listOf(
        CleanupStep.TYPE to R.string.hub_step_start,
        CleanupStep.CRITERIA to R.string.clw_step_criteria,
        CleanupStep.REVIEW to R.string.clw_step_review,
        CleanupStep.CONFIRM to R.string.clw_step_confirm
    )
    val busy = s.phase == CleanupPhase.LOADING || s.phase == CleanupPhase.RUNNING
    Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM)) {
        steps.forEachIndexed { index, (step, label) ->
            val current = step == s.step
            val done = step.ordinal < s.step.ordinal
            val reachable = !busy && when (step) {
                CleanupStep.TYPE, CleanupStep.CRITERIA -> true
                CleanupStep.REVIEW -> s.phase == CleanupPhase.PREVIEWED
                CleanupStep.CONFIRM -> s.canOpenConfirm
            }
            Column(
                Modifier.weight(1f).clickable(enabled = reachable && !current) { vm.goTo(step) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)
            ) {
                val filled = current || done
                Box(
                    Modifier.size(28.dp).background(if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (done) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimary)
                    else Text("${index + 1}", style = MaterialTheme.typography.labelMedium, color = if (filled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    stringResource(label), style = MaterialTheme.typography.labelSmall,
                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}

/** إطار موحد للخطوة: محتوى قابل للتمرير + شريط إجراءات سفلي اختياري. */
@Composable
internal fun StepFrame(bottom: (@Composable () -> Unit)? = null, content: LazyListScope.() -> Unit) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD),
            content = content
        )
        if (bottom != null) Surface(tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) { bottom() }
        }
    }
}

// ───────────── الخطوة 1: بطاقة المصدر والعدد ثم الإجراءات المتاحة ─────────────

@Composable
private fun StartStep(page: CleanupPage, s: CleanupUiState, vm: CleanupViewModelBase) {
    var toDelete by remember { mutableStateOf<CleanupTemplate?>(null) }
    val target = page.target ?: return
    val scan = s.scan
    val result = scan.result
    val dupId = page.preset
    StepFrame {
        item(key = "source") {
            SourceCard(
                page = page,
                count = if (dupId != null) result?.presetCounts?.get(dupId) else result?.totals?.get(target),
                scan = scan,
                onRefresh = { vm.scan() }
            )
        }
        if (dupId != null) item(key = "duplicates") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Text(stringResource(cleanupPresetDescRes(dupId)))
                    Button(onClick = { vm.applyPreset(dupId, true) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clw_preview_results)) }
                    OutlinedButton(onClick = { vm.applyPreset(dupId, false) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clw_customize)) }
                }
            }
        } else {
            val suggestions = result?.suggestions?.filter { it.preset.target == target }.orEmpty()
            if (suggestions.isNotEmpty()) {
                item(key = "suggest_header") {
                    Text(stringResource(R.string.clw_suggest_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                items(suggestions, key = { "sg_" + it.preset.id.name }) { SuggestionCard(it, vm) }
            } else if (result != null) item(key = "scan_none") {
                Text(stringResource(R.string.clw_suggest_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item(key = "actions") {
                TargetCard(
                    target = target,
                    presets = CleanupPresets.forTarget(target),
                    counts = result?.presetCounts.orEmpty(),
                    saved = s.savedTemplates.filter { it.target == target },
                    vm = vm,
                    onDelete = { toDelete = it }
                )
            }
        }
        if (target == CleanupTarget.ROUTER_LOGS) item(key = "disk") { DiskLoggingCard(vm) }
    }
    val pending = toDelete
    if (pending != null) {
        MgtikAlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.clw_template_delete_title)) },
            text = { Text(stringResource(R.string.clw_template_delete_msg, pending.name)) },
            confirmButton = { TextButton(onClick = { vm.deleteTemplate(pending); toDelete = null }) { Text(stringResource(R.string.clw_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.clw_cancel)) } }
        )
    }
}

/** مصدر البيانات والجهة المتأثرة وعدد السجلات المقروءة فعلاً. */
@Composable
private fun SourceCard(page: CleanupPage, count: Int?, scan: CleanupScanState, onRefresh: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    count?.let { stringResource(if (page.preset != null) R.string.hub_count_dup else R.string.clw_total_items, it) }
                        ?: stringResource(if (scan.loading) R.string.clw_suggest_scanning else R.string.hub_not_read),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                )
                MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = stringResource(R.string.clw_suggest_refresh), onClick = onRefresh, enabled = !scan.loading)
            }
            if (scan.loading) MgtikLinearProgress(Modifier.fillMaxWidth())
            scan.errorRes?.let {
                Text(stringResource(R.string.clw_suggest_failed), color = MaterialTheme.colorScheme.error)
                Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            page.source?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
            page.impact?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
            Text(stringResource(if (page.target?.scope == CleanupScope.UM) R.string.umc_v6_note else R.string.cl_router_note), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** قاعدة حفظ الأحداث الحرجة على قرص الراوتر: كتابة إعداد على الراوتر، فلا تُنفَّذ إلا بعد تأكيد. */
@Composable
private fun DiskLoggingCard(vm: CleanupViewModelBase) {
    var confirm by remember { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            OutlinedButton(onClick = { confirm = true }, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.umc_disk)) }
            if (running) MgtikLinearProgress(Modifier.fillMaxWidth())
            result?.let {
                Text(stringResource(if (it) R.string.umc_disk_done else R.string.umc_disk_failed), color = if (it) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirm) MgtikAlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.umc_disk)) },
        text = { Text(stringResource(R.string.umc_disk_confirm)) },
        confirmButton = {
            TextButton(onClick = {
                confirm = false; running = true; result = null
                scope.launch { result = vm.enableDiskLogging(); running = false }
            }) { Text(stringResource(R.string.umc_disk_apply)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.clw_cancel)) } }
    )
}

@Composable
private fun RiskBadge(risk: PresetRisk) {
    val label = when (risk) {
        PresetRisk.LOW -> R.string.clw_risk_low
        PresetRisk.MEDIUM -> R.string.clw_risk_medium
        PresetRisk.HIGH -> R.string.clw_risk_high
    }
    val color = when (risk) {
        PresetRisk.LOW -> MaterialTheme.colorScheme.tertiary
        PresetRisk.MEDIUM -> MaterialTheme.colorScheme.secondary
        PresetRisk.HIGH -> MaterialTheme.colorScheme.error
    }
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold)
}

@Composable
private fun SuggestionCard(sg: CleanupSuggestion, vm: CleanupViewModelBase) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(stringResource(cleanupPresetNameRes(sg.preset.id)), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                RiskBadge(sg.preset.risk)
            }
            Text(stringResource(cleanupPresetDescRes(sg.preset.id)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.clw_count_share, sg.count, sg.percent), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Button(onClick = { vm.applyPreset(sg.preset.id, true) }) { Text(stringResource(R.string.clw_review_action)) }
                OutlinedButton(onClick = { vm.applyPreset(sg.preset.id, false) }) { Text(stringResource(R.string.clw_customize)) }
            }
        }
    }
}

@Composable
private fun TargetCard(
    target: CleanupTarget,
    presets: List<CleanupPreset>,
    counts: Map<ps.mgtik.hotspot.domain.cleanup.PresetId, Int>,
    saved: List<CleanupTemplate>,
    vm: CleanupViewModelBase,
    onDelete: (CleanupTemplate) -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.clw_presets_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            presets.forEach { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.applyPreset(p.id, false) }.padding(vertical = Dimens.SpaceXS),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(cleanupPresetNameRes(p.id)), fontWeight = FontWeight.Medium)
                        Text(stringResource(cleanupPresetDescRes(p.id)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    counts[p.id]?.let { Text(it.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                }
            }
            if (saved.isNotEmpty()) {
                Text(stringResource(R.string.clw_my_templates), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                saved.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { vm.applyTemplate(t, false) }, modifier = Modifier.weight(1f)) { Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        TextButton(onClick = { vm.applyTemplate(t, true) }) { Text(stringResource(R.string.clw_template_preview)) }
                        MgtikIconButton(icon = Icons.Default.Delete, contentDescription = stringResource(R.string.umc_template_delete), onClick = { onDelete(t) }, style = MgtikIconButtonStyle.Danger)
                    }
                }
            }
            OutlinedButton(onClick = { vm.startCustom(target) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clw_custom_filter)) }
        }
    }
}

// ───────────── الخطوة 2: المعايير ─────────────

@Composable
private fun CriteriaStep(s: CleanupUiState, vm: CleanupViewModelBase) {
    var showSave by remember { mutableStateOf(false) }
    StepFrame(bottom = {
        s.errorRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Text(stringResource(R.string.clw_preview_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            OutlinedButton(onClick = { vm.goTo(CleanupStep.TYPE) }) { Text(stringResource(R.string.clw_back)) }
            Button(onClick = { vm.proceedFromCriteria() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.clw_preview_results)) }
        }
    }) {
        item(key = "criteria_header") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Text(stringResource(R.string.clw_criteria_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.clw_criteria_type, stringResource(targetRes(s.target))))
                    s.presetId?.let { Text(stringResource(R.string.clw_criteria_from_preset, stringResource(cleanupPresetNameRes(it))), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    s.loadedTemplateName?.let { Text(stringResource(R.string.clw_criteria_from_template, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    TextButton(onClick = { vm.goTo(CleanupStep.TYPE) }) { Text(stringResource(R.string.hub_back_start)) }
                }
            }
        }
        if (s.clearsWholeBuffer) {
            item(key = "logs_note") {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Text(stringResource(R.string.cl_logs_whole_note), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.clw_logs_hint), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item(key = "filter") { FilterCard(s, vm) }
        if (!s.clearsWholeBuffer) item(key = "protect") { ProtectionCard(s, vm) }
        item(key = "save_template") {
            OutlinedButton(onClick = { showSave = true }, enabled = s.drafts.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.clw_save_template)) }
        }
    }
    if (showSave) SaveTemplateDialog(vm, s.loadedTemplateName.orEmpty()) { showSave = false }
}

/** حوار حفظ المعايير الحالية كقالب (يُستعمل من المعايير ومن المعاينة). الاسم المطابق يستبدل القالب القديم وتُنبَّه الواجهة لذلك. */
@Composable
internal fun SaveTemplateDialog(vm: CleanupViewModelBase, initialName: String, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    val exists = vm.templateNameExists(name)
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.clw_save_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                ps.mgtik.hotspot.ui.designsystem.MgtikTextField(value = name, onValueChange = { name = it.take(40) }, label = stringResource(R.string.clw_template_name))
                if (exists) Text(stringResource(R.string.clw_template_overwrite), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton(text = stringResource(R.string.clw_save), onClick = { vm.saveTemplate(name); onDismiss() }, enabled = name.isNotBlank()) },
        dismissButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton(text = stringResource(R.string.clw_cancel), onClick = onDismiss, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text) }
    )
}

@Composable
private fun FilterCard(s: CleanupUiState, vm: CleanupViewModelBase) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.umc_section_filter), fontWeight = FontWeight.Bold)
            if (s.drafts.isEmpty()) Text(stringResource(R.string.umc_no_conditions), style = MaterialTheme.typography.bodySmall)
            val actions = remember(vm) { ConditionActions(vm::setField, vm::setOp, vm::setText, vm::setDataUnit, vm::setSpanUnit, vm::removeCondition) }
            ConditionSections(s.drafts, s.invalidDrafts, s.target, actions, busy = false) { vm.addCondition(it) }
            s.issues.forEach { Text(stringResource(cleanupIssueRes(it.code)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun ProtectionCard(s: CleanupUiState, vm: CleanupViewModelBase) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.umc_section_protect), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.umc_protect_note), style = MaterialTheme.typography.bodySmall)
            ps.mgtik.hotspot.ui.designsystem.MgtikTextField(value = s.protectedUsernames, onValueChange = vm::setProtectedUsernames, label = stringResource(R.string.umc_protect_usernames), singleLine = false, minLines = 2)
            if (s.target == CleanupTarget.USERS || s.target == CleanupTarget.HOTSPOT_USERS) {
                ps.mgtik.hotspot.ui.designsystem.MgtikTextField(value = s.protectedProfiles, onValueChange = vm::setProtectedProfiles, label = stringResource(R.string.umc_protect_profiles), singleLine = false, minLines = 2)
            }
        }
    }
}
