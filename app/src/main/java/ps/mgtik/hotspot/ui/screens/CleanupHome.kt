package ps.mgtik.hotspot.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.PresetId
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.viewmodel.CleanupScanState

/**
 * وظائف مركز التنظيف: لكل بطاقة شاشة مستقلة. [target] غير null = شاشة تنظيف (معالج مقيد بنوع واحد وله ViewModel خاص)،
 * وإلا فهي شاشة أداة أو شرح. [preset] يقيّد الشاشة بقالب واحد (الجلسات المكررة).
 */
internal enum class CleanupPage(
    @StringRes val title: Int,
    @StringRes val description: Int,
    val icon: ImageVector,
    val target: CleanupTarget? = null,
    val preset: PresetId? = null,
    /** مصدر البيانات. */
    @StringRes val source: Int? = null,
    /** الجهة المتأثرة وما لا يتأثر. لصفحات الشرح: سبب عدم توفر الحذف. */
    @StringRes val impact: Int? = null
) {
    UM_USERS(R.string.hub_um_users, R.string.hub_um_users_desc, Icons.Default.Person, CleanupTarget.USERS,
        source = R.string.hub_src_um_users, impact = R.string.hub_impact_um_users),
    UM_SESSIONS(R.string.hub_um_sessions, R.string.hub_um_sessions_desc, Icons.Default.History, CleanupTarget.SESSIONS,
        source = R.string.hub_src_um_sessions, impact = R.string.hub_impact_um_sessions),
    DUPLICATES(R.string.hub_dup, R.string.hub_dup_desc, Icons.Default.ContentCopy, CleanupTarget.SESSIONS, PresetId.SESSIONS_DUPLICATE,
        source = R.string.hub_src_um_sessions, impact = R.string.hub_impact_dup),
    HOTSPOT_USERS(R.string.hub_hs_users, R.string.hub_hs_users_desc, Icons.Default.Group, CleanupTarget.HOTSPOT_USERS,
        source = R.string.hub_src_hs_users, impact = R.string.hub_impact_hs_users),
    ROUTER_LOGS(R.string.hub_router_logs, R.string.hub_router_logs_desc, Icons.Default.Description, CleanupTarget.ROUTER_LOGS,
        source = R.string.hub_src_router_logs, impact = R.string.hub_impact_router_logs),
    FILES(R.string.hub_files, R.string.hub_files_desc, Icons.Default.Folder),
    SCHEDULES(R.string.hub_schedules, R.string.hub_schedules_desc, Icons.Default.Schedule),
    HISTORY(R.string.hub_history, R.string.hub_history_desc, Icons.Default.History),
    HOTSPOT_SESSIONS(R.string.clh_hs_sessions, R.string.hub_info_desc, Icons.Default.Timeline, impact = R.string.clh_hs_sessions_info),
    UM_LOGS(R.string.clh_um_logs, R.string.hub_info_desc, Icons.Default.Info, impact = R.string.clh_um_logs_info),
    HOTSPOT_LOGS(R.string.clh_hs_logs, R.string.hub_info_desc, Icons.Default.Info, impact = R.string.clh_hs_logs_info)
}

private val UM_PAGES = listOf(CleanupPage.UM_USERS, CleanupPage.UM_SESSIONS, CleanupPage.DUPLICATES)
private val ROUTER_PAGES = listOf(CleanupPage.HOTSPOT_USERS, CleanupPage.ROUTER_LOGS, CleanupPage.FILES)
private val TOOL_PAGES = listOf(CleanupPage.SCHEDULES, CleanupPage.HISTORY)
private val INFO_PAGES = listOf(CleanupPage.HOTSPOT_SESSIONS, CleanupPage.UM_LOGS, CleanupPage.HOTSPOT_LOGS)

@Composable
private fun accentOf(p: CleanupPage): Color = when (p) {
    CleanupPage.UM_USERS, CleanupPage.HOTSPOT_USERS -> LocalMgtikExtendedColors.current.info
    CleanupPage.UM_SESSIONS -> LocalMgtikExtendedColors.current.success
    CleanupPage.DUPLICATES, CleanupPage.SCHEDULES -> MaterialTheme.colorScheme.tertiary
    CleanupPage.ROUTER_LOGS, CleanupPage.FILES -> LocalMgtikExtendedColors.current.warning
    CleanupPage.HISTORY -> MaterialTheme.colorScheme.primary
    CleanupPage.HOTSPOT_SESSIONS, CleanupPage.UM_LOGS, CleanupPage.HOTSPOT_LOGS -> MaterialTheme.colorScheme.outline
}

/**
 * لوحة البطاقات. العدّادات من الفحص (قراءة فقط) لكل وظيفة؛ لا يظهر رقم لما لم يُقرأ.
 * بطاقة المكررة تأخذ عدّادها من قراءة الجلسات نفسها فلا تُقرأ مرتين.
 */
@Composable
internal fun CleanupHome(
    scans: Map<CleanupPage, CleanupScanState>,
    scanEnabled: Boolean,
    onScanAll: () -> Unit,
    onOpen: (CleanupPage) -> Unit,
    modifier: Modifier = Modifier
) {
    val scanning = scans.values.any { it.loading }
    HubGrid(modifier.fillMaxSize()) {
        hubFullRow("intro") {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Text(stringResource(R.string.hub_cleanup_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Button(onClick = onScanAll, enabled = scanEnabled && !scanning, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (scanning) R.string.clw_suggest_scanning else R.string.hub_scan_all))
                    }
                }
            }
        }
        listOf(
            "um" to (R.string.hub_group_um to UM_PAGES),
            "router" to (R.string.hub_group_router to ROUTER_PAGES),
            "tools" to (R.string.hub_group_tools to TOOL_PAGES),
            "info" to (R.string.hub_group_info to INFO_PAGES)
        ).forEach { (key, group) ->
            hubSection("h_$key", group.first)
            items(group.second, key = { it.name }) { page ->
                val scan = scans[page]
                val result = scan?.result
                val count = when {
                    page.preset != null -> result?.presetCounts?.get(page.preset)
                    page.target != null -> result?.totals?.get(page.target)
                    else -> null
                }
                HubCard(
                    icon = page.icon,
                    title = stringResource(page.title),
                    description = stringResource(page.description),
                    accent = accentOf(page),
                    onClick = { onOpen(page) },
                    metric = count?.toString(),
                    status = when {
                        scan == null -> null
                        scan.loading -> stringResource(R.string.clw_suggest_scanning)
                        scan.errorRes != null -> stringResource(R.string.hub_unavailable)
                        count == null -> stringResource(R.string.hub_not_read)
                        page.preset != null -> stringResource(R.string.hub_metric_dup)
                        else -> stringResource(R.string.hub_metric_records)
                    },
                    statusIsError = scan?.errorRes != null
                )
            }
        }
    }
}
