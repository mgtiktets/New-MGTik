package ps.mgtik.hotspot.domain.usecase

/**
 * رؤى تشغيلية من بيانات RouterOS المقروءة فعلاً. كل رؤية حقيقة قابلة للتحقق من البيانات نفسها (لا تخمين):
 * تُحسب فقط حين تكون القائمة المعنية محمّلة، ولا تُنتج رؤية عند غياب البيانات.
 */
data class InsightUser(val name: String, val profile: String, val mac: String, val address: String, val limitReached: Boolean)
data class InsightProfile(val name: String, val settings: List<String>)

enum class InsightType { UNKNOWN_PROFILE, LIMIT_REACHED, SHARED_MAC, SHARED_ADDRESS, EMPTY_PROFILE, DUPLICATE_PROFILE }

/** [subjects] = أسماء المستخدمين أو البروفايلات المعنية (لتصفية القائمة عند الضغط). */
data class Insight(val type: InsightType, val subjects: List<String>, val detail: String = "")

object HotspotInsights {
    private val UNBOUND_MAC = setOf("", "00:00:00:00:00:00")
    private val UNBOUND_ADDR = setOf("", "0.0.0.0")

    fun compute(users: List<InsightUser>?, profiles: List<InsightProfile>?): List<Insight> {
        val out = mutableListOf<Insight>()
        if (users != null && profiles != null) {
            val known = profiles.map { it.name.lowercase() }.toSet()
            if (known.isNotEmpty()) {
                users.filter { it.profile.isNotBlank() && it.profile.lowercase() !in known }
                    .takeIf { it.isNotEmpty() }
                    ?.let { out += Insight(InsightType.UNKNOWN_PROFILE, it.map { u -> u.name }, it.map { u -> u.profile }.distinct().joinToString()) }
            }
            val used = users.map { it.profile.lowercase() }.toSet()
            profiles.filter { it.name.lowercase() !in used }.takeIf { it.isNotEmpty() }
                ?.let { out += Insight(InsightType.EMPTY_PROFILE, it.map { p -> p.name }) }
        }
        if (users != null) {
            users.filter { it.limitReached }.takeIf { it.isNotEmpty() }
                ?.let { out += Insight(InsightType.LIMIT_REACHED, it.map { u -> u.name }) }
            groupShared(users, { it.mac.lowercase() }, UNBOUND_MAC).forEach { (k, names) -> out += Insight(InsightType.SHARED_MAC, names, k) }
            groupShared(users, { it.address }, UNBOUND_ADDR).forEach { (k, names) -> out += Insight(InsightType.SHARED_ADDRESS, names, k) }
        }
        if (profiles != null) {
            profiles.groupBy { it.settings }.values.filter { it.size > 1 }
                .forEach { g -> out += Insight(InsightType.DUPLICATE_PROFILE, g.map { it.name }) }
        }
        return out
    }

    private fun groupShared(users: List<InsightUser>, key: (InsightUser) -> String, unbound: Set<String>): List<Pair<String, List<String>>> =
        users.filter { key(it) !in unbound }.groupBy(key).filterValues { it.size > 1 }.map { (k, v) -> k to v.map { it.name } }
}
