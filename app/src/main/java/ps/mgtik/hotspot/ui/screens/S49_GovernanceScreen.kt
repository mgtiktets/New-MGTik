package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ps.mgtik.hotspot.domain.governance.config.ChangeType
import ps.mgtik.hotspot.domain.governance.config.Certainty
import ps.mgtik.hotspot.domain.governance.config.Inspection
import ps.mgtik.hotspot.domain.governance.config.Severity
import ps.mgtik.hotspot.domain.governance.config.ItemChange
import ps.mgtik.hotspot.domain.governance.config.SnapshotDiff
import ps.mgtik.hotspot.domain.governance.maintenance.HealthLine
import ps.mgtik.hotspot.domain.routerhealth.Level
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.GovernanceViewModel
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import ps.mgtik.hotspot.domain.governance.config.AttributedEntry
import ps.mgtik.hotspot.domain.governance.config.ChangeSource
import ps.mgtik.hotspot.domain.governance.maintenance.MaintenanceReport
import ps.mgtik.hotspot.domain.governance.maintenance.ReportComparison
import ps.mgtik.hotspot.domain.governance.maintenance.ReportItem
import ps.mgtik.hotspot.domain.governance.maintenance.Reports
import androidx.compose.runtime.saveable.rememberSaveable
import ps.mgtik.hotspot.data.governance.SnapshotEntity
import ps.mgtik.hotspot.ui.viewmodel.GovernanceUiState
import java.text.DateFormat
import ps.mgtik.hotspot.ui.viewmodel.ChangeStep
import ps.mgtik.hotspot.ui.viewmodel.GovernanceChangesViewModel
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun S49_GovernanceScreen(
    onBack: () -> Unit,
    onOpenBackup: () -> Unit,
    viewModel: GovernanceViewModel = hiltViewModel(),
    changes: GovernanceChangesViewModel = hiltViewModel()
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    var pageName by rememberSaveable { mutableStateOf<String?>(null) }
    val page = pageName?.let(GovernancePage::valueOf)
    var deleting by remember { mutableStateOf<String?>(null) }
    var fileError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            fileError = null
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                            ?: error("تعذّر فتح الملف المحدد")
                    }
                }
                result.onSuccess { content -> viewModel.compareRsc(uri.lastPathSegment?.substringAfterLast('/') ?: "router-export.rsc", content) }
                    .onFailure { fileError = it.message ?: "تعذّرت قراءة الملف" }
            }
        }
    }
    val diff = state.diff
    fun back() {
        when {
            page == GovernancePage.CHANGES && changes.ui.value.step != ChangeStep.LIST -> changes.back()
            page == GovernancePage.COMPARE && diff != null -> viewModel.closeDetails()
            page != null -> { viewModel.closeDetails(); pageName = null }
            else -> onBack()
        }
    }
    BackHandler(enabled = page != null) { back() }

    fun open(target: GovernancePage) {
        if (target == GovernancePage.BACKUP) return onOpenBackup()
        pageName = target.name
        when (target) {
            GovernancePage.HISTORY -> viewModel.showHistory()
            GovernancePage.INSPECTION -> state.snapshots.firstOrNull()?.let { viewModel.inspect(it.id) }
            GovernancePage.HEALTH -> viewModel.checkHealth()
            else -> Unit
        }
    }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(page?.title ?: "حوكمة الراوتر") },
            navigationIcon = {
                MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", onClick = { back() })
            }
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            if (page == null) {
                GovernanceHome(governanceStats(state), state.busy, onCard = { open(it) }, onCapture = viewModel::capture)
            } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                when (page) {
                    GovernancePage.SNAPSHOTS -> {
                        ps.mgtik.hotspot.ui.designsystem.MgtikButton("لقطة جديدة", onClick = viewModel::capture, enabled = !state.busy, loading = state.busy)
                        SnapshotList(state, onClick = null) { s ->
                            MgtikIconButton(icon = Icons.Default.Delete, contentDescription = "حذف", onClick = { deleting = s.id }, style = MgtikIconButtonStyle.Danger)
                        }
                    }
                    GovernancePage.COMPARE -> if (diff != null) DiffList(diff, state.comparisonNotice) else {
                        ps.mgtik.hotspot.ui.designsystem.MgtikButton("رفع ملف RSC ومقارنته بالحالة الحالية", onClick = { importLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) }, enabled = !state.busy, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Secondary)
                        fileError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Text("يدعم تصدير RouterOS النصي .rsc. ملفات .backup الثنائية غير مدعومة للمقارنة.", style = MaterialTheme.typography.bodySmall)
                        ps.mgtik.hotspot.ui.designsystem.MgtikButton("قارن المحددتين", onClick = viewModel::compare, enabled = !state.busy && state.selected.size == 2)
                        SnapshotList(state, onClick = viewModel::toggle) { s ->
                            Checkbox(checked = s.id in state.selected, onCheckedChange = { viewModel.toggle(s.id) })
                        }
                    }
                    GovernancePage.HISTORY -> {
                        PageAction("تحديث", state.busy, viewModel::showHistory)
                        state.history?.let { HistoryList(it) }
                    }
                    GovernancePage.INSPECTION -> {
                        val latest = state.snapshots.firstOrNull()
                        if (latest == null) Text("التقط لقطة أولاً.")
                        else {
                            Text("أحدث لقطة: " + DateFormat.getDateTimeInstance().format(Date(latest.takenAtMs)), style = MaterialTheme.typography.bodySmall)
                            PageAction("إعادة الفحص", state.busy) { viewModel.inspect(latest.id) }
                        }
                        state.inspection?.let { FindingList(it) }
                    }
                    GovernancePage.HEALTH -> {
                        PageAction("إعادة القراءة", state.busy, viewModel::checkHealth)
                        state.health?.let { HealthList(it) }
                    }
                    GovernancePage.REPORT -> {
                        PageAction("إنشاء تقرير جديد", state.busy || state.snapshots.isEmpty(), viewModel::maintenanceReport)
                        val shown = state.report ?: state.lastReport
                        if (shown == null) Text("لا يوجد تقرير محفوظ. التقط لقطة ثم أنشئ تقريراً.")
                        else ReportView(shown, state.comparison, saved = state.report == null)
                    }
                    GovernancePage.CHANGES -> GovernanceChanges(changes)
                    GovernancePage.SCHEDULE -> GovernanceSchedule()
                    GovernancePage.BACKUP -> Unit
                }
            }
        }
    }

    deleting?.let { id ->
        ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("حذف اللقطة؟") },
            text = { Text("لا يمكن التراجع عن الحذف.") },
            confirmButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton("حذف", onClick = { viewModel.delete(id); deleting = null }, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Danger) },
            dismissButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton("إلغاء", onClick = { deleting = null }, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text) }
        )
    }
}

private fun governanceStats(state: GovernanceUiState): Map<GovernancePage, String> {
    val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    val latest = state.snapshots.firstOrNull()
    return buildMap {
        put(GovernancePage.SNAPSHOTS, "${state.snapshots.size} لقطة")
        put(GovernancePage.COMPARE, if (state.snapshots.size < 2) "تلزم لقطتان" else "جاهزة")
        latest?.let {
            val partial = if (it.completeness == "COMPLETE") "" else " (جزئية)"
            put(GovernancePage.INSPECTION, "آخر لقطة ${format.format(Date(it.takenAtMs))}$partial")
        }
        put(GovernancePage.REPORT, state.lastReport?.let { "${it.items.size} ملاحظة · ${format.format(Date(it.takenAtMs))}" } ?: "لا تقرير بعد")
        put(GovernancePage.CHANGES, "تحليل فقط، دون تنفيذ")
    }
}

@Composable
private fun PageAction(label: String, disabled: Boolean, onClick: () -> Unit) {
    ps.mgtik.hotspot.ui.designsystem.MgtikButton(label, onClick = onClick, enabled = !disabled, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Secondary)
}

@Composable
private fun SnapshotList(state: GovernanceUiState, onClick: ((String) -> Unit)?, trailing: @Composable (SnapshotEntity) -> Unit) {
    if (state.snapshots.isEmpty() && !state.busy) Text("لا توجد لقطات بعد. التقط أول لقطة.")
    LazyColumn(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.snapshots, key = { it.id }) { s ->
            ps.mgtik.hotspot.ui.designsystem.MgtikCard(
                onClick = if (onClick != null) ({ onClick.invoke(s.id) }) else null
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(DateFormat.getDateTimeInstance().format(Date(s.takenAtMs)))
                        Text(
                            (if (s.completeness == "COMPLETE") "مكتملة" else "جزئية") + " · RouterOS ${s.rosVersion} · ${s.routerId}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    trailing(s)
                }
            }
        }
    }
}

@Composable
private fun DiffList(diff: SnapshotDiff, notice: String?) {
    val changes = diff.sections.flatMap { it.changes }
    val incomplete = diff.sections.filter { it.incompleteReason != null }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(Modifier.padding(vertical = 8.dp)) {
                notice?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
                if (!diff.sameRouter) Text("اللقطتان من راوترين مختلفين: الاختلاف ليس خطأ بالضرورة.")
                if (diff.crossMajorVersion) Text("إصدارا نظام مايكروتك مختلفان: الثقة أقل.")
                Text("${changes.size} تغييراً")
                if (incomplete.isNotEmpty()) Text("تعذرت مقارنة: " + incomplete.joinToString { it.section.path }, color = MaterialTheme.colorScheme.error)
            }
        }
        items(changes) { change -> ChangeCard(change) }
    }
}

@Composable
private fun ChangeCard(change: ItemChange) {
    val label = when (change.type) {
        ChangeType.ADDED -> "مضاف"
        ChangeType.REMOVED -> "محذوف"
        ChangeType.MODIFIED -> "معدّل"
        ChangeType.UNKNOWN -> "غير مؤكد"
    }
    val ltr = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
    ps.mgtik.hotspot.ui.designsystem.MgtikCard {
        Column {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text("${change.section.path}  ${change.key}", style = ltr)
            change.fields.forEach { Text("${it.field}: ${shown(it.before)} → ${shown(it.after)}", style = ltr) }
            if (change.fields.isEmpty()) {
                (change.after ?: change.before)?.original?.forEach { (k, v) -> Text("$k=${shown(v)}", style = ltr) }
            }
        }
    }
}

@Composable
private fun HistoryList(entries: List<AttributedEntry>) {
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("${entries.size} تغييراً. «مصدر غير معروف» لا يعني أنه من خارج MGTik.", modifier = Modifier.padding(vertical = 8.dp)) }
        items(entries) { attributed ->
            val entry = attributed.entry
            val source = when (attributed.source) {
                ChangeSource.MGTIK_ITEM -> "نفّذه MGTik (كتابة مطابقة للعنصر)"
                ChangeSource.MGTIK_SECTION -> "مرجّح من MGTik (كتابة في القسم نفسه)"
                ChangeSource.UNKNOWN -> "مصدر غير معروف"
            }
            Column {
                Text(source, style = MaterialTheme.typography.labelLarge)
                Text("بين ${format.format(Date(entry.afterMs))} و${format.format(Date(entry.detectedMs))}", style = MaterialTheme.typography.labelMedium)
                ChangeCard(entry.change)
            }
        }
    }
}

@Composable
private fun ReportView(report: MaintenanceReport, comparison: ReportComparison?, saved: Boolean) {
    val context = LocalContext.current
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text("${report.items.size} ملاحظة")
                report.snapshotAtMs?.let { Text("فحص التكوين من لقطة ${format.format(Date(it))}", style = MaterialTheme.typography.bodySmall) }
                if (report.notEvaluated.isNotEmpty()) Text("لم يُقيَّم: ${report.notEvaluated.joinToString()}", color = MaterialTheme.colorScheme.error)
                Text("تاريخ التقرير ${format.format(Date(report.takenAtMs))}", style = MaterialTheme.typography.bodySmall)
                if (saved) Text("آخر تقرير محفوظ. أنشئ تقريراً جديداً لمقارنته به.")
                else if (comparison == null) Text("أول تقرير محفوظ لهذا الراوتر.")
                else Text("منذ التقرير السابق: ${comparison.appeared.size} جديدة، ${comparison.resolved.size} محلولة")
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Reports.asText(report))
                    context.startActivity(Intent.createChooser(send, "مشاركة التقرير"))
                }) { Text("مشاركة") }
            }
        }
        items(report.items) { ReportCard(it, if (comparison != null && it in comparison.appeared) "جديدة" else null) }
        items(comparison?.resolved.orEmpty()) { ReportCard(it, "محلولة") }
    }
}

@Composable
private fun ReportCard(item: ReportItem, badge: String?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            badge?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
            Text(item.title, style = MaterialTheme.typography.titleSmall)
            Text(item.detail, style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr))
        }
    }
}

@Composable
private fun HealthList(lines: List<HealthLine>) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(lines) { line ->
            val level = when (line.level) { Level.CRIT -> "حرج"; Level.WARN -> "تحذير"; Level.OK -> "سليم"; Level.NEUTRAL -> "" }
            ps.mgtik.hotspot.ui.designsystem.MgtikCard {
                Column {
                    Text(line.title, style = MaterialTheme.typography.titleSmall)
                    Text(line.value)
                    if (level.isNotEmpty()) Text(level, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun FindingList(report: Inspection) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text("${report.findings.size} ملاحظة. خلو القائمة لا يعني أن الشبكة سليمة.")
                if (report.skipped.isNotEmpty()) Text("لم تُقيَّم لنقص البيانات: ${report.skipped.joinToString()}", color = MaterialTheme.colorScheme.error)
            }
        }
        items(report.findings) { f ->
            val severity = when (f.severity) { Severity.HIGH -> "عالية"; Severity.MEDIUM -> "متوسطة"; Severity.LOW -> "منخفضة" }
            val certainty = if (f.certainty == Certainty.CONFIRMED) "مؤكدة" else "للمراجعة"
            val ltr = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
            ps.mgtik.hotspot.ui.designsystem.MgtikCard {
                Column {
                    Text("$severity · $certainty", style = MaterialTheme.typography.labelMedium)
                    Text(f.title, style = MaterialTheme.typography.titleSmall)
                    Text("${f.section.path}  ${f.key}", style = ltr)
                    Text(f.evidence, style = ltr)
                }
            }
        }
    }
}

private fun shown(value: String?) = when {
    value == null -> "-"
    value.startsWith("secret:") -> "••••"
    else -> value
}
