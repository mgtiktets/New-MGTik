package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.PricingRule
import ps.mgtik.hotspot.domain.model.ProfileCategory
import ps.mgtik.hotspot.domain.model.SaleContext

/** مصدر السعر الوحيد: الفئة وقواعد التسعير (لا سعر على الباقة نفسها). */
class PricingPolicyTest {

    private val cat = ProfileCategory(id = "C", nameAr = "فئة", currency = "₪", retailPriceMinor = 500, wholesalePriceMinor = 400)

    private fun special(owner: String, price: Long, active: Boolean = true, ctx: SaleContext = SaleContext.WHOLESALE) =
        PricingRule(id = "r-$owner", categoryId = "C", retailPriceMinor = price, effectiveFrom = "1000", ownerId = owner, active = active, context = ctx, currency = "₪")

    private fun quote(ctx: SaleContext, owner: String?, rules: List<PricingRule> = emptyList(), c: ProfileCategory? = cat) =
        PricingPolicy.resolveFor(ctx, owner, c, rules, "₪")

    @Test
    fun `agent with valid special price uses it - others use the category price`() {
        val rules = listOf(special("A", 300))
        assertEquals(300L, quote(SaleContext.WHOLESALE, "A", rules)!!.unitMinor)
        assertEquals(PricingPolicy.PriceSource.OWNER_SPECIAL, quote(SaleContext.WHOLESALE, "A", rules)!!.source)
        assertEquals(400L, quote(SaleContext.WHOLESALE, "B", rules)!!.unitMinor)
    }

    @Test
    fun `disabled or invalid special price falls back to the category price`() {
        assertEquals(400L, quote(SaleContext.WHOLESALE, "A", listOf(special("A", 300, active = false)))!!.unitMinor)
        assertEquals(400L, quote(SaleContext.WHOLESALE, "A", listOf(special("A", 0)))!!.unitMinor)
        assertEquals(400L, quote(SaleContext.WHOLESALE, "A", listOf(special("A", -5)))!!.unitMinor)
    }

    @Test
    fun `no owner means the category price only`() {
        assertEquals(400L, quote(SaleContext.WHOLESALE, null, listOf(special("A", 100)))!!.unitMinor)
        assertEquals(500L, quote(SaleContext.RETAIL, "", listOf(special("A", 100)))!!.unitMinor)
    }

    @Test
    fun `no valid price at all blocks the operation - no category or no price`() {
        assertNull(quote(SaleContext.WHOLESALE, "A", c = null))
        assertNull(quote(SaleContext.WHOLESALE, "A", c = ProfileCategory(id = "C", nameAr = "بلا سعر")))
        assertNull(quote(SaleContext.RETAIL, "A", c = cat.copy(retailPriceMinor = 0)))
    }

    @Test
    fun `profile price readiness depends on the category only`() {
        assertTrue(PricingPolicy.profilePriceReady(cat))
        assertTrue(PricingPolicy.profilePriceReady(cat.copy(retailPriceMinor = null)))
        assertFalse(PricingPolicy.profilePriceReady(cat.copy(retailPriceMinor = null, wholesalePriceMinor = 0)))
        assertFalse(PricingPolicy.profilePriceReady(ProfileCategory(id = "C", nameAr = "بلا سعر")))
        assertFalse(PricingPolicy.profilePriceReady(null))
    }

    @Test
    fun `zero policy is explicit - free price not allowed`() {
        assertFalse(PricingPolicy.isPriceValid(0))
        assertFalse(PricingPolicy.isPriceValid(-1))
        assertTrue(PricingPolicy.isPriceValid(1))
    }

    @Test
    fun `special price doc id is deterministic so duplicates are impossible`() {
        assertEquals("P__A", PricingPolicy.specialPriceDocId("P", "A"))
    }

    @Test
    fun `category names are compared after whitespace and case normalization`() {
        assertEquals(PricingPolicy.normalizeName("  بطاقات   يومية "), PricingPolicy.normalizeName("بطاقات يومية"))
        assertEquals(PricingPolicy.normalizeName("Daily  Cards"), PricingPolicy.normalizeName("daily cards"))
    }
}
