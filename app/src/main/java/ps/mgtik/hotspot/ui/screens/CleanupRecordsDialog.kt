package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.cleanup.HistoryView
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.CleanupViewModelBase

private fun historyTitle(v: HistoryView) = when (v) {
    HistoryView.RUNS -> R.string.umc_hist_runs
    HistoryView.IMPORTANT_LOGS -> R.string.umc_hist_important
    HistoryView.HOTSPOT_LOGS -> R.string.umc_hist_hotspot
    HistoryView.UM_LOGS -> R.string.umc_hist_um
    HistoryView.EVIDENCE -> R.string.umc_hist_evidence
}

/** سجلات التنظيف المحفوظة على الهاتف: عرض فقط، لا تكتب شيئاً على الراوتر. */
@Composable
internal fun CleanupHistoryPage(vm: CleanupViewModelBase) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var view by rememberSaveable { mutableStateOf<HistoryView?>(null) }
    val history by produceState<String?>(null, view) { value = null; value = view?.let { vm.historyText(it) } }
    val names by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { vm.recordNames() } }
    val text by produceState<String?>(null, selected) { value = null; value = withContext(Dispatchers.IO) { selected?.let(vm::recordText) } }
    BackHandler(enabled = selected != null || view != null) { selected = null; view = null }
    StepFrame {
        item(key = "source") { Text(stringResource(R.string.hub_history_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val v = view
        val name = selected
        if (v != null || name != null) {
            item(key = "back") { OutlinedButton(onClick = { selected = null; view = null }) { Text(stringResource(R.string.clw_back)) } }
            item(key = "title") { Text(v?.let { stringResource(historyTitle(it)) } ?: name.orEmpty(), style = MaterialTheme.typography.titleMedium) }
            item(key = "body") {
                val body = if (v != null) history else text
                if (body == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else SelectionContainer { Text(body.ifEmpty { stringResource(R.string.umc_records_empty) }, style = MaterialTheme.typography.bodySmall) }
            }
        } else {
            items(HistoryView.entries.toList(), key = { "v_" + it.name }) { entry ->
                Card(onClick = { view = entry }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(historyTitle(entry)), Modifier.padding(Dimens.SpaceLG)) }
            }
            val files = names
            if (files == null) item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (files.isEmpty()) item(key = "empty") { Text(stringResource(R.string.umc_records_empty)) }
            else items(files.take(100), key = { "f_$it" }) { file -> TextButton(onClick = { selected = file }) { Text(file) } }
        }
    }
}
