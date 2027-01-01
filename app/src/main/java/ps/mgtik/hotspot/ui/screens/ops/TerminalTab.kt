package ps.mgtik.hotspot.ui.screens.ops

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.filled.CopyAll
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.terminal.CopyMode
import ps.mgtik.hotspot.ops.terminal.CommandTemplate
import ps.mgtik.hotspot.ops.terminal.CommandTemplates
import ps.mgtik.hotspot.ops.terminal.EntryPhase
import ps.mgtik.hotspot.ops.terminal.BuiltInRunbooks
import ps.mgtik.hotspot.ops.terminal.OutputText
import ps.mgtik.hotspot.ops.terminal.RunbookVars
import ps.mgtik.hotspot.ops.terminal.ResultView
import ps.mgtik.hotspot.ops.terminal.InputAnalysis
import ps.mgtik.hotspot.ops.terminal.Snippet
import ps.mgtik.hotspot.ops.terminal.ParseError
import ps.mgtik.hotspot.ops.terminal.SafetyLevel
import ps.mgtik.hotspot.ops.terminal.SafetyReason
import ps.mgtik.hotspot.ops.terminal.TemplateCategory
import ps.mgtik.hotspot.ops.terminal.TerminalEntry
import ps.mgtik.hotspot.ops.terminal.TerminalStatus
import ps.mgtik.hotspot.ops.terminal.TerminalViewModel
import ps.mgtik.hotspot.ops.terminal.entryTranscript
import ps.mgtik.hotspot.ops.terminal.formatRowsAsText
import ps.mgtik.hotspot.ops.terminal.sessionTranscript
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** حد عرض الصفوف المنظمة في البطاقة؛ النص الخام والنسخ يحملان النتيجة كاملة. */
private const val MAX_FAILURES_SHOWN = 8
private const val MAX_STRUCTURED_ROWS = 200
private const val PREVIEW_LINES = 30

/** ألوان الطرفية ثابتة (داكنة) في الوضعين الفاتح والداكن، كطرفية حقيقية. */
private object Term {
    val bg = Color(0xFF0D1117)
    val bar = Color(0xFF161B22)
    val text = Color(0xFFD6DEE7)
    val dim = Color(0xFF8B949E)
    val prompt = Color(0xFF56D364)
    val path = Color(0xFF79C0FF)
    val key = Color(0xFFE3B341)
    val keyword = Color(0xFFD2A8FF)
    val error = Color(0xFFFF7B72)
}

@Composable
internal fun TerminalTab(
    onOpenRouterLogs: (Long) -> Unit = {},
    prompt: String = "[mgtik] >",
    viewModel: TerminalViewModel = hiltViewModel(),
    schedulesVm: ps.mgtik.hotspot.ops.terminal.TerminalSchedulesViewModel = hiltViewModel()
) {
    val ui by viewModel.ui.collectAsState()
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val arabic = LocalConfiguration.current.locales[0].language == "ar"
    var showTemplates by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    val historyUi by viewModel.history.collectAsState()
    val viewer by viewModel.viewer.collectAsState()
    val copy = rememberCopier()
    var showHistory by remember { mutableStateOf(false) }
    var showBatch by remember { mutableStateOf(false) }
    var runbook by remember { mutableStateOf<Pair<String, String>?>(null) }
    val snippets by viewModel.snippets.collectAsState(initial = emptyList())
    var pendingTemplate by remember { mutableStateOf<CommandTemplate?>(null) }
    // تحليل حي لكل سطر في المحرر (يشمل اللصق المتعدد) وقوالب مقترحة من آخر سطر
    val analysis = remember(ui.input) { if (ui.input.isBlank()) InputAnalysis.EMPTY else InputAnalysis.of(ui.input) }
    val suggestions = remember(ui.input) { CommandTemplates.suggest(ui.input) }
    // موضع استدعاء الأوامر السابقة (كسهمَي الأعلى والأسفل في الطرفية)
    var recallIndex by remember(ui.entries.size) { mutableStateOf(ui.entries.size) }
    fun recallAt(i: Int) {
        if (ui.entries.isEmpty()) return
        recallIndex = i.coerceIn(0, ui.entries.size)
        if (recallIndex == ui.entries.size) viewModel.setInput("") else viewModel.recall(ui.entries[recallIndex].id)
    }
    LaunchedEffect(ui.entries.size, ui.entries.lastOrNull()?.phase) { if (ui.entries.isNotEmpty()) listState.animateScrollToItem(ui.entries.lastIndex) }

    Column(Modifier.fillMaxSize().background(Term.bg)) {
        // الطرفية تُقرأ من اليسار لليمين حتى في الواجهة العربية
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (ui.entries.isEmpty()) item {
                    Text(stringResource(R.string.ops_term_empty), style = MaterialTheme.typography.bodySmall, color = Term.dim)
                }
                items(ui.entries, key = { it.id }) { e -> EntryBlock(e, prompt, onEdit = { viewModel.recall(e.id) }, onOpenMonitor = e.correlationId?.takeIf { e.phase != EntryPhase.RUNNING && e.phase != EntryPhase.SKIPPED }?.let { c -> { viewModel.openInMonitor(c) } },
                    onRetryFailed = if (e.outcome?.failures?.isNotEmpty() == true && !ui.running) ({ viewModel.retryFailed(e.id) }) else null,
                    onOpenViewer = { viewModel.openEntryResult(e.id) }, onCopy = copy) }
            }
        }
        Surface(color = Term.bar, contentColor = Term.text) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (suggestions.isNotEmpty() && !ui.running) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        suggestions.forEach { t ->
                            AssistChip(
                                onClick = {
                                    if (t.params.isEmpty()) viewModel.insertTemplate(CommandTemplates.render(t, emptyMap())) else pendingTemplate = t
                                },
                                label = { Text(t.title(arabic), maxLines = 1, color = Term.text) }
                            )
                        }
                    }
                }
                if (ui.input.contains("=***")) {
                    Text(stringResource(R.string.ops_term_masked_warning), style = MaterialTheme.typography.labelSmall, color = Term.key)
                }
                // مؤشر التحليل الحي: عدد الأوامر، أول خطأ برقم سطره، أو تنبيه الأوامر الحساسة
                if (!analysis.isEmpty) {
                    val err = analysis.firstError
                    Text(
                        when {
                            err != null -> stringResource(R.string.ops_term_live_error_fmt, err.number, stringResource(parseErrorRes(err.error!!)))
                            analysis.needsConfirmation -> stringResource(R.string.ops_term_live_sensitive_fmt, analysis.commandCount)
                            else -> stringResource(R.string.ops_term_live_ok_fmt, analysis.commandCount)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (err != null) Term.error else Term.dim
                    )
                }
                ui.progress?.let { BatchProgressBar(it.done, it.total) }
                if (analysis.commandCount > 1 && !ui.running) {
                    val sensitiveCount = analysis.lines.count { it.safety?.needsConfirmation == true }
                    val errorCount = analysis.lines.count { it.error != null }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ops_term_batch_bar_fmt, analysis.commandCount, sensitiveCount, errorCount), style = MaterialTheme.typography.labelMedium, color = Term.dim, modifier = Modifier.weight(1f))
                        TextButton(onClick = { showBatch = true }) { Text(stringResource(R.string.ops_term_batch_review), color = Term.prompt) }
                    }
                }
                // سطر الإدخال: محثّ ثم الأمر ثم تنفيذ/إيقاف. أوامر RouterOS من اليسار لليمين دائماً.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(">", fontFamily = MgtikMono, color = Term.prompt, fontWeight = FontWeight.Bold)
                        BasicTextField(
                            value = ui.input,
                            onValueChange = viewModel::setInput,
                            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MgtikMono, textDirection = TextDirection.Ltr, color = Term.text),
                            cursorBrush = SolidColor(Term.prompt),
                            maxLines = 6,
                            enabled = !ui.running,
                            decorationBox = { inner ->
                                if (ui.input.isEmpty()) Text("/ip hotspot user print", fontFamily = MgtikMono, style = MaterialTheme.typography.bodyMedium, color = Term.dim)
                                inner()
                            }
                        )
                        if (ui.running) {
                            IconButton(onClick = viewModel::cancel) { Icon(Icons.Default.Stop, contentDescription = stringResource(R.string.ops_term_cancel), tint = Term.error) }
                        } else {
                            IconButton(onClick = viewModel::submit, enabled = ui.input.isNotBlank()) {
                                Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.ops_term_run), tint = if (ui.input.isNotBlank()) Term.prompt else Term.dim)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TermAction(Icons.Default.KeyboardArrowUp, R.string.ops_term_prev, ui.entries.isNotEmpty() && !ui.running && recallIndex > 0) { recallAt(recallIndex - 1) }
                    TermAction(Icons.Default.KeyboardArrowDown, R.string.ops_term_next, !ui.running && recallIndex < ui.entries.size) { recallAt(recallIndex + 1) }
                    TermAction(Icons.Default.ContentPaste, R.string.ops_term_paste, !ui.running) { clipboard.getText()?.text?.let(viewModel::paste) }
                    TermAction(Icons.Default.Description, R.string.ops_term_templates, !ui.running) { showTemplates = true }
                    TermAction(Icons.Default.History, R.string.ops_term_history_open, true) { showHistory = true; viewModel.reloadHistory() }
                    TermAction(Icons.Default.Star, R.string.ops_term_save_favorite, ui.input.isNotBlank()) { showSave = true }
                    TermAction(Icons.Default.ContentCopy, R.string.ops_term_copy, ui.input.isNotBlank()) { clipboard.setText(AnnotatedString(ui.input)) }
                    TermAction(Icons.Default.CopyAll, R.string.ops_term_copy_session, ui.entries.isNotEmpty()) { copy(sessionTranscript(ui.entries)) }
                    TermAction(Icons.Default.Share, R.string.ops_term_share_session, ui.entries.isNotEmpty()) {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sessionTranscript(ui.entries))
                        context.startActivity(Intent.createChooser(send, null))
                    }
                    TermAction(Icons.Default.Delete, R.string.ops_term_clear, ui.entries.isNotEmpty() && !ui.running) { viewModel.clearHistory() }
                }
            }
        }
    }

    if (showTemplates) {
        TemplatesSheet(
            arabic = arabic,
            snippets = snippets,
            onUseText = { showTemplates = false; viewModel.useText(it) },
            onOpenRunbook = { t, b -> showTemplates = false; runbook = t to b },
            onDeleteFavorite = viewModel::deleteFavorite,
            onDismiss = { showTemplates = false },
            onPick = { t ->
                showTemplates = false
                if (t.params.isEmpty()) viewModel.insertTemplate(CommandTemplates.render(t, emptyMap())) else pendingTemplate = t
            }
        )
    }
    if (showSave) {
        var title by remember { mutableStateOf(ui.input.lineSequence().firstOrNull().orEmpty().take(60)) }
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text(stringResource(R.string.ops_term_save_favorite)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.ops_term_save_favorite_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { viewModel.saveFavorite(title); showSave = false }) { Text(stringResource(R.string.ops_term_save)) } },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text(stringResource(R.string.ops_term_confirm_cancel)) } }
        )
    }
    pendingTemplate?.let { t ->
        TemplateParamsDialog(
            template = t, arabic = arabic,
            onDismiss = { pendingTemplate = null },
            onInsert = { values -> viewModel.insertTemplate(CommandTemplates.render(t, values)); pendingTemplate = null }
        )
    }

    if (showHistory) HistorySheet(
        ui = historyUi, onQuery = viewModel::setHistoryQuery, onInOutput = viewModel::setHistoryInOutput, onOnlyFailed = viewModel::setHistoryOnlyFailed,
        onOnlySuccess = viewModel::setHistoryOnlySuccess, onTodayOnly = viewModel::setHistoryTodayOnly,
        onOpenOperations = { c -> showHistory = false; viewModel.openInMonitor(c) }, onMore = viewModel::loadMoreHistory,
        onUse = { showHistory = false; viewModel.useText(it) }, onRun = { showHistory = false; viewModel.runAgain(it) },
        onViewResult = viewModel::openHistoryResult,
        onCopy = { id, mode -> viewModel.withHistoryResult(id) { v -> copy(v.copyText(mode)) } },
        onCopyPreview = { id, show -> viewModel.withHistoryResult(id) { v -> show(v.copyText(CopyMode.OUTPUT).take(1500)) } },
        onSaveFavorite = viewModel::saveCommandAsFavorite, onDelete = viewModel::deleteHistoryItem, onClear = viewModel::clearPersistedHistory, onDismiss = { showHistory = false }
    )
    runbook?.let { (title, body) -> RunbookFormSheet(title, body, onInsert = viewModel::insertTemplate, onSchedule = { t, text, m, cb -> schedulesVm.create(t, text, m, cb) }, onDismiss = { runbook = null }) }
    if (showBatch) BatchReviewSheet(analysis, ui.continueOnError, ui.running, viewModel::setContinueOnError, viewModel::removeLine, viewModel::submit) { showBatch = false }
    viewer?.let { v ->
        ResultViewerDialog(
            v, onDismiss = viewModel::closeViewer,
            onOpenMonitor = v.correlationId?.let { c -> { viewModel.openInMonitor(c) } },
            onOpenRouterLogs = if (v.changedRouter) ({ onOpenRouterLogs(v.startedAtMs) }) else null
        )
    }

    ui.pendingConfirm?.let { p ->
        AlertDialog(
            onDismissRequest = viewModel::dismissConfirm,
            title = { Text(stringResource(if (p.level == SafetyLevel.DESTRUCTIVE) R.string.ops_term_confirm_destructive else R.string.ops_term_confirm_sensitive)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    if (p.counting) Text(stringResource(R.string.ops_term_confirm_counting), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else p.affected?.let { n ->
                        Text(stringResource(R.string.ops_term_confirm_affected_fmt, n), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                    }
                    p.reasons.forEach { Text("• " + stringResource(reasonRes(it)), style = MaterialTheme.typography.bodyMedium) }
                    SelectionContainer {
                        Text(
                            p.lines.joinToString("\n") { ps.mgtik.hotspot.ops.terminal.CommandRedactor.redact(it) },
                            fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::confirm) { Text(stringResource(R.string.ops_term_confirm_run), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = viewModel::dismissConfirm) { Text(stringResource(R.string.ops_term_confirm_cancel)) } }
        )
    }
}

@Composable
private fun TermAction(icon: ImageVector, @StringRes label: Int, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = stringResource(label), tint = if (enabled) Term.text else Term.dim.copy(alpha = 0.4f))
    }
}

/** أمر وناتجه كما في طرفية RouterOS: المحثّ والأمر، ثم الناتج، ثم سطر الحالة. */
@Composable
private fun EntryBlock(e: TerminalEntry, prompt: String, onEdit: () -> Unit, onOpenMonitor: (() -> Unit)?, onRetryFailed: (() -> Unit)?, onOpenViewer: () -> Unit, onCopy: (String) -> Unit) {
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
    val view = remember(e.outcome, e.phase, e.display) { ResultView.of(e) }
    val outcome = e.outcome
    val statusText = statusLabel(e)
    val statusColor = statusColor(e)
    val mono = MaterialTheme.typography.bodySmall

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SelectionContainer {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Term.prompt, fontWeight = FontWeight.Bold)) { append(prompt); append(' ') }
                    append(highlight(e.display))
                },
                fontFamily = MgtikMono, style = mono, color = Term.text
            )
        }
        if (e.phase == EntryPhase.CHECK_FAILED) Text(e.parseDetail, color = Term.error, fontFamily = MgtikMono, style = mono)
        e.parseError?.let { err ->
            Text(stringResource(parseErrorRes(err)) + if (e.parseDetail.isNotEmpty()) " (${e.parseDetail})" else "", color = Term.error, style = mono)
        }
        // معاينة: النتائج الأطول تُقرأ وتُبحث وتُنسخ من العارض
        if (view.output.isNotEmpty()) {
            val (preview, totalLines) = remember(view.output) { OutputText.preview(view.output, PREVIEW_LINES) }
            SelectionContainer { Text(preview, fontFamily = MgtikMono, style = mono, color = Term.text, softWrap = false, modifier = Modifier.horizontalScroll(rememberScrollState())) }
            if (totalLines > PREVIEW_LINES) Text(stringResource(R.string.ops_term_show_all_fmt, totalLines), style = mono, color = Term.path, modifier = Modifier.clickable(onClick = onOpenViewer).padding(vertical = 4.dp))
        } else if (outcome != null && outcome.isSuccess) {
            Text(stringResource(R.string.ops_term_no_output), style = mono, color = Term.dim)
        }
        outcome?.takeIf { !it.isSuccess }?.let { o ->
            // رسالة الراوتر الأصلية كما وصلت + رمز الخطأ
            SelectionContainer {
                Text(listOfNotNull(o.message, o.errorCode?.let { "[$it]" }).joinToString(" "), color = Term.error, fontFamily = MgtikMono, style = mono)
            }
        }
        // تقرير العملية الجماعية: نجح X من Y، العناصر المرفوضة بأسبابها، وإعادة محاولتها وحدها
        outcome?.takeIf { it.failures.isNotEmpty() }?.let { o ->
            Text(stringResource(R.string.ops_term_batch_summary_fmt, o.affected ?: 0, o.total ?: ((o.affected ?: 0) + o.failures.size)), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Term.text)
            SelectionContainer {
                Column {
                    o.failures.take(MAX_FAILURES_SHOWN).forEach { f -> Text("${f.ref}: ${f.message}", fontFamily = MgtikMono, style = mono, color = Term.error) }
                }
            }
            if (o.failures.size > MAX_FAILURES_SHOWN) Text(stringResource(R.string.ops_term_batch_more_fmt, o.failures.size - MAX_FAILURES_SHOWN), style = MaterialTheme.typography.labelSmall, color = Term.dim)
            if (onRetryFailed != null) TextButton(onClick = onRetryFailed) { Text(stringResource(R.string.ops_term_batch_retry_fmt, o.failures.size), color = Term.key) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            val meta = buildString {
                append(timeFmt.format(Date(e.startedAtMs)))
                if (outcome != null) {
                    append(" · ").append(outcome.durationMs).append(" ms")
                    outcome.transport?.let { append(" · ").append(it.name) }
                }
            }
            Text("● $statusText", color = statusColor, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            Text(meta, style = MaterialTheme.typography.labelSmall, color = Term.dim, fontFamily = MgtikMono)
            outcome?.affected?.let { Text(stringResource(R.string.ops_term_affected_fmt, it), style = MaterialTheme.typography.labelSmall, color = Term.dim) }
            if (e.safety >= SafetyLevel.SENSITIVE) Text(stringResource(R.string.ops_term_sensitive_tag), style = MaterialTheme.typography.labelSmall, color = Term.error)
            Spacer(Modifier.weight(1f))
            CompositionLocalProvider(LocalContentColor provides Term.dim) {
                if (onOpenMonitor != null) IconButton(onClick = onOpenMonitor, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Timeline, contentDescription = stringResource(R.string.ops_tl_open_monitor), modifier = Modifier.size(18.dp)) }
                if (view.output.isNotEmpty()) IconButton(onClick = onOpenViewer, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.OpenInFull, contentDescription = stringResource(R.string.ops_term_open_viewer), modifier = Modifier.size(18.dp)) }
                CopyMenuButton(view, onCopy)
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.ops_term_edit), modifier = Modifier.size(18.dp)) }
            }
        }
    }
}

/** تمييز لوني: المسار، الأمر، المفاتيح، where. */
private fun highlight(command: String): AnnotatedString {
    val verbs = setOf("print", "add", "set", "remove", "enable", "disable", "reset-counters", "reset-counters-all")
    return buildAnnotatedString {
        var verbSeen = false
        Regex("""\S+|\s+""").findAll(command).forEach { m ->
            val t = m.value
            when {
                t.isBlank() -> append(t)
                !verbSeen && '=' !in t && !t.startsWith("[") -> {
                    if (t.lowercase() in verbs) { verbSeen = true; withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(t) } }
                    else withStyle(SpanStyle(color = Term.path)) { append(t) }
                }
                t == "where" || t == "find" || t.startsWith("[") -> withStyle(SpanStyle(color = Term.keyword)) { append(t) }
                '=' in t -> { val k = t.substringBefore('='); withStyle(SpanStyle(color = Term.key)) { append("$k=") }; append(t.substringAfter('=')) }
                else -> append(t)
            }
        }
    }
}

@Composable
private fun statusLabel(e: TerminalEntry): String = stringResource(
    when (e.phase) {
        EntryPhase.RUNNING -> R.string.ops_term_status_running
        EntryPhase.PARSE_ERROR -> R.string.ops_term_status_parse_error
        EntryPhase.CANCELLED -> R.string.ops_term_status_cancelled
        EntryPhase.SKIPPED -> R.string.ops_term_status_skipped
        EntryPhase.CHECK_FAILED -> R.string.ops_term_status_check_failed
        EntryPhase.DONE -> when (e.outcome?.status) {
            TerminalStatus.SUCCESS -> R.string.ops_term_status_success
            TerminalStatus.COMMAND_REJECTED -> R.string.ops_term_status_rejected
            TerminalStatus.CONNECTION_FAILED -> R.string.ops_term_status_connection
            TerminalStatus.TIMEOUT -> R.string.ops_term_status_timeout
            TerminalStatus.OPERATION_TIMEOUT -> R.string.ops_term_status_op_timeout
            TerminalStatus.NOT_SENT -> R.string.ops_term_status_not_sent
            TerminalStatus.UNSUPPORTED -> R.string.ops_term_status_unsupported
            TerminalStatus.PARTIAL -> R.string.ops_term_status_partial
            else -> R.string.ops_term_status_error
        }
    }
)

@Composable
private fun statusColor(e: TerminalEntry): Color = when {
    e.phase == EntryPhase.RUNNING -> Term.path
    e.phase == EntryPhase.SKIPPED || e.phase == EntryPhase.CANCELLED -> Term.dim
    e.phase == EntryPhase.PARSE_ERROR -> Term.error
    e.outcome?.status == TerminalStatus.SUCCESS -> Term.prompt
    e.outcome?.status == TerminalStatus.PARTIAL -> Term.key
    else -> Term.error
}

@StringRes
private fun reasonRes(r: SafetyReason) = when (r) {
    SafetyReason.REMOVE -> R.string.ops_term_reason_remove
    SafetyReason.BULK_SELECTION -> R.string.ops_term_reason_bulk
    SafetyReason.DISRUPTIVE_COMMAND -> R.string.ops_term_reason_disruptive
    SafetyReason.SENSITIVE_PATH -> R.string.ops_term_reason_sensitive
}

@StringRes
internal fun parseErrorRes(e: ParseError) = when (e) {
    ParseError.EMPTY -> R.string.ops_term_err_empty
    ParseError.UNSUPPORTED_SCRIPTING -> R.string.ops_term_err_scripting
    ParseError.UNSUPPORTED_WHERE_OPERATOR -> R.string.ops_term_err_where
    ParseError.NUMBERS_NOT_SUPPORTED -> R.string.ops_term_err_numbers
    ParseError.UNBALANCED_QUOTE -> R.string.ops_term_err_quote
    ParseError.UNBALANCED_BRACKET -> R.string.ops_term_err_bracket
    ParseError.MISSING_PATH -> R.string.ops_term_err_path
    ParseError.MISSING_TARGET -> R.string.ops_term_err_target
    ParseError.MISSING_ATTRS -> R.string.ops_term_err_attrs
    ParseError.BAD_ARGUMENT -> R.string.ops_term_err_arg
    ParseError.BAD_DIRECTIVE -> R.string.ops_term_err_directive
    ParseError.MASKED_SECRET -> R.string.ops_term_err_masked
}

private enum class SheetMode { TEMPLATES, FAVORITES }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemplatesSheet(
    arabic: Boolean,
    snippets: List<Snippet>,
    onUseText: (String) -> Unit,
    /** يفتح نموذج Runbook (عنوان، نص) لملء المتغيرات ومعاينة الخطوات قبل الإدراج في المحرر. */
    onOpenRunbook: (String, String) -> Unit,
    onDeleteFavorite: (Long) -> Unit,
    onDismiss: () -> Unit,
    onPick: (CommandTemplate) -> Unit
) {
    var mode by remember { mutableStateOf(SheetMode.TEMPLATES) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<TemplateCategory?>(null) }
    val items = remember(query, category) { CommandTemplates.search(query).filter { category == null || it.category == category } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                FilterChip(selected = mode == SheetMode.TEMPLATES, onClick = { mode = SheetMode.TEMPLATES }, label = { Text(stringResource(R.string.ops_term_templates)) })
                FilterChip(selected = mode == SheetMode.FAVORITES, onClick = { mode = SheetMode.FAVORITES }, label = { Text(stringResource(R.string.ops_term_favorites)) })
            }
            when (mode) {
                SheetMode.TEMPLATES -> {
                    OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.ops_term_templates_search)) })
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        FilterChip(selected = category == null, onClick = { category = null }, label = { Text(stringResource(R.string.ops_term_cat_all)) })
                        TemplateCategory.entries.forEach { c ->
                            FilterChip(selected = category == c, onClick = { category = if (category == c) null else c }, label = { Text(stringResource(categoryRes(c))) })
                        }
                    }
                    LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(items, key = { it.id }) { t ->
                            Surface(onClick = { onPick(t) }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(t.title(arabic), style = MaterialTheme.typography.titleSmall)
                                    Text(t.firstLine + if (t.body.contains('\n')) "  …" else "", fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    t.note(arabic)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
                                }
                            }
                        }
                    }
                    Text(stringResource(R.string.ops_term_templates_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SheetMode.FAVORITES -> {
                    Text(stringResource(R.string.ops_term_rb_builtin_header), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    BuiltInRunbooks.all.forEach { rb ->
                        val title = stringResource(builtInRunbookTitleRes(rb.id))
                        Surface(onClick = { onOpenRunbook(title, rb.body) }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text(stringResource(R.string.ops_term_rb_badge), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                        }
                    }
                    if (snippets.isEmpty()) Text(stringResource(R.string.ops_term_favorites_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(snippets, key = { it.id }) { sn ->
                            Surface(onClick = { if (RunbookVars.isRunbook(sn.body)) onOpenRunbook(sn.title, sn.body) else onUseText(sn.body) }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(sn.title, style = MaterialTheme.typography.titleSmall)
                                            if (RunbookVars.isRunbook(sn.body)) Text(stringResource(R.string.ops_term_rb_badge), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                                        }
                                        Text(sn.body.lineSequence().first() + if (sn.body.contains('\n')) "  …" else "", fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    TextButton(onClick = { onOpenRunbook(sn.title, sn.body) }) { Text(stringResource(R.string.ops_sched_action)) }
                                    IconButton(onClick = { onDeleteFavorite(sn.id) }) { Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.ops_term_delete)) }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Dimens.SpaceMD))
        }
    }
}

@Composable
private fun TemplateParamsDialog(template: CommandTemplate, arabic: Boolean, onDismiss: () -> Unit, onInsert: (Map<String, String>) -> Unit) {
    val values = remember(template.id) { mutableStateOf(template.params.associate { it.key to it.default }) }
    val missing = CommandTemplates.missing(template, values.value)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(template.title(arabic)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                template.params.forEach { prm ->
                    OutlinedTextField(
                        value = values.value[prm.key].orEmpty(),
                        onValueChange = { v -> values.value = values.value + (prm.key to v) },
                        label = { Text(if (arabic) prm.ar else prm.en) },
                        singleLine = true,
                        visualTransformation = if (prm.secret) PasswordVisualTransformation() else VisualTransformation.None,
                        textStyle = TextStyle(textDirection = TextDirection.Ltr, fontFamily = MgtikMono),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                template.note(arabic)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
            }
        },
        confirmButton = { TextButton(onClick = { onInsert(values.value) }, enabled = missing.isEmpty()) { Text(stringResource(R.string.ops_term_insert)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ops_term_confirm_cancel)) } }
    )
}

@StringRes
private fun categoryRes(c: TemplateCategory) = when (c) {
    TemplateCategory.SYSTEM -> R.string.ops_term_cat_system
    TemplateCategory.NETWORK -> R.string.ops_term_cat_network
    TemplateCategory.HOTSPOT -> R.string.ops_term_cat_hotspot
    TemplateCategory.USER_MANAGER -> R.string.ops_term_cat_um
    TemplateCategory.MAINTENANCE -> R.string.ops_term_cat_maintenance
}
