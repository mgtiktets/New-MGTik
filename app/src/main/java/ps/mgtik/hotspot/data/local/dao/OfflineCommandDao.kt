package ps.mgtik.hotspot.data.local.dao

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.OfflineCommandEntity

@Dao
interface OfflineCommandDao {

    @Query("SELECT * FROM offline_command ORDER BY created_at ASC")
    fun getAllCommandsFlow(): Flow<List<OfflineCommandEntity>>

    /** الأوامر القابلة للتنفيذ (لم تستنفد محاولاتها) بترتيب الإنشاء (FIFO). */
    @Query("SELECT * FROM offline_command WHERE attempt_count < :maxAttempts ORDER BY created_at ASC")
    suspend fun getRunnableCommands(maxAttempts: Int): List<OfflineCommandEntity>

    /** فشل نهائي: يرفع العداد للحد الأقصى فلا يُنفَّذ مجدداً، ويحفظ سبب الفشل. */
    @Query("UPDATE offline_command SET attempt_count = :maxAttempts, last_error = :error WHERE command_id = :commandId")
    suspend fun markFailed(commandId: String, maxAttempts: Int, error: String?)

    /** الأوامر التي استنفدت محاولاتها (فشل نهائي) ولا تُنفَّذ تلقائياً؛ لمركز التشخيص في Overview. */
    @Query("SELECT COUNT(*) FROM offline_command WHERE attempt_count >= :maxAttempts")
    fun observeExhaustedCount(maxAttempts: Int): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCommand(command: OfflineCommandEntity)

    @Query("DELETE FROM offline_command WHERE command_id = :commandId")
    suspend fun deleteCommandById(commandId: String)

    @Query("UPDATE offline_command SET attempt_count = attempt_count + 1, last_error = :error WHERE command_id = :commandId")
    suspend fun incrementAttemptCount(commandId: String, error: String?)

    /** يحفظ سبب التأجيل دون استهلاك محاولة (الخدمة غير متاحة أصلاً). */
    @Query("UPDATE offline_command SET last_error = :error WHERE command_id = :commandId")
    suspend fun setLastError(commandId: String, error: String?)

    @Query("DELETE FROM offline_command")
    suspend fun clearAll()
}
