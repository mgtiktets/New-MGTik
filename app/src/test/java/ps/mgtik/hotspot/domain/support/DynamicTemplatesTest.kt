package ps.mgtik.hotspot.domain.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicTemplatesTest {
    private fun r(body: String, vararg v: Pair<String, String?>, seed: Int = 0) = TemplateEngine.render(body, mapOf(*v), seed)

    @Test fun default_usedWhenMissing_notReportedMissing() {
        val x = r("أهلاً {{customer_name|عزيزي العميل}}")
        assertEquals("أهلاً عزيزي العميل", x.text); assertTrue(x.complete)
        assertEquals("أهلاً سامي", r("أهلاً {{customer_name|عزيزي العميل}}", "customer_name" to "سامي").text)
    }

    @Test fun emptyDefault_makesVariableOptional() {
        assertEquals("باقتك: ", r("باقتك: {{package_name|}}").text)
        assertEquals("باقتك: A", r("باقتك: {{package_name|}}", "package_name" to "A").text)
    }

    @Test fun missingWithoutDefault_staysVisible() {
        val x = r("رقم {{ticket_number}}")
        assertEquals("رقم {{ticket_number}}", x.text); assertEquals(listOf("ticket_number"), x.missing)
    }

    @Test fun conditional_ifElseUnless() {
        val t = "{{#if repeated_issue}}نعتذر عن تكرارها{{#else}}شكراً لتواصلك{{/if}}. {{#unless expiry_date}}لا تاريخ{{/unless}}"
        assertEquals("نعتذر عن تكرارها. لا تاريخ", r(t, "repeated_issue" to "نعم").text)
        assertEquals("شكراً لتواصلك. لا تاريخ", r(t).text)
        assertEquals("شكراً لتواصلك. ", r(t, "expiry_date" to "2026-01-01").text)
        assertEquals("شكراً لتواصلك. لا تاريخ", r(t, "repeated_issue" to "false").text)
    }

    @Test fun variablesInDroppedBranch_areNotMissing() {
        val x = r("{{#if repeated_issue}}نكرر {{usage}}{{/if}}تم")
        assertEquals("تم", x.text); assertTrue(x.complete)
    }

    @Test fun pick_isStableForSeed_andVariesAcrossSeeds() {
        val t = "{{#pick}}أهلاً||مرحباً||يسعدنا خدمتك{{/pick}}"
        assertEquals(r(t, seed = 7).text, r(t, seed = 7).text)
        val seen = (0..20).map { r(t, seed = it).text }.toSet()
        assertEquals(setOf("أهلاً", "مرحباً", "يسعدنا خدمتك"), seen)
    }

    @Test fun pick_alternativesMayContainVariables() {
        assertEquals("أهلاً سامي", r("{{#pick}}أهلاً {{customer_name}}{{/pick}}", "customer_name" to "سامي").text)
    }

    @Test fun values_areNeverReinterpreted() {
        val x = r("مرحباً {{customer_name}} {{usage}}", "customer_name" to "{{password}}{{#if a}}x{{/if}}", "usage" to "5", "password" to "S3CRET")
        assertEquals("مرحباً {{password}}{{#if a}}x{{/if}} 5", x.text)
    }

    @Test fun sensitive_detectedInAnyBranchAndDefaultForm() {
        assertTrue(TemplateEngine.usesSensitive("{{#if x}}{{password}}{{/if}}"))
        assertTrue(TemplateEngine.usesSensitive("{{password|—}}"))
        assertFalse(TemplateEngine.usesSensitive("{{#if password}}نعم{{/if}}"))
        assertEquals(listOf("customer_name", "usage"), TemplateEngine.variablesOf("{{ customer_name|x }} {{#if a}}{{usage}}{{/if}}"))
    }

    @Test fun validate_acceptsGoodTemplates() {
        assertTrue(TemplateEngine.validate("{{greeting}} {{#if a}}x{{#else}}y{{/if}} {{#pick}}a||b{{/pick}} {{#unless b}}z{{/unless}}").isEmpty())
        assertTrue(TemplateEngine.validate("نص عادي {{customer_name}}").isEmpty())
        assertTrue(TemplateEngine.validate("{{#if a}}{{#pick}}a||b{{/pick}}{{/if}}").isEmpty())
        assertTrue(TemplateEngine.validate("{{#pick}}{{#if a}}x{{/if}}||b{{/pick}}").isEmpty())
    }

    private fun codes(b: String) = TemplateEngine.validate(b).map { it.code }

    @Test fun validate_rejectsBrokenStructure() {
        assertEquals(listOf(TemplateEngine.IssueCode.UNCLOSED), codes("{{#if a}}x"))
        assertEquals(listOf(TemplateEngine.IssueCode.STRAY_CLOSE), codes("x{{/if}}"))
        assertTrue(TemplateEngine.IssueCode.NESTED in codes("{{#if a}}{{#if b}}x{{/if}}{{/if}}"))
        assertTrue(TemplateEngine.IssueCode.NESTED in codes("{{#pick}}a{{#pick}}b||c{{/pick}}||d{{/pick}}"))
        assertTrue(TemplateEngine.IssueCode.ELSE_MISPLACED in codes("{{#else}}x"))
        assertTrue(TemplateEngine.IssueCode.ELSE_MISPLACED in codes("{{#if a}}x{{#else}}y{{#else}}z{{/if}}"))
        assertTrue(TemplateEngine.IssueCode.UNKNOWN_TAG in codes("{{#if}}x{{/if}}"))
        assertTrue(TemplateEngine.IssueCode.UNKNOWN_TAG in codes("{{#foo}}"))
        assertTrue(TemplateEngine.IssueCode.STRAY_CLOSE in codes("{{#if a}}x{{/unless}}"))
        assertTrue(TemplateEngine.IssueCode.EMPTY_ALTERNATIVE in codes("{{#pick}}a||{{/pick}}"))
    }

    @Test fun context_greetingNameDays() {
        assertEquals("صباح الخير", SupportContext.greeting(9)); assertEquals("مساء الخير", SupportContext.greeting(14)); assertEquals("مساء الخير", SupportContext.greeting(2))
        assertEquals("سامي", SupportContext.firstName("  سامي  أحمد ")); assertEquals(null, SupportContext.firstName("  "))
        val day = 86_400_000L
        assertEquals(3L, SupportContext.daysLeft(3 * day, 0)); assertEquals(1L, SupportContext.daysLeft(1, 0)); assertEquals(0L, SupportContext.daysLeft(-5, 0)); assertEquals(null, SupportContext.daysLeft(null, 0))
    }

    @Test fun recommendVariant_byContext() {
        val all = setOf("STANDARD", "SHORT", "DETAILED")
        assertEquals("DETAILED", SupportContext.recommendVariant(all, repeated = true, firstReply = true, lastCustomerMessageLength = 10))
        assertEquals("SHORT", SupportContext.recommendVariant(all, repeated = false, firstReply = false, lastCustomerMessageLength = 12))
        assertEquals("STANDARD", SupportContext.recommendVariant(all, repeated = false, firstReply = true, lastCustomerMessageLength = 12))
        assertEquals("STANDARD", SupportContext.recommendVariant(setOf("STANDARD"), repeated = true, firstReply = false, lastCustomerMessageLength = 5))
        assertEquals("FORMAL", SupportContext.recommendVariant(setOf("FORMAL"), repeated = false, firstReply = true, lastCustomerMessageLength = 5))
    }

    @Test fun conversation_latestMessageOutweighsEarlier() {
        val top = TopicClassifier.classifyConversation(listOf("الانترنت بطيء", "الان انقطع الانترنت")).first().topic.code
        assertEquals("OUTAGE", top)
        assertEquals("SLOW", TopicClassifier.classifyConversation(listOf("الانترنت بطيء")).first().topic.code)
        assertTrue(TopicClassifier.classifyConversation(listOf("مرحبا")).isEmpty())
    }

    @Test fun newTopics_detected_andThanksNotForComplaints() {
        assertEquals("PAYMENT", TopicClassifier.classify("كم سعر الباقة").first().topic.code)
        assertEquals("THANKS", TopicClassifier.classify("شكرا لكم").first().topic.code)
        assertTrue(TopicClassifier.classify("ما اشتغل الانترنت").none { it.topic.code == "THANKS" })
    }

    @Test fun suggestFromConversation_ranksByTopicWeights() {
        val refs = listOf(ReplySuggester.TemplateRef("slow", setOf("SLOW"), false, 0), ReplySuggester.TemplateRef("out", setOf("OUTAGE"), false, 0))
        val s = ReplySuggester.suggestFromConversation(listOf("بطيء", "انقطع"), refs)
        assertEquals(listOf("out", "slow"), s.templateIds)
    }

    private fun item(id: String, title: String, topics: Set<String> = emptySet(), fav: Boolean = false, use: Int = 0, body: String = "", cat: String = "عام", catId: String = "c1") =
        TemplateSearch.Item(id, title, catId, cat, topics, fav, use, listOf(body))

    @Test fun search_matchesTitleTopicCategoryBody_arabicNormalized() {
        val items = listOf(
            item("a", "رد على بطء الإنترنت", setOf("SLOW"), body = "نعتذر"),
            item("b", "ترحيب", body = "أهلاً بك في الشبكة", cat = "الأسعار"),
            item("c", "عام", setOf("OUTAGE"))
        )
        assertEquals(listOf("a"), TemplateSearch.search(items, TemplateSearch.Filter("انترنت")).map { it.id })       // إ ← ا
        assertEquals(listOf("c"), TemplateSearch.search(items, TemplateSearch.Filter("انقطاع"), topicLabels = DefaultTopics.all.associate { it.code to it.label }).map { it.id })       // من اسم الموضوع
        assertEquals(listOf("b"), TemplateSearch.search(items, TemplateSearch.Filter("اسعار")).map { it.id })        // من التصنيف
        assertEquals(listOf("b"), TemplateSearch.search(items, TemplateSearch.Filter("اهلا الشبكه")).map { it.id }) // كلمتان في النص
        assertTrue(TemplateSearch.search(items, TemplateSearch.Filter("غير موجود")).isEmpty())
    }

    @Test fun search_filtersAndOrdering() {
        val items = listOf(
            item("a", "أ", setOf("SLOW"), fav = false, use = 5), item("b", "ب", setOf("SLOW"), fav = true, use = 1),
            item("c", "ج", setOf("OUTAGE"), use = 50), item("d", "د", catId = "c2")
        )
        assertEquals(listOf("b", "a"), TemplateSearch.search(items, TemplateSearch.Filter(topic = "SLOW")).map { it.id })
        assertEquals(listOf("b"), TemplateSearch.search(items, TemplateSearch.Filter(favoritesOnly = true)).map { it.id })
        assertEquals(listOf("d"), TemplateSearch.search(items, TemplateSearch.Filter(categoryId = "c2")).map { it.id })
        assertEquals(listOf("c", "b", "a", "d"), TemplateSearch.search(items, TemplateSearch.Filter(), suggestedIds = setOf("c")).map { it.id })
        assertEquals(listOf("c"), TemplateSearch.search(items, TemplateSearch.Filter(suggestedOnly = true), suggestedIds = setOf("c")).map { it.id })
    }
}
