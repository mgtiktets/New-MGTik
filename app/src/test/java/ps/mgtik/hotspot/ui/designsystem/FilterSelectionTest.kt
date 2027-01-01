package ps.mgtik.hotspot.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterSelectionTest {
    private val multi = FilterGroup("status", "Status", listOf(FilterOption("A", "a"), FilterOption("B", "b")))
    private val single = FilterGroup("sort", "Sort", listOf(FilterOption("newest", "n"), FilterOption("name", "m")),
        mode = FilterMode.Single, defaultKey = "newest")

    @Test fun multiToggleAddsAndRemoves() {
        val s = FilterSelection().toggle(multi, "A").toggle(multi, "B")
        assertEquals(setOf("A", "B"), s.keys("status"))
        assertEquals(setOf("B"), s.toggle(multi, "A").keys("status"))
        assertTrue(s.toggle(multi, "A").toggle(multi, "B").isEmpty)
    }

    @Test fun singleReplacesAndDefaultClears() {
        val s = FilterSelection().toggle(single, "name")
        assertEquals(setOf("name"), s.keys("sort"))
        assertTrue(s.toggle(single, "newest").isEmpty)   // اختيار الافتراضي = لا فلتر
        assertTrue(s.toggle(single, "name").isEmpty)     // النقر على المختار يلغيه
    }

    @Test fun activeFiltersSkipDefaultAndKeepGroupOrder() {
        val s = FilterSelection().toggle(multi, "B").toggle(single, "name")
        val chips = activeFilters(listOf(multi, single), s)
        assertEquals(listOf("b", "m"), chips.map { it.label })
    }

    @Test fun removeDropsEmptyGroup() {
        val s = FilterSelection().toggle(multi, "A").remove("status", "A")
        assertTrue(s.isEmpty)
        assertEquals(0, s.activeCount)
    }
}
