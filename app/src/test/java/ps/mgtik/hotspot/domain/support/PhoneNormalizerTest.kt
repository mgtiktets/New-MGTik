package ps.mgtik.hotspot.domain.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNormalizerTest {
    private val expected = "+970597123456"

    @Test fun `local number with leading zero uses default country code`() {
        assertEquals(expected, PhoneNormalizer.normalize("0597123456"))
    }

    @Test fun `all common spellings of the same number match`() {
        listOf(
            "0597123456", "059-712-3456", "059 712 3456", "(059) 712 3456", "597123456",
            "+970597123456", "+970 59 712 3456", "00970597123456", "970597123456", "+970 (0)597123456",
            "٠٥٩٧١٢٣٤٥٦", "۰۵۹۷۱۲۳۴۵۶"
        ).forEach { assertEquals(it, expected, PhoneNormalizer.normalize(it)) }
    }

    @Test fun `international 972 is kept and not merged with 970`() {
        assertEquals("+972597123456", PhoneNormalizer.normalize("+972597123456"))
        assertEquals("+972597123456", PhoneNormalizer.normalize("00972597123456"))
        assertEquals("+972597123456", PhoneNormalizer.normalize("972597123456"))
        assertFalse(PhoneNormalizer.sameNumber("+972597123456", "0597123456"))
    }

    @Test fun `phone is extracted from surrounding text`() {
        assertEquals(expected, PhoneNormalizer.normalize("واتساب 0597123456"))
        assertEquals(expected, PhoneNormalizer.normalize("رقمي: 059 712 3456 شكرا"))
    }

    @Test fun `non phone input returns null`() {
        listOf(null, "", "   ", "ali@mail.com", "abc", "12345", "0597", "1234567890123456789").forEach {
            assertNull(it, PhoneNormalizer.normalize(it))
        }
    }

    @Test fun `default country code can be changed`() {
        assertEquals("+972597123456", PhoneNormalizer.normalize("0597123456", "972"))
        assertEquals("+972597123456", PhoneNormalizer.normalize("0597123456", "+972"))
        assertEquals(expected, PhoneNormalizer.normalize("0597123456", "bad"))
    }

    @Test fun `sameNumber is false when either side is invalid`() {
        assertTrue(PhoneNormalizer.sameNumber("0597123456", "+970 59 712 3456"))
        assertFalse(PhoneNormalizer.sameNumber("0597123456", "xyz"))
        assertFalse(PhoneNormalizer.sameNumber(null, null))
    }

    @Test fun `cleanCountryCode accepts plus and 00 prefixes and rejects invalid`() {
        assertEquals("970", PhoneNormalizer.cleanCountryCode("+970"))
        assertEquals("972", PhoneNormalizer.cleanCountryCode("00972"))
        assertEquals("970", PhoneNormalizer.cleanCountryCode(" ٩٧٠ "))
        listOf(null, "", "abc", "0970", "1234", "+").forEach { assertNull(it, PhoneNormalizer.cleanCountryCode(it)) }
    }
}
