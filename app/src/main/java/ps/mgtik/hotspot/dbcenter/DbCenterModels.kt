package ps.mgtik.hotspot.dbcenter

import java.io.File

/**
 * مركز قاعدة البيانات المحلية — النماذج المشتركة.
 *
 * القواعد الفعلية في المشروع (ثلاث لا اثنتان، تحقق من الكود):
 *  - [DbId.CACHE]  = MgtikDatabase        → mgtik_local_cache.db : مرايا قابلة لإعادة البناء من السحابة/الراوتر.
 *  - [DbId.CORE]   = MgtikCoreDatabase    → mgtik_core.db        : القاعدة الدائمة (كانت MgtikArchiveDatabase / mgtik_archive.db قبل إعادة التصميم).
 *  - [DbId.OPS]    = MgtikOpsDatabase     → mgtik_ops.db         : تشخيص/Terminal/مشكلات، حمل كتابة مرتفع وسياسة احتفاظ خاصة.
 */
enum class DbId(val fileName: String, val rebuildable: Boolean) {
    CACHE("mgtik_local_cache.db", rebuildable = true),
    CORE("mgtik_core.db", rebuildable = false),
    OPS("mgtik_ops.db", rebuildable = false),
    NETWORK("mgtik_network.db", rebuildable = false),
    TETHERING("mgtik_tethering.db", rebuildable = false),
    ACCESS("mgtik_access.db", rebuildable = false);

    companion object {
        fun fromFileName(name: String): DbId? = entries.firstOrNull { it.fileName == name }
    }
}

/** ما الذي تمثّله بيانات الجدول؟ يحدد ما يجوز فعله بها. */
enum class DataClass {
    /** مرآة لمصدر خارجي (سحابة/راوتر): الحذف آمن لأنها تُعاد من المصدر. */
    REBUILDABLE_MIRROR,
    /** سجلات/أحداث مؤقتة بطبيعتها: تخضع لسياسة احتفاظ زمنية. */
    TRANSIENT_LOG,
    /** تاريخ عمليات مفيد للتدقيق لكنه ليس مصدر حقيقة (دفعات منتهية، عمليات نسخ…). */
    OPERATIONAL_HISTORY,
    /** عمل معلّق/حالة جارية: لا يُمس أبداً بالتنظيف التلقائي. */
    PENDING_WORK,
    /** بيانات لا يمكن تعويضها (أرشيف، عملاء، قوالب ردود…): محمية بالكامل من التنظيف. */
    IRREPLACEABLE
}

enum class Protection {
    /** لا يظهر في أي قالب تنظيف ولا يُقبل حذف انتقائي منه. */
    PROTECTED,
    /** يُنظَّف بشروط صريحة فقط (حالات نهائية/مقروءة/غير حرجة). */
    GUARDED,
    /** يُنظَّف بالزمن وحده. */
    FREE
}

/** نص بلغتين (الكتالوج بيانات ثابتة؛ واجهة المستخدم تختار حسب لغة الجهاز). */
data class LText(val ar: String, val en: String) {
    fun pick(isArabic: Boolean): String = if (isArabic) ar else en
}

enum class Severity { INFO, WARNING, CRITICAL }

/** وحدة قياس الزمن في عمود الجدول (الكتالوج يعرفها بدقة لأن المشروع يخلطها). */
enum class TimeUnit { MILLIS, EPOCH_SECONDS, DAY_NUMBER }

// ───────────────────────── مخزون القواعد (قراءة فعلية من SQLite) ─────────────────────────

data class TableStat(
    val db: DbId,
    val table: String,
    val rows: Long,
    /** حجم تقديري/فعلي بالبايت. [sizeExact] = جاء من dbstat؛ وإلا تقدير بأخذ عينة. */
    val bytes: Long,
    val sizeExact: Boolean,
    val indexBytes: Long,
    val inCatalog: Boolean
)

data class DbStat(
    val db: DbId,
    val fileBytes: Long,
    val walBytes: Long,
    val pageSize: Int,
    val pageCount: Long,
    val freePages: Long,
    val userVersion: Int,
    val journalMode: String,
    val tables: List<TableStat>
) {
    val freeBytes: Long get() = freePages * pageSize
    val totalBytes: Long get() = fileBytes + walBytes
    val fragmentation: Double get() = if (pageCount == 0L) 0.0 else freePages.toDouble() / pageCount
    val totalRows: Long get() = tables.sumOf { it.rows }
}

// ───────────────────────── النتائج التحليلية ─────────────────────────

enum class FindingKind {
    EXPIRED_TRANSIENT, OVER_RETENTION, DUPLICATE, ORPHAN, LARGE_TABLE, UNUSED_ACCUMULATION,
    INDEX_OPPORTUNITY, INTEGRITY, FRAGMENTATION, WAL_SIZE, SCHEMA_DRIFT, NO_BACKUP, STALE_BACKUP, UNKNOWN_TABLE
}

/**
 * نتيجة تحليل واحدة. كل نتيجة تشرح **لماذا** صُنّف العنصر هكذا ([reason]) و**ما المتوقع** من معالجته ([expected]).
 * [cleanupRuleId] يربطها بقالب تنظيف قابل للمعاينة إن وُجد؛ بدونه تبقى توصية للقراءة أو للصيانة.
 */
data class Finding(
    val id: String,
    val db: DbId,
    val table: String?,
    val kind: FindingKind,
    val severity: Severity,
    val title: LText,
    val reason: LText,
    val expected: LText,
    val affectedRows: Long = 0,
    val reclaimableBytes: Long = 0,
    val cleanupRuleId: String? = null,
    val maintenanceAction: MaintenanceAction? = null
)

enum class MaintenanceAction { QUICK_CHECK, FULL_INTEGRITY_CHECK, WAL_CHECKPOINT, ANALYZE, REINDEX, VACUUM, CREATE_BACKUP }

enum class HealthLevel { GOOD, ATTENTION, CRITICAL }

data class HealthReport(
    val level: HealthLevel,
    /** 0..100، تقدير مركّب يُشرح في الواجهة (لا رقم سحري: كل خصم له نتيجة مقابلة). */
    val score: Int,
    val findings: List<Finding>
) {
    val reclaimableBytes: Long get() = findings.filter { it.cleanupRuleId != null }.sumOf { it.reclaimableBytes }
}

// ───────────────────────── التنظيف ─────────────────────────

data class CleanupPreview(
    val ruleId: String,
    val db: DbId,
    val table: String,
    val cutoff: Long?,
    val retentionDays: Int?,
    val rows: Long,
    val estimatedBytes: Long,
    /** عدد العينات (أمثلة) للمعاينة قبل الحذف: أقدم السجلات المستهدفة. */
    val sample: List<Map<String, String>>,
    val blockedReason: LText? = null
)

data class CleanupResult(
    val ruleId: String,
    val db: DbId,
    val table: String,
    val deletedRows: Long,
    val bytesBefore: Long,
    val bytesAfter: Long,
    val durationMs: Long,
    val safetyBackupId: String?,
    val warnings: List<String> = emptyList()
)

// ───────────────────────── النسخ الاحتياطي والاستعادة ─────────────────────────

enum class BackupKind { FULL, SELECTIVE, SAFETY_BEFORE_RESTORE, SAFETY_BEFORE_CLEANUP }

enum class BackupHealth { UNVERIFIED, VERIFIED, CORRUPT, MISSING_FILE }

/** وصف نسخة محلية (يُحفظ كـ manifest JSON بجوار الملف المشفّر). */
data class LocalBackupRecord(
    val id: String,
    val db: DbId,
    val kind: BackupKind,
    val createdAt: Long,
    val tables: List<String>,
    val rowsByTable: Map<String, Long>,
    val sizeBytes: Long,
    val plainBytes: Long,
    val sha256: String,
    val schemaVersion: Int,
    val identityHash: String?,
    val appVersion: String,
    val health: BackupHealth,
    val verifiedAt: Long?,
    val note: String? = null
) {
    val totalRows: Long get() = rowsByTable.values.sum()
    val isFull: Boolean get() = kind != BackupKind.SELECTIVE
}

data class RestoreTableImpact(
    val table: String,
    val currentRows: Long,
    val backupRows: Long,
    val schemaCompatible: Boolean,
    val reason: LText? = null
)

data class RestorePlan(
    val backup: LocalBackupRecord,
    val tables: List<RestoreTableImpact>,
    val blockers: List<LText>,
    val warnings: List<LText>
) {
    val canRestore: Boolean get() = blockers.isEmpty() && tables.any { it.schemaCompatible }
}

data class RestoreResult(
    val db: DbId,
    val restoredTables: List<String>,
    val rowsRestored: Long,
    val safetyBackupId: String,
    val integrityOk: Boolean,
    val foreignKeysOk: Boolean,
    val durationMs: Long
)

// ───────────────────────── التصدير ─────────────────────────

enum class ExportFormat(val ext: String, val mime: String) {
    JSON("json", "application/json"), CSV("csv", "text/csv"), SQL("sql", "application/sql")
}

data class ExportRequest(
    val db: DbId,
    val tables: List<String>,
    val format: ExportFormat,
    /** تصفية زمنية اختيارية على عمود زمن الجدول المعروف في الكتالوج. */
    val sinceMillis: Long? = null,
    val includeSensitive: Boolean = false
)

data class ExportPreview(
    val request: ExportRequest,
    val rowsByTable: Map<String, Long>,
    val estimatedBytes: Long,
    val sensitiveColumns: Map<String, List<String>>,
    val suggestedFileName: String,
    val notes: List<LText> = emptyList()
)

data class ExportResult(val file: File, val rows: Long, val bytes: Long, val format: ExportFormat)

// ───────────────────────── الصيانة ─────────────────────────

data class MaintenanceOutcome(
    val action: MaintenanceAction,
    val db: DbId,
    val ok: Boolean,
    val bytesBefore: Long,
    val bytesAfter: Long,
    val durationMs: Long,
    val detail: String
) { val savedBytes: Long get() = (bytesBefore - bytesAfter).coerceAtLeast(0) }

// ───────────────────────── سجل النشاط ─────────────────────────

enum class ActivityType { CLEANUP, BACKUP, RESTORE, EXPORT, IMPORT, INTEGRITY_CHECK, MAINTENANCE, BACKUP_VERIFY, BACKUP_DELETE, ANALYSIS }
enum class ActivityResult { SUCCESS, WARNING, FAILED, CANCELLED, INTERRUPTED }

data class ActivityEntry(
    val id: String,
    val type: ActivityType,
    val db: DbId?,
    val startedAt: Long,
    val durationMs: Long,
    val result: ActivityResult,
    val title: String,
    val bytesBefore: Long?,
    val bytesAfter: Long?,
    val rowsAffected: Long?,
    val freedBytes: Long?,
    val detail: String?
)
