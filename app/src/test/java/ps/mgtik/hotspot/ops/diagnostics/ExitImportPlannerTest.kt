package ps.mgtik.hotspot.ops.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsKind

class ExitImportPlannerTest {
    private fun rec(reason: Int, ts: Long, imp: Int = 100) = ExitRecord(reason, 0, imp, ts, null)
    private fun plan(records: List<ExitRecord>, last: Long = 0, captured: Long? = null, unclean: Boolean = false) =
        ExitImportPlanner.plan(records, last, captured, unclean, 34, 999_999, "1.0")

    @Test fun onlyNewRecordsAreImportedAndCursorAdvances() {
        val p = plan(listOf(rec(6, 100), rec(6, 200), rec(6, 300)), last = 150)
        assertEquals(2, p.events.size); assertEquals(300, p.newLastProcessedMs)
        assertEquals(300, plan(emptyList(), last = 300).newLastProcessedMs) // لا تراجع للخلف
    }
    @Test fun secondImportOfSameRecordsIsEmpty() {
        val first = plan(listOf(rec(6, 100)))
        assertTrue(plan(listOf(rec(6, 100)), last = first.newLastProcessedMs).events.isEmpty())
    }
    @Test fun javaCrashAlreadyCapturedIsNotDuplicated() {
        val p = plan(listOf(rec(4, 10_000)), captured = 9_000)
        assertTrue(p.events.isEmpty())
        assertEquals(1, plan(listOf(rec(4, 100_000)), captured = 9_000).events.size) // انهيار آخر بعيد زمنياً يبقى
    }
    @Test fun uncleanWithNoExplanationRecordsUnknown() {
        val e = plan(emptyList(), unclean = true).events.single()
        assertEquals(ExitInfoMapper.CODE_UNKNOWN_EXIT, e.errorCode); assertEquals(OpsKind.CRASH, e.kind)
    }
    @Test fun uncleanExplainedBySystemRecordOrCapturedCrashIsNotUnknown() {
        assertFalse(plan(listOf(rec(10, 100)), unclean = true).events.any { it.errorCode == ExitInfoMapper.CODE_UNKNOWN_EXIT })
        assertFalse(plan(emptyList(), captured = 5, unclean = true).events.any { it.errorCode == ExitInfoMapper.CODE_UNKNOWN_EXIT })
    }
    @Test fun cleanExitNeverRecordsUnknown() { assertTrue(plan(emptyList(), unclean = false).events.isEmpty()) }
    @Test fun crashFileNames() {
        assertTrue(CrashFile.isCrashFile(CrashFile.fileName(123))); assertFalse(CrashFile.isCrashFile("crash_123.json.tmp")); assertFalse(CrashFile.isCrashFile("other.json"))
    }
}
