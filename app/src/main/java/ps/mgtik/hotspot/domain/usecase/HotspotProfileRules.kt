package ps.mgtik.hotspot.domain.usecase

/**
 * قواعد التحقق من نموذج Hotspot User Profile (نقية). تتحقق من الصيغ التي يقبلها RouterOS فقط؛ ما لا يمكن التحقق منه
 * محلياً (مثل وجود address-pool أو صحة سكربت on-login) يتركه للراوتر ويُعرض رفضه كما هو.
 * خصائص Hotspot Profile الأصلية فقط: لا Username Length ولا خيارات توليد هنا (تلك محلية في تبويب Generation).
 */
object HotspotProfileRules {

    enum class Field { NAME, RATE_LIMIT, SHARED_USERS, SESSION_TIMEOUT, IDLE_TIMEOUT, KEEPALIVE_TIMEOUT, STATUS_AUTOREFRESH, MAC_COOKIE_TIMEOUT, ADD_MAC_COOKIE, TRANSPARENT_PROXY }

    enum class Problem { REQUIRED, DUPLICATE, NAME_INVALID, RATE_FORMAT, SHARED_RANGE, TIME_FORMAT, YES_NO }

    const val MAX_NAME = 63
    const val MAX_SHARED_USERS = 1_048_575

    private val TIME = Regex("^(\\d+[wdhms])+$|^\\d{1,3}:\\d{2}:\\d{2}$|^\\d+$")
    private val RATE_PAIR = Regex("^\\d+(\\.\\d+)?[kKmMgG]?(/\\d+(\\.\\d+)?[kKmMgG]?)?$")
    private val RATE_LOOSE = Regex("^[A-Za-z0-9./]+$")

    /** rate-limit بصيغة rx/tx مع burst اختيارياً: أول ثلاثة رموز أزواج سرعة، وحتى ستة رموز. فارغ = بلا تقييد. */
    fun rateLimitOk(v: String): Boolean {
        val t = v.trim()
        if (t.isEmpty()) return true
        val parts = t.split(Regex("\\s+"))
        if (parts.size > 6) return false
        return parts.withIndex().all { (i, p) -> if (i < 3) RATE_PAIR.matches(p) else RATE_LOOSE.matches(p) }
    }

    fun timeOk(v: String, allowNone: Boolean): Boolean {
        val t = v.trim()
        return t.isEmpty() || (allowNone && t.equals("none", true)) || TIME.matches(t)
    }

    fun sharedUsersOk(v: String): Boolean {
        val t = v.trim()
        if (t.isEmpty() || t.equals("unlimited", true)) return true
        val n = t.toLongOrNull() ?: return false
        return n in 1..MAX_SHARED_USERS
    }

    fun yesNoOk(v: String): Boolean = v.trim().let { it.isEmpty() || it == "yes" || it == "no" }

    /** [existingNames] أسماء الـ Profiles الحالية؛ تُفحص للتكرار عند الإنشاء فقط (الاسم لا يُعدَّل). */
    fun validate(values: Map<Field, String>, existingNames: Set<String>, isNew: Boolean): Map<Field, Problem> {
        val out = LinkedHashMap<Field, Problem>()
        fun v(f: Field) = values[f].orEmpty()
        if (isNew) {
            val n = v(Field.NAME).trim()
            when {
                n.isEmpty() -> out[Field.NAME] = Problem.REQUIRED
                n.length > MAX_NAME || n.any { it.isISOControl() } -> out[Field.NAME] = Problem.NAME_INVALID
                existingNames.any { it.equals(n, ignoreCase = true) } -> out[Field.NAME] = Problem.DUPLICATE
            }
        }
        if (!rateLimitOk(v(Field.RATE_LIMIT))) out[Field.RATE_LIMIT] = Problem.RATE_FORMAT
        if (!sharedUsersOk(v(Field.SHARED_USERS))) out[Field.SHARED_USERS] = Problem.SHARED_RANGE
        if (!timeOk(v(Field.SESSION_TIMEOUT), false)) out[Field.SESSION_TIMEOUT] = Problem.TIME_FORMAT
        if (!timeOk(v(Field.IDLE_TIMEOUT), true)) out[Field.IDLE_TIMEOUT] = Problem.TIME_FORMAT
        if (!timeOk(v(Field.KEEPALIVE_TIMEOUT), true)) out[Field.KEEPALIVE_TIMEOUT] = Problem.TIME_FORMAT
        if (!timeOk(v(Field.STATUS_AUTOREFRESH), false)) out[Field.STATUS_AUTOREFRESH] = Problem.TIME_FORMAT
        if (!timeOk(v(Field.MAC_COOKIE_TIMEOUT), false)) out[Field.MAC_COOKIE_TIMEOUT] = Problem.TIME_FORMAT
        if (!yesNoOk(v(Field.ADD_MAC_COOKIE))) out[Field.ADD_MAC_COOKIE] = Problem.YES_NO
        if (!yesNoOk(v(Field.TRANSPARENT_PROXY))) out[Field.TRANSPARENT_PROXY] = Problem.YES_NO
        return out
    }
}
