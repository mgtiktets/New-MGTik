package ps.mgtik.hotspot.data.hotspot

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.data.local.dao.BatchLogDao
import ps.mgtik.hotspot.data.local.entity.BatchEntity
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity
import ps.mgtik.hotspot.domain.generation.GeneratedCredential
import ps.mgtik.hotspot.domain.generation.RunStatus
import javax.inject.Inject
import javax.inject.Singleton

enum class BatchOutcome { SUCCESS, FAILED, INCOMPLETE }

/** يكتب سجل دفعات Hotspot. دفعات User Manager تُكتب مباشرة بصف batch نفسه عبر [ps.mgtik.hotspot.data.generation.RoomRunStore] (لا كتابة مزدوجة). */
@Singleton
class BatchLogRecorder @Inject constructor(private val dao: BatchLogDao) {

    /** قبل أي كتابة على الراوتر؛ فشله يُرمى كي لا تُنشأ دفعة بلا سجل. */
    suspend fun startHotspot(
        batchId: String, kind: String, routerKey: String, rows: List<GeneratedCredential>, attrs: HotspotGenAttrs,
        now: Long = System.currentTimeMillis()
    ) = dao.create(
        BatchEntity(
            batchId = batchId, source = SOURCE_HOTSPOT, kind = kind, profile = attrs.profile, comment = attrs.comment,
            ownerName = null, routerKey = routerKey, server = attrs.server.ifBlank { null },
            limitUptime = attrs.limitUptime.ifBlank { null }, limitBytes = attrs.limitBytesTotal, unitPriceMinor = null,
            requested = rows.size, runStatus = RunStatus.RUNNING.name, error = null, createdAt = now, updatedAt = now
        ),
        rows.mapIndexed { i, c -> BatchItemEntity(batchId, i, c.username, c.password, BatchItemEntity.PENDING, null) }
    )

    suspend fun item(batchId: String, seq: Int, ok: Boolean, error: String?) = quietly {
        dao.setItemStates(batchId, listOf(seq), if (ok) BatchItemEntity.CREATED else BatchItemEntity.FAILED, error)
    }

    suspend fun finish(batchId: String, status: RunStatus, error: String?) = quietly {
        dao.setStatus(batchId, status.name, error, System.currentTimeMillis())
    }

    /** السجل ثانوي بعد بدء التنفيذ: فشل تحديثه لا يوقف الإنشاء (يبقى العنصر «غير مكتمل»). */
    private suspend fun quietly(block: suspend () -> Unit) = withContext(NonCancellable) {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
    }

    companion object {
        const val SOURCE_HOTSPOT = BatchEntity.SOURCE_HOTSPOT
        const val SOURCE_UM = BatchEntity.SOURCE_UM
        const val KIND_GENERATION = "GENERATION"
        const val KIND_CREATE_FORM = "CREATE_FORM"

        fun outcome(requested: Int, created: Int, pending: Int, runStatus: String): BatchOutcome = when {
            created == requested && runStatus != RunStatus.CANCELLED.name -> BatchOutcome.SUCCESS
            created == 0 && (runStatus == RunStatus.FAILED.name || (runStatus == RunStatus.COMPLETED.name && pending == 0)) -> BatchOutcome.FAILED
            else -> BatchOutcome.INCOMPLETE
        }
    }
}
