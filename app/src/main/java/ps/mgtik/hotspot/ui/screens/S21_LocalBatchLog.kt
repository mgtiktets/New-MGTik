package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.theme.Dimens
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.hotspot.BatchLogRecorder
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity
import ps.mgtik.hotspot.data.hotspot.BatchOutcome
import ps.mgtik.hotspot.data.local.dao.BatchRow
import ps.mgtik.hotspot.ui.util.LocalCurrencySymbol
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.viewmodel.BatchLogViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun time(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH).format(Date(ms))

@Composable
private fun outcomeText(row: BatchRow): String = stringResource(
    when (BatchLogRecorder.outcome(row.batch.requested, row.created, row.pending, row.batch.runStatus)) {
        BatchOutcome.SUCCESS -> R.string.blog_success
        BatchOutcome.FAILED -> R.string.blog_failed
        BatchOutcome.INCOMPLETE -> R.string.blog_incomplete
    }
)

/** سجل الدفعات المحلي: ما أُنشئ من هذا الجهاز بقيمه وقت الإنشاء. */
@Composable
internal fun LocalBatchLog(vm: BatchLogViewModel = hiltViewModel()) {
    val query by vm.query.collectAsState()
    val rows by vm.rows.collectAsState()
    val stats by vm.stats.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val selected by vm.selected.collectAsState()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var details by remember { mutableStateOf<BatchRow?>(null) }
    var filtersOpen by remember { mutableStateOf(false) }

    fun copy(ids: Collection<String>) {
        scope.launch {
            clipboard.setText(AnnotatedString("username\tpassword\tstate\n" +
                vm.items(ids).take(2000).joinToString("\n") { "${it.username}\t${it.password}\t${it.exportState}" }))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query.text, onValueChange = { t -> vm.change { it.copy(text = t) } }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) }, placeholder = { Text(stringResource(R.string.common_search)) },
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { filtersOpen = !filtersOpen }) { Icon(Icons.Default.FilterList, stringResource(R.string.hfilt_toggle)) }
        }
        if (filtersOpen) Column(Modifier.heightIn(max = Dimens.Space3XL * 8).verticalScroll(rememberScrollState())) {
            FilterChipsRow(
                stringResource(R.string.blog_source),
                listOf(BatchLogRecorder.SOURCE_HOTSPOT to "Hotspot", BatchLogRecorder.SOURCE_UM to "User Manager"), query.source
            ) { v -> vm.change { it.copy(source = v, kind = "") } }
            FilterChipsRow(
                stringResource(R.string.blog_kind),
                listOf(
                    BatchLogRecorder.KIND_GENERATION to stringResource(R.string.blog_kind_generation),
                    BatchLogRecorder.KIND_CREATE_FORM to stringResource(R.string.blog_kind_form),
                    "RANDOM" to "UM Random", "SEQUENTIAL" to "UM Sequential"
                ), query.kind
            ) { v -> vm.change { it.copy(kind = v) } }
            FilterChipsRow(
                stringResource(R.string.blog_period),
                listOf("1" to stringResource(R.string.blog_today), "7" to stringResource(R.string.blog_7d), "30" to stringResource(R.string.blog_30d)),
                if (query.days == 0) "" else query.days.toString()
            ) { v -> vm.change { it.copy(days = v.toIntOrNull() ?: 0) } }
            FilterChipsRow(stringResource(R.string.hfilt_profile), profiles.map { it to it }, query.profile) { v -> vm.change { it.copy(profile = v) } }
        }
        stats?.let { s ->
            val value = if ((s.priced ?: 0) > 0) "${formatMoney(s.valueMinor ?: 0)} ${LocalCurrencySymbol.current}" else stringResource(R.string.arch_unavailable)
            Text(
                stringResource(R.string.blog_stats_fmt, s.batches, s.requested ?: 0, s.created ?: 0, s.failed ?: 0, value),
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(Dimens.ScreenHorizontalPadding)
            )
        }
        val list = rows
        when {
            list == null -> MgtikSkeletonList(modifier = Modifier.padding(Dimens.ScreenHorizontalPadding))
            list.isEmpty() -> MgtikEmptyStateWithAction(icon = Icons.Default.History, title = stringResource(R.string.history_empty), modifier = Modifier.fillMaxWidth().weight(1f))
            else -> LazyColumn(
                Modifier.weight(1f), contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
            ) {
                items(list, key = { it.batch.batchId }) { r ->
                    val b = r.batch
                    MgtikListItem(
                        title = b.profile,
                        overline = if (b.source == BatchLogRecorder.SOURCE_HOTSPOT) "Hotspot" else "User Manager",
                        supportingLines = listOfNotNull(
                            time(b.createdAt), "${outcomeText(r)} · ${r.created}/${b.requested}", b.comment.takeIf { it.isNotBlank() }
                        ),
                        onClick = { if (selected.isNotEmpty()) vm.toggle(b.batchId) else details = r },
                        onLongClick = { vm.toggle(b.batchId) },
                        selectionMode = selected.isNotEmpty(), selected = b.batchId in selected
                    )
                }
                if (list.size >= query.limit) item { LaunchedEffect(query.limit) { vm.loadMore() } }
            }
        }
        if (selected.isNotEmpty()) BulkBar(
            selectedCount = selected.size, visibleCount = list?.size ?: 0, progress = null,
            onSelectAll = { vm.selected.value = list.orEmpty().map { it.batch.batchId }.toSet() },
            onClear = { vm.selected.value = emptySet() },
            actions = listOf(MgtikAction(stringResource(R.string.arch_copy), Icons.Default.ContentCopy, { copy(selected) }))
        )
    }

    details?.let { r -> BatchDetailsSheet(r, vm, onCopy = { copy(listOf(r.batch.batchId)) }, onDismiss = { details = null }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatchDetailsSheet(r: BatchRow, vm: BatchLogViewModel, onCopy: () -> Unit, onDismiss: () -> Unit) {
    val b = r.batch
    val entries by produceState(emptyList<ps.mgtik.hotspot.data.local.entity.BatchItemEntity>(), b.batchId) { value = vm.items(listOf(b.batchId)) }
    val na = stringResource(R.string.arch_unavailable)
    val info = listOfNotNull(
        stringResource(R.string.blog_source) to b.source,
        stringResource(R.string.blog_kind) to b.kind,
        stringResource(R.string.arch_created_at) to time(b.createdAt),
        stringResource(R.string.hfilt_status) to "${outcomeText(r)} (${b.runStatus})",
        stringResource(R.string.hotspot_field_limit_uptime) to (b.limitUptime ?: na),
        stringResource(R.string.hotspot_field_limit_bytes) to (b.limitBytes?.let { formatLimitBytes(it) } ?: na),
        stringResource(R.string.blog_unit_price) to (b.unitPriceMinor?.let { "${formatMoney(it)} ${LocalCurrencySymbol.current}" } ?: na),
        b.server?.let { stringResource(R.string.hotspot_field_server) to it },
        b.ownerName?.let { stringResource(R.string.blog_owner) to it },
        b.error?.let { stringResource(R.string.blog_error) to it }
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(
            Modifier.fillMaxWidth().navigationBarsPadding(),
            contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)
        ) {
            item { Text(b.profile, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(info) { (k, v) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(k); Text(v, fontWeight = FontWeight.Medium) }
            }
            item { Button(onClick = onCopy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.arch_copy)) } }
            items(entries, key = { it.seq }) { i ->
                Text("${i.username}  ${i.password}  ·  ${stringResource(itemStateRes(i.state))}${i.error?.let { " · $it" }.orEmpty()}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** نص حالة عنصر الدفعة للعرض (المفردات الداخلية PENDING/ROUTER_OK/CLOUD_OK/ROUTER_FAILED). */
private fun itemStateRes(state: String): Int = when (state) {
    BatchItemEntity.CREATED, ps.mgtik.hotspot.domain.generation.VoucherState.CLOUD_OK.name -> R.string.blog_item_created
    BatchItemEntity.FAILED -> R.string.blog_item_failed
    else -> R.string.blog_item_pending
}
