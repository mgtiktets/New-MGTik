package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.util.LocalCurrencySymbol
import androidx.compose.foundation.BorderStroke
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import ps.mgtik.hotspot.ui.designsystem.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.OwnerFilter
import ps.mgtik.hotspot.ui.viewmodel.OwnerSort
import ps.mgtik.hotspot.ui.viewmodel.OwnersUiState

/**
 * الشاشة 12: دليل الملاك والموزعين المالي (§4.18) — ملخص إجمالي، تصفية تشغيلية، وصفوف تُظهر الرصيد والمستحق والحالة.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S12_OwnerDirectoryScreen(
    state: OwnersUiState,
    onSearchQueryChanged: (String) -> Unit,
    onFilterChanged: (OwnerFilter) -> Unit,
    onSortChanged: (OwnerSort) -> Unit = {},
    onSelectOwner: (OwnerAccount) -> Unit,
    onOpenCreateOwner: () -> Unit,
    onMessageShown: () -> Unit,
    onBack: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val currency = LocalCurrencySymbol.current

    LaunchedEffect(state.successMessageResId, state.errorMessageResId) {
        val message = state.successMessageResId ?: state.errorMessageResId
        if (message != null) {
            snackbarHostState.showSnackbar(context.getString(message))
            onMessageShown()
        }
    }

    // ملخص الدليل على الملاك الفعّالين/الموقوفين (المؤرشفون خارج الأرقام)
    val live = state.ownersSummary.filter { it.status != OwnerStatus.ARCHIVED }
    val totalCredit = live.sumOf { maxOf(it.availableCreditMinor, 0L) }
    val totalDues = live.sumOf { state.dueByOwner[it.ownerId] ?: 0L }

    val listState = rememberLazyListState()
    val headerState = rememberCollapsingHeaderState()
    val isOnline by rememberIsOnline()
    var showFilterSheet by remember { mutableStateOf(false) }

    // الحالة (بحث/فلتر/ترتيب) تعيش في الـ ViewModel أصلاً؛ الفلاتر هنا مرآة لها لا نسخة ثانية
    val selection = remember(state.filter, state.sort) {
        FilterSelection(buildMap {
            if (state.filter != OwnerFilter.ALL) put(G_FILTER, setOf(state.filter.name))
            if (state.sort != OwnerSort.NAME) put(G_SORT, setOf(state.sort.name))
        })
    }
    fun applySelection(sel: FilterSelection) {
        onFilterChanged(sel.keys(G_FILTER).firstOrNull()?.let { k -> OwnerFilter.entries.firstOrNull { it.name == k } } ?: OwnerFilter.ALL)
        onSortChanged(sel.keys(G_SORT).firstOrNull()?.let { k -> OwnerSort.entries.firstOrNull { it.name == k } } ?: OwnerSort.NAME)
    }

    val filterGroup = FilterGroup(
        id = G_FILTER, title = stringResource(R.string.owner_filter_group), mode = FilterMode.Single,
        options = OwnerFilter.entries.filter { it != OwnerFilter.ALL }.map { f ->
            FilterOption(f.name, stringResource(when (f) {
                OwnerFilter.ALL -> R.string.owner_filter_all
                OwnerFilter.WITH_DUES -> R.string.owner_filter_dues
                OwnerFilter.WITH_CREDIT -> R.string.owner_filter_credit
                OwnerFilter.SUSPENDED -> R.string.owner_filter_suspended
                OwnerFilter.ARCHIVED -> R.string.owner_filter_archived
            }))
        }
    )
    val sortGroup = FilterGroup(
        id = G_SORT, title = stringResource(R.string.owner_sort_title), mode = FilterMode.Single,
        defaultKey = OwnerSort.NAME.name,
        options = OwnerSort.entries.map { so ->
            FilterOption(so.name, stringResource(when (so) {
                OwnerSort.NAME -> R.string.owner_sort_name
                OwnerSort.DUES_DESC -> R.string.owner_sort_dues
                OwnerSort.CREDIT_DESC -> R.string.owner_sort_credit
            }))
        }
    )
    val groups = listOf(filterGroup, sortGroup)
    val activeChips = activeFilters(groups, selection)
    val filterDesc = if (selection.activeCount > 0)
        stringResource(R.string.ds_filter_open_count_fmt, selection.activeCount) else stringResource(R.string.ds_filter_open)

    if (showFilterSheet) {
        MgtikFilterSheet(
            groups = groups,
            initial = selection,
            onApply = { applySelection(it) },
            onDismiss = { showFilterSheet = false }
        )
    }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.owner_directory_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onOpenCreateOwner,
                containerColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Default.PersonAdd, contentDescription = stringResource(R.string.owner_form_add_title))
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
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
                ) {
                    if (!isOnline) MgtikOfflineBanner()
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        MgtikStatTile(selected = false, onClick = null, modifier = Modifier.weight(1f)) {
                            OwnerStatTile(stringResource(R.string.owner_summary_owners), "${live.size}", Modifier.fillMaxWidth(), MaterialTheme.colorScheme.onSurface)
                        }
                        // النقر على البطاقة يطبّق الفلتر داخل الشاشة، والنقر مرة ثانية يلغيه
                        MgtikStatTile(
                            selected = state.filter == OwnerFilter.WITH_CREDIT,
                            onClick = { onFilterChanged(if (state.filter == OwnerFilter.WITH_CREDIT) OwnerFilter.ALL else OwnerFilter.WITH_CREDIT) },
                            modifier = Modifier.weight(1f)
                        ) {
                            OwnerStatTile(stringResource(R.string.owner_summary_credit_total), "${formatMoney(totalCredit)} $currency", Modifier.fillMaxWidth(), MaterialTheme.colorScheme.primary)
                        }
                        MgtikStatTile(
                            selected = state.filter == OwnerFilter.WITH_DUES,
                            onClick = { onFilterChanged(if (state.filter == OwnerFilter.WITH_DUES) OwnerFilter.ALL else OwnerFilter.WITH_DUES) },
                            modifier = Modifier.weight(1f)
                        ) {
                            OwnerStatTile(
                                stringResource(R.string.owner_summary_dues_total), "${formatMoney(totalDues)} $currency", Modifier.fillMaxWidth(),
                                if (totalDues > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = onSearchQueryChanged,
                            placeholder = { Text(stringResource(R.string.owner_search_placeholder)) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(Dimens.RadiusMD),
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            trailingIcon = {
                                if (state.searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { onSearchQueryChanged("") }) {
                                        Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.ds_filter_clear_all))
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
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
                        onClearAll = { applySelection(FilterSelection()) }
                    )
                }
            }
        ) { headerHeight ->
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing),
                contentPadding = PaddingValues(
                    start = Dimens.ScreenHorizontalPadding, end = Dimens.ScreenHorizontalPadding,
                    top = headerHeight + Dimens.SpaceSM, bottom = 80.dp
                )
            ) {
                when {
                    state.isLoading -> item(key = "loading") { MgtikSkeletonList() }
                    state.filteredOwners.isEmpty() -> item(key = "empty") {
                        val filtered = state.searchQuery.isNotEmpty() || state.filter != OwnerFilter.ALL
                        MgtikEmptyStateWithAction(
                            icon = Icons.Default.PeopleOutline,
                            title = when {
                                state.searchQuery.isNotEmpty() -> stringResource(R.string.owner_search_no_results)
                                state.filter != OwnerFilter.ALL -> stringResource(R.string.owner_empty_filtered)
                                else -> stringResource(R.string.owner_empty_all)
                            },
                            actionLabel = if (filtered) stringResource(R.string.ds_empty_clear_filters) else null,
                            onAction = if (filtered) ({ onSearchQueryChanged(""); onFilterChanged(OwnerFilter.ALL) }) else null,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> {
                    items(state.filteredOwners, key = { it.ownerId }, contentType = { "owner" }) { owner ->
                        val due = state.dueByOwner[owner.ownerId] ?: 0L
                        Card(
                            onClick = { onSelectOwner(owner) },
                            shape = RoundedCornerShape(Dimens.RadiusLG),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(Dimens.SpaceLG)
                                    .fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OwnerAvatar(owner.name)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = owner.name,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = owner.phone,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                    OwnerStatusBadge(owner.status)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    val isNegative = owner.availableCreditMinor < 0
                                    Text(
                                        text = "${formatMoney(owner.availableCreditMinor)} $currency",
                                        fontWeight = FontWeight.Bold,
                                        color = if (isNegative) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = stringResource(R.string.owner_label_available_credit),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (due > 0) {
                                        Text(
                                            text = "${stringResource(R.string.owner_label_due)} ${formatMoney(due)} $currency",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.error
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
    }
}

private const val G_FILTER = "filter"
private const val G_SORT = "sort"
