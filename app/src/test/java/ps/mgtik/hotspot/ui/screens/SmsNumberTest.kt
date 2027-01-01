package ps.mgtik.hotspot.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmsNumberTest {
    @Test fun keeps_digits_and_leading_plus() {
        assertEquals("+970599123456", smsNumber("+970 599-123 456"))
        assertEquals("0599123456", smsNumber(" 0599 123 456 "))
    }

    @Test fun rejects_emails_text_and_too_short_values() {
        assertNull(smsNumber("user@mail.com"))
        assertNull(smsNumber("واتساب 0599123456"))
        assertNull(smsNumber("1234"))
        assertNull(smsNumber(""))
    }

    @Test fun dial_number_accepts_only_phone_like_contacts() {
        assertEquals("+970599123456", dialNumber("+970 599-123 456"))
        assertNull(dialNumber("user@mail.com"))
        assertNull(dialNumber("tel:123;rm"))
        assertNull(dialNumber("   "))
    }
}
