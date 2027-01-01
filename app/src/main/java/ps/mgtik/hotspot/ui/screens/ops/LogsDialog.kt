@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens.ops

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.android.DiagnosticExporter
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.data.ExportFormat
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.ExportWindow
import ps.mgtik.hotspot.ui.viewmodel.LogOpState
import ps.mgtik.hotspot.ui.viewmodel.OpsLogViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Confirm { EVENTS, ALL }

/** إدارة السجلات والتصدير: إحصاءات، تنظيف، مسح بتأكيد، وتصدير Diagnostic Package (JSON/TXT) مع مشاركة. */
@Composable
internal fun LogsSheet(onDismiss: () -> Unit, vm: OpsLogViewModel = hiltViewModel()) {
    // الأرقام تُقرأ من جديد عند كل فتح، لا من أول فتح فقط
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refresh() }
    val stats by vm.stats.collectAsState()
    val state by vm.state.collectAsState()
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var window by remember { mutableStateOf(ExportWindow.DAY) }
    var severity by remember { mutableStateOf(OpsSeverity.WARN) }
    var bodies by remember { mutableStateOf(true) }
    val busy = state is LogOpState.Busy
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH) }

    ModalBottomSheet(onDismissRequest = { vm.consumeState(); onDismiss() }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.ops_logs_title), style = MaterialTheme.typography.titleMedium)

            Text(stringResource(R.string.ops_logs_stats_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val s = stats
            if (s == null || s.events == 0 && s.issues == 0) Text(stringResource(R.string.ops_logs_empty), style = MaterialTheme.typography.bodySmall)
            if (s != null) {
                Text(stringResource(R.string.ops_logs_stats_fmt, s.events, s.errorEvents, s.issues, sizeText(s.bytes)), style = MaterialTheme.typography.bodySmall)
                s.oldestMs?.let { Text(stringResource(R.string.ops_logs_oldest_fmt, fmt.format(Date(it))), style = MaterialTheme.typography.bodySmall) }
            }
            val p = vm.policy
            Text(stringResource(R.string.ops_logs_policy_fmt, p.normalMaxAgeMs / DAY, p.criticalMaxAgeMs / DAY, p.maxRows, p.maxBytes / (1024 * 1024)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedButton(onClick = vm::pruneNow, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_logs_prune)) }
            OutlinedButton(onClick = { confirm = Confirm.EVENTS }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_logs_clear_events)) }
            OutlinedButton(onClick = { confirm = Confirm.ALL }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_logs_clear_all), color = MaterialTheme.colorScheme.error) }

            Text(stringResource(R.string.ops_logs_export_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Dimens.SpaceSM))
            Text(stringResource(R.string.ops_logs_export_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ExportWindow.entries.forEach { w -> FilterChip(selected = window == w, onClick = { window = w }, label = { Text(stringResource(windowText(w))) }) }
                listOf(OpsSeverity.DEBUG, OpsSeverity.WARN, OpsSeverity.ERROR).forEach { v -> FilterChip(selected = severity == v, onClick = { severity = v }, label = { Text(stringResource(sevText(v))) }) }
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = bodies, onCheckedChange = { bodies = it })
                Text(stringResource(R.string.ops_logs_with_bodies), style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.export(ExportFormat.JSON, window, severity, bodies) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ops_logs_export_json)) }
                Button(onClick = { vm.export(ExportFormat.TXT, window, severity, bodies) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ops_logs_export_txt)) }
            }

            when (val st = state) {
                LogOpState.Idle -> Unit
                LogOpState.Busy -> Text(stringResource(R.string.ops_logs_busy), style = MaterialTheme.typography.bodySmall)
                LogOpState.Failed -> Text(stringResource(R.string.ops_logs_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                is LogOpState.Pruned -> Text(stringResource(R.string.ops_logs_pruned_fmt, st.deleted), style = MaterialTheme.typography.bodySmall)
                is LogOpState.Cleared -> Text(stringResource(R.string.ops_logs_cleared), style = MaterialTheme.typography.bodySmall)
                is LogOpState.Exported -> {
                    Text(
                        if (st.omitted > 0) stringResource(R.string.ops_logs_exported_omitted_fmt, st.events, st.omitted) else stringResource(R.string.ops_logs_exported_fmt, st.events),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = { runCatching { ctx.startActivity(DiagnosticExporter.shareIntent(ctx, st.file, st.format)) } }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ops_logs_share)) }
                }
            }
            TextButton(onClick = { vm.consumeState(); onDismiss() }) { Text(stringResource(R.string.ops_logs_close)) }
        }
    }

    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.ops_logs_confirm_title)) },
            text = { Text(stringResource(if (c == Confirm.ALL) R.string.ops_logs_confirm_all else R.string.ops_logs_confirm_events)) },
            confirmButton = { TextButton(onClick = { if (c == Confirm.ALL) vm.clearAll() else vm.clearEvents(); confirm = null }) { Text(stringResource(R.string.ops_logs_confirm_yes), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.ops_logs_cancel)) } }
        )
    }
}

private const val DAY = 24L * 3600 * 1000

private fun sizeText(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.ENGLISH, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024 -> String.format(Locale.ENGLISH, "%d KB", bytes / 1024)
    else -> "$bytes B"
}

@StringRes private fun windowText(w: ExportWindow) = when (w) { ExportWindow.HOUR -> R.string.ops_mon_window_1h; ExportWindow.DAY -> R.string.ops_diag_window_24h; ExportWindow.WEEK -> R.string.ops_diag_window_7d }
@StringRes private fun sevText(v: OpsSeverity) = when (v) { OpsSeverity.DEBUG -> R.string.ops_logs_sev_all; OpsSeverity.WARN -> R.string.ops_logs_sev_warn; else -> R.string.ops_logs_sev_error }
