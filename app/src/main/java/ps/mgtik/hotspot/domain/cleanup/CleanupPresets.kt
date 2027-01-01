package ps.mgtik.hotspot.domain.cleanup

/** درجة الحساسية: تحدد ترتيب الاقتراحات والتنبيه في خطوة التأكيد. LOW = بيانات تاريخية قلّ أن يُحتاج إليها، HIGH = قد تضم عناصر مقصودة. */
enum class PresetRisk { LOW, MEDIUM, HIGH }

enum class PresetId {
    USERS_EXPIRED_30D, USERS_EXPIRED, USERS_INACTIVE_90D, USERS_UNUSED, USERS_DISABLED,
    SESSIONS_OLD_90D, SESSIONS_OLD_30D, SESSIONS_NO_TRAFFIC, SESSIONS_SHORT, SESSIONS_DUPLICATE,
    HS_EXPIRED, HS_UNUSED, HS_DISABLED,
    LOGS_FULL
}

/**
 * قالب تنظيف جاهز (مدمج في التطبيق، غير قابل للحذف). شروطه تُحمَّل في منشئ المعايير فيعدّلها المستخدم قبل المعاينة.
 * [wholeBuffer] = لا شروط: مسح كامل مخزن السجل. [suggest] = يدخل في الاقتراحات الاستباقية. [minCount] = أدنى عدد لظهوره كاقتراح.
 */
data class CleanupPreset(
    val id: PresetId,
    val target: CleanupTarget,
    val risk: PresetRisk,
    val conditions: List<FilterCondition> = emptyList(),
    val logic: FilterLogic = FilterLogic.AND,
    val suggest: Boolean = false,
    val minCount: Int = 1,
    val wholeBuffer: Boolean = false
) {
    val filter: FilterGroup get() = FilterGroup(logic, conditions)
}

/**
 * مكتبة القوالب الجاهزة. كل شرط فيها يستعمل حقولاً مقروءة فعلاً من الراوتر (انظر [CleanupCompatibility]) ولا يخترع بيانات:
 * مثلاً لا قالب «مستخدمو Hotspot الخاملون» لأن /ip/hotspot/user لا يحمل آخر دخول، ولا «مستخدمون أنشئوا قبل…» لعدم وجود تاريخ إنشاء.
 */
object CleanupPresets {
    private const val DAY = 86_400L

    private fun c(f: CleanupField, op: CleanupOp, v: String) = FilterCondition(f, op, v)

    val all: List<CleanupPreset> = listOf(
        CleanupPreset(PresetId.USERS_EXPIRED_30D, CleanupTarget.USERS, PresetRisk.LOW, suggest = true, conditions = listOf(
            c(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED"), c(CleanupField.USER_LAST_SEEN_AGE, CleanupOp.GT, (30 * DAY).toString()))),
        CleanupPreset(PresetId.USERS_EXPIRED, CleanupTarget.USERS, PresetRisk.MEDIUM, conditions = listOf(
            c(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED"))),
        CleanupPreset(PresetId.USERS_INACTIVE_90D, CleanupTarget.USERS, PresetRisk.MEDIUM, suggest = true, conditions = listOf(
            c(CleanupField.USER_LAST_SEEN_AGE, CleanupOp.GT, (90 * DAY).toString()), c(CleanupField.USER_STATE, CleanupOp.NEQ, "ACTIVE"))),
        CleanupPreset(PresetId.USERS_UNUSED, CleanupTarget.USERS, PresetRisk.HIGH, conditions = listOf(
            c(CleanupField.USER_STATE, CleanupOp.EQ, "UNUSED"))),
        CleanupPreset(PresetId.USERS_DISABLED, CleanupTarget.USERS, PresetRisk.HIGH, conditions = listOf(
            c(CleanupField.USER_STATE, CleanupOp.EQ, "DISABLED"))),

        CleanupPreset(PresetId.SESSIONS_OLD_90D, CleanupTarget.SESSIONS, PresetRisk.LOW, suggest = true, conditions = listOf(
            c(CleanupField.SESSION_STATE, CleanupOp.EQ, "ENDED"), c(CleanupField.SESSION_ENDED_AGE, CleanupOp.GT, (90 * DAY).toString()))),
        CleanupPreset(PresetId.SESSIONS_OLD_30D, CleanupTarget.SESSIONS, PresetRisk.LOW, conditions = listOf(
            c(CleanupField.SESSION_STATE, CleanupOp.EQ, "ENDED"), c(CleanupField.SESSION_ENDED_AGE, CleanupOp.GT, (30 * DAY).toString()))),
        CleanupPreset(PresetId.SESSIONS_NO_TRAFFIC, CleanupTarget.SESSIONS, PresetRisk.LOW, suggest = true, conditions = listOf(
            c(CleanupField.SESSION_STATE, CleanupOp.EQ, "ENDED"), c(CleanupField.SESSION_BYTES, CleanupOp.EQ, "0"))),
        CleanupPreset(PresetId.SESSIONS_SHORT, CleanupTarget.SESSIONS, PresetRisk.LOW, conditions = listOf(
            c(CleanupField.SESSION_STATE, CleanupOp.EQ, "ENDED"), c(CleanupField.SESSION_UPTIME, CleanupOp.LT, "60"))),
        CleanupPreset(PresetId.SESSIONS_DUPLICATE, CleanupTarget.SESSIONS, PresetRisk.LOW, suggest = true, conditions = listOf(
            c(CleanupField.SESSION_DUPLICATE, CleanupOp.EQ, "YES"))),

        CleanupPreset(PresetId.HS_EXPIRED, CleanupTarget.HOTSPOT_USERS, PresetRisk.MEDIUM, suggest = true, conditions = listOf(
            c(CleanupField.HS_USER_STATE, CleanupOp.EQ, "EXPIRED"))),
        CleanupPreset(PresetId.HS_UNUSED, CleanupTarget.HOTSPOT_USERS, PresetRisk.HIGH, conditions = listOf(
            c(CleanupField.HS_USER_STATE, CleanupOp.EQ, "UNUSED"))),
        CleanupPreset(PresetId.HS_DISABLED, CleanupTarget.HOTSPOT_USERS, PresetRisk.HIGH, conditions = listOf(
            c(CleanupField.HS_USER_DISABLED, CleanupOp.EQ, "YES"))),

        CleanupPreset(PresetId.LOGS_FULL, CleanupTarget.ROUTER_LOGS, PresetRisk.MEDIUM, suggest = true, minCount = LOG_SUGGEST_MIN, wholeBuffer = true)
    )

    /** سجل النظام لا يُقترح مسحه إلا إن امتلأ فعلاً (memory-lines الافتراضي في RouterOS = 1000). */
    const val LOG_SUGGEST_MIN = 500

    fun byId(id: PresetId): CleanupPreset = all.first { it.id == id }

    fun forTarget(target: CleanupTarget): List<CleanupPreset> = all.filter { it.target == target }
}

/** اقتراح استباقي: قالب جاهز مع عدد العناصر القابلة للحذف فعلاً الآن (بعد استبعاد المحمي) من إجمالي النوع. */
data class CleanupSuggestion(val preset: CleanupPreset, val count: Int, val total: Int) {
    /** نسبة مئوية صحيحة من إجمالي النوع (0 إن كان الإجمالي صفراً). */
    val percent: Int get() = if (total <= 0) 0 else ((count.toLong() * 100) / total).toInt().coerceIn(0, 100)
}

/** نتيجة فحص ذكي: عدّادات كل القوالب + الإجماليات + الاقتراحات المرتّبة. */
data class CleanupScanResult(
    val totals: Map<CleanupTarget, Int>,
    val presetCounts: Map<PresetId, Int>,
    val suggestions: List<CleanupSuggestion>
)

/** محرك الاقتراحات: نقي. لا يقرأ الراوتر؛ يحسب من مجموعات بيانات قُرئت للتو. */
object CleanupSuggestions {

    /** عدد العناصر القابلة للحذف التي يطابقها القالب (المحمي لا يُحسب). المسح الكامل = كل السطور. */
    fun countFor(preset: CleanupPreset, ds: CleanupDataset): Int =
        if (preset.wholeBuffer) ds.items.size
        else ds.items.count { !it.isProtected && CleanupFilterEngine.matches(it, preset.filter) }

    fun scan(datasets: List<CleanupDataset>): CleanupScanResult {
        val totals = LinkedHashMap<CleanupTarget, Int>()
        val counts = LinkedHashMap<PresetId, Int>()
        val suggestions = ArrayList<CleanupSuggestion>()
        datasets.forEach { ds ->
            totals[ds.target] = ds.items.size
            CleanupPresets.forTarget(ds.target).forEach { p ->
                val n = countFor(p, ds)
                counts[p.id] = n
                if (p.suggest && n > 0 && n >= p.minCount) suggestions += CleanupSuggestion(p, n, ds.items.size)
            }
        }
        // الأقل خطراً أولاً ثم الأكثر عدداً: أول ما يراه المستخدم أسهل تنظيف وأكبر أثر
        suggestions.sortWith(compareBy<CleanupSuggestion>({ it.preset.risk.ordinal }, { -it.count }))
        return CleanupScanResult(totals, counts, suggestions)
    }
}
