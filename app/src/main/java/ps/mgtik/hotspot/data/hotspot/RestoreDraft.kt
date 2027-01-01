package ps.mgtik.hotspot.data.hotspot

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity

/** بيانات الاسترجاع القابلة للمراجعة. password = null يعني أن الراوتر لم يُعدها عند الأرشفة. */
data class RestoreDraft(
    val archiveId: String,
    val name: String,
    val password: String?,
    val profile: String,
    val comment: String,
    val limitUptime: String,
    val limitBytesTotal: String,
    val extra: Map<String, String>
) {
    fun toAttrs(): Map<String, String> = (extra + mapOf(
        "name" to name, "profile" to profile, "comment" to comment,
        "limit-uptime" to limitUptime, "limit-bytes-total" to limitBytesTotal
    )).filterValues { it.isNotBlank() } + ("password" to password.orEmpty())

    companion object {
        const val NAME_REQUIRED = "restore: name required"
        const val NAME_EXISTS = "restore: name exists"
        const val PROFILE_MISSING = "restore: profile missing"
        const val PASSWORD_UNAVAILABLE = "restore: password unavailable"
        private val EXTRA_KEYS = listOf("server", "email", "mac-address", "address", "limit-bytes-in", "limit-bytes-out", "disabled")

        fun from(e: HotspotArchiveEntity): RestoreDraft {
            val raw = try { Json.parseToJsonElement(e.userJson).jsonObject } catch (x: Exception) { JsonObject(emptyMap()) }
            val extra = EXTRA_KEYS.mapNotNull { k -> raw.string(k)?.let { k to it } }.toMap().toMutableMap()
            // الراوتر يعيد true/false ويستقبل yes/no
            if (extra.remove("disabled") == "true") extra["disabled"] = "yes"
            return RestoreDraft(
                e.archiveId, e.username, e.password, e.profile.orEmpty(), e.comment.orEmpty(),
                e.limitUptime.orEmpty(), e.limitBytesTotal?.takeIf { it > 0 }?.toString().orEmpty(), extra
            )
        }
    }
}
