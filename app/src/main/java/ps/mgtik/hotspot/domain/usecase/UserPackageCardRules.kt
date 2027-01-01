package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserProfileState

/**
 * بطاقات الباقات لشاشة تفاصيل المستخدم (S16D): بطاقة مستقلة لكل إسناد باقة، ومؤشراتها من حدود الباقة نفسها.
 * قواعد نقية. لا مؤشر حين تنقص بياناته، وغياب البيانات ليس دليلاً على انتهاء الباقة أو عدم استخدامها.
 *
 * الاستهلاك: عدّادات الراوتر (v6) تراكمية للمستخدم كله لا لكل باقة. لذا لا يُنسب إلى باقة إلا حين تكون الباقة الوحيدة
 * المقروءة للمستخدم؛ وإلا يُخفى (بدل نسبته لباقة خاطئة أو دمج باقات في رقم واحد مضلل).
 */
object UserPackageCardRules {

    /** حد وقت/حجم لباقة واحدة. [limit] = null مع [unlimited] = true ⇒ بلا حد؛ والمقروء-المستهلك/المتبقي/النسبة null إن لم تُنسب للباقة. */
    data class Meter(
        val limit: Long?,
        val unlimited: Boolean,
        val used: Long?,
        val remaining: Long?,
        val percent: Int?,
        val exhausted: Boolean
    )

    enum class Level { NORMAL, WARNING, CRITICAL, EXHAUSTED }

    data class Card(
        val profile: String,
        val state: UserProfileState,
        /** true = الحالة مشتقة من actual-profile لا مقروءة من حقل حالة. */
        val stateDerived: Boolean,
        val endEpochSeconds: Long?,
        val limitations: List<String>,
        val limitationsResolved: Boolean,
        val time: Meter?,
        val transfer: Meter?,
        val download: Meter?,
        val upload: Meter?,
        /** true = أرقام الاستهلاك تخص هذه الباقة وحدها وتُعرض. */
        val usageAttributed: Boolean
    )

    fun build(s: RouterUserSnapshot): List<Card> {
        val list = s.profileAssignments
        val single = list.size == 1
        return UserDetailRules.orderedAssignments(list).map { a ->
            val attributed = single && s.usedUptimeSeconds != null || single && s.usedBytes != null
            fun meter(limit: Long?, used: Long?): Meter? {
                if (!a.limitationsResolved) return null // تعريف الباقة غير مقروء: لا مؤشر ولا استنتاج
                if (limit == null) return Meter(null, true, null, null, null, false)
                val u = if (attributed) used else null
                val exhausted = u != null && u >= limit
                val pct = u?.let { if (exhausted) 100 else (it.coerceAtLeast(0L) * 100.0 / limit).toInt().coerceIn(0, 99) }
                return Meter(limit, false, u, u?.let { (limit - it).coerceAtLeast(0L) }, pct, exhausted)
            }
            Card(
                profile = a.profile, state = a.state, stateDerived = !s.assignmentsRead, endEpochSeconds = a.endEpochSeconds,
                limitations = a.limitationNames, limitationsResolved = a.limitationsResolved,
                time = meter(a.limitUptimeSeconds, s.usedUptimeSeconds),
                transfer = meter(a.limitTransferBytes, s.usedBytes),
                download = a.limitDownloadBytes?.let { meter(it, s.usedDownloadBytes) },
                upload = a.limitUploadBytes?.let { meter(it, s.usedUploadBytes) },
                usageAttributed = attributed
            )
        }
    }

    fun level(m: Meter): Level? = when {
        m.percent == null -> null
        m.exhausted -> Level.EXHAUSTED
        m.percent >= UsageSummaryRules.CRITICAL_PERCENT -> Level.CRITICAL
        m.percent >= UsageSummaryRules.WARNING_PERCENT -> Level.WARNING
        else -> Level.NORMAL
    }
}
