package ps.mgtik.hotspot.domain.support

/** مصدر بيانات مستخدم الدعم: User Manager أم Hotspot المحلي. */
enum class SupportUserSource { USER_MANAGER, HOTSPOT }

/**
 * سلوك الضغط على اسم المستخدم في شاشة الدعم.
 * ASK = السلوك الحالي (نافذة بالخيارين دون افتراضي) وهو الافتراضي عند عدم التخصيص.
 */
enum class UsernameTapMode { ASK, ASK_WITH_DEFAULT, DIRECT;
    companion object { fun parse(raw: String?): UsernameTapMode = entries.firstOrNull { it.name == raw } ?: ASK }
}

/** مصدر متغيرات القوالب المرتبطة بالراوتر (كلمة المرور، الباقة، الاستهلاك…). ASK = يُسأل الموظف ولا يُفرض مصدر. */
enum class VariableSourceMode { ASK, USER_MANAGER, HOTSPOT;
    companion object { fun parse(raw: String?): VariableSourceMode = entries.firstOrNull { it.name == raw } ?: ASK }
    fun toSourceOrNull(): SupportUserSource? = when (this) { ASK -> null; USER_MANAGER -> SupportUserSource.USER_MANAGER; HOTSPOT -> SupportUserSource.HOTSPOT }
}

sealed interface TapDecision {
    /** تُعرض النافذة؛ [highlighted] هو الخيار الافتراضي المعلَّم (أو null بلا تمييز). */
    data class Chooser(val highlighted: SupportUserSource?) : TapDecision
    /** تنفيذ مباشر بلا نافذة. */
    data class Direct(val source: SupportUserSource) : TapDecision
}

sealed interface VariableSourceDecision {
    data class Use(val source: SupportUserSource) : VariableSourceDecision
    /** لا اختيار صالح: يُسأل الموظف بين [options] (لا قرار عشوائي). */
    data class Ask(val options: List<SupportUserSource>) : VariableSourceDecision
    /** لا مصدر متاح فعلياً (مثلاً الراوتر غير مضبوط). */
    object NoneAvailable : VariableSourceDecision
}

object SupportBehavior {
    fun resolveTap(mode: UsernameTapMode, default: SupportUserSource): TapDecision = when (mode) {
        UsernameTapMode.ASK -> TapDecision.Chooser(null)
        UsernameTapMode.ASK_WITH_DEFAULT -> TapDecision.Chooser(default)
        UsernameTapMode.DIRECT -> TapDecision.Direct(default)
    }

    /**
     * قرار مصدر المتغيرات: الإعداد يُحترم إن كان مصدره متاحاً. غير ذلك يُسأل الموظف بين المتاح فعلاً.
     * وإن توفّر مصدر واحد فقط فهو الوحيد الممكن (لا تخمين) ويُعلَن للموظف في المعاينة.
     */
    fun resolveVariableSource(setting: VariableSourceMode, available: Set<SupportUserSource>): VariableSourceDecision {
        if (available.isEmpty()) return VariableSourceDecision.NoneAvailable
        setting.toSourceOrNull()?.takeIf { it in available }?.let { return VariableSourceDecision.Use(it) }
        val ordered = SupportUserSource.entries.filter { it in available }
        return if (ordered.size == 1) VariableSourceDecision.Use(ordered.single()) else VariableSourceDecision.Ask(ordered)
    }
}

/** قيم خام قابلة للتحويل لمتغيرات القوالب بصرف النظر عن المصدر (التنسيق يتم لاحقاً بحسب لغة الواجهة). */
data class UserVarData(
    val password: String? = null,
    val profile: String? = null,
    val limitBytes: Long? = null,
    val usedBytes: Long? = null,
    val periodEndEpochSeconds: Long? = null,
    val usedUptimeSeconds: Long? = null
)

object SupportSourceMapper {
    /**
     * Hotspot: لا تاريخ صلاحية (periodEnd = null يبقى null ⇒ المتغير يبقى ناقصاً ويدخله الموظف).
     * الحد الصفري = بلا حدّ فلا يُعرض حجماً؛ كلمة المرور الفارغة = غير معروفة.
     */
    fun fromHotspot(password: String?, profile: String?, limitBytesTotal: Long, bytesIn: Long, bytesOut: Long, uptimeSeconds: Long?) = UserVarData(
        password = password?.takeIf { it.isNotBlank() },
        profile = profile?.takeIf { it.isNotBlank() },
        limitBytes = limitBytesTotal.takeIf { it > 0 },
        usedBytes = (bytesIn + bytesOut).coerceAtLeast(0),
        periodEndEpochSeconds = null,
        usedUptimeSeconds = uptimeSeconds
    )
}
