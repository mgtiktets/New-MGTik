package ps.mgtik.hotspot.domain.dbbackup

/** أنواع النسخ. SAFETY = نسخة أمان تلقائية قبل استعادة/صيانة/عملية جماعية (Backup Before Operation). */
enum class BackupType { MANUAL, SCHEDULED, UPLOADED, SAFETY }

enum class BackupStatus { RUNNING, READY, FAILED }

/** UNKNOWN = لم تُفحص بعد، VERIFIED = الحجم وبصمة SHA-256 وأوسمة التشفير سليمة، CORRUPT = فشل الفحص. */
enum class IntegrityState { UNKNOWN, VERIFIED, CORRUPT }

/** جيل User Manager على الراوتر (v6: /tool user-manager، v7: /user-manager). */
enum class UmGen { V6, V7 }

enum class Frequency { DAILY, WEEKLY, CUSTOM }

/** سياسة النسخة الفائتة: RUN_ON_RECONNECT تنفّذ أحدث موعد فائت عند عودة الاتصال، SKIP تتجاوزه وتسجّله. */
enum class MissedPolicy { RUN_ON_RECONNECT, SKIP }

enum class OpType { BACKUP, SCHEDULED_BACKUP, SAFETY_BACKUP, UPLOAD, RESTORE, DELETE, EXPORT, OPTIMIZE, HEALTH_CHECK, MISSED_BACKUP, CLEANUP }

enum class OpResult { RUNNING, SUCCESS, FAILED, CANCELLED }

data class BackupRecord(
    val id: String,
    /** اسم الملف على الراوتر بلا امتداد (.umb يضيفه الراوتر). فريد (حساسية أحرف غير مهمة). */
    val name: String,
    val createdAtMillis: Long,
    val type: BackupType,
    val status: BackupStatus,
    val integrity: IntegrityState = IntegrityState.UNKNOWN,
    /** SHA-256 للمحتوى الأصلي (قبل التشفير المحلي). */
    val sha256: String = "",
    /** حجم المحتوى الأصلي بالبايت (= حجم الملف على الراوتر). */
    val sizeBytes: Long = 0L,
    val routerOsVersion: String = "",
    val generation: UmGen? = null,
    /** الراوتر المستهدف (host). */
    val deviceHost: String = "",
    /** عدد مستخدمي User Manager وقت النسخ؛ null = غير معروف. يُستعمل للتحقق بعد الاستعادة. */
    val userCount: Int? = null,
    /** مفتاح الموعد المجدول (يمنع النسخ المكررة لنفس الموعد)؛ null لغير المجدول. */
    val slotKey: String? = null,
    val error: String? = null
)

data class BackupSettings(
    val autoEnabled: Boolean = false,
    val frequency: Frequency = Frequency.DAILY,
    val hour: Int = 3,
    val minute: Int = 0,
    /** ISO: 1=الاثنين … 7=الأحد (للأسبوعي). */
    val weekday: Int = 5,
    val customIntervalHours: Int = 24,
    /** لحظة تفعيل الجدولة/آخر تعديل لها: لا يُعوَّض أي موعد قبلها، ومرجع الفترة المخصصة. */
    val anchorMillis: Long = 0L,
    val retryAttempts: Int = 3,
    val missedPolicy: MissedPolicy = MissedPolicy.RUN_ON_RECONNECT,
    val retentionCount: Int = 10,
    val maxStorageMb: Int = 500,
    val autoCleanup: Boolean = true,
    /** أنماط: {host} {date} {time} {type}. */
    val namePattern: String = "um-{host}-{type}-{date}-{time}",
    /** منفذ FTP على الراوتر لنقل الملفات (واجهة API لا تنقل ملفات). */
    val ftpPort: Int = 21,
    val deleteRouterCopyAfterDownload: Boolean = true,
    /** Backup Before Operation: نسخة أمان قبل الصيانة والعمليات الجماعية الخطرة. */
    val backupBeforeRiskyOps: Boolean = true
) {
    fun validated(): BackupSettings = copy(
        hour = hour.coerceIn(0, 23), minute = minute.coerceIn(0, 59), weekday = weekday.coerceIn(1, 7),
        customIntervalHours = customIntervalHours.coerceIn(1, 24 * 90), retryAttempts = retryAttempts.coerceIn(0, 10),
        retentionCount = retentionCount.coerceIn(1, 500), maxStorageMb = maxStorageMb.coerceIn(10, 100_000),
        ftpPort = ftpPort.coerceIn(1, 65535)
    )
}

data class DbOperation(
    val id: Long = 0,
    val type: OpType,
    val startedAtMillis: Long,
    val durationMs: Long = 0,
    val backupName: String? = null,
    val deviceHost: String = "",
    val result: OpResult = OpResult.RUNNING,
    val error: String? = null
)

data class UmDbInfo(
    val sizeBytes: Long? = null,
    val freeDiskBytes: Long? = null,
    val path: String? = null,
    val userCount: Int? = null
)

/** ما يدعمه الإصدار الفعلي. لا إجراء يُعرض أو يُنفّذ خارج ما هو true هنا. */
data class UmDbCapabilities(
    val generation: UmGen,
    val canSave: Boolean,
    val canLoad: Boolean,
    val canOptimize: Boolean,
    /** لا يوجد أمر Rebuild في أي جيل موثّق؛ يبقى false حتى يثبت العكس بتوثيق MikroTik. */
    val canRebuild: Boolean,
    /** فحص قراءة (قاعدة مقروءة + المستخدمون قابلون للعدّ + مساحة)؛ ليس أمر سلامة من RouterOS. */
    val canHealthCheck: Boolean,
    /** v7 فقط: معامل overwrite في save. في v6 يُمنع الاستبدال بفحص وجود الملف قبل الأمر. */
    val saveHasOverwriteParam: Boolean
) {
    companion object {
        fun forGeneration(g: UmGen) = when (g) {
            UmGen.V7 -> UmDbCapabilities(g, canSave = true, canLoad = true, canOptimize = true, canRebuild = false, canHealthCheck = true, saveHasOverwriteParam = true)
            UmGen.V6 -> UmDbCapabilities(g, canSave = true, canLoad = true, canOptimize = false, canRebuild = false, canHealthCheck = true, saveHasOverwriteParam = false)
        }
    }
}

data class RouterProbe(
    val generation: UmGen,
    val routerOsVersion: String,
    val host: String,
    val info: UmDbInfo,
    val caps: UmDbCapabilities
)

/** تقدّم عملية جارية للواجهة. */
data class OpProgress(val type: OpType, val stage: String, val done: Long = 0, val total: Long = 0, val label: String? = null)

/** فشل مصنّف: [retryable] = انقطاع/مهلة (يُعاد لاحقاً دون تكرار)، وإلا خطأ نهائي. */
class DbBackupException(val code: String, message: String, val retryable: Boolean = false, cause: Throwable? = null) : Exception(message, cause)

object DbErr {
    const val BUSY = "DB_BUSY"
    const val NOT_CONNECTED = "DB_NOT_CONNECTED"
    const val UNSUPPORTED = "DB_UNSUPPORTED"
    const val NO_SPACE_LOCAL = "DB_NO_SPACE_LOCAL"
    const val NO_SPACE_ROUTER = "DB_NO_SPACE_ROUTER"
    const val NAME_EXISTS = "DB_NAME_EXISTS"
    const val TRANSFER = "DB_TRANSFER"
    const val FTP_UNREACHABLE = "DB_FTP_UNREACHABLE"
    const val VERIFY = "DB_VERIFY"
    const val CORRUPT = "DB_CORRUPT"
    const val INCOMPATIBLE = "DB_INCOMPATIBLE"
    const val ROUTER = "DB_ROUTER"
    const val NOT_FOUND = "DB_NOT_FOUND"
    const val SAFETY_FAILED = "DB_SAFETY_FAILED"
    const val NEEDS_CONFIRM = "DB_NEEDS_CONFIRM"
}
