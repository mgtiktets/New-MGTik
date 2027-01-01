package ps.mgtik.hotspot.domain.advertising

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

/** اختبارات المحرك على راوتر وهمي في الذاكرة: تثبت المنطق (التحقق، التراجع، القفل) لا سلوك RouterOS/FTP الحقيقي. */
class AdPageEngineTest {
    private val path = "hotspot/login.html"
    private val id = "AD-1"
    private val original = listOf(
        "<html><head><meta charset=\"utf-8\"><title>دخول</title></head>",
        "<body>",
        "<form name=\"login\" action=\"\$(link-login-only)\" method=\"post\">",
        "<input name=\"username\"><input name=\"password\" type=\"password\">",
        "</form>",
        "</body></html>"
    ).joinToString("\n")
    private val originalBytes = original.toByteArray(Charsets.UTF_8)
    private val cfg = AdSpec(kind = AdKind.POPUP, content = AdContent(title = "t", text = "x"))
    private val body = AdRenderer.render(id, cfg)
    private val target = AdPageEngine.Target("r1", path)

    private class FakeGateway(var files: MutableMap<String, ByteArray>) : AdPageGateway {
        var writes = 0
        var failWrites = 0
        var corruptNextWrite = false
        var gate: CompletableDeferred<Unit>? = null
        override fun routerKey() = "r1"
        override suspend fun resolveLogin(): AdLoginResolver.Resolution =
            AdLoginResolver.Resolution.Resolved(LoginCandidate("hotspot/login.html", listOf("hs1")))
        override suspend fun read(path: String): ByteArray {
            gate?.await()
            return files[path]?.copyOf() ?: throw AdException(AdErr.PAGE_NOT_FOUND, path)
        }
        override suspend fun write(path: String, bytes: ByteArray) {
            writes++
            if (failWrites > 0) {
                failWrites--
                files[path] = bytes.copyOf(bytes.size / 2)
                throw java.io.IOException("connection lost")
            }
            files[path] = if (corruptNextWrite) { corruptNextWrite = false; bytes + 32.toByte() } else bytes.copyOf()
        }
    }

    private class FakeBackups : AdBackupStore {
        var saved: OriginalBackup? = null
        var failSave = false
        override fun hasOriginal(routerKey: String) = saved != null
        override fun saveOriginalIfAbsent(routerKey: String, path: String, bytes: ByteArray): Boolean {
            if (saved != null) return true
            if (failSave) return false
            saved = OriginalBackup(path, bytes, AdBlockCodec.sha256Hex(String(bytes, Charsets.UTF_8)), 1L)
            return true
        }
        override fun loadOriginal(routerKey: String) = saved
    }

    private val gw = FakeGateway(mutableMapOf(path to originalBytes))
    private val backups = FakeBackups()
    private val engine = AdPageEngine(gw, backups)

    private fun text() = String(gw.files[path]!!, Charsets.UTF_8)
    private fun record(res: AdPageEngine.ApplyResult, revision: Int = 1) = AdRecord(
        id, "r1", "n", cfg, true, res.bodyHash, res.hostHash, revision, 1L, 1L, 1L
    )
    private fun codeOf(block: suspend () -> Unit): String =
        try { runBlocking { block() }; "OK" } catch (e: AdException) { e.code }

    @Test fun `install saves the original once then writes and verifies`() = runBlocking {
        val res = engine.apply(target, id, body, null)
        assertTrue(res.changed)
        assertEquals(1, Regex("MGTIK_ADVERTISEMENT_START").findAll(text()).count())
        assertArrayEquals(originalBytes, backups.saved!!.bytes)
        assertEquals(AdBlockCodec.sha256Hex(original), res.hostHash)
        assertEquals(AdInstallStatus.INSTALLED, engine.detect(target, id, record(res)).status)
    }

    @Test fun `repeating install does not upload again`() = runBlocking {
        val res = engine.apply(target, id, body, null)
        val writesAfterFirst = gw.writes
        val again = engine.apply(target, id, body, record(res))
        assertFalse(again.changed)
        assertEquals(writesAfterFirst, gw.writes)
    }

    @Test fun `update keeps a single block and the backup stays the original`() = runBlocking {
        val res = engine.apply(target, id, body, null)
        val body2 = AdRenderer.render(id, cfg.copy(content = AdContent(title = "new text")))
        engine.apply(target, id, body2, record(res))
        assertEquals(1, Regex("MGTIK_ADVERTISEMENT_START").findAll(text()).count())
        assertTrue(text().contains("new text"))
        assertArrayEquals(originalBytes, backups.saved!!.bytes)
    }

    @Test fun `remove restores the page byte for byte`() = runBlocking {
        val res = engine.apply(target, id, body, null)
        engine.apply(target, id, null, record(res))
        assertArrayEquals(originalBytes, gw.files[path])
    }

    @Test fun `modified block is not overwritten without confirmation`() = runBlocking {
        val res = engine.apply(target, id, body, null)
        gw.files[path] = text().replace("tick", "hacked").toByteArray(Charsets.UTF_8)
        val before = gw.files[path]!!.copyOf()
        assertEquals(AdErr.MODIFIED_EXTERNALLY, codeOf { engine.apply(target, id, body, record(res)) })
        assertArrayEquals(before, gw.files[path])
        engine.apply(target, id, body, record(res), confirmOverwriteModified = true)
        assertFalse(text().contains("hacked"))
    }

    @Test fun `unknown block without a local record is treated as external`() = runBlocking {
        engine.apply(target, id, body, null)
        val body2 = AdRenderer.render(id, cfg.copy(content = AdContent(title = "other")))
        assertEquals(AdErr.MODIFIED_EXTERNALLY, codeOf { engine.apply(target, id, body2, null) })
    }

    @Test fun `interrupted upload is rolled back and verified`() = runBlocking {
        gw.failWrites = 1
        assertEquals(AdErr.ROLLED_BACK, codeOf { engine.apply(target, id, body, null) })
        assertArrayEquals(originalBytes, gw.files[path])
    }

    @Test fun `interrupted upload that cannot be rolled back is reported and restorable`() = runBlocking {
        gw.failWrites = 99
        assertEquals(AdErr.ROLLBACK_FAILED, codeOf { engine.apply(target, id, body, null) })
        assertFalse(originalBytes.contentEquals(gw.files[path]))
        gw.failWrites = 0
        assertEquals(AdErr.NEEDS_CONFIRM, codeOf { engine.restoreOriginal(target, confirmed = false) })
        assertTrue(engine.restoreOriginal(target, confirmed = true))
        assertArrayEquals(originalBytes, gw.files[path])
    }

    @Test fun `silent corruption on the router is caught by the read-back`() = runBlocking {
        gw.corruptNextWrite = true
        assertEquals(AdErr.ROLLED_BACK, codeOf { engine.apply(target, id, body, null) })
        assertArrayEquals(originalBytes, gw.files[path])
    }

    @Test fun `refusals write nothing and keep no backup`() = runBlocking {
        gw.files[path] = "<html>no body end".toByteArray()
        assertEquals(AdErr.NO_ANCHOR, codeOf { engine.apply(target, id, body, null) })
        gw.files[path] = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x41)
        assertEquals(AdErr.NOT_UTF8, codeOf { engine.apply(target, id, body, null) })
        assertEquals(0, gw.writes)
        assertNull(backups.saved)
    }

    @Test fun `backup failure aborts before any write`() = runBlocking {
        backups.failSave = true
        assertEquals(AdErr.BACKUP_FAILED, codeOf { engine.apply(target, id, body, null) })
        assertEquals(0, gw.writes)
        assertArrayEquals(originalBytes, gw.files[path])
    }

    @Test fun `restore refuses a backup of another file`() = runBlocking {
        backups.saved = OriginalBackup("other/login.html", originalBytes, "x", 1L)
        assertEquals(AdErr.PATH_MISMATCH, codeOf { engine.restoreOriginal(target, true) })
    }

    @Test fun `host change after install is reported by detect`() = runBlocking {
        val res = engine.apply(target, id, body, null)
        gw.files[path] = text().replace("</form>", "</form><p>x</p>").toByteArray(Charsets.UTF_8)
        val d = engine.detect(target, id, record(res))
        assertEquals(AdInstallStatus.INSTALLED, d.status)
        assertTrue(d.hostChanged)
    }

    @Test fun `a second operation while one is running is rejected as busy`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        gw.gate = gate
        val first = async { engine.apply(target, id, body, null) }
        yield()
        val busy = try { engine.detect(target, id, null); "OK" } catch (e: AdException) { e.code }
        assertEquals(AdErr.BUSY, busy)
        gw.gate = null
        gate.complete(Unit)
        assertTrue(first.await().changed)
    }
}
