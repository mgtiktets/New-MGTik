package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import androidx.compose.foundation.layout.*
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.ui.designsystem.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ps.mgtik.hotspot.domain.model.ArchiveType
import ps.mgtik.hotspot.domain.model.ArchiveUsageSource
import ps.mgtik.hotspot.domain.model.ArchivedUserSnapshot
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.OwnerAccount
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.core.util.toSortableIso
import ps.mgtik.hotspot.ui.util.formatIsoDateTime
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.formatLimitDuration
import ps.mgtik.hotspot.ui.viewmodel.UsersViewModel

/**
 * S22_HistoricalUsersArchiveScreen - أرشيف المستخدمين السابقين (§22).
 * تم التطهير البرمجي:
 * 1. Resource Bound: ربط كافة النصوص بـ strings.xml.
 * 2. Theme Compliance: استخدام ألوان النظام و Dimens الموحدة.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S22_HistoricalUsersArchiveScreen(
    viewModel: UsersViewModel,
    owners: List<OwnerAccount> = emptyList(),
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    // كل فتح للشاشة يقرأ الأرشيف المحلي (Room) من أول صفحة: يلتقط ما أُرشف منذ آخر زيارة على هذا الجهاز
    LaunchedEffect(Unit) { viewModel.loadArchivedUsers() }

    var query by rememberSaveable { mutableStateOf("") }
    val selectionState = rememberFilterSelection()
    var selection by selectionState
    var showFilterSheet by remember { mutableStateOf(false) }
    var detailsTarget by remember { mutableStateOf<ArchivedUserSnapshot?>(null) }
    val ownerNames = remember(owners) { owners.associate { it.ownerId to it.name } }
    val listState = rememberLazyListState()
    val headerState = rememberCollapsingHeaderState()
    val sort = selection.keys(G_SORT).firstOrNull()
        ?.let { k -> ArchiveSort.entries.firstOrNull { it.name == k } } ?: ArchiveSort.NEWEST

    // اسم المالك: اللقطة وقت الأرشفة أولاً (تبقى صحيحة لو أُرشف المالك/غُيّر اسمه)، ثم الحالي، ثم المعرّف
    fun ownerLabel(u: ArchivedUserSnapshot): String? {
        val id = u.administrativeSnapshot["ownerId"].orEmpty()
        return u.administrativeSnapshot["ownerName"]?.takeIf { it.isNotBlank() }
            ?: ownerNames[id]?.takeIf { it.isNotBlank() }
            ?: id.takeIf { it.isNotBlank() }
    }

    val visibleUsers = remember(state.archivedUsers, query, sort, ownerNames) {
        val q = query.trim()
        val filtered = if (q.isEmpty()) state.archivedUsers
        else state.archivedUsers.filter {
            it.routerUsername.contains(q, ignoreCase = true) ||
                it.reason.contains(q, ignoreCase = true) ||
                it.originalRecordUuid.contains(q, ignoreCase = true) ||
                ownerLabel(it)?.contains(q, ignoreCase = true) == true
        }
        when (sort) {
            ArchiveSort.NEWEST -> filtered.sortedByDescending { it.archivedAt }
            ArchiveSort.OLDEST -> filtered.sortedBy { it.archivedAt }
            ArchiveSort.NAME -> filtered.sortedBy { it.routerUsername.lowercase() }
        }
    }

    // البحث في الذاكرة على الصفحات المحمَّلة: أثناء البحث نكمل جلب الصفحات (من Room) حتى يغطي كل الأرشيف
    LaunchedEffect(query, state.archivedUsers.size, state.hasMoreArchived, state.isLoading, state.isLoadingMore, state.archiveErrorResId) {
        if (query.isNotBlank() && state.hasMoreArchived && !state.isLoading && !state.isLoadingMore && state.archiveErrorResId == null) {
            viewModel.loadMoreArchivedUsers()
        }
    }

    // تحميل تدريجي: عند الاقتراب من نهاية القائمة المحمَّلة تُجلب الصفحة التالية
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, state.hasMoreArchived, state.archivedUsers.size) {
        if (nearEnd && state.hasMoreArchived) viewModel.loadMoreArchivedUsers()
    }

    // ── Pull-to-refresh: يعيد قراءة الأرشيف من أول صفحة فعلياً؛ المؤشر يتبع حالة التحميل الحقيقية ──
    var refreshRequested by remember { mutableStateOf(false) }
    val busyState = rememberUpdatedState(state.isLoading)
    LaunchedEffect(refreshRequested) {
        if (refreshRequested) {
            withTimeoutOrNull(2_000) { snapshotFlow { busyState.value }.first { it } }
            withTimeoutOrNull(90_000) { snapshotFlow { busyState.value }.first { !it } }
            refreshRequested = false
        }
    }
    val pullState = rememberPullToRefreshState()

    val sortGroup = FilterGroup(
        id = G_SORT, title = stringResource(R.string.archive_users_sort_group), mode = FilterMode.Single,
        defaultKey = ArchiveSort.NEWEST.name,
        options = ArchiveSort.entries.map { option ->
            FilterOption(option.name, stringResource(when (option) {
                ArchiveSort.NEWEST -> R.string.archive_users_sort_newest
                ArchiveSort.OLDEST -> R.string.archive_users_sort_oldest
                ArchiveSort.NAME -> R.string.archive_users_sort_name
            }))
        }
    )
    val groups = listOf(sortGroup)
    val activeChips = activeFilters(groups, selection)
    val filterDesc = if (selection.activeCount > 0)
        stringResource(R.string.ds_filter_open_count_fmt, selection.activeCount) else stringResource(R.string.ds_filter_open)

    if (showFilterSheet) {
        MgtikFilterSheet(groups = groups, initial = selection, onApply = { selection = it }, onDismiss = { showFilterSheet = false })
    }

    detailsTarget?.let { target ->
        ArchivedUserDetailsSheet(user = target, ownerName = ownerLabel(target), onDismiss = { detailsTarget = null })
    }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.archive_users_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                }
            )
        }
    ) { padding ->
        MgtikCollapsingHeaderLayout(
            state = headerState,
            listState = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            header = {
                Column(
                    Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text(stringResource(R.string.archive_users_search_placeholder)) },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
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
                        onClearAll = { selection = FilterSelection() }
                    )
                }
            }
        ) { headerHeight ->
            PullToRefreshBox(
                isRefreshing = refreshRequested,
                onRefresh = { refreshRequested = true; viewModel.loadArchivedUsers() },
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
                val errorResId = state.archiveErrorResId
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
                        state.isLoading && state.archivedUsers.isEmpty() -> item(key = "loading") { MgtikSkeletonList() }
                        errorResId != null && state.archivedUsers.isEmpty() -> item(key = "error") {
                            MgtikErrorState(
                                title = stringResource(errorResId),
                                onRetry = { viewModel.loadArchivedUsers() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        visibleUsers.isEmpty() && !state.hasMoreArchived -> item(key = "empty") {
                            val searching = query.isNotBlank()
                            MgtikEmptyStateWithAction(
                                icon = if (searching) Icons.Default.SearchOff else Icons.Default.History,
                                title = stringResource(if (searching) R.string.archive_users_no_match else R.string.archive_users_empty),
                                actionLabel = if (searching) stringResource(R.string.ds_empty_clear_filters) else null,
                                onAction = if (searching) ({ query = ""; selection = FilterSelection() }) else null,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        else -> {
                            items(visibleUsers, key = { it.archiveId }, contentType = { "archived" }) { user ->
                                ArchivedUserCard(user, ownerName = ownerLabel(user), onClick = { detailsTarget = user })
                            }
                            if (state.isLoadingMore || state.hasMoreArchived || errorResId != null) {
                                item(key = "footer") {
                                    Box(modifier = Modifier.fillMaxWidth().padding(Dimens.SpaceMD), contentAlignment = Alignment.Center) {
                                        when {
                                            state.isLoadingMore -> MgtikSpinner(modifier = Modifier.size(Dimens.IconSizeLarge))
                                            errorResId != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(stringResource(errorResId), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                                TextButton(onClick = { viewModel.loadMoreArchivedUsers() }) {
                                                    Text(stringResource(R.string.archive_users_retry))
                                                }
                                            }
                                            else -> TextButton(onClick = { viewModel.loadMoreArchivedUsers() }) {
                                                Text(stringResource(R.string.archive_users_load_more))
                                            }
                                        }
                                    }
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

private enum class ArchiveSort { NEWEST, OLDEST, NAME }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivedUserCard(user: ArchivedUserSnapshot, ownerName: String? = null, onClick: () -> Unit = {}) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = user.routerUsername,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = formatIsoDateTime(user.archivedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!ownerName.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.archive_users_label_owner, ownerName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = stringResource(R.string.archive_users_label_reason, user.reason),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = stringResource(archiveTypeLabel(user.archiveType)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.archive_users_label_record_id, user.originalRecordUuid.take(8)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(Dimens.RadiusXS)
                ) {
                    Text(
                        text = stringResource(R.string.archive_users_status_archived),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = Dimens.SpaceXXS)
                    )
                }
            }
        }
    }
}

@Composable
private fun ArchivedUserDetailsSheet(user: ArchivedUserSnapshot, ownerName: String?, onDismiss: () -> Unit) {
    val rows = buildList {
        if (!ownerName.isNullOrBlank()) add(stringResource(R.string.user_detail_owner) to ownerName)
        add(stringResource(R.string.archive_users_detail_reason) to user.reason)
        add(stringResource(R.string.archive_type_label) to stringResource(archiveTypeLabel(user.archiveType)))
        add(stringResource(R.string.archive_users_detail_archived_at) to formatIsoDateTime(user.archivedAt))
        add(stringResource(R.string.archive_users_detail_record) to user.originalRecordUuid)
        user.administrativeSnapshot["status"]?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.user_detail_status) to it) }
        user.administrativeSnapshot["origin"]?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.user_detail_origin) to it) }
        user.administrativeSnapshot["batchId"]?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.user_detail_batch) to it) }
        user.administrativeSnapshot["createdAt"]?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.user_detail_created) to formatIsoDateTime(it)) }

        // إحصائيات الاستخدام والحالة التشغيلية وقت الأرشفة (لقطة محلية)؛ لا نعرض قيماً غير مقروءة على أنها صفر
        val usage = user.usage
        add(stringResource(R.string.archive_usage_source_label) to stringResource(when (usage.source) {
            ArchiveUsageSource.LIVE -> R.string.archive_usage_source_live
            ArchiveUsageSource.CACHED -> R.string.archive_usage_source_cached
            ArchiveUsageSource.UNAVAILABLE -> R.string.archive_usage_source_unavailable
        }))
        val snap = usage.snapshot
        if (snap != null) {
            usage.capturedAtMillis?.let {
                add(stringResource(R.string.archive_usage_captured_at) to formatIsoDateTime(java.util.Date(it).toSortableIso()))
            }
            add(stringResource(R.string.archive_usage_account_state) to stringResource(
                if (snap.disabled) R.string.archive_usage_account_disabled else R.string.archive_usage_account_enabled
            ))
            snap.profile?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.archive_usage_profile) to it) }
            snap.usedBytes?.let { add(stringResource(R.string.archive_usage_used_bytes) to formatLimitBytes(it)) }
            snap.usedUptimeSeconds?.let { add(stringResource(R.string.archive_usage_used_uptime) to formatLimitDuration(it)) }
            snap.usedDownloadBytes?.let { add(stringResource(R.string.archive_usage_used_download) to formatLimitBytes(it)) }
            snap.usedUploadBytes?.let { add(stringResource(R.string.archive_usage_used_upload) to formatLimitBytes(it)) }
            snap.totalBytes?.let { add(stringResource(R.string.archive_usage_total_bytes) to formatLimitBytes(it)) }
            snap.totalUptimeSeconds?.let { add(stringResource(R.string.archive_usage_total_uptime) to formatLimitDuration(it)) }
            snap.limitTransferBytes?.let { add(stringResource(R.string.archive_usage_limit_bytes) to formatLimitBytes(it)) }
            snap.limitUptimeSeconds?.let { add(stringResource(R.string.archive_usage_limit_uptime) to formatLimitDuration(it)) }
        }
    }
    MgtikConfirmSheet(
        title = user.routerUsername,
        summary = rows,
        confirmLabel = stringResource(R.string.common_close),
        cancelLabel = "",
        onConfirm = onDismiss,
        onDismiss = onDismiss
    )
}

private fun archiveTypeLabel(type: ArchiveType): Int = when (type) {
    ArchiveType.DISABLED -> R.string.archive_type_disabled
    ArchiveType.MISSING -> R.string.archive_type_missing
}
