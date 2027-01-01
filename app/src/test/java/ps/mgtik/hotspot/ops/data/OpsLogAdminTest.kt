package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueCategory
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary
import ps.mgtik.hotspot.ops.export.PackageMeta

class OpsLogAdminTest {
    private val DAY = 24L * 3600 * 1000
    private val now = 100 * DAY
    private val meta = PackageMeta("1.0", 34, "dev", now, "test")

    private fun ev(t: Long, sev: OpsSeverity = OpsSeverity.INFO, body: String? = null) = OpsEvent(
        timestampMs = t, source = OpsSource.ROUTEROS, kind = OpsKind.REQUEST, severity = sev, status = OpsStatus.SUCCESS, operation = "api:/x", requestBody = body
    )

    private fun setup(): Triple<OpsLogAdmin, MemDao, MemIssueDao> {
        val d = MemDao(); val i = MemIssueDao()
        return Triple(OpsLogAdmin(d, i, RoomOpsEventSink(d)), d, i)
    }

    @Test fun statsReflectContent() = runBlocking {
        val (a, d, _) = setup()
        d.insertAll(listOf(ev(now - 5), ev(now - 2 * DAY, OpsSeverity.ERROR)).map { it.toEntity() })
        val s = a.stats()
        assertEquals(2, s.events); assertEquals(1, s.errorEvents); assertEquals(now - 2 * DAY, s.oldestMs); assertTrue(s.bytes > 0)
    }

    @Test fun statsOnEmptyDb() = runBlocking {
        val s = setup().first.stats()
        assertEquals(0, s.events); assertNull(s.oldestMs); assertEquals(0, s.issues)
    }

    @Test fun pruneNowAppliesRetention() = runBlocking {
        val (a, d, _) = setup()
        d.insertAll(listOf(ev(now - 10 * DAY), ev(now - 10 * DAY, OpsSeverity.ERROR), ev(now - 1)).map { it.toEntity() })
        assertEquals(1, a.pruneNow(OpsRetentionPolicy(), now))
        assertEquals(2, a.stats().events)
    }

    @Test fun clearEventsKeepsIssuesButClearAllRemovesBoth() = runBlocking {
        val (a, d, i) = setup()
        d.insertAll(listOf(ev(now - 1)).map { it.toEntity() })
        i.put(IssueSummary("fp", "t", IssueCategory.APP_ERROR, OpsSeverity.ERROR, OpsSource.APP, 1, 2, 1, IssueStatus.NEW, null, 1).toEntity())
        assertEquals(1, a.clearEvents()); assertEquals(0, a.stats().events); assertEquals(1, a.stats().issues)
        d.insertAll(listOf(ev(now - 1)).map { it.toEntity() })
        a.clearAll(); assertEquals(0, a.stats().events); assertEquals(0, a.stats().issues)
    }

    @Test fun exportRespectsWindowSeverityAndBodies() = runBlocking {
        val (a, d, _) = setup()
        d.insertAll(listOf(ev(now - 10 * DAY, body = "OLD"), ev(now - 1000, body = "NEWBODY"), ev(now - 500, OpsSeverity.ERROR, body = "ERRBODY")).map { it.toEntity() })
        val all = a.export(ps.mgtik.hotspot.ops.data.ExportFormat.JSON, ExportScope(DAY), meta, now)
        assertEquals(2, all.eventsIncluded); assertFalse(all.content.contains("OLD")); assertTrue(all.content.contains("NEWBODY"))
        val errs = a.export(ExportFormat.TXT, ExportScope(DAY, OpsSeverity.ERROR, includeBodies = false), meta, now)
        assertEquals(1, errs.eventsIncluded); assertFalse(errs.content.contains("ERRBODY"))
    }

    @Test fun exportOfEmptyDbIsValid() = runBlocking {
        val r = setup().first.export(ExportFormat.JSON, ExportScope(DAY), meta, now)
        assertEquals(0, r.eventsIncluded); assertTrue(r.content.contains("\"events\""))
    }
}
