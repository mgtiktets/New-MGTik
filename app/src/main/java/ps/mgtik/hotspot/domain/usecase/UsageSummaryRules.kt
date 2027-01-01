package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.RouterUserSnapshot

/**
 * عدّاد استهلاك واحد جاهز للعرض. null في أي حقل = غير معروف/غير مضبوط (لا أصفار مختلقة):
 * - [limit] null = الباقة بلا حد (أو لم يُقرأ)، و[used] null = لم تُقرأ العدّادات.
 * - [remaining] = الحد − المستهلك دون أن ينزل تحت الصفر، ويُحسب فقط حين يُعرف الاثنان.
 * - [percent] 0..100 نسبة المستهلك من الحد، ولا يصل 100 إلا عند الاستنفاد فعلاً (لا تقريب لأعلى يُظهر 100% والمتبقي موجود).
 */
data class UsageMeter(
    val used: Long?,
    val limit: Long?,
    val remaining: Long?,
    val percent: Int?,
    val exhausted: Boolean
)

/** مستوى الاستهلاك للتلوين: عادي < 75% ≤ تحذير < 90% ≤ حرج (الاستنفاد = حرج). */
enum class UsageLevel { NORMAL, WARNING, CRITICAL }

/**
 * ملخص «المستهلك / المتبقي / الحد» لباقة المستخدم من لقطة الراوتر. كل الأرقام لفترة الباقة الحالية
 * (لا الإجمالي التاريخي)، والمتبقي مأخوذ من [UserAccessRules] نفسها التي تقرر المنع فلا يختلف الرقم عن حالة المستخدم.
 */
object UsageSummaryRules {

    fun data(s: RouterUserSnapshot): UsageMeter = build(s.usedBytes, s.limitTransferBytes, UserAccessRules.remainingBytes(s))

    fun time(s: RouterUserSnapshot): UsageMeter = build(s.usedUptimeSeconds, s.limitUptimeSeconds, UserAccessRules.remainingUptimeSeconds(s))

    fun download(s: RouterUserSnapshot): UsageMeter = build(s.usedDownloadBytes, s.limitDownloadBytes, UserAccessRules.remainingDownloadBytes(s))

    fun upload(s: RouterUserSnapshot): UsageMeter = build(s.usedUploadBytes, s.limitUploadBytes, UserAccessRules.remainingUploadBytes(s))

    const val WARNING_PERCENT = 75
    const val CRITICAL_PERCENT = 90

    /** null = بلا حد أو غير مقروء (لا لون إنذار مختلق). */
    fun level(m: UsageMeter): UsageLevel? {
        val p = m.percent ?: return null
        return when {
            m.exhausted || p >= CRITICAL_PERCENT -> UsageLevel.CRITICAL
            p >= WARNING_PERCENT -> UsageLevel.WARNING
            else -> UsageLevel.NORMAL
        }
    }

    /** اتجاه الحد الذي يحكم دائرة البيانات: الإجمالي أو التحميل أو الرفع. */
    enum class DataDirection { TOTAL, DOWNLOAD, UPLOAD }

    /** [meter] = العدّاد الأضيق، و[direction] = أي حد يحكمه. */
    data class BindingData(val meter: UsageMeter, val direction: DataDirection)

    /**
     * عدّاد البيانات الذي يحكم الدائرة. الباقة قد تحدّ الإجمالي أو التحميل أو الرفع كلاً على حدة؛ الدائرة التي تقرأ حد الإجمالي وحده
     * تقول «غير محدد» لباقة حدّها التحميل فقط. لذا: بين الحدود الموجودة يُختار الأقرب للنفاد (المستنفد أولاً ثم الأعلى نسبة)،
     * وعند التعادل يُفضَّل الإجمالي. بلا أي حد ⇒ عدّاد الإجمالي (بلا حد).
     */
    fun bindingData(s: RouterUserSnapshot): BindingData {
        val candidates = listOf(
            BindingData(data(s), DataDirection.TOTAL),
            BindingData(download(s), DataDirection.DOWNLOAD),
            BindingData(upload(s), DataDirection.UPLOAD)
        ).filter { it.meter.limit != null }
        if (candidates.isEmpty()) return BindingData(data(s), DataDirection.TOTAL)
        return candidates.maxWith(
            compareBy<BindingData>({ it.meter.exhausted }, { it.meter.percent ?: -1 }, { it.direction == DataDirection.TOTAL })
        )
    }

    /** الحالة العامة للباقة لشارة واحدة: أسوأ ما بين الصلاحية والبيانات والوقت. */
    enum class PackageHealth { UNKNOWN, NOT_STARTED, HEALTHY, WARNING, CRITICAL, EXHAUSTED, EXPIRED }

    /**
     * [validity] المنتهية ⇒ EXPIRED؛ حد مستنفد (إجمالي/تحميل/رفع/وقت) ⇒ EXHAUSTED؛ صلاحية لم تبدأ ولا استهلاك ⇒ NOT_STARTED؛
     * وإلا أسوأ مستوى (≥90% حرج، ≥75% تحذير) وإلا سليمة. لا لقطة ولا صلاحية ⇒ UNKNOWN (لا حالة مختلقة).
     */
    fun health(s: RouterUserSnapshot?, validity: ValidityMeter?): PackageHealth {
        if (s == null && validity == null) return PackageHealth.UNKNOWN
        if (validity?.expired == true) return PackageHealth.EXPIRED
        val meters = s?.let { listOf(data(it), time(it), download(it), upload(it)) }.orEmpty()
        if (meters.any { it.exhausted }) return PackageHealth.EXHAUSTED
        val noUsage = s != null && (s.usedBytes ?: 0L) == 0L && (s.usedUptimeSeconds ?: 0L) == 0L
        if (validity != null && !validity.started && noUsage) return PackageHealth.NOT_STARTED
        val levels = meters.mapNotNull { level(it) } + listOfNotNull(validity?.let { ValidityRules.level(it) })
        return when {
            UsageLevel.CRITICAL in levels -> PackageHealth.CRITICAL
            UsageLevel.WARNING in levels -> PackageHealth.WARNING
            else -> PackageHealth.HEALTHY
        }
    }

    private fun build(used: Long?, limit: Long?, remaining: Long?): UsageMeter {
        val lim = limit?.takeIf { it > 0 }
        val exhausted = lim != null && used != null && used >= lim
        val percent = if (lim != null && used != null) {
            if (exhausted) 100 else (used.coerceAtLeast(0L) * 100.0 / lim).toInt().coerceIn(0, 99)
        } else null
        return UsageMeter(used = used, limit = lim, remaining = remaining, percent = percent, exhausted = exhausted)
    }
}
