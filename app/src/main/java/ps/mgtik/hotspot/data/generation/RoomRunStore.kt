package ps.mgtik.hotspot.data.generation

import androidx.room.withTransaction
import ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase
import ps.mgtik.hotspot.data.local.dao.GenerationDao
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity
import ps.mgtik.hotspot.data.local.entity.RunRows
import ps.mgtik.hotspot.domain.generation.RunState
import ps.mgtik.hotspot.domain.generation.RunStore
import ps.mgtik.hotspot.domain.generation.StagedVoucher
import ps.mgtik.hotspot.domain.generation.VoucherState
import javax.inject.Inject
import javax.inject.Singleton

/**
 * RoomRunStore - مخزن الساغا الدائم (mgtik_core.db). كل الكتابات (الدفعة + امتداد الساغا + الكروت) في قاعدة واحدة،
 * فلا كتابة مزدوجة ولا سجل ثانٍ يتباعد؛ سجل الدفعات (S21) يقرأ الصفوف نفسها. وعرض التنفيذ (Execution) مشتق من الصف عند الطلب.
 */
@Singleton
class RoomRunStore @Inject constructor(
    private val db: MgtikCoreDatabase,
    private val dao: GenerationDao
) : RunStore {

    override suspend fun load(executionId: String): RunState? = dao.getRun(executionId)?.toState()

    override suspend fun save(state: RunState) = dao.saveRun(RunRows.fromState(state, System.currentTimeMillis()))

    override suspend fun setCancelRequested(executionId: String, requested: Boolean) =
        dao.setCancelRequested(executionId, requested)

    override suspend fun isCancelRequested(executionId: String): Boolean = dao.getCancelRequested(executionId) ?: false

    override suspend fun staged(executionId: String, state: VoucherState?): List<StagedVoucher> =
        (if (state == null) dao.getStaged(executionId) else dao.getStagedByState(executionId, state.name)).map { it.toStaged() }

    override suspend fun insertStaged(vouchers: List<StagedVoucher>) {
        // عقد RunStore: الإدراج كله في معاملة واحدة (انقطاع بين الدفعات الصغيرة لا يترك مجموعة كروت ناقصة).
        // الدفعات الصغيرة لتبقى داخل حد متغيرات SQLite. الصف الأب (batch) محفوظ قبلاً بـ save الأولى في GenerationRepositoryImpl.
        db.withTransaction {
            vouchers.chunked(500).forEach { chunk -> dao.insertStaged(chunk.map(BatchItemEntity::fromStaged)) }
        }
    }

    override suspend fun setVoucherStates(executionId: String, seqs: List<Int>, state: VoucherState, error: String?) {
        // IN (...) محدود بـ 999 متغيراً في SQLite القديم؛ المعاملة الواحدة تمنع حالة نصف مطبَّقة عند الانقطاع
        db.withTransaction {
            seqs.chunked(500).forEach { dao.setStates(executionId, it, state.name, error) }
        }
    }

    override suspend fun counts(executionId: String): Map<VoucherState, Int> =
        dao.counts(executionId).mapNotNull { row ->
            runCatching { VoucherState.valueOf(row.state) }.getOrNull()?.let { it to row.n }
        }.toMap()

    override suspend fun generatedUsernames(): Set<String> =
        dao.generatedUsernames().mapTo(HashSet()) { it.lowercase() }
}
