package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.CategoryStatus
import ps.mgtik.hotspot.domain.model.ProfileClassification

/** التصنيف وسم إداري (اسم/وصف/حالة): لا إعدادات تشغيلية ولا وراثة. */
class ClassificationRulesTest {

    private val gold = ProfileClassification(key = "c1", nameAr = "ذهبي", nameEn = "Gold")

    @Test
    fun `valid classification has no errors and a blank name is rejected`() {
        assertTrue(ClassificationRules.validate(gold).isEmpty())
        assertEquals(ClassificationRules.ERR_NAME_REQUIRED, ClassificationRules.validate(gold.copy(nameAr = " "))["name"])
    }

    @Test
    fun `only active classifications accept new links and names are unique`() {
        assertNull(ClassificationRules.checkAssignable(gold))
        assertEquals(ClassificationRules.ERR_INACTIVE, ClassificationRules.checkAssignable(gold.copy(status = CategoryStatus.ARCHIVED)))
        assertEquals(ClassificationRules.ERR_INACTIVE, ClassificationRules.checkAssignable(gold.copy(status = CategoryStatus.DISABLED)))
        assertEquals(ClassificationRules.ERR_INACTIVE, ClassificationRules.checkAssignable(null))
        assertTrue(ClassificationRules.nameClash(gold.copy(key = "c2", nameAr = " ذهبي "), listOf(gold)))
        assertFalse(ClassificationRules.nameClash(gold, listOf(gold)))
    }
}
