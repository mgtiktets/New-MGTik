package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.backuppolicy.PolicyRun
import ps.mgtik.hotspot.domain.dbbackup.OpResult
import ps.mgtik.hotspot.domain.routerbackup.RbResult
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.DbBackupViewModel
import ps.mgtik.hotspot.ui.viewmodel.RouterBackupViewModel

private class ActivityEntry(val at: Long, val title: Int, val result: Int, val failed: Boolean, val detail: String)

/** سجل موحّد لعمليات مايكروتك من المصادر الثلاثة القائمة (السياسات، قاعدة UM، ملفات الراوتر)؛ محلي ويعمل دون اتصال. */
@Composable
internal fun BackupActivityContent(
    runs: List<PolicyRun>,
    umViewModel: DbBackupViewModel = hiltViewModel(),
    routerViewModel: RouterBackupViewModel = hiltViewModel(key = "router_backup")
) {
    val um by umViewModel.ui.collectAsState()
    val rb by routerViewModel.ui.collectAsState()
    val entries = um.operations.map { o ->
        ActivityEntry(o.startedAtMillis, opTypeRes(o.type), resultRes(o.result), o.result == OpResult.FAILED,
            listOfNotNull(o.backupName, o.error).joinToString(" · "))
    } + rb.operations.map { o ->
        ActivityEntry(o.startedAtMillis, rbOpRes(o.op), if (o.result == RbResult.SUCCESS) R.string.umdb_res_success else R.string.umdb_status_failed,
            o.result == RbResult.FAILED, listOfNotNull(o.fileName, o.error).joinToString(" · "))
    }
    val sorted = entries.sortedByDescending { it.at }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
    ) {
        if (sorted.isEmpty() && runs.isEmpty()) item { Text(stringResource(R.string.center_log_empty)) }
        if (runs.isNotEmpty()) {
            item { Text(stringResource(R.string.center_log_scheduled), style = MaterialTheme.typography.titleSmall) }
            items(runs.sortedByDescending { it.startedAtMillis }) { RunRow(it) }
        }
        if (sorted.isNotEmpty()) item { Text(stringResource(R.string.center_log_operations), style = MaterialTheme.typography.titleSmall) }
        items(sorted) { e ->
            Card(Modifier.fillMaxWidth()) {
                androidx.compose.foundation.layout.Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Text(stringResource(e.title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(e.result) + " · " + bkcFormatDate(e.at), style = MaterialTheme.typography.bodySmall,
                        color = if (e.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (e.detail.isNotBlank()) Text(e.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
