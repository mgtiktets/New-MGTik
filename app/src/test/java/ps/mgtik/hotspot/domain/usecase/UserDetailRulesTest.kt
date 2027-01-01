package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.ProfileCategory
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SubscriptionStatus
import ps.mgtik.hotspot.domain.model.SystemClass
import ps.mgtik.hotspot.domain.model.UserAdminDetails
import ps.mgtik.hotspot.domain.model.UserOrigin
import ps.mgtik.hotspot.domain.usecase.UserDetailRules.Gap
import java.time.Instant

class UserDetailRulesTest {

    private val cat = ProfileCategory(id = "c1", currency = "₪", retailPriceMinor = 5000L, wholesalePriceMinor = 3000L)
    private val snapshot = UserAdminDetails(profileId = "p1", unitPriceMinor = 3000L, priceCurrency = "₪", priceSource = "OWNER_SPECIAL")

    private fun fin(
        origin: UserOrigin = UserOrigin.GENERATED, cls: SystemClass = SystemClass.NORMAL, batch: String? = "b1",
        sub: Subscription? = null, admin: UserAdminDetails? = snapshot, loaded: Boolean = true, failed: Boolean = false,
        category: ProfileCategory? = cat
    ) = UserDetailRules.financials(origin, cls, batch, sub, admin, loaded, failed, category)

    // ── مستخدم جديد/نشط مولَّد بدفعة ──
    @Test fun generated_user_shows_batch_snapshot_not_category_price() {
        val f = fin()
        assertEquals(3000L, f.sellPrice.minor)
        assertEquals(5000L, f.packagePrice.minor)
        assertEquals("owner_special", f.sourceWire)
    }

    @Test fun cost_is_never_a_fake_zero() {
        val f = fin()
        assertNull(f.cost.minor)
        assertEquals(Gap.NO_COST_SOURCE, f.cost.gap)
    }

    @Test fun generated_user_before_load_reports_not_loaded_not_zero() {
        val f = fin(admin = null, loaded = false)
        assertNull(f.sellPrice.minor)
        assertEquals(Gap.NOT_LOADED, f.sellPrice.gap)
    }

    @Test fun generated_user_when_cloud_read_failed_reports_failed() {
        assertEquals(Gap.FAILED, fin(admin = null, loaded = false, failed = true).sellPrice.gap)
    }

    @Test fun batch_without_snapshot_reports_no_snapshot() {
        assertEquals(Gap.NO_SNAPSHOT, fin(admin = UserAdminDetails(profileId = "p1")).sellPrice.gap)
    }

    // ── فردي / متبنّى ──
    @Test fun single_user_has_no_order_price() {
        assertEquals(Gap.SINGLE_NO_ORDER, fin(batch = null, admin = UserAdminDetails(profileId = "p1")).sellPrice.gap)
    }

    @Test fun adopted_user_has_no_price_but_keeps_package_price_if_category_known() {
        val f = fin(origin = UserOrigin.ADOPTED, batch = null, admin = null)
        assertEquals(Gap.ADOPTED, f.sellPrice.gap)
        assertEquals(5000L, f.packagePrice.minor)
    }

    @Test fun category_without_price_reports_gap() {
        assertEquals(Gap.NO_CATEGORY_PRICE, fin(category = cat.copy(retailPriceMinor = null)).packagePrice.gap)
        assertEquals(Gap.NO_CATEGORY_PRICE, fin(category = cat.copy(retailPriceMinor = 0L)).packagePrice.gap)
        assertEquals(Gap.NO_CATEGORY_PRICE, fin(category = null).packagePrice.gap)
    }

    // ── مشترك (نشط/موقوف/منتهٍ: السعر لا يتغير بالحالة) ──
    private fun sub(status: SubscriptionStatus, price: Long = 10000L, discount: Long = 1500L) = Subscription(
        id = "s1", status = status, priceMinor = price, discountMinor = discount, finalPriceMinor = price - discount,
        priceSource = "retail", priceCurrency = "₪"
    )

    @Test fun subscription_prices_for_active_suspended_expired() {
        for (st in listOf(SubscriptionStatus.ACTIVE, SubscriptionStatus.SUSPENDED, SubscriptionStatus.EXPIRED)) {
            val f = fin(cls = SystemClass.SUBSCRIPTION, batch = null, sub = sub(st), admin = null, loaded = true)
            assertEquals(10000L, f.packagePrice.minor)
            assertEquals(8500L, f.sellPrice.minor)
            assertEquals("retail", f.sourceWire)
        }
    }

    @Test fun legacy_subscription_without_snapshot_uses_effective_price_and_unknown_source() {
        val f = fin(cls = SystemClass.SUBSCRIPTION, batch = null, sub = Subscription(id = "s", priceMinor = 4000L), admin = null)
        assertEquals(4000L, f.sellPrice.minor)
        assertNull(f.sourceWire)
    }

    @Test fun subscription_record_without_subscription_doc_reports_not_loaded() {
        assertEquals(Gap.NOT_LOADED, fin(cls = SystemClass.SUBSCRIPTION, batch = null, sub = null, admin = null).sellPrice.gap)
    }

    @Test fun subscription_with_zero_price_is_gap_not_free() {
        val f = fin(cls = SystemClass.SUBSCRIPTION, batch = null, sub = Subscription(id = "s"), admin = null)
        assertEquals(Gap.NO_SNAPSHOT, f.sellPrice.gap)
    }

    // ── المدة المتبقية: جديد/نشط/منتهٍ ──
    private val now = Instant.parse("2026-11-28T12:00:00Z")

    @Test fun remaining_validity_active() =
        assertEquals(86_400L, UserDetailRules.remainingValiditySeconds(Instant.parse("2026-11-29T12:00:00Z"), now))

    @Test fun remaining_validity_expired_is_zero_not_negative() =
        assertEquals(0L, UserDetailRules.remainingValiditySeconds(Instant.parse("2026-11-01T00:00:00Z"), now))

    @Test fun remaining_validity_unknown_is_null_not_zero() =
        assertNull(UserDetailRules.remainingValiditySeconds(null, now))

    // ── الاستهلاك الموحَّد (مصدر واحد لكل الأقسام) ──
    @Test fun usage_is_null_when_snapshot_not_read() {
        assertNull(UserDetailRules.usage(null))
    }

    @Test fun usage_remaining_is_limit_minus_used_and_matches_access_rules() {
        val s = RouterUserSnapshot(limitUptimeSeconds = 3600L, usedUptimeSeconds = 900L, limitTransferBytes = 1000L, usedBytes = 400L)
        val u = UserDetailRules.usage(s)!!
        assertEquals(2700L, u.time.remaining)
        assertEquals(600L, u.data.remaining)
        assertEquals(UserAccessRules.remainingUptimeSeconds(s), u.time.remaining)
        assertEquals(UserAccessRules.remainingBytes(s), u.data.remaining)
    }

    @Test fun usage_exhausted_never_negative() {
        val u = UserDetailRules.usage(RouterUserSnapshot(limitTransferBytes = 1000L, usedBytes = 1500L))!!
        assertEquals(0L, u.data.remaining)
        assertTrue(u.data.exhausted)
    }

    @Test fun usage_without_limit_has_no_remaining_and_without_counters_has_no_used() {
        val unlimited = UserDetailRules.usage(RouterUserSnapshot(usedBytes = 10L))!!
        assertNull(unlimited.data.limit)
        assertNull(unlimited.data.remaining)
        val unread = UserDetailRules.usage(RouterUserSnapshot(limitTransferBytes = 1000L))!!
        assertNull(unread.data.used)
        assertNull(unread.data.remaining)
    }
}
