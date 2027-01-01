package ps.mgtik.hotspot.domain.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogExportTest {
    @Test fun cells_with_separators_or_quotes_are_quoted_and_escaped() {
        assertEquals("plain", LogExport.cell("plain"))
        assertEquals("\"a,b\"", LogExport.cell("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", LogExport.cell("say \"hi\""))
        assertEquals("\"l1\nl2\"", LogExport.cell("l1\nl2"))
    }

    @Test fun formula_like_router_text_is_neutralised() {
        assertEquals("'=1+1", LogExport.cell("=1+1"))
        assertEquals("'@SUM(A1)", LogExport.cell("@SUM(A1)"))
        assertEquals("'-5", LogExport.cell("-5"))
    }

    @Test fun csv_has_header_and_one_row_per_event() {
        val e = ev("1", 10, user = "ali")
        val out = LogExport.csv(listOf(e, e)) { "T" }
        val lines = out.trimEnd().split("\r\n")
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("time,router_time,source,level"))
        assertTrue(lines[1].startsWith("T,"))
    }
}
