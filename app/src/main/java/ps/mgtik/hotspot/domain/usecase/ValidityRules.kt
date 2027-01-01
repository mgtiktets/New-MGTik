package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.PeriodUnit
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.VALIDITY_START_ASSIGNED
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** وحدة عرض طول الفترة في مركز الدائرة (أكبر وحدة تقسم المدة تماماً: شهر = 30 يوماً كما في الباقة). */
enum class ValidityDisplayUnit { HOURS, DAYS, MONTHS }

/**
 * صلاحية مستخدم: [totalSeconds] طول الفترة، و[remainingSeconds] الوقت المتبقي حتى الانتهاء (لا ينزل تحت الصفر، وقد يزيد عن
 * طول الفترة بعد تجديد مبكر). [percentRemaining] 0..100: صفر فقط عند الانتهاء فعلاً. [started] = false حين لم تبدأ الصلاحية بعد
 * (سياسة «أول مصادقة» ولا استخدام): المتبقي = المدة كاملة.
 */
data class ValidityMeter(
    val displayUnit: ValidityDisplayUnit,
    val periodCount: Int,
    val totalSeconds: Long,
    val remainingSeconds: Long,
    val percentRemaining: Int,
    val expired: Boolean,
    val started: Boolean = true,
    /** لحظة الانتهاء؛ null = لم تبدأ بعد. */
    val expiresAt: Instant? = null
)

/** قواعد نقية لمؤشر الصلاحية. null = لا تاريخ انتهاء معلوم (مسودة/مجدول/غير اشتراك)، فلا نخمّن. */
object ValidityRules {

    fun meter(sub: Subscription, now: Instant, zone: ZoneId): ValidityMeter? {
        val exp = try { if (sub.expiresAt.isBlank()) null else Instant.parse(sub.expiresAt) } catch (e: DateTimeParseException) { null } ?: return null
        if (sub.periodCount <= 0) return null
        val start = when (sub.periodUnit) {
            PeriodUnit.DAYS -> exp.minus(sub.periodCount.toLong(), ChronoUnit.DAYS)
            PeriodUnit.MONTHS -> exp.atZone(zone).minusMonths(sub.periodCount.toLong()).toInstant()
        }
        val total = Duration.between(start, exp).seconds
        if (total <= 0) return null
        val expired = !exp.isAfter(now)
        val remaining = if (expired) 0L else Duration.between(now, exp).seconds
        val percent = if (expired) 0 else ((remaining * 100 + total - 1) / total).toInt().coerceIn(1, 100) // تقريب لأعلى: لا 0% قبل الانتهاء
        val unit = if (sub.periodUnit == PeriodUnit.MONTHS) ValidityDisplayUnit.MONTHS else ValidityDisplayUnit.DAYS
        return ValidityMeter(unit, sub.periodCount, total, remaining, percent, expired, expiresAt = exp)
    }

    /** صلاحية الباقة غير المحدودة بقرار صريح: لا مؤشر وقت، وتُعرض «غير محددة». */
    fun isUnlimited(profile: Profile?): Boolean = profile?.validityUnlimited == true

    /**
     * الصلاحية من الباقة وأول استخدام: الانتهاء = البداية + مدة صلاحية الباقة، والمتبقي = الانتهاء − الآن.
     * البداية: أول مصادقة/جلسة للمستخدم ([firstUse]) وفق سياسة «first_auth»، أو وقت الإسناد ([assignedAt]) وفق «assigned».
     * null = لا صلاحية محدّدة للباقة (صفر/غير محدودة) أو بداية غير معروفة في سياسة الإسناد؛ لا نخمّن.
     * سياسة «first_auth» بلا استخدام بعد: لم تبدأ ([ValidityMeter.started] = false) والمتبقي هو المدة كاملة.
     */
    fun fromProfile(profile: Profile?, firstUse: Instant?, assignedAt: Instant?, now: Instant): ValidityMeter? {
        if (profile == null || profile.validityUnlimited || profile.validityHours <= 0) return null
        val hours = profile.validityHours.toLong()
        val total = hours * 3_600L
        val (unit, count) = displayOf(hours)
        val start = if (profile.validityStart == VALIDITY_START_ASSIGNED) (assignedAt ?: return null) else firstUse
        if (start == null) return ValidityMeter(unit, count, total, total, 100, expired = false, started = false)
        val exp = start.plusSeconds(total)
        val expired = !exp.isAfter(now)
        val remaining = if (expired) 0L else Duration.between(now, exp).seconds
        val percent = if (expired) 0 else ((remaining * 100 + total - 1) / total).toInt().coerceIn(1, 100)
        return ValidityMeter(unit, count, total, remaining, percent, expired, expiresAt = exp)
    }

    private fun displayOf(hours: Long): Pair<ValidityDisplayUnit, Int> = when {
        hours % 720L == 0L -> ValidityDisplayUnit.MONTHS to (hours / 720L).toInt()
        hours % 24L == 0L -> ValidityDisplayUnit.DAYS to (hours / 24L).toInt()
        else -> ValidityDisplayUnit.HOURS to hours.toInt()
    }

    /**
     * الصلاحية من الفترة الجارية على الراوتر (أدق مصدر: نهايتها يعرفها الراوتر نفسه ويشمل التجديد وتغيير الباقة).
     * null = لا نهاية مقروءة أو مدة الباقة ليست عدد ساعات صحيحاً (فنرجع لمصدر آخر ولا نعرض رقماً مقرَّباً).
     */
    fun fromRouterPeriod(snap: RouterUserSnapshot?, now: Instant): ValidityMeter? {
        val endSec = snap?.periodEndEpochSeconds ?: return null
        val total = snap.periodValiditySeconds?.takeIf { it > 0 && it % 3_600L == 0L } ?: return null
        val exp = Instant.ofEpochSecond(endSec)
        val (unit, count) = displayOf(total / 3_600L)
        val expired = !exp.isAfter(now)
        val remaining = if (expired) 0L else Duration.between(now, exp).seconds
        val percent = if (expired) 0 else ((remaining * 100 + total - 1) / total).toInt().coerceIn(1, 100)
        return ValidityMeter(unit, count, total, remaining, percent, expired, expiresAt = exp)
    }

    /** مصدر واحد للصلاحية: الفترة الجارية على الراوتر، ثم أول استخدام + صلاحية الباقة، ثم انتهاء الاشتراك المسجَّل. */
    fun resolve(
        snap: RouterUserSnapshot?, profile: Profile?, firstUse: Instant?, assignedAt: Instant?,
        subscription: Subscription?, now: Instant, zone: ZoneId
    ): ValidityMeter? =
        fromRouterPeriod(snap, now)
            ?: fromProfile(profile, firstUse, assignedAt, now)
            ?: if (isUnlimited(profile)) null else subscription?.let { meter(it, now, zone) }

    /** المنقضي = 100 − المتبقي بنفس عتبات الاستهلاك: ≥75% تحذير، ≥90% أو منتهٍ حرج. */
    fun level(m: ValidityMeter): UsageLevel {
        val elapsed = 100 - m.percentRemaining
        return when {
            m.expired || elapsed >= UsageSummaryRules.CRITICAL_PERCENT -> UsageLevel.CRITICAL
            elapsed >= UsageSummaryRules.WARNING_PERCENT -> UsageLevel.WARNING
            else -> UsageLevel.NORMAL
        }
    }
}
