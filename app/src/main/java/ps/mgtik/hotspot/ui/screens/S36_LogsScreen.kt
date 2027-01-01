package ps.mgtik.hotspot.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.LogCategory
import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.LogServerFilter
import ps.mgtik.hotspot.domain.model.UmLogEntry
import ps.mgtik.hotspot.domain.usecase.LogPeriod
import ps.mgtik.hotspot.domain.usecase.UmLogQuery
import ps.mgtik.hotspot.domain.usecase.UmLogSearchResult
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.viewmodel.LogsSearchState
import ps.mgtik.hotspot.ui.viewmodel.LogsViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val FULL_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/** أنواع سجل User Manager الموثّقة (قيم حقل type): مطابقة تامة تُدفع إلى الراوتر متى ثبت الحقل. */
private val RAW_TYPES = listOf(
    "auth ok" to R.string.logs_type_auth_ok,
    "auth fail" to R.string.logs_type_auth_fail,
    "acct ok" to R.string.logs_type_acct_ok,
    "acct fail" to R.string.logs_type_acct_fail
)

@StringRes private fun categoryRes(c: LogCategory) = when (c) {
    LogCategory.AUTHENTICATION -> R.string.logs_cat_auth
    LogCategory.SESSIONS -> R.string.logs_cat_sessions
    LogCategory.PACKAGE_USAGE -> R.string.logs_cat_package
    LogCategory.ACCOUNT_EVENTS -> R.string.logs_cat_account
    LogCategory.SYSTEM_EVENTS -> R.string.logs_cat_system
}

@StringRes internal fun kindRes(k: LogEventKind) = when (k) {
    LogEventKind.AUTH_SUCCESS -> R.string.logs_kind_auth_success
    LogEventKind.AUTH_FAILURE -> R.string.logs_kind_auth_failure
    LogEventKind.AUTH_REJECTED -> R.string.logs_kind_auth_rejected
    LogEventKind.SESSION_START -> R.string.logs_kind_session_start
    LogEventKind.SESSION_END -> R.string.logs_kind_session_end
    LogEventKind.SESSION_DROPPED -> R.string.logs_kind_session_dropped
    LogEventKind.SESSION_INFO -> R.string.logs_kind_session_info
    LogEventKind.PACKAGE_STARTED -> R.string.logs_kind_package_started
    LogEventKind.PACKAGE_EXPIRED -> R.string.logs_kind_package_expired
    LogEventKind.TIME_EXHAUSTED -> R.string.logs_kind_time_exhausted
    LogEventKind.DATA_EXHAUSTED -> R.string.logs_kind_data_exhausted
    LogEventKind.ACCOUNT_EVENT -> R.string.logs_kind_account_event
    LogEventKind.ACCOUNT_STATUS_CHANGE -> R.string.logs_kind_account_status
    LogEventKind.USER_EVENT -> R.string.logs_kind_user_event
    LogEventKind.SYSTEM_ERROR -> R.string.logs_kind_system_error
    LogEventKind.UM_ERROR -> R.string.logs_kind_um_error
    LogEventKind.UNCLASSIFIED -> R.string.logs_kind_unclassified
}

@StringRes private fun periodRes(p: LogPeriod) = when (p) {
    LogPeriod.TODAY -> R.string.logs_period_today
    LogPeriod.LAST_24H -> R.string.logs_period_24h
    LogPeriod.LAST_7D -> R.string.logs_period_7d
    LogPeriod.LAST_30D -> R.string.logs_period_30d
    LogPeriod.ALL -> R.string.logs_period_all
}

@Composable
private fun categoryColor(c: LogCategory): Color {
    val ext = LocalMgtikExtendedColors.current
    return when (c) {
        LogCategory.AUTHENTICATION -> MaterialTheme.colorScheme.primary
        LogCategory.SESSIONS -> ext.info
        LogCategory.PACKAGE_USAGE -> ext.warning
        LogCategory.ACCOUNT_EVENTS -> MaterialTheme.colorScheme.tertiary
        LogCategory.SYSTEM_EVENTS -> MaterialTheme.colorScheme.error
    }
}

private fun formatTime(e: UmLogEntry, zone: ZoneId): String =
    e.epochSeconds?.let { FULL_FMT.format(Instant.ofEpochSecond(it).atZone(zone)) } ?: e.timeRaw.orEmpty()


/**
 * S36_LogsScreen - شاشة بحث واستعلام في سجلات User Manager. عند الفتح: نموذج معايير فقط ولا طلب للراوتر.
 * الطلب الوحيد يخرج من زر «بحث»؛ تعديل المعايير محلي بحت. «تحميل المزيد» من نتيجة محفوظة في الذاكرة.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S36_LogsScreen(
    onBack: () -> Unit,
    viewModel: LogsViewModel = hiltViewModel(),
    /** true ⇒ يُعرض كتبويب داخل Smart Logs Center بلا Scaffold/شريط علوي خاص به. */
    embedded: Boolean = false
) {
    val state by viewModel.uiState.collectAsState()
    val zone = remember { ZoneId.systemDefault() }
    val isOnline by rememberIsOnline()
    val focus = LocalFocusManager.current
    val searching = state.search is LogsSearchState.Searching
    val doSearch = { focus.clearFocus(); viewModel.search() }

    val wrap: @Composable (@Composable (PaddingValues) -> Unit) -> Unit = { content ->
        if (embedded) content(PaddingValues(0.dp))
        else Scaffold(topBar = { MgtikTopAppBar(title = { Text(stringResource(R.string.logs_title)) }) }) { content(it) }
    }
    wrap { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            if (!isOnline) item { MgtikOfflineBanner() }
            item { SearchForm(state.form, state.needCriterion, searching, viewModel, doSearch) }

            when (val s = state.search) {
                is LogsSearchState.Idle -> item {
                    Text(stringResource(R.string.logs_idle_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is LogsSearchState.Searching -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.logs_searching), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = viewModel::cancel) { Text(stringResource(R.string.logs_action_cancel)) }
                        }
                    }
                }
                is LogsSearchState.Failed -> item {
                    MgtikErrorState(
                        title = stringResource(R.string.logs_error), message = stringResource(s.errorResId),
                        onRetry = doSearch, modifier = Modifier.fillMaxWidth()
                    )
                }
                is LogsSearchState.Done -> {
                    val r = s.result
                    item { ResultSummary(r, zone, state.formChangedSinceSearch, viewModel::refresh) }
                    if (r.entries.isEmpty()) item {
                        Text(stringResource(R.string.logs_empty_filtered), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(r.entries.take(s.visibleCount), key = { it.id }) { e -> EventRow(e, zone) { viewModel.select(e) } }
                    if (r.entries.size > s.visibleCount) item {
                        OutlinedButton(onClick = viewModel::loadMore, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.logs_show_more_fmt, r.entries.size - s.visibleCount))
                        }
                    }
                }
            }
        }
    }

    state.selected?.let { e -> ModalBottomSheet(onDismissRequest = { viewModel.select(null) }) { EventDetails(e, zone) } }
}

@Composable
private fun SearchForm(form: UmLogQuery, needCriterion: Boolean, searching: Boolean, vm: LogsViewModel, onSearch: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.logs_form_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = form.username.orEmpty(), onValueChange = vm::setUsername, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.logs_field_username)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() })
            )
            OutlinedTextField(
                value = form.keyword.orEmpty(), onValueChange = vm::setKeyword, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.logs_field_keyword)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() })
            )
            ChipRow(R.string.logs_form_type) {
                RAW_TYPES.forEach { (raw, label) ->
                    FilterChip(selected = form.rawType == raw, onClick = { vm.setRawType(raw) }, label = { Text(stringResource(label)) })
                }
            }
            ChipRow(R.string.logs_form_category) {
                LogCategory.entries.forEach { c ->
                    FilterChip(selected = form.category == c, onClick = { vm.setCategory(c) }, label = { Text(stringResource(categoryRes(c))) })
                }
            }
            KindPicker(form.kind, vm::setKind)
            ChipRow(R.string.logs_form_period) {
                LogPeriod.entries.forEach { p ->
                    FilterChip(selected = form.period == p, onClick = { vm.setPeriod(p) }, label = { Text(stringResource(periodRes(p))) })
                }
            }
            if (needCriterion) Text(stringResource(R.string.logs_need_criterion), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onSearch, enabled = !searching, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.logs_action_search)) }
                OutlinedButton(onClick = vm::clear, enabled = !searching) { Text(stringResource(R.string.logs_action_clear)) }
            }
        }
    }
}

@Composable
private fun ChipRow(@StringRes title: Int, chips: @Composable () -> Unit) {
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) { chips() }
    }
}

@Composable
private fun KindPicker(selected: LogEventKind?, onPick: (LogEventKind?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(stringResource(R.string.logs_form_kind), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(selected?.let(::kindRes) ?: R.string.logs_any))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.logs_any)) }, onClick = { onPick(null); open = false })
                LogEventKind.entries.forEach { k ->
                    DropdownMenuItem(text = { Text(stringResource(kindRes(k))) }, onClick = { onPick(k); open = false })
                }
            }
        }
    }
}

/** ملخص يوضح بصدق ما نُفِّذ على الراوتر وما نُفِّذ محلياً، وحجم ما نُقل. */
@Composable
private fun ResultSummary(r: UmLogSearchResult, zone: ZoneId, stale: Boolean, onRefresh: () -> Unit) {
    val q = r.query
    val routerNames = buildList {
        if (LogServerFilter.USER in r.routerFiltered) add(stringResource(R.string.logs_flt_username))
        if (LogServerFilter.TYPE in r.routerFiltered) add(stringResource(R.string.logs_flt_type))
    }
    val localNames = buildList {
        if (q.username != null && LogServerFilter.USER !in r.routerFiltered) add(stringResource(R.string.logs_flt_username))
        if (q.rawType != null && LogServerFilter.TYPE !in r.routerFiltered) add(stringResource(R.string.logs_flt_type))
        if (q.keyword != null) add(stringResource(R.string.logs_flt_keyword))
        if (q.category != null) add(stringResource(R.string.logs_flt_category))
        if (q.kind != null) add(stringResource(R.string.logs_flt_kind))
        if (q.period != LogPeriod.ALL && r.periodApplied) add(stringResource(R.string.logs_flt_period))
    }
    val small = MaterialTheme.typography.labelSmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
        Text(stringResource(R.string.logs_result_counts_fmt, r.matched, r.totalRead), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        if (routerNames.isNotEmpty()) Text(stringResource(R.string.logs_scope_router_fmt, routerNames.joinToString("، ")), style = small, color = muted)
        else Text(stringResource(R.string.logs_scope_full_read), style = small, color = muted)
        if (localNames.isNotEmpty()) Text(stringResource(R.string.logs_scope_local_fmt, localNames.joinToString("، ")), style = small, color = muted)
        if (!r.periodApplied) Text(stringResource(R.string.logs_period_not_applied), style = small, color = MaterialTheme.colorScheme.error)
        if (r.truncated) Text(stringResource(R.string.logs_truncated_fmt, r.entries.size, r.matched), style = small, color = muted)
        Text(
            stringResource(R.string.logs_source_fmt, r.source) + "  •  " +
                stringResource(R.string.logs_read_at_fmt, FULL_FMT.format(Instant.ofEpochMilli(r.readAtMillis).atZone(zone))),
            style = small, color = MaterialTheme.colorScheme.outline
        )
        if (stale) Text(stringResource(R.string.logs_stale_hint), style = small, color = LocalMgtikExtendedColors.current.warning)
        TextButton(onClick = onRefresh) { Text(stringResource(R.string.logs_action_refresh)) }
    }
}

@Composable
private fun EventRow(e: UmLogEntry, zone: ZoneId, onClick: () -> Unit) {
    val color = categoryColor(e.category)
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(Dimens.RadiusMD),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.padding(Dimens.SpaceMD), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(color, CircleShape))
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(kindRes(e.kind)), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = color)
                    Text(formatTime(e, zone), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
                e.username?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
                if (e.message.isNotBlank()) Text(e.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** الحقول المتاحة فعلاً فقط؛ الحقل الفارغ لا يُعرض. */
@Composable
private fun EventDetails(e: UmLogEntry, zone: ZoneId) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Text(stringResource(R.string.logs_detail_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Field(R.string.logs_detail_user, e.username)
        Field(R.string.logs_detail_kind, stringResource(kindRes(e.kind)))
        Field(R.string.logs_detail_category, stringResource(categoryRes(e.category)))
        Field(R.string.logs_detail_description, e.message.ifBlank { stringResource(R.string.logs_no_message) })
        Field(R.string.logs_detail_time, e.epochSeconds?.let { formatTime(e, zone) })
        Field(R.string.logs_detail_time_raw, e.timeRaw)
        Field(R.string.logs_detail_ip, e.userAddress)
        Field(R.string.logs_detail_session, e.sessionId)
        Field(R.string.logs_detail_calling, e.callingStationId)
        if (e.nas.isNotEmpty()) Field(R.string.logs_detail_nas, e.nas.entries.joinToString("\n") { "${it.key}: ${it.value}" })
        Field(R.string.logs_detail_raw_type, e.typeRaw)
        Field(R.string.logs_detail_topics, e.topics)
    }
}

@Composable
private fun Field(@StringRes label: Int, value: String?) {
    if (value.isNullOrBlank()) return
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
