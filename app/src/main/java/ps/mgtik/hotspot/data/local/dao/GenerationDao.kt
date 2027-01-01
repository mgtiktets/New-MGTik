package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.BatchEntity
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity
import ps.mgtik.hotspot.data.local.entity.BatchSagaEntity
import ps.mgtik.hotspot.data.local.entity.RunRows

data class VoucherStateCount(val state: String, val n: Int)

data class FailureReasonRow(val reason: String, val n: Int)

/** ساغا توليد User Manager: batch (مشترك) + batch_saga (امتداد) + batch_item (الكروت). كل الكتابات في قاعدة واحدة وبمعاملة واحدة. */
@Dao
interface GenerationDao {

    // ---- الساغا
    @Transaction
    @Query("SELECT * FROM batch_saga WHERE batch_id = :executionId")
    suspend fun getRun(executionId: String): RunRows?

    @Transaction
    @Query("SELECT * FROM batch_saga WHERE batch_id = :executionId")
    fun observeRun(executionId: String): Flow<RunRows?>

    @Transaction
    @Query("SELECT * FROM batch_saga WHERE cloud_batch_id = :batchId LIMIT 1")
    fun observeRunByBatch(batchId: String): Flow<RunRows?>

    @Transaction
    @Query("SELECT * FROM batch_saga WHERE cloud_batch_id = :batchId LIMIT 1")
    suspend fun getRunByBatch(batchId: String): RunRows?

    @Upsert
    suspend fun upsertBatch(batch: BatchEntity)

    @Upsert
    suspend fun upsertSaga(saga: BatchSagaEntity)

    @Query("SELECT cancel_requested FROM batch_saga WHERE batch_id = :executionId")
    suspend fun getCancelRequested(executionId: String): Boolean?

    @Query("UPDATE batch_saga SET cancel_requested = :requested WHERE batch_id = :executionId")
    suspend fun setCancelRequested(executionId: String, requested: Boolean)

    /** يحفظ الحالة دون المساس بعلم الإلغاء (يملكه setCancelRequested وحده). الأب أولاً ثم الامتداد. */
    @Transaction
    suspend fun saveRun(rows: RunRows) {
        val flag = getCancelRequested(rows.saga.batchId) ?: rows.saga.cancelRequested
        upsertBatch(rows.batch)
        upsertSaga(rows.saga.copy(cancelRequested = flag))
    }

    /** ساغات يجب استئنافها عند الإقلاع: غير النهائية وغير الفاشلة (الفاشلة تنتظر إعادة محاولة المستخدم). */
    @Query("SELECT s.batch_id FROM batch_saga s JOIN batch b ON b.batch_id = s.batch_id WHERE b.run_status IN ('QUEUED', 'RUNNING', 'RETRYING')")
    suspend fun getResumableRunIds(): List<String>

    /** دفعات توليد فاشلة حديثة لم تُستكمل بنجاح لاحقاً (بطاقة «تحتاج انتباهاً» في النظرة العامة). */
    @Query(
        """SELECT COUNT(DISTINCT s.cloud_batch_id) FROM batch_saga s JOIN batch b ON b.batch_id = s.batch_id
           WHERE b.run_status = 'FAILED' AND b.updated_at >= :since
           AND s.cloud_batch_id NOT IN (SELECT s2.cloud_batch_id FROM batch_saga s2 JOIN batch b2 ON b2.batch_id = s2.batch_id WHERE b2.run_status = 'COMPLETED')"""
    )
    fun observeUnresolvedFailedCount(since: Long): Flow<Int>

    // ---- الكروت المجهَّزة (batch_item)
    @Query("SELECT * FROM batch_item WHERE batch_id = :executionId ORDER BY seq")
    suspend fun getStaged(executionId: String): List<BatchItemEntity>

    @Query("SELECT username FROM batch_item")
    suspend fun generatedUsernames(): List<String>

    /** أسماء الكروت التي ما زالت ضمن ساغا توليد محلية غير محسومة؛ تمنع الحذف المتزامن معها. */
    @Query("""SELECT username FROM batch_item WHERE state IN ('PENDING', 'ROUTER_OK') AND batch_id IN
        (SELECT s.batch_id FROM batch_saga s JOIN batch b ON b.batch_id = s.batch_id
         WHERE b.run_status IN ('QUEUED', 'RUNNING', 'RETRYING'))""")
    suspend fun pendingOperationUsernames(): List<String>

    @Transaction
    @Query("SELECT * FROM batch_saga ORDER BY batch_id DESC")
    fun observeAllRuns(): Flow<List<RunRows>>

    @Query("SELECT * FROM batch_item WHERE batch_id = :executionId AND state = :state ORDER BY seq")
    suspend fun getStagedByState(executionId: String, state: String): List<BatchItemEntity>

    @Query("SELECT * FROM batch_item WHERE batch_id = :executionId AND state IN ('ROUTER_OK', 'CLOUD_OK') ORDER BY seq")
    suspend fun getDeliverable(executionId: String): List<BatchItemEntity>

    @Upsert
    suspend fun insertStaged(vouchers: List<BatchItemEntity>)

    @Query("UPDATE batch_item SET state = :state, error = :error WHERE batch_id = :executionId AND seq IN (:seqs)")
    suspend fun setStates(executionId: String, seqs: List<Int>, state: String, error: String?)

    @Query("SELECT state AS state, COUNT(*) AS n FROM batch_item WHERE batch_id = :executionId GROUP BY state")
    suspend fun counts(executionId: String): List<VoucherStateCount>

    /** أسباب رفض الراوتر لكروت دفعة (مجمّعة بالسبب، الأكثر أولاً). */
    @Query("""SELECT COALESCE(error, '') AS reason, COUNT(*) AS n FROM batch_item
              WHERE batch_id = (SELECT batch_id FROM batch_saga WHERE cloud_batch_id = :batchId LIMIT 1)
              AND state = 'ROUTER_FAILED' GROUP BY error ORDER BY n DESC LIMIT 5""")
    fun observeFailureReasonsByBatch(batchId: String): Flow<List<FailureReasonRow>>

    /**
     * إعادة المرفوض للمحاولة. يُستثنى USERNAME_TAKEN: الاسم لحساب غريب على الراوتر فإعادة دفعه تفشل بالنتيجة نفسها دائماً
     * (حلقة فشل بلا فائدة)؛ يبقى مرفوضاً ظاهراً في النتيجة حتى يُقرَّر استبدال الاسم.
     */
    @Query("UPDATE batch_item SET state = 'PENDING', error = NULL WHERE batch_id = :executionId AND state = 'ROUTER_FAILED' AND (error IS NULL OR error != 'ERR_GEN_USERNAME_TAKEN')")
    suspend fun resetFailedVouchers(executionId: String)
}
