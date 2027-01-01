package ps.mgtik.hotspot.data.dbbackup

import ps.mgtik.hotspot.domain.dbbackup.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Backup Before Operation: نقطة رجوع آمنة قبل العمليات الجماعية/الخطرة على User Manager (حذف جماعي، ترحيل، تعديلات واسعة).
 * يُستدعى قبل التنفيذ؛ إن فشلت النسخة يرمي [DbBackupException] ويجب إلغاء العملية الخطرة. تُعاد نسخة جاهزة حديثة (≤ [maxAgeMs])
 * بدل إنشاء نسخة جديدة عند كل دفعة. الإعداد [BackupSettings.backupBeforeRiskyOps] يعطّله صراحةً (يُرجع null).
 */
@Singleton
class SafetyBackupGate @Inject constructor(
    private val backups: UmBackupService,
    private val repo: BackupRepo,
    private val settings: SettingsPort,
    private val clock: DbClock
) {
    suspend fun ensure(maxAgeMs: Long = 10 * 60_000L): BackupRecord? {
        if (!settings.get().backupBeforeRiskyOps) return null
        val now = clock.now()
        repo.all().filter { it.status == BackupStatus.READY && it.integrity != IntegrityState.CORRUPT }
            .maxByOrNull { it.createdAtMillis }?.takeIf { now - it.createdAtMillis <= maxAgeMs }?.let { return it }
        return try {
            backups.create(BackupType.SAFETY).record
        } catch (e: DbBackupException) {
            throw DbBackupException(DbErr.SAFETY_FAILED, "safety backup failed: ${e.message}", e.retryable, e)
        }
    }
}
