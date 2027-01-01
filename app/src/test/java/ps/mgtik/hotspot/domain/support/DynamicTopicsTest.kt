package ps.mgtik.hotspot.domain.support

import org.junit.Assert.*
import org.junit.Test

/** المواضيع بيانات لا كود: موضوع جديد وكلماته تُصنَّف وتُقترح له القوالب بلا أي تعديل برمجي. */
class DynamicTopicsTest {
    private val custom = listOf(
        TopicDef("k_router", "تلف الراوتر", listOf("راوتر محروق", "الراوتر ما بشتغل"), 0),
        TopicDef("k_speed", "سرعة", listOf("بطيء"), 1)
    )

    @Test fun `user defined topic is classified from its own keywords`() {
        assertEquals("k_router", TopicClassifier.classify("الراوتر ما بشتغل من امس", custom).first().topic.code)
        assertTrue("الأنواع المدمجة لا تتسرب عند غيابها من القائمة", TopicClassifier.classify("انقطاع", custom).isEmpty())
    }

    @Test fun `editing keywords changes classification immediately`() {
        val before = TopicClassifier.classify("الانترنت مقطوع", custom)
        assertTrue(before.isEmpty())
        val edited = custom.map { if (it.code == "k_speed") it.copy(keywords = it.keywords + "مقطوع") else it }
        assertEquals("k_speed", TopicClassifier.classify("الانترنت مقطوع", edited).first().topic.code)
    }

    @Test fun `blank keywords never match everything`() {
        val t = listOf(TopicDef("k_x", "x", listOf("", "  ")))
        assertTrue(TopicClassifier.classify("اي نص", t).isEmpty())
    }

    @Test fun `deleted topic stops being suggested and ties follow sort order`() {
        val tie = listOf(TopicDef("b", "ب", listOf("نت"), 1), TopicDef("a", "أ", listOf("نت"), 0))
        assertEquals(listOf("a", "b"), TopicClassifier.classify("نت", tie).map { it.topic.code })
        assertEquals(listOf("b"), TopicClassifier.classify("نت", tie.filter { it.code != "a" }).map { it.topic.code })
    }

    @Test fun `suggester links templates to user defined topics`() {
        val refs = listOf(ReplySuggester.TemplateRef("t1", setOf("k_router"), false, 0), ReplySuggester.TemplateRef("t2", setOf("k_speed"), false, 0))
        val s = ReplySuggester.suggest("الراوتر ما بشتغل", refs, topics = custom)
        assertEquals(listOf("t1"), s.templateIds)
    }

    @Test fun `codes and keywords parsing`() {
        assertTrue(TopicCodes.isValid("k_abc123")); assertFalse(TopicCodes.isValid("bad code")); assertFalse(TopicCodes.isValid(""))
        assertEquals(listOf("بطيء", "ضعيف", "slow"), TopicCodes.parseKeywords("بطيء، ضعيف,\n slow ,بطيء,"))
        assertEquals(setOf("A", "k_1"), TopicCodes.parse("A, bad code ,k_1"))
    }

    @Test fun `bundle carries topic definitions and validates them`() {
        val b = TemplateBundle(
            categories = listOf(BundleCategory("c1", "عام")),
            templates = listOf(BundleTemplate("t1", "c1", "رد", listOf("k_router"), false, mapOf("STANDARD" to "نعتذر"))),
            topics = listOf(BundleTopic("k_router", "تلف الراوتر", listOf("راوتر محروق"), 3))
        )
        val back = TemplateBundleCodec.decode(TemplateBundleCodec.encode(b)).getOrThrow()
        assertEquals("تلف الراوتر", back.topics.single().label)
        assertEquals(listOf("k_router"), back.templates.single().topics)
        val dup = b.copy(topics = b.topics + b.topics)
        assertTrue(TemplateBundleCodec.decode(TemplateBundleCodec.encode(dup)).isFailure)
        val bad = b.copy(topics = listOf(BundleTopic("bad code", "x")))
        assertTrue(TemplateBundleCodec.decode(TemplateBundleCodec.encode(bad)).isFailure)
    }

    @Test fun `default seeds are stable and valid`() {
        assertEquals(12, DefaultTopics.all.size)
        assertEquals(DefaultTopics.all.size, DefaultTopics.all.map { it.code }.toSet().size)
        assertTrue(DefaultTopics.all.all { TopicCodes.isValid(it.code) && it.keywords.isNotEmpty() })
    }
}
