package ps.mgtik.hotspot.ui.screens

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.files.FileOp
import ps.mgtik.hotspot.data.files.FileOpState
import ps.mgtik.hotspot.data.files.FileOpType
import ps.mgtik.hotspot.domain.files.*
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.OpenFile
import java.io.File

private const val HIGHLIGHT_LIMIT = 64 * 1024
private const val BOM = "\uFEFF"

/** مسودة على الهاتف لكل ملف: تُستعاد إن أُغلق التطبيق قبل الحفظ. */
private fun draftFile(context: Context, path: String) =
    File(File(context.filesDir, "editor_drafts").apply { mkdirs() }, "${Integer.toHexString(path.hashCode())}_${path.length}.draft")

/** يحذف مسودة المحرر بعد أن يستلم المستدعي النص. */
internal fun clearEditorDraft(context: Context, path: String) {
    runCatching { draftFile(context, path).delete() }
}

private data class SyntaxColors(val comment: SpanStyle, val path: SpanStyle, val verb: SpanStyle, val string: SpanStyle, val value: SpanStyle, val match: SpanStyle, val current: SpanStyle)

/** تلوين حسب النوع مع إبراز نتائج البحث. لا يغير النص ولا ينفّذ شيئاً. */
private class CodeColors(private val kind: FileKind, private val colors: SyntaxColors, private val matches: List<IntRange>, private val currentMatch: Int) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val out = buildAnnotatedString {
            append(raw)
            fun paint(regex: Regex, style: SpanStyle) = regex.findAll(raw).forEach { addStyle(style, it.range.first, it.range.last + 1) }
            if (raw.length <= HIGHLIGHT_LIMIT) when (kind) {
                FileKind.SCRIPT -> {
                    paint(Regex("(?m)^\\s*/[a-z0-9 /-]+"), colors.path)
                    paint(Regex("\\b(add|set|remove|print|enable|disable|find|where)\\b|:[a-z]+"), colors.verb)
                    paint(Regex("\\b[a-z0-9-]+(?==)"), colors.value)
                    paint(Regex("\"(\\\\.|[^\"\\\\\n])*\""), colors.string)
                    paint(Regex("(?m)^\\s*#.*$"), colors.comment)
                }
                FileKind.JSON -> {
                    paint(Regex("\\b(true|false|null)\\b|-?\\b\\d+(\\.\\d+)?\\b"), colors.verb)
                    paint(Regex("\"(\\\\.|[^\"\\\\\n])*\""), colors.string)
                    paint(Regex("\"(\\\\.|[^\"\\\\\n])*\"(?=\\s*:)"), colors.path)
                }
                FileKind.WEB -> {
                    paint(Regex("</?[A-Za-z][A-Za-z0-9-]*|/?>"), colors.path)
                    paint(Regex("\"[^\"\n]*\"|'[^'\n]*'"), colors.string)
                    paint(Regex("\\$\\([^)\n]*\\)"), colors.value)
                    paint(Regex("<!--[\\s\\S]*?-->|/\\*[\\s\\S]*?\\*/"), colors.comment)
                }
                FileKind.TEXT, FileKind.LOG -> {
                    paint(Regex("(?i)\\b(error|critical|failed|failure)\\b"), colors.value)
                    paint(Regex("(?i)\\b(warning|denied|timeout)\\b"), colors.verb)
                    paint(Regex("(?m)^\\s*[#;].*$"), colors.comment)
                }
                else -> {}
            }
            matches.forEachIndexed { i, r -> if (r.last < raw.length) addStyle(if (i == currentMatch) colors.current else colors.match, r.first, r.last + 1) }
        }
        return TransformedText(out, OffsetMapping.Identity)
    }
}

/**
 * عارض ومحرر ملء الشاشة. النص يُحرَّر بنهايات أسطر LF ويُعاد عند الحفظ إلى صيغة الملف الأصلية (CRLF / BOM).
 * لا ينفّذ أي سكربت؛ الحفظ بعد مراجعة الفرق.
 */
@Composable
internal fun FileEditor(
    open: OpenFile, ops: List<FileOp>, onClose: () -> Unit, onSave: (String) -> Unit,
    /** نص زر التأكيد بعد مراجعة الفرق: «حفظ» للملفات، ويغيّره من لا يكتب على الراوتر مباشرة. */
    @StringRes confirmLabel: Int = R.string.fm_save
) {
    val context = LocalContext.current
    val path = open.file.name
    val kind = FileRules.kindOf(open.file)
    val crlf = remember(open.text) { "\r\n" in open.text }
    val bom = remember(open.text) { open.text.startsWith(BOM) }
    val baseline = remember(open.text) { open.text.removePrefix(BOM).replace("\r\n", "\n") }
    fun encode(s: String) = (if (bom) BOM else "") + if (crlf) s.replace("\n", "\r\n") else s

    var value by remember(path) { mutableStateOf(TextFieldValue(baseline)) }
    val history = remember(path) { EditHistory() }
    var revision by remember { mutableIntStateOf(0) } // لتحديث أزرار التراجع
    val text = value.text
    val changed = open.editable && text != baseline

    val prefs = remember { context.getSharedPreferences("file_editor", Context.MODE_PRIVATE) }
    var wrap by remember { mutableStateOf(prefs.getBoolean("wrap", false)) }
    var numbers by remember { mutableStateOf(prefs.getBoolean("numbers", true)) }
    var fontSize by remember { mutableIntStateOf(prefs.getInt("font", 13)) }
    var locked by remember(path) { mutableStateOf(false) }
    val writable = open.editable && !locked

    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember(path) { mutableStateOf("") }
    var replacement by remember(path) { mutableStateOf("") }
    var options by remember { mutableStateOf(SearchOptions()) }
    var gotoLine by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf(false) }
    var table by remember(path) { mutableStateOf(open.rows.isNotEmpty()) }
    var onlyProblems by remember(path) { mutableStateOf(false) }

    fun current() = Edit(value.text, value.selection.start, value.selection.end)
    fun apply(next: Edit) {
        if (!writable) return
        history.record(current(), next, System.currentTimeMillis())
        value = TextFieldValue(next.text, TextRange(next.start, next.end))
        revision++
    }
    fun restore(e: Edit?) {
        if (e != null) value = TextFieldValue(e.text, TextRange(e.start, e.end))
        revision++
    }

    val starts = remember(text) { EditorOps.lineStarts(text) }
    val pattern = remember(query, options) { EditorOps.searchPattern(query, options) }
    val matches = remember(text, pattern, searching) { if (searching) EditorOps.matches(text, pattern) else emptyList() }
    var matchIndex by remember(query, options) { mutableIntStateOf(0) }
    val active = if (matches.isEmpty()) -1 else matchIndex.coerceIn(0, matches.lastIndex)

    // طلب تمرير إلى موضع (بحث / انتقال لسطر)
    var scrollTo by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var scrollCount by remember { mutableIntStateOf(0) }
    fun reveal(offset: Int) { scrollTo = offset to ++scrollCount }
    fun jump(step: Int) {
        if (matches.isEmpty()) return
        matchIndex = (active + step + matches.size) % matches.size
        val r = matches[matchIndex]
        value = value.copy(selection = TextRange(r.first, r.last + 1))
        reveal(r.first)
    }

    // ───── المسودة ─────
    var draft by remember(path) { mutableStateOf<String?>(null) }
    var draftChecked by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path) {
        val saved = withContext(Dispatchers.IO) { runCatching { draftFile(context, path).takeIf { open.editable && it.exists() }?.readText() }.getOrNull() }
        if (saved != null && saved != baseline) draft = saved else draftChecked = true
    }
    LaunchedEffect(text, baseline, draftChecked) {
        if (!draftChecked || !open.editable) return@LaunchedEffect
        delay(1_500)
        withContext(Dispatchers.IO) {
            runCatching { draftFile(context, path).let { if (text == baseline) it.delete() else it.writeText(text) } }
        }
    }

    // آخر حفظ بدأ من هذه الجلسة
    val openedAt = remember(path) { ops.maxOfOrNull { it.id } ?: 0L }
    val saving = ops.firstOrNull { it.id > openedAt && it.path == path && it.type == FileOpType.UPLOAD }

    val close = {
        if (changed) discard = true else { if (draftChecked) runCatching { draftFile(context, path).delete() }; onClose() }
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.systemBarsPadding().imePadding().onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.Z -> { restore(if (e.isShiftPressed) history.redo(current()) else history.undo(current())); true }
                        Key.Y -> { restore(history.redo(current())); true }
                        Key.F -> { searching = !searching; true }
                        Key.S -> { if (changed) review = true; true }
                        else -> false
                    }
                }
            ) {
                // ───── الشريط العلوي ─────
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    IconButton(onClick = close) { Icon(Icons.Default.Close, stringResource(R.string.fm_cancel)) }
                    Text((if (changed) "● " else "") + open.file.baseName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    if (writable) {
                        val canUndo = revision >= 0 && history.canUndo
                        val canRedo = revision >= 0 && history.canRedo
                        IconButton(onClick = { restore(history.undo(current())) }, enabled = canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.ed_undo)) }
                        IconButton(onClick = { restore(history.redo(current())) }, enabled = canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.ed_redo)) }
                    }
                    IconButton(onClick = { searching = !searching }) { Icon(Icons.Default.Search, stringResource(R.string.fm_find)) }
                    if (writable) IconButton(onClick = { review = true }, enabled = changed && saving?.active != true) { Icon(Icons.Default.Save, stringResource(R.string.fm_save)) }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null) }
                        DropdownMenu(menu, { menu = false }) {
                            val clipboard = LocalClipboardManager.current
                            @Composable
                            fun entry(label: Int, enabled: Boolean = true, checked: Boolean = false, action: () -> Unit) =
                                DropdownMenuItem(text = { Text((if (checked) "✓ " else "") + stringResource(label)) }, enabled = enabled, onClick = { menu = false; action() })
                            entry(R.string.ed_goto) { gotoLine = "" }
                            entry(R.string.ed_wrap, checked = wrap) { wrap = !wrap; prefs.edit().putBoolean("wrap", wrap).apply() }
                            entry(R.string.ed_numbers, checked = numbers) { numbers = !numbers; prefs.edit().putBoolean("numbers", numbers).apply() }
                            entry(R.string.ed_bigger, fontSize < 22) { fontSize++; prefs.edit().putInt("font", fontSize).apply() }
                            entry(R.string.ed_smaller, fontSize > 9) { fontSize--; prefs.edit().putInt("font", fontSize).apply() }
                            if (open.editable) entry(R.string.ed_read_only, checked = locked) { locked = !locked }
                            HorizontalDivider()
                            entry(R.string.ed_copy_all) { clipboard.setText(AnnotatedString(value.text)) }
                            if (writable) {
                                entry(R.string.ed_duplicate) { apply(EditorOps.duplicateLines(current())) }
                                entry(R.string.ed_delete_line) { apply(EditorOps.deleteLines(current())) }
                                entry(R.string.ed_move_up) { apply(EditorOps.moveLines(current(), up = true)) }
                                entry(R.string.ed_move_down) { apply(EditorOps.moveLines(current(), up = false)) }
                                entry(R.string.ed_revert, changed) { apply(Edit(baseline, 0)) }
                            }
                        }
                    }
                }

                // ───── حالة الحفظ والمسودة والتشخيص ─────
                if (saving?.active == true) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (saving?.state == FileOpState.FAILED) Note(stringResource(R.string.ed_save_failed, saving.error.orEmpty()), error = true)
                if (saving?.state == FileOpState.DONE && !changed) Note(stringResource(R.string.ed_saved))
                if (!open.editable && open.text.isNotEmpty()) Note(stringResource(R.string.ed_view_only))
                if (draft != null) Row(Modifier.padding(horizontal = Dimens.SpaceMD), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(stringResource(R.string.ed_draft_found), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { draft?.let { apply(Edit(it, 0)) }; draft = null; draftChecked = true }) { Text(stringResource(R.string.ed_restore)) }
                    TextButton(onClick = { runCatching { draftFile(context, path).delete() }; draft = null; draftChecked = true }) { Text(stringResource(R.string.ed_ignore)) }
                }
                if (kind == FileKind.SCRIPT) {
                    val line = remember(text) { FileRules.rscProblemLine(text) }
                    if (line == null) Note(stringResource(R.string.fm_rsc_ok))
                    else TextButton(onClick = { val at = EditorOps.offsetOfLine(starts, line); value = value.copy(selection = TextRange(at)); reveal(at) }) {
                        Text(stringResource(R.string.fm_rsc_problem, line), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (kind == FileKind.JSON && open.text.isNotEmpty()) {
                    var problem by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(text) {
                        delay(400)
                        problem = withContext(Dispatchers.Default) {
                            runCatching { Json.decodeFromString(JsonElement.serializer(), text) }.exceptionOrNull()?.message?.lineSequence()?.first()?.take(160)
                        }
                    }
                    Note(problem ?: stringResource(R.string.fm_json_ok), error = problem != null)
                }
                if (FileRules.isLog(open.file) && open.text.isNotEmpty()) {
                    val log = remember(baseline) { FileRules.analyzeLog(baseline) }
                    Row(Modifier.padding(horizontal = Dimens.SpaceMD), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(stringResource(R.string.fm_log_summary, log.total, log.errors, log.warnings), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        FilterChip(onlyProblems, { onlyProblems = !onlyProblems }, label = { Text(stringResource(R.string.fm_log_problems)) })
                    }
                    log.repeated.take(3).forEach { (line, count) -> Note("$count× $line") }
                }
                if (open.rows.isNotEmpty()) Row(Modifier.padding(horizontal = Dimens.SpaceMD)) {
                    FilterChip(table, { table = !table }, label = { Text(stringResource(R.string.ed_table)) })
                }

                // ───── البحث والاستبدال ─────
                if (searching) Column(Modifier.padding(horizontal = Dimens.SpaceMD)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        OutlinedTextField(
                            query, { query = it }, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(R.string.fm_find)) },
                            isError = query.isNotEmpty() && pattern == null,
                            suffix = { Text(if (matches.isEmpty()) "0" else "${active + 1}/${matches.size}") }
                        )
                        IconButton(onClick = { jump(-1) }) { Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.ed_previous)) }
                        IconButton(onClick = { jump(1) }) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.ed_next)) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        FilterChip(options.caseSensitive, { options = options.copy(caseSensitive = !options.caseSensitive) }, label = { Text("Aa") })
                        FilterChip(options.wholeWord, { options = options.copy(wholeWord = !options.wholeWord) }, label = { Text(stringResource(R.string.ed_word)) })
                        FilterChip(options.regex, { options = options.copy(regex = !options.regex) }, label = { Text(".*") })
                    }
                    if (writable) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        OutlinedTextField(replacement, { replacement = it }, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(R.string.fm_replace)) })
                        TextButton(onClick = {
                            val p = pattern ?: return@TextButton
                            if (active >= 0) EditorOps.replaceOne(value.text, p, matches[active].first, replacement, options)?.let { apply(it); reveal(it.start) }
                        }, enabled = active >= 0) { Text(stringResource(R.string.ed_replace_one)) }
                        TextButton(onClick = {
                            val p = pattern ?: return@TextButton
                            EditorOps.replaceAll(value.text, p, replacement, options)?.let { apply(Edit(it, minOf(value.selection.start, it.length))) }
                        }, enabled = matches.isNotEmpty()) { Text(stringResource(R.string.fm_replace_all)) }
                    }
                }
                HorizontalDivider()

                // ───── المحتوى ─────
                val content = Modifier.weight(1f).fillMaxWidth()
                when {
                    onlyProblems -> LazyColumn(content.padding(Dimens.SpaceMD)) {
                        items(text.lines().filter { FileRules.isErrorLine(it) || FileRules.isWarningLine(it) }) {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = if (FileRules.isErrorLine(it)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
                        }
                    }
                    open.entries.isNotEmpty() -> LazyColumn(content.padding(Dimens.SpaceMD)) { items(open.entries) { Text(it) } }
                    table && open.rows.isNotEmpty() -> Column(content.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                        open.rows.forEach { row ->
                            Row { row.forEach { Text(it, Modifier.width(120.dp).padding(Dimens.SpaceXS), maxLines = 2, overflow = TextOverflow.Ellipsis) } }
                        }
                    }
                    open.text.isEmpty() && !open.editable -> Box(content) { Text(stringResource(R.string.fm_binary), Modifier.padding(Dimens.SpaceLG)) }
                    else -> CodeArea(
                        value = value, readOnly = !writable, kind = kind, starts = starts, matches = matches, currentMatch = active,
                        wrap = wrap, numbers = numbers, fontSize = fontSize, scrollTo = scrollTo, modifier = content,
                        onChange = { new ->
                            if (new.text == value.text) value = new
                            else if (writable) {
                                val typed = Edit(new.text, new.selection.start, new.selection.end)
                                val smart = EditorOps.typed(current(), typed)
                                history.record(current(), smart, System.currentTimeMillis())
                                // نُبقي تركيب لوحة المفاتيح ما لم نعدّل النص بأنفسنا
                                value = if (smart == typed) new else TextFieldValue(smart.text, TextRange(smart.start, smart.end))
                                revision++
                            }
                        }
                    )
                }

                // ───── الإكمال والرموز وشريط الحالة ─────
                if (writable && !onlyProblems && !table) {
                    val words = remember(value.text, value.selection) { EditorOps.completions(current(), kind == FileKind.SCRIPT) }
                    if (words.isNotEmpty()) KeyRow(words) { apply(EditorOps.complete(current(), it)) }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        KeyRow(listOf("⇥", "⇤", "#", "/", "=", "\"", "[", "]", "{", "}", "(", ")", "$", ":", ";", "-", "_", ".", "\\", "!", "<", ">")) { key ->
                            when (key) {
                                "⇥" -> apply(EditorOps.indent(current()))
                                "⇤" -> apply(EditorOps.outdent(current()))
                                "#" -> apply(EditorOps.toggleComment(current()))
                                "\"", "[", "{", "(" -> apply(EditorOps.typed(current(), EditorOps.insert(current(), key)))
                                else -> apply(EditorOps.insert(current(), key))
                            }
                        }
                    }
                }
                if (open.text.isNotEmpty() || open.editable) {
                    val (line, column) = EditorOps.lineCol(starts, value.selection.end.coerceIn(0, text.length))
                    val selected = value.selection.max - value.selection.min
                    val bytes = remember(text) { encode(text).toByteArray(Charsets.UTF_8).size }
                    Text(
                        stringResource(R.string.ed_status, line, column, starts.size, bytes) +
                            (if (selected > 0) " · " + stringResource(R.string.ed_selected, selected) else "") +
                            " · UTF-8" + (if (bom) " BOM" else "") + if (crlf) " · CRLF" else " · LF",
                        Modifier.fillMaxWidth().padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceXS),
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    gotoLine?.let { input ->
        MgtikAlertDialog(
            onDismissRequest = { gotoLine = null },
            title = { Text(stringResource(R.string.ed_goto)) },
            text = { OutlinedTextField(input, { gotoLine = it.filter { c -> c.isDigit() }.take(6) }, singleLine = true, label = { Text("1 - ${starts.size}") }) },
            confirmButton = {
                TextButton(onClick = {
                    input.toIntOrNull()?.let { val at = EditorOps.offsetOfLine(starts, it); value = value.copy(selection = TextRange(at)); reveal(at) }
                    gotoLine = null
                }) { Text(stringResource(R.string.fm_ok)) }
            },
            dismissButton = { TextButton(onClick = { gotoLine = null }) { Text(stringResource(R.string.fm_cancel)) } }
        )
    }

    if (review) {
        val diff = remember(baseline, text) { EditorOps.diff(baseline, text) }
        MgtikAlertDialog(
            onDismissRequest = { review = false },
            title = { Text(stringResource(R.string.ed_review)) },
            text = {
                Column(Modifier.heightIn(max = 360.dp)) {
                    if (diff == null) Text(stringResource(R.string.ed_diff_too_big))
                    else {
                        Text(stringResource(R.string.ed_diff_summary, diff.count { it.kind == DiffKind.ADDED }, diff.count { it.kind == DiffKind.REMOVED }))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            LazyColumn {
                                items(diff) { d ->
                                    val color = when (d.kind) {
                                        DiffKind.ADDED -> MaterialTheme.colorScheme.primaryContainer
                                        DiffKind.REMOVED -> MaterialTheme.colorScheme.errorContainer
                                        DiffKind.SAME -> MaterialTheme.colorScheme.surface
                                    }
                                    val sign = when (d.kind) { DiffKind.ADDED -> "+"; DiffKind.REMOVED -> "-"; DiffKind.SAME -> " " }
                                    Text("$sign ${d.line}  ${d.text}", Modifier.fillMaxWidth().background(color), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { review = false; onSave(encode(value.text)) }) { Text(stringResource(confirmLabel)) } },
            dismissButton = { TextButton(onClick = { review = false }) { Text(stringResource(R.string.fm_cancel)) } }
        )
    }

    if (discard) MgtikAlertDialog(
        onDismissRequest = { discard = false },
        title = { Text(stringResource(R.string.fm_discard)) },
        confirmButton = { TextButton(onClick = { discard = false; runCatching { draftFile(context, path).delete() }; onClose() }) { Text(stringResource(R.string.fm_ok)) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.fm_cancel)) } }
    )
}

@Composable
private fun Note(text: String, error: Boolean = false) = Text(
    text, Modifier.padding(horizontal = Dimens.SpaceMD), maxLines = 2, overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.bodySmall, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
private fun KeyRow(keys: List<String>, onKey: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        keys.forEach { k -> TextButton(onClick = { onKey(k) }) { Text(k, fontFamily = FontFamily.Monospace, fontSize = 16.sp) } }
    }
}

/** حقل الكود: أرقام أسطر، التفاف اختياري، واتجاه LTR (اتجاه كل سطر حسب محتواه). */
@Composable
private fun CodeArea(
    value: TextFieldValue, readOnly: Boolean, kind: FileKind, starts: IntArray, matches: List<IntRange>, currentMatch: Int,
    wrap: Boolean, numbers: Boolean, fontSize: Int, scrollTo: Pair<Int, Int>?, modifier: Modifier, onChange: (TextFieldValue) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val colors = SyntaxColors(
        SpanStyle(color = scheme.outline), SpanStyle(color = scheme.primary), SpanStyle(color = scheme.tertiary),
        SpanStyle(color = scheme.secondary), SpanStyle(color = scheme.error),
        SpanStyle(background = scheme.secondaryContainer), SpanStyle(background = scheme.tertiaryContainer)
    )
    val transformation = remember(kind, colors, matches, currentMatch) { CodeColors(kind, colors, matches, currentMatch) }
    val style = TextStyle(color = scheme.onSurface, fontFamily = FontFamily.Monospace, fontSize = fontSize.sp, lineHeight = (fontSize + 6).sp, textDirection = TextDirection.Content)
    val numberStyle = style.copy(color = scheme.outline, textDirection = TextDirection.Ltr)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val measurer = rememberTextMeasurer()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier) {
            val density = LocalDensity.current
            val fullWidth = maxWidth
            val fullHeight = maxHeight
            val viewport = constraints.maxHeight
            val viewportWidth = constraints.maxWidth
            val gutter = if (numbers) with(density) { (fontSize * 0.65f).sp.toDp() } * starts.size.toString().length + 12.dp else 0.dp

            LaunchedEffect(scrollTo) {
                val target = scrollTo?.first ?: return@LaunchedEffect
                delay(50) // انتظار تخطيط النص بعد التعديل
                val l = layout ?: return@LaunchedEffect
                val offset = target.coerceIn(0, l.layoutInput.text.length)
                val line = l.getLineForOffset(offset)
                vertical.animateScrollTo((l.getLineTop(line).toInt() - viewport / 3).coerceAtLeast(0))
                if (!wrap) horizontal.animateScrollTo((l.getHorizontalPosition(offset, true).toInt() - viewportWidth / 2).coerceAtLeast(0))
            }

            Row(Modifier.fillMaxSize().verticalScroll(vertical)) {
                if (numbers) {
                    val height = with(density) { maxOf(layout?.size?.height ?: 0, viewport).toDp() }
                    Box(
                        Modifier.width(gutter).height(height).background(scheme.surfaceVariant).drawBehind {
                            val l = layout ?: return@drawBehind
                            val length = l.layoutInput.text.length
                            val top = vertical.value.toFloat()
                            // تُرسم الأسطر الظاهرة وحدها
                            val first = starts.binarySearch(l.getLineStart(l.getLineForVerticalPosition(top))).let { if (it >= 0) it else -it - 2 }
                            for (i in first.coerceAtLeast(0) until starts.size) {
                                if (starts[i] > length) break
                                val y = l.getLineTop(l.getLineForOffset(starts[i]))
                                if (y > top + viewport) break
                                val label = measurer.measure((i + 1).toString(), numberStyle)
                                drawText(label, topLeft = Offset(size.width - label.size.width - 4.dp.toPx(), y))
                            }
                        }
                    )
                }
                Box(if (wrap) Modifier.weight(1f) else Modifier.weight(1f).horizontalScroll(horizontal)) {
                    val minWidth = (fullWidth - gutter).coerceAtLeast(0.dp)
                    BasicTextField(
                        value = value, onValueChange = onChange, readOnly = readOnly, textStyle = style,
                        cursorBrush = SolidColor(scheme.primary), visualTransformation = transformation,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                        onTextLayout = { layout = it },
                        modifier = (if (wrap) Modifier.fillMaxWidth() else Modifier.widthIn(min = minWidth))
                            .heightIn(min = fullHeight).padding(horizontal = 6.dp)
                    )
                }
            }
        }
    }
}
