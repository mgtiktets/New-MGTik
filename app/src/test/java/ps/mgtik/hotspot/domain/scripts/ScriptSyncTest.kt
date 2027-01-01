package ps.mgtik.hotspot.domain.scripts

import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptSyncTest {
    private val hash = ScriptSync.fingerprint("a")
    private val linked = LinkedScript("l1", "*1", "job", hash, hash, hash)

    @Test fun states() {
        assertEquals(ScriptSyncState.SYNCED, ScriptSync.state("a", null, "a"))
        assertEquals(ScriptSyncState.LOCAL_CHANGED, ScriptSync.state("b", "a", "a"))
        assertEquals(ScriptSyncState.ROUTER_CHANGED, ScriptSync.state("a", "a", "b"))
        assertEquals(ScriptSyncState.CONFLICT, ScriptSync.state("c", "a", "b"))
    }

    @Test fun fingerprintIgnoresLineEndings() =
        assertEquals(ScriptSync.fingerprint("a\nb"), ScriptSync.fingerprint("a\r\nb\r\n"))

    @Test fun renameWithSameContentKeepsIdentity() {
        val m = ScriptSync.match(listOf(linked), listOf(RemoteScript("*9", "renamed", "a")))
        assertEquals("renamed", m.matched["l1"]?.name)
    }

    @Test fun reusedIdWithOtherContentIsNotMatched() {
        val m = ScriptSync.match(listOf(linked), listOf(RemoteScript("*1", "other", "zzz")))
        assertEquals(setOf("l1"), m.missing)
        assertEquals(1, m.unknown.size)
    }
}
