package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.ActiveSession
import ps.mgtik.hotspot.domain.model.ActiveSessionKind
import ps.mgtik.hotspot.domain.usecase.ActiveSessionRules
import ps.mgtik.hotspot.domain.usecase.ActiveSessionRules.KindFilter
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules.SortBy
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.components.live.formatClock
import ps.mgtik.hotspot.ui.components.live.formatSessionDuration
import ps.mgtik.hotspot.ui.components.live.liveStatusText
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.viewmodel.LiveDataSource
import ps.mgtik.hotspot.ui.viewmodel.LiveSessionsUiState

/**
 * S30 - المستخدمون النشطون (المستوى الثاني من وحدة المراقبة الحية): كل الجلسات النشطة من Hotspot وUser Manager في قائمة واحدة.
 * البيانات من RouterOS عبر LiveSessionsViewModel (تحديث دوري ما دامت الشاشة مرئية + تحديث يدوي)، والقائمة [LiveSessionsUiState.active]
 * هي نفسها مصدر عدد «المتصلون الآن» في Overview فيتطابق الرقمان.
 * لا أرقام ثابتة: بيانات قديمة (فشل آخر جلب) تُعرض بشريط «مخزنة» مع وقت آخر نجاح، ولا تُقدَّم كمباشرة.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S30_ActiveUsersScreen(
    state: LiveSessionsUiState,
    onRefresh: () -> Unit,
    onDisconnect: (ActiveSession) -> Unit,
    onOpenUser: (ActiveSession) -> Unit,
    onMessageShown: () -> Unit,
    onBack: () -> Unit,
    initialKind: KindFilter = KindFilter.ALL
) {
    var query by rememberSaveable { mutableStateOf("") }
    // مرشّح نوع الاتصال خارج لوحة الفلاتر: تبديل مباشر بين الكل/Hotspot/User Manager
    var kindName by rememberSaveable { mutableStateOf(initialKind.name) }
    val kind = KindFilter.entries.firstOrNull { it.name == kindName } ?: KindFilter.ALL
    val selectionState = rememberFilterSelection()
    var selection by selectionState
    var showFilterSheet by remember { mutableStateOf(false) }
    var disconnectTarget by remember { mutableStateOf<ActiveSession?>(null) }
    val listState = rememberLazyListState()
    val headerState = rememberCollapsingHeaderState()
    val isOnline by rememberIsOnline()

    val sortKey = selection.keys(G_SORT).firstOrNull() ?: SortBy.UPTIME.name
    val sortBy = SortBy.entries.firstOrNull { it.name == sortKey } ?: SortBy.UPTIME
    val profile: String? = selection.keys(G_PROFILE).firstOrNull()

    // عنصر التصفية الذي اختفى من القائمة الحية (انقطع آخر مستخدم عليه) لا يبقي القائمة فارغة بلا تفسير
    val profiles = state.profileNames
    LaunchedEffect(profiles) {
        if (profile != null && profile !in profiles) selection = selection.remove(G_PROFILE, profile)
    }

    val visible = remember(state.active, kind, query, profile, sortBy) {
        ActiveSessionRules.apply(state.active, kind, query, profile, sortBy)
    }
    val umCount = remember(state.active) { ActiveSessionRules.count(state.active, ActiveSessionKind.USER_MANAGER) }
    val hotspotCount = remember(state.active) { ActiveSessionRules.count(state.active, ActiveSessionKind.HOTSPOT) }

    // ── مجموعات الفلاتر ──
    val sortGroup = FilterGroup(
        id = G_SORT, title = stringResource(R.string.active_users_sort), mode = FilterMode.Single,
        defaultKey = SortBy.UPTIME.name,
        options = SortBy.entries.map { sb ->
            FilterOption(sb.name, stringResource(when (sb) {
                SortBy.UPTIME -> R.string.active_users_sort_uptime
                SortBy.TRAFFIC -> R.string.active_users_sort_traffic
                SortBy.NAME -> R.string.active_users_sort_name
            }))
        }
    )
    val profileGroup = FilterGroup(
        id = G_PROFILE, title = stringResource(R.string.active_users_filter_profile), mode = FilterMode.Single,
        options = profiles.map { FilterOption(it, it) }, searchable = true
    )
    val groups = if (profiles.size > 1) listOf(profileGroup, sortGroup) else listOf(sortGroup)
    val activeChips = activeFilters(groups, selection)

    val snackbar = remember { SnackbarHostState() }
    val msg = state.messageResId?.let { id -> state.messageArg?.let { stringResource(id, it) } ?: stringResource(id) }
    LaunchedEffect(msg) {
        if (msg != null) { snackbar.showSnackbar(msg); onMessageShown() }
    }

    // ── Pull-to-refresh: يستدعي onRefresh فعلياً، والمؤشر يتبع حالة الجلب الحقيقية فقط ──
    var refreshRequested by remember { mutableStateOf(false) }
    val busyState = rememberUpdatedState(state.isRefreshing)
    LaunchedEffect(refreshRequested) {
        if (refreshRequested) {
            withTimeoutOrNull(2_000) { snapshotFlow { busyState.value }.first { it } }
            withTimeoutOrNull(90_000) { snapshotFlow { busyState.value }.first { !it } }
            refreshRequested = false
        }
    }
    val pullState = rememberPullToRefreshState()
    val filterDesc = if (selection.activeCount > 0)
        stringResource(R.string.ds_filter_open_count_fmt, selection.activeCount) else stringResource(R.string.ds_filter_open)

    if (showFilterSheet) {
        MgtikFilterSheet(
            groups = groups,
            initial = selection,
            onApply = { result ->
                val hidden = selection.selected.filterKeys { id -> groups.none { it.id == id } }
                selection = FilterSelection(hidden + result.selected)
            },
            onDismiss = { showFilterSheet = false }
        )
    }

    disconnectTarget?.let { t ->
        MgtikConfirmSheet(
            title = stringResource(R.string.live_disconnect_title, t.username),
            body = stringResource(R.string.live_disconnect_body),
            confirmLabel = stringResource(R.string.live_disconnect_confirm),
            destructive = true,
            onConfirm = { disconnectTarget = null; onDisconnect(t) },
            onDismiss = { disconnectTarget = null }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            MgtikTopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.active_users_title))
                        Text(liveStatusText(state), style = MaterialTheme.typography.bodySmall,
                            color = if (state.isFullyLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
                actions = {
                    if (state.isRefreshing) {
                        MgtikSpinner(Modifier.padding(Dimens.SpaceMD).size(Dimens.IconSizeLarge), strokeWidth = Dimens.SpaceXXS)
                    } else {
                        IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, stringResource(R.string.active_users_refresh)) }
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!isOnline) MgtikOfflineBanner()
            // بيانات قديمة: فشل آخر تحديث لكن لدينا نتيجة سابقة؛ تحذير صريح بدل إخفاء الفشل
            if (state.source == LiveDataSource.CACHED && state.lastSuccessAt != null) {
                StaleBanner(
                    text = stringResource(
                        if (state.errorIsConnectivity) R.string.live_stale_router_fmt else R.string.live_stale_data_fmt,
                        formatClock(state.lastSuccessAt)
                    )
                )
            }

            // Hotspot غير مقروء/قديم والرقم جزئي: تحذير صريح بدل عرض الرقم كأنه كامل
            if (state.hasData && state.source == LiveDataSource.LIVE && state.hotspotPartial) {
                StaleBanner(
                    text = state.hotspotLastSuccessAt?.let { stringResource(R.string.active_users_partial_banner_stale_fmt, formatClock(it)) }
                        ?: stringResource(R.string.active_users_partial_banner)
                )
            }

            when {
                // لا نتيجة ناجحة بعد
                !state.hasData && state.isRefreshing -> MgtikSkeletonList(modifier = Modifier.padding(Dimens.ScreenHorizontalPadding))
                !state.hasData && state.errorResId != null -> MgtikErrorState(
                    title = stringResource(if (state.errorIsConnectivity) R.string.live_err_router else R.string.live_err_data),
                    message = stringResource(state.errorResId),
                    onRetry = onRefresh,
                    modifier = Modifier.fillMaxWidth()
                )
                else -> MgtikCollapsingHeaderLayout(
                    state = headerState,
                    listState = listState,
                    modifier = Modifier.fillMaxSize(),
                    header = {
                        Column(
                            Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                                OutlinedTextField(
                                    value = query, onValueChange = { query = it }, singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(Dimens.RadiusMD),
                                    placeholder = { Text(stringResource(R.string.active_users_search_hint)) },
                                    leadingIcon = { Icon(Icons.Default.Search, null) },
                                    trailingIcon = {
                                        if (query.isNotEmpty()) {
                                            IconButton(onClick = { query = "" }) {
                                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.ds_filter_clear_all))
                                            }
                                        }
                                    }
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
                            KindFilterRow(
                                selected = kind, total = state.active.size, umCount = umCount, hotspotCount = hotspotCount,
                                onSelect = { kindName = it.name }
                            )
                            ActiveFilterChips(
                                filters = activeChips,
                                onRemove = { f -> selection = selection.remove(f.groupId, f.key) },
                                onClearAll = {
                                    val hidden = selection.selected.filterKeys { id -> groups.none { it.id == id } }
                                    selection = FilterSelection(hidden)
                                }
                            )
                            Text(
                                stringResource(R.string.active_users_count_fmt, visible.size, state.active.size),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                ) { headerHeight ->
                    PullToRefreshBox(
                        isRefreshing = refreshRequested,
                        onRefresh = { refreshRequested = true; onRefresh() },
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
                            contentPadding = PaddingValues(
                                start = Dimens.ScreenHorizontalPadding, end = Dimens.ScreenHorizontalPadding,
                                top = headerHeight + Dimens.SpaceSM, bottom = Dimens.SpaceLG
                            ),
                            verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)
                        ) {
                            when {
                                state.active.isEmpty() -> item(key = "empty") {
                                    MgtikEmptyStateWithAction(
                                        icon = Icons.Default.Inbox,
                                        title = stringResource(R.string.active_users_empty),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                visible.isEmpty() -> item(key = "empty-filtered") {
                                    MgtikEmptyStateWithAction(
                                        icon = Icons.Default.SearchOff,
                                        title = stringResource(R.string.active_users_no_match),
                                        actionLabel = stringResource(R.string.ds_empty_clear_filters),
                                        onAction = { query = ""; kindName = KindFilter.ALL.name; selection = FilterSelection() },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                else -> items(visible, key = { it.key }) { s ->
                                    SessionCard(
                                        s = s,
                                        busy = state.disconnectingId == (s.um?.sessionId ?: s.key),
                                        actionsEnabled = state.disconnectingId == null && state.source == LiveDataSource.LIVE,
                                        onDisconnect = { disconnectTarget = s },
                                        onOpen = { onOpenUser(s) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val G_SORT = "sort"
private const val G_PROFILE = "profile"

@Composable
private fun StaleBanner(text: String) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            text, modifier = Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

/** الكل / Hotspot / User Manager مع عدد كل نوع من القائمة الكاملة (الكل = العدد الإجمالي نفسه في Overview). */
@Composable
private fun KindFilterRow(selected: KindFilter, total: Int, umCount: Int, hotspotCount: Int, onSelect: (KindFilter) -> Unit) {
    val options = listOf(
        Triple(KindFilter.ALL, R.string.active_users_kind_all, total),
        Triple(KindFilter.HOTSPOT, R.string.active_users_kind_hotspot, hotspotCount),
        Triple(KindFilter.USER_MANAGER, R.string.active_users_kind_um, umCount)
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        options.forEach { (k, label, n) ->
            FilterChip(
                selected = selected == k,
                onClick = { onSelect(k) },
                label = { Text(stringResource(R.string.active_users_kind_chip_fmt, stringResource(label), n), maxLines = 1) }
            )
        }
    }
}

/** شارة نوع الاتصال: لون ثابت لكل نوع (User Manager = أساسي، Hotspot = ثانوي) ونص صريح فلا يعتمد التمييز على اللون وحده. */
@Composable
private fun KindBadge(kind: ActiveSessionKind) {
    val um = kind == ActiveSessionKind.USER_MANAGER
    Surface(
        shape = RoundedCornerShape(Dimens.RadiusSM),
        color = if (um) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = if (um) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer
    ) {
        Text(
            stringResource(if (um) R.string.active_users_kind_um else R.string.active_users_kind_hotspot),
            modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXXS),
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SessionCard(s: ActiveSession, busy: Boolean, actionsEnabled: Boolean, onDisconnect: () -> Unit, onOpen: () -> Unit) {
    val unknown = "—"
    val isUm = s.kind == ActiveSessionKind.USER_MANAGER
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, if (isUm) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                Text(s.username.ifBlank { unknown }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                KindBadge(s.kind)
                AssistChip(onClick = {}, enabled = false, label = { Text(stringResource(R.string.active_users_status_connected)) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Field(stringResource(R.string.active_users_f_kind), stringResource(if (isUm) R.string.active_users_kind_um else R.string.active_users_kind_hotspot), Modifier.weight(1f))
                Field(stringResource(R.string.active_users_f_profile), s.profile ?: unknown, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Field(stringResource(R.string.active_users_f_ip), s.address.ifBlank { unknown }, Modifier.weight(1f))
                Field(stringResource(R.string.active_users_f_mac), s.macAddress.ifBlank { unknown }, Modifier.weight(1f))
            }
            if (!isUm && (s.server.isNotBlank() || s.loginBy.isNotBlank())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    Field(stringResource(R.string.active_users_f_server), s.server.ifBlank { unknown }, Modifier.weight(1f))
                    Field(stringResource(R.string.active_users_f_login_by), s.loginBy.ifBlank { unknown }, Modifier.weight(1f))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Field(stringResource(R.string.active_users_f_uptime), formatSessionDuration(s.uptimeSeconds), Modifier.weight(1f))
                // وقت البدء من ساعة الراوتر نفسها؛ غير مقروءة (وHotspot لا يوفره) ⇒ «غير معروف» (لا تقدير)
                Field(
                    stringResource(R.string.active_users_f_started),
                    s.startedEpochSeconds?.let { formatClock(it * 1000) } ?: unknown,
                    Modifier.weight(1f)
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Field(stringResource(R.string.active_users_f_download), formatLimitBytes(s.downloadBytes), Modifier.weight(1f))
                Field(stringResource(R.string.active_users_f_upload), formatLimitBytes(s.uploadBytes), Modifier.weight(1f))
            }
            // الفصل من هذه الشاشة لكلا النوعين: User Manager (على NAS) وHotspot (إزالة الجلسة النشطة)
            OutlinedButton(onClick = onDisconnect, enabled = actionsEnabled && !busy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusSM)) {
                if (busy) MgtikSpinner(Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS)
                else Text(stringResource(R.string.live_disconnect_btn))
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}
