package ps.mgtik.hotspot.data.governance

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.governance.config.CaptureReason
import ps.mgtik.hotspot.domain.governance.config.ConfigNormalizer
import ps.mgtik.hotspot.domain.governance.config.ConfigSection
import ps.mgtik.hotspot.domain.governance.config.ConfigSnapshot
import ps.mgtik.hotspot.domain.governance.config.SecretFingerprinter
import ps.mgtik.hotspot.domain.governance.config.SectionId
import ps.mgtik.hotspot.domain.governance.config.SectionStatus
import javax.inject.Inject

/** قراءة فقط: لا يستدعي غير print، قسماً بعد قسم. */
class SnapshotCollector @Inject constructor(
    private val connection: RouterConnectionManager,
    fingerprinter: SecretFingerprinter
) {
    private val normalizer = ConfigNormalizer(fingerprinter)

    suspend fun capture(
        config: RouterConfig,
        reason: CaptureReason,
        sections: Set<SectionId> = SectionId.entries.toSet(),
        now: () -> Long = System::currentTimeMillis
    ): AppResult<ConfigSnapshot> {
        val identity = connection.execute(config) { api ->
            val serial = api.print("/system/routerboard").firstOrNull()?.text("serial-number").orEmpty()
            val version = api.print("/system/resource").firstOrNull()?.text("version").orEmpty()
            serial to version
        }
        val (serial, version) = when (identity) {
            is AppResult.Success -> identity.data
            is AppResult.Error -> return AppResult.Error(identity.error)
            AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Router busy"))
        }
        // لا تُربط لقطة بهوية مجهولة
        if (serial.isBlank()) return AppResult.Error(ApiError.unknownError("Router serial number is unavailable"))

        val result = LinkedHashMap<SectionId, ConfigSection>()
        var offline: String? = null
        for (id in sections.sortedBy { it.ordinal }) {
            val down = offline
            if (down != null) { result[id] = ConfigSection(id, SectionStatus.FAILED, error = down); continue }
            val read = connection.execute(config) { api -> api.print(id.path).map { row -> row.toStrings() } }
            result[id] = when (read) {
                is AppResult.Success -> ConfigSection(id, SectionStatus.CAPTURED, normalizer.normalize(id, read.data))
                is AppResult.Error -> {
                    val message = read.error.message
                    if (ApiError.isRouterConnectivityCode(read.error.code)) offline = message
                    val unsupported = read.error.code == ApiError.CODE_ROUTER_REJECTED && message.contains("no such command", ignoreCase = true)
                    ConfigSection(id, if (unsupported) SectionStatus.UNSUPPORTED else SectionStatus.FAILED, error = message)
                }
                AppResult.Loading -> ConfigSection(id, SectionStatus.FAILED, error = "Router busy")
            }
        }
        return AppResult.Success(ConfigSnapshot(serial, version, now(), reason, sections, result))
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.content
    private fun JsonObject.toStrings(): Map<String, String> =
        entries.associate { (k, v) -> k to ((v as? JsonPrimitive)?.content ?: v.toString()) }
}
