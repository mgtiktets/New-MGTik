package ps.mgtik.hotspot.domain.advertising

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.advertising.AdBlockCodec.Edit
import ps.mgtik.hotspot.domain.advertising.AdBlockCodec.Refusal

class AdBlockCodecTest {
    private val id = "AD-1"
    private val page = listOf(
        "<html><head><title>Login</title><style>body{margin:0}</style></head>",
        "<body>",
        "<form name=\"login\" action=\"\$(link-login-only)\" method=\"post\">",
        "<input type=\"text\" name=\"username\"><input type=\"password\" name=\"password\">",
        "<input type=\"hidden\" name=\"dst\" value=\"\$(link-orig)\">",
        "</form>",
        "<script>document.login.username.focus();</script>",
        "</body></html>"
    ).joinToString("\n")
    private val both = AdSpec(kind = AdKind.POPUP, content = AdContent(title = "t", text = "x"))
    private val body = AdRenderer.render(id, both)

    private fun ok(e: Edit): String = (e as Edit.Ok).html
    private fun blocks(html: String) = Regex("MGTIK_ADVERTISEMENT_START").findAll(html).count()

    private fun record(basePage: String, installedBody: String, revision: Int = 1, installed: Boolean = true) = AdRecord(
        id = id, routerId = "r1", name = "n", spec = both, enabled = true,
        installedHash = AdBlockCodec.bodyHash(installedBody), hostHash = AdBlockCodec.hostHash(basePage, id),
        revision = revision, createdAt = 1L, updatedAt = 1L, installedAt = if (installed) 1L else null
    )

    @Test fun `install on a page without an ad adds one block and keeps the host intact`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        assertEquals(1, blocks(out))
        assertTrue(out.indexOf("MGTIK_ADVERTISEMENT_START") < out.lastIndexOf("</body>"))
        assertTrue(AdBlockCodec.safeEditCheck(page, out, id))
        assertTrue(out.contains("\$(link-login-only)") && out.contains("document.login.username.focus()"))
    }

    @Test fun `remove restores the original page exactly`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        assertEquals(page, ok(AdBlockCodec.remove(out, id)))
        assertEquals(page, ok(AdBlockCodec.remove(page, id)))
    }

    @Test fun `install many times never duplicates`() {
        val once = ok(AdBlockCodec.upsert(page, id, body))
        val twice = ok(AdBlockCodec.upsert(once, id, body))
        assertEquals(once, twice)
        assertEquals(1, blocks(twice))
    }

    @Test fun `update replaces only the block`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        val body2 = AdRenderer.render(id, both.copy(content = AdContent(title = "new text")))
        val out2 = ok(AdBlockCodec.upsert(out, id, body2))
        assertEquals(1, blocks(out2))
        assertTrue(out2.contains("new text"))
        assertTrue(AdBlockCodec.safeEditCheck(out, out2, id))
        assertEquals(page, ok(AdBlockCodec.remove(out2, id)))
    }

    @Test fun `crlf pages keep crlf and still detect as installed`() {
        val crlf = page.replace("\n", "\r\n")
        val out = ok(AdBlockCodec.upsert(crlf, id, body))
        assertFalse(out.replace("\r\n", "").contains("\n"))
        assertEquals(crlf, ok(AdBlockCodec.remove(out, id)))
        assertEquals(AdInstallStatus.INSTALLED, AdDetector.detect(out, record(crlf, body), id).status)
    }

    @Test fun `detection states`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        assertEquals(AdInstallStatus.NOT_INSTALLED, AdDetector.detect(page, null, id).status)
        assertEquals(AdInstallStatus.NOT_INSTALLED, AdDetector.detect(page, record(page, body, installed = false), id).status)
        assertEquals(AdInstallStatus.INSTALLED, AdDetector.detect(out, record(page, body), id).status)
        assertEquals(AdInstallStatus.UPDATED, AdDetector.detect(out, record(page, body, revision = 2), id).status)
        assertEquals(AdInstallStatus.MISSING, AdDetector.detect(page, record(page, body), id).status)
        assertEquals(AdInstallStatus.ERROR, AdDetector.detect(null, record(page, body), id).status)
        assertEquals(AdInstallStatus.ERROR, AdDetector.detect(out, null, id).status)
    }

    @Test fun `disable and enable without recreating`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        val off = ok(AdBlockCodec.upsert(out, id, AdBlockCodec.DISABLED_BODY))
        assertEquals(1, blocks(off))
        assertEquals(AdInstallStatus.DISABLED, AdDetector.detect(off, record(page, AdBlockCodec.DISABLED_BODY, revision = 2), id).status)
        assertTrue(AdBlockCodec.safeEditCheck(page, off, id))
        assertEquals(out, ok(AdBlockCodec.upsert(off, id, body)))
    }

    @Test fun `repair after the block was deleted by hand`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        val deleted = ok(AdBlockCodec.remove(out, id))
        val rec = record(page, body)
        assertEquals(AdInstallStatus.MISSING, AdDetector.detect(deleted, rec, id).status)
        val repaired = ok(AdBlockCodec.upsert(deleted, id, body))
        assertEquals(out, repaired)
        assertEquals(AdInstallStatus.INSTALLED, AdDetector.detect(repaired, rec, id).status)
    }

    @Test fun `manual edit of the block is detected`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        val edited = out.replace("tick", "hacked")
        assertEquals(AdInstallStatus.MODIFIED_EXTERNALLY, AdDetector.detect(edited, record(page, body), id).status)
    }

    @Test fun `external change to the host page is flagged but not an error`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        val changedHost = out.replace("focus()", "focus();var z=1")
        val d = AdDetector.detect(changedHost, record(page, body), id)
        assertEquals(AdInstallStatus.INSTALLED, d.status)
        assertTrue(d.hostChanged)
        assertFalse(AdDetector.detect(out, record(page, body), id).hostChanged)
    }

    @Test fun `corrupt or duplicated markers are an error and are never rewritten`() {
        val out = ok(AdBlockCodec.upsert(page, id, body))
        val noEnd = out.replace(AdBlockCodec.endMarker(id), "")
        val dup = out.replace("</body>", AdBlockCodec.startMarker(id) + "</body>")
        for (bad in listOf(noEnd, dup)) {
            assertEquals(AdInstallStatus.ERROR, AdDetector.detect(bad, record(page, body), id).status)
            assertTrue(AdBlockCodec.upsert(bad, id, body) is Edit.Refused)
            assertTrue(AdBlockCodec.remove(bad, id) is Edit.Refused)
        }
    }

    @Test fun `refusals`() {
        assertEquals(Refusal.NO_ANCHOR, (AdBlockCodec.upsert("<html>no body end", id, body) as Edit.Refused).reason)
        assertEquals(Refusal.INVALID_ID, (AdBlockCodec.upsert(page, "a b", body) as Edit.Refused).reason)
        assertEquals(Refusal.INVALID_ID, (AdBlockCodec.upsert(page, "x --> y", body) as Edit.Refused).reason)
        assertEquals(Refusal.INVALID_BODY, (AdBlockCodec.upsert(page, id, "<!-- MGTIK_ADVERTISEMENT_END:AD-1 -->") as Edit.Refused).reason)
        assertEquals(Refusal.INVALID_BODY, (AdBlockCodec.upsert(page, id, "  ") as Edit.Refused).reason)
    }

    @Test fun `foreign mgtik blocks are reported`() {
        val other = ok(AdBlockCodec.upsert(page, "AD-2", body.replace(id, "AD-2")))
        assertEquals(listOf("AD-2"), AdDetector.detect(other, null, id).otherIds)
    }
}
