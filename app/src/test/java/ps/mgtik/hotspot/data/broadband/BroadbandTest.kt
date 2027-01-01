package ps.mgtik.hotspot.data.broadband

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.broadband.Broadband as B
import ps.mgtik.hotspot.domain.network.Row
import java.io.File
import java.nio.file.Files

class BroadbandTest {
    private class Fake : RouterIo {
        val tables = HashMap<String, MutableList<Row>>()
        var next = 0
        /** الراوتر يعيد true/false لا yes/no. */
        private fun read(v: Map<String, String>) = v.mapValues { when (it.value) { "yes" -> "true"; "no" -> "false"; else -> it.value } }
        fun put(path: String, vararg v: Pair<String, String>) { tables.getOrPut(path) { mutableListOf() }.add(mapOf(".id" to "*${++next}") + read(mapOf(*v))) }
        override suspend fun print(path: String) = tables[path].orEmpty().toList()
        override suspend fun add(path: String, values: Map<String, String>) = put(path, *values.toList().toTypedArray())
        override suspend fun set(path: String, id: String, values: Map<String, String>) {
            val list = tables.getValue(path); val i = list.indexOfFirst { it[".id"] == id }; list[i] = list[i] + read(values)
        }
        override suspend fun remove(path: String, id: String) { tables.getValue(path).removeAll { it[".id"] == id } }
        override suspend fun command(path: String, values: Map<String, String>) = Unit
    }

    private class FakeUm : UmPort {
        val users = LinkedHashMap<String, B.UmRow>()
        val activations = mutableListOf<Pair<String, Boolean>>()
        override suspend fun find(name: String) = users[name]
        override suspend fun create(name: String, password: String, profile: String?) {
            users[name] = B.UmRow(name, name, false, profile.orEmpty(), B.UM_TAG)
        }
        override suspend fun setPassword(name: String, password: String) = Unit
        override suspend fun setDisabled(name: String, disabled: Boolean) { users[name] = users.getValue(name).copy(disabled = disabled) }
        override suspend fun delete(name: String) { users.remove(name) }
        override suspend fun activate(name: String, profile: String, renew: Boolean) { activations += profile to renew }
    }

    private val um = FakeUm()
    private var book = Book()
    private val io = Fake().apply { put(B.PROFILE, "name" to "p10"); put(B.PROFILE, "name" to "p20") }
    private fun run(vararg ops: Op, today: Long = 100) = runBlocking {
        BroadbandOps(io, um, { book }, { book = it }, { today }, { "t" }).run(ops.toList())
    }
    private fun add(name: String, days: Long? = 30) = Op.Add(name, "x", "p10", B.Source.SECRET, "n", "1", days)
    private fun secret() = io.tables.getValue(B.SECRET).single()

    @Test fun renewExtendsRunningAndRestartsExpired() {
        assertEquals(160L, B.renew(B.Meta(start = 90, end = 130), 100, 30).end)
        val late = B.renew(B.Meta(start = 1, end = 50), 100, 30)
        assertEquals(100L to 130L, late.start to late.end)
    }

    @Test fun createRejectsDuplicates() {
        assertEquals(1, run(add("a")).done)
        assertEquals("pppoe", secret()["service"])
        assertEquals(1, run(add("a")).errors.size)
        um.users["u"] = B.UmRow("1", "u", false, "", "")
        assertEquals(1, run(add("u")).errors.size)
    }

    @Test fun changeProfileKeepsDatesAndDisconnects() {
        run(add("a"))
        io.put(B.ACTIVE, "name" to "a", "service" to "pppoe")
        run(Op.ChangeProfile("a", "p20"))
        assertEquals("p20", secret()["profile"])
        assertEquals(130L, book.subs.getValue("a").end)
        assertTrue(io.tables.getValue(B.ACTIVE).isEmpty())
    }

    @Test fun expiryIsNotSuspensionButManualSuspensionSurvivesRenew() {
        run(add("a"))
        run(Op.Expire("a"), today = 140)
        assertEquals("true", secret()["disabled"])
        run(Op.Renew("a", 30), today = 140)
        assertEquals("false", secret()["disabled"])
        run(Op.Enable("a", false), today = 141)
        run(Op.Renew("a", 30), today = 141)
        assertEquals("true", secret()["disabled"])
    }

    @Test fun deleteArchivesAndFreesProfile() {
        run(add("a"))
        assertEquals(1, run(Op.DeleteProfile("p10")).errors.size)
        run(Op.Delete("a"))
        assertEquals("a", book.archive.single().name)
        assertFalse("a" in book.subs)
        assertEquals(1, run(Op.DeleteProfile("p10")).done)
    }

    @Test fun mergeKeepsSourcesApart() {
        val active = listOf(mapOf(".id" to "1", "name" to "r", "service" to "pppoe", "radius" to "true"))
        val accounts = B.merge(
            listOf(mapOf(".id" to "a", "name" to "a", "service" to "pppoe"), mapOf(".id" to "v", "name" to "v", "service" to "l2tp")),
            listOf("a", "r", "hotspot-only").map { B.UmRow(it, it, false, "", "") },
            B.sessions(active), emptyMap())
        assertEquals(listOf("a", "r"), accounts.map { it.name })
        assertTrue(accounts.first().duplicate)
    }

    @Test fun userManagerGoesThroughTheExistingService() {
        run(Op.Add("u", "x", "month", B.Source.USER_MANAGER, "", "", null))
        run(Op.Renew("u", 30))
        assertEquals(listOf("month" to true), um.activations)
        run(Op.Enable("u", false))
        assertTrue(um.users.getValue("u").disabled)
        assertTrue(io.tables[B.SECRET].isNullOrEmpty())
        run(Op.Delete("u"))
        assertTrue(um.users.isEmpty())
        assertEquals("u", book.archive.single().name)
    }

    @Test fun usageCountsOnlyDeltas() {
        val acc = listOf(B.Account("a", B.Source.SECRET, "1", "p", false))
        fun see(b: Book, sid: String, up: Long) = BroadbandSync.observe(b, acc,
            listOf(B.Session(sid, "a", "", "", "", false)), mapOf("a" to B.Traffic(up, 0)), 100, "t")
        var b = see(Book(), "s1", 500)
        b = see(b, "s1", 800)
        b = see(b, "s2", 50)
        assertEquals(350L, b.subs.getValue("a").totalUp)
        assertEquals(350L, b.daily.getValue(100).up)
        assertTrue(b.events.isEmpty())
    }

    @Test fun interfacesDoNotCrossAccounts() {
        val i = listOf("<pppoe-a>", "<pppoe-a-1>", "<pppoe-ab>")
        assertEquals(listOf("<pppoe-a>", "<pppoe-a-1>"), B.interfacesOf("a", i, setOf("a", "ab")))
        assertEquals(listOf("<pppoe-a>"), B.interfacesOf("a", i, setOf("a", "a-1")))
    }

    @Test fun csvAndStoreRoundTrip() {
        val line = B.CsvLine("u", "p,\"q", "p10", "أحمد", "059", "2027-01-01")
        assertEquals(listOf(line), B.parseCsv("\uFEFF" + B.toCsv(listOf(line))))
        val dir: File = Files.createTempDirectory("bb").toFile()
        val store = BroadbandStore(dir)
        run(add("a")); run(Op.Delete("a")); run(add("b"))
        store.save("h:1", book)
        assertEquals(book, store.load("h:1"))
    }

    @Test fun csvRejectsUnclosedQuotesAndCharactersAfterQuotedFields() {
        assertThrows(IllegalArgumentException::class.java) {
            B.parseCsv("username,password\nu,\"unfinished")
        }
        assertThrows(IllegalArgumentException::class.java) {
            B.parseCsv("username,password\nu,\"pass\"tail")
        }
    }

    @Test fun csvRejectsDuplicateHeadersAndExtraColumns() {
        assertThrows(IllegalArgumentException::class.java) {
            B.parseCsv("username,password,username\nu,p,u")
        }
        assertThrows(IllegalArgumentException::class.java) {
            B.parseCsv("username,password\nu,p,unexpected")
        }
    }
    @Test fun csvRejectsDuplicateUsernamesBeforeAnyRouterOperation() {
        assertThrows(IllegalArgumentException::class.java) {
            B.parseCsv("username,password,profile\nu,p1,p10\nu,p2,p20")
        }
    }

    @Test fun csvSupportsQuotedCommasAndCrLf() {
        val parsed = B.parseCsv("username,password,full_name\r\nu,\"p,1\",\"اسم، مشترك\"\r\n")
        assertEquals("p,1", parsed.single().password)
        assertEquals("اسم، مشترك", parsed.single().fullName)
    }

    @Test fun deleteIsNotReportedSuccessfulUntilAccountDisappears() {
        run(add("delete-me"))
        val refusing = object : RouterIo by io {
            override suspend fun remove(path: String, id: String) {
                if (path != B.SECRET) io.remove(path, id)
            }
        }
        val result = runBlocking {
            BroadbandOps(refusing, um, { book }, { book = it }, { 100 }, { "t" })
                .run(listOf(Op.Delete("delete-me")))
        }
        assertEquals(0, result.done)
        assertTrue(result.errors.single().contains("لم يؤكد الراوتر حذف الحساب"))
        assertTrue("delete-me" in book.subs)
        assertTrue(book.archive.none { it.name == "delete-me" })
    }

    @Test fun disconnectIsNotReportedSuccessfulUntilSessionDisappears() {
        io.put(B.ACTIVE, "name" to "a", "service" to "pppoe")
        val refusing = object : RouterIo by io {
            override suspend fun remove(path: String, id: String) {
                if (path != B.ACTIVE) io.remove(path, id)
            }
        }
        val result = runBlocking {
            BroadbandOps(refusing, um, { book }, { book = it }, { 100 }, { "t" })
                .run(listOf(Op.Disconnect("a")))
        }
        assertEquals(0, result.done)
        assertTrue(result.errors.single().contains("ما زالت نشطة"))
    }

    @Test fun createIsNotReportedSuccessfulWhenRouterDoesNotExposeTheNewSecret() {
        val refusing = object : RouterIo by io {
            override suspend fun add(path: String, values: Map<String, String>) {
                if (path != B.SECRET) io.add(path, values)
            }
        }
        val result = runBlocking {
            BroadbandOps(refusing, um, { book }, { book = it }, { 100 }, { "t" })
                .run(listOf(add("not-visible")))
        }
        assertEquals(0, result.done)
        assertTrue(result.errors.single().contains("لم يظهر الحساب"))
        assertFalse("not-visible" in book.subs)
    }

    @Test fun lostConnectionKeepsTheCountOfWhatSucceeded() {
        val dropping = object : RouterIo by io {
            var adds = 0
            override suspend fun add(path: String, values: Map<String, String>) {
                if (++adds == 2) throw java.io.IOException("down")
                io.add(path, values)
            }
        }
        val result = runBlocking {
            BroadbandOps(dropping, um, { book }, { book = it }, { 100 }, { "t" }).run(listOf(add("a"), add("b"), add("c")))
        }
        assertEquals(1, result.done)
        assertTrue(result.errors.first().contains("b"))
        assertEquals(1, io.tables.getValue(B.SECRET).size)
        assertEquals(setOf("a"), book.subs.keys)
    }

    @Test fun renewingASuspendedAccountWarns() {
        run(add("a")); run(Op.Enable("a", false))
        assertEquals(1, run(Op.Renew("a", 30)).notes.size)
        assertEquals("true", secret()["disabled"])
    }

    @Test fun savingAProfileLeavesUntouchedOnlyOneAlone() {
        io.put(B.PROFILE, "name" to "keep", "only-one" to "no")
        val before = io.tables.getValue(B.PROFILE).last()
        val id = before.getValue(".id")
        assertEquals(1, run(Op.SaveProfile("keep", id, "5M", "20M", "", "", false, "", 30)).done)
        val row = io.tables.getValue(B.PROFILE).last()
        assertEquals(before["only-one"], row["only-one"])
        assertEquals("5M/20M", row["rate-limit"])
    }

    @Test fun profileInputIsValidated() {
        assertNull(B.profileError("p", "", "", 0))
        assertNotNull(B.profileError("p", "5M", "", 30))
        assertNotNull(B.profileError("p", "5.5M", "20M", 30))
        assertNotNull(B.profileError("p", "", "", null))
        assertFalse(B.validDays(0))
    }

    @Test fun recreatedAccountKeepsNotes() {
        run(Op.Add("a", "x", "p10", B.Source.SECRET, "n", "1", 30, notes = "ملاحظة"))
        assertEquals("ملاحظة", book.subs.getValue("a").notes)
    }
}
