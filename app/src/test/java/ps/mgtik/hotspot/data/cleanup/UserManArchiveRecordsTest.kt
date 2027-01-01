package ps.mgtik.hotspot.data.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.userman.UmUser
import java.io.File
import java.nio.file.Files

class UserManArchiveRecordsTest {
    @Test fun archive_isLocalSecretFreeAndRouterScoped() {
        val root = Files.createTempDirectory("um-archive-test").toFile()
        try {
            val files = CleanupRecordFiles(root)
            val user = UmUser(
                id = "*A1",
                name = "alice",
                disabled = true,
                packageName = "gold",
                comment = "retired",
                password = "must-not-be-stored",
                extras = mapOf("password-hash" to "hidden", "shared-secret" to "hidden-too", "note" to "kept")
            )

            files.archiveUmUser(user, "192.0.2.1", 1_800_000_000_000L)
            files.archiveUmUser(user, "192.0.2.1", 1_800_000_000_001L) // duplicate on the same router is idempotent
            files.archiveUmUser(user, "192.0.2.2", 1_800_000_000_002L)

            val archived = files.readUmUserArchive()
            assertEquals(2, archived.size)
            assertEquals(setOf("192.0.2.1", "192.0.2.2"), archived.map { it.routerHost }.toSet())
            assertTrue(archived.all { it.username == "alice" && it.profile == "gold" && it.disabled })
            val raw = File(File(root, "cleanup_records"), "um-users-archive.tsv").readText()
            assertFalse(raw.contains("must-not-be-stored"))
            assertFalse(raw.contains("hidden-too"))
            assertTrue(raw.contains("note=kept"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun archiveReader_remainsCompatibleWithLegacyRows() {
        val root = Files.createTempDirectory("um-archive-legacy").toFile()
        try {
            val directory = File(root, "cleanup_records").apply { mkdirs() }
            File(directory, "um-users-archive.tsv").writeText(
                "2026-12-01 10:00:00\t*old\tbob\tsilver\tfalse\tlegacy row\textra=value\n"
            )
            val archived = CleanupRecordFiles(root).readUmUserArchive()
            assertEquals(1, archived.size)
            assertEquals("", archived.single().routerHost)
            assertEquals("*old", archived.single().routerId)
            assertEquals("bob", archived.single().username)
            assertEquals("silver", archived.single().profile)
            assertEquals("legacy row", archived.single().comment)
        } finally {
            root.deleteRecursively()
        }
    }
}
