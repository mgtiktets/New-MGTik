package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.local.entity.BulkItemEntity
import ps.mgtik.hotspot.data.support.ReplyTemplate
import ps.mgtik.hotspot.domain.support.BulkPlanner
import ps.mgtik.hotspot.domain.support.TemplateEngine
import ps.mgtik.hotspot.domain.support.VariantKind
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.BulkStep
import ps.mgtik.hotspot.ui.viewmodel.BulkUiState

/** ورقة الرد الجماعي: اختيار قالب ← معاينة لكل مستلم مع الاستبعادات ← تأكيد ← نتائج مستقلة وإعادة محاولة الفاشل فقط. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BulkSheet(
    state: BulkUiState,
    onClose: () -> Unit,
    onQuery: (String) -> Unit,
    onPick: (ReplyTemplate) -> Unit,
    onBack: () -> Unit,
    onFallback: (String) -> Unit,
    onVariant: (String) -> Unit,
    onConfirm: () -> Unit,
    onRetry: () -> Unit
) {
    if (state.step == BulkStep.CLOSED) return
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            when (state.step) {
                BulkStep.PICK -> PickStep(state, onQuery, onPick)
                BulkStep.PREVIEW -> PreviewStep(state, onBack, onFallback, onVariant, onConfirm)
                BulkStep.RUNNING -> RunningStep(state)
                BulkStep.DONE -> DoneStep(state, onRetry, onClose)
                BulkStep.CLOSED -> Unit
            }
        }
    }
}

@Composable
private fun PickStep(state: BulkUiState, onQuery: (String) -> Unit, onPick: (ReplyTemplate) -> Unit) {
    Text(stringResource(R.string.crm_bulk_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.crm_bulk_recipients_fmt, state.labels.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(value = state.query, onValueChange = onQuery, singleLine = true, placeholder = { Text(stringResource(R.string.crm_templates_search)) }, modifier = Modifier.fillMaxWidth())
    val list = state.pickable
    if (list.isEmpty()) Text(stringResource(R.string.crm_templates_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(Modifier.heightIn(max = 420.dp)) {
        items(list, key = { it.id }) { t ->
            Column(Modifier.fillMaxWidth().clickable { onPick(t) }.padding(vertical = 8.dp)) {
                Text(t.title, fontWeight = FontWeight.SemiBold)
                Text(t.body().replace('\n', ' ').take(90), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider()
        }
    }
    Text(stringResource(R.string.crm_bulk_sensitive_hidden), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PreviewStep(state: BulkUiState, onBack: () -> Unit, onFallback: (String) -> Unit, onVariant: (String) -> Unit, onConfirm: () -> Unit) {
    val tpl = state.chosen ?: return
    Text(tpl.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (tpl.variants.size > 1) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            VariantKind.ALL.filter { it in tpl.variants }.forEach { k -> FilterChip(selected = state.variantKind == k, onClick = { onVariant(k) }, label = { Text(VariantKind.label(k)) }) }
        }
    }
    if ("customer_name" in TemplateEngine.variablesOf(tpl.body(state.variantKind))) {
        OutlinedTextField(
            value = state.fallbackName, onValueChange = onFallback, singleLine = true,
            label = { Text(stringResource(R.string.crm_bulk_fallback_name)) }, modifier = Modifier.fillMaxWidth()
        )
    }
    when (val plan = state.plan) {
        null -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        is BulkPlanner.Plan.Blocked -> Text(stringResource(R.string.crm_bulk_blocked), color = MaterialTheme.colorScheme.error)
        is BulkPlanner.Plan.Ready -> {
            val skips = plan.skips
            Text(stringResource(R.string.crm_bulk_will_send_fmt, plan.sends.size), fontWeight = FontWeight.SemiBold)
            if (skips.isNotEmpty()) {
                Text(stringResource(R.string.crm_bulk_skipped_fmt, skips.size), color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold)
                skips.take(8).forEach { s ->
                    Text("• " + (state.labels[s.ticketId] ?: s.ticketId) + " — " + skipReason(s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (skips.size > 8) Text(stringResource(R.string.crm_bulk_more_fmt, skips.size - 8), style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                items(plan.sends, key = { it.ticketId }) { e ->
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Dimens.SpaceSM)) {
                            Text(state.labels[e.ticketId] ?: e.ticketId, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(e.text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Text(stringResource(R.string.crm_bulk_confirm_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onConfirm, enabled = plan.sends.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.crm_bulk_send_fmt, plan.sends.size))
            }
        }
    }
    TextButton(onClick = onBack) { Text(stringResource(R.string.crm_back_to_list)) }
}

@Composable
private fun skipReason(s: BulkPlanner.Entry.Skip): String = when (s.reason) {
    BulkPlanner.Reason.NOT_REPLIABLE -> stringResource(R.string.crm_reason_closed)
    BulkPlanner.Reason.MISSING_VARIABLES -> stringResource(R.string.crm_reason_missing_fmt, s.detail.orEmpty())
    BulkPlanner.Reason.DUPLICATE -> stringResource(R.string.crm_reason_duplicate)
}

@Composable
private fun RunningStep(state: BulkUiState) {
    val p = state.progress
    Text(stringResource(R.string.crm_bulk_running), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (p != null && p.total > 0) {
        LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
        Text("${p.done} / ${p.total}")
    } else LinearProgressIndicator(Modifier.fillMaxWidth())
    Text(stringResource(R.string.crm_bulk_dont_close), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DoneStep(state: BulkUiState, onRetry: () -> Unit, onClose: () -> Unit) {
    val sum = state.summary
    Text(stringResource(R.string.crm_bulk_done), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (sum != null) Text(stringResource(R.string.crm_bulk_result_fmt, sum.sent, sum.failed, sum.skipped), fontWeight = FontWeight.SemiBold)
    val total = state.results.count { it.state == BulkItemEntity.SENT }
    val failed = state.results.count { it.state == BulkItemEntity.FAILED }
    Text(stringResource(R.string.crm_bulk_totals_fmt, total, failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(Modifier.heightIn(max = 320.dp)) {
        items(state.results, key = { it.ticketId }) { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                val (label, color) = when (r.state) {
                    BulkItemEntity.SENT -> stringResource(R.string.crm_state_sent) to MaterialTheme.colorScheme.primary
                    BulkItemEntity.FAILED -> stringResource(R.string.crm_state_failed) to MaterialTheme.colorScheme.error
                    BulkItemEntity.SKIPPED -> stringResource(R.string.crm_state_skipped) to MaterialTheme.colorScheme.tertiary
                    else -> stringResource(R.string.crm_state_pending) to MaterialTheme.colorScheme.onSurfaceVariant
                }
                SupportChip(label, color)
                Text((state.labels[r.ticketId] ?: r.ticketId) + (r.error?.let { " — $it" } ?: ""), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (failed > 0) Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.crm_bulk_retry_fmt, failed)) }
    TextButton(onClick = onClose) { Text(stringResource(R.string.crm_close)) }
}
