package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import ps.mgtik.hotspot.ui.components.stats.ActivityPanelPart
import ps.mgtik.hotspot.ui.components.um.UserPackagesSection
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import android.content.Intent
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Share
import ps.mgtik.hotspot.domain.usecase.UserShareText
import ps.mgtik.hotspot.domain.usecase.MissingFromRouterRules
import ps.mgtik.hotspot.domain.usecase.MissingReason
import ps.mgtik.hotspot.ui.viewmodel.UsageStatsState
import ps.mgtik.hotspot.ui.components.live.formatSessionDuration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import ps.mgtik.hotspot.domain.usecase.ConnectionStatus
import ps.mgtik.hotspot.domain.usecase.UsageMeter
import ps.mgtik.hotspot.domain.usecase.UserStatus
import ps.mgtik.hotspot.domain.usecase.UserStatusResolver
import ps.mgtik.hotspot.ui.components.stats.ConnectionBadge
import ps.mgtik.hotspot.ui.components.stats.UserStatusBadge
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.usecase.UserDetailRules
import ps.mgtik.hotspot.ui.util.LocalCurrencySymbol
import ps.mgtik.hotspot.ui.dialogs.RenewPackageDialog
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.subscription.SubscriptionLink
import ps.mgtik.hotspot.domain.subscription.SubscriptionLinkResolver
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.util.formatDateTime12
import ps.mgtik.hotspot.ui.util.formatIsoDateTime
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.formatLimitDuration
import ps.mgtik.hotspot.ui.viewmodel.LiveDataSource
import ps.mgtik.hotspot.ui.viewmodel.LiveSessionsUiState
import ps.mgtik.hotspot.ui.viewmodel.forUser
import ps.mgtik.hotspot.ui.viewmodel.SectionState
import ps.mgtik.hotspot.ui.viewmodel.UserActivityState
import ps.mgtik.hotspot.ui.viewmodel.UserWorkspaceUiState
import androidx.compose.foundation.lazy.items
import ps.mgtik.hotspot.ui.viewmodel.UserDetailViewModel
import ps.mgtik.hotspot.ui.components.stats.UserActivityPanel
import ps.mgtik.hotspot.ui.viewmodel.UsersViewModel
import ps.mgtik.hotspot.ui.designsystem.MgtikCollapsibleSection
import ps.mgtik.hotspot.ui.designsystem.MgtikConfirmSheet

/**
 * S16D_UserDetailScreen - صفحة تفاصيل مستخدم مستقلة (تُفتح بالضغط على المستخدم في S16).
 *
 * مصادر البيانات (لا منطق مكرر ولا قيم افتراضية معروضة كأنها فعلية — غير المتاح يُعرض «غير متاح»):
 *  - الإداري: سجل المستخدم (UsersViewModel) + الاشتراك + المالك + الباقة/الفئة/التصنيف من الباقات السحابية.
 *  - التشغيلي: الجلسة الحية (LiveSessionsViewModel المشترك) + قراءة حساب الراوتر (UserDetailViewModel، للعرض فقط).
 *  - التعديل: شاشة التعديل الحالية (S16E: المالك والقيود فقط، بتحقق وعرض نتيجة)؛ البيانات التشغيلية لا تُعدَّل من هنا.
 *  - الإجراءات: نفس إجراءات بطاقة S16 عبر UsersViewModel نفسه.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S16_UserDetailScreen(
    recordUuid: String,
    usersViewModel: UsersViewModel,
    detailViewModel: UserDetailViewModel,
    liveSessions: LiveSessionsUiState,
    owners: List<OwnerAccount>,
    ownerNameIndex: List<OwnerAccount> = owners,
    subscriptions: List<Subscription>,
    subscriptionsLoaded: Boolean,
    profiles: List<Profile>,
    categories: List<ProfileCategory>,
    classifications: List<ProfileClassification>,
    onEdit: (String) -> Unit,
    onOpenSubscription: (String) -> Unit,
    onOpenQueue: () -> Unit,
    ws: UserWorkspaceUiState,
    onLoadHistory: () -> Unit,
    activity: UserActivityState,
    onLoadActivity: (username: String) -> Unit,
    onRetryActivity: () -> Unit,
    onRecordChanged: () -> Unit,
    onDisconnect: (LiveSession) -> Unit,
    onLiveMessageShown: () -> Unit,
    onBack: () -> Unit
) {
    val usersState by usersViewModel.uiState.collectAsState()
    val detail by detailViewModel.uiState.collectAsState()
    val record = usersState.managedUsers.firstOrNull { it.recordUuid == recordUuid }
    // الحالة المشتركة قد تعود لمستخدم آخر لإطار واحد قبل open(): لا نعرض بياناته
    val wsView = if (record != null) ws.forUser(record.routerUsername, accountLoading = false) else ws
    val liveNow = liveSessions.sessions.firstOrNull { it.username == record?.routerUsername }
    var showDisconnect by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    var showArchive by remember { mutableStateOf(false) }
    var showDeleteRouter by remember { mutableStateOf(false) }
    var showRenew by remember { mutableStateOf(false) }
    var showPassword by remember(recordUuid) { mutableStateOf(false) }

    // تحميل الجزء التشغيلي، ويُعاد بعد تغيّر حالة السجل (تفعيل/تعطيل/مزامنة) كي لا تبقى لقطة الراوتر قديمة
    LaunchedEffect(recordUuid, record?.routerUsername, record?.status, record?.syncStatus, record?.updatedAt) {
        record?.routerUsername?.let { detailViewModel.open(recordUuid, it) }
    }

    // تحليل النشاط من UM Log (مشترك مع مساحة المستخدم في Overview)
    LaunchedEffect(record?.routerUsername) { record?.routerUsername?.let(onLoadActivity) }

    // تغيّر حالة السجل بعد ظهوره (تفعيل/تعطيل/مزامنة): تحديث النشاط والجلسات الحية (لا عند أول ظهور)
    var prevKey by remember(recordUuid) { mutableStateOf<Pair<Any?, Any?>?>(null) }
    val changeKey: Pair<Any?, Any?>? = record?.let { it.status to it.updatedAt }
    LaunchedEffect(changeKey) {
        val p = prevKey
        if (p != null && changeKey != null && p != changeKey) onRecordChanged()
        prevKey = changeKey
    }

    val liveMessage = liveSessions.messageResId?.let { id -> liveSessions.messageArg?.let { stringResource(id, it) } ?: stringResource(id) }
    LaunchedEffect(liveMessage) {
        if (liveMessage != null) { snackbarHostState.showSnackbar(liveMessage); onLiveMessageShown() }
    }

    // اختفاء السجل بعد ظهوره (أُرشف فعلاً) ⇒ العودة للقائمة
    var seen by remember(recordUuid) { mutableStateOf(false) }
    LaunchedEffect(record != null) {
        if (record != null) seen = true else if (seen) onBack()
    }

    val messageResId = usersState.successMessageResId ?: usersState.warningMessageResId ?: usersState.errorMessageResId
    val messageText = messageResId?.let { stringResource(it) }
    LaunchedEffect(messageResId) {
        if (messageText != null) {
            snackbarHostState.showSnackbar(messageText)
            usersViewModel.clearMessages()
        }
    }

    if (showDisconnect && record != null && liveNow != null) {
        MgtikConfirmSheet(
            title = stringResource(R.string.live_disconnect_title, record.routerUsername),
            body = stringResource(R.string.live_disconnect_body),
            confirmLabel = stringResource(R.string.live_disconnect_confirm),
            onConfirm = { onDisconnect(liveNow) },
            onDismiss = { showDisconnect = false }
        )
    }
    if (showArchive && record != null) {
        var reason by remember(record.recordUuid) { mutableStateOf("") }
        MgtikConfirmSheet(
            title = stringResource(R.string.user_archive_title, record.routerUsername),
            body = stringResource(R.string.user_archive_body),
            confirmLabel = stringResource(R.string.profile_menu_archive),
            destructive = true,
            confirmEnabled = reason.isNotBlank(),
            onConfirm = { usersViewModel.archiveUser(record.recordUuid, reason.trim()) },
            onDismiss = { showArchive = false }
        ) {
            if (record.recordUuid in usersState.missingKeys || usersState.usage is UsageStatsState.Loaded && MissingFromRouterRules.evaluate(listOf(record), usersState.missingKeys, (usersState.usage as UsageStatsState.Loaded).snapshot).isNotEmpty()) {
                Text(stringResource(R.string.user_archive_body_missing), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it },
                label = { Text(stringResource(R.string.user_archive_reason)) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
    if (showDeleteRouter && record != null) {
        MgtikConfirmSheet(
            title = stringResource(R.string.user_delete_router_title, record.routerUsername),
            body = stringResource(R.string.user_delete_router_body),
            confirmLabel = stringResource(R.string.user_action_delete_router),
            destructive = true,
            onConfirm = { usersViewModel.deleteFromRouter(record.recordUuid) },
            onDismiss = { showDeleteRouter = false }
        )
    }
    if (showRenew && record != null) {
        RenewPackageDialog(
            username = record.routerUsername,
            packages = profiles.filter {
                it.status == ProfileStatus.ACTIVE && it.id.isNotBlank() &&
                    ps.mgtik.hotspot.domain.usecase.SystemClassRules.classOf(it, categories) == SystemClass.NORMAL
            },
            busy = usersState.isProcessing,
            onConfirm = { choice -> usersViewModel.renewPackage(record.recordUuid, choice); showRenew = false },
            onDismiss = { showRenew = false }
        )
    }

    // ── النسخ والمشاركة (نفس سلوك S31): الحالة والنصوص تُعرَّف قبل أي return مبكر ──
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val copiedFmt = stringResource(R.string.ws_copied_fmt)
    val credentialsCopiedMsg = stringResource(R.string.ud_credentials_copied)
    val usernameLabel = stringResource(R.string.ws_f_username)
    val passwordLabel = stringResource(R.string.ws_f_password)
    val shareLabels = UserShareText.Labels(
        username = stringResource(R.string.ws_share_username), password = stringResource(R.string.ws_share_password),
        status = stringResource(R.string.ws_share_status), start = stringResource(R.string.ws_share_start),
        remaining = stringResource(R.string.ws_share_remaining), total = stringResource(R.string.ws_share_total),
        uptime = stringResource(R.string.ws_share_uptime)
    )
    val userDataCopiedMsg = stringResource(R.string.ud_user_data_copied)
    fun copyText(label: String, value: String) {
        clipboard.setText(AnnotatedString(value))
        scope.launch { snackbarHostState.showSnackbar(copiedFmt.format(label)) }
    }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.ud_title))
                        record?.let { Text(it.routerUsername, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    IconButton(onClick = { detailViewModel.refresh(); onRetryActivity() }, enabled = record != null) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.ud_btn_refresh))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (record == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (usersState.isUsersLoading) MgtikSpinner()
                else Text(stringResource(R.string.ud_not_found), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Scaffold
        }

        val link = if (record.systemClass == SystemClass.SUBSCRIPTION && subscriptionsLoaded)
            SubscriptionLinkResolver.resolve(record, subscriptions) else null
        val sub: Subscription? = (link as? SubscriptionLink.Found)?.subscription
        val router: RouterUserSnapshot? = detail.router.valueOrNull()
        val storedPassword: String? = detail.storedPassword.valueOrNull()
        val liveSession = liveSessions.sessions.firstOrNull { it.username.trim().equals(record.routerUsername.trim(), ignoreCase = true) }
        val isAr = java.util.Locale.getDefault().language == "ar"

        // الباقة/الفئة/التصنيف: ربط الاشتراك بمعرّف الباقة، وغيره باسم بروفايل الراوتر (لا تخمين عند عدم التطابق)
        // رابط الباقة وقت الإنشاء من السحابة (دفعة/فردي): احتياط حين لا تتوفر قراءة الراوتر (غير متصل/فشل) كي لا تُفقد الباقة
        val adminLink: UserAdminDetails? = detail.admin.valueOrNull()
        val routerProfileName = router?.profile ?: sub?.routerProfileName?.takeIf { it.isNotBlank() } ?: adminLink?.routerProfileName
        val profile = profiles.firstOrNull { sub != null && sub.profileId.isNotBlank() && it.id == sub.profileId }
            ?: profiles.filter { routerProfileName != null && it.linkedProfileName == routerProfileName }
                .let { m -> m.firstOrNull { it.status == ProfileStatus.ACTIVE } ?: m.firstOrNull() }
            ?: profiles.firstOrNull { !adminLink?.profileId.isNullOrBlank() && it.id == adminLink?.profileId }
        val category = profile?.categoryId?.let { id -> categories.firstOrNull { it.id == id } }
        val classification = profile?.classificationKey?.let { k -> classifications.firstOrNull { it.key == k } }
        val ownerName = (ownerNameIndex.firstOrNull { it.ownerId == record.ownerId } ?: owners.firstOrNull { it.ownerId == record.ownerId })?.name?.takeIf { it.isNotBlank() }
            ?: sub?.ownerName?.takeIf { it.isNotBlank() }

        val password = router?.password ?: storedPassword ?: sub?.routerPassword?.takeIf { it.isNotBlank() }

        // أسباب الغياب: كل قيمة فارغة تُعرض بسببها لا بـ«غير متاح» المجردة
        val routerGap: Int? = when (val r = detail.router) {
            SectionState.NotLoaded, SectionState.Loading -> R.string.ud_why_router_loading
            is SectionState.Failed -> R.string.ud_why_router_failed
            is SectionState.Loaded -> if (r.value == null) R.string.ud_why_router_missing else null
        }
        val adminLoading = detail.admin is SectionState.NotLoaded || detail.admin is SectionState.Loading
        val profileGap: Int = when {
            adminLoading && router == null -> R.string.ud_why_router_loading
            else -> R.string.ud_why_no_profile_link
        }
        val passwordGap: Int = when {
            record.origin == UserOrigin.ADOPTED -> R.string.ud_why_adopted_no_password
            detail.storedPassword is SectionState.Failed -> R.string.ud_why_cloud_failed
            detail.storedPassword is SectionState.Loaded -> R.string.ud_why_password_not_stored
            else -> R.string.ud_why_router_loading
        }
        val liveGap: Int = if (!liveSessions.hasData) R.string.ud_why_live_failed else R.string.ud_why_no_live_session
        val activityAnalysis = (activity as? UserActivityState.Loaded)?.analysis
        val fin = UserDetailRules.financials(
            origin = record.origin, systemClass = record.systemClass, batchId = record.batchId, sub = sub, admin = adminLink,
            adminLoaded = detail.admin is SectionState.Loaded, adminFailed = detail.admin is SectionState.Failed, category = category
        )
        val pending = usersState.pendingOps[record.recordUuid]
        // نفس قاعدة قائمة المستخدمين (مقارنة فعلية بسجل المطابقة وآخر قراءة ناجحة): قرار «مفقود» واحد في الشاشتين
        val missingReason = MissingFromRouterRules.evaluate(
            listOf(record), usersState.missingKeys, (usersState.usage as? UsageStatsState.Loaded)?.snapshot
        )[record.recordUuid]
        val missing = MissingFromRouterRules.isAbsent(missingReason)
        // لم يُنشأ على الراوتر بعد: لا تفعيل/تعطيل/تجديد/حذف قبل إعادة المزامنة (كما الإجراءات الجماعية)
        val notCreated = missingReason == MissingReason.NOT_CREATED
        // تفعيل/تعطيل/تجديد يلزمها حساب موجود على الراوتر (نفس شرط الجماعي): لا سبب فقد من أي نوع
        val onRouter = missingReason == null
        // أمر معلّق فاشل نهائياً (استنفد محاولاته) لا يمنع الإجراءات: المستودع لا يرفض إلا بسبب أمر حيّ، ويبقى شريط الفشل مع «فتح الطابور»
        val actionsEnabled = !usersState.isProcessing && (pending == null || pending.failed)

        // مشاركة بيانات المستخدم كنص: تُفعَّل بعد استقرار الأقسام المؤجَّلة (نجاحاً أو فشلاً) كي لا تُشارَك أرقام ناقصة
        val statsSettled = wsView.stats is SectionState.Loaded || wsView.stats is SectionState.Failed
        val activitySettled = activity is UserActivityState.Loaded || activity is UserActivityState.Failed
        fun settled(st: SectionState<*>) = st !is SectionState.NotLoaded && st !is SectionState.Loading
        val passwordSettled = password != null || (settled(detail.router) && settled(detail.storedPassword))
        val shareReady = statsSettled && activitySettled && passwordSettled
        val statsValue = (wsView.stats as? SectionState.Loaded)?.value
        // عدّادات صف المستخدم تشمل الجلسة الجارية أصلاً: لا تُضاف إليها ثانيةً (وإلا تضاعف الرقم)
        val liveDl = if (statsValue?.includesLive == true) 0L else liveSession?.downloadBytes ?: 0L
        val liveUp = if (statsValue?.includesLive == true) 0L else liveSession?.uptimeSeconds ?: 0L
        val liveUl = if (statsValue?.includesLive == true) 0L else liveSession?.uploadBytes ?: 0L
        // إجمالي الاستخدام = تحميل + رفع (حركة البيانات الكلية)
        val totalTraffic: Long? = if (wsView.stats is SectionState.Loaded) (statsValue?.totalBytes ?: 0L) + liveDl + liveUl else null
        val totalUptime: Long? = if (wsView.stats is SectionState.Loaded) (statsValue?.totalUptimeSeconds ?: 0L) + liveUp else null
        // نص المشاركة لا يحوي «المتبقي من الصلاحية» (مؤشر Validity أُلغي من S16D): بداية الاستخدام والإجماليات فقط
        val usedBefore = statsValue != null || liveSession != null
        val shareUsage = if (!usedBefore) null else UserShareText.Usage(
            start = (activityAnalysis?.firstUseEpoch?.let { it * 1000 } ?: statsValue?.trackingSinceMs)?.let(::formatEpochMs),
            remaining = null,
            total = totalTraffic?.let { formatLimitBytes(it) },
            uptime = totalUptime?.let { formatSessionDuration(it) }
        )
        val shareStatus = stringResource(
            when (record.status) {
                UserRecordStatus.ACTIVE -> R.string.user_status_active
                UserRecordStatus.DISABLED -> R.string.user_status_disabled
                UserRecordStatus.EXPIRED -> R.string.user_status_expired
            }
        )

        // ── الحالات المشتقة للملخص (من لقطة الراوتر والجلسات الحية فقط؛ لا حالة مختلقة) ──
        val userStatus = UserStatusResolver.resolve(
            disabled = record.status == UserRecordStatus.DISABLED,
            pending = pending != null && !pending.failed,
            snapshot = router
        )
        val connection = ConnectionStatus.of(liveSessions.hasData, liveSession != null)
        val usage = UserDetailRules.usage(router)
        val firstUseText = (activityAnalysis?.firstUseEpoch?.let { it * 1000 } ?: statsValue?.trackingSinceMs)?.let(::formatEpochMs)
        val lastSeenMs = statsValue?.lastSeenAtMs ?: activityAnalysis?.lastLoginEpoch?.let { it * 1000 }
        val lastSeenText = lastSeenMs?.let(::formatEpochMs)
        val expectedEndText = router?.periodEndEpochSeconds?.let { formatEpochMs(it * 1000) }
        val profileDisplay = profile?.let { p ->
            (if (isAr) p.displayNameAr.ifBlank { p.displayNameEn } else p.displayNameEn.ifBlank { p.displayNameAr }).ifBlank { p.linkedProfileName }
        } ?: routerProfileName
        var showMore by rememberSaveable(recordUuid) { mutableStateOf(false) }
        val canEndSession = liveSession != null && liveSessions.source == LiveDataSource.LIVE && liveSessions.disconnectingId == null && actionsEnabled

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)
        ) {
            if (usersState.isProcessing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

            // ───────── 1) الملخص والحالة ─────────
            item {
                SummaryCard(
                    username = record.routerUsername,
                    status = userStatus,
                    connection = connection,
                    syncText = if (record.syncStatus == UserSyncStatus.SYNCED) null else stringResource(
                        if (record.syncStatus == UserSyncStatus.PENDING) R.string.user_sync_pending else R.string.user_sync_failed
                    ),
                    syncColor = if (record.syncStatus == UserSyncStatus.FAILED) MaterialTheme.colorScheme.error else LocalMgtikExtendedColors.current.warning,
                    profileName = profileDisplay,
                    usage = usage,
                    firstUse = firstUseText, lastSeen = lastSeenText, expectedEnd = expectedEndText,
                    onCopyUsername = { copyText(usernameLabel, record.routerUsername) },
                    onCopyPassword = password?.let { pw -> { copyText(passwordLabel, pw) } }
                )
            }
            if (pending != null) item {
                val color = if (pending.failed) MaterialTheme.colorScheme.error else LocalMgtikExtendedColors.current.warning
                Surface(color = color.copy(alpha = 0.1f), shape = RoundedCornerShape(Dimens.RadiusSM), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(
                                when {
                                    pending.failed -> R.string.user_pending_failed
                                    pending.kind == UserPendingKind.ARCHIVE -> R.string.user_pending_archive
                                    pending.kind == UserPendingKind.DELETE_FROM_ROUTER -> R.string.user_pending_delete_router
                                    pending.kind == UserPendingKind.REEXPORT -> R.string.user_pending_reexport
                                    pending.kind == UserPendingKind.RENEW -> R.string.user_pending_renew
                                    else -> R.string.user_pending_edit
                                }
                            ),
                            color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        if (pending.failed) TextButton(onClick = onOpenQueue) { Text(stringResource(R.string.user_btn_open_queue)) }
                    }
                }
            }
            // أخطاء/قدم قراءة الراوتر: سطر واحد تحت الملخص بدل قسم تشغيلي كامل
            if (detail.router is SectionState.Failed) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource((detail.router as SectionState.Failed).errorResId), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { detailViewModel.refresh() }) { Text(stringResource(R.string.ud_retry)) }
                }
            }
            detail.routerStaleErrorResId?.let { err ->
                item {
                    Text(
                        stringResource(R.string.ud_router_stale_fmt, detail.routerReadAt?.let { formatEpochMs(it) } ?: "—", stringResource(err)),
                        color = LocalMgtikExtendedColors.current.warning, style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            // ───────── 2) الجلسة الحالية + أهم الإجراءات ─────────
            item {
                CurrentSessionCard(
                    connection = connection,
                    live = liveSession,
                    startText = liveSession?.let { ls ->
                        ls.startedEpochSeconds?.let { formatEpochMs(it * 1000) }
                            ?: ls.uptimeSeconds?.let { up -> liveSessions.lastSuccessAt?.let { t -> formatEpochMs(t - up * 1000) } }
                    },
                    lastSeen = lastSeenText,
                    lastDuration = statsValue?.lastSessionDurationSeconds?.let { formatSessionDuration(it) },
                    ending = liveSessions.disconnectingId != null,
                    canEnd = canEndSession,
                    onEnd = { showDisconnect = true }
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    if (record.systemClass == SystemClass.SUBSCRIPTION) {
                        if (link is SubscriptionLink.Missing) {
                            Text(stringResource(R.string.sub_link_missing_inline), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { if (sub != null) onOpenSubscription(sub.id) }, enabled = sub != null,
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusSM)
                        ) { Text(stringResource(R.string.sub_btn_open_details)) }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                            Button(onClick = { showRenew = true }, enabled = actionsEnabled && onRouter, modifier = Modifier.weight(1f), shape = RoundedCornerShape(Dimens.RadiusSM)) {
                                Text(stringResource(R.string.user_action_renew), style = MaterialTheme.typography.labelMedium)
                            }
                            // تفعيل/تعطيل: زر واحد يتبع الحالة الفعلية للحساب
                            if (record.status == UserRecordStatus.DISABLED) {
                                FilledTonalButton(onClick = { usersViewModel.enableUser(record.recordUuid) }, enabled = actionsEnabled && onRouter, modifier = Modifier.weight(1f), shape = RoundedCornerShape(Dimens.RadiusSM)) {
                                    Text(stringResource(R.string.user_action_enable), style = MaterialTheme.typography.labelMedium)
                                }
                            } else {
                                OutlinedButton(onClick = { usersViewModel.disableUser(record.recordUuid) }, enabled = actionsEnabled && onRouter, modifier = Modifier.weight(1f), shape = RoundedCornerShape(Dimens.RadiusSM)) {
                                    Text(stringResource(R.string.user_action_disable), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                            OutlinedButton(onClick = { onEdit(record.recordUuid) }, enabled = actionsEnabled, modifier = Modifier.weight(1f), shape = RoundedCornerShape(Dimens.RadiusSM)) {
                                Text(stringResource(R.string.ud_btn_edit), style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(onClick = { showMore = !showMore }, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.ud_more_actions), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        if (showMore) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                                OutlinedButton(
                                    onClick = {
                                        val text = UserShareText.build(shareLabels, record.routerUsername, password, shareStatus, shareUsage)
                                        clipboard.setText(AnnotatedString(text))
                                        scope.launch { snackbarHostState.showSnackbar(userDataCopiedMsg) }
                                    },
                                    enabled = shareReady, modifier = Modifier.weight(1f), shape = RoundedCornerShape(Dimens.RadiusSM)
                                ) {
                                    if (!shareReady) MgtikSpinner(Modifier.size(Dimens.IconSizeSmall), strokeWidth = Dimens.SpaceXXS)
                                    Text(stringResource(if (shareReady) R.string.ud_copy_user_data else R.string.ws_share_preparing), style = MaterialTheme.typography.labelMedium)
                                }
                                if (missing) {
                                    OutlinedButton(onClick = { usersViewModel.reExportToRouter(record.recordUuid) }, enabled = actionsEnabled, modifier = Modifier.weight(1f), shape = RoundedCornerShape(Dimens.RadiusSM)) {
                                        Text(stringResource(R.string.user_action_reexport), style = MaterialTheme.typography.labelMedium)
                                    }
                                } else if (record.syncStatus != UserSyncStatus.SYNCED) {
                                    OutlinedButton(onClick = { usersViewModel.retryUserSync(record.recordUuid) }, enabled = actionsEnabled, modifier = Modifier.weight(1f), shape = RoundedCornerShape(Dimens.RadiusSM)) {
                                        Text(stringResource(R.string.user_action_retry_sync), style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                                if (!missing && !notCreated) OutlinedButton(onClick = { showDeleteRouter = true }, enabled = actionsEnabled, modifier = Modifier.weight(1f), shape = RoundedCornerShape(Dimens.RadiusSM)) {
                                    Text(stringResource(R.string.user_action_delete_router), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                                }
                                TextButton(onClick = { showArchive = true }, enabled = actionsEnabled, modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.profile_menu_archive), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            // ───────── 3) الباقات وحالاتها ─────────
            item {
                UserPackagesSection(
                    router = router,
                    gapResId = routerGap ?: R.string.ud_why_router_loading,
                    fallbackProfile = sub?.routerProfileName?.takeIf { it.isNotBlank() } ?: adminLink?.routerProfileName
                )
            }

            // ───────── 4) إحصاءات الاستخدام (مطوية) ─────────
            item {
                DetailSection(stringResource(R.string.ud_section_stats), stateKey = "stats", initiallyExpanded = false) {
                    val panelActivity = if (activity is UserActivityState.Loaded && router != null)
                        activity.copy(snapshot = router, snapshotErrorResId = null) else activity
                    UserActivityPanel(panelActivity, onRetryActivity, part = ActivityPanelPart.STATS)
                    LifetimeCard(wsView, liveSession)
                }
            }

            // ───────── 5) سجل الجلسات التاريخية (مطوي) ─────────
            item {
                DetailSection(stringResource(R.string.ud_section_history), stateKey = "history", initiallyExpanded = false) {
                    (wsView.history as? SectionState.Loaded)?.value?.takeIf { it.isNotEmpty() }?.let {
                        Text(stringResource(R.string.ws_h_count_fmt, it.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(
                        onClick = onLoadHistory, enabled = wsView.history !is SectionState.Loading,
                        shape = RoundedCornerShape(Dimens.RadiusSM), modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(if (wsView.history is SectionState.NotLoaded) R.string.ws_h_load else R.string.ws_h_reload)) }
                    when (val h = wsView.history) {
                        is SectionState.Loaded -> if (h.value.isEmpty()) {
                            Text(stringResource(R.string.ws_h_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            h.value.forEach { HistoryRow(it) }
                        }
                        is SectionState.Failed -> Text(stringResource(h.errorResId), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        SectionState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        SectionState.NotLoaded -> Unit
                    }
                }
            }

            // ───────── 6) الأحداث والسجلات (مطوية) ─────────
            item {
                DetailSection(stringResource(R.string.ud_section_events), stateKey = "events", initiallyExpanded = false) {
                    ActivitySection(wsView.activity)
                }
            }

            // ───────── 7) معلومات الحساب (مطوية): إدارية + مالية ─────────
            item {
                DetailSection(stringResource(R.string.ud_section_account), stateKey = "admin", initiallyExpanded = false) {
                    DetailRow(
                        stringResource(R.string.ud_customer_name), sub?.customerName?.takeIf { it.isNotBlank() },
                        absentReason = if (record.systemClass == SystemClass.SUBSCRIPTION) R.string.ud_why_sub_name_empty else R.string.ud_why_not_subscriber
                    )
                    DetailRow(
                        stringResource(R.string.ud_login_name), record.routerUsername, mono = true,
                        onCopy = { copyText(usernameLabel, record.routerUsername) }
                    )
                    // كلمة المرور: مخفية افتراضياً وتُكشف بطلب صريح؛ الضغط على الحقل ينسخها (القيمة الفعلية لا النقاط)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            DetailRow(
                                stringResource(R.string.ud_password),
                                password?.let { if (showPassword) it else "••••••••" },
                                mono = true, absentReason = passwordGap,
                                onCopy = password?.let { pw -> { copyText(passwordLabel, pw) } }
                            )
                        }
                        if (password != null) {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = stringResource(if (showPassword) R.string.login_hide_password else R.string.login_show_password)
                                )
                            }
                        }
                    }
                    DetailRow(
                        stringResource(R.string.ud_category),
                        category?.let { c -> if (isAr) c.nameAr.ifBlank { c.nameEn } else c.nameEn.ifBlank { c.nameAr } },
                        absentReason = if (profile == null) profileGap else R.string.ud_why_profile_no_category
                    )
                    DetailRow(
                        stringResource(R.string.ud_classification),
                        classification?.let { c -> (if (isAr) c.nameAr.ifBlank { c.nameEn } else c.nameEn.ifBlank { c.nameAr }).ifBlank { c.key } },
                        absentReason = if (profile == null) profileGap else R.string.ud_why_profile_no_classification
                    )
                    DetailRow(stringResource(R.string.sysclass_label), stringResource(systemClassLabelRes(record.systemClass)))
                    DetailRow(stringResource(R.string.ud_owner_agent), ownerName ?: record.ownerId.takeIf { it.isNotBlank() })
                    DetailRow(stringResource(R.string.user_detail_created), record.createdAt.takeIf { it.isNotBlank() }?.let { formatIsoDateTime(it) })
                    DetailRow(
                        stringResource(R.string.ud_activation_date),
                        (sub?.activatedAt?.takeIf { it.isNotBlank() } ?: record.createdAt.takeIf { it.isNotBlank() })?.let { formatIsoDateTime(it) },
                        absentReason = R.string.ud_why_no_activation
                    )
                    DetailRow(
                        stringResource(R.string.ud_notes),
                        listOfNotNull(sub?.notes?.takeIf { it.isNotBlank() }, router?.comment).joinToString("\n").takeIf { it.isNotBlank() }
                    )
                    val cur = fin.currency ?: LocalCurrencySymbol.current
                    MoneyRow(stringResource(R.string.ud_package_price), fin.packagePrice, cur)
                    MoneyRow(stringResource(R.string.ud_sell_price), fin.sellPrice, cur)
                    MoneyRow(stringResource(R.string.ud_cost), fin.cost, cur)
                    DetailRow(
                        stringResource(R.string.ud_price_source),
                        fin.sourceWire?.let { w -> priceSourceLabel(w) },
                        absentReason = fin.sellPrice.gap?.let { gapRes(it) } ?: R.string.ud_gap_no_snapshot
                    )
                }
            }

            // ───────── 8) تفاصيل تقنية (مطوية): User Manager والراوتر ─────────
            item {
                DetailSection(stringResource(R.string.ud_section_tech), stateKey = "tech", initiallyExpanded = false) {
                    DetailRow(stringResource(R.string.ud_um_profile), router?.profile, absentReason = routerGap ?: R.string.ud_why_um_no_profile, tone = DetailTone.INFO)
                    DetailRow(
                        stringResource(R.string.ud_um_limitation),
                        router?.limitationNames?.takeIf { it.isNotEmpty() }?.joinToString("، ")
                            ?: if (router != null && router.packageResolved) stringResource(R.string.ud_um_no_limitation) else null,
                        mono = true,
                        absentReason = routerGap ?: R.string.ud_why_um_package_unread,
                        tone = if (router?.limitationNames?.isNotEmpty() == true) DetailTone.INFO else DetailTone.WARN
                    )
                    DetailRow(
                        stringResource(R.string.ud_um_customer),
                        router?.customer ?: if (router != null) stringResource(R.string.ud_um_customer_v7) else null,
                        mono = true, absentReason = routerGap
                    )
                    DetailRow(
                        stringResource(R.string.ud_um_auth_state),
                        router?.let {
                            val base = stringResource(if (it.disabled) R.string.ud_um_auth_disabled else R.string.ud_um_auth_enabled)
                            if (it.disabled != (record.status == UserRecordStatus.DISABLED)) base + " — " + stringResource(R.string.ud_um_auth_mismatch) else base
                        },
                        absentReason = routerGap,
                        tone = router?.let {
                            when {
                                it.disabled != (record.status == UserRecordStatus.DISABLED) -> DetailTone.WARN
                                it.disabled -> DetailTone.BAD
                                else -> DetailTone.GOOD
                            }
                        }
                    )
                    DetailRow(
                        stringResource(R.string.ud_router_account),
                        when {
                            missing || (detail.router is SectionState.Loaded && router == null) -> stringResource(R.string.ud_router_missing)
                            router != null -> stringResource(R.string.ud_router_found)
                            else -> null
                        },
                        absentReason = routerGap,
                        tone = if (missing || (detail.router is SectionState.Loaded && router == null)) DetailTone.BAD else DetailTone.GOOD
                    )
                    DetailRow(
                        stringResource(R.string.ud_speed),
                        profile?.takeIf { it.rateLimitRxKbps > 0 || it.rateLimitTxKbps > 0 }?.let {
                            stringResource(R.string.ud_speed_fmt, rateText(it.rateLimitRxKbps), rateText(it.rateLimitTxKbps))
                        },
                        absentReason = if (profile == null) profileGap else R.string.ud_why_speed_unset
                    )
                    DetailRow(stringResource(R.string.ud_shared_users), profile?.sharedUsers?.toString(), absentReason = profileGap)
                    DetailRow(stringResource(R.string.ud_server), liveSession?.nasAddress?.takeIf { it.isNotBlank() }, mono = true, absentReason = if (liveSession != null) R.string.ud_why_no_nas else liveGap)
                    // باقي حقول صف المستخدم على الراوتر بأسمائها: ما لم يُعرض في مكان آخر (العدّادات وآخر ظهور تظهر في الملخص والإجمالي)
                    val shownElsewhere = buildSet {
                        add("customer")
                        if (statsValue != null) addAll(listOf("uptime-used", "download-used", "upload-used", "last-seen"))
                    }
                    router?.routerFields?.filterKeys { it !in shownElsewhere }?.toSortedMap()?.takeIf { it.isNotEmpty() }?.let { fields ->
                        Text(stringResource(R.string.ud_um_row_fields), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        fields.forEach { (k, v) -> DetailRow(k, v, mono = true) }
                    }
                    Text(stringResource(R.string.ud_um_accounting_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun <T> SectionState<T>.valueOrNull(): T? = when (this) {
    is SectionState.Loaded -> value
    else -> null
}

private fun formatEpochMs(ms: Long): String = formatDateTime12(ms)

@Composable
private fun rateText(kbps: Int): String =
    if (kbps >= 1000) stringResource(R.string.ud_rate_mbps_fmt, java.util.Locale.US.let { String.format(it, "%.1f", kbps / 1000.0).trimEnd('0').trimEnd('.') })
    else stringResource(R.string.ud_rate_kbps_fmt, kbps)

@Composable
private fun DetailSection(title: String, accent: Color = Color.Unspecified, stateKey: String = title, initiallyExpanded: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    // لون الفئة (أساسي/تشغيلي/إحصائي) يظهر كصبغة خفيفة على البطاقة لتمييز الفئات بصرياً
    val base = MaterialTheme.colorScheme.surfaceContainerLow
    MgtikCollapsibleSection(
        title = title, stateKey = "ud_section_$stateKey", // مفتاح ثابت لا يتبع اللغة
        initiallyExpanded = initiallyExpanded,
        containerColor = if (accent == Color.Unspecified) base else accent.copy(alpha = 0.06f).compositeOver(base),
        content = content
    )
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(Dimens.RadiusFull), color = color.copy(alpha = 0.12f)) {
        Text(text, modifier = Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceXS), style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold)
    }
}

/** عدّاد استهلاك مضغوط: «مستهلك من حد» + شريط نسبة بلون دلالي موحّد + المتبقي؛ لا يظهر بلا حد ولا استهلاك. */
@Composable
private fun MeterRow(label: String, meter: UsageMeter, fmt: @Composable (Long) -> String) {
    val used = meter.used
    val limit = meter.limit
    if (used == null && limit == null) return
    val ext = LocalMgtikExtendedColors.current
    val tint = when {
        meter.exhausted || (meter.percent ?: 0) >= 90 -> MaterialTheme.colorScheme.error
        (meter.percent ?: 0) >= 75 -> ext.warning
        else -> MaterialTheme.colorScheme.primary
    }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(
                when {
                    used != null && limit != null -> stringResource(R.string.ud_sum_used_fmt, fmt(used), fmt(limit))
                    used != null -> stringResource(R.string.ud_sum_used_only_fmt, fmt(used))
                    else -> fmt(limit!!)
                },
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
            )
        }
        meter.percent?.let {
            LinearProgressIndicator(
                progress = { it / 100f }, modifier = Modifier.fillMaxWidth(),
                color = tint, trackColor = MaterialTheme.colorScheme.outlineVariant
            )
        }
        meter.remaining?.let {
            Text(stringResource(R.string.ud_sum_remaining_fmt, fmt(it)), style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}

/** خلية حقيقة: عنوان صغير وقيمة؛ القيمة الغائبة «غير متاح» بلون خافت (لا قيمة مختلقة). */
@Composable
private fun Fact(label: String, value: String?, modifier: Modifier = Modifier, mono: Boolean = false, emphasize: Boolean = false) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value ?: stringResource(R.string.ud_unavailable),
            style = if (emphasize) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasize && value != null) FontWeight.Bold else null,
            fontFamily = if (mono && value != null) MgtikMono else null,
            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
    }
}

/** الملخص العلوي: الهوية، شارتا الحالة والاتصال، الباقة الجارية، عدّادا الوقت والبيانات، ثلاث حقائق زمنية؛ بلا تكرار لما في الأقسام. */
@Composable
private fun SummaryCard(
    username: String, status: UserStatus?, connection: ConnectionStatus,
    syncText: String?, syncColor: Color, profileName: String?, usage: UserDetailRules.Usage?,
    firstUse: String?, lastSeen: String?, expectedEnd: String?,
    onCopyUsername: () -> Unit, onCopyPassword: (() -> Unit)?
) {
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(username, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = MgtikMono, modifier = Modifier.weight(1f))
                IconButton(onClick = onCopyUsername) {
                    Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.ud_copy_username), modifier = Modifier.size(20.dp))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                ConnectionBadge(connection)
                if (status != null) UserStatusBadge(status)
                if (syncText != null) StatusPill(syncText, syncColor)
            }
            Fact(stringResource(R.string.ud_sum_profile), profileName, emphasize = true)
            if (usage != null) {
                MeterRow(stringResource(R.string.ud_sum_time), usage.time) { formatLimitDuration(it) }
                MeterRow(stringResource(R.string.ud_sum_data), usage.data) { formatLimitBytes(it) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Fact(stringResource(R.string.ud_sum_first_use), firstUse, Modifier.weight(1f))
                Fact(stringResource(R.string.ud_sum_last_seen), lastSeen, Modifier.weight(1f))
                Fact(stringResource(R.string.ud_sum_expected_end), expectedEnd, Modifier.weight(1f))
            }
            if (onCopyPassword != null) {
                TextButton(onClick = onCopyPassword, contentPadding = PaddingValues(horizontal = Dimens.SpaceNone)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(R.string.ud_copy_password), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/**
 * الجلسة الحالية: متصل ⇒ البداية والمدة وIP وMAC والرفع/التنزيل/المجموع مع «إنهاء الجلسة»؛
 * غير متصل ⇒ إعلان صريح بلا حقول فارغة مع آخر ظهور ومدة آخر جلسة إن عُرفا؛ غير معروف ⇒ تعذّرت القراءة.
 */
@Composable
private fun CurrentSessionCard(
    connection: ConnectionStatus, live: LiveSession?, startText: String?,
    lastSeen: String?, lastDuration: String?, ending: Boolean, canEnd: Boolean, onEnd: () -> Unit
) {
    val ext = LocalMgtikExtendedColors.current
    val online = connection == ConnectionStatus.ONLINE && live != null
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = if (online) ext.success.copy(alpha = 0.08f).compositeOver(MaterialTheme.colorScheme.surfaceContainerLow) else MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, if (online) ext.success.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Text(stringResource(R.string.ud_cur_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (online && live != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    Fact(stringResource(R.string.ud_session_start), startText, Modifier.weight(1f))
                    Fact(stringResource(R.string.ud_session_duration), live.uptimeSeconds?.let { formatSessionDuration(it) }, Modifier.weight(1f), emphasize = true)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    Fact(stringResource(R.string.ud_ip), live.address.takeIf { it.isNotBlank() }, Modifier.weight(1f), mono = true)
                    Fact(stringResource(R.string.ud_mac), live.macAddress.takeIf { it.isNotBlank() }, Modifier.weight(1f), mono = true)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    Fact(stringResource(R.string.ud_cur_upload), formatLimitBytes(live.uploadBytes), Modifier.weight(1f), emphasize = true)
                    Fact(stringResource(R.string.ud_cur_download), formatLimitBytes(live.downloadBytes), Modifier.weight(1f), emphasize = true)
                    Fact(stringResource(R.string.ud_cur_total), formatLimitBytes(live.totalBytes), Modifier.weight(1f), emphasize = true)
                }
                OutlinedButton(
                    onClick = onEnd, enabled = canEnd, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusSM),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    if (ending) MgtikSpinner(Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS)
                    else Text(stringResource(R.string.ud_cur_end))
                }
            } else if (connection == ConnectionStatus.UNKNOWN) {
                Text(stringResource(R.string.ud_cur_unknown), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.ud_cur_offline), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (lastSeen == null && lastDuration == null) {
                    Text(stringResource(R.string.ud_cur_no_last), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    lastSeen?.let { Text(stringResource(R.string.ud_cur_last_seen_fmt, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    lastDuration?.let { Text(stringResource(R.string.ud_cur_last_dur_fmt, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

/** دلالة لون قيمة صف البيانات التشغيلية. */
private enum class DetailTone {
    GOOD, WARN, BAD, INFO, ACCENT;

    @Composable
    fun color(): Color = when (this) {
        GOOD -> LocalMgtikExtendedColors.current.success
        WARN -> LocalMgtikExtendedColors.current.warning
        BAD -> MaterialTheme.colorScheme.error
        INFO -> MaterialTheme.colorScheme.primary
        ACCENT -> MaterialTheme.colorScheme.tertiary
    }
}

/** صف بيانات: value = null يُعرض «غير متاح» (لا قيمة افتراضية تُعرض كأنها فعلية). */
@Composable
private fun DetailRow(
    label: String, value: String?, mono: Boolean = false, @androidx.annotation.StringRes absentReason: Int? = null,
    onCopy: (() -> Unit)? = null,
    /** غير null ⇒ القيمة تُعرض شارة بلون دلالتها (أخضر سليم، برتقالي تنبيه، أحمر خلل، أزرق معلومة)؛ الغائبة تبقى نصاً عادياً. */
    tone: DetailTone? = null
) {
    val copyable = value != null && onCopy != null
    Row(
        Modifier.fillMaxWidth()
            .then(if (copyable) Modifier.clip(RoundedCornerShape(Dimens.RadiusSM)).clickable(onClick = onCopy!!) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (value == null) {
                // غياب القيمة يُفسَّر بسببه (لم تُحمَّل/فشلت/غير موجودة فعلاً)؛ «غير متاح» المجردة فقط حين لا سبب معروف
                Text(stringResource(absentReason ?: R.string.ud_unavailable), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (tone != null) {
                val c = tone.color()
                Surface(shape = RoundedCornerShape(Dimens.RadiusSM), color = c.copy(alpha = 0.12f)) {
                    Text(
                        value, modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXXS),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = c,
                        fontFamily = if (mono) MgtikMono else null
                    )
                }
            } else {
                Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = if (mono) MgtikMono else null
                )
            }
        }
        if (copyable) {
            Icon(
                Icons.Default.ContentCopy, contentDescription = stringResource(R.string.ws_copy_hint),
                modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MoneyRow(label: String, m: UserDetailRules.Money, currency: String) {
    DetailRow(label, m.minor?.let { formatMoney(it) + " " + currency }, mono = true, absentReason = m.gap?.let { gapRes(it) })
}

@androidx.annotation.StringRes
private fun gapRes(g: UserDetailRules.Gap): Int = when (g) {
    UserDetailRules.Gap.NOT_LOADED -> R.string.ud_gap_not_loaded
    UserDetailRules.Gap.FAILED -> R.string.ud_gap_failed
    UserDetailRules.Gap.ADOPTED -> R.string.ud_gap_adopted
    UserDetailRules.Gap.SINGLE_NO_ORDER -> R.string.ud_gap_single_no_order
    UserDetailRules.Gap.NO_SNAPSHOT -> R.string.ud_gap_no_snapshot
    UserDetailRules.Gap.NO_COST_SOURCE -> R.string.ud_gap_no_cost
    UserDetailRules.Gap.NO_CATEGORY_PRICE -> R.string.ud_gap_no_category_price
}

@Composable
private fun priceSourceLabel(wire: String): String = stringResource(
    when (wire.lowercase()) {
        "owner_special" -> R.string.ud_src_owner_special
        "legacy_owner_special" -> R.string.ud_src_legacy_owner_special
        "wholesale" -> R.string.ud_src_wholesale
        "retail" -> R.string.ud_src_retail
        else -> R.string.ud_src_unknown
    }
)
