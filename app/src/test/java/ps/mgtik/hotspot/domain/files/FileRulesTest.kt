package ps.mgtik.hotspot.domain.files

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.files.*

class FileRulesTest {
    private fun f(name: String, size: Long = 10, time: Long? = 0, type: String = "file") = RouterFile("*1", name, type, size, time)
    @Test fun protection() {
        assertTrue(FileRules.isProtected(f("flash/hotspot/login.html")))
        assertTrue(FileRules.isProtected(f("routeros.npk")))
        assertTrue(FileRules.isProtected(f("flash", type = "disk")))
        assertFalse(FileRules.isProtected(f("flash/a.backup")))
    }
    @Test fun paths() {
        assertTrue(FileRules.isSafePath("flash/ملف 1.txt"))
        listOf("../x", "/x", "a//b", "a\r\nDELE b", "a\"b", "").forEach { assertFalse(it, FileRules.isSafePath(it)) }
    }
    @Test fun cleanup() {
        val now = 100L * 86400
        val all = listOf(f("a.tmp"), f("b.tmp", time = now), f("x.bin"), f("routeros.npk")) +
            (1..5).map { f("$it.backup", time = it * 86400L) } + f("nodate.backup", time = null)
        val c = FileRules.cleanupCandidates(all, now)
        assertEquals(setOf("a.tmp", "1.backup", "2.backup", "3.backup"), c.map { it.file.name }.toSet())
    }
    @Test fun duplicates() {
        val all = listOf(f("a.txt", time = 1), f("b.txt", time = 2), f("c.txt"), f("u1"), f("u2"))
        val h = mapOf("a.txt" to "h", "b.txt" to "h", "c.txt" to "z", "u1" to "q", "u2" to "q")
        assertEquals(listOf("a.txt"), FileRules.cleanupCandidates(all, 10, h).map { it.file.name })
    }
    @Test fun rsc() {
        assertNull(FileRules.rscProblemLine("# {\n/ip address add comment=\"a } \\\" b\" \\\n  address=1.1.1.1/24\n:if (true) do={ :put [ /system clock get time ] }\n"))
        assertEquals(2, FileRules.rscProblemLine("x\n:put ]"))
        assertEquals(1, FileRules.rscProblemLine(":do {\n"))
        assertEquals(2, FileRules.rscProblemLine("a\n:put \"x"))
    }
    @Test fun csv() = assertEquals(listOf(listOf("a", "b,c"), listOf("d\"e", "")), FileRules.parseCsv("a,\"b,c\"\r\n\"d\"\"e\",\n"))
    @Test fun logsOldAndModules() {
        val log = "10:00 login failed for 1\n10:05 login failed for 2\ninfo ok\nwarning: dhcp\n"
        val a = FileRules.analyzeLog(log)
        assertEquals(listOf(4, 2, 1), listOf(a.total, a.errors, a.warnings))
        assertEquals(2, a.repeated.single().second)
        val now = 200L * 86400
        assertEquals(listOf("o"), FileRules.oldFiles(listOf(f("o", time = 0), f("n", time = now), f("x", time = null)), now).map { it.name })
        assertEquals(FileModule.WEB_LOGIN, FileRules.moduleOf(f("flash/hotspot/login.html")))
        assertTrue(FileRules.isLog(f("router-log.txt")))
    }
}

class RouterScheduleTest {
    @org.junit.Test fun scriptsNeverDeleteAndClampThreshold() {
        RouterSchedule.entries.forEach { org.junit.Assert.assertFalse("remove" in it.script(15)) }
        org.junit.Assert.assertTrue("< 90)" in RouterSchedule.SPACE_ALERT.script(500))
        org.junit.Assert.assertEquals(2, RouterSchedule.entries.map { it.schedulerName }.toSet().size)
    }
}

class FolderRulesTest {
    private fun dir(n: String) = RouterFile(n, n, "directory", null, null)
    private fun file(n: String) = RouterFile(n, n, "file", 10, null)
    private val all = listOf(dir("flash"), dir("flash/a"), dir("flash/a/b"), file("flash/a/b/x.txt"), file("flash/ab.txt"), dir("hotspot"), file("hotspot/login.html"))

    @org.junit.Test fun treeAndSelection() {
        org.junit.Assert.assertEquals(listOf("flash/a/b", "flash/a/b/x.txt"), FileRules.treeOf(all, "flash/a").map { it.name })
        org.junit.Assert.assertEquals(listOf("flash/a", "flash/ab.txt"), FileRules.topLevel(listOf(all[1], all[3], all[4])).map { it.name })
        org.junit.Assert.assertEquals("flash/c/b/x.txt", FileRules.retarget("flash/a/b/x.txt", "flash/a", "flash/c"))
    }

    @org.junit.Test fun folderRefusals() {
        val a = all[1]
        org.junit.Assert.assertNull(FileRules.transferProblem(a, "flash/c", all, move = true))
        org.junit.Assert.assertEquals(FolderProblem.INTO_ITSELF, FileRules.transferProblem(a, "flash/a/c", all, move = false))
        org.junit.Assert.assertEquals(FolderProblem.TARGET_EXISTS, FileRules.transferProblem(a, "flash/ab.txt", all, move = false))
        org.junit.Assert.assertEquals(FolderProblem.NO_PARENT, FileRules.transferProblem(a, "nowhere/a", all, move = false))
        org.junit.Assert.assertEquals(FolderProblem.DISK, FileRules.deleteProblem(RouterFile("d", "disk1", "disk", null, null), all))
        org.junit.Assert.assertEquals(FolderProblem.PROTECTED, FileRules.deleteProblem(all[5], all))
        org.junit.Assert.assertNull(FileRules.transferProblem(all[5], "flash/copy", all, move = false))
        org.junit.Assert.assertNull(FileRules.deleteProblem(a, all))
    }
}

class EditorOpsTest {
    private fun eq(a: Any?, b: Any?) = org.junit.Assert.assertEquals(a, b)

    @org.junit.Test fun smartTyping() {
        eq(Edit("a ()", 3), EditorOps.typed(Edit("a ", 2), Edit("a (", 3)))
        eq(Edit("()", 2), EditorOps.typed(Edit("()", 1), Edit("())", 2)))
        eq(Edit("do={\n    \n}", 9), EditorOps.typed(Edit("do={}", 4), Edit("do={\n}", 5)))
        eq(Edit("  x\n  ", 6), EditorOps.typed(Edit("  x", 3), Edit("  x\n", 4)))
        eq(Edit("\n", 1), EditorOps.typed(Edit("", 0), Edit("\n", 1)))
    }

    @org.junit.Test fun lineCommands() {
        eq("# a\n# b\nc", EditorOps.toggleComment(Edit("a\nb\nc", 0, 3)).text)
        eq("a\nb\nc", EditorOps.toggleComment(Edit("# a\n# b\nc", 0, 7)).text)
        eq("    a\nb", EditorOps.indent(Edit("a\nb", 0)).text)
        eq("a", EditorOps.outdent(Edit("  a", 3)).text)
        eq("a\nb\nb", EditorOps.duplicateLines(Edit("a\nb", 2)).text)
        eq("a", EditorOps.deleteLines(Edit("a\nb", 2)).text)
        eq("b", EditorOps.deleteLines(Edit("a\nb", 0)).text)
        eq(Edit("b\na\nc", 0), EditorOps.moveLines(Edit("a\nb\nc", 2), up = true))
        eq(Edit("a\nc\nb", 4), EditorOps.moveLines(Edit("a\nb\nc", 2), up = false))
        eq(2 to 2, EditorOps.lineCol(EditorOps.lineStarts("a\nbc"), 3))
    }

    @org.junit.Test fun searchAndReplace() {
        val o = SearchOptions()
        val p = EditorOps.searchPattern("a.b", o)!!
        eq(1, EditorOps.matches("a.b axb", p).size)
        eq("\$1 axb", EditorOps.replaceAll("a.b axb", p, "\$1", o))
        eq(null, EditorOps.searchPattern("(", SearchOptions(regex = true)))
        eq(1, EditorOps.matches("add address", EditorOps.searchPattern("add", SearchOptions(wholeWord = true))).size)
        eq(Edit("x yy x", 4), EditorOps.replaceOne("x x x", EditorOps.searchPattern("x", o)!!, 2, "yy", o))
    }

    @org.junit.Test fun undoRedo() {
        val h = EditHistory()
        h.record(Edit("", 0), Edit("a", 1), 1000)
        h.record(Edit("a", 1), Edit("ab", 2), 1100)
        eq(Edit("", 0), h.undo(Edit("ab", 2)))
        eq(Edit("ab", 2), h.redo(Edit("", 0)))
    }

    @org.junit.Test fun completionAndDiff() {
        org.junit.Assert.assertTrue("/system identity" in EditorOps.completions(Edit("/sys", 4), true))
        org.junit.Assert.assertTrue("firewall" in EditorOps.completions(Edit("firewall\nfir", 12), false))
        eq("/ip add", EditorOps.complete(Edit("/ip ad", 6), "add").text)
        val d = EditorOps.diff("1\n2\n3\n4\n5\n6", "1\n2\n3\nX\n5\n6")!!
        eq(listOf(DiffKind.SAME, DiffKind.SAME, DiffKind.REMOVED, DiffKind.ADDED, DiffKind.SAME, DiffKind.SAME), d.map { it.kind })
        eq(emptyList<DiffLine>(), EditorOps.diff("a", "a"))
    }
}

class FolderStatsTest {
    @org.junit.Test fun countsWholeTreeOnly() {
        fun dir(n: String) = RouterFile(n, n, "directory", null, 5)
        fun file(n: String, size: Long, time: Long) = RouterFile(n, n, "file", size, time)
        val s = FileRules.folderStats(listOf(dir("a"), dir("a/b"), file("a/x", 10, 7), file("a/b/y", 30, 9), file("ab", 100, 99)), "a")
        org.junit.Assert.assertEquals(listOf<Any?>(2, 1, 40L, "a/b/y", 9L), listOf(s.files, s.folders, s.bytes, s.largest?.name, s.newestSeconds))
    }
}
