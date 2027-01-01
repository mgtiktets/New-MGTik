package ps.mgtik.hotspot.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.AuditLog
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.usecase.UserAuditFilter

/**
 * IAuditRepository - عقد سجلات التدقيق الهندسي والعملياتي (§10).
 * يضمن تسجيل كافة الإجراءات الحساسة (توليد، حذف، تعديل مالي).
 */
interface IAuditRepository {
    fun getLogs(severity: LogSeverity? = null): Flow<List<AuditLog>>
    /**
     * سجلات التدقيق المتعلقة بمستخدم واحد فقط (الأحدث أولاً، حتى [limit])، بقراءة مرشَّحة لا تحمّل سجل النظام كله.
     * المطابقة بكلمة كاملة لاسم المستخدم وبمعرّف السجل حرفياً ([UserAuditFilter]). الافتراضي يرشّح من القراءة الكاملة؛ التنفيذ الفعلي يرشّح في القاعدة.
     */
    suspend fun getLogsForUser(username: String, recordUuid: String? = null, limit: Int = 50): List<AuditLog> =
        UserAuditFilter.filter(getLogs().first(), username, recordUuid, limit)

    suspend fun logAction(action: String, detail: String, severity: LogSeverity = LogSeverity.INFO): AppResult<Unit>
    suspend fun clearOldLogs(days: Int): AppResult<Unit>

    /** تنظيف آلي آمن عند الإقلاع: سجلات INFO الأقدم من [infoDays] يوماً فقط؛ يعيد عدد المحذوف. */
    suspend fun pruneInfoLogs(infoDays: Int = 90): Int = 0
}
