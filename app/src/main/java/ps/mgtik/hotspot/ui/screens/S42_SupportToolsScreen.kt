package ps.mgtik.hotspot.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.support.ImportMode
import ps.mgtik.hotspot.data.support.ReplyCategory
import ps.mgtik.hotspot.data.support.ReplyTemplate
import ps.mgtik.hotspot.domain.support.TopicDef
import ps.mgtik.hotspot.domain.support.TemplateEngine
import ps.mgtik.hotspot.domain.support.VariantKind
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.SupportToolsViewModel

/**
 * S42 - أدوات الدعم الفني: القوالب (إنشاء/تعديل/نسخ/حذف/تصنيف/استيراد/تصدير)، الإحصائيات المحلية، والإعدادات والنسخ الاحتياطي.
 * كل البيانات محلية (MgtikCoreDatabase)، ولا تُرسل شيئاً إلى Firestore.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S42_SupportToolsScreen(viewModel: SupportToolsViewModel, onBack: () -> Unit, onOpenFiles: () -> Unit = {}, initialTab: Int = 0) {
    val ui by viewModel.ui.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val notice = ui.notice?.let { n -> stringResource(n.resId, *n.args.toTypedArray()) }
    LaunchedEffect(notice) { if (notice != null) { snackbar.showSnackbar(notice); viewModel.consumeNotice() } }
    var tab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 2)) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(when (tab) { 0 -> R.string.drawer_item_templates; 1 -> R.string.drawer_item_customer_logs; else -> R.string.crm_tools })) },
                actions = { androidx.compose.material3.TextButton(onClick = onOpenFiles) { Text(stringResource(R.string.fm_cleanup_entry)) } },
                navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), onClick = onBack) }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            TabRow(selectedTabIndex = tab) {
                listOf(R.string.drawer_item_templates, R.string.drawer_item_customer_logs, R.string.crm_tab_settings).forEachIndexed { i, res ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(res)) })
                }
            }
            when (tab) {
                0 -> TemplatesTab(ui, viewModel)
                1 -> StatsTab(ui, viewModel)
                else -> SettingsTab(ui, viewModel)
            }
        }
    }
}

// ───────────────────────────── القوالب ─────────────────────────────

@Composable
private fun TemplatesTab(ui: ps.mgtik.hotspot.ui.viewmodel.ToolsUiState, vm: SupportToolsViewModel) {
    val lib = ui.library
    var editing by remember { mutableStateOf<ReplyTemplate?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ReplyTemplate?>(null) }
    var showCategories by remember { mutableStateOf(false) }
    var showTopics by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) vm.exportTemplatesTo(uri) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) pendingImport = uri }

    Column(Modifier.fillMaxSize().padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            MgtikButton(text = stringResource(R.string.crm_new_template), onClick = { creating = true }, enabled = lib != null)
            MgtikButton(text = stringResource(R.string.crm_categories), onClick = { showCategories = true }, enabled = lib != null, style = MgtikButtonStyle.Secondary)
            MgtikButton(text = stringResource(R.string.crm_topics_manage), onClick = { showTopics = true }, enabled = lib != null, style = MgtikButtonStyle.Secondary)
            MgtikButton(text = stringResource(R.string.crm_export), onClick = { exportLauncher.launch("mgtik-reply-templates.json") }, style = MgtikButtonStyle.Secondary)
            MgtikButton(text = stringResource(R.string.crm_import), onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }, style = MgtikButtonStyle.Secondary)
            MgtikButton(text = stringResource(R.string.crm_tpl_restore_defaults), onClick = vm::restoreDefaultTemplates, style = MgtikButtonStyle.Secondary)
        }
        if (lib == null) { CircularProgressIndicator(); return@Column }
        if (lib.templates.isEmpty()) Text(stringResource(R.string.crm_templates_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            lib.categories.forEach { cat ->
                val inCat = lib.templates.filter { it.categoryId == cat.id }
                if (inCat.isNotEmpty()) {
                    item(key = "cat_${cat.id}") { Text(cat.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = Dimens.SpaceSM)) }
                    items(inCat, key = { it.id }) { t -> TemplateRow(t, lib.useCounts[t.id] ?: 0, onEdit = { editing = t }, onDup = { vm.duplicateTemplate(t.id) }, onDelete = { deleting = t }, onFav = { vm.setFavorite(t.id, !t.favorite) }) }
                }
            }
        }
    }

    if (creating && lib != null) {
        TemplateEditor(null, lib.categories, lib.topics, vm, onDismiss = { creating = false })
    }
    editing?.let { t -> lib?.let { TemplateEditor(t, it.categories, it.topics, vm, onDismiss = { editing = null }) } }
    deleting?.let { t ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.crm_delete_template_fmt, t.title)) },
            text = { Text(stringResource(R.string.crm_delete_template_body)) },
            confirmButton = { MgtikButton(text = stringResource(R.string.crm_delete), onClick = { vm.deleteTemplate(t.id); deleting = null }, style = MgtikButtonStyle.Danger) },
            dismissButton = { MgtikButton(text = stringResource(R.string.crm_cancel), onClick = { deleting = null }, style = MgtikButtonStyle.Text) }
        )
    }
    if (showCategories && lib != null) CategoriesDialog(lib.categories, vm) { showCategories = false }
    if (showTopics && lib != null) TopicsDialog(lib.topics, vm) { showTopics = false }
    pendingImport?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.crm_import)) },
            text = { Text(stringResource(R.string.crm_import_mode_body)) },
            confirmButton = { MgtikButton(text = stringResource(R.string.crm_import_keep), onClick = { vm.importTemplatesFrom(uri, ImportMode.KEEP_EXISTING); pendingImport = null }, style = MgtikButtonStyle.Primary) },
            dismissButton = { MgtikButton(text = stringResource(R.string.crm_import_overwrite), onClick = { vm.importTemplatesFrom(uri, ImportMode.OVERWRITE); pendingImport = null }, style = MgtikButtonStyle.Secondary) }
        )
    }
}

@Composable
private fun TemplateRow(t: ReplyTemplate, uses: Int, onEdit: () -> Unit, onDup: () -> Unit, onDelete: () -> Unit, onFav: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
        Row(Modifier.padding(start = Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(t.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.crm_template_meta_fmt, t.variants.size, uses),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            MgtikIconButton(icon = if (t.favorite) Icons.Default.Star else Icons.Outlined.StarBorder, contentDescription = stringResource(R.string.crm_filter_fav), onClick = onFav, style = if (t.favorite) MgtikIconButtonStyle.Selected else MgtikIconButtonStyle.Neutral)
            MgtikIconButton(icon = Icons.Default.ContentCopy, contentDescription = stringResource(R.string.crm_duplicate), onClick = onDup)
            MgtikIconButton(icon = Icons.Default.Delete, contentDescription = stringResource(R.string.crm_delete), onClick = onDelete, style = MgtikIconButtonStyle.Danger)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TemplateEditor(initial: ReplyTemplate?, categories: List<ReplyCategory>, topicDefs: List<TopicDef>, vm: SupportToolsViewModel, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var categoryId by remember { mutableStateOf(initial?.categoryId ?: categories.firstOrNull()?.id ?: ps.mgtik.hotspot.data.support.TemplateRepository.GENERAL_ID) }
    var topics by remember { mutableStateOf(initial?.topics ?: emptySet()) }
    var favorite by remember { mutableStateOf(initial?.favorite ?: false) }
    val bodies = remember { mutableStateMapOf<String, String>().apply { initial?.variants?.let { putAll(it) } } }
    var kind by remember { mutableStateOf(initial?.variants?.keys?.firstOrNull() ?: VariantKind.STANDARD) }
    var catMenu by remember { mutableStateOf(false) }
    val body = bodies[kind].orEmpty()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(if (initial == null) R.string.crm_new_template else R.string.crm_edit_template), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            MgtikTextField(value = title, onValueChange = { title = it.take(120) }, singleLine = true, label = stringResource(R.string.crm_template_title), modifier = Modifier.fillMaxWidth())
            Box {
                MgtikButton(text = categories.firstOrNull { it.id == categoryId }?.name ?: stringResource(R.string.crm_category_general), onClick = { catMenu = true }, style = MgtikButtonStyle.Secondary)
                DropdownMenu(expanded = catMenu, onDismissRequest = { catMenu = false }) {
                    categories.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, onClick = { categoryId = c.id; catMenu = false }) }
                }
            }
            Text(stringResource(R.string.crm_topics_link), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                topicDefs.forEach { t ->
                    FilterChip(selected = t.code in topics, onClick = { topics = if (t.code in topics) topics - t.code else topics + t.code }, label = { Text(t.label) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.crm_filter_fav), Modifier.weight(1f))
                Switch(checked = favorite, onCheckedChange = { favorite = it })
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                VariantKind.ALL.forEach { k ->
                    FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(VariantKind.label(k) + if (bodies[k].isNullOrBlank()) "" else " ●") })
                }
            }
            MgtikTextField(value = body, onValueChange = { bodies[kind] = it.take(4000) }, label = stringResource(R.string.crm_template_body), modifier = Modifier.fillMaxWidth(), singleLine = false, minLines = 5)
            Text(stringResource(R.string.crm_insert_variable), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                TemplateEngine.CATALOG.forEach { (key, label) ->
                    AssistChip(onClick = { bodies[kind] = (body + "{{" + key + "}}").take(4000) }, label = { Text(label) })
                }
            }
            Text(stringResource(R.string.crm_tpl_syntax_title), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                TemplateEngine.FLAGS.forEach { (key, label) ->
                    AssistChip(onClick = { bodies[kind] = (body + "{{#if $key}}…{{#else}}…{{/if}}").take(4000) }, label = { Text("إذا: $label") })
                }
                AssistChip(onClick = { bodies[kind] = (body + "{{#pick}}صيغة أولى||صيغة ثانية{{/pick}}").take(4000) }, label = { Text("تنويع الصياغة") })
                AssistChip(onClick = { bodies[kind] = (body + "{{customer_name|عزيزي العميل}}").take(4000) }, label = { Text("قيمة افتراضية") })
            }
            val problems = bodies.values.sumOf { TemplateEngine.validate(it).size }
            if (bodies.values.any { it.isNotBlank() }) Text(
                if (problems == 0) stringResource(R.string.crm_tpl_syntax_ok) else stringResource(R.string.crm_tpl_syntax_bad, problems),
                style = MaterialTheme.typography.bodySmall, color = if (problems == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            if (TemplateEngine.usesSensitive(body)) Text(stringResource(R.string.crm_sensitive_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (body.isNotBlank()) {
                Text(stringResource(R.string.crm_preview), style = MaterialTheme.typography.labelLarge)
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        TemplateEngine.render(body, TemplateEngine.CATALOG.mapValues { "‹${it.value}›" }).text,
                        Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            MgtikButton(
                text = stringResource(R.string.crm_save),
                onClick = {
                    val variants = bodies.filterValues { it.isNotBlank() }
                    vm.saveTemplate(ReplyTemplate(initial?.id ?: vm.newTemplateId(), categoryId, title, topics, favorite, variants, 0L))
                    onDismiss()
                },
                enabled = title.isNotBlank() && bodies.values.any { it.isNotBlank() } && problems == 0,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun CategoriesDialog(categories: List<ReplyCategory>, vm: SupportToolsViewModel, onDismiss: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<ReplyCategory?>(null) }
    var renameText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.crm_categories)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                categories.forEachIndexed { i, c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (renaming?.id == c.id) {
                            MgtikTextField(value = renameText, onValueChange = { renameText = it.take(120) }, label = stringResource(R.string.crm_category_general), singleLine = true, modifier = Modifier.weight(1f))
                            MgtikButton(text = stringResource(R.string.crm_save), onClick = { vm.renameCategory(c.id, renameText); renaming = null }, enabled = renameText.isNotBlank(), style = MgtikButtonStyle.Text)
                        } else {
                            Text(c.name, Modifier.weight(1f))
                            MgtikIconButton(icon = Icons.Default.ArrowUpward, contentDescription = null, onClick = { vm.moveCategory(c.id, up = true) }, enabled = i > 0)
                            MgtikIconButton(icon = Icons.Default.ArrowDownward, contentDescription = null, onClick = { vm.moveCategory(c.id, up = false) }, enabled = i < categories.lastIndex)
                            MgtikIconButton(icon = Icons.Default.Edit, contentDescription = stringResource(R.string.crm_edit), onClick = { renaming = c; renameText = c.name })
                            if (c.id != ps.mgtik.hotspot.data.support.TemplateRepository.GENERAL_ID) MgtikIconButton(icon = Icons.Default.Delete, contentDescription = stringResource(R.string.crm_delete), onClick = { vm.deleteCategory(c.id) }, style = MgtikIconButtonStyle.Danger)
                        }
                    }
                }
                Text(stringResource(R.string.crm_category_delete_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MgtikTextField(value = newName, onValueChange = { newName = it.take(120) }, singleLine = true, label = stringResource(R.string.crm_category_new), modifier = Modifier.weight(1f))
                    MgtikButton(text = stringResource(R.string.crm_add), onClick = { vm.addCategory(newName); newName = "" }, enabled = newName.isNotBlank(), style = MgtikButtonStyle.Text)
                }
            }
        },
        confirmButton = { MgtikButton(text = stringResource(R.string.crm_close), onClick = onDismiss, style = MgtikButtonStyle.Text) }
    )
}

/** إدارة أنواع المشكلات: إضافة/تعديل الاسم والكلمات المفتاحية/ترتيب/حذف؛ يسري فوراً على الاقتراح وقوائم الاختيار والقوالب. */
@Composable
private fun TopicsDialog(topics: List<TopicDef>, vm: SupportToolsViewModel, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<TopicDef?>(null) }
    var creating by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.crm_topics_manage)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                if (topics.isEmpty()) Text(stringResource(R.string.crm_topics_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                topics.forEachIndexed { i, t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.label, Modifier.weight(1f).clickable { editing = t }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        MgtikIconButton(icon = Icons.Default.ArrowUpward, contentDescription = null, onClick = { vm.moveTopic(t.code, up = true) }, enabled = i > 0)
                        MgtikIconButton(icon = Icons.Default.ArrowDownward, contentDescription = null, onClick = { vm.moveTopic(t.code, up = false) }, enabled = i < topics.lastIndex)
                        MgtikIconButton(icon = Icons.Default.Edit, contentDescription = stringResource(R.string.crm_edit), onClick = { editing = t })
                        MgtikIconButton(icon = Icons.Default.Delete, contentDescription = stringResource(R.string.crm_delete), onClick = { vm.deleteTopic(t.code) }, style = MgtikIconButtonStyle.Danger)
                    }
                }
                Text(stringResource(R.string.crm_topic_delete_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MgtikButton(text = stringResource(R.string.crm_topic_new), onClick = { creating = true }, style = MgtikButtonStyle.Text)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.crm_close)) } }
    )
    if (creating) TopicEditDialog(null, onDismiss = { creating = false }) { label, kw -> vm.addTopic(label, kw) }
    editing?.let { t -> TopicEditDialog(t, onDismiss = { editing = null }) { label, kw -> vm.updateTopic(t.code, label, kw) } }
}

@Composable
private fun TopicEditDialog(initial: TopicDef?, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var keywords by remember { mutableStateOf(initial?.keywords?.joinToString("، ").orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.crm_topic_new else R.string.crm_topic_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                MgtikTextField(value = label, onValueChange = { label = it.take(60) }, singleLine = true, label = stringResource(R.string.crm_topic_name), modifier = Modifier.fillMaxWidth())
                MgtikTextField(value = keywords, onValueChange = { keywords = it.take(2000) }, label = stringResource(R.string.crm_topic_keywords), singleLine = false, minLines = 3, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { MgtikButton(text = stringResource(R.string.crm_save), onClick = { onSave(label, keywords); onDismiss() }, enabled = label.isNotBlank()) },
        dismissButton = { MgtikButton(text = stringResource(R.string.crm_cancel), onClick = onDismiss, style = MgtikButtonStyle.Text) }
    )
}

// ───────────────────────────── الإحصائيات ─────────────────────────────

@Composable
private fun StatsTab(ui: ps.mgtik.hotspot.ui.viewmodel.ToolsUiState, vm: SupportToolsViewModel) {
    val s = ui.stats
    Column(Modifier.fillMaxSize().padding(Dimens.ScreenHorizontalPadding).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            listOf(7 to R.string.crm_range_7, 30 to R.string.crm_range_30, 90 to R.string.crm_range_90, null to R.string.crm_range_all).forEach { (days, res) ->
                FilterChip(selected = ui.statsDays == days, onClick = { vm.loadStats(days) }, label = { Text(stringResource(res)) })
            }
        }
        Text(stringResource(R.string.crm_stats_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s == null) { CircularProgressIndicator(); return@Column }
        StatLine(R.string.crm_stat_replies, s.replies.toString())
        StatLine(R.string.crm_stat_handled, s.handledTickets.toString())
        StatLine(R.string.crm_stat_bulk_sent, s.bulkSent.toString())
        StatLine(R.string.crm_stat_bulk_failed, s.bulkFailed.toString())
        StatLine(R.string.crm_stat_avg_response, s.avgResponseMs?.let { formatDurationShort(it) } ?: stringResource(R.string.crm_no_data))
        Text(stringResource(R.string.crm_stat_top_templates), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Dimens.SpaceSM))
        if (s.topTemplates.isEmpty()) Text(stringResource(R.string.crm_no_data), color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.topTemplates.forEach { (id, c) -> Text("• ${ui.library?.templates?.firstOrNull { it.id == id }?.title ?: id} — $c") }
        Text(stringResource(R.string.crm_stat_top_topics), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Dimens.SpaceSM))
        if (s.topTopics.isEmpty()) Text(stringResource(R.string.crm_no_data), color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.topTopics.forEach { (code, c) -> Text("• ${ui.library?.topics?.firstOrNull { it.code == code }?.label ?: code} — $c") }
    }
}

@Composable
private fun StatLine(labelRes: Int, value: String) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(labelRes), Modifier.weight(1f))
            Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun formatDurationShort(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600; val m = (totalSec % 3600) / 60; val sec = totalSec % 60
    return when {
        h > 0 -> stringResource(R.string.crm_dur_h_m_fmt, h, m)
        m > 0 -> stringResource(R.string.crm_dur_m_s_fmt, m, sec)
        else -> stringResource(R.string.crm_dur_s_fmt, sec)
    }
}

// ───────────────────────────── الإعدادات والنسخ ─────────────────────────────

@Composable
private fun SettingsTab(ui: ps.mgtik.hotspot.ui.viewmodel.ToolsUiState, vm: SupportToolsViewModel) {
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) vm.exportBackupTo(uri) }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) pendingRestore = uri }

    Column(Modifier.fillMaxSize().padding(Dimens.ScreenHorizontalPadding).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        // إعدادات سلوك الدعم (رمز الدولة، اسم الموظف، الضغط على اسم المستخدم، مصدر المتغيرات) انتقلت إلى الإعدادات ← الدعم الفني
        Text(stringResource(R.string.crm_settings_moved), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        HorizontalDivider(Modifier.padding(vertical = Dimens.SpaceSM))
        Text(stringResource(R.string.crm_backfill_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.crm_backfill_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(if (ui.backfillDone) R.string.crm_backfill_status_done else R.string.crm_backfill_status_pending), fontWeight = FontWeight.SemiBold)
        MgtikButton(text = stringResource(R.string.crm_backfill_run), onClick = vm::runBackfill, enabled = !ui.busy, style = MgtikButtonStyle.Secondary)

        HorizontalDivider(Modifier.padding(vertical = Dimens.SpaceSM))
        Text(stringResource(R.string.crm_backup_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.crm_backup_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            MgtikButton(text = stringResource(R.string.crm_backup_export), onClick = { backupLauncher.launch("mgtik-support-backup.json") }, enabled = !ui.busy)
            MgtikButton(text = stringResource(R.string.crm_backup_restore), onClick = { restoreLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }, enabled = !ui.busy, style = MgtikButtonStyle.Secondary)
        }
    }
    pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text(stringResource(R.string.crm_backup_restore)) },
            text = { Text(stringResource(R.string.crm_restore_confirm_body)) },
            confirmButton = { MgtikButton(text = stringResource(R.string.crm_backup_restore), onClick = { vm.restoreBackupFrom(uri); pendingRestore = null }) },
            dismissButton = { MgtikButton(text = stringResource(R.string.crm_cancel), onClick = { pendingRestore = null }, style = MgtikButtonStyle.Text) }
        )
    }
}