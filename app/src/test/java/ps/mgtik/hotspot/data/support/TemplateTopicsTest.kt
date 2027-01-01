package ps.mgtik.hotspot.data.support

import org.junit.Assert.assertEquals
import org.junit.Test

class TemplateTopicsTest {
    @Test fun `topics round trip and drop malformed codes`() {
        assertEquals("EXPIRED,OUTAGE,k_abc123", TemplateRepository.formatTopics(setOf("OUTAGE", "bad code!", "EXPIRED", "k_abc123")))
        assertEquals(setOf("OUTAGE", "EXPIRED", "k_1"), TemplateRepository.parseTopics(" OUTAGE , no pe,EXPIRED,k_1,"))
        assertEquals(emptySet<String>(), TemplateRepository.parseTopics(""))
    }
}
