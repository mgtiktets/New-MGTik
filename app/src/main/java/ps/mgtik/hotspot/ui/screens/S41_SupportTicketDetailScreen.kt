package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.ui.unit.dp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.formatIsoDateTime
import ps.mgtik.hotspot.domain.support.SupportContactActions
import ps.mgtik.hotspot.ui.viewmodel.SupportTicketDetailViewModel
import ps.mgtik.hotspot.ui.viewmodel.UserSource
import ps.mgtik.hotspot.ui.viewmodel.SupportWorkspaceViewModel

/**
 * S41 - تفاصيل تذكرة دعم ومحادثتها: بيانات الطلب، سجل المحادثة (تحميل الأقدم عند الطلب)، رد الإدارة،
 * تغيير الحالة ضمن الانتقالات المسموحة فقط ([ps.mgtik.hotspot.domain.support.TicketLifecycle])، إغلاق/إعادة فتح، وسجل التغييرات.
 * يفتح الشاشة = اطّلاع الإدارة (يصفّر الـ ViewModel unreadByAdmin).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S41_SupportTicketDetailScreen(
    viewModel: SupportTicketDetailViewModel,
    workspace: SupportWorkspaceViewModel,
    /** يفتح User Manager (تفاصيل المستخدم المُدار أو مساحة عمل غير المُدار). */
    onOpenUser: (String) -> Unit,
    /** يفتح شاشة Hotspot على مستخدم محدد. */
    onOpenHotspotUser: (String) -> Unit,
    onOpenTicket: (String) -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val ws by workspace.ui.collectAsState()
    val ticket = state.ticket
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val isOnline by rememberIsOnline()

    var draft by rememberSaveable { mutableStateOf("") }
    var showClose by remember { mutableStateOf(false) }
    var showShareUser by remember { mutableStateOf(false) }
    var showOpenUserChoice by remember { mutableStateOf(false) }
    var openUserHighlight by remember { mutableStateOf<ps.mgtik.hotspot.domain.support.SupportUserSource?>(null) }
    var showContactActions by remember { mutableStateOf(false) }
    // مسودة جاءت من قالب: تحمل كلمة مرور؟ وأي قالب؟ (تعتيم المعاينة + تأكيد صريح قبل الإرسال + إحصائية الاستخدام)
    var draftSensitive by rememberSaveable { mutableStateOf(false) }
    var draftTemplateId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmSensitive by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<SupportMessage?>(null) }
    var deleteTarget by remember { mutableStateOf<SupportMessage?>(null) }
    var showDeleteTicket by remember { mutableStateOf(false) }
    val customerActions = remember(workspace) {
        CustomerActions(
            setName = workspace::setName, setRating = workspace::setRating, saveNote = workspace::saveNote, deleteNote = { workspace.deleteNote(it) },
            addTag = workspace::addTag, removeTag = workspace::removeTag, linkUser = workspace::confirmUserLink,
            unlinkUser = workspace::unlinkUser, deleteCustomer = workspace::deleteCustomer
        )
    }
    LaunchedEffect(ticket, state.messages) { workspace.onContext(ticket, state.messages) }
    LaunchedEffect(draft.isBlank()) { if (draft.isBlank()) { draftSensitive = false; draftTemplateId = null } }

    val copiedMsg = stringResource(R.string.support_id_copied)
    val msgCopiedMsg = stringResource(R.string.support_msg_copied)
    val usernameCopiedMsg = stringResource(R.string.support_username_copied)
    val phoneCopiedMsg = stringResource(R.string.support_phone_copied)
    val descCopiedMsg = stringResource(R.string.support_description_copied)
    val noAppMsg = stringResource(R.string.support_no_app)
    val waPrefill = stringResource(R.string.support_wa_prefill, ticket?.shortId.orEmpty())
    val haptic = LocalHapticFeedback.current
    // لا تتراكم الإشعارات: الأحدث يحل محل السابق
    fun notify(msg: String) { scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msg) } }
    fun copy(text: String, confirmation: String) {
        clipboard.setText(AnnotatedString(text)); haptic.performHapticFeedback(HapticFeedbackType.LongPress); notify(confirmation)
    }
    fun startSafely(intent: Intent) { runCatching { context.startActivity(intent) }.onFailure { notify(noAppMsg) } }
    val errMsg = state.actionErrorResId?.let { stringResource(it) }
    LaunchedEffect(errMsg) {
        if (errMsg != null) { snackbar.showSnackbar(errMsg); viewModel.clearActionError() }
    }

    // التمرير لآخر رسالة عند وصول رسالة جديدة (وليس عند تحميل الأقدم)
    val lastId = state.messages.lastOrNull()?.id
    LaunchedEffect(lastId) {
        if (lastId != null) listState.animateScrollToItem(listState.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1)
    }

    TemplateSheets(
        ui = ws, onClose = workspace::closeSheet, onBack = workspace::backToList, onStart = workspace::startCompose,
        onVariant = workspace::setVariant, onInput = workspace::setInput, onFavorite = workspace::setFavorite, onReshuffle = workspace::reshuffle, onSource = workspace::chooseSource,
        onInsert = { text, templateId, sensitive ->
            draft = if (draft.isBlank()) text else draft.trimEnd() + "\n\n" + text
            draftSensitive = draftSensitive || sensitive
            draftTemplateId = templateId
            workspace.closeSheet()
        }
    )

    if (confirmSensitive) {
        MgtikConfirmSheet(
            title = stringResource(R.string.crm_sensitive_confirm_title),
            body = stringResource(R.string.crm_sensitive_confirm_body),
            confirmLabel = stringResource(R.string.support_send),
            onConfirm = { confirmSensitive = false; viewModel.send(draft, sensitive = true, templateId = draftTemplateId) { draft = "" } },
            onDismiss = { confirmSensitive = false }
        )
    }

    editTarget?.let { m ->
        var text by remember(m.id) { mutableStateOf(m.message) }
        MgtikAlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text(stringResource(R.string.support_msg_edit)) },
            text = {
                MgtikTextField(
                    value = text,
                    onValueChange = { text = it.take(2000) },
                    label = stringResource(R.string.support_msg_edit),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                    minLines = 3
                )
            },
            confirmButton = {
                MgtikButton(
                    text = stringResource(R.string.support_msg_save),
                    enabled = text.isNotBlank() && text.trim() != m.message,
                    onClick = { viewModel.editMessage(m, text); editTarget = null },
                    style = MgtikButtonStyle.Primary
                )
            },
            dismissButton = { MgtikButton(stringResource(R.string.common_cancel), onClick = { editTarget = null }, style = MgtikButtonStyle.Text) }
        )
    }

    deleteTarget?.let { m ->
        MgtikConfirmSheet(
            title = stringResource(R.string.support_msg_delete_title),
            body = stringResource(R.string.support_msg_delete_body),
            confirmLabel = stringResource(R.string.support_msg_delete),
            destructive = true,
            onConfirm = { deleteTarget = null; viewModel.deleteMessage(m) },
            onDismiss = { deleteTarget = null }
        )
    }

    if (showDeleteTicket) {
        MgtikConfirmSheet(
            title = stringResource(R.string.support_delete_ticket_title),
            body = stringResource(R.string.support_delete_ticket_body),
            confirmLabel = stringResource(R.string.support_delete_ticket),
            destructive = true,
            onConfirm = { showDeleteTicket = false; viewModel.deleteTicket(onBack) },
            onDismiss = { showDeleteTicket = false }
        )
    }

    if (showClose) {
        MgtikConfirmSheet(
            title = stringResource(R.string.support_close_confirm_title),
            body = stringResource(R.string.support_close_confirm_body),
            confirmLabel = stringResource(R.string.support_close),
            destructive = true,
            onConfirm = { showClose = false; viewModel.changeStatus(TicketStatus.CLOSED) },
            onDismiss = { showClose = false }
        )
    }

    // مشاركة بيانات المستخدم: يُسأل الموظف أولاً من أين تُجلب البيانات (User Manager أم Hotspot)
    if (showShareUser) {
        MgtikActionSheet(
            title = stringResource(R.string.support_share_user_title),
            subtitle = stringResource(R.string.support_share_user_body),
            actions = listOf(
                MgtikAction(stringResource(R.string.support_source_um_send), Icons.Default.ManageAccounts, { viewModel.shareUserSummary(UserSource.USER_MANAGER) }, enabled = !state.isSending),
                MgtikAction(stringResource(R.string.support_source_hotspot_send), Icons.Default.Wifi, { viewModel.shareUserSummary(UserSource.HOTSPOT) }, enabled = !state.isSending)
            ),
            onDismiss = { showShareUser = false }
        )
    }

    // الضغط على اسم المستخدم: أين يُفتح؟
    if (showOpenUserChoice && ticket != null) {
        val um = MgtikAction(
            stringResource(R.string.support_source_um_open) + if (openUserHighlight == ps.mgtik.hotspot.domain.support.SupportUserSource.USER_MANAGER) " " + stringResource(R.string.support_default_suffix) else "",
            Icons.Default.ManageAccounts, { onOpenUser(ticket.username) }
        )
        val hs = MgtikAction(
            stringResource(R.string.support_source_hotspot_open) + if (openUserHighlight == ps.mgtik.hotspot.domain.support.SupportUserSource.HOTSPOT) " " + stringResource(R.string.support_default_suffix) else "",
            Icons.Default.Wifi, { onOpenHotspotUser(ticket.username) }
        )
        MgtikActionSheet(
            title = stringResource(R.string.support_open_user_title),
            subtitle = ticket.username,
            // الافتراضي أولاً؛ والخيار الآخر يبقى متاحاً دائماً
            actions = if (openUserHighlight == ps.mgtik.hotspot.domain.support.SupportUserSource.HOTSPOT) listOf(hs, um) else listOf(um, hs),
            onDismiss = { showOpenUserChoice = false }
        )
    }

    // الضغط على رقم التواصل: اتصال / واتساب / SMS / جهة اتصال / نسخ — تظهر فقط الإجراءات الصالحة لهذا النص
    if (showContactActions && ticket != null) {
        val contact = ticket.contact
        val call = dialNumber(contact) ?: workspace.normalizedPhone(contact)
        val waUrl = SupportContactActions.whatsappUrl(workspace.normalizedPhone(contact), waPrefill)
        val sms = smsNumber(contact)
        val saveNumber = workspace.normalizedPhone(contact) ?: call
        val customerName = ws.card?.displayName
        MgtikActionSheet(
            title = contact,
            subtitle = customerName,
            actions = buildList {
                if (call != null) add(MgtikAction(stringResource(R.string.support_call), Icons.Default.Call, { startSafely(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$call"))) }))
                if (waUrl != null) add(MgtikAction(stringResource(R.string.support_whatsapp), Icons.Default.Chat, { startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(waUrl))) }))
                if (sms != null) add(MgtikAction(stringResource(R.string.support_sms), Icons.Default.Sms, { startSafely(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$sms"))) }))
                if (saveNumber != null) add(MgtikAction(stringResource(R.string.support_save_contact), Icons.Default.PersonAdd, {
                    startSafely(Intent(android.provider.ContactsContract.Intents.Insert.ACTION).apply {
                        type = android.provider.ContactsContract.RawContacts.CONTENT_TYPE
                        putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, saveNumber)
                        if (!customerName.isNullOrBlank()) putExtra(android.provider.ContactsContract.Intents.Insert.NAME, customerName)
                    })
                }))
                add(MgtikAction(stringResource(R.string.support_copy_number), Icons.Default.ContentCopy, { copy(sms ?: contact.trim(), phoneCopiedMsg) }))
            },
            onDismiss = { showContactActions = false }
        )
    }

    if (state.historyLoading || state.history != null) {
        ModalBottomSheet(onDismissRequest = viewModel::dismissHistory) {
            Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(stringResource(R.string.support_history), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                when {
                    state.historyLoading -> MgtikSpinner()
                    state.history.isNullOrEmpty() -> Text(stringResource(R.string.support_history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> state.history.orEmpty().forEach { e ->
                        val label = stringResource(when (e.action) {
                            "REPLIED" -> R.string.support_history_replied
                            "CLOSED" -> R.string.support_history_closed
                            "REOPENED" -> R.string.support_history_reopened
                            "MESSAGE_EDITED" -> R.string.support_history_msg_edited
                            "MESSAGE_DELETED" -> R.string.support_history_msg_deleted
                            else -> R.string.support_history_status_changed
                        })
                        Column {
                            Text(label, fontWeight = FontWeight.SemiBold)
                            val from = e.fromStatus?.let { s -> TicketStatus.entries.firstOrNull { it.name == s } }
                            val to = e.toStatus?.let { s -> TicketStatus.entries.firstOrNull { it.name == s } }
                            if (from != null && to != null) {
                                Text(
                                    stringResource(R.string.support_history_transition_fmt, stringResource(ticketStatusRes(from)), stringResource(ticketStatusRes(to))),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Text(formatIsoDateTime(e.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.support_ticket_title_fmt, ticket?.shortId.orEmpty())) },
                navigationIcon = {
                    MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), onClick = onBack)
                },
                actions = {
                    if (ticket != null) {
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(ticket.id))
                            scope.launch { snackbar.showSnackbar(copiedMsg) }
                        }) { Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.support_copy_id)) }
                        MgtikIconButton(icon = Icons.Default.History, contentDescription = stringResource(R.string.support_history), onClick = viewModel::loadHistory)
                        MgtikIconButton(icon = Icons.Default.DeleteForever, contentDescription = stringResource(R.string.support_delete_ticket), onClick = { showDeleteTicket = true }, enabled = !state.isSending, style = MgtikIconButtonStyle.Danger)
                    }
                }
            )
        },
        bottomBar = {
            if (ticket != null) {
                if (state.canReply) {
                    Surface(tonalElevation = 3.dp) {
                      Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                        ReplyToolbar(
                            ui = ws, enabled = !state.isSending,
                            onOpenTemplates = workspace::openTemplates, onPickTemplate = workspace::startCompose, onSetTopic = workspace::setTopic
                        )
                        if (ticket.username.isNotBlank()) {
                            // يرسل ملخص بيانات المستخدم داخل المحادثة نفسها (لا نسخ ولا مشاركة خارج التطبيق)
                            AssistChip(
                                onClick = { showShareUser = true },
                                enabled = !state.isSending,
                                label = { Text(stringResource(R.string.support_share_user)) },
                                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                modifier = Modifier.padding(horizontal = Dimens.SpaceSM)
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(Dimens.SpaceSM),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                        ) {
                            OutlinedTextField(
                                value = draft,
                                onValueChange = { draft = it.take(SupportTicketDetailViewModel.MAX_LEN) },
                                placeholder = { Text(stringResource(R.string.support_reply_hint)) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(Dimens.RadiusMD),
                                maxLines = 4
                            )
                            FilledIconButton(
                                onClick = {
                                    if (draftSensitive) confirmSensitive = true
                                    else viewModel.send(draft, templateId = draftTemplateId) { draft = "" }
                                },
                                enabled = draft.isNotBlank() && !state.isSending
                            ) {
                                if (state.isSending) MgtikSpinner(Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS)
                                else Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.support_send))
                            }
                        }
                      }
                    }
                } else {
                    Surface(tonalElevation = 3.dp) {
                        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            Text(
                                stringResource(R.string.support_closed_notice, stringResource(ticketStatusRes(ticket.status))),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            MgtikButton(
                                text = stringResource(R.string.support_reopen),
                                onClick = { viewModel.changeStatus(TicketStatus.REVIEWING) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!isOnline) MgtikOfflineBanner()
            when {
                state.isLoading -> MgtikSkeletonList(modifier = Modifier.padding(Dimens.ScreenHorizontalPadding))
                state.loadErrorResId != null && ticket == null -> MgtikErrorState(
                    title = stringResource(R.string.support_load_error),
                    message = stringResource(state.loadErrorResId!!),
                    onRetry = onBack,
                    modifier = Modifier.fillMaxWidth()
                )
                ticket == null -> MgtikEmptyStateWithAction(
                    icon = Icons.Default.Inbox,
                    title = stringResource(R.string.support_not_found),
                    modifier = Modifier.fillMaxWidth()
                )
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                ) {
                    item(key = "info") {
                        TicketInfoCard(
                            ticket = ticket,
                            statusOptions = state.allowedStatuses,
                            onChangeStatus = viewModel::changeStatus,
                            onClose = { showClose = true },
                            onUsernameClick = {
                                // السلوك يحدده الإعداد: نافذة بلا افتراضي (الحالي) / نافذة بخيار افتراضي مميز / تنفيذ مباشر
                                when (val d = viewModel.usernameTapDecision()) {
                                    is ps.mgtik.hotspot.domain.support.TapDecision.Direct ->
                                        if (d.source == ps.mgtik.hotspot.domain.support.SupportUserSource.USER_MANAGER) onOpenUser(ticket.username) else onOpenHotspotUser(ticket.username)
                                    is ps.mgtik.hotspot.domain.support.TapDecision.Chooser -> { openUserHighlight = d.highlighted; showOpenUserChoice = true }
                                }
                            },
                            onCopyUsername = { copy(ticket.username.trim(), usernameCopiedMsg) },
                            onContactClick = { showContactActions = true },
                            onCopyContact = { copy(smsNumber(ticket.contact) ?: ticket.contact.trim(), phoneCopiedMsg) },
                            onCopyDescription = { copy(ticket.description, descCopiedMsg) }
                        )
                    }
                    item(key = "customer") {
                        CustomerCard(ui = ws, ticket = ticket, onOpenTicket = onOpenTicket, onOpenUser = onOpenUser, actions = customerActions)
                    }
                    if (state.hasOlder) {
                        item(key = "older") {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                TextButton(onClick = viewModel::loadOlder) { Text(stringResource(R.string.support_load_older)) }
                            }
                        }
                    }
                    items(state.messages, key = { it.id }, contentType = { it.type }) { m ->
                        MessageBubble(
                            m, enabled = !state.isSending,
                            onCopy = { clipboard.setText(AnnotatedString(m.message)); scope.launch { snackbar.showSnackbar(msgCopiedMsg) } },
                            onEdit = { editTarget = m },
                            onDelete = { deleteTarget = m }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TicketInfoCard(
    ticket: SupportTicket,
    statusOptions: List<TicketStatus>,
    onChangeStatus: (TicketStatus) -> Unit,
    onClose: () -> Unit,
    onUsernameClick: () -> Unit,
    onCopyUsername: () -> Unit,
    onContactClick: () -> Unit,
    onCopyContact: () -> Unit,
    onCopyDescription: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val reopenCase = ticket.status == TicketStatus.RESOLVED || ticket.status == TicketStatus.CLOSED
    val pickable = statusOptions.filter { it != TicketStatus.CLOSED }
    // حقل التواصل قد يكون بريداً أو نصاً: يبقى النسخ دائماً، وقائمة الاتصال/واتساب لا تظهر إلا لرقم موثوق
    val reachable = dialNumber(ticket.contact) != null || ps.mgtik.hotspot.domain.support.PhoneNormalizer.normalize(ticket.contact) != null
    Surface(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                SupportChip(stringResource(ticketTypeRes(ticket.type)), MaterialTheme.colorScheme.primary)
                SupportChip(stringResource(ticketStatusRes(ticket.status)), ticketStatusColor(ticket.status))
            }
            InfoLine(
                R.string.support_username, ticket.username.ifBlank { "—" },
                onClick = if (ticket.username.isNotBlank()) onUsernameClick else null,
                onCopy = if (ticket.username.isNotBlank()) onCopyUsername else null,
                copyDescriptionRes = R.string.support_copy_username
            )
            InfoLine(
                R.string.support_contact, ticket.contact.ifBlank { "—" },
                onClick = if (reachable) onContactClick else null,
                onCopy = if (ticket.contact.isNotBlank()) onCopyContact else null,
                copyDescriptionRes = R.string.support_copy_number
            )
            InfoLine(
                R.string.support_description, ticket.description,
                onCopy = if (ticket.description.isNotBlank()) onCopyDescription else null,
                copyDescriptionRes = R.string.support_copy_description
            )
            Text(
                stringResource(R.string.support_created_fmt, formatIsoDateTime(ticket.createdAt)) + "  ·  " +
                    stringResource(R.string.support_updated_fmt, formatIsoDateTime(ticket.updatedAt)),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                if (!reopenCase && pickable.isNotEmpty()) {
                    Box {
                        MgtikButton(
                            text = stringResource(R.string.support_change_status),
                            onClick = { menu = true },
                            style = MgtikButtonStyle.Secondary
                        )
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            pickable.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(ticketStatusRes(s))) },
                                    onClick = { menu = false; onChangeStatus(s) }
                                )
                            }
                        }
                    }
                }
                if (ticket.status != TicketStatus.CLOSED && TicketStatus.CLOSED in statusOptions) {
                    MgtikButton(
                        text = stringResource(R.string.support_close),
                        onClick = onClose,
                        style = MgtikButtonStyle.Danger
                    )
                }
                if (reopenCase) {
                    MgtikButton(
                        text = stringResource(R.string.support_reopen),
                        onClick = { onChangeStatus(TicketStatus.REVIEWING) }
                    )
                }
            }
        }
    }
}

/** رقم صالح لـ SMS من حقل التواصل: أرقام (و+ في البداية) لا تقل عن 5؛ غير ذلك (بريد/نص) ⇒ null فلا يظهر الزر. */
internal fun smsNumber(contact: String): String? {
    val c = contact.trim()
    val digits = c.filter { it.isDigit() }
    if (digits.length < 5 || c.any { it.isLetter() }) return null
    return (if (c.startsWith("+")) "+" else "") + digits
}

/**
 * رقم صالح للاتصال من حقل التواصل. نفس صرامة [smsNumber]: أرقام فقط (و+ في البداية)، فلا يمرّ نص ولا أجزاء URI
 * (مثل «tel:123;…») إلى Intent الاتصال. غير ذلك ⇒ null.
 */
internal fun dialNumber(contact: String): String? = smsNumber(contact)

/**
 * سطر معلومة: عنوان صغير + قيمة. [onClick] يجعل القيمة تفاعلية (تحتها خط)، و[onCopy] يضيف زر نسخ بجانبها
 * يتحول لعلامة ✓ لثانية ونصف تأكيداً للنسخ. الضغط المطوّل على القيمة التفاعلية ينسخ أيضاً.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InfoLine(
    labelRes: Int, value: String,
    onClick: (() -> Unit)? = null, onCopy: (() -> Unit)? = null,
    @androidx.annotation.StringRes copyDescriptionRes: Int = R.string.support_copy_number
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(labelRes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onClick != null) {
                Text(
                    value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onCopy)
                )
            } else Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        if (onCopy != null) CopyIconButton(onCopy = onCopy, contentDescription = stringResource(copyDescriptionRes))
    }
}

/** زر نسخ بتأكيد بصري: أيقونة النسخ تتحول إلى ✓ بلون التمييز لثانية ونصف ثم تعود. */
@Composable
private fun CopyIconButton(onCopy: () -> Unit, contentDescription: String) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    IconButton(onClick = { onCopy(); copied = true }) {
        Crossfade(targetState = copied, label = "copyState") { done ->
            if (done) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(Dimens.IconSizeMedium))
            else Icon(Icons.Default.ContentCopy, contentDescription = contentDescription, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(Dimens.IconSizeMedium))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(m: SupportMessage, enabled: Boolean, onCopy: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    if (m.type == SupportMessageType.SYSTEM) {
        Text(
            m.message, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    val fromAdmin = m.sender == MessageSender.ADMIN
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (fromAdmin) Arrangement.End else Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(Dimens.RadiusLG),
            color = if (fromAdmin) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.widthIn(max = 320.dp).combinedClickable(onClick = {}, onLongClick = { menu = true })
        ) {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.support_msg_copy)) }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) }, onClick = { menu = false; onCopy() })
                if (fromAdmin) DropdownMenuItem(text = { Text(stringResource(R.string.support_msg_edit)) }, enabled = enabled, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; onEdit() })
                DropdownMenuItem(text = { Text(stringResource(R.string.support_msg_delete)) }, enabled = enabled, leadingIcon = { Icon(Icons.Default.Delete, null) }, onClick = { menu = false; onDelete() })
            }
            Column(Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceSM)) {
                Text(
                    stringResource(if (fromAdmin) R.string.support_msg_admin else R.string.support_msg_customer),
                    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                    color = if (fromAdmin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                )
                Text(m.message, style = MaterialTheme.typography.bodyMedium)   // نص بحت: لا HTML
                Text(
                    formatIsoDateTime(m.createdAt) + if (m.editedAt != null) " · " + stringResource(R.string.support_msg_edited) else "",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
