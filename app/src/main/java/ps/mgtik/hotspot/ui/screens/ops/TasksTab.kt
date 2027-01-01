package ps.mgtik.hotspot.ui.screens.ops

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.core.JobHealth
import ps.mgtik.hotspot.ops.core.OpsJob
import ps.mgtik.hotspot.ops.tasks.Cadence
import ps.mgtik.hotspot.ops.tasks.NextRun
import ps.mgtik.hotspot.ops.tasks.RouterTasksState
import ps.mgtik.hotspot.ops.tasks.TaskGroup
import ps.mgtik.hotspot.ops.tasks.TaskLink
import ps.mgtik.hotspot.ops.tasks.TaskOutcome
import ps.mgtik.hotspot.ops.tasks.TaskOwner
import ps.mgtik.hotspot.ops.tasks.TaskRun
import ps.mgtik.hotspot.ops.tasks.TaskState
import ps.mgtik.hotspot.ops.tasks.TasksViewModel
import ps.mgtik.hotspot.ops.tasks.UnifiedTask
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.OpsBackupOverlapViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * مركز المهام: لوحة تجميع ومتابعة **للقراءة فقط** لمهام التطبيق والوحدات ومجدول الراوتر. الإنشاء والتعديل في الوحدة المالكة
 * (زر «فتح الإعدادات»)، ولا يُعدَّل هنا شيء على الراوتر.
 */
@Composable
internal fun TasksTab(
    onOpen: (TaskLink) -> Unit,
    onOpenLog: (OpsJob) -> Unit,
    vm: TasksViewModel = hiltViewModel(),
    overlapVm: OpsBackupOverlapViewModel = hiltViewModel()
) {
    val ui by vm.state.collectAsState()
    val policies by overlapVm.policies.collectAsState()
    val backupOverlap = remember(policies) { overlapVm.overlaps(policies) }
    // 0 = الكل، ثم ترتيب TaskGroup
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.ENGLISH) }
    LaunchedEffect(Unit) { vm.refresh() }

    val visible = if (filter == 0) ui.tasks else ui.tasks.filter { it.owner.group == TaskGroup.entries[filter - 1] }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
    ) {
        item(key = "summary") {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(
                    stringResource(R.string.tasks_summary_fmt, ui.tasks.count { it.enabled }, ui.tasks.count { !it.enabled }, ui.tasks.count { it.needsAttention }),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    items(TaskGroup.entries.size + 1) { i ->
                        val count = if (i == 0) ui.tasks.size else ui.tasks.count { it.owner.group == TaskGroup.entries[i - 1] }
                        val label = stringResource(if (i == 0) R.string.tasks_filter_all else groupRes(TaskGroup.entries[i - 1]))
                        FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text("$label ($count)") })
                    }
                }
            }
        }
        item(key = "router-status") { RouterReadStatus(ui.router, fmt, vm::refresh) }
        if (!ui.loaded) item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (ui.failedSources.isNotEmpty()) item(key = "failed") {
            val names = ui.failedSources.map { stringResource(ownerRes(it)) }.joinToString("، ")
            Text(stringResource(R.string.tasks_sources_failed_fmt, names), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (backupOverlap) item(key = "backup-overlap") {
            Card(onClick = { onOpen(TaskLink.UmBackupTool) }, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(stringResource(R.string.ops_jobs_backup_overlap), Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (ui.loaded && visible.isEmpty()) item(key = "empty") {
            Text(stringResource(R.string.tasks_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(visible, key = { it.key }) { t -> TaskCard(t, fmt, ui.router, onOpen, onOpenLog) }
    }
}

@Composable
private fun RouterReadStatus(r: RouterTasksState, fmt: SimpleDateFormat, onRefresh: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        val at = r.fetchedAtMs?.let { fmt.format(Date(it)) }
        val text = when {
            !r.configured -> stringResource(R.string.tasks_router_not_configured)
            r.loading -> stringResource(R.string.tasks_router_loading)
            r.live -> stringResource(R.string.tasks_router_live_fmt, at.orEmpty())
            at != null -> stringResource(R.string.tasks_router_cached_fmt, at)
            else -> stringResource(R.string.tasks_router_unread)
        }
        val error = r.error?.message?.takeIf { it.isNotBlank() }
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.labelMedium, color = if (r.configured && !r.live && !r.loading) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (error != null) Text(stringResource(R.string.tasks_router_error_fmt, error), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 2)
        }
        TextButton(onClick = onRefresh, enabled = !r.loading) { Text(stringResource(R.string.tasks_refresh)) }
    }
}

@Composable
private fun TaskCard(t: UnifiedTask, fmt: SimpleDateFormat, router: RouterTasksState, onOpen: (TaskLink) -> Unit, onOpenLog: (OpsJob) -> Unit) {
    var expanded by rememberSaveable(t.key) { mutableStateOf(false) }
    val stateColor = stateColor(t.state)
    Card(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    t.title?.takeIf { it.isNotBlank() } ?: stringResource(ownerRes(t.owner)), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Text(stringResource(stateRes(t.state)), style = MaterialTheme.typography.labelMedium, color = stateColor, fontWeight = FontWeight.SemiBold)
            }
            Text(
                stringResource(R.string.tasks_source_fmt, stringResource(ownerRes(t.owner))) + " · " +
                    stringResource(if (t.enabled) R.string.tasks_enabled else R.string.tasks_disabled),
                style = MaterialTheme.typography.labelMedium, color = if (t.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(aboutText(t), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (expanded) 6 else 1, overflow = TextOverflow.Ellipsis)
            t.cadence?.let { Text(cadenceText(it), style = MaterialTheme.typography.labelMedium) }
            Text(stringResource(R.string.tasks_next_fmt, nextText(t.nextRun, fmt)), style = MaterialTheme.typography.labelMedium)
            Text(lastText(t, fmt), style = MaterialTheme.typography.labelMedium, color = t.lastRun?.let { outcomeColor(it.outcome) } ?: MaterialTheme.colorScheme.onSurfaceVariant)
            t.lastRun?.message?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = if (expanded) 6 else 1, overflow = TextOverflow.Ellipsis) }
            t.disabledReason?.let { Text(stringResource(R.string.ops_sched_disabled_fmt, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            t.workerWarning?.let { Text(stringResource(workerRes(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }

            if (expanded) TaskDetails(t, fmt, router)

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { expanded = !expanded }) { Text(stringResource(if (expanded) R.string.tasks_less else R.string.tasks_more)) }
                TextButton(onClick = { onOpen(t.link) }) {
                    Text(stringResource(if (t.link is TaskLink.RouterTerminal) R.string.tasks_open_terminal else R.string.ops_jobs_open_owner))
                }
                jobOf(t.owner)?.let { job -> TextButton(onClick = { onOpenLog(job) }) { Text(stringResource(R.string.ops_jobs_open_log)) } }
            }
        }
    }
}

@Composable
private fun TaskDetails(t: UnifiedTask, fmt: SimpleDateFormat, router: RouterTasksState) {
    t.router?.let { info ->
        info.runCount?.let { Text(stringResource(R.string.tasks_run_count_fmt, it), style = MaterialTheme.typography.labelMedium) }
        info.scriptName?.let { name ->
            Text(
                stringResource(R.string.tasks_script_last_fmt, name, info.scriptLastStarted ?: stringResource(R.string.tasks_unavailable)),
                style = MaterialTheme.typography.labelMedium
            )
        }
        Text(stringResource(R.string.tasks_router_no_result), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!router.live) Text(stringResource(R.string.tasks_router_stale_item), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
    }
    t.action?.let { action ->
        Text(stringResource(R.string.tasks_action), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Text(action, style = MaterialTheme.typography.bodySmall, fontFamily = MgtikMono, maxLines = 12, overflow = TextOverflow.Ellipsis)
    }
    if (t.router == null) {
        Text(stringResource(R.string.tasks_history), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        if (t.history.isEmpty()) Text(stringResource(R.string.tasks_history_none), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        t.history.forEach { run -> HistoryLine(run, fmt) }
    }
}

@Composable
private fun HistoryLine(run: TaskRun, fmt: SimpleDateFormat) {
    val manual = if (run.manual) " · " + stringResource(R.string.tasks_manual) else ""
    val message = if (run.message.isNotBlank()) " — " + run.message else ""
    Text(
        fmt.format(Date(run.atMs)) + " · " + stringResource(outcomeRes(run.outcome)) + manual + message,
        style = MaterialTheme.typography.labelSmall, color = outcomeColor(run.outcome), maxLines = 2, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun aboutText(t: UnifiedTask): String {
    val about = stringResource(
        when (t.owner) {
            TaskOwner.OFFLINE_SYNC -> R.string.ops_job_about_offline_sync
            TaskOwner.USAGE_COLLECT -> R.string.ops_job_about_usage
            TaskOwner.BACKUP_POLICY -> R.string.ops_job_about_backup_policy
            TaskOwner.UM_AUTO_BACKUP -> R.string.ops_job_about_db_backup
            TaskOwner.LOCAL_DB_BACKUP -> R.string.ops_job_about_local_db
            TaskOwner.CLEANUP_UM, TaskOwner.CLEANUP_ROUTER -> R.string.ops_job_about_cleanup
            TaskOwner.TERMINAL -> R.string.ops_job_about_terminal
            TaskOwner.NETWORK_MONITOR -> R.string.tasks_about_network_monitor
            TaskOwner.ROUTER_SCRIPT -> R.string.tasks_about_router_script
            TaskOwner.ROUTER_EXTERNAL -> R.string.tasks_about_router_external
        }
    )
    return t.detail?.let { "$it — $about" } ?: about
}

@Composable
private fun cadenceText(c: Cadence): String = when (c) {
    is Cadence.Daily -> stringResource(R.string.tasks_daily_fmt, hm(c.hour, c.minute))
    is Cadence.Weekly -> {
        val names = c.days.sorted().map { stringResource(dayRes(it)) }.joinToString("، ")
        stringResource(R.string.tasks_weekly_fmt, names, hm(c.hour, c.minute))
    }
    is Cadence.Monthly -> stringResource(R.string.tasks_monthly_fmt, c.day, hm(c.hour, c.minute))
    is Cadence.EveryMinutes -> when {
        c.minutes % 1440 == 0L -> stringResource(R.string.tasks_every_days_fmt, c.minutes / 1440)
        c.minutes % 60 == 0L -> stringResource(R.string.tasks_every_hours_fmt, c.minutes / 60)
        else -> stringResource(R.string.tasks_every_minutes_fmt, c.minutes)
    }
    is Cadence.Once -> stringResource(R.string.tasks_once_fmt, c.date, hm(c.hour, c.minute))
    is Cadence.Router -> stringResource(
        R.string.tasks_router_cadence_fmt,
        c.interval.ifBlank { "—" }, listOf(c.startDate, c.startTime).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "—" }
    )
}

@Composable
private fun nextText(n: NextRun, fmt: SimpleDateFormat): String = when (n) {
    is NextRun.At -> stringResource(R.string.tasks_next_approx_fmt, fmt.format(Date(n.ms)))
    is NextRun.RouterClock -> stringResource(R.string.tasks_next_router_fmt, n.text)
    is NextRun.Overdue -> n.sinceMs?.let { stringResource(R.string.tasks_overdue_since_fmt, fmt.format(Date(it))) } ?: stringResource(R.string.tasks_overdue)
    NextRun.None -> stringResource(R.string.tasks_next_none)
    NextRun.Unavailable -> stringResource(R.string.tasks_unavailable)
}

@Composable
private fun lastText(t: UnifiedTask, fmt: SimpleDateFormat): String {
    val run = t.lastRun
    val unknownAt = t.lastRunUnknownResultMs
    val value = when {
        run != null -> fmt.format(Date(run.atMs)) + " · " + stringResource(outcomeRes(run.outcome))
        unknownAt != null -> fmt.format(Date(unknownAt)) + " · " + stringResource(R.string.tasks_result_unavailable)
        t.router != null -> stringResource(R.string.tasks_unavailable)
        else -> stringResource(R.string.tasks_never)
    }
    return stringResource(R.string.tasks_last_fmt, value)
}

private fun hm(h: Int, m: Int) = String.format(Locale.ENGLISH, "%02d:%02d", h, m)

@Composable
private fun stateColor(s: TaskState): Color = when (s) {
    TaskState.SUCCEEDED, TaskState.RUNNING -> MaterialTheme.colorScheme.primary
    TaskState.FAILED -> MaterialTheme.colorScheme.error
    TaskState.PARTIAL, TaskState.WAITING, TaskState.SKIPPED -> MaterialTheme.colorScheme.tertiary
    TaskState.NEVER_RAN, TaskState.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun outcomeColor(o: TaskOutcome): Color = when (o) {
    TaskOutcome.SUCCESS, TaskOutcome.RUNNING -> MaterialTheme.colorScheme.primary
    TaskOutcome.FAILED -> MaterialTheme.colorScheme.error
    TaskOutcome.PARTIAL, TaskOutcome.MISSED -> MaterialTheme.colorScheme.tertiary
    TaskOutcome.SKIPPED, TaskOutcome.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@StringRes
private fun stateRes(s: TaskState): Int = when (s) {
    TaskState.RUNNING -> R.string.tasks_state_running
    TaskState.WAITING -> R.string.tasks_state_waiting
    TaskState.SUCCEEDED -> R.string.tasks_outcome_success
    TaskState.PARTIAL -> R.string.tasks_outcome_partial
    TaskState.FAILED -> R.string.tasks_outcome_failed
    TaskState.SKIPPED -> R.string.tasks_outcome_skipped
    TaskState.NEVER_RAN -> R.string.tasks_never
    TaskState.UNAVAILABLE -> R.string.tasks_state_unavailable
}

@StringRes
private fun outcomeRes(o: TaskOutcome): Int = when (o) {
    TaskOutcome.SUCCESS -> R.string.tasks_outcome_success
    TaskOutcome.PARTIAL -> R.string.tasks_outcome_partial
    TaskOutcome.FAILED -> R.string.tasks_outcome_failed
    TaskOutcome.SKIPPED -> R.string.tasks_outcome_skipped
    TaskOutcome.MISSED -> R.string.tasks_outcome_missed
    TaskOutcome.CANCELLED -> R.string.tasks_outcome_cancelled
    TaskOutcome.RUNNING -> R.string.tasks_state_running
}

@StringRes
private fun groupRes(g: TaskGroup): Int = when (g) {
    TaskGroup.APP -> R.string.tasks_filter_app
    TaskGroup.MODULE -> R.string.tasks_filter_modules
    TaskGroup.ROUTER -> R.string.tasks_filter_router
}

@StringRes
private fun ownerRes(o: TaskOwner): Int = when (o) {
    TaskOwner.OFFLINE_SYNC -> R.string.ops_job_offline_sync
    TaskOwner.USAGE_COLLECT -> R.string.ops_job_usage_collect
    TaskOwner.BACKUP_POLICY -> R.string.ops_job_backup_policy
    TaskOwner.UM_AUTO_BACKUP -> R.string.tasks_owner_um_auto
    TaskOwner.LOCAL_DB_BACKUP -> R.string.ops_job_local_db_backup
    TaskOwner.CLEANUP_UM -> R.string.tasks_owner_cleanup_um
    TaskOwner.CLEANUP_ROUTER -> R.string.tasks_owner_cleanup_router
    TaskOwner.TERMINAL -> R.string.ops_job_terminal_schedule
    TaskOwner.NETWORK_MONITOR -> R.string.tasks_owner_network_monitor
    TaskOwner.ROUTER_SCRIPT -> R.string.tasks_owner_script
    TaskOwner.ROUTER_EXTERNAL -> R.string.tasks_owner_router
}

@StringRes
private fun workerRes(h: JobHealth): Int = when (h) {
    JobHealth.STALE -> R.string.tasks_worker_stale
    JobHealth.RETRYING -> R.string.tasks_worker_retrying
    else -> R.string.tasks_worker_failing
}

/** ISO: 1=الاثنين … 7=الأحد. */
@StringRes
private fun dayRes(d: Int): Int = when (d) {
    1 -> R.string.tasks_day_mon
    2 -> R.string.tasks_day_tue
    3 -> R.string.tasks_day_wed
    4 -> R.string.tasks_day_thu
    5 -> R.string.tasks_day_fri
    6 -> R.string.tasks_day_sat
    else -> R.string.tasks_day_sun
}

/** المهام التي لها سجل أحداث في مركز العمليات. */
private fun jobOf(o: TaskOwner): OpsJob? = when (o) {
    TaskOwner.OFFLINE_SYNC -> OpsJob.OFFLINE_SYNC
    TaskOwner.USAGE_COLLECT -> OpsJob.USAGE_COLLECT
    TaskOwner.BACKUP_POLICY -> OpsJob.BACKUP_POLICY
    TaskOwner.UM_AUTO_BACKUP -> OpsJob.DB_BACKUP
    TaskOwner.LOCAL_DB_BACKUP -> OpsJob.LOCAL_DB_BACKUP
    TaskOwner.CLEANUP_UM, TaskOwner.CLEANUP_ROUTER -> OpsJob.CLEANUP
    TaskOwner.TERMINAL -> OpsJob.TERMINAL_SCHEDULE
    TaskOwner.NETWORK_MONITOR, TaskOwner.ROUTER_SCRIPT, TaskOwner.ROUTER_EXTERNAL -> null
}
