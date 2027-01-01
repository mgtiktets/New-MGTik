package ps.mgtik.hotspot.domain.generation

/**
 * فحص ما قبل التوليد (نقي): يقارن الخيارات بما قُرئ فعلاً من الراوتر ويُخرج تنبيهات مبنية على وقائع فقط.
 * BLOCK يعطّل التنفيذ لأن الراوتر سيرفضه حتماً؛ WARN تنبيه لا يمنع. ما لم يُحمَّل من الراوتر لا يُفحص (null) ولا يُخمَّن.
 */
object GenerationPreflight {

    enum class Severity { BLOCK, WARN }
    enum class Code { PROFILE_UNKNOWN, SERVER_UNKNOWN, PREFIX_IN_USE, PASSWORD_SAME_AS_USERNAME, FIXED_PASSWORD_MANY, LARGE_BATCH }

    data class Advisory(val code: Code, val severity: Severity, val arg: String? = null, val number: Int = 0)

    const val FIXED_PASSWORD_WARN_FROM = 20
    const val LARGE_BATCH_FROM = 500

    /**
     * [knownProfiles]/[knownServers]/[existingNames]: null أو فارغة = لم تُقرأ بعد فلا يُفحص مقابلها.
     * يُستدعى على خطة صالحة؛ بلا خطة صالحة لا تنبيهات (الأخطاء المباشرة تتكفل بها الحقول).
     */
    fun check(
        o: HotspotGenerationPlanner.Options, plan: HotspotGenerationPlanner.Plan?,
        knownProfiles: Set<String>?, knownServers: Set<String>?, existingNames: Collection<String>?
    ): List<Advisory> {
        if (plan == null || !plan.valid) return emptyList()
        val out = ArrayList<Advisory>()
        if (!knownProfiles.isNullOrEmpty() && o.profile !in knownProfiles) out += Advisory(Code.PROFILE_UNKNOWN, Severity.BLOCK, o.profile)
        if (o.server.isNotBlank() && !knownServers.isNullOrEmpty() && o.server !in knownServers) out += Advisory(Code.SERVER_UNKNOWN, Severity.BLOCK, o.server)
        if (o.prefix.isNotBlank() && !existingNames.isNullOrEmpty()) {
            val p = o.prefix.lowercase()
            val n = existingNames.count { it.lowercase().startsWith(p) }
            if (n > 0) out += Advisory(Code.PREFIX_IN_USE, Severity.WARN, o.prefix, n)
        }
        when (o.passwordMode) {
            HotspotGenerationPlanner.PasswordMode.SAME_AS_USERNAME -> out += Advisory(Code.PASSWORD_SAME_AS_USERNAME, Severity.WARN)
            HotspotGenerationPlanner.PasswordMode.FIXED ->
                if (plan.credentials.size >= FIXED_PASSWORD_WARN_FROM) out += Advisory(Code.FIXED_PASSWORD_MANY, Severity.WARN, number = plan.credentials.size)
            HotspotGenerationPlanner.PasswordMode.RANDOM -> Unit
        }
        if (plan.credentials.size >= LARGE_BATCH_FROM) out += Advisory(Code.LARGE_BATCH, Severity.WARN, number = plan.credentials.size)
        return out
    }

    fun blocked(advisories: List<Advisory>): Boolean = advisories.any { it.severity == Severity.BLOCK }
}
