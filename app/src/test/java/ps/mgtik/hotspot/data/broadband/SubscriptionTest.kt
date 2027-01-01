package ps.mgtik.hotspot.data.broadband

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.broadband.Broadband as B
import ps.mgtik.hotspot.domain.broadband.ExpiryJob
import ps.mgtik.hotspot.domain.broadband.SubscriptionTag
import ps.mgtik.hotspot.domain.network.Row
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

class SubscriptionTest {
    private val today = LocalDate.of(2027, 1, 10).toEpochDay()

    /** راوتر وهمي: تشغيل السكربت يعطل الموسوم المنتهي كما يفعل السكربت الحقيقي. */
    private inner class Fake(var clock: String = "jan/10/2027", val works: Boolean = true) : RouterIo {
        val tables = HashMap<String, MutableList<Row>>()
        var next = 0
        private fun read(v: Map<String, String>) = v.mapValues { when (it.value) { "yes" -> "true"; "no" -> "false"; else -> it.value } }
        fun put(path: String, vararg v: Pair<String, String>) { tables.getOrPut(path) { mutableListOf() }.add(mapOf(".id" to "*${++next}") + read(mapOf(*v))) }
        override suspend fun print(path: String) = if (path == "/system/clock") listOf(mapOf("date" to clock)) else tables[path].orEmpty().toList()
        override suspend fun add(path: String, values: Map<String, String>) = put(path, *values.toList().toTypedArray())
        override suspend fun set(path: String, id: String, values: Map<String, String>) {
            val list = tables.getValue(path); val i = list.indexOfFirst { it[".id"] == id }; list[i] = list[i] + read(values)
        }
        override suspend fun remove(path: String, id: String) { tables.getValue(path).removeAll { it[".id"] == id } }
        override suspend fun command(path: String, values: Map<String, String>) {
            if (!works) return
            val list = tables[B.SECRET] ?: return
            list.replaceAll { r ->
                if (SubscriptionTag.parse(r["comment"].orEmpty())?.end?.let { it <= today } == true) r + ("disabled" to "true") else r
            }
        }
        fun secret(name: String) = tables.getValue(B.SECRET).single { it["name"] == name }
        fun tag(name: String) = SubscriptionTag.parse(secret(name)["comment"].orEmpty())!!
    }

    private object NoUm : UmPort {
        override suspend fun find(name: String): B.UmRow? = null
        override suspend fun create(name: String, password: String, profile: String?) = Unit
        override suspend fun setPassword(name: String, password: String) = Unit
        override suspend fun setDisabled(name: String, disabled: Boolean) = Unit
        override suspend fun delete(name: String) = Unit
        override suspend fun activate(name: String, profile: String, renew: Boolean) = Unit
    }

    private var book = Book()
    private var stamp = 1000L
    private var ids = 0
    private val io = Fake().apply { put(B.PROFILE, "name" to "p") }
    private fun run(vararg ops: Op, router: RouterIo = io) = runBlocking {
        BroadbandOps(router, NoUm, { book }, { book = it }, { today }, { "t" }, {}, { ++stamp }, { "0000000a".dropLast(2) + (10 + ids++) }).run(ops.toList())
    }
    private fun sync(write: Boolean = false) =
        SubscriptionSync.reconcile(io.print0(), book, write, ++stamp, "t") { "0000000b" }.also { book = it.book }
    private fun Fake.print0() = tables[B.SECRET].orEmpty().toList()

    @Test fun tagKeepsOperatorComment() {
        val tag = SubscriptionTag("1a2b3c4d", today, true, 7)
        val text = SubscriptionTag.apply("شقة 3", tag)
        assertEquals(tag, SubscriptionTag.parse(text))
        assertEquals(text, SubscriptionTag.apply(text, tag))
        assertTrue(text.startsWith("شقة 3 {mgtik id=1a2b3c4d exp=2027-01-10 hold rev=7}"))
    }

    @Test fun scriptReadsTheDateWhereTheTagPutsIt() {
        val c = "x " + SubscriptionTag("1a2b3c4d", today, false, 1).text()
        val p = c.indexOf(" exp=")
        assertEquals("2027|01|10", listOf(c.substring(p + 5, p + 9), c.substring(p + 10, p + 12), c.substring(p + 13, p + 15)).joinToString("|"))
        val source = ExpiryJob.source(20270109)
        assertEquals(ExpiryJob.VERSION, ExpiryJob.version(source))
        assertTrue(source.all { it.code < 128 })
        val code = source.replace(Regex("\"[^\"]*\""), "")
        assertEquals(code.count { it == '{' }, code.count { it == '}' })
        assertEquals(source.count { it == '[' }, source.count { it == ']' })
        assertEquals(source.count { it == '(' }, source.count { it == ')' })
    }

    @Test fun bothRouterDateFormats() {
        assertEquals(today, ExpiryJob.day("jan/10/2027"))
        assertEquals(today, ExpiryJob.day("2027-01-10"))
        assertNotNull(ExpiryJob.clockProblem(mapOf("date" to "jan/01/1970"), today))
        assertNull(ExpiryJob.clockProblem(mapOf("date" to "jan/11/2027"), today))
    }

    @Test fun enablingMovesOldDatesToTheRouterAndIsRepeatable() {
        io.put(B.SECRET, "name" to "old", "service" to "pppoe", "profile" to "p", "disabled" to "no", "comment" to "بيت")
        book = Book(subs = mapOf("old" to B.Meta(phone = "1", end = today - 1)))
        assertEquals(emptyList<String>(), run(Op.EnableExpiry()).errors)
        assertEquals("true", io.secret("old")["disabled"])
        assertTrue(io.secret("old")["comment"]!!.startsWith("بيت "))
        val first = io.tag("old")
        assertEquals(emptyList<String>(), run(Op.EnableExpiry()).errors)
        assertEquals(first, io.tag("old"))
        assertEquals(1, io.tables.getValue("/system/script").size)
        assertEquals(1, io.tables.getValue("/system/scheduler").size)
        assertEquals(1, run(Op.DisableExpiry()).done)
        assertTrue(io.tables.getValue("/system/scheduler").isEmpty())
    }

    @Test fun wrongClockOrSilentScriptIsReportedAsFailure() {
        io.clock = "jan/01/1970"
        assertEquals(0, run(Op.EnableExpiry()).done)
        assertNull(io.tables["/system/script"])
        val broken = Fake(works = false)
        broken.put(B.SECRET, "name" to "a", "service" to "pppoe", "disabled" to "no",
            "comment" to SubscriptionTag("0000000a", today, false, 1).text())
        assertEquals(1, run(Op.EnableExpiry(), router = broken).errors.size)
    }

    @Test fun newDeviceTakesDatesFromRouterAndNamesFromBackup() {
        run(Op.Add("a", "x", "p", B.Source.SECRET, "أحمد", "059", 30))
        val backup = book
        run(Op.Renew("a", 30))
        val renewed = io.tag("a").end
        book = backup
        assertTrue(sync().conflicts.isEmpty())
        assertEquals(renewed, book.subs.getValue("a").end)
        assertEquals("أحمد", book.subs.getValue("a").fullName)
    }

    @Test fun olderRouterBackupIsAConflictNotASilentOverwrite() {
        run(Op.Add("a", "x", "p", B.Source.SECRET, "n", "1", 30))
        val oldRouter = io.secret("a")["comment"]!!
        run(Op.Renew("a", 30))
        val paid = book.subs.getValue("a").end
        runBlocking { io.set(B.SECRET, io.secret("a")[".id"]!!, mapOf("comment" to oldRouter)) }
        assertEquals(SubscriptionSync.Kind.ROUTER_OLDER, sync(true).conflicts.single().kind)
        assertEquals(paid, book.subs.getValue("a").end)
        assertEquals(1, run(Op.Renew("a", 30)).errors.size)
        assertEquals(1, run(Op.Resolve("a", useApp = true)).done)
        assertEquals(paid, io.tag("a").end)
        assertTrue(sync(true).conflicts.isEmpty())
    }

    @Test fun removedTagIsNotRewrittenWithoutDecision() {
        run(Op.Add("a", "x", "p", B.Source.SECRET, "n", "1", 30))
        runBlocking { io.set(B.SECRET, io.secret("a")[".id"]!!, mapOf("comment" to "")) }
        val r = sync(true)
        assertEquals(SubscriptionSync.Kind.TAG_MISSING, r.conflicts.single().kind)
        assertTrue(r.writes.isEmpty())
        run(Op.Resolve("a", useApp = false))
        assertNull(book.subs.getValue("a").end)
        assertTrue(sync(true).conflicts.isEmpty())
    }

    @Test fun renameOnRouterCarriesAdminData() {
        run(Op.Add("a", "x", "p", B.Source.SECRET, "أحمد", "059", 30))
        runBlocking { io.set(B.SECRET, io.secret("a")[".id"]!!, mapOf("name" to "b")) }
        sync()
        assertEquals("أحمد", book.subs.getValue("b").fullName)
        assertFalse("a" in book.subs)
    }

    @Test fun holdSurvivesOnAnotherDevice() {
        run(Op.Add("a", "x", "p", B.Source.SECRET, "n", "1", 30))
        run(Op.Enable("a", false))
        book = Book()
        sync()
        assertTrue(book.subs.getValue("a").suspended)
        run(Op.Renew("a", 30))
        assertEquals("true", io.secret("a")["disabled"])
    }

    @Test fun mergeIsIdempotentAndLosesNothing() {
        val mine = Book(subs = mapOf("a" to B.Meta(phone = "1", edited = 5, uid = "u1", rev = 2, end = 20)), routerId = "R")
        val other = Book(subs = mapOf("a" to B.Meta(phone = "2", edited = 3, uid = "u1", rev = 9, end = 50), "c" to B.Meta(fullName = "C")),
            daily = mapOf(1L to Day()))
        val once = BookMerge.merge(mine, other)
        assertEquals("1", once.subs.getValue("a").phone)
        assertEquals(50L, once.subs.getValue("a").end)
        assertEquals("C", once.subs.getValue("c").fullName)
        assertEquals(once, BookMerge.merge(once, other))
    }

    @Test fun legacyBackupDoesNotEraseOrResurrect() {
        val deleted = Archived("2027-01-05T10:00:00", "gone", "PPP Secret", "p", B.Meta())
        val mine = Book(subs = mapOf("a" to B.Meta(phone = "1")), archive = listOf(deleted))
        val old = Book(subs = mapOf("a" to B.Meta(fullName = "x"), "gone" to B.Meta(phone = "9")))
        val merged = BookMerge.merge(mine, old)
        assertEquals("1" to "x", merged.subs.getValue("a").phone to merged.subs.getValue("a").fullName)
        assertFalse("gone" in merged.subs)
    }

    @Test fun storeMigratesOldFilesAndFollowsTheRouterNotTheAddress() {
        val dir = Files.createTempDirectory("bb").toFile()
        val store = BroadbandStore(dir)
        store.save("h:8728", Book(subs = mapOf("a" to B.Meta(phone = "1", uid = "u", rev = 3))))
        File(store.dir, "h_h_8728.json").renameTo(File(dir, "broadband_h_8728.json"))
        val book = store.load("h:8728", "SER1", setOf("a"))
        assertEquals("u" to 3L, book.subs.getValue("a").uid to book.subs.getValue("a").rev)
        assertEquals("1", store.load("10.0.0.9:8728", "SER1").subs.getValue("a").phone)
        assertTrue(store.load("h:8728", "OTHER").subs.isEmpty())
    }

    @Test fun restoreMergesInsteadOfReplacing() {
        val phone = BroadbandStore(Files.createTempDirectory("a").toFile())
        val incoming = BroadbandStore(Files.createTempDirectory("b").toFile())
        phone.save("h:1", Book(subs = mapOf("local" to B.Meta(phone = "1")), routerId = "R"))
        phone.save("h:2", Book(subs = mapOf("other" to B.Meta()), routerId = "Q"))
        incoming.save("h:1", Book(subs = mapOf("restored" to B.Meta(phone = "2")), routerId = "R"))
        phone.mergeInto(phone.dir, incoming.dir)
        assertEquals(setOf("local", "restored"), incoming.load("h:1", "R").subs.keys)
        assertEquals(setOf("other"), incoming.load("h:2", "Q").subs.keys)
    }

    @Test fun emptyObservedEntryDoesNotEraseLegacyDatesOrNames() {
        val observed = Book(subs = mapOf("a" to B.Meta(lastSeen = "t")))
        val backup = Book(subs = mapOf("a" to B.Meta(phone = "1", end = today, suspended = true)))
        val merged = BookMerge.merge(observed, backup).subs.getValue("a")
        assertEquals(today to true, merged.end to merged.suspended)
        // تجديد قبل الاستعادة لا يمحو الأسماء
        val renewed = Book(subs = mapOf("a" to B.Meta(uid = "u", rev = 9, end = today + 30)))
        val named = Book(subs = mapOf("a" to B.Meta(uid = "u", rev = 2, fullName = "أحمد", edited = 1)))
        assertEquals("أحمد" to today + 30, BookMerge.merge(renewed, named).subs.getValue("a").let { it.fullName to it.end })
    }

    @Test fun handEditedTagIsAConflictAndIsReplacedWhole() {
        val bad = "note {mgtik id=0000000a exp=2026/01/31 rev=5}"
        assertTrue(SubscriptionTag.broken(bad))
        val fixed = SubscriptionTag.apply(bad, SubscriptionTag("0000000a", today, false, 9))
        assertEquals("note {mgtik id=0000000a exp=2027-01-10 rev=9}", fixed)
        io.put(B.SECRET, "name" to "a", "service" to "pppoe", "disabled" to "no", "comment" to bad)
        assertEquals(SubscriptionSync.Kind.BROKEN_TAG, sync(true).conflicts.single().kind)
        assertEquals(1, run(Op.Renew("a", 30)).errors.size)
    }

    @Test fun copiedSecretIsFlaggedAndGetsItsOwnId() {
        run(Op.Add("a", "x", "p", B.Source.SECRET, "n", "1", 30))
        io.put(B.SECRET, "name" to "copy", "service" to "pppoe", "disabled" to "no", "comment" to io.secret("a")["comment"]!!)
        val c = sync(true).conflicts.single()
        assertEquals("copy" to SubscriptionSync.Kind.DUPLICATE_ID, c.name to c.kind)
        assertEquals(1, run(Op.Renew("copy", 30)).errors.size)
        val original = io.tag("a")
        run(Op.Resolve("copy", useApp = false))
        assertEquals(original, io.tag("a"))
        assertEquals(original.end, io.tag("copy").end)
        assertNotEquals(original.id, io.tag("copy").id)
        assertTrue(sync(true).conflicts.isEmpty())
    }

    @Test fun recreatingAPreservedSubscriberKeepsItsDate() {
        book = Book(subs = mapOf("a" to B.Meta(phone = "1", end = today + 5, suspended = true)))
        run(Op.Add("a", "x", "p", B.Source.SECRET, "", "", null))
        assertEquals(today + 5 to true, io.tag("a").end to io.tag("a").hold)
        assertEquals("1", book.subs.getValue("a").phone)
        assertEquals("true", io.secret("a")["disabled"])
    }

    @Test fun legacyFileOfAnotherRouterAtTheSameAddressIsNotAbsorbed() {
        val store = BroadbandStore(Files.createTempDirectory("c").toFile())
        store.save("h:1", Book(subs = mapOf("a" to B.Meta(phone = "1"))))
        assertTrue(store.load("h:1", "B").subs.isEmpty())
        assertEquals("1", store.load("h:1", "A", setOf("a")).subs.getValue("a").phone)
    }

    @Test fun legacyFileFromAnotherAddressIsFoundByItsAccounts() {
        val store = BroadbandStore(Files.createTempDirectory("d").toFile())
        store.save("192.168.88.1:8728", Book(subs = mapOf("a" to B.Meta(phone = "1"), "b" to B.Meta())))
        assertEquals("1", store.load("vpn:8728", "A", setOf("a", "b", "z")).subs.getValue("a").phone)
    }
}
