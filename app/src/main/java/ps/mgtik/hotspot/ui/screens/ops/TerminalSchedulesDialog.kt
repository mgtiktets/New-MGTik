package ps.mgtik.hotspot.ui.screens.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.terminal.ResultView
import ps.mgtik.hotspot.ops.terminal.ScheduleItem
import ps.mgtik.hotspot.ui.theme.Dimens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** إدارة أوامر الطرفية المجدولة (تفعيل/حذف/آخر نتيجة): جزء من وحدة الطرفية المالكة، لا من مركز المهام. */
@Composable
internal fun TerminalSchedulesDialog(
    schedules: List<ScheduleItem>, onToggle: (Long, Boolean) -> Unit, onDelete: (Long) -> Unit, onDismiss: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.ENGLISH) }
    var viewing by remember { mutableStateOf<ResultView?>(null) }
    var deleting by remember { mutableStateOf<ScheduleItem?>(null) }
    deleting?.let { sc ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.ops_sched_delete)) },
            text = { Text(sc.title) },
            confirmButton = { TextButton(onClick = { deleting = null; onDelete(sc.id) }) { Text(stringResource(R.string.ops_sched_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.ops_term_confirm_cancel)) } }
        )
    }
    viewing?.let { v -> ResultViewerDialog(v, onDismiss = { viewing = null }, onOpenMonitor = null, onOpenRouterLogs = null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.tasks_close)) } },
        title = { Text(stringResource(R.string.ops_sched_header)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                if (schedules.isEmpty()) item { Text(stringResource(R.string.ops_sched_empty), style = MaterialTheme.typography.bodySmall) }
                items(schedules, key = { it.id }) { sc -> ScheduleCard(sc, fmt, onToggle, { _ -> deleting = sc }) { viewing = ResultView.of(sc) } }
            }
        }
    )
}

@Composable
private fun ScheduleCard(s: ScheduleItem, fmt: SimpleDateFormat, onToggle: (Long, Boolean) -> Unit, onDelete: (Long) -> Unit, onOpenResult: () -> Unit) {
    val statusColor = when (s.lastStatus) {
        null -> MaterialTheme.colorScheme.onSurfaceVariant
        "SUCCESS" -> MaterialTheme.colorScheme.primary
        "UNREACHABLE" -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.error
    }
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(intervalLabelRes(s.intervalMin)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = s.enabled, onCheckedChange = { onToggle(s.id, it) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.lastStatus?.let { stringResource(scheduleStatusRes(it)) } ?: stringResource(R.string.ops_sched_never), color = statusColor, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                s.lastRunAtMs?.let { Text(stringResource(R.string.ops_sched_last_fmt, fmt.format(Date(it))), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            s.lastMessage?.takeIf { it.isNotBlank() }?.let { Text(it, color = statusColor, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            s.disabledReason?.let { Text(stringResource(R.string.ops_sched_disabled_fmt, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!s.lastOutput.isNullOrEmpty() || s.lastMessage != null) TextButton(onClick = onOpenResult) { Text(stringResource(R.string.ops_sched_last_result)) }
                TextButton(onClick = { onDelete(s.id) }) { Text(stringResource(R.string.ops_sched_delete), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
