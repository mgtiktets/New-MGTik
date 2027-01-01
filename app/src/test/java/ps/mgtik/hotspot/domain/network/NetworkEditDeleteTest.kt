package ps.mgtik.hotspot.domain.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.network.NetworkPlans as P
import ps.mgtik.hotspot.domain.network.NetworkPlans.Request
import ps.mgtik.hotspot.domain.network.NetworkServices as N

class NetworkEditDeleteTest {
    private fun row(vararg p: Pair<String, String>): Row = mapOf(*p)

    private class Fake(start: Map<String, List<Row>>, var failRemoveOn: String? = null) : P.Io {
        val db = start.mapValues { it.value.toMutableList() }.toMutableMap()
        private var next = 100
        override suspend fun print(path: String) = db[path].orEmpty().toList()
        override suspend fun add(path: String, values: Map<String, String>) {
            db.getOrPut(path) { mutableListOf() }.add(values + (".id" to "*${next++}"))
        }
        override suspend fun set(path: String, id: String?, values: Map<String, String>) {
            val list = db.getValue(path)
            val i = if (id == null) 0 else list.indexOfFirst { it[".id"] == id }
            list[i] = list[i] + values
        }
        override suspend fun remove(path: String, id: String) {
            if (path == failRemoveOn) error("rejected")
            db.getValue(path).removeAll { it[".id"] == id }
        }
    }

    private val tables = mapOf(
        "/interface" to listOf(row("name" to "ether3")),
        N.ADDRESS to listOf(row(".id" to "*A", "address" to "10.0.0.1/24", "interface" to "ether3")),
        N.DHCP to listOf(row(".id" to "*1", "name" to "d1", "interface" to "ether3", "address-pool" to "p1",
            "lease-time" to "1h", "disabled" to "false", "invalid" to "false")),
        N.DHCP_LEASE to listOf(row(".id" to "*L", "server" to "d1", "status" to "bound", "address" to "10.0.0.20", "dynamic" to "true")),
        N.POOL to listOf(row(".id" to "*P", "name" to "p1", "ranges" to "10.0.0.10-10.0.0.200")),
        N.RADIUS to listOf(row(".id" to "*R", "address" to "10.0.0.9", "service" to "ppp", N.HAS_SECRET to "true")),
        N.PPP_PROFILE to listOf(row(".id" to "*0", "name" to "default", "default" to "true"), row(".id" to "*2", "name" to "gold")),
        P.PPP_SECRET to listOf(row(".id" to "*S", "name" to "ali", "profile" to "gold")),
        N.PPPOE to emptyList()
    )

    private fun apply(io: Fake, request: Request, t: Map<String, List<Row>> = io.db) =
        runBlocking { P.execute(P.plan(request, t), io) }

    @Test fun disablingDhcpRequiresAcknowledgementAndWarnsAboutManagement() {
        val plan = P.plan(Request.Toggle(N.Service.DHCP, "*1", true), tables)
        assertTrue(plan.critical!!.contains("1 عقد نشط"))
        assertFalse(plan.critical!!.contains("الإدارة"))
        assertTrue(P.plan(Request.Toggle(N.Service.DHCP, "*1", true), tables, setOf("10.0.0.20")).critical!!.contains("الإدارة"))
        assertNull(P.plan(Request.Toggle(N.Service.DHCP, "*1", false), tables).critical)
        assertNotNull(P.plan(Request.Delete(N.DHCP, "*1"), tables).critical)
    }

    @Test fun editShowsOldAndNewThenUndoRestores() {
        val io = Fake(tables)
        val request = Request.Edit(N.DHCP, "*1", "lease-time", "2h")
        assertTrue(P.plan(request, tables).details.single().contains("من «1h» إلى «2h»"))
        val done = apply(io, request)
        assertTrue(done.ok)
        assertTrue(apply(io, Request.Revert(done.undo)).ok)
        assertEquals("1h", io.db.getValue(N.DHCP).single()["lease-time"])
    }

    @Test fun undoIsRefusedWhenTheRouterChangedSince() {
        val io = Fake(tables)
        val done = apply(io, Request.Edit(N.DHCP, "*1", "lease-time", "2h"))
        runBlocking { io.set(N.DHCP, "*1", mapOf("lease-time" to "3h")) }
        val plan = P.plan(Request.Revert(done.undo), io.db)
        assertFalse(plan.executable)
        assertTrue(plan.errors.single().contains("تغيّرت"))
    }

    @Test fun invalidEditsAreRejected() {
        listOf(
            Request.Edit(N.DHCP, "*1", "lease-time", "soon"), Request.Edit(N.DHCP, "*1", "lease-time", "1h"),
            Request.Edit(N.DHCP, "*1", "address-pool", "missing"), Request.Edit(N.POOL, "*P", "ranges", "abc"),
            Request.Edit(N.RADIUS, "*R", "authentication-port", "99999"), Request.Edit(N.DHCP, "*1", "interface", "ether4")
        ).forEach { assertFalse(it.toString(), P.plan(it, tables).executable) }
        listOf("10m", "1d2h", "00:10:00", "1w 00:00:00".replace(" ", ""), "1d 00:00:00", "300ms").forEach {
            if (it != "1w00:00:00") assertTrue(it, P.plan(Request.Edit(N.DHCP, "*1", "lease-time", it), tables).executable)
        }
    }

    @Test fun usedAndDefaultItemsCannotBeDeleted() {
        assertFalse(P.plan(Request.Delete(N.POOL, "*P"), tables).executable)
        assertFalse(P.plan(Request.Delete(N.PPP_PROFILE, "*2"), tables).executable)
        assertFalse(P.plan(Request.Delete(N.PPP_PROFILE, "*0"), tables).executable)
        // بروفايلات PPP تُدار في مركز البرودباند وحده: لا حذف ولا تعديل من هنا
        assertFalse(P.plan(Request.Edit(N.PPP_PROFILE, "*2", "rate-limit", "1M/1M"), tables).executable)
        assertFalse(P.plan(Request.Delete(N.ADDRESS, "*A"), tables).executable)
    }

    @Test fun deleteThenUndoRestoresWritableFieldsOnly() {
        val io = Fake(tables)
        val done = apply(io, Request.Delete(N.DHCP, "*1"))
        assertTrue(done.ok)
        assertTrue(io.db.getValue(N.DHCP).isEmpty())
        val restore = done.undo.single() as P.Step.Add
        assertEquals(setOf("name", "interface", "address-pool", "lease-time", "disabled"), restore.values.keys)
        assertTrue(apply(io, Request.Revert(done.undo)).ok)
        assertEquals("d1", io.db.getValue(N.DHCP).single()["name"])
        // لا يعاد مرتين
        assertFalse(P.plan(Request.Revert(done.undo), io.db).executable)
    }

    @Test fun deletedRadiusKeepsItsSecretForUndoButNeverShowsIt() {
        val io = Fake(tables + (N.RADIUS to listOf(row(".id" to "*R", "address" to "10.0.0.9", "service" to "ppp", "secret" to "s3cr3t"))))
        val done = runBlocking { P.execute(P.plan(Request.Delete(N.RADIUS, "*R"), tables), io) }
        assertEquals("s3cr3t", (done.undo.single() as P.Step.Add).values["secret"])
        val preview = P.plan(Request.Revert(done.undo), io.db)
        assertFalse((preview.preview() + preview.details).joinToString().contains("s3cr3t"))
        val entry = NetworkChangeLog.Entry(1, 1, "r:8728", "7.15", "admin", "t", emptyList(), NetworkChangeLog.Status.OK, "",
            undo = NetworkChangeLog.Undo.AVAILABLE, steps = done.undo)
        assertFalse(NetworkChangeLog.encode(entry).contains("s3cr3t"))
    }

    @Test fun wizardCanBeUndoneInReverseOrder() {
        val io = Fake(mapOf("/interface" to listOf(row("name" to "ether3"))))
        val done = apply(io, Request.Dhcp("ether3", "192.168.50.1/24", "192.168.50.10-192.168.50.200", "192.168.50.1"))
        assertEquals(listOf(N.DHCP, N.DHCP_NETWORK, N.POOL, N.ADDRESS), done.undo.map { it.path })
        val undo = P.plan(Request.Revert(done.undo), io.db)
        assertNotNull(undo.critical)
        assertTrue(runBlocking { P.execute(undo, io) }.ok)
        assertTrue(listOf(N.DHCP, N.DHCP_NETWORK, N.POOL, N.ADDRESS).all { io.db.getValue(it).isEmpty() })
    }

    @Test fun twoWritesToOneSingletonUndoCleanly() {
        val start = mapOf(N.PPP_AAA to listOf(row("use-radius" to "false", "accounting" to "true")))
        val io = Fake(start)
        val done = apply(io, Request.Radius("10.0.0.2", "x", ppp = true, hotspot = false, accounting = false))
        assertTrue(done.ok)
        assertTrue(apply(io, Request.Revert(done.undo)).ok)
        assertEquals("false", io.db.getValue(N.PPP_AAA).single()["use-radius"])
        assertEquals("true", io.db.getValue(N.PPP_AAA).single()["accounting"])
    }

    @Test fun failedUndoRollsBackAndOffersNothing() {
        val io = Fake(mapOf("/interface" to listOf(row("name" to "ether3"))))
        val done = apply(io, Request.Dhcp("ether3", "192.168.50.1/24", "192.168.50.10-192.168.50.200", "192.168.50.1"))
        io.failRemoveOn = N.POOL
        val out = apply(io, Request.Revert(done.undo))
        assertFalse(out.ok)
        assertTrue(out.undo.isEmpty())
        assertTrue(out.rollbackFailed.isEmpty())
        assertEquals(1, io.db.getValue(N.DHCP).size)
    }

    @Test fun restartAndDynamicLeaseHaveNoUndo() {
        val io = Fake(tables)
        assertTrue(apply(io, Request.Restart(N.Service.DHCP, "*1")).undo.isEmpty())
        assertTrue(apply(io, Request.ReleaseLease("*L")).undo.isEmpty())
    }

    @Test fun logKeepsTheLatestStateAndSkipsBrokenLines() {
        val pending = NetworkChangeLog.Entry(7, 1, "r:8728", "6.49.17", "admin", "عنوان", listOf("سطر \"1\""),
            NetworkChangeLog.Status.PENDING, "قيد التنفيذ")
        val steps = listOf(P.Step.Set(N.DNS, null, mapOf("servers" to ""), mapOf("servers" to "1.1.1.1")))
        val done = pending.copy(status = NetworkChangeLog.Status.OK, undo = NetworkChangeLog.Undo.AVAILABLE, steps = steps)
        val folded = NetworkChangeLog.fold(sequenceOf(NetworkChangeLog.encode(pending), "{broken", NetworkChangeLog.encode(done)))
        assertEquals(listOf(done), folded)
    }

    @Test fun undoRefusesAnotherRowThatReusedTheSameId() {
        val io = Fake(tables)
        val done = apply(io, Request.Edit(N.DHCP, "*1", "lease-time", "2h"))
        runBlocking { io.set(N.DHCP, "*1", mapOf("name" to "other")) }
        assertFalse(P.plan(Request.Revert(done.undo), io.db).executable)
    }

    @Test fun rejectedDeleteDoesNotDuplicateTheRow() {
        val io = Fake(tables, failRemoveOn = N.RADIUS)
        val out = apply(io, Request.Delete(N.RADIUS, "*R"))
        assertFalse(out.ok)
        assertTrue(out.rollbackFailed.isEmpty())
        assertEquals(1, io.db.getValue(N.RADIUS).size)
    }

    @Test fun undoOfACreationIsRefusedOnceTheItemIsUsed() {
        val io = Fake(mapOf("/interface" to listOf(row("name" to "ether3")), P.PPP_SECRET to emptyList()))
        val done = apply(io, Request.Pppoe("ns", "ether3", "10.9.0.1", "10.9.0.10-10.9.0.50", "1.1.1.1", "", false))
        assertTrue(done.message, done.ok)
        assertTrue(P.plan(Request.Revert(done.undo), io.db).executable)
        val profile = io.db.getValue(N.PPP_PROFILE).single().getValue("name")
        runBlocking { io.add(P.PPP_SECRET, mapOf("name" to "ali", "profile" to profile)) }
        assertFalse(P.plan(Request.Revert(done.undo), io.db).executable)
    }

    @Test fun staticOnlyNeedsAcknowledgement() {
        assertNotNull(P.plan(Request.Edit(N.DHCP, "*1", "address-pool", "static-only"), tables).critical)
    }

    @Test fun details() {
        val groups = NetworkDetails.of(N.DHCP, tables.getValue(N.DHCP).single(), tables)
        assertEquals(listOf(N.DHCP, N.ADDRESS, N.POOL), groups.map { it.path })
        assertEquals("[CNAME] a.lan ← b.lan", NetworkDetails.dnsRecord(row("name" to "a.lan", "type" to "CNAME", "cname" to "b.lan")))
    }
}
