package ps.mgtik.hotspot.data.advertising

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.data.local.dao.AdTemplateDao
import ps.mgtik.hotspot.data.local.entity.AdTemplateEntity
import ps.mgtik.hotspot.domain.advertising.AdTemplate
import ps.mgtik.hotspot.domain.advertising.AdTemplateStore
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomAdTemplateStore @Inject constructor(private val dao: AdTemplateDao) : AdTemplateStore {
    override fun observe(): Flow<List<AdTemplate>> = dao.observe().map { rows -> rows.mapNotNull { it.toDomain() } }
    override suspend fun find(id: String): AdTemplate? = dao.find(id)?.toDomain()
    override suspend fun save(t: AdTemplate) = dao.upsert(AdTemplateEntity.from(t))
    override suspend fun delete(id: String) = dao.delete(id)
}
