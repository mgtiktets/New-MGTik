package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.model.TicketStatus
import ps.mgtik.hotspot.domain.model.TicketType
import ps.mgtik.hotspot.domain.support.SupportDateRange
import ps.mgtik.hotspot.domain.support.SupportSort
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.formatIsoDateTime
import ps.mgtik.hotspot.ui.viewmodel.SupportBulkViewModel
import ps.mgtik.hotspot.ui.viewmodel.SupportTicketsViewModel

/**
 * S40 - تذاكر الدعم الفني: مؤشرات (نقرها يطبّق الفلتر داخل الشاشة)، بحث، فلاتر في ورقة سفلية، وتحميل تدريجي.
 * حالة الفلاتر في الـ ViewModel، والواجهة تعكسها (مثل S12). القائمة لحظية (مستمع واحد يملكه الـ ViewModel).
 */
@Composable
fun S40_SupportTicketsScreen(
    viewModel: SupportTicketsViewModel,
    bulk: SupportBulkViewModel,
    onOpenTicket: (String) -> Unit,
    onOpenTools: () -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val bulkState by bulk.state.collectAsState()
    val names by bulk.names.collectAsState()
    val listState = rememberLazyListState()
    val headerState = rememberCollapsingHeaderState()
    val isOnline by rememberIsOnline()
    var showFilterSheet by remember { mutableStateOf(false) }

    val visible = remember(state.loaded, state.query, state.unreadOnly, state.dateRange, state.sort) { state.visible }

    val selection = remember(state.status, state.type, state.unreadOnly, state.dateRange, state.sort) {
        FilterSelection(buildMap {
            state.type?.let { put(G_TYPE, setOf(it.name)) }
            state.status?.let { put(G_STATUS, setOf(it.name)) }
            if (state.unreadOnly) put(G_UNREAD, setOf(UNREAD_KEY))
            if (state.dateRange != SupportDateRange.ALL) put(G_DATE, setOf(state.dateRange.name))
            if (state.sort != SupportSort.LATEST_ACTIVITY) put(G_SORT, setOf(state.sort.name))
        })
    }
    fun applySelection(sel: FilterSelection) {
        viewModel.setType(sel.keys(G_TYPE).firstOrNull()?.let { k -> TicketType.entries.firstOrNull { it.name == k } })
        viewModel.setStatus(sel.keys(G_STATUS).firstOrNull()?.let { k -> TicketStatus.entries.firstOrNull { it.name == k } })
        viewModel.setUnreadOnly(UNREAD_KEY in sel.keys(G_UNREAD))
        viewModel.setDateRange(sel.keys(G_DATE).firstOrNull()?.let { k -> SupportDateRange.entries.firstOrNull { it.name == k } } ?: SupportDateRange.ALL)
        viewModel.setSort(sel.keys(G_SORT).firstOrNull()?.let { k -> SupportSort.entries.firstOrNull { it.name == k } } ?: SupportSort.LATEST_ACTIVITY)
    }

    val groups = listOf(
        FilterGroup(
            id = G_TYPE, title = stringResource(R.string.support_filter_type), mode = FilterMode.Single,
            options = TicketType.entries.map { FilterOption(it.name, stringResource(ticketTypeRes(it))) }
        ),
        FilterGroup(
            id = G_STATUS, title = stringResource(R.string.support_filter_status), mode = FilterMode.Single,
            options = TicketStatus.entries.map { FilterOption(it.name, stringResource(ticketStatusRes(it))) }
        ),
        FilterGroup(
            id = G_UNREAD, title = stringResource(R.string.support_filter_unread),
            options = listOf(FilterOption(UNREAD_KEY, stringResource(R.string.support_filter_unread_only)))
        ),
        FilterGroup(
            id = G_DATE, title = stringResource(R.string.support_filter_date), mode = FilterMode.Single,
            options = listOf(
                FilterOption(SupportDateRange.TODAY.name, stringResource(R.string.support_date_today)),
                FilterOption(SupportDateRange.LAST_7.name, stringResource(R.string.support_date_7)),
                FilterOption(SupportDateRange.LAST_30.name, stringResource(R.string.support_date_30))
            )
        ),
        FilterGroup(
            id = G_SORT, title = stringResource(R.string.support_sort_group), mode = FilterMode.Single,
            defaultKey = SupportSort.LATEST_ACTIVITY.name,
            options = listOf(
                FilterOption(SupportSort.LATEST_ACTIVITY.name, stringResource(R.string.support_sort_latest)),
                FilterOption(SupportSort.OLDEST.name, stringResource(R.string.support_sort_oldest)),
                FilterOption(SupportSort.UNREAD_FIRST.name, stringResource(R.string.support_sort_unread))
            )
        )
    )
    val activeChips = activeFilters(groups, selection)
    val filterDesc = if (selection.activeCount > 0)
        stringResource(R.string.ds_filter_open_count_fmt, selection.activeCount) else stringResource(R.string.ds_filter_open)

    if (showFilterSheet) {
        MgtikFilterSheet(groups = groups, initial = selection, onApply = { applySelection(it) }, onDismiss = { showFilterSheet = false })
    }

    BulkSheet(
        state = bulkState, onClose = bulk::close, onQuery = bulk::setQuery, onPick = bulk::pick, onBack = bulk::backToPick,
        onFallback = bulk::setFallbackName, onVariant = bulk::setVariant, onConfirm = bulk::confirm, onRetry = bulk::retryFailed
    )

    BulkStatusSheet(
        state = bulkState, onClose = bulk::closeStatus, onChoose = bulk::chooseStatus, onBack = bulk::backStatus,
        onConfirm = bulk::confirmStatus, onRetry = bulk::retryStatusFailed
    )

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.support_title)) },
                navigationIcon = {
                    MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), onClick = onBack)
                },
                actions = {
                    MgtikIconButton(icon = if (bulkState.selectionMode) Icons.Default.Close else Icons.Default.Checklist, contentDescription = stringResource(R.string.crm_select_mode), onClick = bulk::toggleMode, style = if (bulkState.selectionMode) MgtikIconButtonStyle.Selected else MgtikIconButtonStyle.Neutral)
                    MgtikIconButton(icon = Icons.Default.Settings, contentDescription = stringResource(R.string.crm_tools), onClick = onOpenTools)
                }
            )
        },
        bottomBar = {
            if (bulkState.selectionMode) {
                Surface(tonalElevation = 3.dp) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Text(stringResource(R.string.crm_selected_fmt, bulkState.selected.size), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { if (bulkState.selected.size == visible.size) bulk.clearSelection() else bulk.selectAll(visible.map { it.id }) }) {
                            Text(stringResource(if (bulkState.selected.size == visible.size && visible.isNotEmpty()) R.string.crm_clear_selection else R.string.crm_select_all))
                        }
                        MgtikButton(
                            text = stringResource(R.string.crm_bulk_status),
                            onClick = { bulk.openStatus(visible) },
                            enabled = bulkState.selected.isNotEmpty(),
                            style = MgtikButtonStyle.Secondary
                        )
                        MgtikButton(
                            text = stringResource(R.string.crm_bulk_reply),
                            onClick = { bulk.openPicker(visible) },
                            enabled = bulkState.selected.isNotEmpty()
                        )
                    }
                }
            }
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
                    if (!isOnline) MgtikOfflineBanner()
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                    ) {
                        val c = state.counts
                        StatTile(R.string.support_stat_new, c.new, state.status == TicketStatus.NEW) {
                            viewModel.setStatus(if (state.status == TicketStatus.NEW) null else TicketStatus.NEW)
                        }
                        StatTile(R.string.support_stat_reviewing, c.reviewing, state.status == TicketStatus.REVIEWING) {
                            viewModel.setStatus(if (state.status == TicketStatus.REVIEWING) null else TicketStatus.REVIEWING)
                        }
                        StatTile(R.string.support_stat_waiting_admin, c.waitingAdmin, state.unreadOnly) {
                            viewModel.setUnreadOnly(!state.unreadOnly)
                        }
                        StatTile(R.string.support_stat_waiting_customer, c.waitingCustomer, state.status == TicketStatus.WAITING_CUSTOMER) {
                            viewModel.setStatus(if (state.status == TicketStatus.WAITING_CUSTOMER) null else TicketStatus.WAITING_CUSTOMER)
                        }
                        StatTile(R.string.support_stat_replied, c.replied, state.status == TicketStatus.REPLIED) {
                            viewModel.setStatus(if (state.status == TicketStatus.REPLIED) null else TicketStatus.REPLIED)
                        }
                        StatTile(R.string.support_stat_resolved, c.resolved, state.status == TicketStatus.RESOLVED) {
                            viewModel.setStatus(if (state.status == TicketStatus.RESOLVED) null else TicketStatus.RESOLVED)
                        }
                        StatTile(R.string.support_stat_closed, c.closed, state.status == TicketStatus.CLOSED) {
                            viewModel.setStatus(if (state.status == TicketStatus.CLOSED) null else TicketStatus.CLOSED)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        OutlinedTextField(
                            value = state.query,
                            onValueChange = viewModel::setQuery,
                            placeholder = { Text(stringResource(R.string.support_search_hint), maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            trailingIcon = {
                                if (state.query.isNotEmpty()) {
                                    MgtikIconButton(icon = Icons.Default.Close, contentDescription = stringResource(R.string.ds_filter_clear_all), onClick = { viewModel.setQuery("") })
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
                        onRemove = { f -> applySelection(selection.remove(f.groupId, f.key)) },
                        onClearAll = { viewModel.clearFilters() }
                    )
                }
            }
        ) { headerHeight ->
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
                    state.isLoading && state.loaded.isEmpty() -> item(key = "loading") { MgtikSkeletonList() }
                    state.loadErrorResId != null && state.loaded.isEmpty() -> item(key = "error") {
                        MgtikErrorState(
                            title = stringResource(R.string.support_load_error),
                            message = stringResource(state.loadErrorResId!!),
                            onRetry = viewModel::retry,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    visible.isEmpty() -> item(key = "empty") {
                        val filtered = state.loaded.isNotEmpty() || state.status != null || state.type != null
                        MgtikEmptyStateWithAction(
                            icon = if (filtered) Icons.Default.SearchOff else Icons.Default.Inbox,
                            title = stringResource(if (filtered) R.string.support_empty_filtered else R.string.support_empty),
                            actionLabel = if (filtered) stringResource(R.string.ds_empty_clear_filters) else null,
                            onAction = if (filtered) ({ viewModel.clearFilters() }) else null,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> {
                        items(visible, key = { it.id }, contentType = { "ticket" }) { t ->
                            val customerName = bulk.keyOf(t.contact)?.let { names[it] }
                            if (bulkState.selectionMode) SelectableTicketRow(t, customerName, t.id in bulkState.selected) { bulk.toggle(t.id) }
                            else TicketRow(t, customerName, onClick = { onOpenTicket(t.id) })
                        }
                        if (state.hasMore) {
                            item(key = "more") {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TextButton(onClick = viewModel::loadMore) { Text(stringResource(R.string.support_load_more)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(labelRes: Int, count: Int, selected: Boolean, onClick: () -> Unit) {
    MgtikStatTile(selected = selected, onClick = onClick, modifier = Modifier.width(112.dp)) {
        Column(Modifier.padding(Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
            Text(count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(stringResource(labelRes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun TicketRow(t: SupportTicket, customerName: String?, onClick: () -> Unit) {
    val color = ticketStatusColor(t.status)
    MgtikListItem(
        title = customerName ?: t.username.ifBlank { "#${t.shortId}" },
        onClick = onClick,
        avatarColor = color,
        overline = "#${t.shortId} · ${stringResource(ticketTypeRes(t.type))}",
        supportingLines = listOfNotNull(
            t.contact.takeIf { it.isNotBlank() },
            t.lastMessagePreview.takeIf { it.isNotBlank() },
            formatIsoDateTime(t.lastMessageAt)
        ),
        badges = {
            SupportChip(stringResource(ticketStatusRes(t.status)), color)
            if (t.unreadByAdmin > 0) {
                SupportChip(stringResource(R.string.support_unread_badge_fmt, t.unreadByAdmin), MaterialTheme.colorScheme.error)
            }
        }
    )
}

/** صف تذكرة في وضع التحديد: صندوق اختيار + اسم/مستخدم + حالة. */
@Composable
private fun SelectableTicketRow(t: SupportTicket, customerName: String?, checked: Boolean, onToggle: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(Dimens.RadiusMD),
        color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle)
    ) {
        Row(Modifier.padding(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f)) {
                Text(customerName ?: t.username.ifBlank { "#${t.shortId}" }, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(listOfNotNull(t.contact.takeIf { it.isNotBlank() }, formatIsoDateTime(t.lastMessageAt)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            SupportChip(stringResource(ticketStatusRes(t.status)), ticketStatusColor(t.status))
        }
    }
}

private const val G_TYPE = "type"
private const val G_STATUS = "status"
private const val G_UNREAD = "unread"
private const val G_DATE = "date"
private const val G_SORT = "sort"
private const val UNREAD_KEY = "UNREAD"
