@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens.ops

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.terminal.CopyMode
import ps.mgtik.hotspot.ops.terminal.ExpectKind
import ps.mgtik.hotspot.ops.terminal.RunbookVars
import ps.mgtik.hotspot.ops.terminal.ScheduleRules
import ps.mgtik.hotspot.ops.terminal.ScriptPlan
import ps.mgtik.hotspot.ops.terminal.HistoryGrouping
import ps.mgtik.hotspot.ops.terminal.HistoryItem
import ps.mgtik.hotspot.ops.terminal.HistoryUi
import ps.mgtik.hotspot.ops.terminal.InputAnalysis
import ps.mgtik.hotspot.ops.terminal.IndexedLine
import ps.mgtik.hotspot.ops.terminal.OutputText
import ps.mgtik.hotspot.ops.terminal.ResultView
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** المشاركة عبر Intent تُقيَّد بحجم الـ Binder؛ ما فوق هذا الحد يُنسخ ولا يُشارَك كاملاً. */
private const val SHARE_MAX_CHARS = 200_000

/** نسخ إلى الحافظة مع تأكيد مرئي (لا نسخ صامت على الهاتف). */
@Composable
internal fun rememberCopier(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    val msg = stringResource(R.string.ops_term_copied)
    return remember(clipboard, ctx, msg) { { text: String -> clipboard.setText(AnnotatedString(text)); Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() } }
}

internal fun shareText(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.take(SHARE_MAX_CHARS))
    ctx.startActivity(Intent.createChooser(send, null))
}

@StringRes
private fun copyModeRes(m: CopyMode): Int = when (m) {
    CopyMode.COMMAND -> R.string.ops_term_copy_command
    CopyMode.OUTPUT -> R.string.ops_term_copy_output
    CopyMode.COMMAND_AND_OUTPUT -> R.string.ops_term_copy_both
    CopyMode.ERRORS -> R.string.ops_term_copy_errors
    CopyMode.FAILED_ITEMS -> R.string.ops_term_copy_failed_items
}

/** زر نسخ بقائمة أنماط (الأمر، النتيجة، الكل، الأخطاء، العناصر الفاشلة)؛ البنود الفارغة تُخفى. */
@Composable
internal fun CopyMenuButton(view: ResultView, onCopy: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.ops_term_copy_menu)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            CopyMode.entries.filter { view.canCopy(it) }.forEach { m ->
                DropdownMenuItem(text = { Text(stringResource(copyModeRes(m))) }, onClick = { open = false; onCopy(view.copyText(m)) })
            }
        }
    }
}

@Composable
internal fun statusColorFor(status: String): Color = when (status) {
    "SUCCESS" -> MaterialTheme.colorScheme.primary
    "PARTIAL", "CANCELLED", "SKIPPED", "UNSUPPORTED", "NOT_SENT" -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.error
}

/**
 * العارض الكامل لنتيجة طويلة: بحث يصفّي الأسطر (أرقامها الأصلية ثابتة)، التفاف اختياري أو تمرير أفقي، تحديد أسطر بالنقر
 * (ضغطة مطوّلة = مدى من آخر سطر محدد)، نسخ المحدد أو المطابق للبحث، ومشاركة. يعمل على [ResultView] فيخدم الجلسة والسجل معاً.
 */
@Composable
internal fun ResultViewerDialog(view: ResultView, onDismiss: () -> Unit, onOpenMonitor: (() -> Unit)?, onOpenRouterLogs: (() -> Unit)?) {
    val copy = rememberCopier()
    val ctx = LocalContext.current
    val timeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH) }
    var query by remember { mutableStateOf("") }
    var wrap by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Int>()) }
    var anchor by remember { mutableStateOf<Int?>(null) }
    val all = remember(view.output) { OutputText.lines(view.output) }
    val shown = remember(all, query) { OutputText.filter(all, query) }
    val hScroll = rememberScrollState()
    val gutter = remember(all) { (all.size.toString().length * 9 + 14).dp }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = stringResource(R.string.ops_term_view_close)) }
                    Column(Modifier.weight(1f)) {
                        Text(view.command, fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(terminalStatusRes(view.status)?.let { stringResource(it) } ?: view.status, color = statusColorFor(view.status), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Text(timeFmt.format(Date(view.startedAtMs)), style = MaterialTheme.typography.labelSmall, fontFamily = MgtikMono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            view.durationMs?.let { Text("$it ms", style = MaterialTheme.typography.labelSmall, fontFamily = MgtikMono, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                    CopyMenuButton(view, copy)
                    IconButton(onClick = { shareText(ctx, view.copyText(CopyMode.COMMAND_AND_OUTPUT)) }) { Icon(Icons.Default.Share, contentDescription = stringResource(R.string.ops_term_share_session)) }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!view.isSuccess && !view.message.isNullOrBlank()) Text(view.message, color = MaterialTheme.colorScheme.error, fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall)
                    if (view.failures.isNotEmpty()) Text(stringResource(R.string.ops_term_batch_summary_fmt, view.affected ?: 0, view.total ?: ((view.affected ?: 0) + view.failures.size)), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    if (view.outputTruncated) Text(stringResource(R.string.ops_term_view_truncated_fmt, OutputText.MAX_PERSISTED_CHARS), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.ops_term_view_search)) },
                        textStyle = TextStyle(fontFamily = MgtikMono, textDirection = TextDirection.Ltr)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (query.isBlank()) stringResource(R.string.ops_term_view_lines_fmt, all.size) else stringResource(R.string.ops_term_view_matches_fmt, shown.size, all.size),
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f)
                        )
                        Text(stringResource(R.string.ops_term_view_wrap), style = MaterialTheme.typography.labelMedium)
                        Switch(checked = wrap, onCheckedChange = { wrap = it })
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (selected.isNotEmpty()) {
                            TextButton(onClick = { copy(OutputText.join(all, selected)) }) { Text(stringResource(R.string.ops_term_view_copy_selected_fmt, selected.size)) }
                            TextButton(onClick = { selected = emptySet(); anchor = null }) { Text(stringResource(R.string.ops_term_view_clear_sel)) }
                        }
                        if (shown.isNotEmpty()) TextButton(onClick = { selected = shown.map { it.number }.toSet() }) { Text(stringResource(R.string.ops_term_view_select_shown_fmt, shown.size)) }
                    }
                }
                if (all.isEmpty()) {
                    Text(stringResource(R.string.ops_term_view_no_output), Modifier.padding(Dimens.ScreenHorizontalPadding), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.weight(1f))
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().let { if (wrap) it else it.horizontalScroll(hScroll) }) {
                        items(shown, key = { it.number }) { line ->
                            ViewerLine(
                                line = line, gutter = gutter, wrap = wrap, isSelected = line.number in selected,
                                onClick = { selected = if (line.number in selected) selected - line.number else selected + line.number; anchor = line.number },
                                onLongClick = {
                                    val a = anchor
                                    selected = if (a == null) selected + line.number else {
                                        val from = minOf(a, line.number); val to = maxOf(a, line.number)
                                        selected + all.filter { it.number in from..to }.map { it.number }
                                    }
                                    anchor = line.number
                                }
                            )
                        }
                    }
                }
                if (onOpenMonitor != null || onOpenRouterLogs != null) {
                    FlowRow(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onOpenMonitor != null) OutlinedButton(onClick = { onDismiss(); onOpenMonitor() }) { Text(stringResource(R.string.ops_tl_open_monitor)) }
                        if (onOpenRouterLogs != null) OutlinedButton(onClick = { onDismiss(); onOpenRouterLogs() }) { Text(stringResource(R.string.ops_term_open_router_logs)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerLine(line: IndexedLine, gutter: androidx.compose.ui.unit.Dp, wrap: Boolean, isSelected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val bg = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Row(Modifier.background(bg).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(vertical = 1.dp)) {
        Text(line.number.toString(), Modifier.width(gutter).padding(start = 6.dp), fontFamily = MgtikMono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Text(
            line.text, Modifier.padding(end = 12.dp), fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
            softWrap = wrap, maxLines = if (wrap) Int.MAX_VALUE else 1
        )
    }
}

/** مراجعة الدفعة قبل التنفيذ: كل أمر بحالته (خطأ/حساس/سليم) مع حذف مفرد، وخيار المتابعة بعد الفشل. */
@Composable
internal fun BatchReviewSheet(
    analysis: InputAnalysis, continueOnError: Boolean, running: Boolean,
    onToggleContinue: (Boolean) -> Unit, onRemove: (Int) -> Unit, onRun: () -> Unit, onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.ops_term_batch_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ops_term_batch_continue), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.ops_term_batch_continue_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = continueOnError, onCheckedChange = onToggleContinue)
            }
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(analysis.lines, key = { it.number }) { l ->
                    val bad = l.error != null
                    val sensitive = l.safety?.needsConfirmation == true
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                            Text("${l.number}", fontFamily = MgtikMono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.width(28.dp))
                            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                                Text(l.text, fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (bad) Text(stringResource(parseErrorRes(l.error!!)) + if (l.detail.isNotEmpty()) " (${l.detail})" else "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                                else if (sensitive) Text(stringResource(R.string.ops_term_batch_line_sensitive), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall)
                                l.expects.forEach { x ->
                                    Text(
                                        stringResource(if (x.kind == ExpectKind.CONTAINS) R.string.ops_term_rb_check_has_fmt else R.string.ops_term_rb_check_not_fmt, x.text),
                                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                            IconButton(onClick = { onRemove(l.number) }, enabled = !running) { Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.ops_term_batch_remove)) }
                        }
                    }
                }
            }
            androidx.compose.material3.Button(onClick = { onDismiss(); onRun() }, enabled = analysis.runnable && !running, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ops_term_batch_run_fmt, analysis.commandCount))
            }
            Box(Modifier.padding(bottom = Dimens.SpaceMD))
        }
    }
}

/** شريط تقدّم الدفعة الجارية أعلى المحرر. */
@Composable
internal fun BatchProgressBar(done: Int, total: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.ops_term_batch_progress_fmt, done, total), style = MaterialTheme.typography.labelMedium)
        LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * سجل التنفيذ الدائم: بحث (في الأوامر، واختيارياً في النتائج)، مرشح الفاشلة، تجميع بأيام، وإجراءات لكل عنصر عند النقر:
 * استخدام في المحرر، تشغيل (يمر بالتحليل والتأكيد)، عرض النتيجة، نسخ بأنماط، حفظ كمفضلة، حذف.
 */
@Composable
internal fun HistorySheet(
    ui: HistoryUi,
    onQuery: (String) -> Unit, onInOutput: (Boolean) -> Unit, onOnlyFailed: (Boolean) -> Unit,
    onOnlySuccess: () -> Unit, onTodayOnly: (Boolean) -> Unit, onOpenOperations: (String) -> Unit, onMore: () -> Unit,
    onUse: (String) -> Unit, onRun: (String) -> Unit, onViewResult: (Long) -> Unit, onCopy: (Long, CopyMode) -> Unit, onCopyPreview: (Long, (String) -> Unit) -> Unit,
    onSaveFavorite: (String) -> Unit, onDelete: (Long) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit
) {
    var expanded by remember { mutableStateOf<Long?>(null) }
    val groups = remember(ui.items) { HistoryGrouping.byDay(ui.items) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
    var confirmClear by remember { mutableStateOf(false) }
    // معاينة نتيجة السطر الموسّع (السجل لا يحمل النتائج في القائمة)
    var preview by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val filtered = ui.query.isNotBlank() || ui.onlyFailed || ui.onlySuccess || ui.todayOnly
    if (confirmClear) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.ops_term_history_clear)) },
        text = { Text(stringResource(R.string.ops_term_history_clear_confirm)) },
        confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text(stringResource(R.string.ops_term_history_delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.ops_term_history_cancel)) } }
    )
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            OutlinedTextField(
                value = ui.query, onValueChange = onQuery, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.ops_term_history_search)) },
                textStyle = TextStyle(fontFamily = MgtikMono, textDirection = TextDirection.Ltr)
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = !ui.onlyFailed && !ui.onlySuccess, onClick = { onOnlyFailed(false) }, label = { Text(stringResource(R.string.ops_term_history_all)) })
                FilterChip(selected = ui.onlyFailed, onClick = { onOnlyFailed(true) }, label = { Text(stringResource(R.string.ops_term_history_only_failed)) })
                FilterChip(selected = ui.onlySuccess, onClick = onOnlySuccess, label = { Text(stringResource(R.string.ops_term_history_only_success)) })
                FilterChip(selected = ui.todayOnly, onClick = { onTodayOnly(!ui.todayOnly) }, label = { Text(stringResource(R.string.ops_term_history_today)) })
                FilterChip(selected = ui.inOutput, onClick = { onInOutput(!ui.inOutput) }, label = { Text(stringResource(R.string.ops_term_history_in_output)) })
                TextButton(onClick = { confirmClear = true }, enabled = ui.items.isNotEmpty()) { Text(stringResource(R.string.ops_term_history_clear)) }
            }
            if (ui.items.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ops_term_history_summary_fmt, ui.items.size, ui.items.count { it.status != "SUCCESS" }),
                    Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                TextButton(onClick = {
                    val full = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH)
                    shareText(ctx, ui.items.joinToString("\n") { "${full.format(Date(it.startedAtMs))}  ${it.status}  ${it.command}" })
                }) { Text(stringResource(R.string.ops_term_history_share)) }
            }
            if (ui.items.isEmpty() && !ui.loading) {
                Text(stringResource(if (!filtered) R.string.ops_term_history_empty else R.string.ops_term_history_none_match), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                groups.forEach { (day, rows) ->
                    item(key = "d-$day") { Text(day, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp)) }
                    items(rows, key = { it.id }) { h ->
                        HistoryRow(h, timeFmt, expanded == h.id, preview = preview?.takeIf { it.first == h.id }?.second,
                            onToggle = {
                                expanded = if (expanded == h.id) null else h.id
                                if (expanded == h.id && h.hasOutput) onCopyPreview(h.id) { preview = h.id to it }
                            },
                            onOpenOperations = h.correlationId?.let { c -> { onOpenOperations(c) } },
                            onUse = { onUse(h.command) }, onRun = { onRun(h.command) }, onViewResult = { onViewResult(h.id) },
                            onCopy = { m -> onCopy(h.id, m) }, onSaveFavorite = { onSaveFavorite(h.command) }, onDelete = { expanded = null; onDelete(h.id) })
                    }
                }
                if (ui.hasMore) item(key = "more") { TextButton(onClick = onMore, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_term_history_load_more)) } }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    h: HistoryItem, timeFmt: SimpleDateFormat, expanded: Boolean, preview: String?, onOpenOperations: (() -> Unit)?, onToggle: () -> Unit,
    onUse: () -> Unit, onRun: () -> Unit, onViewResult: () -> Unit, onCopy: (CopyMode) -> Unit, onSaveFavorite: () -> Unit, onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Surface(onClick = onToggle, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(h.command, fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr), maxLines = if (expanded) 8 else 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(terminalStatusRes(h.status)?.let { stringResource(it) } ?: h.status, color = statusColorFor(h.status), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(timeFmt.format(Date(h.startedAtMs)), style = MaterialTheme.typography.labelSmall, fontFamily = MgtikMono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                h.durationMs?.let { Text("$it ms", style = MaterialTheme.typography.labelSmall, fontFamily = MgtikMono, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                h.affected?.let { Text(stringResource(R.string.ops_term_affected_fmt, it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (h.hasOutput) Text(stringResource(R.string.ops_term_history_has_result), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
            }
            if (!h.message.isNullOrBlank() && h.status != "SUCCESS") Text(h.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall, maxLines = if (expanded) 6 else 1, overflow = TextOverflow.Ellipsis)
            if (expanded) {
                if (h.batchId != null) Text(stringResource(R.string.ops_term_history_batch), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                preview?.let {
                    Text(it, fontFamily = MgtikMono, style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr), maxLines = 8, overflow = TextOverflow.Ellipsis)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onUse) { Text(stringResource(R.string.ops_term_history_use)) }
                    TextButton(onClick = onRun) { Text(stringResource(R.string.ops_term_history_run)) }
                    if (h.hasOutput || h.status != "SUCCESS") TextButton(onClick = onViewResult) { Text(stringResource(R.string.ops_term_history_result)) }
                    Box {
                        TextButton(onClick = { menu = true }) { Text(stringResource(R.string.ops_term_copy_menu)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            val modes = buildList {
                                add(CopyMode.COMMAND); if (h.hasOutput) add(CopyMode.OUTPUT); add(CopyMode.COMMAND_AND_OUTPUT)
                                if (h.status != "SUCCESS" || h.failures.isNotEmpty()) add(CopyMode.ERRORS)
                                if (h.failures.isNotEmpty()) add(CopyMode.FAILED_ITEMS)
                            }
                            modes.forEach { m -> DropdownMenuItem(text = { Text(stringResource(copyModeRes(m))) }, onClick = { menu = false; onCopy(m) }) }
                        }
                    }
                    onOpenOperations?.let { TextButton(onClick = it) { Text(stringResource(R.string.ops_term_history_in_operations)) } }
                    TextButton(onClick = onSaveFavorite) { Text(stringResource(R.string.ops_term_save_favorite)) }
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.ops_term_history_delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

@StringRes
internal fun builtInRunbookTitleRes(id: String): Int = when (id) {
    "user-lookup" -> R.string.ops_rb_user_lookup
    "access-check" -> R.string.ops_rb_access_check
    else -> R.string.ops_rb_hotspot_overview
}

/**
 * نموذج Runbook: حقل لكل متغير (مع قيمته الافتراضية)، ومعاينة حية للأوامر النهائية وتحققاتها، ثم الإدراج في المحرر.
 * الإدراج لا ينفّذ شيئاً: النص يظهر كاملاً في المحرر ويمر بالتحليل والتأكيد ومراجعة الدفعة كأي نص ملصوق.
 */
@Composable
internal fun RunbookFormSheet(
    title: String, body: String, onInsert: (String) -> Unit,
    onSchedule: (title: String, text: String, intervalMin: Int, onResult: (ScheduleRules.Problem?) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val createdMsg = stringResource(R.string.ops_sched_created)
    var interval by remember { mutableStateOf(ScheduleRules.INTERVALS_MIN.first()) }
    val vars = remember(body) { RunbookVars.extract(body) }
    var values by remember(body) { mutableStateOf(vars.associate { it.name to it.default.orEmpty() }) }
    val rendered = remember(body, values) { RunbookVars.render(body, values) }
    val plan = remember(rendered.text) { ScriptPlan.parse(rendered.text) }
    val canInsert = rendered.missing.isEmpty() && plan.directiveErrors.isEmpty() && plan.commands.isNotEmpty()
    val scheduleProblem = remember(plan, canInsert) { if (canInsert) ScheduleRules.validate(plan.toText()) else ScheduleRules.Problem.EMPTY }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            vars.forEach { v ->
                OutlinedTextField(
                    value = values[v.name].orEmpty(), onValueChange = { values = values + (v.name to it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(v.name) }, isError = v.name in rendered.missing,
                    textStyle = TextStyle(fontFamily = MgtikMono, textDirection = TextDirection.Ltr)
                )
            }
            Text(stringResource(R.string.ops_term_rb_preview), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(plan.commands.size) { i ->
                    val c = plan.commands[i]
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Dimens.SpaceSM)) {
                            Text("${i + 1}. ${c.text}", fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr))
                            c.expects.forEach { x ->
                                Text(stringResource(if (x.kind == ExpectKind.CONTAINS) R.string.ops_term_rb_check_has_fmt else R.string.ops_term_rb_check_not_fmt, x.text), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            if (rendered.missing.isNotEmpty()) Text(stringResource(R.string.ops_term_rb_missing), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
            androidx.compose.material3.Button(onClick = { onInsert(plan.toText()); onDismiss() }, enabled = canInsert, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_term_rb_insert)) }
            // الجدولة: أوامر القراءة فقط، وتُعاد الفحوص عند كل تشغيل
            if (canInsert) {
                Text(stringResource(R.string.ops_sched_section), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (scheduleProblem != null) {
                    Text(stringResource(scheduleProblemRes(scheduleProblem)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScheduleRules.INTERVALS_MIN.forEach { m -> FilterChip(selected = interval == m, onClick = { interval = m }, label = { Text(stringResource(intervalLabelRes(m))) }) }
                    }
                    OutlinedButton(
                        onClick = {
                            onSchedule(title, plan.toText(), interval) { p ->
                                if (p == null) { Toast.makeText(ctx, createdMsg, Toast.LENGTH_SHORT).show(); onDismiss() }
                                else Toast.makeText(ctx, ctx.getString(scheduleProblemRes(p)), Toast.LENGTH_LONG).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.ops_sched_button)) }
                }
            }
            Box(Modifier.padding(bottom = Dimens.SpaceMD))
        }
    }
}

@StringRes
internal fun intervalLabelRes(min: Int): Int = when (min) {
    15 -> R.string.ops_sched_every_15m
    60 -> R.string.ops_sched_every_1h
    360 -> R.string.ops_sched_every_6h
    else -> R.string.ops_sched_every_1d
}

@StringRes
internal fun scheduleProblemRes(p: ScheduleRules.Problem): Int = when (p) {
    ScheduleRules.Problem.EMPTY -> R.string.ops_sched_p_empty
    ScheduleRules.Problem.TOO_MANY_COMMANDS -> R.string.ops_sched_p_too_many_commands
    ScheduleRules.Problem.HAS_VARIABLES -> R.string.ops_sched_p_variables
    ScheduleRules.Problem.PARSE_ERROR -> R.string.ops_sched_p_parse
    ScheduleRules.Problem.NOT_READ_ONLY -> R.string.ops_sched_p_not_read_only
    ScheduleRules.Problem.CONTAINS_SECRET -> R.string.ops_sched_p_secret
    ScheduleRules.Problem.BAD_DIRECTIVE -> R.string.ops_sched_p_directive
    ScheduleRules.Problem.TOO_MANY_SCHEDULES -> R.string.ops_sched_p_too_many
    ScheduleRules.Problem.BAD_INTERVAL -> R.string.ops_sched_p_interval
}
