package ps.mgtik.hotspot.ops.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsLink
import ps.mgtik.hotspot.ops.core.OpsNavigator
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

class TimelineBuilderTest {
    private fun ev(id: Long, ts: Long, op: String, corr: String?, status: OpsStatus = OpsStatus.SUCCESS, src: OpsSource = OpsSource.ROUTEROS, kind: OpsKind = OpsKind.REQUEST,
                   sev: OpsSeverity = OpsSeverity.INFO, dur: Long? = null) =
        OpsEvent(id = id, timestampMs = ts, source = src, kind = kind, severity = sev, status = status, correlationId = corr, operation = op, durationMs = dur)

    @Test fun layers() {
        assertEquals(Layer.COMMAND, layerOf(ev(1, 1, "terminal:print /ip", null)))
        assertEquals(Layer.TRANSPORT, layerOf(ev(1, 1, "api:print /ip", null)))
        assertEquals(Layer.CLOUD, layerOf(ev(1, 1, "cloud:bill", null, src = OpsSource.CLOUD)))
        assertEquals(Layer.CLOUD, layerOf(ev(1, 1, "weird", null, src = OpsSource.CLOUD)))
        assertEquals(Layer.SYSTEM, layerOf(ev(1, 1, "process-exit", null, src = OpsSource.ANDROID)))
        assertEquals(Layer.APP, layerOf(ev(1, 1, "crash", null, src = OpsSource.APP)))
    }

    @Test fun groupsOnlyBySharedCorrelationIdNotByTime() {
        // حدثان متجاوران زمنياً بمعرّفين مختلفين لا يُجمعان؛ وحدثان متباعدان بنفس المعرّف يُجمعان
        val events = listOf(
            ev(1, 1000, "terminal:print", "A"), ev(2, 1001, "api:print", "B"), ev(3, 1002, "api:print", "A"),
            ev(4, 900_000, "api:set", "A")
        )
        val items = TimelineBuilder.build(events)
        val chains = items.filterIsInstance<TimelineItem.ChainItem>()
        assertEquals(1, chains.size); assertEquals("A", chains[0].chain.correlationId); assertEquals(listOf(1L, 3L, 4L), chains[0].chain.events.map { it.id })
        assertEquals(listOf(2L), items.filterIsInstance<TimelineItem.Single>().map { it.event.id }) // B وحيد
    }

    @Test fun eventsWithoutCorrelationStaySingle() {
        val items = TimelineBuilder.build(listOf(ev(1, 1, "crash", null, kind = OpsKind.CRASH, src = OpsSource.APP), ev(2, 2, "crash", null, kind = OpsKind.CRASH, src = OpsSource.APP)))
        assertEquals(2, items.size); assertTrue(items.all { it is TimelineItem.Single })
    }

    @Test fun newestFirst() {
        val items = TimelineBuilder.build(listOf(ev(1, 100, "a", null), ev(2, 300, "b", "X"), ev(3, 301, "c", "X"), ev(4, 200, "d", null)))
        assertEquals(listOf(300L, 200L, 100L), items.map { it.timestampMs })
    }

    @Test fun chainSummary() {
        val c = TimelineBuilder.chainOf(listOf(
            ev(2, 1010, "api:print /ip", "A", OpsStatus.FAILED, dur = 30), ev(1, 1000, "terminal:print /ip", "A", OpsStatus.FAILED, kind = OpsKind.ERROR, sev = OpsSeverity.ERROR, dur = 45), ev(9, 5, "x", "Z")
        ), "A")!!
        assertEquals("terminal:print /ip", c.root.operation) // الجذر = الأمر
        assertEquals(1000, c.startMs); assertEquals(1045, c.endMs); assertEquals(45, c.durationMs)
        assertEquals(setOf(Layer.COMMAND, Layer.TRANSPORT), c.layers)
        assertEquals(OpsStatus.FAILED, c.worstStatus); assertEquals(OpsSeverity.ERROR, c.worstSeverity)
        assertEquals(1L, c.firstFailure!!.id) // أول فشل زمنياً
        assertNull(TimelineBuilder.chainOf(emptyList(), "A"))
    }

    @Test fun chainWithoutFailure() {
        val c = Chain("A", listOf(ev(1, 1, "api:print", "A"), ev(2, 2, "api:print", "A")))
        assertNull(c.firstFailure); assertEquals(OpsStatus.SUCCESS, c.worstStatus); assertTrue(!c.hasFailure)
        assertEquals("api:print", c.root.operation) // لا أمر: أول حدث
    }

    @Test fun crashContextParsesRealCorrelationIds() {
        val text = """thread=main heap=1/2MB sdk=34
BREADCRUMBS (relative to crash, oldest first)
-5000ms ROUTEROS REQUEST INFO SUCCESS terminal:print /ip corr=11111111-2222-3333-4444-555555555555
-4000ms ROUTEROS REQUEST DEBUG SUCCESS api:print /ip corr=11111111-2222-3333-4444-555555555555 12ms
-100ms ROUTEROS REQUEST ERROR FAILED api:add /x code=ERR corr=aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee 5ms
-50ms APP EVENT INFO NONE something
"""
        assertEquals(listOf("11111111-2222-3333-4444-555555555555", "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), CrashContext.correlationIds(text))
        assertTrue(CrashContext.correlationIds(null).isEmpty()); assertTrue(CrashContext.correlationIds("corr=short").isEmpty())
        val many = (1..30).joinToString("\n") { "corr=%08d".format(it) }
        assertEquals(10, CrashContext.correlationIds(many).size); assertEquals("00000030", CrashContext.correlationIds(many).last())
    }

    @Test fun navigatorDeliversAndConsumesConditionally() {
        val n = OpsNavigator()
        assertNull(n.pending.value)
        val l = OpsLink.Chain("c1"); n.open(l)
        assertEquals(l, n.pending.value)
        n.consume(OpsLink.Issue("zzz")) // وجهة لقسم آخر: لا تُستهلك
        assertEquals(l, n.pending.value)
        n.consume(l); assertNull(n.pending.value)
        val l2 = OpsLink.Event(5); n.open(l2); n.open(OpsLink.Issue("f")); n.consume(l2) // استُبدلت بأحدث: استهلاك القديمة لا يمحو الجديدة
        assertEquals(OpsLink.Issue("f"), n.pending.value)
    }
}
