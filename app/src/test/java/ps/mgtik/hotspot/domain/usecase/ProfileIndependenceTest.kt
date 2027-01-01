package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.ProfileCategory
import ps.mgtik.hotspot.domain.model.ProfileUsage
import ps.mgtik.hotspot.domain.model.PricingRule
import ps.mgtik.hotspot.domain.model.SaleContext
import ps.mgtik.hotspot.domain.usecase.ProfileDetailRules as R

/** البند 8/23: الاستقلال الكامل بين الاختصاص التشغيلي (تصنيف) والتجاري (فئة). */
class ProfileIndependenceTest {
    private val operationalKeys = setOf(
        "rate_limit_tx_kbps", "rate_limit_rx_kbps", "shared_users", "limit_uptime_seconds", "limit_transfer_bytes"
    )
    private val commercialKeys = setOf("category_id")
    private val routerKeys = setOf("shared_users", "rate_limit_rx_kbps", "rate_limit_tx_kbps")

    private val cat = ProfileCategory(id = "k", nameAr = "الذهبية", currency = "ILS", retailPriceMinor = 2000, wholesalePriceMinor = 1500)
    private fun profile(id: String) = Profile(
        id = id, linkedProfileName = "p$id", displayNameAr = "P$id", classificationKey = "c1", categoryId = "k",
        rateLimitTxKbps = 5_000, rateLimitRxKbps = 1_000, sharedUsers = 1, limitUptimeSeconds = 3_600L
    )

    private val opInput = R.OperationalInput("10M", "2M", "2", "5", UptimeUnit.HOURS, "1", TransferUnit.GB)

    @Test fun operational_edit_never_carries_price_or_category_fields() {
        val out = R.planOperational(profile("1"), opInput) as R.OperationalOutcome.Ok
        assertTrue(out.plan.fields.isNotEmpty())
        assertTrue(out.plan.fields.keys.all { it in operationalKeys })
        assertTrue(out.plan.fields.keys.none { it in commercialKeys })
    }

    @Test fun commercial_edit_only_changes_the_category_document() {
        // تعديل فئة: مستند الفئة وحده يتغير؛ لا حقل سعر على البروفايل ولا حقل تشغيلي
        val c = R.planCommercial(cat, R.CommercialInput("25", "20")) as R.CommercialOutcome.Ok
        assertEquals(2500L, c.category.retailPriceMinor); assertEquals(2000L, c.category.wholesalePriceMinor)
        assertEquals("k", c.category.id)
        // باقة بلا فئة لا سعر لها: التعديل التجاري مرفوض
        assertTrue(R.planCommercial(null, R.CommercialInput("30", "")) is R.CommercialOutcome.Invalid)
    }

    @Test fun admin_category_change_does_not_change_classification_or_router_fields() {
        val ok = R.planAdmin(profile("1"), R.AdminInput("P1", "", "", "other-cat", "c1")) as R.AdminPlan.Ok
        assertEquals(setOf("category_id"), ok.fields.keys)
    }

    @Test fun many_profiles_share_one_classification_and_one_category() {
        val ps = (1..4).map { profile("$it") }
        assertTrue(ps.all { it.rateLimitTxKbps == 5_000 && it.rateLimitRxKbps == 1_000 && it.sharedUsers == 1 })
        assertTrue(ps.all { it.categoryId == cat.id })
        val usage = ps.associate { it.id to ProfileUsage(3, 1, 0) }
        assertEquals(16, ProfileUsageRules.sum(ps, usage)!!.users)
    }

    /** مثال التكليف: تجزئة 20، جملة 15، سعر مالك خاص 12 — يُختار بالسياق والمالك لا بأحدث قاعدة عشوائياً، ولا يتأثر بالتصنيف. */
    @Test fun final_price_depends_on_context_and_owner_only() {
        val c = cat.copy(retailPriceMinor = 2000, wholesalePriceMinor = 1500)
        val special = PricingRule(
            id = "r", categoryId = "k", ownerId = "o1", context = SaleContext.RETAIL, retailPriceMinor = 1200, currency = "ILS", active = true
        )
        val retail = PricingPolicy.resolveFor(SaleContext.RETAIL, null, c, emptyList(), "ILS")!!
        val wholesale = PricingPolicy.resolveFor(SaleContext.WHOLESALE, null, c, emptyList(), "ILS")!!
        val owner = PricingPolicy.resolveFor(SaleContext.RETAIL, "o1", c, listOf(special), "ILS")!!
        val otherOwner = PricingPolicy.resolveFor(SaleContext.RETAIL, "o2", c, listOf(special), "ILS")!!
        assertEquals(2000L, retail.unitMinor); assertEquals(PricingPolicy.PriceSource.RETAIL, retail.source)
        assertEquals(1500L, wholesale.unitMinor); assertEquals(PricingPolicy.PriceSource.WHOLESALE, wholesale.source)
        assertEquals(1200L, owner.unitMinor); assertEquals(PricingPolicy.PriceSource.OWNER_SPECIAL, owner.source)
        assertEquals(2000L, otherOwner.unitMinor)
    }

    @Test fun inactive_special_price_is_ignored() {
        val off = PricingRule(id = "r", categoryId = "k", ownerId = "o1", context = SaleContext.RETAIL, retailPriceMinor = 1200, currency = "ILS", active = false)
        assertEquals(2000L, PricingPolicy.resolveFor(SaleContext.RETAIL, "o1", cat, listOf(off), "ILS")!!.unitMinor)
    }
}
