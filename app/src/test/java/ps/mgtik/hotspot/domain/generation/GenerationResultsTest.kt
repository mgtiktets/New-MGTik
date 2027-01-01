package ps.mgtik.hotspot.domain.generation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationResultsTest {
    private val creds = listOf("u1", "u2", "u3", "u4", "u5").map { GeneratedCredential(it, "p$it") }
    private val items = GenerationResults.build(
        creds, added = listOf("u1"),
        failures = listOf("u2" to "already have such user", "u3" to "timeout", "u4" to "invalid value for argument limit-uptime"),
        notAttempted = listOf("u5")
    )

    @Test fun classification_separates_transient_conflict_and_invalid() {
        assertEquals(FailureKind.CONFLICT, GenerationResults.classify("already exists"))
        assertEquals(FailureKind.TRANSIENT, GenerationResults.classify("Operation timed out"))
        assertEquals(FailureKind.TRANSIENT, GenerationResults.classify("Router is not connected; operation was not sent"))
        assertEquals(FailureKind.INVALID_DATA, GenerationResults.classify("input does not match any value of profile"))
        assertEquals(FailureKind.UNKNOWN, GenerationResults.classify("weird"))
        assertEquals(FailureKind.UNKNOWN, GenerationResults.classify(null))
    }

    @Test fun items_carry_status_and_summary_adds_up() {
        assertEquals(listOf(ItemStatus.CREATED, ItemStatus.SKIPPED, ItemStatus.FAILED, ItemStatus.FAILED, ItemStatus.NOT_ATTEMPTED), items.map { it.status })
        val s = GenerationResults.summarize(items)
        assertEquals(ResultSummary(1, 2, 1, 1), s); assertEquals(5, s.total); assertEquals(3, s.unresolved)
    }

    @Test fun only_transient_unknown_and_unattempted_are_retryable() {
        assertEquals(listOf("u3", "u5"), GenerationResults.retryable(items).map { it.username })
    }

    @Test fun matching_is_case_insensitive() {
        val r = GenerationResults.build(listOf(GeneratedCredential("Ab", "x")), listOf("ab"), emptyList(), emptyList())
        assertEquals(ItemStatus.CREATED, r.single().status)
    }

    @Test fun merge_keeps_earlier_successes_and_replaces_retried_results() {
        val prev = MergedOutcome(listOf("u1"), listOf("u2" to "already exists", "u3" to "timeout"), listOf("u5"))
        val now = MergedOutcome(listOf("u3"), listOf("u5" to "timeout"), emptyList())
        val m = GenerationResults.merge(prev, listOf("u3", "u5"), now)
        assertEquals(listOf("u1", "u3"), m.added)
        assertEquals(listOf("u2" to "already exists", "u5" to "timeout"), m.failures)
        assertTrue(m.notAttempted.isEmpty())
    }

    @Test fun filter_selects_by_status() {
        assertEquals(listOf("u3", "u4"), GenerationResults.filter(items, ResultFilter.FAILED).map { it.username })
        assertEquals(5, GenerationResults.filter(items, ResultFilter.ALL).size)
    }

    @Test fun export_scopes_and_csv_quoting() {
        val sel = GenerationExport.select(items, ExportScope.SELECTED, setOf("u1", "u3"))
        assertEquals(listOf("u1", "u3"), sel.map { it.username })
        assertEquals(listOf("u1"), GenerationExport.select(items, ExportScope.CREATED, emptySet()).map { it.username })
        assertEquals(4, GenerationExport.select(items, ExportScope.FAILED, emptySet()).size)
        val tricky = listOf(ResultItem(0, "a,b", "q\"x", ItemStatus.FAILED, FailureKind.UNKNOWN, "line1\nline2"))
        val csv = GenerationExport.csv(tricky, ExportColumn.values().toList(), "gold") { it.status.name }
        assertTrue(csv.startsWith(GenerationExport.BOM + "username,password,status,reason,profile\r\n"))
        assertTrue(csv.contains("\"a,b\",\"q\"\"x\",FAILED,\"line1\nline2\",gold\r\n"))
    }

    @Test fun txt_uses_tabs_and_default_columns_when_none_chosen() {
        val t = GenerationExport.txt(items.take(1), emptyList(), "gold") { "" }
        assertEquals("username\tpassword\nu1\tpu1\n", t)
    }
}

class GenerationExportTest {
    private val creds = listOf("أحمد1", "u2", "u3").map { GeneratedCredential(it, "كلمة-$it") }
    private val items = GenerationResults.build(creds, listOf("أحمد1", "u2"), listOf("u3" to "timeout"), emptyList())
    private val label: (ResultItem) -> String = { it.status.name }

    @Test fun created_scope_exports_every_successful_card_once_in_order() {
        val chosen = GenerationExport.select(items, ExportScope.CREATED, emptySet())
        val txt = GenerationExport.txt(chosen, listOf(ExportColumn.USERNAME, ExportColumn.PASSWORD), "p", label)
        assertEquals("username\tpassword\nأحمد1\tكلمة-أحمد1\nu2\tكلمة-u2\n", txt)
        val lines = txt.trimEnd('\n').split("\n").drop(1)
        assertEquals(lines.size, lines.toSet().size)
    }

    @Test fun txt_row_count_equals_selected_count_for_every_scope() {
        for (scope in listOf(ExportScope.ALL, ExportScope.CREATED, ExportScope.FAILED)) {
            val chosen = GenerationExport.select(items, scope, emptySet())
            val txt = GenerationExport.txt(chosen, listOf(ExportColumn.USERNAME), "p", label)
            assertEquals(chosen.size, txt.trimEnd('\n').split("\n").size - 1)
        }
    }

    @Test fun selected_scope_exports_only_selection() {
        val chosen = GenerationExport.select(items, ExportScope.SELECTED, setOf("u2"))
        assertEquals(listOf("u2"), chosen.map { it.username })
    }

    @Test fun csv_has_bom_crlf_and_matches_txt_rows() {
        val chosen = GenerationExport.select(items, ExportScope.CREATED, emptySet())
        val csv = GenerationExport.csv(chosen, listOf(ExportColumn.USERNAME, ExportColumn.PASSWORD), "p", label)
        assertTrue(csv.startsWith(GenerationExport.BOM + "username,password\r\n"))
        assertEquals(3, csv.trimEnd('\r', '\n').split("\r\n").size)
    }

    @Test fun column_order_is_respected_in_header_and_rows() {
        val chosen = GenerationExport.select(items, ExportScope.CREATED, emptySet())
        val txt = GenerationExport.content(chosen, listOf(ExportColumn.PASSWORD, ExportColumn.USERNAME), false, "p", label)
        assertEquals("password\tusername\nكلمة-أحمد1\tأحمد1\nكلمة-u2\tu2\n", txt)
    }

    @Test fun preview_is_a_literal_prefix_of_the_saved_content() {
        val big = (1..50).map { GeneratedCredential("u$it", "p$it") }
        val rows = GenerationResults.build(big, big.map { it.username }, emptyList(), emptyList())
        for (csv in listOf(false, true)) {
            val content = GenerationExport.content(rows, listOf(ExportColumn.USERNAME, ExportColumn.PASSWORD), csv, "p", label)
            val pv = GenerationExport.preview(content, 8)
            assertTrue(pv.truncated)
            assertEquals(8, pv.text.split("\n").size)
            assertTrue(content.removePrefix(GenerationExport.BOM).replace("\r\n", "\n").startsWith(pv.text))
        }
        assertEquals(false, GenerationExport.preview("a\tb\n", 8).truncated)
    }

    @Test fun file_name_is_sanitized_and_gets_the_right_extension() {
        assertEquals("my_cards.txt", GenerationExport.fileName("my/cards", false, "fb"))
        assertEquals("a_b_c.csv", GenerationExport.fileName("a:b*c.csv", true, "fb"))
        assertEquals("fb.txt", GenerationExport.fileName("  ...  ", false, "fb"))
        assertEquals("كروت.txt", GenerationExport.fileName("كروت", false, "fb"))
        assertEquals(84, GenerationExport.fileName("x".repeat(200), false, "fb").length)
    }

    @Test fun toggle_never_empties_columns_and_move_stays_in_bounds() {
        val one = listOf(ExportColumn.USERNAME)
        assertEquals(one, GenerationExport.toggleColumn(one, ExportColumn.USERNAME))
        assertEquals(listOf(ExportColumn.USERNAME, ExportColumn.STATUS), GenerationExport.toggleColumn(one, ExportColumn.STATUS))
        val two = listOf(ExportColumn.USERNAME, ExportColumn.PASSWORD)
        assertEquals(two, GenerationExport.moveColumn(two, ExportColumn.USERNAME, -1))
        assertEquals(listOf(ExportColumn.PASSWORD, ExportColumn.USERNAME), GenerationExport.moveColumn(two, ExportColumn.USERNAME, +1))
    }

    @Test fun search_matches_username_password_and_reason_case_insensitively() {
        val its = GenerationResults.build(
            listOf(GeneratedCredential("Alpha1", "Secret"), GeneratedCredential("beta2", "x9")), listOf("Alpha1"), listOf("beta2" to "Already EXISTS"), emptyList()
        )
        assertEquals(listOf("Alpha1"), GenerationResults.search(its, "alp").map { it.username })
        assertEquals(listOf("Alpha1"), GenerationResults.search(its, "SECRET").map { it.username })
        assertEquals(listOf("beta2"), GenerationResults.search(its, "exists").map { it.username })
        assertEquals(2, GenerationResults.search(its, "  ").size)
        assertEquals(0, GenerationResults.search(its, "zzz").size)
    }

    @Test fun run_state_separates_whole_run_from_individual_cards() {
        fun st(c: Int, f: Int, s: Int, n: Int, x: Boolean = false) = GenerationResults.runState(ResultSummary(c, f, s, n), x)
        assertEquals(GenerationResults.RunState.COMPLETE, st(5, 0, 0, 0))
        assertEquals(GenerationResults.RunState.PARTIAL, st(4, 1, 0, 0))
        assertEquals(GenerationResults.RunState.PARTIAL, st(4, 0, 0, 1))
        assertEquals(GenerationResults.RunState.FAILED, st(0, 3, 0, 0))
        assertEquals(GenerationResults.RunState.CANCELLED, st(2, 0, 0, 3, x = true))
    }

    @Test fun duration_format() {
        assertEquals("00:00", GenerationResults.formatDuration(-5))
        assertEquals("01:05", GenerationResults.formatDuration(65_000))
        assertEquals("1:01:01", GenerationResults.formatDuration(3_661_000))
    }
}
