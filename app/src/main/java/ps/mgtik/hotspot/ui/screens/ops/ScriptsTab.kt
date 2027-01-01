@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens.ops

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.local.entity.RouterScriptEntity
import ps.mgtik.hotspot.domain.scripts.ScriptRules
import ps.mgtik.hotspot.domain.scripts.ScriptSyncState
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.ScriptForm
import ps.mgtik.hotspot.ui.viewmodel.ScriptLibraryViewModel
import ps.mgtik.hotspot.ui.viewmodel.ScriptPage
import java.text.DateFormat
import java.util.Date

private enum class ScriptSort(@StringRes val label: Int) { UPDATED(R.string.lib_sort_updated), CREATED(R.string.lib_sort_created), NAME(R.string.lib_sort_name) }

private fun time(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

/** تبويب السكربتات: قائمة ← تفاصيل ← محرر. القائمة المحلية تعمل دون اتصال. */
@Composable
internal fun ScriptsTab(vm: ScriptLibraryViewModel = hiltViewModel()) {
    val loaded by vm.scripts.collectAsState()
    val page by vm.page.collectAsState()
    var tools by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.sync() }
    val all = loaded.orEmpty()
    val open = all.firstOrNull { it.localId == page.openId }

    Column(Modifier.fillMaxSize()) {
        if (page.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        page.message?.let { res ->
            Text(
                listOfNotNull(stringResource(res), page.detail).joinToString("\n"),
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceXS)
            )
        }
        val form = page.form
        when {
            form != null -> ScriptEditorPage(form, page, all, vm)
            open != null -> ScriptDetails(open, page, vm)
            else -> ScriptList(loaded == null, all, page, vm, onTools = { tools = true })
        }
    }
    // القوالب والجدولة: المحرر القائم كما هو
    if (tools) ScriptsDialog(onDismiss = { tools = false; vm.sync() })
}

@Composable
private fun StateLabel(state: String) {
    val s = ScriptSyncState.entries.firstOrNull { it.name == state } ?: ScriptSyncState.DRAFT
    val color = when (s) {
        ScriptSyncState.SYNCED -> MaterialTheme.colorScheme.primary
        ScriptSyncState.CONFLICT, ScriptSyncState.MISSING -> MaterialTheme.colorScheme.error
        ScriptSyncState.DRAFT -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.tertiary
    }
    Text(stringResource(stateRes(s)), color = color, style = MaterialTheme.typography.labelMedium)
}

@StringRes
private fun stateRes(s: ScriptSyncState) = when (s) {
    ScriptSyncState.DRAFT -> R.string.lib_st_draft
    ScriptSyncState.SYNCED -> R.string.lib_st_synced
    ScriptSyncState.LOCAL_CHANGED -> R.string.lib_st_local
    ScriptSyncState.ROUTER_CHANGED -> R.string.lib_st_router
    ScriptSyncState.CONFLICT -> R.string.lib_st_conflict
    ScriptSyncState.MISSING -> R.string.lib_st_missing
}

@StringRes
private fun actionRes(a: String) = when (a) {
    "CREATED" -> R.string.lib_h_created
    "EDITED" -> R.string.lib_h_edited
    "PUBLISHED" -> R.string.lib_h_published
    "PULLED" -> R.string.lib_h_pulled
    "IMPORTED" -> R.string.lib_h_imported
    "RENAMED" -> R.string.lib_h_renamed
    else -> R.string.lib_h_lost
}

@Composable
private fun ScriptList(loading: Boolean, all: List<RouterScriptEntity>, page: ScriptPage, vm: ScriptLibraryViewModel, onTools: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var state by rememberSaveable { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var origin by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(ScriptSort.UPDATED) }
    val clipboard = LocalClipboardManager.current
    val here = all.filter { page.routerKey == null || it.routerKey.isEmpty() || it.routerKey == page.routerKey }
    val shown = here.filter { s ->
        (state == null || s.state == state) && (category == null || s.category == category) && (origin == null || s.origin == origin) &&
            (query.isBlank() || listOf(s.localName, s.routerName, s.description, s.category, s.tags, s.content).any { it.contains(query.trim(), true) })
    }.let { list ->
        when (sort) {
            ScriptSort.UPDATED -> list.sortedByDescending { it.updatedAt }
            ScriptSort.CREATED -> list.sortedByDescending { it.createdAt }
            ScriptSort.NAME -> list.sortedBy { it.localName.lowercase() }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Button(onClick = { vm.edit(ScriptForm()) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(Dimens.SpaceXS)); Text(stringResource(R.string.ops_sc_new))
                }
                OutlinedButton(onClick = onTools) { Text(stringResource(R.string.lib_tools)) }
                IconButton(onClick = vm::sync, enabled = !page.busy) { Icon(Icons.Default.Sync, stringResource(R.string.lib_sync)) }
            }
        }
        item {
            OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.lib_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                ScriptSyncState.entries.filter { s -> here.any { it.state == s.name } }.forEach { s ->
                    FilterChip(state == s.name, { state = if (state == s.name) null else s.name }, { Text(stringResource(stateRes(s))) })
                }
                listOf("APP" to R.string.lib_origin_app, "ROUTER" to R.string.lib_origin_router).forEach { (k, label) ->
                    FilterChip(origin == k, { origin = if (origin == k) null else k }, { Text(stringResource(label)) })
                }
                here.map { it.category }.filter { it.isNotBlank() }.distinct().sorted().forEach { c ->
                    FilterChip(category == c, { category = if (category == c) null else c }, { Text(c) })
                }
                AssistChip(onClick = { sort = ScriptSort.entries[(sort.ordinal + 1) % ScriptSort.entries.size] }, label = { Text(stringResource(sort.label)) })
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (shown.isEmpty()) item { Text(stringResource(if (here.isEmpty()) R.string.ops_sc_empty else R.string.lib_no_match)) }
        items(shown, key = { it.localId }) { s ->
            Card(onClick = { vm.open(s.localId) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.localName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(s.routerName.ifBlank { "—" }, style = MaterialTheme.typography.labelSmall, fontFamily = MgtikMono)
                        }
                        IconButton(onClick = { clipboard.setText(AnnotatedString(s.content)) }) { Icon(Icons.Default.ContentCopy, stringResource(R.string.lib_copy)) }
                        IconButton(onClick = { vm.edit(ScriptForm.of(s)) }) { Icon(Icons.Default.Edit, stringResource(R.string.hotspot_action_edit)) }
                    }
                    if (s.description.isNotBlank()) Text(s.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val meta = listOf(s.category, s.tags).filter { it.isNotBlank() }.joinToString(" · ")
                    if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelSmall)
                    Text(stringResource(R.string.lib_dates_fmt, time(s.createdAt), time(s.updatedAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        StateLabel(s.state)
                        Text(stringResource(if (s.origin == "APP") R.string.lib_origin_app else R.string.lib_origin_router), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

private enum class ScriptAsk(@StringRes val title: Int) {
    PUBLISH(R.string.lib_c_publish), OVERWRITE(R.string.lib_c_overwrite), PULL(R.string.lib_c_pull),
    RUN(R.string.ops_sc_confirm_run), DELETE_ROUTER(R.string.ops_sc_confirm_delete), DELETE_LOCAL(R.string.lib_c_delete_local)
}

@Composable
private fun ScriptDetails(s: RouterScriptEntity, page: ScriptPage, vm: ScriptLibraryViewModel) {
    BackHandler { vm.open(null) }
    val history by remember(s.localId) { vm.history(s.localId) }.collectAsState(emptyList())
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var confirm by remember { mutableStateOf<ScriptAsk?>(null) }
    var shownVersion by remember { mutableStateOf<String?>(null) }
    val state = s.state
    val unlinked = state == "DRAFT" || state == "MISSING"
    val diverged = state == "CONFLICT" || state == "ROUTER_CHANGED"

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.open(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
            Text(s.localName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { clipboard.setText(AnnotatedString(s.content)) }) { Icon(Icons.Default.ContentCopy, stringResource(R.string.lib_copy)) }
            IconButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s.content)
                context.startActivity(Intent.createChooser(send, s.localName))
            }) { Icon(Icons.Default.Share, stringResource(R.string.lib_share)) }
            IconButton(onClick = { vm.edit(ScriptForm.of(s)) }) { Icon(Icons.Default.Edit, stringResource(R.string.hotspot_action_edit)) }
        }
        StateLabel(state)
        listOf(
            R.string.lib_router_name to s.routerName, R.string.ops_sc_field_description to s.description, R.string.lib_category to s.category,
            R.string.lib_tags to s.tags, R.string.lib_notes to s.notes, R.string.lib_created to time(s.createdAt), R.string.lib_updated to time(s.updatedAt),
            R.string.lib_checked to (s.checkedAt?.let(::time) ?: ""), R.string.lib_router_id to s.routerId.orEmpty(),
            R.string.lib_hash to (s.baseHash?.take(12) ?: ""), R.string.lib_local_id to s.localId
        ).filter { it.second.isNotBlank() }.forEach { (label, value) -> Text(stringResource(label) + ": " + value, style = MaterialTheme.typography.bodySmall) }

        Text(stringResource(R.string.lib_local_content), style = MaterialTheme.typography.titleSmall)
        CodeBox(s.content)
        if (diverged) {
            Text(stringResource(R.string.lib_router_content), style = MaterialTheme.typography.titleSmall)
            CodeBox(s.routerContent.orEmpty())
            OutlinedButton(onClick = { confirm = ScriptAsk.PULL }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.lib_take_router)) }
            OutlinedButton(onClick = { confirm = ScriptAsk.OVERWRITE }, enabled = !page.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.lib_keep_local)) }
        }
        Text(stringResource(R.string.lib_save_vs_run), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        if (state == "LOCAL_CHANGED" || unlinked) Button(
            onClick = { confirm = ScriptAsk.PUBLISH }, enabled = !page.busy && ScriptRules.validName(s.routerName) && s.content.isNotBlank(), modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.lib_publish)) }
        if (state == "SYNCED") Button(onClick = { confirm = ScriptAsk.RUN }, enabled = !page.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_sc_run)) }
        TextButton(onClick = { confirm = if (unlinked) ScriptAsk.DELETE_LOCAL else ScriptAsk.DELETE_ROUTER }, enabled = !page.busy) {
            Text(stringResource(if (unlinked) R.string.lib_delete_local else R.string.ops_sc_delete), color = MaterialTheme.colorScheme.error)
        }

        if (history.isNotEmpty()) Text(stringResource(R.string.lib_history), style = MaterialTheme.typography.titleSmall)
        history.forEach { h ->
            TextButton(onClick = { shownVersion = h.content }, enabled = h.content.isNotEmpty()) {
                Text(stringResource(actionRes(h.action)) + " · " + time(h.at))
            }
        }
    }

    shownVersion?.let { old ->
        AlertDialog(
            onDismissRequest = { shownVersion = null }, title = { Text(stringResource(R.string.lib_previous)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { CodeBox(old) } },
            confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(old)); shownVersion = null }) { Text(stringResource(R.string.lib_copy)) } }
        )
    }
    confirm?.let { c ->
        val code = if (c == ScriptAsk.PULL) s.routerContent.orEmpty() else s.content
        AlertDialog(
            onDismissRequest = { confirm = null }, title = { Text(stringResource(c.title)) },
            text = { if (c != ScriptAsk.DELETE_LOCAL && c != ScriptAsk.DELETE_ROUTER && ScriptRules.dangers(code).isNotEmpty()) Text(stringResource(R.string.lib_danger), color = MaterialTheme.colorScheme.error) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    when (c) {
                        ScriptAsk.PUBLISH -> vm.publish(s.localId)
                        ScriptAsk.OVERWRITE -> vm.publish(s.localId, force = true)
                        ScriptAsk.PULL -> vm.takeRouterVersion(s.localId)
                        ScriptAsk.RUN -> vm.run(s.localId)
                        ScriptAsk.DELETE_ROUTER -> vm.deleteFromRouter(s.localId)
                        ScriptAsk.DELETE_LOCAL -> vm.deleteLocal(s.localId)
                    }
                }) { Text(stringResource(R.string.ops_sc_yes)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.ops_term_confirm_cancel)) } }
        )
    }
}

@Composable
private fun CodeBox(code: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        SelectionContainer {
            Text(code.ifEmpty { "—" }, Modifier.padding(Dimens.SpaceMD), style = TextStyle(fontFamily = MgtikMono, textDirection = TextDirection.Ltr))
        }
    }
}

@Composable
private fun ScriptEditorPage(f: ScriptForm, page: ScriptPage, all: List<RouterScriptEntity>, vm: ScriptLibraryViewModel) {
    var discard by remember { mutableStateOf(false) }
    var publish by remember { mutableStateOf(false) }
    val leave: () -> Unit = { if (f == page.initialForm) { vm.closeEditor() } else { discard = true } }
    BackHandler(onBack = leave)
    val nameError = f.routerName.isNotEmpty() && !f.linked && !ScriptRules.validName(f.routerName)
    val canSave = f.localName.isNotBlank() && !nameError
    val canPublish = canSave && f.content.isNotBlank() && (f.linked || ScriptRules.validName(f.routerName))

    @Composable
    fun field(value: String, label: Int, onChange: (String) -> Unit, enabled: Boolean = true, error: Boolean = false) =
        OutlinedTextField(value, onChange, label = { Text(stringResource(label)) }, enabled = enabled, isError = error, singleLine = true, modifier = Modifier.fillMaxWidth())

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
            Text(stringResource(R.string.ops_sc_editor_title), style = MaterialTheme.typography.titleMedium)
        }
        field(f.localName, R.string.lib_local_name, { vm.change(f.copy(localName = it)) })
        field(f.routerName, R.string.lib_router_name, { vm.change(f.copy(routerName = it)) }, enabled = !f.linked, error = nameError)
        ScriptCodeField(f.localId ?: "new", f.routerName.ifBlank { f.localName }, f.content) { vm.change(f.copy(content = it)) }
        field(f.description, R.string.ops_sc_field_description, { vm.change(f.copy(description = it)) })
        field(f.category, R.string.lib_category, { vm.change(f.copy(category = it)) })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            all.map { it.category }.filter { it.isNotBlank() && it != f.category }.distinct().forEach { c ->
                SuggestionChip(onClick = { vm.change(f.copy(category = c)) }, label = { Text(c) })
            }
        }
        field(f.tags, R.string.lib_tags, { vm.change(f.copy(tags = it)) })
        OutlinedTextField(f.notes, { vm.change(f.copy(notes = it)) }, label = { Text(stringResource(R.string.lib_notes)) }, minLines = 2, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.lib_save_vs_run), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Button(onClick = { vm.save(publish = false) }, enabled = canSave && !page.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.lib_save_local)) }
        OutlinedButton(onClick = { publish = true }, enabled = canPublish && !page.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.lib_save_publish)) }
    }

    if (discard) AlertDialog(
        onDismissRequest = { discard = false }, title = { Text(stringResource(R.string.lib_c_discard)) },
        confirmButton = { TextButton(onClick = { discard = false; vm.closeEditor() }) { Text(stringResource(R.string.ops_sc_yes)) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.ops_term_confirm_cancel)) } }
    )
    if (publish) AlertDialog(
        onDismissRequest = { publish = false }, title = { Text(stringResource(R.string.lib_c_publish)) },
        text = { if (ScriptRules.dangers(f.content).isNotEmpty()) Text(stringResource(R.string.lib_danger), color = MaterialTheme.colorScheme.error) },
        confirmButton = { TextButton(onClick = { publish = false; vm.save(publish = true) }) { Text(stringResource(R.string.ops_sc_yes)) } },
        dismissButton = { TextButton(onClick = { publish = false }) { Text(stringResource(R.string.ops_term_confirm_cancel)) } }
    )
}
