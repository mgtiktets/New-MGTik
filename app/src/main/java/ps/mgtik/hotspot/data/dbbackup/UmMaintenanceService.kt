package ps.mgtik.hotspot.data.dbbackup

import ps.mgtik.hotspot.domain.dbbackup.*
import javax.inject.Inject
import javax.inject.Singleton

data class OptimizeResult(val sizeBefore: Long?, val sizeAfter: Long?, val safetyBackupName: String?)
data class HealthItem(val key: String, val ok: Boolean, val detail: String = "")
data class HealthReport(val items: List<HealthItem>) { val ok: Boolean get() = items.all { it.ok } }

/**
 * صيانة قاعدة User Manager. يُعرض كل إجراء فقط إن أثبتت [UmDbCapabilities] دعمه للإصدار الفعلي:
 *  - Optimize: v7 فقط (`/user-manager/database/optimize-db`). غير مدعوم في v6 فلا يُنفَّذ أي أمر.
 *  - Rebuild: لا أمر Rebuild في أي جيل موثّق، ولا يُخترع ولا يُسمّى Optimize؛ يبقى غير متاح ([UmDbCapabilities.canRebuild]=false).
 *  - Health check: فحص قراءة (القاعدة مقروءة، المستخدمون قابلون للعدّ، المساحة، وسلامة النسخ المحلية)؛ RouterOS لا يوفّر أمر سلامة.
 */
@Singleton
class UmMaintenanceService @Inject constructor(
    private val router: UmRouterPort,
    private val backups: UmBackupService,
    private val settings: SettingsPort,
    private val guard: DbOperationGuard
) {
    suspend fun info(): RouterProbe = router.probe()

    suspend fun optimize(progress: ProgressSink? = null): OptimizeResult = guard.exclusive(OpType.OPTIMIZE) { sink ->
        val p: ProgressSink = { sink(it); progress?.invoke(it) }
        backups.logged(OpType.OPTIMIZE, null) {
            val before = router.probe()
            if (!before.caps.canOptimize) throw DbBackupException(DbErr.UNSUPPORTED, "optimize-db is not available on ${before.generation.name} (RouterOS ${before.routerOsVersion})")
            var safetyName: String? = null
            if (settings.get().backupBeforeRiskyOps) {
                p(OpProgress(OpType.OPTIMIZE, "safety"))
                safetyName = try { backups.createLocked(BackupType.SAFETY, null, p).record.name }
                catch (e: DbBackupException) { throw DbBackupException(DbErr.SAFETY_FAILED, "safety backup failed; optimize aborted: ${e.message}", e.retryable, e) }
            }
            p(OpProgress(OpType.OPTIMIZE, "optimize"))
            if (!router.optimizeDatabase()) throw DbBackupException(DbErr.UNSUPPORTED, "optimize not supported")
            val after = router.probe()
            val b = before.info.userCount; val a = after.info.userCount
            if (b != null && a != null && b != a) throw DbBackupException(DbErr.VERIFY, "user count changed during optimize ($b → $a). Safety backup: $safetyName")
            OptimizeResult(before.info.sizeBytes, after.info.sizeBytes, safetyName)
        }
    }

    suspend fun healthCheck(): HealthReport = guard.exclusive(OpType.HEALTH_CHECK) { _ ->
        backups.logged(OpType.HEALTH_CHECK, null) {
            val items = ArrayList<HealthItem>()
            val pr = router.probe()
            items += HealthItem("db-readable", pr.info.sizeBytes != null || pr.info.userCount != null, "size=${pr.info.sizeBytes} users=${pr.info.userCount}")
            val free = pr.info.freeDiskBytes
            items += HealthItem("free-space", free == null || free > 10L * 1024 * 1024, "free=$free")
            val (ok, bad) = backups.verifyAllLocked()
            items += HealthItem("local-backups", bad == 0, "verified=$ok corrupt=$bad")
            HealthReport(items)
        }
    }
}
