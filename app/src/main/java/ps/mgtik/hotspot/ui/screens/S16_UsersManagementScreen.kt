package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.umengine.AggregateState
import ps.mgtik.hotspot.domain.usecase.BulkUserAction
import ps.mgtik.hotspot.domain.usecase.BulkUserRules
import ps.mgtik.hotspot.domain.usecase.MissingFromRouterRules
import ps.mgtik.hotspot.domain.usecase.MissingReason
import ps.mgtik.hotspot.domain.usecase.UserListRules
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.subscription.SubscriptionLink
import ps.mgtik.hotspot.domain.subscription.SubscriptionLinkResolver
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.dialogs.RenewPackageDialog
import ps.mgtik.hotspot.ui.components.stats.UsageStat
import ps.mgtik.hotspot.ui.components.stats.UsersUsageStrip
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.formatLimitDuration
import ps.mgtik.hotspot.ui.viewmodel.UsageStatsState
import ps.mgtik.hotspot.ui.viewmodel.UsersViewModel
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState

// معرّفات مجموعات الفلاتر (تُحفظ في FilterSelection)
private const val G_CLASS = "class"
private const val G_STATUS = "status"
private const val G_OWNER = "owner"
private const val G_STAT = "stat"
private const val G_AGG = "agg"
private const val G_SORT = "sort"
private const val G_ROUTER = "router"
private const val ROUTER_MISSING = "missing"
private const val SORT_NEWEST = "newest"
private const val SORT_NAME = "name"

private fun FilterSelection.withSingle(groupId: String, key: String?): FilterSelection =
    FilterSelection(if (key == null) selected - groupId else selected + (groupId to setOf(key)))

/**
 * S16_UsersManagementScreen - إدارة المشتركين والمستخدمين (§16) — الشاشة المرجعية لنظام التصميم الموحّد.
 *
 * ما تغيّر (واجهة فقط؛ المنطق والـ ViewModel والإجراءات كما هي):
 *  - تمرير ذكي: الإحصائيات والتبويبات والبحث والفلاتر تختفي مع التمرير للأسفل وتعود مع التمرير للأعلى.
 *  - فلاتر موحّدة في ورقة سفلية (نوع/حالة/مالك مع بحث/مؤشر/ترتيب) + شرائح نشطة قابلة للإزالة، محفوظة عند التنقل.
 *  - بطاقات الإحصائيات قابلة للنقر وتطبّق فلتراً داخل الشاشة نفسها.
 *  - Pull-to-refresh يعيد مزامنة الراوتر وقراءة المؤشرات فعلياً.
 *  - عناصر قائمة موحّدة، وكل الإجراءات (بلا حذف أي منها) في ورقة إجراءات؛ والتأكيدات أوراق سفلية.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S16_UsersManagementScreen(
    viewModel: UsersViewModel,
    owners: List<OwnerAccount>,
    ownerNameIndex: List<OwnerAccount> = owners,
    onOpenArchive: () -> Unit,
    onEditUser: (String) -> Unit,
    /** فتح صفحة تفاصيل المستخدم (S16D). */
    onOpenUser: (String) -> Unit,
    onCreateUser: () -> Unit,
    onOpenQueue: () -> Unit,
    subscriptions: List<Subscription>,
    subscriptionsLoaded: Boolean,
    onOpenSubscription: (String) -> Unit,
    /** باقات NORMAL الفعالة لاختيار باقة التجديد. */
    normalProfiles: List<Profile> = emptyList(),
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()

    // ── الحالة المحفوظة عند التنقل: التبويب، البحث، الفلاتر، موضع التمرير ──
    var selectedCategory by rememberSaveable { mutableStateOf("managed") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val selectionState = rememberFilterSelection()
    var selection by selectionState
    val managedListState = rememberLazyListState()
    val nullListState = rememberLazyListState()
    val isManagedTab = selectedCategory == "managed"
    val listState = if (isManagedTab) managedListState else nullListState
    val headerState = rememberCollapsingHeaderState()
    val isOnline by rememberIsOnline()

    // ── حالات النوافذ/الأوراق (مؤقتة) ──
    var showFilterSheet by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<LocalUserRecord?>(null) }
    var nullActionTarget by remember { mutableStateOf<DiscoveryRecord?>(null) }
    var missingSubscriptionTarget by remember { mutableStateOf<LocalUserRecord?>(null) }
    var adoptTarget by remember { mutableStateOf<DiscoveryRecord?>(null) }
    var archiveTarget by remember { mutableStateOf<LocalUserRecord?>(null) }
    var renewTarget by remember { mutableStateOf<LocalUserRecord?>(null) }
    var deleteFromRouterTarget by remember { mutableStateOf<LocalUserRecord?>(null) }
    var deleteNullTarget by remember { mutableStateOf<DiscoveryRecord?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    // لقطة الاستهلاك/الجلسات الحيّة (null = لم تصل بعد) ← تُشتق منها وسوم القائمة
    val usageSnapshot = (state.usage as? UsageStatsState.Loaded)?.snapshot
    // المفقودون عن الراوتر: مقارنة فعلية (سجل المطابقة + آخر قراءة ناجحة)، لا افتراض من فشل اتصال (انظر MissingFromRouterRules)
    val missingReasons = remember(state.managedUsers, state.missingKeys, usageSnapshot) {
        MissingFromRouterRules.evaluate(state.managedUsers, state.missingKeys, usageSnapshot)
    }
    // «غائب فعلاً عن الراوتر» (يُعاد تصديره)؛ غير المُنشأ بعد (مزامنة معلّقة) يُعالَج بإعادة المزامنة
    fun isAbsent(uuid: String) = MissingFromRouterRules.isAbsent(missingReasons[uuid])
    // الغائبون فعلاً فقط (بلا «لم يُنشأ بعد»): للفلتر وعدّاده، فيتّفقان مع الإجراءات الفردية والجماعية
    val absentReasons = remember(missingReasons) { MissingFromRouterRules.absentOnly(missingReasons) }

    // ── التحديد الجماعي ──
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable(stateSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })) {
        mutableStateOf(emptySet<String>())
    }
    var showBulkSheet by remember { mutableStateOf(false) }
    var bulkConfirm by remember { mutableStateOf<BulkUserAction?>(null) }
    val selectedRecords = remember(selectedIds, state.managedUsers) { state.managedUsers.filter { it.recordUuid in selectedIds } }
    fun eligibleFor(a: BulkUserAction) = BulkUserRules.eligible(
        a, selectedRecords, pending = { state.pendingOps[it.recordUuid] != null }, missing = { missingReasons[it.recordUuid] }
    )
    fun exitSelection() { selectionMode = false; selectedIds = emptySet() }
    // سجلات اختفت (أُرشفت) تُسقَط من التحديد
    LaunchedEffect(state.managedUsers) {
        val live = state.managedUsers.mapTo(HashSet()) { it.recordUuid }
        if (!live.containsAll(selectedIds)) selectedIds = selectedIds.filterTo(HashSet()) { it in live }
    }
    BackHandler(enabled = selectionMode) { exitSelection() }
    // اسم المالك بدل معرّفه الخام في البطاقات والبحث
    val ownerNames = remember(ownerNameIndex, owners) { (ownerNameIndex + owners).associate { it.ownerId to it.name } }

    // رسالة النجاح/التحذير/الخطأ: تُعرض صراحةً ولا تُدمج
    val messageResId = state.successMessageResId ?: state.warningMessageResId ?: state.errorMessageResId
    val messageText = messageResId?.let { stringResource(it) }
    LaunchedEffect(messageResId) {
        if (messageText != null) {
            snackbarHostState.showSnackbar(messageText)
            viewModel.clearMessages()
        }
    }

    // نتيجة الإجراء الجماعي: ملخص واحد (مكتمل/معلّق/فاشل)؛ الفاشلون يبقون محدَّدين لإعادة المحاولة عليهم وحدهم
    val bulkResult = state.bulkResult
    val bulkResultText = bulkResult?.let {
        stringResource(R.string.users_bulk_result_fmt, bulkActionLabel(it.action), it.succeeded, it.queued, it.failed)
    }
    LaunchedEffect(bulkResult) {
        if (bulkResult != null && bulkResultText != null) {
            if (bulkResult.failedUuids.isEmpty()) exitSelection() else selectedIds = bulkResult.failedUuids
            viewModel.clearBulkResult()
            snackbarHostState.showSnackbar(bulkResultText)
        }
    }

    // قراءة جديدة عند فتح الصفحة، ثم دورياً ما دامت ظاهرة (يتوقف تلقائياً عند مغادرتها)
    // يتوقف في الخلفية ويستأنف بقراءة فورية عند العودة؛ القراءة الدورية تمرّ عبر TTL المنسّق (لا قراءة مكررة)
    ps.mgtik.hotspot.ui.components.live.PollWhileStarted(intervalMs = 30_000L) { viewModel.refreshUsage() }

    // ── مجموعات الفلاتر ──
    val classGroup = FilterGroup(
        id = G_CLASS, title = stringResource(R.string.users_filter_group_class),
        options = SystemClass.entries.map { FilterOption(it.name, stringResource(systemClassLabelRes(it))) }
    )
    val statusGroup = FilterGroup(
        id = G_STATUS, title = stringResource(R.string.users_filter_group_status),
        options = UserListLabel.values().map { FilterOption(it.name, stringResource(userListLabelRes(it))) }
    )
    val statGroup = FilterGroup(
        id = G_STAT, title = stringResource(R.string.users_filter_group_stat), mode = FilterMode.Single,
        options = listOf(
            FilterOption(UsageStat.EXPIRED.name, stringResource(R.string.users_stat_expired)),
            FilterOption(UsageStat.ACTIVE.name, stringResource(R.string.users_stat_active)),
            FilterOption(UsageStat.UNUSED.name, stringResource(R.string.users_stat_unused)),
            FilterOption(UsageStat.ACTIVE_TODAY.name, stringResource(R.string.users_stat_active_today))
        )
    )
    val ownerOptions = remember(state.managedUsers, ownerNames) {
        state.managedUsers.map { it.ownerId }.distinct()
            .map { id -> FilterOption(id, ownerNames[id]?.takeIf { it.isNotBlank() } ?: id) }
            .sortedBy { it.label.lowercase() }
    }
    val ownerGroup = FilterGroup(
        id = G_OWNER, title = stringResource(R.string.users_filter_group_owner),
        options = ownerOptions, searchable = true
    )
    val sortGroup = FilterGroup(
        id = G_SORT, title = stringResource(R.string.users_filter_group_sort), mode = FilterMode.Single,
        defaultKey = SORT_NEWEST,
        options = listOf(
            FilterOption(SORT_NEWEST, stringResource(R.string.user_sort_newest)),
            FilterOption(SORT_NAME, stringResource(R.string.user_sort_name))
        )
    )
    val routerGroup = FilterGroup(
        id = G_ROUTER, title = stringResource(R.string.users_filter_group_router), mode = FilterMode.Single,
        options = listOf(FilterOption(ROUTER_MISSING, stringResource(R.string.users_filter_missing_fmt, absentReasons.size)))
    )
    // الحالة العامة من محرك UM (كل التعيينات لا أولها)؛ مخفية إن لم يوجد مصدر إسنادات على الراوتر
    val aggregates = state.aggregates
    val aggGroup = FilterGroup(
        id = G_AGG, title = stringResource(R.string.users_filter_group_agg),
        options = listOf(
            AggregateState.ACTIVE to R.string.users_agg_active, AggregateState.WAITING to R.string.users_agg_waiting, AggregateState.READY to R.string.users_agg_ready,
            AggregateState.EXPIRED to R.string.users_agg_expired, AggregateState.NO_PROFILE to R.string.users_agg_no_profile, AggregateState.NEEDS_REVIEW to R.string.users_agg_needs_review
        ).map { (s, res) -> FilterOption(s.name, stringResource(res)) }
    )
    val visibleGroups = if (isManagedTab) listOfNotNull(classGroup, statusGroup, aggGroup.takeIf { aggregates != null }, routerGroup, statGroup, ownerGroup, sortGroup) else listOf(statGroup)
    val activeChips = activeFilters(visibleGroups, selection)

    // ── التصفية ──
    val classSet = selection.keys(G_CLASS)
    val statusSet = selection.keys(G_STATUS)
    val ownerSet = selection.keys(G_OWNER)
    val statKey = selection.keys(G_STAT).firstOrNull()
    val sortByName = SORT_NAME in selection.keys(G_SORT)
    val missingOnly = ROUTER_MISSING in selection.keys(G_ROUTER)
    val aggSet = if (aggregates != null) selection.keys(G_AGG) else emptySet()

    // وسم كل مستخدم يُحسب مرة واحدة لكل لقطة (لا في كل تركيب)
    val labels = remember(state.managedUsers, usageSnapshot) {
        state.managedUsers.associate { it.recordUuid to UserListLabels.of(it.routerUsername, it.status, usageSnapshot) }
    }

    fun matchesStat(username: String): Boolean = UserListRules.matchesStat(statKey, username, usageSnapshot)

    // قبل فلتر البطاقات: منها تُحسب أرقام البطاقات فتبقى ثابتة عند اختيار إحداها
    val baseManaged = remember(state.managedUsers, searchQuery, classSet, statusSet, ownerSet, ownerNames, labels) {
        UserListRules.filterManaged(
            state.managedUsers, searchQuery, classSet, statusSet, ownerSet,
            labelOf = { labels[it.recordUuid]?.name }, ownerNames = ownerNames
        )
    }
    val baseNull = remember(state.nullUsers, searchQuery) { UserListRules.filterNull(state.nullUsers, searchQuery) }
    val filteredManaged = remember(baseManaged, statKey, sortByName, usageSnapshot, missingOnly, absentReasons, aggSet, aggregates) {
        UserListRules.sort(
            baseManaged.filter {
                matchesStat(it.routerUsername) && (!missingOnly || it.recordUuid in absentReasons) &&
                    (aggSet.isEmpty() || aggregates?.stateOf(it.routerUsername)?.name in aggSet)
            },
            sortByName
        )
    }
    val filteredNull = remember(baseNull, statKey, usageSnapshot) { baseNull.filter { matchesStat(it.routerUsername) } }

    // مجموعة المؤشرات = المعروضون بعد البحث والتصفية (مُدارون + Null)؛ مستخدم Null بلا فئة/حالة/مالك فلا يطابق تصفية صريحة بها
    val nullIncludedInStats = classSet.isEmpty() && statusSet.isEmpty() && ownerSet.isEmpty()
    val usageNames = remember(baseManaged, baseNull, nullIncludedInStats) {
        baseManaged.map { it.routerUsername } + (if (nullIncludedInStats) baseNull.map { it.routerUsername } else emptyList())
    }
    val allUsageNames = remember(state.managedUsers, state.nullUsers) {
        state.managedUsers.map { it.routerUsername } + state.nullUsers.map { it.routerUsername }
    }
    val isUsageFiltered = searchQuery.isNotBlank() || classSet.isNotEmpty() || statusSet.isNotEmpty() || ownerSet.isNotEmpty()

    // ── Pull-to-refresh: يعيد فعلياً مزامنة الراوتر وقراءة المؤشرات؛ الأخطاء تظهر في الـ Snackbar ──
    var refreshRequested by remember { mutableStateOf(false) }
    val usageBusy = state.usage is UsageStatsState.Loading || (state.usage as? UsageStatsState.Loaded)?.refreshing == true
    val busyState = rememberUpdatedState(state.isSyncing || usageBusy)
    LaunchedEffect(refreshRequested) {
        if (refreshRequested) {
            withTimeoutOrNull(2_000) { snapshotFlow { busyState.value }.first { it } }
            withTimeoutOrNull(90_000) { snapshotFlow { busyState.value }.first { !it } }
            refreshRequested = false
        }
    }
    val pullState = rememberPullToRefreshState()

    // ══════════ الأوراق السفلية ══════════
    if (showFilterSheet) {
        MgtikFilterSheet(
            groups = visibleGroups,
            initial = selection,
            onApply = { result ->
                // مجموعات غير ظاهرة في التبويب الحالي تبقى كما هي
                val hidden = selection.selected.filterKeys { id -> visibleGroups.none { it.id == id } }
                selection = FilterSelection(hidden + result.selected)
            },
            onDismiss = { showFilterSheet = false }
        )
    }

    actionTarget?.let { target ->
        val actionsEnabled = !state.isProcessing && state.pendingOps[target.recordUuid] == null
        val missing = isAbsent(target.recordUuid)
        val onRouter = missingReasons[target.recordUuid] == null
        val ownerLine = ownerNames[target.ownerId]?.takeIf { it.isNotBlank() } ?: target.ownerId
        val actions = buildList {
            if (target.systemClass == SystemClass.SUBSCRIPTION) {
                // المشترك الشهري: كل العمليات (تجديد/إيقاف/استئناف/إلغاء/مزامنة) من شاشة الاشتراك
                val link = if (subscriptionsLoaded) SubscriptionLinkResolver.resolve(target, subscriptions) else null
                add(MgtikAction(stringResource(R.string.sub_btn_open_details), Icons.AutoMirrored.Filled.OpenInNew, onClick = {
                    when (link) {
                        is SubscriptionLink.Found -> onOpenSubscription(link.subscription.id)
                        else -> missingSubscriptionTarget = target
                    }
                }))
                add(MgtikAction(stringResource(R.string.user_btn_details), Icons.Default.Info, onClick = { onOpenUser(target.recordUuid) }))
            } else {
                add(MgtikAction(stringResource(R.string.user_btn_details), Icons.Default.Info, onClick = { onOpenUser(target.recordUuid) }))
                add(MgtikAction(stringResource(R.string.user_action_edit), Icons.Default.Edit, enabled = actionsEnabled, onClick = { onEditUser(target.recordUuid) }))
                if (target.status == UserRecordStatus.DISABLED) {
                    add(MgtikAction(stringResource(R.string.user_action_enable), Icons.Default.PlayArrow, enabled = actionsEnabled && onRouter, onClick = { viewModel.enableUser(target.recordUuid) }))
                } else {
                    add(MgtikAction(stringResource(R.string.user_action_disable), Icons.Default.Block, enabled = actionsEnabled && onRouter, onClick = { viewModel.disableUser(target.recordUuid) }))
                }
                add(MgtikAction(stringResource(R.string.user_action_renew), Icons.Default.Autorenew, enabled = actionsEnabled && onRouter, onClick = { renewTarget = target }))
                // عمليات الراوتر: مفقود ⇒ إعادة تصدير؛ موجود ⇒ حذف من الراوتر؛ وإعادة المزامنة إن لم تكن SYNCED
                if (missing) {
                    add(MgtikAction(stringResource(R.string.user_action_reexport), Icons.Default.CloudUpload, enabled = actionsEnabled, onClick = { viewModel.reExportToRouter(target.recordUuid) }))
                } else {
                    if (target.syncStatus != UserSyncStatus.SYNCED) {
                        add(MgtikAction(stringResource(R.string.user_action_retry_sync), Icons.Default.SyncProblem, enabled = actionsEnabled, onClick = { viewModel.retryUserSync(target.recordUuid) }))
                    }
                    if (onRouter) add(MgtikAction(stringResource(R.string.user_action_delete_router), Icons.Default.DeleteForever, destructive = true, enabled = actionsEnabled, onClick = { deleteFromRouterTarget = target }))
                }
                add(MgtikAction(stringResource(R.string.profile_menu_archive), Icons.Default.Archive, destructive = true, enabled = actionsEnabled, onClick = { archiveTarget = target }))
            }
        }
        MgtikActionSheet(
            title = target.routerUsername,
            subtitle = stringResource(R.string.users_sheet_owner_fmt, ownerLine),
            actions = actions,
            onDismiss = { actionTarget = null }
        )
    }

    renewTarget?.let { target ->
        RenewPackageDialog(
            username = target.routerUsername,
            packages = normalProfiles,
            busy = state.isProcessing,
            onConfirm = { choice -> viewModel.renewPackage(target.recordUuid, choice); renewTarget = null },
            onDismiss = { renewTarget = null }
        )
    }

    nullActionTarget?.let { target ->
        val actionsEnabled = !state.isProcessing
        MgtikActionSheet(
            title = target.routerUsername,
            subtitle = stringResource(R.string.user_null_description),
            actions = listOf(
                MgtikAction(stringResource(R.string.user_action_adopt), Icons.Default.PersonAdd, enabled = actionsEnabled, onClick = { adoptTarget = target }),
                MgtikAction(stringResource(R.string.user_action_disable), Icons.Default.Block, enabled = actionsEnabled, onClick = { viewModel.disableNullUser(target.routerUsername) }),
                MgtikAction(stringResource(R.string.user_action_delete_router), Icons.Default.DeleteForever, destructive = true, enabled = actionsEnabled, onClick = { deleteNullTarget = target })
            ),
            onDismiss = { nullActionTarget = null }
        )
    }

    missingSubscriptionTarget?.let { target ->
        MgtikConfirmSheet(
            title = stringResource(R.string.sub_link_missing_title),
            body = stringResource(R.string.sub_link_missing_body, target.routerUsername),
            confirmLabel = stringResource(R.string.common_close),
            cancelLabel = "",
            onConfirm = { missingSubscriptionTarget = null },
            onDismiss = { missingSubscriptionTarget = null }
        )
    }

    archiveTarget?.let { target ->
        var reason by remember(target.recordUuid) { mutableStateOf("") }
        MgtikConfirmSheet(
            title = stringResource(R.string.user_archive_title, target.routerUsername),
            body = stringResource(R.string.user_archive_body),
            summary = listOf(
                stringResource(R.string.users_summary_user) to target.routerUsername,
                stringResource(R.string.users_summary_owner) to (ownerNames[target.ownerId]?.takeIf { it.isNotBlank() } ?: target.ownerId)
            ),
            confirmLabel = stringResource(R.string.profile_menu_archive),
            destructive = true,
            confirmEnabled = reason.isNotBlank(),
            onConfirm = { viewModel.archiveUser(target.recordUuid, reason.trim()); archiveTarget = null },
            onDismiss = { archiveTarget = null }
        ) {
            if (isAbsent(target.recordUuid)) {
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

    deleteFromRouterTarget?.let { target ->
        MgtikConfirmSheet(
            title = stringResource(R.string.user_delete_router_title, target.routerUsername),
            body = stringResource(R.string.user_delete_router_body),
            summary = listOf(stringResource(R.string.users_summary_user) to target.routerUsername),
            confirmLabel = stringResource(R.string.user_action_delete_router),
            destructive = true,
            onConfirm = { viewModel.deleteFromRouter(target.recordUuid); deleteFromRouterTarget = null },
            onDismiss = { deleteFromRouterTarget = null }
        )
    }

    deleteNullTarget?.let { target ->
        MgtikConfirmSheet(
            title = stringResource(R.string.user_delete_null_title, target.routerUsername),
            body = stringResource(R.string.user_delete_null_body),
            summary = listOf(stringResource(R.string.users_summary_user) to target.routerUsername),
            confirmLabel = stringResource(R.string.user_action_delete_router),
            destructive = true,
            onConfirm = { viewModel.deleteNullUser(target.routerUsername); deleteNullTarget = null },
            onDismiss = { deleteNullTarget = null }
        )
    }

    adoptTarget?.let { target ->
        AdoptOwnerSheet(
            owners = owners.filter { it.status != OwnerStatus.ARCHIVED },
            onPick = { owner ->
                viewModel.adoptNullUser(target.routerUsername, owner.ownerId)
                adoptTarget = null
            },
            onDismiss = { adoptTarget = null }
        )
    }

    // ══════════ الإجراءات الجماعية ══════════
    if (showBulkSheet) {
        val actions = BulkUserAction.entries.mapNotNull { a ->
            val n = eligibleFor(a).size
            if (n == 0) null else MgtikAction(
                stringResource(R.string.users_bulk_action_fmt, bulkActionLabel(a), n), bulkActionIcon(a),
                onClick = { bulkConfirm = a }, destructive = a == BulkUserAction.DELETE_FROM_ROUTER || a == BulkUserAction.ARCHIVE,
                enabled = !state.isProcessing
            )
        }
        MgtikActionSheet(
            title = stringResource(R.string.users_bulk_sheet_title_fmt, selectedRecords.size),
            subtitle = if (actions.isEmpty()) stringResource(R.string.users_bulk_none_applicable) else stringResource(R.string.users_bulk_sheet_hint),
            actions = actions,
            onDismiss = { showBulkSheet = false }
        )
    }
    bulkConfirm?.let { action ->
        val applied = eligibleFor(action)
        val skipped = selectedRecords.size - applied.size
        fun close() { bulkConfirm = null; showBulkSheet = false }
        if (action == BulkUserAction.RENEW) {
            RenewPackageDialog(
                username = stringResource(R.string.users_bulk_subject_fmt, applied.size),
                packages = normalProfiles,
                busy = state.isProcessing,
                onConfirm = { choice -> viewModel.runBulk(action, applied.map { it.recordUuid }, renewTarget = choice); close() },
                onDismiss = { bulkConfirm = null }
            )
        } else {
            var reason by remember(action) { mutableStateOf("") }
            val names = applied.map { it.routerUsername }
            MgtikConfirmSheet(
                title = stringResource(R.string.users_bulk_confirm_title_fmt, bulkActionLabel(action), applied.size),
                body = stringResource(bulkConfirmBody(action)),
                summary = buildList {
                    add(stringResource(R.string.users_bulk_summary_applied) to applied.size.toString())
                    if (skipped > 0) add(stringResource(R.string.users_bulk_summary_skipped) to skipped.toString())
                    add(stringResource(R.string.users_bulk_summary_users) to (names.take(5).joinToString("، ") + if (names.size > 5) " …" else ""))
                },
                confirmLabel = stringResource(R.string.users_bulk_confirm_fmt, bulkActionLabel(action), applied.size),
                destructive = action == BulkUserAction.DELETE_FROM_ROUTER || action == BulkUserAction.ARCHIVE,
                confirmEnabled = applied.isNotEmpty() && (action != BulkUserAction.ARCHIVE || reason.isNotBlank()),
                onConfirm = { viewModel.runBulk(action, applied.map { it.recordUuid }, reason = reason.trim().takeIf { it.isNotEmpty() }); close() },
                onDismiss = { bulkConfirm = null }
            ) {
                if (skipped > 0) {
                    Text(stringResource(R.string.users_bulk_skipped_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (action == BulkUserAction.ARCHIVE) {
                    OutlinedTextField(
                        value = reason, onValueChange = { reason = it },
                        label = { Text(stringResource(R.string.user_archive_reason)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    // ══════════ الشاشة ══════════
    val fabExpanded by remember { derivedStateOf { headerState.collapsedFraction < 0.5f } }
    val filterDesc = if (selection.activeCount > 0)
        stringResource(R.string.ds_filter_open_count_fmt, selection.activeCount) else stringResource(R.string.ds_filter_open)

    Scaffold(
        topBar = {
            if (selectionMode) {
                MgtikTopAppBar(
                    title = { Text(stringResource(R.string.users_bulk_selected_fmt, selectedIds.size)) },
                    navigationIcon = {
                        IconButton(onClick = { exitSelection() }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.users_bulk_exit))
                        }
                    },
                    actions = {
                        // تحديد كل المعروضين بعد البحث والفلاتر (لا كل السجلات المخفية)
                        IconButton(onClick = { selectedIds = filteredManaged.mapTo(HashSet()) { it.recordUuid } }, enabled = filteredManaged.isNotEmpty()) {
                            Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.users_bulk_select_all))
                        }
                        IconButton(onClick = { selectedIds = emptySet() }, enabled = selectedIds.isNotEmpty()) {
                            Icon(Icons.Default.Deselect, contentDescription = stringResource(R.string.users_bulk_deselect_all))
                        }
                    }
                )
            } else {
                MgtikTopAppBar(
                    title = {
                        Text(stringResource(R.string.user_management_title))
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                        }
                    },
                    actions = {
                        if (isManagedTab) IconButton(onClick = { selectionMode = true }, enabled = state.managedUsers.isNotEmpty()) {
                            Icon(Icons.Default.CheckBox, contentDescription = stringResource(R.string.users_bulk_enter))
                        }
                        IconButton(onClick = onOpenArchive) {
                            Icon(Icons.Default.Archive, contentDescription = stringResource(R.string.user_btn_open_archive))
                        }
                        IconButton(onClick = { viewModel.syncWithRouter() }, enabled = !state.isSyncing) {
                            Icon(
                                Icons.Default.Sync,
                                contentDescription = stringResource(R.string.user_btn_sync_registry),
                                tint = if (state.isSyncing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                )
            
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (selectionMode) {
                Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding()
                            .padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
                    ) {
                        val progress = state.bulk
                        Text(
                            if (progress != null) stringResource(R.string.users_bulk_running_fmt, progress.done, progress.total)
                            else stringResource(R.string.users_bulk_selected_of_fmt, selectedIds.size, filteredManaged.size),
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { showBulkSheet = true },
                            enabled = selectedIds.isNotEmpty() && !state.isProcessing,
                            shape = RoundedCornerShape(Dimens.RadiusSM)
                        ) { Text(stringResource(R.string.users_bulk_actions_btn)) }
                    }
                }
            }
        },
        floatingActionButton = {
            if (!selectionMode) ExtendedFloatingActionButton(
                onClick = onCreateUser,
                expanded = fabExpanded,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.user_create_button), fontWeight = FontWeight.Bold) }
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            MgtikCollapsingHeaderLayout(
                state = headerState,
                listState = listState,
                modifier = Modifier.fillMaxSize(),
                header = {
                    Column(
                        Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                    ) {
                        if (!isOnline) MgtikOfflineBanner()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text(stringResource(R.string.user_search_managed_placeholder)) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.ds_filter_clear_all))
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(Dimens.RadiusMD),
                                singleLine = true
                            )
                            FilledTonalIconButton(
                                onClick = { showFilterSheet = true },
                                modifier = Modifier.semantics { contentDescription = filterDesc }
                            ) {
                                BadgedBox(badge = { if (selection.activeCount > 0) Badge { Text(selection.activeCount.toString()) } }) {
                                    Icon(Icons.Default.Tune, contentDescription = null)
                                }
                            }
                        }
                        ActiveFilterChips(
                            filters = activeChips,
                            onRemove = { f -> selection = selection.remove(f.groupId, f.key) },
                            onClearAll = {
                                val hidden = selection.selected.filterKeys { id -> visibleGroups.none { it.id == id } }
                                selection = FilterSelection(hidden)
                            }
                        )
                        TabRow(
                            selectedTabIndex = if (isManagedTab) 0 else 1,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            contentColor = MaterialTheme.colorScheme.primary
                        ) {
                            Tab(
                                selected = isManagedTab,
                                onClick = { selectedCategory = "managed" },
                                text = { Text(stringResource(R.string.users_tab_count_fmt, stringResource(R.string.user_tab_managed), filteredManaged.size), fontWeight = FontWeight.Bold) }
                            )
                            Tab(
                                selected = !isManagedTab,
                                onClick = { selectedCategory = "null"; exitSelection() },
                                text = { Text(stringResource(R.string.users_tab_count_fmt, stringResource(R.string.user_tab_null), filteredNull.size), fontWeight = FontWeight.Bold) }
                            )
                        }
                        UsersUsageStrip(
                            usage = state.usage,
                            names = usageNames,
                            allNames = allUsageNames,
                            isFiltered = isUsageFiltered,
                            onRetry = { viewModel.refreshUsage(force = true) },
                            selectedStat = statKey?.let { k -> UsageStat.entries.firstOrNull { it.name == k } },
                            onStatClick = { stat -> selection = selection.withSingle(G_STAT, stat?.name) }
                        )
                    }
                }
            ) { headerHeight ->
                PullToRefreshBox(
                    isRefreshing = refreshRequested,
                    onRefresh = {
                        refreshRequested = true
                        // المزامنة نفسها تُنهي بقراءة إجبارية واحدة للمؤشرات (لا قراءتان متتاليتان للراوتر)
                        viewModel.syncWithRouter()
                    },
                    state = pullState,
                    modifier = Modifier.fillMaxSize(),
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullState,
                            isRefreshing = refreshRequested,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = headerHeight)
                        )
                    }
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing),
                        contentPadding = PaddingValues(
                            start = Dimens.ScreenHorizontalPadding,
                            end = Dimens.ScreenHorizontalPadding,
                            top = headerHeight + Dimens.SpaceSM,
                            bottom = 96.dp // لا يغطي زر الإنشاء آخر عنصر
                        )
                    ) {
                        val hasAnyData = if (isManagedTab) state.managedUsers.isNotEmpty() else state.nullUsers.isNotEmpty()
                        val shownEmpty = if (isManagedTab) filteredManaged.isEmpty() else filteredNull.isEmpty()
                        when {
                            isManagedTab && state.isUsersLoading && state.managedUsers.isEmpty() -> item(key = "loading") { MgtikSkeletonList() }
                            !hasAnyData && state.usersLoadErrorResId != null -> item(key = "load-error") {
                                MgtikErrorState(
                                    title = stringResource(R.string.users_load_error_title),
                                    message = stringResource(state.usersLoadErrorResId!!),
                                    onRetry = { viewModel.retryLoadUsers() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            shownEmpty && hasAnyData -> item(key = "empty-filtered") {
                                MgtikEmptyStateWithAction(
                                    icon = Icons.Default.SearchOff,
                                    title = stringResource(R.string.ds_empty_filtered_title),
                                    hint = stringResource(R.string.ds_empty_filtered_hint),
                                    actionLabel = stringResource(R.string.ds_empty_clear_filters),
                                    onAction = { searchQuery = ""; selection = FilterSelection() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            shownEmpty -> item(key = "empty") {
                                MgtikEmptyStateWithAction(
                                    icon = Icons.Default.Inbox,
                                    title = stringResource(R.string.user_no_records),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            isManagedTab -> items(filteredManaged, key = { it.recordUuid }, contentType = { "managed" }) { user ->
                                // العلاقة تُتحقَّق من بيانات الاشتراكات (لا افتراض تطابق المعرّفين)؛ null = القائمة لم تصل بعد
                                val link = if (user.systemClass == SystemClass.SUBSCRIPTION && subscriptionsLoaded)
                                    SubscriptionLinkResolver.resolve(user, subscriptions) else null
                                ManagedUserItem(
                                    user = user,
                                    subscriptionLink = link,
                                    ownerName = ownerNames[user.ownerId],
                                    pending = state.pendingOps[user.recordUuid],
                                    missingReason = missingReasons[user.recordUuid],
                                    label = labels[user.recordUuid],
                                    enabled = !state.isProcessing && state.pendingOps[user.recordUuid] == null,
                                    selectionMode = selectionMode,
                                    selected = user.recordUuid in selectedIds,
                                    onToggleSelect = {
                                        selectedIds = if (user.recordUuid in selectedIds) selectedIds - user.recordUuid else selectedIds + user.recordUuid
                                    },
                                    onLongPress = { selectionMode = true; selectedIds = selectedIds + user.recordUuid },
                                    onDetails = { onOpenUser(user.recordUuid) },
                                    onOpenSubscription = {
                                        when (link) {
                                            is SubscriptionLink.Found -> onOpenSubscription(link.subscription.id)
                                            else -> missingSubscriptionTarget = user
                                        }
                                    },
                                    onOpenQueue = onOpenQueue,
                                    onEnable = { viewModel.enableUser(user.recordUuid) },
                                    onRenew = { renewTarget = user },
                                    onMore = { actionTarget = user }
                                )
                            }
                            else -> items(filteredNull, key = { it.discoveryId }, contentType = { "null" }) { disc ->
                                NullUserItem(
                                    record = disc,
                                    enabled = !state.isProcessing,
                                    onAdopt = { adoptTarget = disc },
                                    onMore = { nullActionTarget = disc }
                                )
                            }
                        }
                    }
                }
            }
            val bulkProgress = state.bulk
            if (bulkProgress != null && bulkProgress.action == BulkUserAction.DELETE_FROM_ROUTER) {
                Row(
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LinearProgressIndicator(
                        progress = { bulkProgress.done.toFloat() / bulkProgress.total.coerceAtLeast(1) },
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = viewModel::cancelBulk) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.users_bulk_cancel_after_batch))
                    }
                }
            } else if (bulkProgress != null) {
                LinearProgressIndicator(
                    progress = { bulkProgress.done.toFloat() / bulkProgress.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
                )
            } else if (state.isSyncing || state.isProcessing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
    }
}

@Composable
private fun ManagedUserItem(
    user: LocalUserRecord,
    subscriptionLink: SubscriptionLink?,
    ownerName: String?,
    pending: UserPendingOperation?,
    missingReason: MissingReason?,
    label: UserListLabel?,
    enabled: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onLongPress: () -> Unit,
    onDetails: () -> Unit,
    onOpenSubscription: () -> Unit,
    onOpenQueue: () -> Unit,
    onEnable: () -> Unit,
    onRenew: () -> Unit,
    onMore: () -> Unit
) {
    val isSubscription = user.systemClass == SystemClass.SUBSCRIPTION
    val ownerLine = stringResource(R.string.user_label_owner, ownerName?.takeIf { it.isNotBlank() } ?: user.ownerId)
    // القيود التي أُنشئ الحساب عليها (لقطة وقت التوليد؛ لا تتبع تعديلات البروفايل اللاحقة)
    val limitsLine = if (user.limitUptimeSeconds != null || user.limitTransferBytes != null) {
        stringResource(R.string.profile_limits_summary_fmt, formatLimitDuration(user.limitUptimeSeconds), formatLimitBytes(user.limitTransferBytes))
    } else null

    MgtikListItem(
        title = user.routerUsername,
        onClick = if (selectionMode) onToggleSelect else onDetails,
        onLongClick = if (selectionMode) null else onLongPress,
        selectionMode = selectionMode,
        selected = selected,
        avatarColor = label?.let { userLabelColor(it) } ?: MaterialTheme.colorScheme.outline,
        overline = if (isSubscription) stringResource(R.string.sysclass_subscription) else null,
        supportingLines = listOfNotNull(ownerLine, limitsLine),
        badges = {
            label?.let { UserLabelBadge(it) }
            // المزامنة السليمة هي الوضع الطبيعي؛ لا يُعرض إلا ما يحتاج انتباهاً
            if (user.syncStatus != UserSyncStatus.SYNCED) SyncBadge(user.syncStatus)
            if (missingReason != null) {
                Text(
                    stringResource(if (missingReason == MissingReason.NOT_CREATED) R.string.users_badge_not_created else R.string.user_badge_missing),
                    color = if (missingReason == MissingReason.NOT_CREATED) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        quickActions = {
            if (isSubscription) {
                IconButton(onClick = onOpenSubscription) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.sub_btn_open_details))
                }
            } else {
                // لم يُنشأ على الراوتر بعد: لا تفعيل/تعطيل/تجديد قبل إعادة المزامنة (كما الإجراءات الجماعية)
                val onRouter = missingReason == null
                // إجراء واحد بحسب الحالة؛ التعطيل وبقية الإجراءات في قائمة «المزيد»
                if (user.status == UserRecordStatus.DISABLED) {
                    IconButton(onClick = onEnable, enabled = enabled && onRouter) {
                        Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.user_action_enable))
                    }
                } else {
                    IconButton(onClick = onRenew, enabled = enabled && onRouter) {
                        Icon(Icons.Default.Autorenew, contentDescription = stringResource(R.string.user_action_renew))
                    }
                }
            }
            IconButton(onClick = onMore) {
                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.users_action_more))
            }
        },
        footer = if (pending != null || missingReason != null || (isSubscription && subscriptionLink is SubscriptionLink.Missing)) {
            {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    // سبب اعتباره مفقوداً/غير مُنشأ: ما الذي قارنّاه ومتى، لا مجرد وسم
                    if (missingReason != null) {
                        Text(
                            stringResource(missingReasonRes(missingReason)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                        )
                    }
                    // عملية أرشفة/تعديل لم تكتمل: تُعرض Pending (أو فاشلة مع رابط للطابور) ولا تُعرض مكتملة أبداً
                    if (pending != null) PendingBanner(pending, onOpenQueue)
                    if (isSubscription && subscriptionLink is SubscriptionLink.Missing) {
                        Text(
                            stringResource(R.string.sub_link_missing_inline),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else null
    )
}

@Composable
private fun PendingBanner(pending: UserPendingOperation, onOpenQueue: () -> Unit) {
    val color = if (pending.failed) MaterialTheme.colorScheme.error else LocalMgtikExtendedColors.current.warning
    Surface(color = color.copy(alpha = 0.1f), shape = RoundedCornerShape(Dimens.RadiusSM), modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceXS),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
                color = color,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (pending.failed) TextButton(onClick = onOpenQueue) { Text(stringResource(R.string.user_btn_open_queue)) }
        }
    }
}

@Composable
private fun NullUserItem(
    record: DiscoveryRecord,
    enabled: Boolean,
    onAdopt: () -> Unit,
    onMore: () -> Unit
) {
    MgtikListItem(
        title = record.routerUsername,
        onClick = onMore,
        avatarColor = MaterialTheme.colorScheme.outline,
        supportingLines = listOf(stringResource(R.string.user_null_description)),
        quickActions = {
            IconButton(onClick = onAdopt, enabled = enabled) {
                Icon(Icons.Default.PersonAdd, contentDescription = stringResource(R.string.user_action_adopt))
            }
            IconButton(onClick = onMore) {
                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.users_action_more))
            }
        }
    )
}

private fun userListLabelRes(label: UserListLabel): Int = when (label) {
    UserListLabel.LIVE -> R.string.user_label_live
    UserListLabel.NEW -> R.string.user_label_new
    UserListLabel.USED -> R.string.user_label_used
    UserListLabel.EXPIRED -> R.string.user_status_expired
    UserListLabel.DISABLED -> R.string.user_status_disabled
}

/** لون وسم الحالة: نشط=أخضر، جديد=أزرق، مستخدم=برتقالي، منتهي=أحمر، معطّل=رمادي. */
@Composable
private fun userLabelColor(label: UserListLabel): Color {
    val extendedColors = LocalMgtikExtendedColors.current
    return when (label) {
        UserListLabel.LIVE -> extendedColors.success
        UserListLabel.NEW -> extendedColors.info
        UserListLabel.USED -> extendedColors.orange
        UserListLabel.EXPIRED -> MaterialTheme.colorScheme.error
        UserListLabel.DISABLED -> MaterialTheme.colorScheme.outline
    }
}

@Composable
private fun UserLabelBadge(label: UserListLabel) {
    val color = userLabelColor(label)
    Surface(color = color.copy(alpha = 0.12f), shape = RoundedCornerShape(Dimens.RadiusXS)) {
        Text(
            text = stringResource(userListLabelRes(label)),
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = Dimens.SpaceXXS)
        )
    }
}

@Composable
private fun SyncBadge(sync: UserSyncStatus) {
    val extendedColors = LocalMgtikExtendedColors.current
    val color = when (sync) {
        UserSyncStatus.SYNCED -> extendedColors.success
        UserSyncStatus.PENDING -> extendedColors.warning
        UserSyncStatus.FAILED -> MaterialTheme.colorScheme.error
    }
    Text(
        text = stringResource(
            when (sync) {
                UserSyncStatus.SYNCED -> R.string.user_sync_synced
                UserSyncStatus.PENDING -> R.string.user_sync_pending
                UserSyncStatus.FAILED -> R.string.user_sync_failed
            }
        ),
        color = color,
        style = MaterialTheme.typography.labelSmall
    )
}

/** اختيار مالك لنسب مستخدم مكتشَف إليه: ورقة سفلية مع بحث (بديل النافذة التقليدية). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdoptOwnerSheet(
    owners: List<OwnerAccount>,
    onPick: (OwnerAccount) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val shown = remember(owners, query) {
        val q = query.trim()
        if (q.isEmpty()) owners else owners.filter { it.name.contains(q, ignoreCase = true) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            Text(stringResource(R.string.user_adopt_pick_owner_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (owners.isEmpty()) {
                Text(stringResource(R.string.user_adopt_no_owners), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.ds_filter_search_options)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)
                ) {
                    items(shown, key = { it.ownerId }) { owner ->
                        TextButton(onClick = { onPick(owner) }, modifier = Modifier.fillMaxWidth()) {
                            Text(owner.name, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            Spacer(Modifier.height(Dimens.SpaceLG))
        }
    }
}

@androidx.annotation.StringRes
private fun missingReasonRes(r: MissingReason): Int = when (r) {
    MissingReason.REGISTRY_AND_READ -> R.string.users_missing_reason_both
    MissingReason.REGISTRY -> R.string.users_missing_reason_registry
    MissingReason.LAST_READ -> R.string.users_missing_reason_read
    MissingReason.NOT_CREATED -> R.string.users_missing_reason_not_created
}

@Composable
private fun bulkActionLabel(a: BulkUserAction): String = stringResource(
    when (a) {
        BulkUserAction.ENABLE -> R.string.user_action_enable
        BulkUserAction.DISABLE -> R.string.user_action_disable
        BulkUserAction.RENEW -> R.string.user_action_renew
        BulkUserAction.RETRY_SYNC -> R.string.user_action_retry_sync
        BulkUserAction.REEXPORT -> R.string.user_action_reexport
        BulkUserAction.DELETE_FROM_ROUTER -> R.string.user_action_delete_router
        BulkUserAction.ARCHIVE -> R.string.profile_menu_archive
    }
)

private fun bulkActionIcon(a: BulkUserAction) = when (a) {
    BulkUserAction.ENABLE -> Icons.Default.PlayArrow
    BulkUserAction.DISABLE -> Icons.Default.Block
    BulkUserAction.RENEW -> Icons.Default.Autorenew
    BulkUserAction.RETRY_SYNC -> Icons.Default.SyncProblem
    BulkUserAction.REEXPORT -> Icons.Default.CloudUpload
    BulkUserAction.DELETE_FROM_ROUTER -> Icons.Default.DeleteForever
    BulkUserAction.ARCHIVE -> Icons.Default.Archive
}

@androidx.annotation.StringRes
private fun bulkConfirmBody(a: BulkUserAction): Int = when (a) {
    BulkUserAction.ENABLE -> R.string.users_bulk_body_enable
    BulkUserAction.DISABLE -> R.string.users_bulk_body_disable
    BulkUserAction.RETRY_SYNC -> R.string.users_bulk_body_retry
    BulkUserAction.REEXPORT -> R.string.users_bulk_body_reexport
    BulkUserAction.DELETE_FROM_ROUTER -> R.string.user_delete_router_body
    BulkUserAction.ARCHIVE -> R.string.user_archive_body
    BulkUserAction.RENEW -> R.string.users_bulk_body_enable // لا يُستعمل: التجديد يمرّ عبر حوار اختيار الباقة
}
