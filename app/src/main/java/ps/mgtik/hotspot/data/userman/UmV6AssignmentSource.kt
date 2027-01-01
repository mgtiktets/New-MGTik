package ps.mgtik.hotspot.data.userman

import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.string

/**
 * مصدر إسنادات المستخدم للباقات في RouterOS v6.
 * الراوتر الفعلي يعرض actual-profile في user، لكنه يرفض console/inspect ولا يثبت قائمة user-profile.
 * profile/profile-limitation يربط Profile بـ Limitation وليس User بـ Profile. لذلك نعيد null بدلاً من تخمين مسار؛
 * المستهلكون يعاملون ذلك كدليل غير متاح؛ لذلك لا يُسمح بالحذف عند غياب دليل الاشتراك، ولا تُختلق حالات انتظار أو انتهاء.
 */
internal object UmV6AssignmentSource {
    private const val MAX_CANDIDATES = 6
    private val USER_KEYS = listOf("user", "username")

    fun invalidate() = Unit

    data class Attribution(val rows: List<JsonObject>, val attributable: Boolean)

    fun attribute(rows: List<JsonObject>, username: String): Attribution {
        var attributable = false
        val mine = rows.filter { row ->
            val owner = USER_KEYS.firstNotNullOfOrNull { key -> row.string(key) }
            if (owner != null) attributable = true
            owner != null && owner.equals(username, ignoreCase = true)
        }
        return Attribution(mine, attributable)
    }

    fun hasProfileField(rows: List<JsonObject>): Boolean = rows.any { !it.string("profile").isNullOrBlank() }

    /** مسارات مرشحة نقية للاختبارات فقط؛ لا تُستخدم لإرسال أوامر إلى الراوتر دون إعلان فعلي موثوق. */
    fun candidatePaths(base: String, userPath: String, baseChildren: List<String>, userChildren: List<String>): List<String> {
        val definitions = setOf("profile", "profile-limitation", "limitation")
        val fromBase = baseChildren.filter { it.contains("profile", true) && it.lowercase() !in definitions }
            .map { "$base/$it" }
        val fromUser = userChildren.filter { it.contains("profile", true) }.map { "$userPath/$it" }
        return (fromBase.sortedBy { if (it.endsWith("/user-profile")) 0 else 1 } + fromUser)
            .distinct().take(MAX_CANDIDATES)
    }

    suspend fun read(
        @Suppress("UNUSED_PARAMETER") api: RouterApi,
        @Suppress("UNUSED_PARAMETER") base: String,
        @Suppress("UNUSED_PARAMETER") userPath: String,
        @Suppress("UNUSED_PARAMETER") username: String
    ): List<JsonObject>? = null

    data class Bulk(
        val byUser: Map<String, List<JsonObject>>,
        val complete: Boolean,
        val sourcePath: String,
        val userField: String
    )

    suspend fun readAll(
        @Suppress("UNUSED_PARAMETER") api: RouterApi,
        @Suppress("UNUSED_PARAMETER") base: String,
        @Suppress("UNUSED_PARAMETER") userPath: String,
        @Suppress("UNUSED_PARAMETER") probeUsers: List<String>
    ): Bulk? = null
}
