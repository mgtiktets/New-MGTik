package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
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
import ps.mgtik.hotspot.data.support.ReplyTemplate
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.support.TemplateEngine
import ps.mgtik.hotspot.domain.support.TemplateSearch
import ps.mgtik.hotspot.domain.support.TicketLifecycle
import ps.mgtik.hotspot.domain.support.VariantKind
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.formatIsoDateTime
import ps.mgtik.hotspot.ui.viewmodel.ComposeState
import ps.mgtik.hotspot.ui.viewmodel.WorkspaceSheet
import ps.mgtik.hotspot.ui.viewmodel.WorkspaceUiState

/** إجراءات ملف العميل (تُمرَّر من الـ ViewModel). */
internal class CustomerActions(
    val setName: (String) -> Unit,
    val setRating: (Int?) -> Unit,
    val saveNote: (String?, String) -> Unit,
    val deleteNote: (String) -> Unit,
    val addTag: (String) -> Unit,
    val removeTag: (String) -> Unit,
    val linkUser: (String) -> Unit,
    val unlinkUser: () -> Unit,
    val deleteCustomer: () -> Unit
)

/** اسم النوع من قائمة الأنواع الحالية (بيانات المستخدم)؛ null إن حُذف النوع أو لم يُحدَّد. */
private fun WorkspaceUiState.topicLabel(code: String?): String? = library?.topics?.firstOrNull { it.code == code }?.label

/** بطاقة العميل في مساحة العمل: مختصرة افتراضياً، وتتوسع لعرض الملف والسجل والملاحظات والوسوم. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CustomerCard(
    ui: WorkspaceUiState,
    ticket: SupportTicket,
    onOpenTicket: (String) -> Unit,
    onOpenUser: (String) -> Unit,
    actions: CustomerActions
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var showAllHistory by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val card = ui.card
    val key = ui.customerKey

    Surface(shape = RoundedCornerShape(Dimens.RadiusLG), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            if (key == null) {
                Text(stringResource(R.string.crm_no_phone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            val others = card?.tickets.orEmpty().filter { it.ticketId != ticket.id }
            val openOthers = others.count { TicketLifecycle.canReply(it.status.toStatusOrNull() ?: return@count false) }
            val lastTopic = others.filter { it.topic != null }.maxByOrNull { it.lastMessageAt }?.topic

            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(40.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text((card?.displayName ?: key.removePrefix("+")).take(1), fontWeight = FontWeight.Bold)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(card?.displayName ?: key, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (others.isEmpty()) stringResource(R.string.crm_first_contact)
                        else stringResource(R.string.crm_prev_count_fmt, others.size) + (ui.topicLabel(lastTopic)?.let { " · " + stringResource(R.string.crm_last_topic_fmt, it) } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                card?.profile?.rating?.let { Text("★ $it", color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold) }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            if (openOthers > 0) {
                Text(stringResource(R.string.crm_other_open_fmt, openOthers), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (ui.suggestion?.repeatedTopic == true) {
                Text(stringResource(R.string.crm_repeated_topic), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
            if (!expanded) return@Column

            // ── الاسم ──
            var nameText by remember(card?.displayName) { mutableStateOf(card?.displayName.orEmpty()) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedTextField(
                    value = nameText, onValueChange = { nameText = it.take(80) }, singleLine = true,
                    label = { Text(stringResource(R.string.crm_name)) }, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { actions.setName(nameText) }, enabled = nameText.trim() != card?.displayName.orEmpty()) {
                    Text(stringResource(R.string.crm_save))
                }
            }

            // ── تقييم العميل (منفصل عن جودة الخدمة) ──
            Text(stringResource(R.string.crm_rating_title), style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val current = card?.profile?.rating ?: 0
                (1..5).forEach { n ->
                    IconButton(onClick = { actions.setRating(if (n == current) null else n) }, modifier = Modifier.size(40.dp)) {
                        Icon(if (n <= current) Icons.Default.Star else Icons.Outlined.StarBorder, contentDescription = n.toString(), tint = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }

            // ── الوسوم ──
            Text(stringResource(R.string.crm_tags_title), style = MaterialTheme.typography.labelLarge)
            val tags = card?.tags.orEmpty()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                tags.forEach { tag ->
                    InputChip(
                        selected = false, onClick = { actions.removeTag(tag) }, label = { Text(tag) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = stringResource(R.string.crm_remove), modifier = Modifier.size(16.dp)) }
                    )
                }
                listOf(R.string.crm_tag_repeat, R.string.crm_tag_followup, R.string.crm_tag_recurring).forEach { res ->
                    val label = stringResource(res)
                    if (label !in tags) SuggestionChip(onClick = { actions.addTag(label) }, label = { Text("+ $label") })
                }
            }
            var tagText by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedTextField(value = tagText, onValueChange = { tagText = it.take(30) }, singleLine = true, label = { Text(stringResource(R.string.crm_tag_new)) }, modifier = Modifier.weight(1f))
                TextButton(onClick = { actions.addTag(tagText); tagText = "" }, enabled = tagText.isNotBlank()) { Text(stringResource(R.string.crm_add)) }
            }

            // ── ربط مستخدم الهوتسبوت (بتأكيد الموظف فقط) ──
            val profile = card?.profile
            val linked = profile?.linkedUsername
            if (profile != null && linked != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(if (profile.linkedConfirmed) R.string.crm_linked_confirmed_fmt else R.string.crm_linked_suggested_fmt, linked),
                        modifier = Modifier.weight(1f).clickable { onOpenUser(linked) }, color = MaterialTheme.colorScheme.primary
                    )
                    if (!profile.linkedConfirmed) TextButton(onClick = { actions.linkUser(linked) }) { Text(stringResource(R.string.crm_confirm_link)) }
                    TextButton(onClick = actions.unlinkUser) { Text(stringResource(R.string.crm_unlink)) }
                }
            } else if (ticket.username.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.crm_ticket_username_fmt, ticket.username), modifier = Modifier.weight(1f))
                    TextButton(onClick = { actions.linkUser(ticket.username) }) { Text(stringResource(R.string.crm_link_user)) }
                }
            }

            // ── سجل التواصل ──
            Text(stringResource(R.string.crm_history_title), style = MaterialTheme.typography.labelLarge)
            if (others.isEmpty()) {
                Text(stringResource(R.string.crm_history_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val shown = if (showAllHistory) others else others.take(5)
                shown.forEach { t ->
                    val st = t.status.toStatusOrNull()
                    Row(Modifier.fillMaxWidth().clickable { onOpenTicket(t.ticketId) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        if (st != null) SupportChip(stringResource(ticketStatusRes(st)), ticketStatusColor(st))
                        Text(
                            listOfNotNull(ui.topicLabel(t.topic), formatIsoDateTime(t.lastMessageAt)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text("#" + t.ticketId.take(6), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (others.size > 5) TextButton(onClick = { showAllHistory = !showAllHistory }) {
                    Text(stringResource(if (showAllHistory) R.string.crm_show_less else R.string.crm_show_all_fmt, others.size))
                }
            }

            // ── ملاحظات داخلية ──
            Text(stringResource(R.string.crm_notes_title), style = MaterialTheme.typography.labelLarge)
            var editingId by remember { mutableStateOf<String?>(null) }
            var noteText by remember { mutableStateOf("") }
            card?.notes.orEmpty().forEach { n ->
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(n.text)
                        Text(formatIsoDateTime(ps.mgtik.hotspot.domain.support.SupportTime.iso(n.updatedAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editingId = n.noteId; noteText = n.text }) { Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.crm_edit)) }
                    IconButton(onClick = { actions.deleteNote(n.noteId); if (editingId == n.noteId) { editingId = null; noteText = "" } }) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.crm_delete))
                    }
                }
            }
            OutlinedTextField(
                value = noteText, onValueChange = { noteText = it.take(1000) }, label = { Text(stringResource(R.string.crm_note_hint)) },
                modifier = Modifier.fillMaxWidth(), maxLines = 4
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Button(onClick = { actions.saveNote(editingId, noteText); editingId = null; noteText = "" }, enabled = noteText.isNotBlank()) {
                    Text(stringResource(if (editingId == null) R.string.crm_add else R.string.crm_save))
                }
                if (editingId != null) TextButton(onClick = { editingId = null; noteText = "" }) { Text(stringResource(R.string.crm_cancel)) }
            }

            TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.crm_delete_customer), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.crm_delete_customer)) },
            text = { Text(stringResource(R.string.crm_delete_customer_body)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; actions.deleteCustomer() }) { Text(stringResource(R.string.crm_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.crm_cancel)) } }
        )
    }
}

private fun String.toStatusOrNull(): ps.mgtik.hotspot.domain.model.TicketStatus? =
    ps.mgtik.hotspot.domain.model.TicketStatus.entries.firstOrNull { it.name == this }

/** شريط فوق مربع الرد: القوالب، نوع المشكلة (قرار الموظف)، واقتراحات من القوالب المعتمدة. */
@Composable
internal fun ReplyToolbar(
    ui: WorkspaceUiState,
    enabled: Boolean,
    onOpenTemplates: () -> Unit,
    onPickTemplate: (ReplyTemplate) -> Unit,
    onSetTopic: (String?) -> Unit
) {
    var topicMenu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Dimens.SpaceSM), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        AssistChip(onClick = onOpenTemplates, enabled = enabled, label = { Text(stringResource(R.string.crm_templates)) },
            leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) })
        Box {
            AssistChip(onClick = { topicMenu = true }, label = { Text(ui.topicLabel(ui.currentTopic) ?: stringResource(R.string.crm_topic)) })
            DropdownMenu(expanded = topicMenu, onDismissRequest = { topicMenu = false }) {
                ui.library?.topics.orEmpty().forEach { t -> DropdownMenuItem(text = { Text(t.label) }, onClick = { topicMenu = false; onSetTopic(t.code) }) }
                if (ui.currentTopic != null) DropdownMenuItem(text = { Text(stringResource(R.string.crm_topic_clear)) }, onClick = { topicMenu = false; onSetTopic(null) })
            }
        }
        val detected = ui.suggestion?.topics?.firstOrNull()?.topic
        if (ui.currentTopic == null && detected != null) {
            SuggestionChip(onClick = { onSetTopic(detected.code) }, label = { Text(stringResource(R.string.crm_suggested_topic_fmt, detected.label)) })
        }
        ui.suggestedTemplates.forEach { t ->
            SuggestionChip(onClick = { onPickTemplate(t) }, enabled = enabled, label = { Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
    }
}

/** ورقتا القوالب: قائمة (بحث/تصنيف/مفضلة) ثم تركيب الرد (صيغة، حقول ناقصة، معاينة قابلة للتعديل). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplateSheets(
    ui: WorkspaceUiState,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onStart: (ReplyTemplate) -> Unit,
    onVariant: (String) -> Unit,
    onInput: (String, String) -> Unit,
    onFavorite: (String, Boolean) -> Unit,
    onInsert: (text: String, templateId: String, sensitive: Boolean) -> Unit,
    onReshuffle: () -> Unit = {},
    onSource: (ps.mgtik.hotspot.domain.support.SupportUserSource) -> Unit = {}
) {
    if (ui.sheet == WorkspaceSheet.NONE) return
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val compose = ui.compose
        if (ui.sheet == WorkspaceSheet.COMPOSE && compose != null) ComposePane(compose, onBack, onVariant, onInput, onInsert, onReshuffle, onSource)
        else TemplateListPane(ui, onStart, onFavorite)
    }
}

@Composable
private fun TemplateListPane(ui: WorkspaceUiState, onStart: (ReplyTemplate) -> Unit, onFavorite: (String, Boolean) -> Unit) {
    val lib = ui.library
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var topicFilter by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Text(stringResource(R.string.crm_templates), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.crm_templates_search)) }, modifier = Modifier.fillMaxWidth())
        if (lib == null || lib.templates.isEmpty()) {
            Text(stringResource(R.string.crm_templates_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        val suggestedIds = ui.suggestion?.templateIds.orEmpty().toSet()
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            FilterChip(selected = filter == FILTER_ALL, onClick = { filter = FILTER_ALL }, label = { Text(stringResource(R.string.crm_filter_all)) })
            if (suggestedIds.isNotEmpty()) FilterChip(selected = filter == FILTER_SUGGESTED, onClick = { filter = FILTER_SUGGESTED }, label = { Text(stringResource(R.string.crm_filter_suggested)) })
            FilterChip(selected = filter == FILTER_FAV, onClick = { filter = FILTER_FAV }, label = { Text(stringResource(R.string.crm_filter_fav)) })
            lib.categories.forEach { c -> FilterChip(selected = filter == c.id, onClick = { filter = c.id }, label = { Text(c.name) }) }
        }
        // مواضيع المشاكل التي لها قوالب فعلاً فقط
        val usedCodes = lib.templates.flatMap { it.topics }.toSet()
        val usedTopics = lib.topics.filter { it.code in usedCodes }
        if (usedTopics.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            usedTopics.forEach { tp -> FilterChip(selected = topicFilter == tp.code, onClick = { topicFilter = if (topicFilter == tp.code) null else tp.code }, label = { Text(tp.label) }) }
        }
        val catNames = lib.categories.associate { it.id to it.name }
        val items = lib.templates.map { TemplateSearch.Item(it.id, it.title, it.categoryId, catNames[it.categoryId].orEmpty(), it.topics, it.favorite, lib.useCounts[it.id] ?: 0, it.variants.values.toList()) }
        val byId = lib.templates.associateBy { it.id }
        val list = TemplateSearch.search(
            items,
            TemplateSearch.Filter(query, topicFilter, categoryId = filter.takeUnless { it == FILTER_ALL || it == FILTER_FAV || it == FILTER_SUGGESTED }, favoritesOnly = filter == FILTER_FAV, suggestedOnly = filter == FILTER_SUGGESTED),
            suggestedIds,
            lib.topics.associate { it.code to it.label }
        ).mapNotNull { byId[it.id] }
        LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            items(list, key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth().clickable { onStart(t) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(t.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (t.variants.values.any { TemplateEngine.usesSensitive(it) }) Icon(Icons.Default.Lock, contentDescription = stringResource(R.string.crm_sensitive), modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.error)
                        }
                        Text(t.body().replace('\n', ' ').take(90), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onFavorite(t.id, !t.favorite) }) {
                        Icon(if (t.favorite) Icons.Default.Star else Icons.Outlined.StarBorder, contentDescription = stringResource(R.string.crm_filter_fav), tint = MaterialTheme.colorScheme.tertiary)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun ComposePane(
    c: ComposeState,
    onBack: () -> Unit,
    onVariant: (String) -> Unit,
    onInput: (String, String) -> Unit,
    onInsert: (String, String, Boolean) -> Unit,
    onReshuffle: () -> Unit,
    onSource: (ps.mgtik.hotspot.domain.support.SupportUserSource) -> Unit
) {
    Column(
        Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
    ) {
        Text(c.template.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (c.template.variants.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                VariantKind.ALL.filter { it in c.template.variants }.forEach { k ->
                    FilterChip(selected = c.variantKind == k, onClick = { onVariant(k) }, label = { Text(VariantKind.label(k)) })
                }
            }
        }
        if (c.template.variants.values.any { "{{#pick}}" in it }) TextButton(onClick = onReshuffle) { Text(stringResource(R.string.crm_reshuffle)) }
        if (c.needsSource) {
            Text(stringResource(R.string.crm_source_title), style = MaterialTheme.typography.labelLarge)
            if (c.sourceUnavailable) Text(stringResource(R.string.crm_source_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else {
                if (c.source == null) Text(stringResource(R.string.crm_source_pick), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    c.sourceOptions.forEach { o ->
                        FilterChip(
                            selected = c.source == o, enabled = !c.loadingRouter, onClick = { onSource(o) },
                            label = { Text(stringResource(if (o == ps.mgtik.hotspot.domain.support.SupportUserSource.USER_MANAGER) R.string.crm_source_um else R.string.crm_source_hotspot)) }
                        )
                    }
                }
            }
        }
        if (c.loadingRouter) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text(stringResource(R.string.crm_loading_user), style = MaterialTheme.typography.bodySmall)
        }
        if (c.routerFailed) Text(stringResource(R.string.crm_router_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (c.rendered.usesSensitive) Text(stringResource(R.string.crm_sensitive_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

        if (c.usedValues.isNotEmpty() && c.source != null && !c.loadingRouter) {
            Surface(shape = RoundedCornerShape(Dimens.RadiusMD), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.crm_vars_final_title) + " · " + stringResource(R.string.crm_source_using_fmt,
                        stringResource(if (c.source == ps.mgtik.hotspot.domain.support.SupportUserSource.USER_MANAGER) R.string.crm_source_um else R.string.crm_source_hotspot)),
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    c.usedValues.forEach { (name, value) ->
                        val shown = when {
                            value == null -> stringResource(R.string.crm_vars_missing)
                            name == "password" -> stringResource(R.string.crm_vars_masked)   // لا تُكشف كلمة المرور في المعاينة
                            else -> value
                        }
                        Text((TemplateEngine.CATALOG[name] ?: name) + ": " + shown, style = MaterialTheme.typography.bodySmall,
                            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }

        c.rendered.missing.forEach { name ->
            OutlinedTextField(
                value = c.inputs[name].orEmpty(), onValueChange = { onInput(name, it) }, singleLine = true,
                label = { Text(TemplateEngine.CATALOG[name] ?: name) }, modifier = Modifier.fillMaxWidth()
            )
        }
        if (!c.rendered.complete) {
            Text(stringResource(R.string.crm_missing_fill), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(shape = RoundedCornerShape(Dimens.RadiusMD), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Text(c.rendered.text, Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            var text by remember(c.rendered.text) { mutableStateOf(c.rendered.text) }
            OutlinedTextField(value = text, onValueChange = { text = it.take(2000) }, label = { Text(stringResource(R.string.crm_preview_edit)) }, modifier = Modifier.fillMaxWidth(), minLines = 4)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Button(onClick = { onInsert(text, c.template.id, c.rendered.usesSensitive) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.crm_insert)) }
                TextButton(onClick = onBack) { Text(stringResource(R.string.crm_back_to_list)) }
            }
            return@Column
        }
        TextButton(onClick = onBack) { Text(stringResource(R.string.crm_back_to_list)) }
    }
}

private const val FILTER_ALL = "__all"
private const val FILTER_FAV = "__fav"
private const val FILTER_SUGGESTED = "__suggested"
