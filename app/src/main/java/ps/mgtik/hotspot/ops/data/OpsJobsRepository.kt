package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.ops.core.JobBoard
import ps.mgtik.hotspot.ops.core.JobStatus
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsJob
import javax.inject.Inject

/** حالة كل مهمة خلفية، محسوبة من أحداثها المسجّلة (لا حالة موازية تُحفظ). تُعاد الحسبة مع كل حدث جديد وكل دقيقة من المشترك. */
class OpsJobsRepository @Inject constructor(private val dao: OpsEventDao) {
    fun board(nowMs: () -> Long = System::currentTimeMillis): Flow<List<JobStatus>> =
        combine(OpsJob.entries.map { j -> dao.observeByOperation(j.operation, HISTORY).map { l -> l.map { it.toModel() } } }) { lists: Array<List<OpsEvent>> ->
            val now = nowMs()
            OpsJob.entries.mapIndexed { i, j -> JobBoard.summarize(j, lists[i], now) }
        }

    private companion object { const val HISTORY = 30 }
}
