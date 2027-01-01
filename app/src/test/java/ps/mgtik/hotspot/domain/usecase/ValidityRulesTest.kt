package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.PeriodUnit
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.VALIDITY_START_ASSIGNED
import ps.mgtik.hotspot.domain.model.Subscription
import java.time.Instant
import java.time.ZoneOffset

class ValidityRulesTest {
    private val zone = ZoneOffset.UTC
    private val exp = "2026-12-01T00:00:00Z"

    private fun sub(expiresAt: String = exp, unit: PeriodUnit = PeriodUnit.DAYS, count: Int = 30) =
        Subscription(expiresAt = expiresAt, periodUnit = unit, periodCount = count)

    private fun at(iso: String) = Instant.parse(iso)

    @Test
    fun `remaining and percent for a 30 day period`() {
        // بقي 15 يوماً من 30
        val m = ValidityRules.meter(sub(), at("2026-11-16T00:00:00Z"), zone)!!
        assertEquals(30L * 86_400, m.totalSeconds)
        assertEquals(15L * 86_400, m.remainingSeconds)
        assertEquals(50, m.percentRemaining)
        assertFalse(m.expired)
        assertEquals(UsageLevel.NORMAL, ValidityRules.level(m))
    }

    @Test
    fun `levels use the same thresholds as consumption on elapsed time`() {
        // منقضٍ 75% => تحذير؛ 90% => حرج
        assertEquals(UsageLevel.NORMAL, ValidityRules.level(ValidityRules.meter(sub(), at("2026-11-08T12:00:01Z"), zone)!!))
        assertEquals(UsageLevel.WARNING, ValidityRules.level(ValidityRules.meter(sub(), at("2026-11-23T12:00:00Z"), zone)!!))
        assertEquals(UsageLevel.CRITICAL, ValidityRules.level(ValidityRules.meter(sub(), at("2026-11-28T00:00:00Z"), zone)!!))
    }

    @Test
    fun `last seconds are not shown as zero percent before expiry`() {
        val m = ValidityRules.meter(sub(), at("2026-11-30T23:59:59Z"), zone)!!
        assertEquals(1L, m.remainingSeconds)
        assertEquals(1, m.percentRemaining)
        assertFalse(m.expired)
    }

    @Test
    fun `expired gives zero remaining zero percent and critical`() {
        val m = ValidityRules.meter(sub(), at("2026-12-01T00:00:00Z"), zone)!!
        assertTrue(m.expired)
        assertEquals(0L, m.remainingSeconds)
        assertEquals(0, m.percentRemaining)
        assertEquals(UsageLevel.CRITICAL, ValidityRules.level(m))
    }

    @Test
    fun `early renewal can leave more than one period and percent stays at 100`() {
        val m = ValidityRules.meter(sub(), at("2026-10-01T00:00:00Z"), zone)!!
        assertTrue(m.remainingSeconds > m.totalSeconds)
        assertEquals(100, m.percentRemaining)
    }

    @Test
    fun `months period length follows calendar months`() {
        val m = ValidityRules.meter(sub(unit = PeriodUnit.MONTHS, count = 1), at("2026-11-16T12:00:00Z"), zone)!!
        assertEquals(30L * 86_400, m.totalSeconds) // 1 نوفمبر → 1 ديسمبر
    }

    @Test
    fun `unknown expiry or bad period gives no meter`() {
        assertNull(ValidityRules.meter(sub(expiresAt = ""), at("2026-11-16T00:00:00Z"), zone))
        assertNull(ValidityRules.meter(sub(expiresAt = "garbage"), at("2026-11-16T00:00:00Z"), zone))
        assertNull(ValidityRules.meter(sub(count = 0), at("2026-11-16T00:00:00Z"), zone))
    }

    // ───── الصلاحية من الباقة + أول استخدام + الآن ─────
    private fun prof(hours: Int = 720, start: String = "first_auth", unlimited: Boolean = false) =
        Profile(validityHours = hours, validityStart = start, validityUnlimited = unlimited)

    @Test
    fun `from profile remaining is first use plus validity minus now`() {
        // أول استخدام 1 نوفمبر 00:00 + 30 يوماً؛ الآن 18 نوفمبر 21:00 ⇒ باقي 12 يوماً و3 ساعات
        val m = ValidityRules.fromProfile(prof(), at("2026-11-01T00:00:00Z"), null, at("2026-11-18T21:00:00Z"))!!
        assertEquals(12L * 86_400 + 3 * 3_600, m.remainingSeconds)
        assertEquals(30L * 86_400, m.totalSeconds)
        assertEquals(ValidityDisplayUnit.MONTHS, m.displayUnit)
        assertEquals(1, m.periodCount)
        assertTrue(m.started)
        assertFalse(m.expired)
    }

    @Test
    fun `from profile display unit prefers months then days then hours`() {
        val now = at("2026-11-02T00:00:00Z")
        val fu = at("2026-11-01T00:00:00Z")
        assertEquals(ValidityDisplayUnit.DAYS, ValidityRules.fromProfile(prof(24 * 7), fu, null, now)!!.displayUnit)
        assertEquals(7, ValidityRules.fromProfile(prof(24 * 7), fu, null, now)!!.periodCount)
        assertEquals(ValidityDisplayUnit.HOURS, ValidityRules.fromProfile(prof(5), fu, null, now)!!.displayUnit)
        assertEquals(ValidityDisplayUnit.MONTHS, ValidityRules.fromProfile(prof(1440), fu, null, now)!!.displayUnit)
        assertEquals(2, ValidityRules.fromProfile(prof(1440), fu, null, now)!!.periodCount)
    }

    @Test
    fun `from profile expires at first use plus validity`() {
        val m = ValidityRules.fromProfile(prof(24), at("2026-11-01T00:00:00Z"), null, at("2026-11-02T00:00:00Z"))!!
        assertTrue(m.expired)
        assertEquals(0L, m.remainingSeconds)
        assertEquals(0, m.percentRemaining)
        assertEquals(UsageLevel.CRITICAL, ValidityRules.level(m))
    }

    @Test
    fun `from profile uses the same thresholds on elapsed time`() {
        val fu = at("2026-11-01T00:00:00Z")
        assertEquals(UsageLevel.NORMAL, ValidityRules.level(ValidityRules.fromProfile(prof(100), fu, null, fu.plusSeconds(74 * 3_600))!!))
        assertEquals(UsageLevel.WARNING, ValidityRules.level(ValidityRules.fromProfile(prof(100), fu, null, fu.plusSeconds(75 * 3_600))!!))
        assertEquals(UsageLevel.CRITICAL, ValidityRules.level(ValidityRules.fromProfile(prof(100), fu, null, fu.plusSeconds(90 * 3_600))!!))
    }

    @Test
    fun `first auth policy without use has not started and shows the full period`() {
        val m = ValidityRules.fromProfile(prof(), null, at("2026-10-01T00:00:00Z"), at("2026-11-18T00:00:00Z"))!!
        assertFalse(m.started)
        assertFalse(m.expired)
        assertEquals(30L * 86_400, m.remainingSeconds)
        assertEquals(100, m.percentRemaining)
    }

    @Test
    fun `assigned policy counts from assignment time and ignores first use`() {
        val m = ValidityRules.fromProfile(prof(start = VALIDITY_START_ASSIGNED), at("2026-11-10T00:00:00Z"), at("2026-11-01T00:00:00Z"), at("2026-11-16T00:00:00Z"))!!
        assertEquals(15L * 86_400, m.remainingSeconds)
        assertNull(ValidityRules.fromProfile(prof(start = VALIDITY_START_ASSIGNED), null, null, at("2026-11-16T00:00:00Z")))
    }

    @Test
    fun `no profile unset or unlimited validity gives no meter`() {
        val fu = at("2026-11-01T00:00:00Z")
        val now = at("2026-11-02T00:00:00Z")
        assertNull(ValidityRules.fromProfile(null, fu, null, now))
        assertNull(ValidityRules.fromProfile(prof(hours = 0), fu, null, now))
        assertNull(ValidityRules.fromProfile(prof(unlimited = true), fu, null, now))
        assertTrue(ValidityRules.isUnlimited(prof(unlimited = true)))
        assertFalse(ValidityRules.isUnlimited(null))
    }

    // ───── الفترة الجارية من الراوتر (المصدر الأول) ─────
    private fun snap(endIso: String?, validityDays: Long? = 30) =
        RouterUserSnapshot(periodEndEpochSeconds = endIso?.let { at(it).epochSecond }, periodValiditySeconds = validityDays?.let { it * 86_400 })

    @Test
    fun `router period gives remaining from period end`() {
        val m = ValidityRules.fromRouterPeriod(snap("2026-12-01T03:00:00Z"), at("2026-11-18T00:00:00Z"))!!
        assertEquals(13L * 86_400 + 3 * 3_600, m.remainingSeconds)
        assertEquals(ValidityDisplayUnit.MONTHS, m.displayUnit)
        assertEquals(at("2026-12-01T03:00:00Z"), m.expiresAt)
        assertFalse(m.expired)
    }

    @Test
    fun `router period expired and unavailable cases`() {
        assertTrue(ValidityRules.fromRouterPeriod(snap("2026-11-01T00:00:00Z"), at("2026-11-18T00:00:00Z"))!!.expired)
        assertNull(ValidityRules.fromRouterPeriod(snap(null), at("2026-11-18T00:00:00Z")))
        assertNull(ValidityRules.fromRouterPeriod(snap("2026-12-01T00:00:00Z", validityDays = null), at("2026-11-18T00:00:00Z")))
        assertNull(ValidityRules.fromRouterPeriod(null, at("2026-11-18T00:00:00Z")))
    }

    @Test
    fun `resolve prefers router period then profile then subscription`() {
        val now = at("2026-11-18T00:00:00Z")
        val fu = at("2026-11-01T00:00:00Z")
        // الراوتر يغلب أول الاستخدام (مثلاً بعد تجديد)
        val r = ValidityRules.resolve(snap("2026-12-10T00:00:00Z"), prof(), fu, null, sub(), now, zone)!!
        assertEquals(at("2026-12-10T00:00:00Z"), r.expiresAt)
        // بلا فترة من الراوتر: أول استخدام + صلاحية الباقة
        val p = ValidityRules.resolve(null, prof(), fu, null, sub(), now, zone)!!
        assertEquals(at("2026-12-01T00:00:00Z"), p.expiresAt)
        // بلا باقة: انتهاء الاشتراك
        val s = ValidityRules.resolve(null, null, null, null, sub(), now, zone)!!
        assertEquals(at(exp), s.expiresAt)
        // صلاحية غير محدودة: لا احتياط بانتهاء الاشتراك
        assertNull(ValidityRules.resolve(null, prof(unlimited = true), fu, null, sub(), now, zone))
    }
}
