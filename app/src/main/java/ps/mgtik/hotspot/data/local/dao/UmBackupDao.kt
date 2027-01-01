package ps.mgtik.hotspot.data.local.dao

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.UmBackupEntity
import ps.mgtik.hotspot.data.local.entity.UmDbOperationEntity

@Dao
interface UmBackupDao {
    @Query("SELECT * FROM um_backups ORDER BY created_at DESC")
    fun observeAll(): Flow<List<UmBackupEntity>>

    @Query("SELECT * FROM um_backups ORDER BY created_at DESC")
    suspend fun getAll(): List<UmBackupEntity>

    @Query("SELECT * FROM um_backups WHERE id = :id")
    suspend fun getById(id: String): UmBackupEntity?

    @Query("SELECT * FROM um_backups WHERE slot_key = :slotKey LIMIT 1")
    suspend fun findBySlot(slotKey: String): UmBackupEntity?

    /** ABORT: تعارض المفتاح الفريد (الموعد/المعرّف) يرمي SQLiteConstraintException فيُحوَّل إلى false في المستودع. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(e: UmBackupEntity)

    @Update
    suspend fun update(e: UmBackupEntity)

    @Query("DELETE FROM um_backups WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface UmDbOperationDao {
    @Query("SELECT * FROM um_db_operation ORDER BY started_at DESC, id DESC LIMIT :limit")
    fun observe(limit: Int): Flow<List<UmDbOperationEntity>>

    @Insert
    suspend fun insert(e: UmDbOperationEntity): Long

    @Query("UPDATE um_db_operation SET duration_ms = :durationMs, result = :result, error = :error WHERE id = :id")
    suspend fun finish(id: Long, result: String, error: String?, durationMs: Long)

    @Query("UPDATE um_db_operation SET result = 'FAILED', error = 'interrupted (process ended)' WHERE result = 'RUNNING'")
    suspend fun failRunning()

    /** يُبقي آخر [keep] عملية فقط (السجل لا ينمو بلا حد). */
    @Query("DELETE FROM um_db_operation WHERE id NOT IN (SELECT id FROM um_db_operation ORDER BY started_at DESC, id DESC LIMIT :keep)")
    suspend fun trim(keep: Int)
}
