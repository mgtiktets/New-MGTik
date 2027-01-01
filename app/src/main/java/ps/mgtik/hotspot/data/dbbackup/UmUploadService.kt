package ps.mgtik.hotspot.data.dbbackup

import ps.mgtik.hotspot.domain.dbbackup.*
import java.io.FileInputStream
import javax.inject.Inject
import javax.inject.Singleton

enum class UploadStatus { UPLOADED, NEEDS_OVERWRITE_CONFIRM, FAILED }
data class UploadOutcome(val id: String, val name: String, val status: UploadStatus, val error: String? = null)

/**
 * رفع نسخ محلية إلى ملفات الراوتر. الرفع ≠ الاستعادة: لا load هنا أبداً. لا استبدال لملف بالاسم نفسه دون تأكيد صريح
 * (الاسم في [overwriteConfirmed])، ويُتحقق بعد الرفع من وجود الملف بحجمه الكامل، ويُعاد الرفع مرة عند انقطاع مؤقت.
 */
@Singleton
class UmUploadService @Inject constructor(
    private val router: UmRouterPort,
    private val transfer: FileTransferPort,
    private val vault: BackupVault,
    private val repo: BackupRepo,
    private val backups: UmBackupService,
    private val guard: DbOperationGuard
) {
    suspend fun upload(ids: List<String>, overwriteConfirmed: Set<String> = emptySet(), progress: ProgressSink? = null): List<UploadOutcome> =
        guard.exclusive(OpType.UPLOAD) { sink ->
            val p: ProgressSink = { sink(it); progress?.invoke(it) }
            val out = ArrayList<UploadOutcome>()
            for (id in ids) {
                val r = repo.get(id)?.takeIf { it.status == BackupStatus.READY }
                if (r == null) { out += UploadOutcome(id, id, UploadStatus.FAILED, "not found or not ready"); continue }
                out += try {
                    backups.logged(OpType.UPLOAD, r.name) { uploadOne(r, r.name in overwriteConfirmed, p) }
                } catch (e: DbBackupException) {
                    UploadOutcome(id, r.name, UploadStatus.FAILED, "${e.code}: ${e.message}")
                }
            }
            out
        }

    private suspend fun uploadOne(r: BackupRecord, overwriteOk: Boolean, p: ProgressSink): UploadOutcome {
        val file = "${r.name}.umb"
        router.probe()                                              // اتصال فعلي وإلا NOT_CONNECTED
        if (router.fileSize(file) != null && !overwriteOk) return UploadOutcome(r.id, r.name, UploadStatus.NEEDS_OVERWRITE_CONFIRM)
        val temp = vault.tempFile("upload-${r.id}")
        try {
            backups.decryptVerified(r, temp)
            var attempt = 0
            while (true) {
                attempt++
                try {
                    p(OpProgress(OpType.UPLOAD, "upload", 0, r.sizeBytes, r.name))
                    FileInputStream(temp).use { transfer.upload(file, it) { d -> p(OpProgress(OpType.UPLOAD, "upload", d, r.sizeBytes, r.name)) } }
                    val sz = router.fileSize(file)
                    if (sz != r.sizeBytes) throw DbBackupException(DbErr.TRANSFER, "router file size $sz != ${r.sizeBytes}", retryable = true)
                    return UploadOutcome(r.id, r.name, UploadStatus.UPLOADED)
                } catch (e: DbBackupException) {
                    if (!e.retryable || attempt >= 2) throw e
                }
            }
        } finally { vault.shred(temp) }
    }
}
