package ps.mgtik.hotspot.data.usage

import ps.mgtik.hotspot.data.local.dao.UsageDao
import ps.mgtik.hotspot.data.local.entity.UsageCheckpointEntity
import ps.mgtik.hotspot.data.local.entity.UsageStateEntity
import ps.mgtik.hotspot.domain.usage.BucketIncrement
import ps.mgtik.hotspot.domain.usage.Checkpoint
import ps.mgtik.hotspot.domain.usage.UsageState
import ps.mgtik.hotspot.domain.usage.UsageStore
import javax.inject.Inject
import javax.inject.Singleton

/** تنفيذ [UsageStore] على Room: كل [apply] معاملة واحدة، فانقطاع العملية لا يترك حالة نصف مطبَّقة. */
@Singleton
class RoomUsageStore @Inject constructor(private val dao: UsageDao) : UsageStore {
    override suspend fun checkpoints(): Map<String, Checkpoint> =
        dao.checkpoints().associate { it.sessionKey to it.toDomain() }

    override suspend fun state(): UsageState? = dao.state()?.toDomain()

    override suspend fun apply(
        checkpoints: List<Checkpoint>,
        increments: List<BucketIncrement>,
        state: UsageState,
        hourCutoffEpochSec: Long,
        dayCutoff: Long,
        checkpointCutoffMs: Long
    ) = dao.applyCollection(
        checkpoints.map(UsageCheckpointEntity::from), increments, UsageStateEntity.from(state),
        hourCutoffEpochSec, dayCutoff, checkpointCutoffMs
    )
}
