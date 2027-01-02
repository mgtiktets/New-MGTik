package ps.mgtik.hotspot.data.governance

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.governance.config.CaptureReason
import ps.mgtik.hotspot.domain.governance.config.ConfigSection
import ps.mgtik.hotspot.domain.governance.config.ConfigSnapshot
import ps.mgtik.hotspot.domain.governance.config.SectionId
import ps.mgtik.hotspot.domain.governance.config.SectionStatus
import ps.mgtik.hotspot.ops.core.OpsRedactor
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SnapshotRepository @Inject constructor(
    private val collector: SnapshotCollector,
    private val dao: SnapshotDao
) {
    private val capturing = Mutex()

    /** يلتقط ويحفظ؛ لقطة واحدة في كل مرة. يعيد معرّف اللقطة. */
    suspend fun captureAndSave(config: RouterConfig, reason: CaptureReason, name: String? = null): AppResult<String> = capturing.withLock {
        when (val result = collector.capture(config, reason)) {
            is AppResult.Success -> AppResult.Success(save(result.data, name))
            is AppResult.Error -> result
            AppResult.Loading -> AppResult.Loading
        }
    }

    /** يحفظ لقطة مستوردة بعد تحليل RSC محلياً؛ لا يتصل بالراوتر ولا ينفذ محتواها. */
    suspend fun saveImported(snapshot: ConfigSnapshot, name: String): String =
        withContext(Dispatchers.IO) { save(snapshot, name) }

    suspend fun list(): List<SnapshotEntity> = dao.all()

    suspend fun delete(id: String) = dao.delete(id)

    suspend fun load(id: String): ConfigSnapshot? = withContext(Dispatchers.IO) {
        val header = dao.byId(id) ?: return@withContext null
        val sections = dao.sections(id).mapNotNull { row ->
            val section = sectionOf(row.sectionId) ?: return@mapNotNull null
            section to ConfigSection(section, SectionStatus.valueOf(row.status), SnapshotCodec.decode(row.payload), row.error)
        }.toMap()
        ConfigSnapshot(
            routerId = header.routerId,
            rosVersion = header.rosVersion,
            takenAtMs = header.takenAtMs,
            reason = CaptureReason.valueOf(header.reason),
            requested = header.requested.split(',').mapNotNull(::sectionOf).toSet(),
            sections = sections
        )
    }

    private suspend fun save(snapshot: ConfigSnapshot, name: String?): String = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        dao.insert(
            SnapshotEntity(
                id, snapshot.routerId, snapshot.rosVersion, snapshot.takenAtMs, snapshot.reason.name,
                snapshot.completeness.name, snapshot.requested.joinToString(",") { it.name }, name, null
            ),
            snapshot.sections.values.map {
                SnapshotSectionEntity(id, it.id.name, it.status.name, it.error?.let(OpsRedactor::redact), SnapshotCodec.encode(it.items))
            }
        )
        id
    }

    private fun sectionOf(name: String) = SectionId.entries.firstOrNull { it.name == name }
}
