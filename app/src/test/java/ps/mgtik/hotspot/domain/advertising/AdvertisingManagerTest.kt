package ps.mgtik.hotspot.domain.advertising

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.advertising.AdLoginResolver.Resolution

/** اختبارات على راوتر ومخزن وهميين في الذاكرة: تثبت منطق إدارة الحالة والسجل لا سلوك الراوتر الحقيقي. */
class AdvertisingManagerTest {
    private val path = "hotspot/login.html"
    private val original = listOf(
        "<html><head><title>دخول</title></head>", "<body>",
        "<form name=\"login\" action=\"\$(link-login-only)\"><input name=\"username\"></form>", "</body></html>"
    ).joinToString("\n")
    private val popup = AdSpec(kind = AdKind.POPUP, content = AdContent(title = "t", text = "x"))
    private val ticker = AdSpec(kind = AdKind.TICKER, content = AdContent(messages = listOf("tick")))

    private class FakeGateway(var files: MutableMap<String, ByteArray>) : AdPageGateway {
        var writes = 0; var reads = 0; var resolveCalls = 0
        var resolution: Resolution = Resolution.Resolved(LoginCandidate("hotspot/login.html", listOf("hs1")))
        override fun routerKey() = "r1"
        override suspend fun resolveLogin(): Resolution { resolveCalls++; return resolution }
        override suspend fun read(path: String): ByteArray { reads++; return files[path]?.copyOf() ?: throw AdException(AdErr.PAGE_NOT_FOUND, path) }
        override suspend fun write(path: String, bytes: ByteArray) { writes++; files[path] = bytes.copyOf() }
    }
    private class FakeBackups : AdBackupStore {
        var saved: OriginalBackup? = null
        override fun hasOriginal(routerKey: String) = saved != null
        override fun saveOriginalIfAbsent(routerKey: String, path: String, bytes: ByteArray): Boolean { if (saved == null) saved = OriginalBackup(path, bytes, "x", 1L); return true }
        override fun loadOriginal(routerKey: String) = saved
    }
    private class FakeStore : AdRecordStore {
        val rows = MutableStateFlow<Map<String, StoredAd>>(emptyMap())
        override fun observe(routerKey: String): Flow<List<StoredAd>> = rows.map { it.values.toList() }
        override suspend fun find(routerKey: String, id: String): StoredAd? = rows.value[id]
        override suspend fun save(ad: StoredAd) { rows.value = rows.value + (ad.record.id to ad) }
        override suspend fun delete(routerKey: String, id: String) { rows.value = rows.value - id }
    }
    private class FakeTemplates : AdTemplateStore {
        val rows = MutableStateFlow<Map<String, AdTemplate>>(emptyMap())
        override fun observe(): Flow<List<AdTemplate>> = rows.map { it.values.toList() }
        override suspend fun find(id: String) = rows.value[id]
        override suspend fun save(t: AdTemplate) { rows.value = rows.value + (t.id to t) }
        override suspend fun delete(id: String) { rows.value = rows.value - id }
    }

    private val gw = FakeGateway(mutableMapOf(path to original.toByteArray()))
    private val store = FakeStore()
    private val tpls = FakeTemplates()
    private var now = 1000L
    private var counter = 0
    private val manager = AdvertisingManager(gw, AdPageEngine(gw, FakeBackups()), store, tpls, { now }, { "AD-" + (++counter) })

    private fun text() = String(gw.files[path]!!, Charsets.UTF_8)
    private fun blocks() = Regex("MGTIK_ADVERTISEMENT_START:([A-Za-z0-9_-]+)").findAll(text()).map { it.groupValues[1] }.toList()
    private fun codeOf(block: suspend () -> Unit): String = try { runBlocking { block() }; "OK" } catch (e: AdException) { e.code }
    private fun host() = AdBlockCodec.listIds(text()).fold(text()) { h, id -> (AdBlockCodec.remove(h, id) as AdBlockCodec.Edit.Ok).html }

    @Test fun `create is local only, validated and named`() = runBlocking {
        assertEquals(AdErr.INVALID, codeOf { manager.create("n", AdSpec(kind = AdKind.POPUP)) })
        assertEquals(AdErr.INVALID, codeOf { manager.create("x".repeat(61), popup) })
        val ad = manager.create("  عرض رمضان ", popup)
        assertEquals("عرض رمضان", ad.record.name); assertEquals(AdInstallStatus.NOT_INSTALLED, ad.installStatus)
        assertEquals(0, gw.writes + gw.reads + gw.resolveCalls)
    }

    @Test fun `several ads live side by side as independent blocks and the host page is never changed`() = runBlocking {
        val a = manager.create("a", popup); val b = manager.create("b", ticker)
        manager.install(a.record.id); manager.install(b.record.id)
        assertEquals(listOf("AD-1", "AD-2"), blocks()); assertEquals(original, host())
        manager.update(a.record.id, "a2", popup.copy(content = AdContent(title = "changed")))
        assertTrue(text().contains("changed")); assertEquals(original, host()); assertEquals(2, blocks().size)
        manager.setEnabled(b.record.id, false)
        assertTrue(text().contains(AdBlockCodec.DISABLED_BODY)); assertEquals(AdInstallStatus.DISABLED, store.rows.value["AD-2"]!!.installStatus)
        manager.setEnabled(b.record.id, true); assertFalse(text().contains(AdBlockCodec.DISABLED_BODY))
        manager.removeFromRouter(a.record.id); assertEquals(listOf("AD-2"), blocks()); assertEquals(original, host())
        manager.removeFromRouter(b.record.id); assertEquals(original, text())
    }

    @Test fun `update of an uninstalled ad stays local and of an installed ad rewrites only its block`() = runBlocking {
        val a = manager.create("a", popup)
        manager.update(a.record.id, "renamed", popup.copy(content = AdContent(title = "z")))
        assertEquals(0, gw.writes); assertEquals("renamed", store.rows.value["AD-1"]!!.record.name)
        manager.install(a.record.id); val w = gw.writes
        manager.update(a.record.id, "renamed", popup.copy(content = AdContent(title = "z")))
        assertEquals("identical body ⇒ no upload", w, gw.writes)
        assertEquals(AdErr.INVALID, codeOf { manager.update(a.record.id, "n", AdSpec(kind = AdKind.TICKER)) })
    }

    @Test fun `resetViews bumps the token inside the installed block`() = runBlocking {
        val a = manager.create("a", popup); manager.install(a.record.id)
        val before = Regex("&quot;tok&quot;:(\\d+)").find(text())!!.groupValues[1].toInt()
        manager.resetViews(a.record.id)
        assertEquals(before + 1, Regex("&quot;tok&quot;:(\\d+)").find(text())!!.groupValues[1].toInt())
        assertEquals(before + 1, store.rows.value["AD-1"]!!.record.spec.rules.resetToken)
    }

    @Test fun `duplicate is a local copy`() = runBlocking {
        val a = manager.create("a", popup); manager.install(a.record.id)
        val c = manager.duplicate(a.record.id, "a copy")
        assertEquals("a copy", c.record.name); assertNull(c.record.installedAt); assertEquals(a.record.spec, c.record.spec); assertEquals(1, blocks().size)
    }

    @Test fun `refreshAll reads the page once and reports unknown blocks`() = runBlocking {
        val a = manager.create("a", popup); val b = manager.create("b", ticker)
        manager.install(a.record.id); manager.install(b.record.id)
        val foreign = (AdBlockCodec.upsert(text(), "AD-OTHER", AdRenderer.render("AD-OTHER", popup)) as AdBlockCodec.Edit.Ok).html
        gw.files[path] = foreign.toByteArray(); val r0 = gw.reads
        val r = manager.refreshAll()
        assertEquals(1, gw.reads - r0); assertEquals(listOf("AD-OTHER"), r.unknownIds)
        assertTrue(r.ads.all { it.ad.installStatus == AdInstallStatus.INSTALLED })
        assertEquals(AdErr.NEEDS_CONFIRM, codeOf { manager.removeUnknown("AD-OTHER", false) })
        manager.removeUnknown("AD-OTHER", true); assertFalse(blocks().contains("AD-OTHER"))
        assertEquals(AdErr.INVALID, codeOf { manager.removeUnknown("AD-1", true) })
    }

    @Test fun `refreshAll with no ads never touches the router`() = runBlocking {
        val r = manager.refreshAll(); assertTrue(r.ads.isEmpty()); assertEquals(0, gw.reads + gw.resolveCalls)
    }

    @Test fun `external modification is detected per ad and needs confirmation`() = runBlocking {
        val a = manager.create("a", popup); val b = manager.create("b", ticker)
        manager.install(a.record.id); manager.install(b.record.id)
        assertTrue(text().contains("tick</")); gw.files[path] = text().replace("tick</", "HACKED</").toByteArray()
        val r = manager.refreshAll().ads.associate { it.ad.record.id to it.ad.installStatus }
        assertEquals(AdInstallStatus.INSTALLED, r["AD-1"]); assertEquals(AdInstallStatus.MODIFIED_EXTERNALLY, r["AD-2"])
        assertEquals(AdErr.MODIFIED_EXTERNALLY, codeOf { manager.setEnabled(b.record.id, false) })
        manager.setEnabled(b.record.id, false, confirmOverwriteModified = true); assertFalse(text().contains("HACKED"))
    }

    @Test fun `deleteLocal is refused while installed`() = runBlocking {
        val a = manager.create("a", popup); manager.install(a.record.id)
        assertEquals(AdErr.INVALID, codeOf { manager.deleteLocal(a.record.id) })
        manager.removeFromRouter(a.record.id); manager.deleteLocal(a.record.id); assertTrue(store.rows.value.isEmpty())
    }

    @Test fun `user templates can be saved, updated and deleted but built-ins are read-only`() = runBlocking {
        val t = manager.saveTemplate("قالبي", popup)
        assertFalse(t.builtIn); assertEquals(t.id, t.spec.templateId); assertEquals(popup.content, manager.template(t.id)!!.spec.content)
        now = 5000; val t2 = manager.saveTemplate("قالبي 2", ticker, t.id)
        assertEquals(t.createdAt, t2.createdAt); assertEquals(5000L, t2.updatedAt); assertEquals(AdKind.TICKER, manager.template(t.id)!!.spec.kind)
        assertEquals(AdErr.INVALID, codeOf { manager.saveTemplate(" ", popup) })
        assertEquals(AdErr.INVALID, codeOf { manager.saveTemplate("x", AdSpec(kind = AdKind.POPUP)) })
        assertEquals(AdErr.INVALID, codeOf { manager.saveTemplate("x", popup, "builtin.popup_offer") })
        assertEquals(AdErr.INVALID, codeOf { manager.deleteTemplate("builtin.popup_offer") })
        assertNotNull(manager.template("builtin.popup_offer"))
        manager.deleteTemplate(t.id); assertNull(manager.template(t.id))
    }

    @Test fun `an ad created from a template is a copy so later template edits do not change it`() = runBlocking {
        val t = manager.saveTemplate("t", popup)
        val ad = manager.create("a", t.instantiate())
        manager.saveTemplate("t", popup.copy(content = AdContent(title = "NEW")), t.id)
        assertEquals("t", store.rows.value[ad.record.id]!!.record.spec.content.title)
    }

    @Test fun `ambiguous login page is reported and resolved explicitly`() = runBlocking {
        gw.resolution = Resolution.Ambiguous(listOf(LoginCandidate("hotspot/login.html", listOf("a")), LoginCandidate("hs2/login.html", listOf("b"))))
        gw.files["hs2/login.html"] = original.toByteArray()
        val a = manager.create("a", popup)
        assertEquals(AdErr.AMBIGUOUS_PAGE, codeOf { manager.install(a.record.id) })
        manager.selectLoginPage("hs2/login.html"); manager.install(a.record.id)
        assertTrue(String(gw.files["hs2/login.html"]!!).contains("MGTIK_ADVERTISEMENT_START:AD-1"))
        assertEquals(AdErr.INVALID, codeOf { manager.selectLoginPage("evil/login.html") })
    }
}
