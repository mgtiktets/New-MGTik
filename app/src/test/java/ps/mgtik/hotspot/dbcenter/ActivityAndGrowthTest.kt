package ps.mgtik.hotspot.dbcenter

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActivityAndGrowthTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000_000L

    @Test fun beginFinishProducesSingleEntryWithDuration() {
        val log = ActivityLog(tmp.newFile("a.jsonl"), clock = { now })
        val h = log.begin(ActivityType.CLEANUP, DbId.OPS, "clean ops")
        now += 250
        log.finish(h, ActivityResult.SUCCESS, bytesBefore = 100, bytesAfter = 60, rows = 7, freed = 40)
        val e = log.recent().single()
        assertEquals(ActivityResult.SUCCESS, e.result); assertEquals(250, e.durationMs); assertEquals(7L, e.rowsAffected); assertEquals(DbId.OPS, e.db)
    }

    @Test fun unfinishedOperationBecomesInterruptedAfterRestart() {
        val f = tmp.newFile("b.jsonl")
        ActivityLog(f, clock = { now }).begin(ActivityType.RESTORE, DbId.CORE, "restore")
        val reopened = ActivityLog(f, clock = { now + 5000 })
        assertEquals(1, reopened.recoverInterrupted())
        assertEquals(ActivityResult.INTERRUPTED, reopened.recent().single().result)
        assertEquals(0, reopened.recoverInterrupted())
    }

    @Test fun runningEntryNeverReportedAsSuccess() {
        val log = ActivityLog(tmp.newFile("c.jsonl"), clock = { now })
        log.begin(ActivityType.BACKUP, DbId.CORE, "x")
        assertNotEquals(ActivityResult.SUCCESS, log.recent().single().result)
    }

    @Test fun logIsCompactedAndNewestFirst() {
        val f = tmp.newFile("d.jsonl")
        val log = ActivityLog(f, clock = { now })
        repeat(3000) { i -> now += 1; log.record(ActivityType.ANALYSIS, null, "n$i", ActivityResult.SUCCESS, detail = "x".repeat(300)) }
        assertTrue(f.length() < 700 * 1024)
        assertEquals("n2999", log.recent(5).first().title)
    }

    @Test fun corruptLinesAreSkipped() {
        val f = tmp.newFile("e.jsonl"); f.writeText("not json\n")
        val log = ActivityLog(f, clock = { now }); log.record(ActivityType.EXPORT, DbId.CORE, "ok", ActivityResult.SUCCESS)
        assertEquals(1, log.recent().size)
    }

    private fun stat(bytes: Long) = DbStat(DbId.CORE, bytes, 0, 4096, bytes / 4096, 0, 1, "wal", emptyList())

    @Test fun growthRateNeedsAtLeastOneDaySpan() {
        val g = GrowthTracker(tmp.newFile("g.csv"), clock = { now })
        g.record(listOf(stat(1_000_000)))
        assertNull(g.bytesPerDay(DbId.CORE))
        now += 2 * 86_400_000L; g.record(listOf(stat(3_000_000)))
        assertEquals(1_000_000L, g.bytesPerDay(DbId.CORE))
    }

    @Test fun growthRecordedAtMostEverySixHours() {
        val f = tmp.newFile("h.csv"); val g = GrowthTracker(f, clock = { now })
        g.record(listOf(stat(1))); now += 3_600_000; g.record(listOf(stat(2)))
        assertEquals(1, f.readLines().size)
    }
}
