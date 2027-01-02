package ps.mgtik.hotspot.domain.routerbackup

import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr

/**
 * نسخ إعدادات الراوتر (RouterOS) — نوع مستقل تماماً عن نسخ قاعدة User Manager (.umb).
 * BINARY = `/system backup save` (.backup: كامل، ثنائي، يُستعاد على الجهاز نفسه)،
 * SCRIPT = `/export` (.rsc: نصي قابل للمراجعة والاستيراد). أي امتداد آخر (بما فيه .umb) لا يُعرض هنا ولا يُلمس.
 */
enum class RouterFileKind(val extension: String) { BINARY("backup"), SCRIPT("rsc") }

/** ملف نسخ على الراوتر كما يعيده `/file print`. [createdAtSeconds] على محور ساعة الراوتر (بلا منطقة)، null إن لم يتوفر/لم يُفهم. */
data class RouterBackupFile(
    val id: String,
    val name: String,
    val kind: RouterFileKind,
    val sizeBytes: Long?,
    val createdAtSeconds: Long?,
    val createdRaw: String
)

/** إصدار RouterOS الأساسي: يحدد صياغة أمر التصدير. غير المعروف يُعامل بحذر كـ V6 (أقل ما يُرسل من معاملات). */
enum class RosMajor { V6, V7 }

data class RouterBackupInfo(
    val rosVersion: String,
    val major: RosMajor,
    val identity: String,
    val freeBytes: Long?,
    val totalBytes: Long?,
    /** ساعة الراوتر الآن على محور ساعته (كأنها UTC)، لقياس عمر الملفات بساعة الراوتر نفسها؛ null إن لم تُقرأ. */
    val routerNowSeconds: Long? = null,
    /** وحدات التخزين المتاحة للكتابة كما قرأها التطبيق. */
    val storage: List<RouterStorage> = emptyList()
)

enum class StorageKind { INTERNAL, FLASH, EXTERNAL }

/** [path] = "" للجذر. [volatile] = ذاكرة RAM تُفقد ملفاتها عند إعادة التشغيل. السعة null = لم يُعدها الراوتر. */
data class RouterStorage(val path: String, val kind: StorageKind, val freeBytes: Long?, val totalBytes: Long?, val volatile: Boolean = false)

/** صف `/disk print`: [keys] الأسماء المحتملة (mount-point/slot/name). */
data class RouterDisk(val keys: List<String>, val freeBytes: Long?, val totalBytes: Long?)

object RouterStorageRules {
    /**
     * [diskDirs] مدخلات `/file` من نوع disk. وجود مجلد flash يعني أن الجذر في RAM وأن free-hdd-space تخص الفلاش.
     */
    fun units(diskDirs: List<String>, disks: List<RouterDisk>, rootFree: Long?, rootTotal: Long?): List<RouterStorage> {
        val dirs = diskDirs.map { it.trim('/') }.filter { it.isNotBlank() && '/' !in it && RouterBackupRules.isSafeRouterPath(it) }.distinct()
        val hasFlash = "flash" in dirs
        val root = if (hasFlash) RouterStorage("", StorageKind.INTERNAL, null, null, volatile = true)
        else RouterStorage("", StorageKind.INTERNAL, rootFree, rootTotal)
        val rest = dirs.map { d ->
            if (d == "flash") RouterStorage(d, StorageKind.FLASH, rootFree, rootTotal)
            else {
                val disk = disks.firstOrNull { disk -> disk.keys.any { it.trim('/') == d } }
                RouterStorage(d, StorageKind.EXTERNAL, disk?.freeBytes, disk?.totalBytes)
            }
        }
        return listOf(root) + rest
    }

    /** الاختيار الافتراضي والآمن لنسخة الأمان: الفلاش الدائم إن وُجد، وإلا الجذر. */
    fun defaultPath(units: List<RouterStorage>): String = units.firstOrNull { it.kind == StorageKind.FLASH }?.path.orEmpty()

    fun join(dir: String, base: String): String = if (dir.isEmpty()) base else "$dir/$base"

    /**
     * الوحدة التي يقع فيها المجلد [dir] ("flash/backups" ← وحدة flash). null لمجلد فارغ (= الجذر الافتراضي) أو لوحدة غير موجودة الآن
     * (مثل USB أُزيلت): لا نكتب بصمت في مجلد على الجذر باسم الوحدة المفقودة. مجلد فرعي مباشرة على الجذر لا يُقبل إلا بـ [rootSubfolderOk].
     */
    fun resolveUnit(dir: String, units: List<RouterStorage>, rootSubfolderOk: Boolean = false): RouterStorage? {
        val d = dir.trim('/')
        if (d.isEmpty()) return null
        val disk = units.filter { it.path.isNotEmpty() && (d == it.path || d.startsWith(it.path + "/")) }.maxByOrNull { it.path.length }
        return disk ?: if (rootSubfolderOk) units.firstOrNull { it.path.isEmpty() } else null
    }

    /** الوحدة التي يقع عليها ملف حسب بادئة مساره. */
    fun unitOf(fileName: String, units: List<RouterStorage>): RouterStorage? =
        units.firstOrNull { it.path.isNotEmpty() && fileName.startsWith(it.path + "/") } ?: units.firstOrNull { it.path.isEmpty() }
}

/** حالة عملية على الراوتر للواجهة. */
enum class RbOp { LIST, BACKUP, EXPORT, DOWNLOAD, UPLOAD, RESTORE, DELETE, WEBLOGIN_BACKUP, WEBLOGIN_RESTORE }

data class RbProgress(val op: RbOp, val stage: String, val done: Long = 0, val total: Long = 0, val label: String? = null)

enum class RbResult { SUCCESS, FAILED }

/** سجل عملية (يُحفظ محلياً بحدّ أقصى؛ لا أسرار: لا كلمة سر نسخة ولا بيانات دخول). */
data class RbOperation(
    val startedAtMillis: Long,
    val op: RbOp,
    val fileName: String?,
    val result: RbResult,
    val durationMs: Long,
    val error: String? = null
)

object RbErr {
    /** صلاحيات المستخدم على الراوتر لا تسمح بالعملية (policy: write/ftp/reboot/policy/sensitive). */
    const val PERMISSION = "RB_PERMISSION"
    const val BAD_NAME = "RB_BAD_NAME"
    const val BAD_TYPE = "RB_BAD_TYPE"
    const val TOO_LARGE = "RB_TOO_LARGE"
}

/** قواعد نقية: تسمية، تصنيف، أوامر حسب الإصدار، وتصنيف أخطاء الراوتر. */
object RouterBackupRules {
    const val MAX_NAME = 48
    /** أقصى حجم ملف نسخ نقبل رفعه من الهاتف (حماية من اختيار ملف خاطئ ضخم). */
    const val MAX_UPLOAD_BYTES = 256L * 1024 * 1024
    private val bad = Regex("[^A-Za-z0-9._-]+")

    /** اسم أساسي (بلا امتداد) آمن لملف الراوتر. */
    fun sanitize(raw: String, fallback: String = "mgtik"): String =
        raw.substringBeforeLast('.', raw).replace(bad, "-").trim('-', '.', '_').take(MAX_NAME).trim('-', '.', '_').ifEmpty { fallback }

    /** `<prefix>-<host>-<yyyymmdd>-<hhmmss>`؛ النقاط في العنوان تُستبدل بشرطة. */
    fun autoName(prefix: String, host: String, y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int): String =
        sanitize("%s-%s-%04d%02d%02d-%02d%02d%02d".format(java.util.Locale.US, prefix, host.replace('.', '-'), y, mo, d, h, mi, s))

    /** اسم لا يطابق (بلا حساسية أحرف) أي اسم أساسي في [takenBaseNames]. */
    fun unique(base: String, takenBaseNames: Collection<String>): String {
        val lower = takenBaseNames.mapTo(HashSet()) { it.lowercase() }
        var n = base
        var i = 2
        while (n.lowercase() in lower) { n = base.take(MAX_NAME - 5).trimEnd('-') + "-" + i; i++ }
        return n
    }

    fun kindOf(fileName: String): RouterFileKind? = when (fileName.substringAfterLast('.', "").lowercase()) {
        "backup" -> RouterFileKind.BINARY
        "rsc" -> RouterFileKind.SCRIPT
        else -> null
    }

    fun baseName(fileName: String): String = fileName.substringBeforeLast('.', fileName).substringAfterLast('/')

    /** الجذر: الأسماء على أقراص إضافية تحوي «/» (flash/x.backup) وتبقى كما هي في أوامر الراوتر وFTP. */
    fun isSafeRouterPath(name: String): Boolean =
        name.isNotBlank() && name.length <= 128 && !name.contains("..") && !name.startsWith("/") && name.none { it.isISOControl() || it == '"' || it == '\\' }

    /** يستخرج الإصدار الرئيسي من نص مثل "6.49.10 (long-term)" أو "7.14.3 (stable)". */
    fun majorOf(version: String): RosMajor = if (version.trim().startsWith("7")) RosMajor.V7 else RosMajor.V6

    /**
     * معاملات `/export` حسب الإصدار (لا نخترع معاملاً خارج التوثيق):
     *  - v7: الأسرار تُخفى افتراضياً؛ `show-sensitive=yes` لتضمينها.
     *  - v6: الأسرار تُضمَّن افتراضياً؛ `hide-sensitive=yes` لإخفائها (v6.43+).
     */
    fun exportArgs(baseName: String, includeSensitive: Boolean, major: RosMajor): Map<String, String> = buildMap {
        put("file", baseName)
        if (major == RosMajor.V7) { if (includeSensitive) put("show-sensitive", "yes") }
        else if (!includeSensitive) put("hide-sensitive", "yes")
    }

    fun backupArgs(baseName: String, password: String?): Map<String, String> = buildMap {
        put("name", baseName)
        if (!password.isNullOrEmpty()) put("password", password)
    }

    /** تصنيف رد الراوتر: صلاحيات / مساحة / غير ذلك. نص الراوتر يبقى للعرض. */
    fun classifyRouterMessage(msg: String): String {
        val m = msg.lowercase()
        return when {
            "not enough permissions" in m || "permission" in m || "policy" in m -> RbErr.PERMISSION
            "no space" in m || "not enough space" in m || "disk full" in m -> DbErr.NO_SPACE_ROUTER
            "already exists" in m -> DbErr.NAME_EXISTS
            "no such item" in m || "not found" in m -> DbErr.NOT_FOUND
            else -> DbErr.ROUTER
        }
    }

    fun requireUploadable(fileName: String, size: Long?): RouterFileKind {
        val kind = kindOf(fileName) ?: throw DbBackupException(RbErr.BAD_TYPE, "only .backup and .rsc files can be uploaded")
        if (!isSafeRouterPath(fileName)) throw DbBackupException(RbErr.BAD_NAME, "unsafe file name")
        if (size != null && size > MAX_UPLOAD_BYTES) throw DbBackupException(RbErr.TOO_LARGE, "file is larger than ${MAX_UPLOAD_BYTES / 1024 / 1024} MB")
        return kind
    }

    /** مساحة كافية لإنشاء نسخة جديدة؟ التقدير = أكبر نسخة موجودة أو هامش ثابت، فلا نمنع عند غياب المعلومة. */
    fun hasRoomFor(freeBytes: Long?, estimate: Long): Boolean = freeBytes == null || freeBytes >= estimate

    /** يلخّص ما تفعله الاستعادة لنوع الملف (مفاتيح تُترجَم في الواجهة). */
    fun restoreEffect(kind: RouterFileKind): String = when (kind) {
        RouterFileKind.BINARY -> "restore-binary"   // يستبدل إعدادات الراوتر كلها ثم يعيد التشغيل
        RouterFileKind.SCRIPT -> "restore-script"   // ينفّذ أوامر الملف فوق الإعدادات الحالية (دمج لا استبدال)
    }
}

/** مرتّب العرض: الأحدث أولاً؛ بلا تاريخ في الآخر. */
object RouterBackupListing {
    fun sort(files: List<RouterBackupFile>): List<RouterBackupFile> =
        files.sortedWith(compareByDescending<RouterBackupFile> { it.createdAtSeconds ?: Long.MIN_VALUE }.thenBy { it.name.lowercase() })

    data class Stats(val total: Int, val binary: Int, val script: Int, val totalBytes: Long, val newestSeconds: Long?)

    fun stats(files: List<RouterBackupFile>) = Stats(
        files.size, files.count { it.kind == RouterFileKind.BINARY }, files.count { it.kind == RouterFileKind.SCRIPT },
        files.sumOf { it.sizeBytes ?: 0L }, files.mapNotNull { it.createdAtSeconds }.maxOrNull()
    )
}
