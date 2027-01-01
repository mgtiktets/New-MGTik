package ps.mgtik.hotspot.data.dbbackup

import kotlinx.coroutines.delay
import ps.mgtik.hotspot.domain.dbbackup.*
import java.io.FileInputStream
import javax.inject.Inject
import javax.inject.Singleton

data class RestoreResult(val restoredName: String, val safetyBackupName: String, val warnings: List<String>, val userCountAfter: Int?)

/**
 * الاستعادة (منفصلة عن النسخ والصيانة). كل فحص يسبق أي كتابة على الراوتر: سلامة النسخة محلياً ← توافق الجيل والمساحة ← نسخة أمان
 * للحالة الحالية (فشلها يلغي الاستعادة) ← رفع الملف باسم فريد والتحقق من حجمه ← load ← انتظار عودة الاتصال والتحقق من القاعدة.
 * نسخة تالفة/غير متوافقة تُرفض قبل load فلا تُمسّ القاعدة الحالية. فشل ما بعد load يُبلَّغ مع اسم نسخة الأمان للرجوع.
 */
@Singleton
class UmRestoreService @Inject constructor(
    private val router: UmRouterPort,
    private val transfer: FileTransferPort,
    private val vault: BackupVault,
    private val repo: BackupRepo,
    private val backups: UmBackupService,
    private val guard: DbOperationGuard,
    private val clock: DbClock,
    private val events: BackupEventSink = NoopBackupEventSink
) {
    /** فحص بلا أي كتابة: هل يمكن استعادتها الآن؟ (لعرض المعلومات والتحذيرات في الواجهة). */
    suspend fun preflight(id: String): Pair<BackupRecord, RestoreCheck> {
        val r = repo.get(id) ?: throw DbBackupException(DbErr.NOT_FOUND, "backup not found")
        return r to CompatRules.checkRestore(r, router.probe())
    }

    suspend fun restore(id: String, confirmed: Boolean, progress: ProgressSink? = null): RestoreResult {
        if (!confirmed) throw DbBackupException(DbErr.NEEDS_CONFIRM, "restore replaces the current database and needs explicit confirmation")
        var name: String? = null
        return try {
            guard.exclusive(OpType.RESTORE) { sink ->
                val p: ProgressSink = { sink(it); progress?.invoke(it) }
                val rec = repo.get(id)?.takeIf { it.status == BackupStatus.READY } ?: throw DbBackupException(DbErr.NOT_FOUND, "backup not found or not ready")
                name = rec.name
                backups.logged(OpType.RESTORE, rec.name) { doRestore(rec, p) }
            }.also { events.restoreSucceeded(name ?: id) }
        } catch (e: DbBackupException) {
            // أخطاء التحقق من المدخل (مشغول/بلا تأكيد/غير موجودة) لا تستحق إشعاراً؛ الباقي نعم، وVERIFY = حالة غير مؤكدة (حرج)
            if (e.code != DbErr.BUSY && e.code != DbErr.NEEDS_CONFIRM && e.code != DbErr.NOT_FOUND) {
                events.restoreFailed(name ?: id, e.code, e.message, unverified = e.code == DbErr.VERIFY)
            }
            throw e
        }
    }

    private suspend fun doRestore(rec: BackupRecord, p: ProgressSink): RestoreResult {
        val op = OpType.RESTORE
        val probe = router.probe()
        p(OpProgress(op, "check", label = rec.name))
        val check = CompatRules.checkRestore(rec, probe)
        if (check is RestoreCheck.Blocked) throw DbBackupException(check.code, check.reason)

        val temp = vault.tempFile("restore-${rec.id}")
        var remote: String? = null
        try {
            backups.decryptVerified(rec, temp)                       // تالفة → CORRUPT قبل أي كتابة

            p(OpProgress(op, "safety", label = rec.name))
            val safety = try {
                backups.createLocked(BackupType.SAFETY, null, p).record
            } catch (e: DbBackupException) {
                throw DbBackupException(DbErr.SAFETY_FAILED, "pre-restore safety backup failed; restore aborted: ${e.message}", e.retryable, e)
            }

            remote = "mgtik-restore-${clock.now()}"
            val remoteFile = "$remote.umb"
            if (router.fileSize(remoteFile) != null) throw DbBackupException(DbErr.NAME_EXISTS, "router already has $remoteFile")
            p(OpProgress(op, "upload", 0, rec.sizeBytes, rec.name))
            FileInputStream(temp).use { transfer.upload(remoteFile, it) { done -> p(OpProgress(op, "upload", done, rec.sizeBytes, rec.name)) } }
            val onRouter = router.fileSize(remoteFile)
            if (onRouter != rec.sizeBytes) throw DbBackupException(DbErr.TRANSFER, "uploaded file size $onRouter != ${rec.sizeBytes}", retryable = true)
            vault.shred(temp)

            p(OpProgress(op, "load", label = rec.name))
            try {
                router.loadDatabase(remote)
            } catch (e: DbBackupException) {
                if (!e.retryable) throw e                              // رُفض الأمر: لم يتغير شيء
                // انقطاع أثناء load: الحالة مجهولة؛ التحقق التالي يقرر
            }

            p(OpProgress(op, "verify", label = rec.name))
            val after = awaitDatabase(rec, safety.name)
            runCatching { router.removeFile(remoteFile) }
            val warns = ArrayList((check as RestoreCheck.Ok).warnings)
            val expected = rec.userCount
            if (expected != null && after.info.userCount != null && expected != after.info.userCount)
                throw DbBackupException(DbErr.VERIFY, "restored database has ${after.info.userCount} users, backup recorded $expected. Safety backup: ${safety.name}")
            return RestoreResult(rec.name, safety.name, warns, after.info.userCount)
        } finally {
            vault.shred(temp)
        }
    }

    private suspend fun awaitDatabase(rec: BackupRecord, safetyName: String): RouterProbe {
        var last: Exception? = null
        repeat(DbBackupTuning.reconnectAttempts) {
            try {
                val pr = router.probe()
                if (pr.info.sizeBytes != null || pr.info.userCount != null) return pr
            } catch (e: DbBackupException) { last = e }
            delay(DbBackupTuning.reconnectPollMs)
        }
        throw DbBackupException(DbErr.VERIFY, "could not verify the database after load (${last?.message ?: "unreadable"}). State unknown; safety backup: $safetyName", retryable = true)
    }
}
