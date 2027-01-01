package ps.mgtik.hotspot.ui.viewmodel

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.advertising.*

class AdDraftTest {
    private val d = AdDraft.from(AdTemplates.find("builtin.popup_offer")!!, "x")

    @Test fun `a fresh draft from a template is valid and previewable`() {
        assertTrue(d.isValid); assertNotNull(d.previewHtml()); assertEquals("builtin.popup_offer", d.spec.templateId)
    }

    @Test fun `invalid edits surface as issues and block the preview`() {
        val bad = d.content { it.copy(title = "", text = "") }
        assertFalse(bad.isValid); assertNull(bad.previewHtml())
        assertTrue(AdValidator.Issue.FIELD_TOO_LONG in d.copy(name = "x".repeat(61)).issues)
    }

    @Test fun `add, edit, reorder and remove actions with unique ids and a hard cap`() {
        var x = d.copy(spec = d.spec.copy(actions = emptyList()))
        AdActionType.values().forEach { x = x.addAction(it, it.name) }
        assertEquals(AdLimits.MAX_ACTIONS, x.spec.actions.size)
        assertEquals(x.spec.actions.size, x.spec.actions.map { it.id }.toSet().size)
        val first = x.spec.actions.first().id
        x = x.moveAction(first, 1); assertEquals(first, x.spec.actions[1].id)
        x = x.moveAction(first, -5); assertEquals(first, x.spec.actions[1].id)
        x = x.removeAction(first); assertEquals(AdLimits.MAX_ACTIONS - 1, x.spec.actions.size)
        x = x.addAction(AdActionType.CLOSE, "ok"); assertEquals(x.spec.actions.size, x.spec.actions.map { it.id }.toSet().size)
        val id = x.spec.actions.last().id
        assertEquals("zz", x.updateAction(id) { it.copy(label = "zz") }.spec.actions.last().label)
    }

    @Test fun `a new link action is incomplete until a real url is typed`() {
        val x = d.copy(spec = d.spec.copy(actions = emptyList())).addAction(AdActionType.LINK, "go")
        assertTrue(AdValidator.Issue.ACTION_URL_INVALID in x.issues)
        assertTrue(x.updateAction("a1") { it.copy(url = "https://a.test") }.isValid)
    }

    @Test fun `ticker messages add and remove but never go empty`() {
        var t = AdDraft.from(AdTemplates.find("builtin.ticker_news")!!)
        t = t.addMessage().setMessage(1, "second"); assertEquals(listOf(t.spec.content.messages[0], "second"), t.spec.content.messages)
        t = t.removeMessage(0).removeMessage(0); assertEquals(listOf(""), t.spec.content.messages)
        repeat(10) { t = t.addMessage() }; assertEquals(AdLimits.MAX_MESSAGES, t.spec.content.messages.size)
    }

    @Test fun `switching template keeps what the owner wrote`() {
        val mine = d.content { it.copy(title = "Mine", text = "Body") }
        val s = mine.applyTemplate(AdTemplates.find("builtin.alert_info")!!)
        assertEquals("Mine", s.spec.content.title); assertEquals(AdKind.ALERT, s.spec.kind); assertTrue(s.isValid)
    }

    @Test fun `from record`() {
        val r = AdRecord("AD-1", "r", "n", d.spec, true, null, null, 0, 1, 1, null)
        assertEquals(AdDraft("n", d.spec), AdDraft.from(r))
    }
}
