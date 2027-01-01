package ps.mgtik.hotspot.data.local.dao

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.AuditLogEntity

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_log ORDER BY occurred_at DESC")
    fun getAllLogs(): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_log WHERE severity = :severity ORDER BY occurred_at DESC")
    fun getLogsBySeverity(severity: String): Flow<List<AuditLogEntity>>

    /**
     * سجلات تذكر [username] أو [recordUuid] في تفاصيلها: ترشيح في SQLite نفسه بدل تحميل كل السجل إلى الذاكرة. مجموعة فوقية سخيّة
     * (احتواء نصي، أحرف ASCII دون حساسية) تُصفّى بعدها بدقة الكلمة ([ps.mgtik.hotspot.domain.usecase.UserAuditFilter])؛ الأحدث أولاً، بدفعات ([limit]/[offset]).
     * instr بدل LIKE: لا محارف بدل (% و_) في اسم المستخدم. [recordUuid] فارغ = لا مطابقة بالمعرّف.
     */
    @Query("SELECT * FROM audit_log WHERE instr(lower(detail), lower(:username)) > 0 OR (:recordUuid != '' AND instr(detail, :recordUuid) > 0) ORDER BY occurred_at DESC LIMIT :limit OFFSET :offset")
    suspend fun findForUser(username: String, recordUuid: String, limit: Int, offset: Int): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: AuditLogEntity)

    @Query("DELETE FROM audit_log WHERE occurred_at < :timestamp")
    suspend fun deleteOldLogs(timestamp: Long)

    /** تنظيف تلقائي: سجلات INFO الأقدم فقط. التحذيرات والأخطاء والحرجة سجل إداري مهم ولا تُحذف آلياً. */
    @Query("DELETE FROM audit_log WHERE severity = 'INFO' AND occurred_at < :timestamp")
    suspend fun deleteOldInfoLogs(timestamp: Long): Int

    @Query("DELETE FROM audit_log")
    suspend fun clearAll()
}
