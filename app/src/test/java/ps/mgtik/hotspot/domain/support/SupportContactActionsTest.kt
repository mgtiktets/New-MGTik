package ps.mgtik.hotspot.domain.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SupportContactActionsTest {
    @Test fun whatsapp_digits_drop_plus_and_reject_untrusted_numbers() {
        assertEquals("970599123456", SupportContactActions.whatsappDigits("+970599123456"))
        assertNull(SupportContactActions.whatsappDigits(null))
        assertNull(SupportContactActions.whatsappDigits("+97059"))
        assertNull(SupportContactActions.whatsappDigits("user@mail.com"))
    }

    @Test fun whatsapp_url_without_prefill_is_the_bare_chat_link() {
        assertEquals("https://wa.me/970599123456", SupportContactActions.whatsappUrl("+970599123456"))
        assertEquals("https://wa.me/970599123456", SupportContactActions.whatsappUrl("+970599123456", "  "))
        assertNull(SupportContactActions.whatsappUrl(null, "hi"))
    }

    @Test fun whatsapp_prefill_is_percent_encoded_with_spaces_as_20() {
        val url = SupportContactActions.whatsappUrl("+970599123456", "hello #12")!!
        assertEquals("https://wa.me/970599123456?text=hello%20%2312", url)
    }

    @Test fun normalized_local_number_feeds_whatsapp() {
        val normalized = PhoneNormalizer.normalize("0599 123 456")
        assertEquals("970599123456", SupportContactActions.whatsappDigits(normalized))
    }
}
