package ps.mgtik.hotspot.domain.support

import org.junit.Assert.*
import org.junit.Test

class TopicClassifierTest {
    private fun top(s: String) = TopicClassifier.classify(s).firstOrNull()?.topic?.code

    @Test fun `common complaints map to topics`() {
        assertEquals("SLOW", top("الانترنت بطيء جدا"))
        assertEquals("OUTAGE", top("في انقطاع من الصبح"))
        assertEquals("UNSTABLE", top("النت بيقطع كل شوي وغير مستقر"))
        assertEquals("LOGIN", top("ما بدخل على الشبكة كلمة المرور خطأ"))
        assertEquals("DATA_FINISHED", top("خلص الحجم بسرعة"))
        assertEquals("REACTIVATE", top("بدي إعادة تفعيل للبطاقة"))
    }

    @Test fun `ambiguous package-ended maps to both expiry and data`() {
        val topics = TopicClassifier.classify("انتهت الباقة").map { it.topic.code }.toSet()
        assertTrue("EXPIRED" in topics && "DATA_FINISHED" in topics)
    }

    @Test fun `normalization ignores diacritics hamza forms and taa marbuta`() {
        assertEquals("REACTIVATE", top("أعِـادة تَفعيل"))
        assertEquals("LOGIN", top("PASSWORD wrong"))
    }

    @Test fun `unknown or empty text gives no suggestion`() {
        assertTrue(TopicClassifier.classify("مرحبا كيف الحال").isEmpty())
        assertTrue(TopicClassifier.classify("   ").isEmpty())
    }
}
