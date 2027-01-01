package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeviceUnknown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import ps.mgtik.hotspot.ui.designsystem.MgtikSearchField
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikErrorState
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.MgtikSkeletonList
import ps.mgtik.hotspot.ui.theme.Dimens

/** Device Explorer: بحث موحّد + قوالب تصفية جاهزة + خمس طرق عرض (قائمة/بطاقات/تجميع بالنوع/الشركة/حالة التعرف). */
@Composable
fun DeviceExplorerScreen(
    state: ScreenState,
    devices: List<DeviceUi>,
    initialFilter: QuickFilter,
    onOpenDevice: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (state) {
        ScreenState.LOADING -> { Column(modifier.padding(Dimens.ScreenHorizontalPadding)) { MgtikSkeletonList(count = 6) }; return }
        ScreenState.ERROR -> { MgtikErrorState(stringResource(R.string.nd_err_title), modifier.fillMaxSize(), stringResource(R.string.nd_err_msg), onRetry); return }
        else -> Unit
    }
    // عقدة الراوتر الاصطناعية جذر للخريطة فقط وليست جهازاً قابلاً للاكتشاف أو التسجيل.
    val data = if (state == ScreenState.EMPTY) emptyList() else devices.filterNot { it.id == DiscoveryLiveMapper.ROUTER_ID }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable(initialFilter) { mutableStateOf(initialFilter) }
    var view by rememberSaveable { mutableStateOf(ViewMode.LIST) }
    val ctx = LocalContext.current
    val labels: (DeviceUi) -> List<String> = { d ->
        listOf(ctx.getString(d.kind.label), ctx.getString(d.ident.label), ctx.getString(d.conn.label))
    }
    val shown = applyQuickFilter(data, filter).filter { matchesQuery(it, query, labels) }

    Column(modifier.fillMaxSize()) {
        if (state == ScreenState.OFFLINE) MgtikOfflineBanner(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM))
        MgtikSearchField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(stringResource(R.string.nd_search_hint)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, stringResource(R.string.nd_clear)) } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM)
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            QuickFilter.entries.forEach { f ->
                val n = applyQuickFilter(data, f).size
                MgtikFilterChip(selected = filter == f, onClick = { filter = f }, label = "${ctx.getString(f.label)} ($n)")
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            ViewMode.entries.forEach { v -> MgtikFilterChip(selected = view == v, onClick = { view = v }, label = stringResource(v.label)) }
        }

        if (shown.isEmpty()) {
            MgtikEmptyStateWithAction(
                icon = Icons.Default.DeviceUnknown,
                title = stringResource(if (data.isEmpty()) R.string.nd_empty_title else R.string.nd_no_match),
                hint = stringResource(if (data.isEmpty()) R.string.nd_empty_hint else R.string.nd_no_match_hint),
                actionLabel = if (data.isNotEmpty()) stringResource(R.string.nd_reset_filters) else null,
                onAction = if (data.isNotEmpty()) { { query = ""; filter = QuickFilter.ALL } } else null,
                modifier = Modifier.fillMaxWidth()
            )
            return@Column
        }

        val groups: List<Pair<String, List<DeviceUi>>> = when (view) {
            ViewMode.LIST, ViewMode.CARDS -> listOf("" to shown)
            ViewMode.BY_KIND -> shown.groupBy { it.kind }.map { (k, v) -> ctx.getString(k.label) to v }
            ViewMode.BY_VENDOR -> shown.groupBy { it.vendorActual ?: it.vendorRegistered ?: ctx.getString(R.string.nd_vendor_unknown) }.map { it.key to it.value }
            ViewMode.BY_IDENT -> shown.groupBy { it.ident }.map { (k, v) -> ctx.getString(k.label) to v }
        }
        LazyColumn(
            Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            groups.forEach { (title, list) ->
                if (title.isNotEmpty()) item(key = "h_$title") {
                    Text("$title · ${list.size}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = Dimens.SpaceSM))
                }
                if (view == ViewMode.CARDS) {
                    items(list.chunked(2), key = { row -> "c_" + title + row.first().id }) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            row.forEach { d -> DeviceCard(d, { onOpenDevice(d.id) }, Modifier.weight(1f)) }
                            if (row.size == 1) Column(Modifier.weight(1f)) {}
                        }
                    }
                } else {
                    items(list, key = { "r_" + title + it.id }) { d -> DeviceRow(d, { onOpenDevice(d.id) }) }
                }
            }
        }
    }
}
