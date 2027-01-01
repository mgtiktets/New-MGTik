package ps.mgtik.hotspot.domain.dbbackup

import kotlinx.coroutines.flow.Flow
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** عمليات User Manager على الراوتر عبر قناة الاتصال المعتمدة (UserManSource). كل دالة ترمي [DbBackupException] مصنّفة. */
interface UmRouterPort {
    /** عنوان الراوتر المُعدّ (للسجل) دون اتصال. */
    fun host(): String
    /** يكتشف الجيل والإصدار والقدرات وحالة القاعدة. يرمي NOT_CONNECTED إن لم يوجد اتصال فعلي. */
    suspend fun probe(): RouterProbe
    /** حجم ملف على الراوتر (باسم كامل بامتداد .umb) أو null إن لم يوجد. */
    suspend fun fileSize(fileName: String): Long?
    /** save: [overwrite]=false دائماً في هذا النظام. */
    suspend fun saveDatabase(name: String, overwrite: Boolean)
    suspend fun loadDatabase(name: String)
    suspend fun optimizeDatabase(): Boolean
    suspend fun removeFile(fileName: String): Boolean
}

/** نقل الملفات من/إلى الراوتر (FTP): API الراوتر لا ينقل ملفات. */
interface FileTransferPort {
    suspend fun download(fileName: String, sink: OutputStream, offset: Long, onProgress: (Long) -> Unit)
    suspend fun upload(fileName: String, source: InputStream, onProgress: (Long) -> Unit)
    /** ينشئ مجلداً على الراوتر (فشل «موجود مسبقاً» يُتجاهل). الافتراضي لا يفعل شيئاً؛ نسخ Web Login فقط يحتاجه. */
    suspend fun makeDirectory(path: String) {}
    /** إعادة تسمية/نقل على الراوتر. */
    /** يلحق [source] بنهاية ملف موجود (استئناف رفع). */
    suspend fun append(fileName: String, source: InputStream, onProgress: (Long) -> Unit) { throw UnsupportedOperationException("append is not supported") }
    suspend fun rename(from: String, to: String) { throw UnsupportedOperationException("rename is not supported") }
}

data class SealResult(val sha256: String, val size: Long)

/** التخزين المحلي الدائم والمشفّر (ليس كاش التطبيق). */
interface BackupVault {
    fun freeBytes(): Long
    fun usedBytes(): Long
    /** ملف مؤقت ثابت الاسم لكل [key] (يتيح استئناف تنزيل مقطوع). يحوي نصاً صريحاً: يجب [shred] بعد الاستعمال. */
    fun tempFile(key: String): File
    fun seal(id: String, plain: File): SealResult
    /** يفك التشفير إلى [dest] ويتحقق من كل المقاطع؛ يرمي DbBackupException(CORRUPT) عند أي عبث. */
    fun openToFile(id: String, dest: File): SealResult
    /** يتحقق دون كتابة نص صريح على القرص. */
    fun verify(id: String): SealResult
    fun exists(id: String): Boolean
    fun delete(id: String)
    fun shred(f: File)
    fun writeManifest(r: BackupRecord)
    fun readManifests(): List<BackupRecord>
}

interface BackupRepo {
    fun observe(): Flow<List<BackupRecord>>
    suspend fun all(): List<BackupRecord>
    suspend fun get(id: String): BackupRecord?
    suspend fun findBySlot(slotKey: String): BackupRecord?
    /** false = مفتاح الموعد موجود (منع تكرار). */
    suspend fun insert(r: BackupRecord): Boolean
    suspend fun update(r: BackupRecord)
    suspend fun delete(id: String)
}

interface OperationLog {
    suspend fun start(type: OpType, backupName: String?, host: String): Long
    suspend fun finish(id: Long, result: OpResult, error: String?, durationMs: Long)
    fun observe(limit: Int): Flow<List<DbOperation>>
    /** عند بدء عملية جديدة للتطبيق: أي عملية ما زالت RUNNING انتهت بقتل العملية فتُعلَّم فاشلة. */
    suspend fun recoverInterrupted()
}

fun interface SettingsPort { fun get(): BackupSettings }

fun interface DbClock { fun now(): Long }
