package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.support.BulkStatusPlanner
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.BulkUiState
import ps.mgtik.hotspot.ui.viewmodel.StatusBulk
import ps.mgtik.hotspot.ui.viewmodel.StatusOutcome

/** ورقة تغيير الحالة الجماعي: اختيار الوجهة (الممكنة فقط) ← معاينة بالاستبعادات وأسبابها ← تأكيد ← نتيجة مستقلة لكل تذكرة. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BulkStatusSheet(
    state: BulkUiState,
    onClose: () -> Unit,
    onChoose: (ps.mgtik.hotspot.domain.model.TicketStatus) -> Unit,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
    onRetry: () -> Unit
) {
    val st = state.status ?: return
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            when {
                st.running -> StatusRunning(st)
                st.finished -> StatusDone(state, st, onRetry, onClose)
                st.plan == null -> StatusPick(st, onChoose)
                else -> StatusPreview(state, st, onBack, onConfirm)
            }
        }
    }
}

@Composable
private fun StatusPick(st: StatusBulk, onChoose: (ps.mgtik.hotspot.domain.model.TicketStatus) -> Unit) {
    Text(stringResource(R.string.crm_bulk_status_pick), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    val targets = BulkStatusPlanner.targets(st.tickets)
    if (targets.isEmpty()) Text(stringResource(R.string.crm_bulk_status_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
    targets.forEach { to ->
        val ok = st.tickets.count { it.status != to && ps.mgtik.hotspot.domain.support.TicketLifecycle.canTransition(it.status, to) }
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth().clickable { onChoose(to) }) {
            Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(ticketStatusRes(to)), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.crm_bulk_status_count_fmt, ok, st.tickets.size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun skipText(r: BulkStatusPlanner.Reason?): String = when (r) {
    BulkStatusPlanner.Reason.SAME_STATUS -> stringResource(R.string.crm_reason_same_status)
    BulkStatusPlanner.Reason.ILLEGAL_TRANSITION -> stringResource(R.string.crm_reason_illegal_transition)
    BulkStatusPlanner.Reason.DUPLICATE -> stringResource(R.string.crm_reason_duplicate)
    null -> ""
}

@Composable
private fun StatusPreview(state: BulkUiState, st: StatusBulk, onBack: () -> Unit, onConfirm: () -> Unit) {
    val plan = st.plan ?: return
    Text(stringResource(R.string.crm_bulk_status_preview_fmt, plan.apply.size, st.tickets.size, stringResource(ticketStatusRes(plan.to))), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (plan.apply.any { BulkStatusPlanner.notifiesCustomer(it.status, plan.to) }) {
        Text(stringResource(R.string.crm_bulk_status_notify), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
    }
    LazyColumn(Modifier.heightIn(max = 320.dp)) {
        items(plan.skips, key = { it.ticketId }) { sk ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                SupportChip(stringResource(R.string.crm_state_skipped), MaterialTheme.colorScheme.tertiary)
                Text((state.labels[sk.ticketId] ?: sk.ticketId) + " — " + skipText(sk.reason), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Button(onClick = onConfirm, enabled = plan.apply.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.crm_bulk_status_confirm_fmt, plan.apply.size)) }
    TextButton(onClick = onBack) { Text(stringResource(R.string.crm_back_to_list)) }
}

@Composable
private fun StatusRunning(st: StatusBulk) {
    val total = st.plan?.apply?.size ?: 0
    Text(stringResource(R.string.crm_bulk_status_running), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (total > 0) {
        LinearProgressIndicator(progress = { st.progressDone.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        Text("${st.progressDone} / $total")
    } else LinearProgressIndicator(Modifier.fillMaxWidth())
    Text(stringResource(R.string.crm_bulk_dont_close), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StatusDone(state: BulkUiState, st: StatusBulk, onRetry: () -> Unit, onClose: () -> Unit) {
    val ok = st.results.count { it.outcome == StatusOutcome.DONE }
    val failed = st.results.count { it.outcome == StatusOutcome.FAILED }
    val skipped = st.results.count { it.outcome == StatusOutcome.SKIPPED }
    Text(stringResource(R.string.crm_bulk_status_done), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.crm_bulk_status_result_fmt, ok, failed, skipped), fontWeight = FontWeight.SemiBold)
    LazyColumn(Modifier.heightIn(max = 320.dp)) {
        items(st.results, key = { it.ticketId }) { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                val (label, color) = when (r.outcome) {
                    StatusOutcome.DONE -> stringResource(R.string.crm_state_done) to MaterialTheme.colorScheme.primary
                    StatusOutcome.FAILED -> stringResource(R.string.crm_state_failed) to MaterialTheme.colorScheme.error
                    StatusOutcome.SKIPPED -> stringResource(R.string.crm_state_skipped) to MaterialTheme.colorScheme.tertiary
                }
                SupportChip(label, color)
                Text((state.labels[r.ticketId] ?: r.ticketId) + (r.reason?.let { " — " + skipText(it) } ?: ""), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (failed > 0) Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.crm_bulk_retry_fmt, failed)) }
    TextButton(onClick = onClose) { Text(stringResource(R.string.crm_close)) }
}
