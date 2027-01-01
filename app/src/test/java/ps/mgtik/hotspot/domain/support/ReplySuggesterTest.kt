package ps.mgtik.hotspot.domain.support

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.support.ReplySuggester.TemplateRef

class ReplySuggesterTest {
    private val templates = listOf(
        TemplateRef("slow", setOf("SLOW"), favorite = false, useCount = 2),
        TemplateRef("slow_fav", setOf("SLOW", "UNSTABLE"), favorite = true, useCount = 0),
        TemplateRef("login", setOf("LOGIN"), favorite = true, useCount = 50),
        TemplateRef("welcome", emptySet(), favorite = true, useCount = 99)
    )

    @Test fun `suggests only templates linked to the detected topic`() {
        val s = ReplySuggester.suggest("الانترنت بطيء", templates)
        assertEquals(listOf("slow_fav", "slow"), s.templateIds)
    }

    @Test fun `no topic means no suggestions and no fabricated reply`() {
        val s = ReplySuggester.suggest("مرحبا", templates)
        assertTrue(s.templateIds.isEmpty()); assertTrue(s.topics.isEmpty())
    }

    @Test fun `flags repeated topic against the last ticket topic`() {
        assertTrue(ReplySuggester.suggest("بطيء", templates, lastTopicCode = "SLOW").repeatedTopic)
        assertFalse(ReplySuggester.suggest("بطيء", templates, lastTopicCode = "LOGIN").repeatedTopic)
    }

    @Test fun `limit is respected`() {
        assertEquals(1, ReplySuggester.suggest("بطيء", templates, limit = 1).templateIds.size)
    }
}
