package ps.mgtik.hotspot.domain.umengine

enum class ReadStatus { OK, EMPTY_RESULT, QUERY_FAILED, UNSUPPORTED_PROPERTY, PARTIAL_RESULT, ACCOUNTING_NOT_AVAILABLE, CONFLICTING_ASSIGNMENTS }

/** سجل تشخيص لقراءة واحدة: يحوي أسماء الحقول وأعدادها فقط، لا قيم حقول (فلا كلمات مرور ولا shared secrets). */
data class QueryDiagnostic(
    val name: String,
    val path: String,
    val rowCount: Int?,
    val fields: List<String>,
    val readAtMs: Long,
    val status: ReadStatus,
    val failure: String?,
    val complete: Boolean
)

object DataDiagnostics {
    private val SECRET_FIELDS = setOf("password", "shared-secret", "wireless-psk", "private-key", "secret")

    fun ok(name: String, path: String, rowCount: Int, fields: Collection<String>, nowMs: Long, complete: Boolean = true): QueryDiagnostic =
        QueryDiagnostic(
            name, path, rowCount, safeFields(fields), nowMs,
            when { !complete -> ReadStatus.PARTIAL_RESULT; rowCount == 0 -> ReadStatus.EMPTY_RESULT; else -> ReadStatus.OK },
            null, complete
        )

    fun failed(name: String, path: String, message: String?, nowMs: Long): QueryDiagnostic {
        val m = message.orEmpty().lowercase()
        val status = if ("unknown parameter" in m || "unknown property" in m || "no such command" in m || "unrecognized" in m) ReadStatus.UNSUPPORTED_PROPERTY else ReadStatus.QUERY_FAILED
        return QueryDiagnostic(name, path, null, emptyList(), nowMs, status, message?.take(160), complete = false)
    }

    /** الجلسات التاريخية فارغة تماماً مع غياب Stop: على الأرجح Accounting لا يصل، لا «لا اتصالات سابقة». */
    fun accountingSuspect(path: String, nowMs: Long): QueryDiagnostic =
        QueryDiagnostic("accounting", path, 0, emptyList(), nowMs, ReadStatus.ACCOUNTING_NOT_AVAILABLE, null, complete = false)

    fun conflicts(aggregate: UserAggregate, nowMs: Long): QueryDiagnostic? =
        (aggregate.actual as? ActualProfile.Conflict)?.let {
            QueryDiagnostic("assignments", "user-profile", it.assignments.size, emptyList(), nowMs, ReadStatus.CONFLICTING_ASSIGNMENTS, "multiple ACTIVE: " + it.assignments.joinToString { a -> a.profileName }, complete = true)
        }

    private fun safeFields(fields: Collection<String>) = fields.filter { it.lowercase() !in SECRET_FIELDS }.distinct()
}
