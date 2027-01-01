@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.files.FileOp
import ps.mgtik.hotspot.data.files.FileOpState
import ps.mgtik.hotspot.data.files.FileOpType
import ps.mgtik.hotspot.data.files.FileTask
import ps.mgtik.hotspot.domain.files.*
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikSearchField
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.FileManagerViewModel
import ps.mgtik.hotspot.ui.viewmodel.FilesUiState
import ps.mgtik.hotspot.ui.viewmodel.OpenFile
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

private enum class Tab(val title: Int) { HOME(R.string.fm_tab_home), EXPLORER(R.string.fm_tab_explorer), REVIEW(R.string.fm_tab_review), OPS(R.string.fm_tab_ops), SCHEDULE(R.string.fm_tab_schedule) }

private enum class NameAction { NEW_FILE, NEW_FOLDER, RENAME, MOVE, COPY }

/** مدير ملفات الراوتر: الملخص، المستكشف، التنظيف والمراجعة، مركز العمليات. */
@Composable
fun S48_FileManagerScreen(onBack: () -> Unit, onOpenBackups: () -> Unit, viewModel: FileManagerViewModel = hiltViewModel()) {
    val s by viewModel.ui.collectAsState()
    val ops by viewModel.operations.collectAsState()
    var tab by rememberSaveable { mutableStateOf(if (ps.mgtik.hotspot.ui.navigation.FilesTabHint.consume()) Tab.REVIEW else Tab.HOME) }
    var confirmDelete by remember { mutableStateOf<List<RouterFile>>(emptyList()) }
    var nameAction by remember { mutableStateOf<Pair<NameAction, RouterFile?>?>(null) }
    var overwrite by remember { mutableStateOf<Pair<List<android.net.Uri>, List<String>>?>(null) }
    var downloading by remember { mutableStateOf<RouterFile?>(null) }
    val connected = s.connection == RouterConnectionState.CONNECTED

    val saveOne = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val f = downloading
        if (uri != null && f != null) viewModel.downloadTo(f, uri)
        downloading = null
    }
    val saveMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) viewModel.downloadToFolder(s.selectedFiles, uri) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val existing = viewModel.existingNames(uris)
            if (existing.isEmpty()) viewModel.upload(uris, overwrite = false) else overwrite = uris to existing
        }
    }
    val download: (RouterFile) -> Unit = { downloading = it; saveOne.launch(it.baseName) }

    BackHandler(enabled = tab == Tab.EXPLORER && s.dir.isNotEmpty()) { viewModel.openDir(s.dir.substringBeforeLast('/', "")) }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = {
                Column {
                    Text(stringResource(R.string.fm_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.fm_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.fm_back), onClick = onBack) },
            actions = {
                if (connected) Badge(stringResource(R.string.fm_connected), MaterialTheme.colorScheme.primaryContainer)
                MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = stringResource(R.string.fm_refresh), onClick = viewModel::refresh, enabled = connected && !s.loading)
            }
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 0.dp) {
                Tab.entries.forEach { t -> androidx.compose.material3.Tab(selected = t == tab, onClick = { tab = t }, text = { Text(stringResource(t.title)) }) }
            }
            if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!connected) Row(Modifier.padding(Dimens.SpaceLG), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.fm_offline), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                MgtikButton(stringResource(R.string.fm_retry), viewModel::retryConnection, style = MgtikButtonStyle.Text)
            }
            s.error?.let {
                Row(Modifier.padding(horizontal = Dimens.SpaceLG), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    MgtikIconButton(icon = Icons.Default.Close, contentDescription = null, onClick = viewModel::clearError)
                }
            }
            when (tab) {
                Tab.HOME -> Home(
                    s, ops, connected, go = { tab = it },
                    onUpload = { picker.launch(arrayOf("*/*")) },
                    onAnalyze = { viewModel.findDuplicates(); tab = Tab.REVIEW }
                )
                Tab.EXPLORER -> Explorer(
                    s, viewModel, connected, onUpload = { picker.launch(arrayOf("*/*")) }, onDownload = download,
                    onDownloadMany = { saveMany.launch(null) }, onDelete = { confirmDelete = it }, onName = { a, f -> nameAction = a to f },
                    onBackups = onOpenBackups
                )
                Tab.REVIEW -> Review(s, connected, viewModel::findDuplicates, onDelete = { confirmDelete = it })
                Tab.OPS -> Operations(ops, viewModel::cancel, viewModel::retry)
                Tab.SCHEDULE -> Schedule(s, viewModel)
            }
        }
    }

    if (confirmDelete.isNotEmpty()) MgtikAlertDialog(
        onDismissRequest = { confirmDelete = emptyList() },
        title = { Text(stringResource(R.string.fm_delete_title, confirmDelete.size)) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                if (confirmDelete.any { FileRules.isProtected(it) }) Text(stringResource(R.string.fm_delete_protected), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                confirmDelete.forEach { f ->
                    if (!f.isDirectory) Text("${f.name}  ·  ${size(f.size)}")
                    else {
                        val tree = FileRules.treeOf(s.all, f.name)
                        Text(f.name + "/  ·  " + stringResource(R.string.fm_folder_contents, tree.size, size(tree.sumOf { it.size ?: 0L })))
                    }
                }
            }
        },
        confirmButton = { MgtikButton(stringResource(R.string.fm_delete), { if (tab == Tab.REVIEW) viewModel.cleanup(confirmDelete) else viewModel.delete(confirmDelete); confirmDelete = emptyList(); tab = Tab.OPS }, style = MgtikButtonStyle.Danger) },
        dismissButton = { MgtikButton(stringResource(R.string.fm_cancel), { confirmDelete = emptyList() }, style = MgtikButtonStyle.Text) }
    )

    overwrite?.let { (uris, names) ->
        MgtikAlertDialog(
            onDismissRequest = { overwrite = null },
            title = { Text(stringResource(R.string.fm_overwrite_title)) },
            text = { Text(names.joinToString("\n")) },
            confirmButton = { MgtikButton(stringResource(R.string.fm_overwrite), { viewModel.upload(uris, overwrite = true); overwrite = null }) },
            dismissButton = { MgtikButton(stringResource(R.string.fm_cancel), { overwrite = null }, style = MgtikButtonStyle.Text) }
        )
    }

    nameAction?.let { (action, file) ->
        var value by remember(action, file) { mutableStateOf(if (action == NameAction.RENAME) file!!.baseName else "") }
        val title = when (action) {
            NameAction.NEW_FILE -> R.string.fm_new_file
            NameAction.NEW_FOLDER -> R.string.fm_new_folder
            NameAction.RENAME -> R.string.fm_rename
            NameAction.MOVE -> R.string.fm_move
            NameAction.COPY -> R.string.fm_copy
        }
        MgtikAlertDialog(
            onDismissRequest = { nameAction = null },
            title = { Text(stringResource(title)) },
            text = {
                Column {
                    MgtikTextField(value, { value = it }, label = stringResource(if (action == NameAction.MOVE || action == NameAction.COPY) R.string.fm_target_dir else R.string.fm_name))
                    if (action == NameAction.RENAME || action == NameAction.MOVE || action == NameAction.NEW_FOLDER) {
                        Text(stringResource(R.string.fm_unverified), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                MgtikButton(stringResource(R.string.fm_ok), {
                    when (action) {
                        NameAction.NEW_FILE -> viewModel.createTextFile(value)
                        NameAction.NEW_FOLDER -> viewModel.createFolder(value)
                        NameAction.RENAME -> viewModel.rename(file!!, value)
                        NameAction.MOVE -> viewModel.transferSelected(value, move = true)
                        NameAction.COPY -> viewModel.transferSelected(value, move = false)
                    }
                    nameAction = null
                })
            },
            dismissButton = { MgtikButton(stringResource(R.string.fm_cancel), { nameAction = null }, style = MgtikButtonStyle.Text) }
        )
    }

    s.open?.let { open -> FileEditor(open, ops, onClose = viewModel::closeFile, onSave = { viewModel.save(open, it) }) }
}

@Composable
private fun size(bytes: Long?): String = bytes?.let { Formatter.formatShortFileSize(LocalContext.current, it) } ?: "—"

/** وقت الراوتر يُعرض كما هو (محور ساعته). */
private fun date(seconds: Long?): String = seconds?.let {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(it * 1000))
} ?: ""

private fun icon(f: RouterFile) = when (FileRules.kindOf(f)) {
    FileKind.FOLDER -> Icons.Default.Folder
    FileKind.BACKUP, FileKind.ZIP -> Icons.Default.Archive
    FileKind.SCRIPT, FileKind.WEB -> Icons.Default.Code
    else -> Icons.Default.Description
}

@Composable
private fun Section(title: Int, content: @Composable ColumnScope.() -> Unit) {
    ps.mgtik.hotspot.ui.designsystem.MgtikCard {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Line(start: String, end: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(start, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(end, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Surface(color = color, shape = RoundedCornerShape(50)) {
        Text(text, Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceXS), style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun IconTile(image: ImageVector, tint: Color = MaterialTheme.colorScheme.primary) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.size(48.dp)) {
        Box(contentAlignment = Alignment.Center) { Icon(image, null, tint = tint) }
    }
}

@Composable
private fun StatCard(image: ImageVector, value: Int, label: Int, modifier: Modifier, tint: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    ps.mgtik.hotspot.ui.designsystem.MgtikCard(modifier = modifier, onClick = onClick) {
        Icon(image, null, tint = tint)
        Text(value.toString(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun QuickAction(image: ImageVector, label: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(56.dp), shape = RoundedCornerShape(16.dp)) { Icon(image, null) }
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Insight(image: ImageVector, tint: Color, title: Int, body: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(image, null, tint = tint) },
        headlineContent = { Text(stringResource(title), fontWeight = FontWeight.Bold) },
        supportingContent = { Text(body) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) }
    )
}

@Composable
private fun StorageOverview(s: FilesUiState) {
    val free = s.info?.freeBytes
    val total = s.info?.totalBytes
    ps.mgtik.hotspot.ui.designsystem.MgtikCard {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.fm_storage), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (free != null && total != null && total > 0) {
                val percent = (free * 100 / total).toInt()
                val color = if (percent < 15) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Text("$percent%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = color)
                    Text(stringResource(R.string.fm_free_space), Modifier.padding(bottom = Dimens.SpaceSM), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LinearProgressIndicator(progress = { 1f - free.toFloat() / total }, Modifier.fillMaxWidth().height(10.dp), color = color)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.fm_used) + ": " + size(total - free), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.fm_free) + ": " + size(free), style = MaterialTheme.typography.bodySmall)
                }
            } else Text(stringResource(R.string.fm_unknown))
            if (s.history.size > 1) {
                val change = s.history.last().freeBytes - s.history.first().freeBytes
                Line(stringResource(R.string.fm_change, s.history.size), (if (change < 0) "-" else "+") + size(kotlin.math.abs(change)))
            }
        }
    }
}

@Composable
private fun Home(
    s: FilesUiState, ops: List<FileOp>, connected: Boolean, go: (Tab) -> Unit,
    onUpload: () -> Unit, onAnalyze: () -> Unit
) {
    val review = s.all.count { FileRules.needsReview(it) }
    val backups = s.all.count { FileRules.kindOf(it) == FileKind.BACKUP || FileRules.kindOf(it) == FileKind.SCRIPT }
    LazyColumn(contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        item { StorageOverview(s) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    StatCard(Icons.Default.ContentCopy, s.all.count { !it.isDirectory }, R.string.fm_files_count, Modifier.weight(1f)) { go(Tab.EXPLORER) }
                    StatCard(Icons.Default.Folder, s.all.count { it.isDirectory }, R.string.fm_folders_count, Modifier.weight(1f)) { go(Tab.EXPLORER) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    StatCard(Icons.Default.PendingActions, review, R.string.fm_review_count, Modifier.weight(1f), MaterialTheme.colorScheme.tertiary) { go(Tab.REVIEW) }
                    StatCard(Icons.Default.SwapHoriz, ops.count { it.active }, R.string.fm_active_ops, Modifier.weight(1f)) { go(Tab.OPS) }
                }
            }
        }
        item { Text(stringResource(R.string.fm_quick), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        item {
            Row(Modifier.fillMaxWidth()) {
                QuickAction(Icons.Default.FolderOpen, R.string.fm_explore, true, Modifier.weight(1f)) { go(Tab.EXPLORER) }
                QuickAction(Icons.Default.Upload, R.string.fm_upload, connected, Modifier.weight(1f), onUpload)
                QuickAction(Icons.Default.Download, R.string.fm_download, connected, Modifier.weight(1f)) { go(Tab.EXPLORER) }
                QuickAction(Icons.AutoMirrored.Filled.ManageSearch, R.string.fm_analyze, connected, Modifier.weight(1f), onAnalyze)
            }
        }
        if (review > 0 || backups > 0) item {
            Section(R.string.fm_insights) {
                if (review > 0) Insight(Icons.Default.Warning, MaterialTheme.colorScheme.tertiary, R.string.fm_review_count, stringResource(R.string.fm_insight_review, review)) { go(Tab.REVIEW) }
                if (backups > 0) Insight(Icons.Default.TaskAlt, MaterialTheme.colorScheme.primary, R.string.fm_backups, stringResource(R.string.fm_insight_backups, backups)) { go(Tab.EXPLORER) }
            }
        }
        if (ops.isNotEmpty()) item {
            Section(R.string.fm_activity) {
                ops.take(3).forEach { op -> Line(op.path, stringResource(opType(op.type)) + " · " + stringResource(opState(op.state))) }
                TextButton(onClick = { go(Tab.OPS) }) { Text(stringResource(R.string.fm_show_all)) }
            }
        }
        item { Section(R.string.fm_largest) { FileRules.largest(s.all).forEach { Line(it.name, size(it.size)) } } }
        item { Section(R.string.fm_recent) { FileRules.recent(s.all).forEach { Line(it.name, date(it.timeSeconds)) } } }
    }
}

@Composable
private fun Explorer(
    s: FilesUiState, vm: FileManagerViewModel, connected: Boolean, onUpload: () -> Unit, onDownload: (RouterFile) -> Unit,
    onDownloadMany: () -> Unit, onDelete: (List<RouterFile>) -> Unit, onName: (NameAction, RouterFile?) -> Unit, onBackups: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var menuFor by remember { mutableStateOf<String?>(null) }
    var propertiesOf by remember { mutableStateOf<RouterFile?>(null) }
    propertiesOf?.let { PropertiesDialog(it, s.all, onClose = { propertiesOf = null }) }
    Column(Modifier.fillMaxSize()) {
        MgtikSearchField(s.query, vm::query, stringResource(R.string.fm_search), Modifier.padding(horizontal = Dimens.SpaceLG))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Dimens.SpaceLG), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            FileSort.entries.forEach { sort ->
                MgtikFilterChip(s.sort == sort, { vm.sort(sort) }, label = stringResource(when (sort) { FileSort.NAME -> R.string.fm_sort_name; FileSort.SIZE -> R.string.fm_sort_size; FileSort.DATE -> R.string.fm_sort_date }))
            }
            FileKind.entries.filter { k -> s.all.any { FileRules.kindOf(it) == k } }.forEach { k ->
                MgtikFilterChip(s.kind == k, { vm.filter(if (s.kind == k) null else k) }, label = k.name.lowercase())
            }
        }
        MgtikCard(Modifier.fillMaxWidth().padding(horizontal = Dimens.SpaceLG, vertical = Dimens.SpaceXS)) {
            Row(Modifier.padding(Dimens.SpaceXS), verticalAlignment = Alignment.CenterVertically) {
                if (s.dir.isNotEmpty()) MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.fm_back), onClick = { vm.openDir(s.dir.substringBeforeLast('/', "")) })
                else Icon(Icons.Default.Storage, null, Modifier.padding(Dimens.SpaceMD))
                Text("/" + s.dir, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                MgtikIconButton(icon = Icons.Default.UploadFile, contentDescription = stringResource(R.string.fm_upload), onClick = onUpload, enabled = connected)
                MgtikIconButton(icon = Icons.AutoMirrored.Filled.NoteAdd, contentDescription = stringResource(R.string.fm_new_file), onClick = { onName(NameAction.NEW_FILE, null) }, enabled = connected)
                MgtikIconButton(icon = Icons.Default.CreateNewFolder, contentDescription = stringResource(R.string.fm_new_folder), onClick = { onName(NameAction.NEW_FOLDER, null) }, enabled = connected)
            }
        }
        val visible = s.visible
        if (visible.isEmpty() && !s.loading) Text(stringResource(R.string.fm_empty), Modifier.padding(Dimens.SpaceLG))
        Text(stringResource(R.string.fm_item_count, visible.size), Modifier.padding(horizontal = Dimens.SpaceLG), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(visible, key = { it.name }) { f ->
                ListItem(
                    modifier = Modifier.combinedClickable(
                        onClick = { if (s.selected.isNotEmpty()) vm.toggle(f.name) else if (f.isDirectory) vm.openDir(f.name) else vm.open(f) },
                        onLongClick = { menuFor = f.name }
                    ),
                    leadingContent = {
                        if (s.selected.isNotEmpty()) Checkbox(f.name in s.selected, { vm.toggle(f.name) }) else IconTile(icon(f))
                    },
                    headlineContent = { Text(if (s.query.isBlank() && s.kind == null) f.baseName else f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        val owner = FileRules.moduleOf(f)?.let { stringResource(moduleName(it)) }
                        val note = if (FileRules.isProtected(f)) stringResource(R.string.fm_protected) else if (FileRules.needsReview(f)) stringResource(R.string.fm_review) else owner
                        Text(listOfNotNull(if (f.isDirectory) null else size(f.size), date(f.timeSeconds).ifEmpty { null }, note).joinToString(" · "))
                    },
                    trailingContent = {
                        Box {
                            MgtikIconButton(icon = Icons.Default.MoreVert, contentDescription = null, onClick = { menuFor = f.name })
                            DropdownMenu(menuFor == f.name, { menuFor = null }) {
                                @Composable
                                fun entry(label: Int, enabled: Boolean = true, action: () -> Unit) =
                                    DropdownMenuItem(text = { Text(stringResource(label)) }, enabled = enabled, onClick = { menuFor = null; action() })
                                if (!f.isDirectory) {
                                    entry(R.string.fm_open, connected) { vm.open(f) }
                                    entry(R.string.fm_download, connected) { onDownload(f) }
                                }
                                if (FileRules.kindOf(f).let { it == FileKind.BACKUP || it == FileKind.SCRIPT }) entry(R.string.fm_open_backups) { onBackups() }
                                entry(R.string.fm_select) { vm.toggle(f.name) }
                                entry(R.string.fm_copy_path) { clipboard.setText(AnnotatedString(f.name)) }
                                if (f.type != "disk") {
                                    entry(R.string.fm_copy, connected) { vm.selectOnly(f.name); onName(NameAction.COPY, null) }
                                    if (!FileRules.isProtected(f)) entry(R.string.fm_move, connected) { vm.selectOnly(f.name); onName(NameAction.MOVE, null) }
                                }
                                if (!FileRules.isProtected(f)) entry(R.string.fm_rename, connected) { onName(NameAction.RENAME, f) }
                                entry(R.string.fm_delete, connected && f.type != "disk") { onDelete(listOf(f)) }
                                entry(R.string.fm_properties) { propertiesOf = f }
                            }
                        }
                    }
                )
                HorizontalDivider()
            }
        }
        // شريط الإجراءات المتعددة أسفل القائمة
        if (s.selected.isNotEmpty()) Surface(tonalElevation = 3.dp, shadowElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.SpaceSM)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.fm_selected, s.selected.size), Modifier.weight(1f).padding(start = Dimens.SpaceSM))
                    TextButton(onClick = vm::selectAll) { Text(stringResource(R.string.fm_select_all)) }
                    TextButton(onClick = vm::clearSelection) { Text(stringResource(R.string.fm_clear)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    MgtikIconButton(icon = Icons.Default.Download, contentDescription = stringResource(R.string.fm_download), onClick = onDownloadMany, enabled = connected)
                    MgtikIconButton(icon = Icons.Default.ContentCopy, contentDescription = stringResource(R.string.fm_copy), onClick = { onName(NameAction.COPY, null) }, enabled = connected)
                    MgtikIconButton(icon = Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = stringResource(R.string.fm_move), onClick = { onName(NameAction.MOVE, null) }, enabled = connected)
                    MgtikIconButton(icon = Icons.Default.Delete, contentDescription = stringResource(R.string.fm_delete), onClick = { onDelete(s.selectedFiles) }, enabled = connected, style = MgtikIconButtonStyle.Danger)
                }
            }
        }
    }
}

@Composable
private fun Review(s: FilesUiState, connected: Boolean, onFindDuplicates: () -> Unit, onDelete: (List<RouterFile>) -> Unit) {
    // «الآن» بساعة الراوتر، لا بساعة الهاتف
    val now = s.info?.routerNowSeconds
    val candidates = if (now == null) emptyList() else FileRules.cleanupCandidates(s.all, now, s.hashes)
    LazyColumn(contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        item {
            Section(R.string.fm_candidates) {
                Text(stringResource(R.string.fm_candidates_hint), style = MaterialTheme.typography.bodySmall)
                if (now == null) Text(stringResource(R.string.fm_no_clock))
                else if (candidates.isEmpty()) Text(stringResource(R.string.fm_none))
                candidates.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.file.name)
                            Text(
                                size(c.file.size) + " · " + stringResource(when (c.reason) {
                                    CleanupReason.TEMPORARY -> R.string.fm_reason_temp
                                    CleanupReason.OLD_BACKUP -> R.string.fm_reason_old_backup
                                    CleanupReason.DUPLICATE -> R.string.fm_reason_duplicate
                                }), style = MaterialTheme.typography.bodySmall
                            )
                        }
                        MgtikIconButton(icon = Icons.Default.Delete, contentDescription = stringResource(R.string.fm_delete), onClick = { onDelete(listOf(c.file)) }, enabled = connected, style = MgtikIconButtonStyle.Danger)
                    }
                }
            }
        }
        item {
            Section(R.string.fm_duplicates) {
                Button(onClick = onFindDuplicates, enabled = connected) { Text(stringResource(R.string.fm_find_duplicates)) }
                FileRules.confirmedDuplicates(s.all, s.hashes).forEach { g -> Text(g.joinToString("\n") { it.name }); HorizontalDivider() }
            }
        }
        item { Section(R.string.fm_similar) { FileRules.similarNameGroups(s.all).take(10).forEach { g -> Text(g.joinToString("\n") { it.name }); HorizontalDivider() } } }
        item {
            Section(R.string.fm_old_files) {
                val old = if (now == null) emptyList() else FileRules.oldFiles(s.all, now)
                if (old.isEmpty()) Text(stringResource(R.string.fm_none))
                old.forEach { Line(it.name, date(it.timeSeconds)) }
            }
        }
        item { Section(R.string.fm_unknown_files) { s.all.filter { FileRules.needsReview(it) }.forEach { Line(it.name, size(it.size)) } } }
    }
}

@Composable
private fun Operations(ops: List<FileOp>, onCancel: (Long) -> Unit, onRetry: (Long) -> Unit) {
    if (ops.isEmpty()) Text(stringResource(R.string.fm_no_ops), Modifier.padding(Dimens.SpaceLG))
    LazyColumn(contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        items(ops, key = { it.id }) { op ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(op.path, fontWeight = FontWeight.Bold)
                            Text(stringResource(opType(op.type)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Badge(
                            stringResource(opState(op.state)), when (op.state) {
                                FileOpState.DONE -> MaterialTheme.colorScheme.primaryContainer
                                FileOpState.FAILED -> MaterialTheme.colorScheme.errorContainer
                                FileOpState.RUNNING -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.tertiaryContainer
                            }
                        )
                    }
                    if (op.state == FileOpState.RUNNING && op.total > 0) Text("${(op.done * 100 / op.total).coerceIn(0, 100)}%", style = MaterialTheme.typography.labelSmall)
                    if (op.state == FileOpState.RUNNING) {
                        if (op.total > 0) LinearProgressIndicator(progress = { (op.done.toFloat() / op.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    op.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (op.active && !op.external) TextButton(onClick = { onCancel(op.id) }) { Text(stringResource(R.string.fm_cancel)) }
                    else if (op.state != FileOpState.DONE && op.retryable) TextButton(onClick = { onRetry(op.id) }) { Text(stringResource(R.string.fm_retry)) }
                }
            }
        }
    }
}

private fun moduleName(m: FileModule) = when (m) {
    FileModule.BACKUP -> R.string.fm_backups
    FileModule.USER_MANAGER -> R.string.fm_module_um
    FileModule.WEB_LOGIN -> R.string.fm_module_web
    FileModule.SUPPORT -> R.string.fm_module_support
    FileModule.DIAGNOSTICS -> R.string.fm_module_diag
}

@Composable
private fun Schedule(s: FilesUiState, vm: FileManagerViewModel) {
    LaunchedEffect(Unit) { vm.reloadSaved() }
    LazyColumn(contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        item {
            Section(R.string.fm_tab_schedule) {
                Text(stringResource(R.string.fm_schedule_hint), style = MaterialTheme.typography.bodySmall)
                FileTask.entries.forEach { task ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(when (task) {
                            FileTask.STORAGE -> R.string.fm_daily_check
                            FileTask.SAVE_BACKUPS -> R.string.fm_task_backups
                            FileTask.ARCHIVE_LOGS -> R.string.fm_task_logs
                            FileTask.CLEAN_TEMP -> R.string.fm_task_temp
                            FileTask.DUPLICATES -> R.string.fm_task_duplicates
                        }), Modifier.weight(1f))
                        Switch(task in s.tasks, { vm.setTask(task, it) })
                    }
                }
            }
        }
        item {
            Section(R.string.fm_router_schedule) {
                Text(stringResource(R.string.fm_router_schedule_hint), style = MaterialTheme.typography.bodySmall)
                RouterSchedule.entries.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (r == RouterSchedule.SPACE_ALERT) R.string.fm_router_space else R.string.fm_router_log), Modifier.weight(1f))
                        Switch(r in s.routerSchedules, { vm.setRouterSchedule(r, it) }, enabled = s.connection == RouterConnectionState.CONNECTED)
                    }
                }
            }
        }
        item {
            Section(R.string.fm_saved_copies) {
                if (s.saved.isEmpty()) Text(stringResource(R.string.fm_none))
                s.saved.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(f.name.substringAfter('_'), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        MgtikIconButton(icon = Icons.Default.Share, contentDescription = stringResource(R.string.fm_share), onClick = { vm.share(f) })
                    }
                }
            }
        }
        item {
            Section(R.string.fm_module_support) {
                Text(stringResource(R.string.fm_report_hint), style = MaterialTheme.typography.bodySmall)
                Button(onClick = vm::supportReport, enabled = s.all.isNotEmpty()) { Text(stringResource(R.string.fm_report)) }
            }
        }
    }
}

private fun opType(t: FileOpType) = when (t) {
    FileOpType.DOWNLOAD -> R.string.fm_download
    FileOpType.UPLOAD -> R.string.fm_upload
    FileOpType.DELETE -> R.string.fm_delete
    FileOpType.RENAME -> R.string.fm_rename
    FileOpType.COPY -> R.string.fm_copy
    FileOpType.MKDIR -> R.string.fm_new_folder
    FileOpType.ANALYZE -> R.string.fm_analyze
}

private fun opState(s: FileOpState) = when (s) {
    FileOpState.PENDING -> R.string.fm_state_pending
    FileOpState.RUNNING -> R.string.fm_state_running
    FileOpState.DONE -> R.string.fm_state_done
    FileOpState.FAILED -> R.string.fm_state_failed
    FileOpState.CANCELLED -> R.string.fm_state_cancelled
}

/** خصائص ملف أو مجلد من قائمة `/file` المقروءة؛ لا تقرأ محتوى. النص قابل للتحديد والنسخ. */
@Composable
private fun PropertiesDialog(f: RouterFile, all: List<RouterFile>, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val stats = remember(f, all) { if (f.isDirectory) FileRules.folderStats(all, f.name) else null }
    val bytes = stats?.bytes ?: f.size
    val rows = buildList {
        add(R.string.fm_name to f.baseName)
        add(R.string.fm_prop_path to "/" + f.name)
        add(R.string.fm_prop_parent to "/" + f.parent)
        add(R.string.fm_prop_type to f.type.ifEmpty { "—" })
        add(R.string.fm_prop_size to size(bytes) + (bytes?.let { " ($it B)" } ?: ""))
        stats?.let { st ->
            add(R.string.fm_files_count to st.files.toString())
            add(R.string.fm_folders_count to st.folders.toString())
            st.largest?.let { add(R.string.fm_prop_largest to it.name.removePrefix(f.name + "/") + " · " + size(it.size)) }
            st.newestSeconds?.let { add(R.string.fm_prop_newest to date(it)) }
        }
        add(R.string.fm_prop_date to date(f.timeSeconds).ifEmpty { "—" })
        FileRules.moduleOf(f)?.let { add(R.string.fm_prop_module to stringResource(moduleName(it))) }
        add(R.string.fm_prop_protected to stringResource(if (FileRules.isProtected(f)) R.string.fm_yes else R.string.fm_no))
    }
    MgtikAlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.fm_properties)) },
        text = {
            SelectionContainer {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    rows.forEach { (label, value) ->
                        Column {
                            Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.fm_ok)) } },
        dismissButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(f.name)) }) { Text(stringResource(R.string.fm_copy_path)) } }
    )
}
