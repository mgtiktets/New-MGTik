package ps.mgtik.hotspot.ops.tasks

import ps.mgtik.hotspot.data.network.NetworkEngine
import kotlinx.coroutines.flow.distinctUntilChanged
import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import ps.mgtik.hotspot.data.backuppolicy.BackupPolicyRunner
import ps.mgtik.hotspot.data.backuppolicy.BackupPolicyStore
import ps.mgtik.hotspot.data.cleanup.schedule.CleanupScheduleRunner
import ps.mgtik.hotspot.data.cleanup.schedule.CleanupScheduleStore
import ps.mgtik.hotspot.data.dbbackup.BackupSettingsStore
import ps.mgtik.hotspot.data.repository.OfflineSchedulerImpl
import ps.mgtik.hotspot.data.usage.UsageCollectionScheduler
import ps.mgtik.hotspot.dbcenter.BackupHealth
import ps.mgtik.hotspot.dbcenter.LocalDatabaseCenter
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.dbbackup.BackupRepo
import ps.mgtik.hotspot.domain.dbbackup.OperationLog
import ps.mgtik.hotspot.ops.core.JobStatus
import ps.mgtik.hotspot.ops.core.OpsJob
import ps.mgtik.hotspot.ops.data.OpsEventDao
import ps.mgtik.hotspot.ops.data.OpsJobsRepository
import ps.mgtik.hotspot.ops.data.toModel
import ps.mgtik.hotspot.ops.terminal.ScheduleStore
import ps.mgtik.hotspot.ops.work.TerminalScheduleRunner
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** [failed] = مصادر تعذّرت قراءتها الآن (تُعرض صراحةً بدل أن تبدو فارغة). */
data class LocalTasks(val tasks: List<UnifiedTask> = emptyList(), val failed: Set<TaskOwner> = emptySet(), val loaded: Boolean = false)

/**
 * يجمع مهام التطبيق والوحدات من متاجرها الفعلية. **قراءة فقط**: لا يكتب ولا يجدول ولا يحتفظ بنسخة موازية.
 * يُعاد البناء عند أي تغيير في مصدر، وكل [TICK_MS] لأن الاستحقاق يتغير بمرور الوقت.
 */
@Singleton
class TasksRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val policies: BackupPolicyStore,
    private val policyRunner: BackupPolicyRunner,
    private val cleanups: CleanupScheduleStore,
    private val cleanupRunner: CleanupScheduleRunner,
    private val umSettings: BackupSettingsStore,
    private val umRecords: BackupRepo,
    private val umLog: OperationLog,
    private val localDb: LocalDatabaseCenter,
    private val terminal: ScheduleStore,
    private val terminalRunner: TerminalScheduleRunner,
    private val jobs: OpsJobsRepository,
    private val events: OpsEventDao,
    private val network: NetworkEngine
) {
    fun observe(refresh: Flow<*>): Flow<LocalTasks> {
        val wm = WorkManager.getInstance(context)
        val ticker = flow { while (true) { emit(Unit); delay(TICK_MS) } }
        return merge(
            ticker, refresh.map { },
            policies.policies.map { }, policies.runs.map { }, policyRunner.runningIds.map { },
            cleanups.all.map { }, cleanupRunner.runningIds.map { },
            umSettings.settings.map { }, umRecords.observe().map { }, umLog.observe(LOG_LIMIT).map { },
            terminal.schedules.map { }, terminalRunner.runningIds.map { },
            jobs.board().map { },
            network.state.map { it.stale }.distinctUntilChanged().map { },
            wm.getWorkInfosForUniqueWorkFlow(OfflineSchedulerImpl.UNIQUE_PERIODIC).map { },
            wm.getWorkInfosForUniqueWorkFlow(UsageCollectionScheduler.PERIODIC).map { }
        ).conflate().map { build(wm) }.flowOn(Dispatchers.IO)
    }

    private suspend fun build(wm: WorkManager): LocalTasks {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val out = ArrayList<UnifiedTask>()
        val failed = LinkedHashSet<TaskOwner>()

        suspend fun source(vararg owners: TaskOwner, read: suspend () -> List<UnifiedTask>) {
            try {
                out += read()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += owners
            }
        }

        source(TaskOwner.BACKUP_POLICY) {
            val running = policyRunner.runningIds.value
            val runs = policies.runs.value
            policies.policies.value.mapNotNull { TaskMappers.backupPolicy(it, runs, it.id in running, now, zone) }
        }
        source(TaskOwner.CLEANUP_UM, TaskOwner.CLEANUP_ROUTER) {
            val running = cleanupRunner.runningIds.value
            cleanups.all.value.map { TaskMappers.cleanup(it, cleanups.runs(it.id), it.id in running, targetLabel(it.target), now, zone) }
        }
        source(TaskOwner.UM_AUTO_BACKUP) {
            listOfNotNull(TaskMappers.umAutoBackup(umSettings.get(), umSettings.lastDoneSlot(), umRecords.all(), recentOperations(), now, zone))
        }
        source(TaskOwner.LOCAL_DB_BACKUP) {
            val p = localDb.policy()
            val history = localDb.backupList().filter { it.note == LocalDatabaseCenter.SCHEDULED_NOTE }.map {
                TaskRun(it.createdAt, if (it.health == BackupHealth.CORRUPT) TaskOutcome.FAILED else TaskOutcome.SUCCESS, it.db.fileName)
            }
            val due = if (p.enabled) localDb.scheduledDueTimes().values.toList() else emptyList()
            listOfNotNull(TaskMappers.localDbBackup(p.enabled, p.intervalDays, p.dbs.map { it.fileName }, due, history, now))
        }
        source(TaskOwner.TERMINAL) {
            val running = terminalRunner.runningIds.value
            terminal.all().map { TaskMappers.terminal(it, it.id in running, now) }
        }
        source(TaskOwner.NETWORK_MONITOR) {
            listOfNotNull(TaskMappers.networkMonitor(network.backgroundEnabled, network.lastCycleMs, network.state.value.stale))
        }
        source(TaskOwner.OFFLINE_SYNC) { listOf(internal(wm, TaskOwner.OFFLINE_SYNC, OpsJob.OFFLINE_SYNC, OfflineSchedulerImpl.UNIQUE_PERIODIC, TaskLink.OfflineQueue)) }
        source(TaskOwner.USAGE_COLLECT) { listOf(internal(wm, TaskOwner.USAGE_COLLECT, OpsJob.USAGE_COLLECT, UsageCollectionScheduler.PERIODIC, TaskLink.UsageStats)) }

        val board: List<JobStatus> = firstOrEmpty()
        val warned = out.map { t ->
            val job = jobOf(t.owner)
            val status = board.firstOrNull { it.job == job }
            if (t.enabled && status?.needsAttention == true) t.copy(workerWarning = status.health) else t
        }
        return LocalTasks(warned, failed, loaded = true)
    }

    private suspend fun internal(wm: WorkManager, owner: TaskOwner, job: OpsJob, unique: String, link: TaskLink): UnifiedTask {
        val infos = wm.getWorkInfosForUniqueWorkFlow(unique).first()
        val running = infos.any { it.state == WorkInfo.State.RUNNING }
        val next = infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED }?.nextScheduleTimeMillis?.takeIf { it in 1 until Long.MAX_VALUE }
        val history = events.observeByOperation(job.operation, TaskMappers.HISTORY).first().map { it.toModel() }
        return TaskMappers.internalJob(owner, history, running, next, INTERNAL_MINUTES, link)
    }

    private suspend fun recentOperations() = umLog.observe(LOG_LIMIT).first()

    private suspend fun firstOrEmpty(): List<JobStatus> = try {
        jobs.board().first()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    private fun targetLabel(t: CleanupTarget): String = context.getString(ps.mgtik.hotspot.ui.screens.targetRes(t))

    private fun jobOf(o: TaskOwner): OpsJob? = when (o) {
        TaskOwner.BACKUP_POLICY -> OpsJob.BACKUP_POLICY
        TaskOwner.UM_AUTO_BACKUP -> OpsJob.DB_BACKUP
        TaskOwner.LOCAL_DB_BACKUP -> OpsJob.LOCAL_DB_BACKUP
        TaskOwner.CLEANUP_UM, TaskOwner.CLEANUP_ROUTER -> OpsJob.CLEANUP
        TaskOwner.TERMINAL -> OpsJob.TERMINAL_SCHEDULE
        TaskOwner.OFFLINE_SYNC -> OpsJob.OFFLINE_SYNC
        TaskOwner.USAGE_COLLECT -> OpsJob.USAGE_COLLECT
        TaskOwner.NETWORK_MONITOR, TaskOwner.ROUTER_SCRIPT, TaskOwner.ROUTER_EXTERNAL -> null
    }

    private companion object {
        const val TICK_MS = 30_000L
        const val LOG_LIMIT = 100
        const val INTERNAL_MINUTES = 15L
    }
}
