package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Intent
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.usecase.UserShareText
import ps.mgtik.hotspot.domain.model.AuditLog
import ps.mgtik.hotspot.domain.model.LiveSession
import ps.mgtik.hotspot.domain.model.SessionEndReason
import ps.mgtik.hotspot.domain.model.SubscriptionStatus
import ps.mgtik.hotspot.domain.model.SystemClass
import ps.mgtik.hotspot.domain.model.TrackedSession
import ps.mgtik.hotspot.domain.model.UserRecordStatus
import ps.mgtik.hotspot.domain.model.UserSyncStatus
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.components.live.formatClock
import ps.mgtik.hotspot.ui.components.live.formatSessionDuration
import ps.mgtik.hotspot.ui.components.live.liveStatusText
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import ps.mgtik.hotspot.ui.util.formatIsoDateTime
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.shareRemainingText
import ps.mgtik.hotspot.ui.viewmodel.LiveDataSource
import ps.mgtik.hotspot.ui.viewmodel.LiveSessionsUiState
import ps.mgtik.hotspot.ui.viewmodel.SectionState
import ps.mgtik.hotspot.ui.viewmodel.UserActivityState
import ps.mgtik.hotspot.domain.usecase.ValidityMeter
import ps.mgtik.hotspot.domain.usecase.ValidityRules
import ps.mgtik.hotspot.ui.components.stats.UserActivityPanel
import ps.mgtik.hotspot.ui.viewmodel.UserWorkspaceUiState
import ps.mgtik.hotspot.ui.viewmodel.WorkspaceAction
import ps.mgtik.hotspot.ui.util.formatDateTime12
import ps.mgtik.hotspot.ui.designsystem.MgtikCollapsibleSection
import ps.mgtik.hotspot.ui.designsystem.MgtikTimeline
import ps.mgtik.hotspot.ui.designsystem.TimelineEntry
import ps.mgtik.hotspot.ui.designsystem.MgtikConfirmSheet

private fun formatDateTime(ms: Long): String = formatDateTime12(ms)
private const val NA = "—"

private enum class Confirm { DISCONNECT, DISABLE, ENABLE }

/**
 * S31 - مساحة عمل المستخدم (المستوى الثالث). شاشة كاملة قابلة للتمرير (ليست Dialog).
 * الجلسة الحالية من المصدر الحي المشترك [live]؛ الحساب والإحصائيات والسجل والنشاط من [ws].
 * الفصل بين الجلسة الحالية والتراكمي صارم: بطاقتان منفصلتان، والتراكمي = جلسات مُغلقة مسجَّلة (+ الجارية معلَّمة).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S31_UserWorkspaceScreen(
    username: String,
    live: LiveSessionsUiState,
    ws: UserWorkspaceUiState,
    activity: UserActivityState,
    profiles: List<ps.mgtik.hotspot.domain.model.Profile>,
    onRetryActivity: () -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: (LiveSession) -> Unit,
    onDisable: () -> Unit,
    onEnable: () -> Unit,
    onLoadHistory: () -> Unit,
    onResolvePassword: suspend () -> String?,
    onOpenFullProfile: (recordUuid: String) -> Unit,
    onOpenSubscription: (subscriptionId: String) -> Unit,
    onLiveMessageShown: () -> Unit,
    onWorkspaceMessageShown: () -> Unit,
    onBack: () -> Unit
) {
    val current = live.sessions.firstOrNull { it.username == username }
    var lastKnown by remember(username) { mutableStateOf<LiveSession?>(null) }
    LaunchedEffect(current) { if (current != null) lastKnown = current }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val actionsBusy = ws.busy != null || live.disconnectingId != null

    val snackbar = remember { SnackbarHostState() }
    val liveMsg = live.messageResId?.let { id -> live.messageArg?.let { stringResource(id, it) } ?: stringResource(id) }
    LaunchedEffect(liveMsg) { if (liveMsg != null) { snackbar.showSnackbar(liveMsg); onLiveMessageShown() } }
    val wsMsg = ws.messageResId?.let { id -> ws.messageArg?.let { stringResource(id, it) } ?: stringResource(id) }
    LaunchedEffect(wsMsg) { if (wsMsg != null) { snackbar.showSnackbar(wsMsg); onWorkspaceMessageShown() } }

    // ── أساسيات مشتقة تُستعمل في عدة بطاقات وفي المشاركة ──
    val loadedActivity = activity as? UserActivityState.Loaded
    val subProfileId = ws.subscription?.profileId?.takeIf { it.isNotBlank() }
    val routerProfileName = loadedActivity?.snapshot?.profile
    val pkg = profiles.firstOrNull { subProfileId != null && it.id == subProfileId }
        ?: profiles.firstOrNull { routerProfileName != null && it.linkedProfileName == routerProfileName }
    val validity = remember(loadedActivity, pkg, ws.subscription, ws.record) {
        ValidityRules.resolve(
            loadedActivity?.snapshot, pkg, loadedActivity?.analysis?.firstUseEpoch?.let { java.time.Instant.ofEpochSecond(it) },
            (ws.subscription?.startDate?.takeIf { it.isNotBlank() } ?: ws.record?.createdAt?.takeIf { it.isNotBlank() })
                ?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() },
            ws.subscription, java.time.Instant.now(), java.time.ZoneId.systemDefault()
        )
    }
    val subNow = ws.subscription
    val recNow = ws.record
    val statusText = when {
        subNow != null -> stringResource(subNow.status.labelRes())
        recNow != null -> stringResource(recNow.status.labelRes())
        else -> NA
    }
    // كلمة المرور المعروفة دون أي طلب إضافي: المحلولة، ثم صف الراوتر الذي جلبته الإحصاءات، ثم الاشتراك
    val knownPassword = ws.password
        ?: loadedActivity?.snapshot?.password?.takeIf { it.isNotBlank() }
        ?: ws.subscription?.routerPassword?.takeIf { it.isNotBlank() }

    // ── النسخ والمشاركة ──
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var showPassword by remember(username) { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val copiedFmt = stringResource(R.string.ws_copied_fmt)
    val passwordUnavailable = stringResource(R.string.ws_password_unavailable)
    val usernameLabel = stringResource(R.string.ws_f_username)
    val passwordLabel = stringResource(R.string.ws_f_password)
    fun copyText(label: String, value: String) {
        clipboard.setText(AnnotatedString(value))
        scope.launch { snackbar.showSnackbar(copiedFmt.format(label)) }
    }
    // الإحصاءات (تراكمي + الجلسة الجارية) تُعرض في المشاركة فقط بعد أن تستقر أقسامها المؤجَّلة (نجاحاً أو فشلاً)
    val statsSettled = ws.stats is SectionState.Loaded || ws.stats is SectionState.Failed
    val activitySettled = activity is UserActivityState.Loaded || activity is UserActivityState.Failed
    val shareReady = statsSettled && activitySettled && !ws.accountLoading
    val statsValue = (ws.stats as? SectionState.Loaded)?.value
    // عدّادات صف المستخدم تشمل الجلسة الجارية أصلاً: لا تُضاف إليها ثانيةً (وإلا تضاعف الرقم)
    val liveDl = if (statsValue?.includesLive == true) 0L else current?.downloadBytes ?: 0L
    val liveUp = if (statsValue?.includesLive == true) 0L else current?.uptimeSeconds ?: 0L
    val totalDownload: Long? = if (ws.stats is SectionState.Loaded) (statsValue?.totalDownloadBytes ?: 0L) + liveDl else null
    val totalUptime: Long? = if (ws.stats is SectionState.Loaded) (statsValue?.totalUptimeSeconds ?: 0L) + liveUp else null
    val liveUl = if (statsValue?.includesLive == true) 0L else current?.uploadBytes ?: 0L
    // إجمالي الاستخدام = تحميل + رفع (حركة البيانات الكلية)
    val totalTraffic: Long? = if (ws.stats is SectionState.Loaded) (statsValue?.totalBytes ?: 0L) + liveDl + liveUl else null
    // «استُخدم/فُعِّل من قبل»: له جلسات مسجَّلة، أو متصل الآن، أو بدأت صلاحيته
    val usedBefore = statsValue != null || current != null || validity?.started == true
    val shareUsage = if (!usedBefore) null else UserShareText.Usage(
        start = (loadedActivity?.analysis?.firstUseEpoch?.let { it * 1000 } ?: statsValue?.trackingSinceMs)?.let(::formatDateTime),
        remaining = shareRemainingText(validity?.expiresAt, ValidityRules.isUnlimited(pkg), java.time.Instant.now()),
        total = totalTraffic?.let { formatLimitBytes(it) },
        uptime = totalUptime?.let { formatSessionDuration(it) }
    )
    val shareLabels = UserShareText.Labels(
        username = stringResource(R.string.ws_share_username), password = stringResource(R.string.ws_share_password),
        status = stringResource(R.string.ws_share_status), start = stringResource(R.string.ws_share_start),
        remaining = stringResource(R.string.ws_share_remaining), total = stringResource(R.string.ws_share_total),
        uptime = stringResource(R.string.ws_share_uptime)
    )
    val chooserTitle = stringResource(R.string.ws_share_chooser)
    // بعد استقرار الأقسام المؤجَّلة تُحلّ كلمة المرور إن لم تكن معروفة (مصادر رخيصة أولاً) فتظهر في البطاقة جاهزة للنسخ
    LaunchedEffect(shareReady, knownPassword == null) {
        if (shareReady && knownPassword == null) onResolvePassword()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            MgtikTopAppBar(
                title = {
                    Column {
                        Text(username)
                        Text(
                            liveStatusText(live), style = MaterialTheme.typography.bodySmall,
                            color = if (live.source == LiveDataSource.LIVE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
                actions = {
                    if (ws.accountLoading || live.isRefreshing) {
                        MgtikSpinner(Modifier.padding(Dimens.SpaceMD).size(Dimens.IconSizeLarge), strokeWidth = Dimens.SpaceXXS)
                    } else {
                        IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, stringResource(R.string.ws_act_refresh)) }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
            verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)
        ) {
            if (live.source == LiveDataSource.CACHED && live.lastSuccessAt != null) {
                item {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(Dimens.RadiusSM)) {
                        Text(
                            stringResource(
                                if (live.errorIsConnectivity) R.string.live_stale_router_fmt else R.string.live_stale_data_fmt,
                                formatClock(live.lastSuccessAt)
                            ),
                            modifier = Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
            item {
                AccountCard(
                    username, ws, current ?: lastKnown, current, validity, ValidityRules.isUnlimited(pkg),
                    statusText = statusText, password = knownPassword, showPassword = showPassword,
                    onTogglePassword = { showPassword = !showPassword },
                    onCopyUsername = { copyText(usernameLabel, username) },
                    onCopyPassword = {
                        val pw = knownPassword
                        if (pw != null) copyText(passwordLabel, pw)
                        else scope.launch {
                            val resolved = onResolvePassword()
                            if (resolved != null) copyText(passwordLabel, resolved) else snackbar.showSnackbar(passwordUnavailable)
                        }
                    }
                )
            }
            item { CurrentSessionCard(live, current, lastKnown) }
            item { LifetimeCard(ws, current) }
            item {
                val subProfileId = ws.subscription?.profileId?.takeIf { it.isNotBlank() }
                val routerProfile = (activity as? UserActivityState.Loaded)?.snapshot?.profile
                UserActivityPanel(
                    activity, onRetryActivity,
                    profile = profiles.firstOrNull { subProfileId != null && it.id == subProfileId }
                        ?: profiles.firstOrNull { routerProfile != null && it.linkedProfileName == routerProfile },
                    assignedAt = ws.subscription?.startDate?.takeIf { it.isNotBlank() } ?: ws.record?.createdAt?.takeIf { it.isNotBlank() },
                    subscription = ws.subscription,
                    workspaceStyle = true
                )
            }
            item {
                ActionsCard(
                    ws = ws, live = live, current = current, busy = actionsBusy,
                    onDisconnect = { confirm = Confirm.DISCONNECT },
                    onDisable = { confirm = Confirm.DISABLE },
                    onEnable = { confirm = Confirm.ENABLE },
                    onOpenFullProfile = onOpenFullProfile, onOpenSubscription = onOpenSubscription,
                    shareReady = shareReady, sharing = sharing,
                    onShare = {
                        if (!sharing) {
                            sharing = true
                            scope.launch {
                                try {
                                    val pw = knownPassword ?: onResolvePassword()
                                    val text = UserShareText.build(shareLabels, username, pw, statusText, shareUsage)
                                    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                                    context.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } finally {
                                    sharing = false
                                }
                            }
                        }
                    }
                )
            }
            item { HistoryHeader(ws, onLoadHistory) }
            when (val h = ws.history) {
                is SectionState.Loaded -> if (h.value.isEmpty()) {
                    item { Note(stringResource(R.string.ws_h_empty)) }
                } else {
                    items(h.value, key = { it.sessionKey }) { HistoryRow(it) }
                }
                is SectionState.Failed -> item { Note(stringResource(h.errorResId), error = true) }
                SectionState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                SectionState.NotLoaded -> Unit
            }
            item { ActivitySection(ws.activity) }
            item { Spacer(Modifier.height(Dimens.SpaceXL)) }
        }
    }

    confirm?.let { c ->
        val (title, body, label) = when (c) {
            Confirm.DISCONNECT -> Triple(stringResource(R.string.live_disconnect_title, username), stringResource(R.string.live_disconnect_body), R.string.live_disconnect_confirm)
            Confirm.DISABLE -> Triple(stringResource(R.string.ws_disable_title, username), stringResource(R.string.ws_disable_body), R.string.ws_act_disable)
            Confirm.ENABLE -> Triple(stringResource(R.string.ws_enable_title, username), stringResource(R.string.ws_enable_body), R.string.ws_act_enable)
        }
        MgtikConfirmSheet(
            title = title,
            body = body,
            confirmLabel = stringResource(label),
            destructive = c == Confirm.DISCONNECT || c == Confirm.DISABLE,
            onConfirm = {
                when (c) {
                    Confirm.DISCONNECT -> current?.let(onDisconnect)
                    Confirm.DISABLE -> onDisable()
                    Confirm.ENABLE -> onEnable()
                }
            },
            onDismiss = { confirm = null }
        )
    }
}

// ───────────── البطاقات ─────────────

@Composable
private fun SectionCard(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    val text = stringResource(title)
    MgtikCollapsibleSection(title = text, stateKey = "ws_section_$title", content = content)
}

/** أقل ارتفاع لصف معلومات بسطر واحد: يوحّد إيقاع الصفوف سواء احتوى الصف أيقونة نسخ أو زراً أم لا. */
private val InfoRowMinHeight = 46.dp

/** صف معلومات بأعمدة متساوية ومحاذاة رأسية مركزية؛ كل أقسام الشاشة تبني صفوفها منه. */
@Composable
private fun InfoRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically, content = content)
}

/** فاصل خفيف بين مجموعات الحقول المتجانسة داخل القسم الواحد. */
@Composable
private fun GroupDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

/** عمودان متساويان؛ الحقل الثاني الفارغ يترك نصف الصف خالياً (دون نص شبحي) فيبقى الحقل الوحيد على محاذاة العمود الأول. */
@Composable
private fun Pair2(l1: String, v1: String, l2: String, v2: String) {
    InfoRow {
        Field(l1, v1, Modifier.weight(1f))
        if (l2.isNotBlank() || v2.isNotBlank()) Field(l2, v2, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier = Modifier) = InfoCell(label, value, modifier)

/** حقل قابل للنسخ بالضغط عليه كله؛ [trailing] اختياري (مثل زر إظهار كلمة المرور) ولا ينسخ عند الضغط عليه. */
@Composable
private fun CopyField(label: String, value: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) =
    InfoCell(label, value, modifier, trailing, onClick)

/**
 * خلية معلومات موحّدة: عنوان صغير فوق قيمة، بالحشوة والارتفاع الأدنى نفسيهما سواء كانت قابلة للنسخ أم لا
 * (كانت الحقول العادية بلا حشوة فتنحرف عن القابلة للنسخ في الصف نفسه). أيقونة النسخ بحجم واحد ملاصقة للقيمة.
 */
@Composable
private fun InfoCell(label: String, value: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Row(modifier.heightIn(min = InfoRowMinHeight), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(Dimens.RadiusSM))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = Dimens.SpaceXS),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (onClick != null) {
                Icon(
                    Icons.Default.ContentCopy, contentDescription = stringResource(R.string.ws_copy_hint),
                    modifier = Modifier.size(Dimens.IconSizeSmall), tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text, style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun AccountCard(
    username: String, ws: UserWorkspaceUiState, session: LiveSession?, connectedNow: LiveSession?, validity: ValidityMeter?, validityUnlimited: Boolean,
    statusText: String, password: String?, showPassword: Boolean,
    onTogglePassword: () -> Unit, onCopyUsername: () -> Unit, onCopyPassword: () -> Unit
) {
    SectionCard(R.string.ws_section_account) {
        if (ws.accountLoading && ws.record == null && ws.subscription == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        ws.accountErrorResId?.let { Note(stringResource(it), error = true) }
        val rec = ws.record
        val sub = ws.subscription
        val typeText = when {
            ws.isSubscriber -> stringResource(R.string.ws_type_subscription)
            rec != null -> stringResource(R.string.ws_type_normal)
            ws.accountLoading || ws.accountErrorResId != null -> NA
            else -> stringResource(R.string.ws_type_unmanaged)
        }
        // ── المجموعة 1: بيانات الدخول والحالة (الضغط على اسم المستخدم أو كلمة المرور ينسخه) ──
        InfoRow {
            CopyField(stringResource(R.string.ws_f_username), username, Modifier.weight(1f), onClick = onCopyUsername)
            Field(stringResource(R.string.ws_f_type), typeText, Modifier.weight(1f))
        }
        InfoRow {
            CopyField(
                stringResource(R.string.ws_f_password),
                when {
                    password == null -> NA
                    showPassword -> password
                    else -> "••••••••"
                },
                Modifier.weight(1f), onClick = onCopyPassword,
                trailing = if (password != null) {
                    {
                        IconButton(onClick = onTogglePassword, modifier = Modifier.size(40.dp)) {
                            Icon(
                                if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = stringResource(R.string.login_show_password),
                                modifier = Modifier.size(Dimens.IconSizeMedium)
                            )
                        }
                    }
                } else null
            )
            Field(stringResource(R.string.ws_f_status), statusText, Modifier.weight(1f))
        }
        GroupDivider()
        // ── المجموعة 2: المالك والباقة ──
        Pair2(
            stringResource(R.string.ws_f_owner), ws.ownerName ?: NA,
            stringResource(R.string.ws_f_package), sub?.profileName?.takeIf { it.isNotBlank() } ?: session?.profile ?: NA
        )
        Pair2(
            stringResource(R.string.ws_f_category), sub?.profileClassificationSnapshot?.takeIf { it.isNotBlank() } ?: NA,
            stringResource(R.string.ws_f_profile), sub?.routerProfileName?.takeIf { it.isNotBlank() } ?: session?.profile ?: NA
        )
        GroupDivider()
        // ── المجموعة 3: التواريخ ──
        Pair2(
            stringResource(R.string.ws_f_created), (rec?.createdAt ?: sub?.createdAt)?.takeIf { it.isNotBlank() }?.let(::formatIsoDateTime) ?: NA,
            stringResource(R.string.ws_f_expiry), when {
                validity?.expiresAt != null -> formatIsoDateTime(validity.expiresAt.toString())
                validity != null && !validity.started -> stringResource(R.string.ua_validity_not_started)
                validityUnlimited -> stringResource(R.string.profile_validity_unlimited)
                else -> NA
            }
        )
        GroupDivider()
        // ── المجموعة 4: المزامنة والاتصال ──
        val syncText = when (rec?.syncStatus) {
            UserSyncStatus.SYNCED -> stringResource(R.string.ws_sync_synced)
            UserSyncStatus.PENDING -> stringResource(R.string.ws_sync_pending)
            UserSyncStatus.FAILED -> stringResource(R.string.ws_sync_failed)
            null -> NA
        }
        Pair2(
            stringResource(R.string.ws_f_sync), syncText,
            stringResource(R.string.ws_f_ip), connectedNow?.address?.ifBlank { null } ?: NA
        )
        Pair2(stringResource(R.string.ws_f_mac), connectedNow?.macAddress?.ifBlank { null } ?: NA, "", "")
        if (!ws.accountLoading && rec == null && sub == null && ws.accountErrorResId == null) Note(stringResource(R.string.ws_unmanaged_note))
    }
}

@Composable
private fun CurrentSessionCard(live: LiveSessionsUiState, current: LiveSession?, lastKnown: LiveSession?) {
    SectionCard(R.string.ws_section_session) {
        when {
            current != null -> {
                Pair2(stringResource(R.string.active_users_f_uptime), formatSessionDuration(current.uptimeSeconds),
                    stringResource(R.string.active_users_f_started),
                    current.startedEpochSeconds?.let { formatClock(it * 1000) } ?: NA)
                Pair2(stringResource(R.string.active_users_f_download), formatLimitBytes(current.downloadBytes),
                    stringResource(R.string.active_users_f_upload), formatLimitBytes(current.uploadBytes))
                Pair2(stringResource(R.string.ws_s_total), formatLimitBytes(current.totalBytes), "", "")
                Pair2(stringResource(R.string.active_users_f_ip), current.address.ifBlank { NA },
                    stringResource(R.string.active_users_f_mac), current.macAddress.ifBlank { NA })
                Pair2(stringResource(R.string.active_users_f_profile), current.profile ?: NA, "", "")
                live.lastSuccessAt?.let { Note(stringResource(R.string.ws_s_updated_fmt, formatClock(it))) }
            }
            lastKnown != null && live.source == LiveDataSource.LIVE -> {
                Text(stringResource(R.string.ws_s_ended_title), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                Note(stringResource(R.string.ws_s_ended_body_fmt, formatClock(live.lastSuccessAt ?: 0L)))
                Pair2(stringResource(R.string.active_users_f_uptime), formatSessionDuration(lastKnown.uptimeSeconds),
                    stringResource(R.string.ws_s_total), formatLimitBytes(lastKnown.totalBytes))
            }
            lastKnown != null -> {
                Text(stringResource(R.string.ws_s_unverified), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                Pair2(stringResource(R.string.active_users_f_uptime), formatSessionDuration(lastKnown.uptimeSeconds),
                    stringResource(R.string.ws_s_total), formatLimitBytes(lastKnown.totalBytes))
            }
            live.source == LiveDataSource.LIVE -> Note(stringResource(R.string.ws_s_not_connected))
            live.errorResId != null -> Note(stringResource(R.string.ws_s_unverified), error = true)
            else -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun LifetimeCard(ws: UserWorkspaceUiState, current: LiveSession?) {
    SectionCard(R.string.ws_section_lifetime) {
        when (val st = ws.stats) {
            SectionState.NotLoaded, SectionState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is SectionState.Failed -> Note(stringResource(st.errorResId), error = true)
            is SectionState.Loaded -> {
                val s = st.value
                if (s == null) {
                    // لا نعرض أصفاراً: لا سجل بعد = غير متاح
                    Note(stringResource(R.string.ws_l_unavailable))
                } else {
                    val addLive = !s.includesLive
                    val up = s.totalUptimeSeconds + if (addLive) current?.uptimeSeconds ?: 0L else 0L
                    val dl = s.totalDownloadBytes + if (addLive) current?.downloadBytes ?: 0L else 0L
                    val ul = s.totalUploadBytes + if (addLive) current?.uploadBytes ?: 0L else 0L
                    Pair2(stringResource(R.string.ws_l_total_uptime), formatSessionDuration(up),
                        stringResource(R.string.ws_l_session_count),
                        if (s.sessionCountKnown) (s.closedSessionCount + if (current != null) 1 else 0).toString() else NA)
                    Pair2(stringResource(R.string.ws_l_total_download), formatLimitBytes(dl),
                        stringResource(R.string.ws_l_total_upload), formatLimitBytes(ul))
                    Pair2(stringResource(R.string.ws_l_total_traffic), formatLimitBytes(dl + ul),
                        stringResource(R.string.ws_l_last_seen),
                        if (current != null) stringResource(R.string.ws_l_last_seen_now) else s.lastSeenAtMs?.let(::formatDateTime) ?: NA)
                    Pair2(stringResource(R.string.ws_l_last_duration), s.lastSessionDurationSeconds?.let { formatSessionDuration(it) } ?: NA, "", "")
                    s.trackingSinceMs?.let { Note(stringResource(R.string.ws_l_since_fmt, formatDateTime(it))) }
                    if (current != null && addLive) Note(stringResource(R.string.ws_l_includes_current))
                }
            }
        }
    }
}

@Composable
private fun ActionsCard(
    ws: UserWorkspaceUiState, live: LiveSessionsUiState, current: LiveSession?, busy: Boolean,
    onDisconnect: () -> Unit, onDisable: () -> Unit, onEnable: () -> Unit,
    onOpenFullProfile: (String) -> Unit, onOpenSubscription: (String) -> Unit,
    shareReady: Boolean, sharing: Boolean, onShare: () -> Unit
) {
    val rec = ws.record
    val shape = RoundedCornerShape(Dimens.RadiusSM)
    SectionCard(R.string.ws_section_actions) {
        OutlinedButton(onClick = onShare, shape = shape, modifier = Modifier.fillMaxWidth(), enabled = shareReady && !sharing) {
            if (sharing || !shareReady) MgtikSpinner(Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS)
            else Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Dimens.SpaceSM))
            Text(stringResource(if (shareReady) R.string.ws_act_share else R.string.ws_share_preparing))
        }
        OutlinedButton(
            onClick = onDisconnect, shape = shape, modifier = Modifier.fillMaxWidth(),
            enabled = current != null && live.source == LiveDataSource.LIVE && !busy
        ) {
            if (live.disconnectingId != null) MgtikSpinner(Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS)
            else Text(stringResource(R.string.live_disconnect_btn))
        }
        if (ws.isSubscriber) {
            Note(stringResource(R.string.ws_act_subscriber_note))
        } else if (rec != null) {
            if (rec.status == UserRecordStatus.DISABLED) {
                Button(onClick = onEnable, shape = shape, modifier = Modifier.fillMaxWidth(), enabled = !busy) {
                    if (ws.busy == WorkspaceAction.ENABLE) MgtikSpinner(Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS)
                    else Text(stringResource(R.string.ws_act_enable))
                }
            } else {
                Button(
                    onClick = onDisable, shape = shape, modifier = Modifier.fillMaxWidth(),
                    enabled = rec.status == UserRecordStatus.ACTIVE && !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    if (ws.busy == WorkspaceAction.DISABLE) MgtikSpinner(Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS)
                    else Text(stringResource(R.string.ws_act_disable))
                }
            }
        }
        if (rec != null) {
            OutlinedButton(onClick = { onOpenFullProfile(rec.recordUuid) }, shape = shape, modifier = Modifier.fillMaxWidth(), enabled = !ws.isSubscriber) {
                Text(stringResource(R.string.ws_act_profile))
            }
        }
        ws.subscription?.let { sub ->
            OutlinedButton(onClick = { onOpenSubscription(sub.id) }, shape = shape, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ws_act_subscription))
            }
        }
    }
}

@Composable
internal fun HistoryHeader(ws: UserWorkspaceUiState, onLoad: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Text(stringResource(R.string.ws_section_history), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
        Note(stringResource(R.string.ws_h_note))
        (ws.history as? SectionState.Loaded)?.value?.takeIf { it.isNotEmpty() }?.let { Note(stringResource(R.string.ws_h_count_fmt, it.size)) }
        OutlinedButton(
            onClick = onLoad, enabled = ws.history !is SectionState.Loading,
            shape = RoundedCornerShape(Dimens.RadiusSM), modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(if (ws.history is SectionState.NotLoaded) R.string.ws_h_load else R.string.ws_h_reload)) }
    }
}

@Composable
internal fun HistoryRow(s: TrackedSession) {
    var expanded by remember(s.sessionKey) { mutableStateOf(false) }
    val est = stringResource(R.string.ws_h_estimated)
    Card(
        shape = RoundedCornerShape(Dimens.RadiusMD),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Pair2(
                stringResource(R.string.ws_h_start), formatDateTime(s.startedAtMs) + if (s.startEstimated) " $est" else "",
                stringResource(R.string.ws_h_end), (s.endedAtMs?.let(::formatDateTime) ?: NA) + if (s.endEstimated) " $est" else ""
            )
            Pair2(
                stringResource(R.string.ws_h_duration), formatSessionDuration(s.durationSeconds),
                stringResource(R.string.ws_l_total_traffic), formatLimitBytes(s.totalBytes)
            )
            if (expanded) {
                Pair2(stringResource(R.string.active_users_f_download), formatLimitBytes(s.downloadBytes),
                    stringResource(R.string.active_users_f_upload), formatLimitBytes(s.uploadBytes))
                Pair2(stringResource(R.string.active_users_f_ip), s.address.ifBlank { NA }, stringResource(R.string.active_users_f_mac), s.macAddress.ifBlank { NA })
                // حقلان لا يوفرهما سجل User Manager (البروفايل وسبب الإنهاء): لا يُعرضان صفاً دائم «غير متاح»
                s.profile?.let { Pair2(stringResource(R.string.active_users_f_profile), it, "", "") }
                s.endReason?.let { Field(stringResource(R.string.ws_h_reason), stringResource(it.labelRes())) }
            }
        }
    }
}

@Composable
internal fun ActivitySection(activity: SectionState<List<AuditLog>>) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Text(stringResource(R.string.ws_section_activity), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
        Note(stringResource(R.string.ws_a_local_note))
        when (activity) {
            SectionState.NotLoaded, SectionState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is SectionState.Failed -> Note(stringResource(activity.errorResId), error = true)
            is SectionState.Loaded -> if (activity.value.isEmpty()) Note(stringResource(R.string.ws_a_empty)) else {
                MgtikTimeline(
                    activity.value.map { log ->
                        TimelineEntry(title = log.action, time = formatDateTime(log.timestamp), detail = log.detail)
                    }
                )
            }
        }
    }
}

// ───────────── تسميات ─────────────

@StringRes
private fun SessionEndReason.labelRes(): Int = when (this) {
    SessionEndReason.DISAPPEARED -> R.string.ws_reason_disappeared
    SessionEndReason.RECONNECTED -> R.string.ws_reason_reconnected
    SessionEndReason.DISCONNECTED_BY_ADMIN -> R.string.ws_reason_admin
    SessionEndReason.ACCOUNT_DISABLED -> R.string.ws_reason_disabled
}

@StringRes
private fun UserRecordStatus.labelRes(): Int = when (this) {
    UserRecordStatus.ACTIVE -> R.string.ws_status_active
    UserRecordStatus.DISABLED -> R.string.ws_status_disabled
    UserRecordStatus.EXPIRED -> R.string.ws_status_expired
}

@StringRes
private fun SubscriptionStatus.labelRes(): Int = when (this) {
    SubscriptionStatus.DRAFT -> R.string.ws_sub_draft
    SubscriptionStatus.SCHEDULED -> R.string.ws_sub_scheduled
    SubscriptionStatus.ACTIVE -> R.string.ws_status_active
    SubscriptionStatus.EXPIRED -> R.string.ws_status_expired
    SubscriptionStatus.SUSPENDED -> R.string.ws_sub_suspended
    SubscriptionStatus.CANCELLED -> R.string.ws_sub_cancelled
}
