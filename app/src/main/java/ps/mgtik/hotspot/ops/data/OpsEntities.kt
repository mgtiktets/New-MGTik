package ps.mgtik.hotspot.ops.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.core.approxBytes
import ps.mgtik.hotspot.ops.diagnostics.IssueCategory
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary
import ps.mgtik.hotspot.ops.diagnostics.IssueTimelineEntry

/** حدث تشغيلي. الخطورة مخزّنة كرقم (ترتيب [OpsSeverity]) لتعمل مقارنات النطاق في SQL. لا يُحدَّث الصف بعد إدراجه. */
@Entity(
    tableName = "ops_events",
    indices = [
        Index("timestamp_ms"),
        Index(value = ["severity", "timestamp_ms"]),
        Index("correlation_id"),
        Index(value = ["source", "timestamp_ms"]),
        Index("fingerprint")
    ]
)
data class OpsEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "timestamp_ms") val timestampMs: Long,
    val source: String,
    val kind: String,
    val severity: Int,
    val status: String,
    @ColumnInfo(name = "correlation_id") val correlationId: String?,
    val operation: String,
    val module: String?,
    val target: String?,
    val transport: String?,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
    val attempts: Int,
    @ColumnInfo(name = "request_body") val requestBody: String?,
    @ColumnInfo(name = "response_body") val responseBody: String?,
    @ColumnInfo(name = "error_code") val errorCode: String?,
    @ColumnInfo(name = "error_message") val errorMessage: String?,
    @ColumnInfo(name = "stack_trace") val stackTrace: String?,
    @ColumnInfo(name = "app_version") val appVersion: String?,
    /** حجم تقريبي بالبايت لحساب سقف التخزين. */
    @ColumnInfo(name = "size_bytes") val sizeBytes: Int,
    /** بصمة تجميع المشكلة (v2)؛ null لما ليس خطأً. */
    val fingerprint: String? = null
)

fun OpsEvent.toEntity() = OpsEventEntity(
    id = 0, timestampMs = timestampMs, source = source.name, kind = kind.name, severity = severity.ordinal, status = status.name,
    correlationId = correlationId, operation = operation, module = module, target = target, transport = transport,
    durationMs = durationMs, attempts = attempts, requestBody = requestBody, responseBody = responseBody, errorCode = errorCode,
    errorMessage = errorMessage, stackTrace = stackTrace, appVersion = appVersion, sizeBytes = approxBytes(), fingerprint = fingerprint
)

fun OpsEventEntity.toModel() = OpsEvent(
    id = id, timestampMs = timestampMs,
    source = runCatching { OpsSource.valueOf(source) }.getOrDefault(OpsSource.APP),
    kind = runCatching { OpsKind.valueOf(kind) }.getOrDefault(OpsKind.EVENT),
    severity = OpsSeverity.entries.getOrElse(severity) { OpsSeverity.INFO },
    status = runCatching { OpsStatus.valueOf(status) }.getOrDefault(OpsStatus.NONE),
    correlationId = correlationId, operation = operation, module = module, target = target, transport = transport,
    durationMs = durationMs, attempts = attempts, requestBody = requestBody, responseBody = responseBody, errorCode = errorCode,
    errorMessage = errorMessage, stackTrace = stackTrace, appVersion = appVersion, fingerprint = fingerprint
)

/**
 * سجل تنفيذ Terminal: المصدر الوحيد لـ «ما الذي نفّذته وماذا عاد». الأمر والنتيجة منقّيان من الأسرار قبل الحفظ.
 * أحداث OPS (ops_events) تحمل بيانات وصفية فقط (الحالة والمدة والرمز) وتربط بهذا السجل عبر [correlationId]، فلا نص أمر ولا نتيجة مكرّران.
 */
@Entity(tableName = "terminal_history", indices = [Index("started_at"), Index("correlation_id")])
data class TerminalHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val command: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    val status: String,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
    @ColumnInfo(name = "correlation_id") val correlationId: String? = null,
    /** أوامر الدفعة الواحدة تشترك فيه. */
    @ColumnInfo(name = "batch_id") val batchId: String? = null,
    val message: String? = null,
    @ColumnInfo(name = "error_code") val errorCode: String? = null,
    val transport: String? = null,
    val affected: Int? = null,
    val total: Int? = null,
    /** عناصر العملية الجماعية المرفوضة: سطر لكل عنصر `ref TAB message`. */
    val failures: String? = null,
    /** نص النتيجة (منقّى ومقتطع)؛ null = لا نتيجة أو أُسقطت لتوفير المساحة. */
    val output: String? = null,
    @ColumnInfo(name = "output_truncated") val outputTruncated: Boolean? = null
)

/** صف قائمة السجل: كل أعمدة [TerminalHistoryEntity] عدا النتيجة نفسها (ثقيلة)، مع علم وجودها. */
data class TerminalHistoryRow(
    val id: Long,
    val command: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    val status: String,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
    @ColumnInfo(name = "correlation_id") val correlationId: String?,
    @ColumnInfo(name = "batch_id") val batchId: String?,
    val message: String?,
    @ColumnInfo(name = "error_code") val errorCode: String?,
    val transport: String?,
    val affected: Int?,
    val total: Int?,
    val failures: String?,
    @ColumnInfo(name = "output_truncated") val outputTruncated: Boolean?,
    @ColumnInfo(name = "has_output") val hasOutput: Boolean
)

/** مفضلة وقوالب المستخدم الخاصة (نص منقّى من الأسرار عند الحفظ). */
@Entity(tableName = "terminal_snippets")
data class TerminalSnippetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    @ColumnInfo(name = "created_at") val createdAt: Long
)

// ───────────── المشكلات المجمَّعة (v2) ─────────────

/** ملخص مشكلة (بصمة واحدة). الأحداث نفسها تبقى في ops_events بلا تعديل؛ هذا الجدول ملخص يُحدَّث. */
@Entity(
    tableName = "ops_issues",
    indices = [Index(value = ["status", "last_seen_ms"]), Index("last_seen_ms")]
)
data class IssueEntity(
    @PrimaryKey val fingerprint: String,
    val title: String,
    val category: String,
    val severity: Int,
    val source: String,
    @ColumnInfo(name = "first_seen_ms") val firstSeenMs: Long,
    @ColumnInfo(name = "last_seen_ms") val lastSeenMs: Long,
    val occurrences: Int,
    val status: String,
    @ColumnInfo(name = "last_message") val lastMessage: String?,
    @ColumnInfo(name = "status_changed_ms") val statusChangedMs: Long,
    val note: String?
)

/** عدد حدوث المشكلة لكل إصدار تطبيق (للمقارنة بين الإصدارات). */
@Entity(tableName = "ops_issue_versions", primaryKeys = ["fingerprint", "app_version"])
data class IssueVersionEntity(
    val fingerprint: String,
    @ColumnInfo(name = "app_version") val appVersion: String,
    val count: Int
)

@Entity(tableName = "ops_issue_timeline", indices = [Index("fingerprint")])
data class IssueTimelineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fingerprint: String,
    @ColumnInfo(name = "timestamp_ms") val timestampMs: Long,
    @ColumnInfo(name = "from_status") val fromStatus: String?,
    @ColumnInfo(name = "to_status") val toStatus: String,
    val reason: String
)

fun IssueSummary.toEntity() = IssueEntity(
    fingerprint, title, category.name, severity.ordinal, source.name, firstSeenMs, lastSeenMs, occurrences, status.name, lastMessage, statusChangedMs, note
)

fun IssueEntity.toModel() = IssueSummary(
    fingerprint = fingerprint, title = title,
    category = runCatching { IssueCategory.valueOf(category) }.getOrDefault(IssueCategory.APP_ERROR),
    severity = OpsSeverity.entries.getOrElse(severity) { OpsSeverity.ERROR },
    source = runCatching { OpsSource.valueOf(source) }.getOrDefault(OpsSource.APP),
    firstSeenMs = firstSeenMs, lastSeenMs = lastSeenMs, occurrences = occurrences,
    status = runCatching { IssueStatus.valueOf(status) }.getOrDefault(IssueStatus.NEW),
    lastMessage = lastMessage, statusChangedMs = statusChangedMs, note = note
)

fun IssueTimelineEntry.toEntity() = IssueTimelineEntity(0, fingerprint, timestampMs, from?.name, to.name, reason)
fun IssueTimelineEntity.toModel() = IssueTimelineEntry(
    fingerprint, timestampMs, fromStatus?.let { f -> runCatching { IssueStatus.valueOf(f) }.getOrNull() },
    runCatching { IssueStatus.valueOf(toStatus) }.getOrDefault(IssueStatus.NEW), reason
)

/** أوامر/Runbooks القراءة المجدولة (نص نهائي بلا متغيرات). النتيجة الأخيرة تُحفظ هنا لا في سجل Terminal (انظر ScheduleExecution). */
@Entity(tableName = "terminal_schedules")
data class TerminalScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    @ColumnInfo(name = "interval_min") val intervalMin: Int,
    val enabled: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_run_at") val lastRunAt: Long? = null,
    @ColumnInfo(name = "last_status") val lastStatus: String? = null,
    @ColumnInfo(name = "last_message") val lastMessage: String? = null,
    @ColumnInfo(name = "last_output") val lastOutput: String? = null,
    @ColumnInfo(name = "disabled_reason") val disabledReason: String? = null
)
