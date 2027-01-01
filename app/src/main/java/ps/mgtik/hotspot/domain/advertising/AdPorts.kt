package ps.mgtik.hotspot.domain.advertising

class AdException(val code: String, message: String, val retryable: Boolean = false, cause: Throwable? = null) : Exception(message, cause)

object AdErr {
    const val BUSY = "AD_BUSY"
    const val NOT_CONNECTED = "AD_NOT_CONNECTED"
    const val ROUTER = "AD_ROUTER"
    const val TRANSFER = "AD_TRANSFER"
    const val PAGE_NOT_FOUND = "AD_PAGE_NOT_FOUND"
    const val TOO_LARGE = "AD_TOO_LARGE"
    const val NOT_UTF8 = "AD_NOT_UTF8"
    const val INVALID = "AD_INVALID"
    const val NO_ANCHOR = "AD_NO_ANCHOR"
    const val CORRUPT_BLOCK = "AD_CORRUPT_BLOCK"
    const val MODIFIED_EXTERNALLY = "AD_MODIFIED_EXTERNALLY"
    const val BACKUP_FAILED = "AD_BACKUP_FAILED"
    const val NO_BACKUP = "AD_NO_BACKUP"
    const val NEEDS_CONFIRM = "AD_NEEDS_CONFIRM"
    const val PATH_MISMATCH = "AD_PATH_MISMATCH"
    /** فشلت العملية وأُعيدت الصفحة الأصلية وتأكدنا بقراءة ثانية. */
    const val ROLLED_BACK = "AD_ROLLED_BACK"
    /** فشلت العملية وتعذّرت إعادة الصفحة: الصفحة على الراوتر قد تكون ناقصة، والمطلوب الاستعادة من نسخة MGTik. */
    const val ROLLBACK_FAILED = "AD_ROLLBACK_FAILED"
    const val INTERNAL = "AD_INTERNAL"
    const val AMBIGUOUS_PAGE = "AD_AMBIGUOUS_PAGE"
    const val NO_SERVER = "AD_NO_SERVER"
    const val NO_RECORD = "AD_NO_RECORD"
}

/** حدّ الراوتر: كل ما يخص RouterOS/FTP هنا فقط، فيُختبر المحرك بنسخة وهمية. */
interface AdPageGateway {
    fun routerKey(): String
    suspend fun resolveLogin(): AdLoginResolver.Resolution
    suspend fun read(path: String): ByteArray
    suspend fun write(path: String, bytes: ByteArray)
}

class OriginalBackup(val path: String, val bytes: ByteArray, val sha256: String, val savedAt: Long)

/** نسخة الصفحة الأصلية قبل أول تدخل: تُحفظ مرة واحدة ولا تُستبدل. */
interface AdBackupStore {
    fun hasOriginal(routerKey: String): Boolean
    /** يعيد true إن وُجدت نسخة سليمة بعد الاستدعاء (سواء حُفظت الآن أو كانت موجودة). */
    fun saveOriginalIfAbsent(routerKey: String, path: String, bytes: ByteArray): Boolean
    fun loadOriginal(routerKey: String): OriginalBackup?
}
