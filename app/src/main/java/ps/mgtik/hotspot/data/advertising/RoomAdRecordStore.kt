package ps.mgtik.hotspot.data.advertising

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.data.local.dao.AdRecordDao
import ps.mgtik.hotspot.data.local.entity.AdRecordEntity
import ps.mgtik.hotspot.domain.advertising.AdRecordStore
import ps.mgtik.hotspot.domain.advertising.StoredAd
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomAdRecordStore @Inject constructor(private val dao: AdRecordDao) : AdRecordStore {
    override fun observe(routerKey: String): Flow<List<StoredAd>> =
        dao.observe(routerKey).map { rows -> rows.mapNotNull { it.toDomain() } }

    override suspend fun find(routerKey: String, id: String): StoredAd? = dao.find(routerKey, id)?.toDomain()
    override suspend fun save(ad: StoredAd) = dao.upsert(AdRecordEntity.from(ad))
    override suspend fun delete(routerKey: String, id: String) = dao.delete(routerKey, id)
}
