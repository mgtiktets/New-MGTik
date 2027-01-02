package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.RouterConnectionType

/** راوتر وهمي في الذاكرة: جداول بحسب المسار، .id تلقائي، ويسجّل الأوامر الكاملة (command). */
private class FakeRouterApi : RouterApi {
    override val kind = RouterConnectionType.API
    override val port = 8728
    val tables = mutableMapOf<String, MutableList<MutableMap<String, String>>>()
    val commands = mutableListOf<Pair<String, Map<String, Any?>>>()
    private var seq = 0
    /** يسمح باختبار كتابة متزامنة/منافسة بدلاً من الإضافة المطلوبة. */
    var interceptAdd: ((String, Map<String, Any?>) -> Boolean)? = null

    private fun table(path: String) = tables.getOrPut(path) { mutableListOf() }

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> =
        table(path).filter { row -> query.all { (k, v) -> row[k] == v } }
            .map { row -> JsonObject(row.mapValues { JsonPrimitive(it.value) }) }

    override suspend fun add(path: String, attrs: Map<String, Any?>) {
        if (interceptAdd?.invoke(path, attrs) == true) return
        val row = attrs.mapValues { it.value.toString() }.toMutableMap()
        row[".id"] = "*${++seq}"
        table(path).add(row)
    }

    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) {
        val row = table(path).first { it[".id"] == ref }
        attrs.forEach { (k, v) -> row[k] = v.toString() }
    }

    var interceptRemove: ((String, String) -> Boolean)? = null

    override suspend fun remove(path: String, ref: String): Boolean {
        if (interceptRemove?.invoke(path, ref) == true) throw IllegalStateException("simulated remove failure")
        return table(path).removeAll { it[".id"] == ref }
    }

    override suspend fun setSingle(path: String, attrs: Map<String, Any?>) {
        val row = table(path).first()
        attrs.forEach { (k, v) -> row[k] = v.toString() }
    }

    override suspend fun action(path: String, action: String, ref: String?) = Unit

    /** يُنفَّذ بعد تسجيل كل أمر؛ يسمح بمحاكاة أثر الأمر على الجداول (أو غيابه). */
    var onCommand: ((String, Map<String, Any?>) -> Unit)? = null

    override suspend fun command(path: String, attrs: Map<String, Any?>) {
        commands += path to attrs
        val customEffect = onCommand
        if (customEffect != null) {
            customEffect.invoke(path, attrs)
        } else if (path.endsWith("/create-and-activate-profile")) {
            // السلوك الافتراضي للراوتر الوهمي: ON_ASSIGN يجعل actual-profile ظاهرة فوراً؛ FIRST_AUTH لا يبدأ قبل دخول المستخدم.
            val id = attrs["numbers"]?.toString()
            val packageName = attrs["profile"]?.toString()
            val user = tables["/tool/user-manager/user"]?.firstOrNull { it[".id"] == id }
            val startsAt = tables["/tool/user-manager/profile"]?.firstOrNull { it["name"] == packageName }?.get("starts-at")
            if (user != null && startsAt.equals("now", ignoreCase = true)) user["actual-profile"] = packageName.orEmpty()
        }
    }

    override fun close() = Unit
}

class UserManDialectTest {

    /** لا تشارك اختبارات اللهجة ذاكرة اكتشاف مسارات RouterOS بين راوترات وهمية مستقلة. */
    @org.junit.Before fun resetV6AssignmentDiscovery() = UmV6AssignmentSource.invalidate()

    private val spec = UmPackageSpec(
        name = "gold-1m", rxKbps = 512, txKbps = 1024, sharedUsers = 2,
        uptimeSeconds = 7_200, transferBytes = 1_073_741_824L, validitySeconds = 86_400
    )

    @Test
    fun `dialect is chosen from the RouterOS major version`() {
        assertEquals(UmGeneration.V7, UserManSource.dialectForVersion("7.14.1 (stable)")!!.generation)
        assertEquals(UmGeneration.V6, UserManSource.dialectForVersion("6.49.10 (long-term)")!!.generation)
        assertNull(UserManSource.dialectForVersion(""))
        assertNull(UserManSource.dialectForVersion("garbled"))
    }

    @Test
    fun `v7 upsert writes limitation profile and link then is idempotent`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec); d.upsertPackage(api, spec)
        assertEquals(1, api.tables["/user-manager/limitation"]!!.size)
        assertEquals(1, api.tables["/user-manager/profile"]!!.size)
        assertEquals(1, api.tables["/user-manager/profile-limitation"]!!.size)
        val lim = api.tables["/user-manager/limitation"]!!.single()
        assertEquals("mgtik-gold-1m", lim["name"]); assertEquals("512k", lim["rate-limit-rx"]); assertEquals("1024k", lim["rate-limit-tx"])
        assertEquals("7200s", lim["uptime-limit"]); assertEquals("1073741824", lim["transfer-limit"])
        val prof = api.tables["/user-manager/profile"]!!.single()
        assertEquals("86400s", prof["validity"]); assertEquals("2", prof["override-shared-users"])
        val back = d.listPackages(api).single()
        assertEquals(spec, UmPackageSpec(back.name, back.rxKbps, back.txKbps, back.sharedUsers, back.uptimeSeconds, back.transferBytes, back.validitySeconds))
    }

    @Test
    fun `limitation deletion is blocked while any profile references it`() = runBlocking {
        val api = FakeRouterApi()
        api.tables["/user-manager/limitation"] = mutableListOf(
            mutableMapOf(".id" to "*l1", "name" to "mgtik-shared-limit")
        )
        api.tables["/user-manager/profile"] = mutableListOf(
            mutableMapOf(".id" to "*p1", "name" to "profile-a"),
            mutableMapOf(".id" to "*p2", "name" to "profile-b")
        )
        api.tables["/user-manager/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*r1", "profile" to "profile-a", "limitation" to "mgtik-shared-limit"),
            mutableMapOf(".id" to "*r2", "profile" to "profile-b", "limitation" to "mgtik-shared-limit")
        )

        val error = runCatching { UserManV7Dialect().removeLimitation(api, "mgtik-shared-limit") }.exceptionOrNull()

        assertTrue(error is RouterCommandRejected)
        assertEquals(1, api.tables["/user-manager/limitation"]!!.size)
        assertEquals(2, api.tables["/user-manager/profile-limitation"]!!.size)
        assertEquals(0, UserManV7Dialect().removeLimitations(api, listOf("mgtik-shared-limit")))
    }

    @Test
    fun `bulk profile limitation update restores previous links and schedules after partial failure`() = runBlocking {
        val api = FakeRouterApi()
        api.tables["/user-manager/profile"] = mutableListOf(
            mutableMapOf(".id" to "*p1", "name" to "profile-a")
        )
        api.tables["/user-manager/limitation"] = mutableListOf(
            mutableMapOf(".id" to "*l1", "name" to "old-limit"),
            mutableMapOf(".id" to "*l2", "name" to "new-limit")
        )
        api.tables["/user-manager/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*r1", "profile" to "profile-a", "limitation" to "old-limit",
                "from-time" to "08:00:00", "till-time" to "18:00:00", "weekdays" to "mon,tue")
        )
        var failOnce = true
        api.interceptRemove = { path, _ ->
            if (failOnce && path == "/user-manager/profile-limitation") {
                failOnce = false
                true
            } else false
        }

        val error = runCatching {
            UserManV7Dialect().setProfileLimitations(api, "profile-a", listOf("new-limit"))
        }.exceptionOrNull()

        assertNotNull(error)
        val links = api.tables["/user-manager/profile-limitation"]!!
        assertEquals(1, links.size)
        assertEquals("old-limit", links.single()["limitation"])
        assertEquals("08:00:00", links.single()["from-time"])
        assertEquals("18:00:00", links.single()["till-time"])
        assertEquals("mon,tue", links.single()["weekdays"])
    }

    @Test
    fun `profile deletion restores limitation links and schedules when profile removal fails`() = runBlocking {
        val api = FakeRouterApi()
        api.tables["/user-manager/profile"] = mutableListOf(
            mutableMapOf(".id" to "*p1", "name" to "profile-a")
        )
        api.tables["/user-manager/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*r1", "profile" to "profile-a", "limitation" to "limit-a",
                "from-time" to "08:00:00", "till-time" to "18:00:00", "weekdays" to "mon,tue"),
            mutableMapOf(".id" to "*r2", "profile" to "profile-a", "limitation" to "limit-b")
        )
        api.interceptRemove = { path, _ -> path == "/user-manager/profile" }

        val error = runCatching { UserManV7Dialect().removeProfile(api, "profile-a") }.exceptionOrNull()

        assertNotNull(error)
        assertEquals(1, api.tables["/user-manager/profile"]!!.size)
        val links = api.tables["/user-manager/profile-limitation"]!!
        assertEquals(2, links.size)
        assertEquals("08:00:00", links.first { it["limitation"] == "limit-a" }["from-time"])
        assertEquals("18:00:00", links.first { it["limitation"] == "limit-a" }["till-time"])
        assertEquals("mon,tue", links.first { it["limitation"] == "limit-a" }["weekdays"])
    }

    @Test
    fun `profile rename preserves limitation link schedules`() = runBlocking {
        val api = FakeRouterApi()
        api.tables["/user-manager/profile"] = mutableListOf(
            mutableMapOf(".id" to "*p1", "name" to "old-profile", "name-for-users" to "Old")
        )
        api.tables["/user-manager/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*r1", "profile" to "old-profile", "limitation" to "limit-a",
                "from-time" to "08:00:00", "till-time" to "18:00:00", "weekdays" to "mon,tue")
        )

        assertTrue(UserManV7Dialect().renameProfile(api, "old-profile", "new-profile", true))

        assertEquals("new-profile", api.tables["/user-manager/profile"]!!.single()["name"])
        assertEquals("new-profile", api.tables["/user-manager/profile"]!!.single()["name-for-users"])
        val links = api.tables["/user-manager/profile-limitation"]!!
        assertEquals(1, links.size)
        assertEquals("new-profile", links.single()["profile"])
        assertEquals("08:00:00", links.single()["from-time"])
        assertEquals("18:00:00", links.single()["till-time"])
        assertEquals("mon,tue", links.single()["weekdays"])
    }

    @Test
    fun `limitation rename recreates profile links with their original schedules`() = runBlocking {
        val api = FakeRouterApi()
        api.tables["/user-manager/limitation"] = mutableListOf(
            mutableMapOf(".id" to "*l1", "name" to "old-limit")
        )
        api.tables["/user-manager/profile"] = mutableListOf(
            mutableMapOf(".id" to "*p1", "name" to "profile-a"),
            mutableMapOf(".id" to "*p2", "name" to "profile-b")
        )
        api.tables["/user-manager/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*r1", "profile" to "profile-a", "limitation" to "old-limit",
                "from-time" to "08:00:00", "till-time" to "18:00:00", "weekdays" to "mon,tue"),
            mutableMapOf(".id" to "*r2", "profile" to "profile-b", "limitation" to "old-limit",
                "from-time" to "09:00:00", "till-time" to "17:00:00", "weekdays" to "wed,thu")
        )

        assertTrue(UserManV7Dialect().renameLimitation(api, "old-limit", "new-limit"))

        val links = api.tables["/user-manager/profile-limitation"]!!
        assertEquals(2, links.size)
        assertTrue(links.all { it["limitation"] == "new-limit" })
        assertEquals("08:00:00", links.first { it["profile"] == "profile-a" }["from-time"])
        assertEquals("18:00:00", links.first { it["profile"] == "profile-a" }["till-time"])
        assertEquals("mon,tue", links.first { it["profile"] == "profile-a" }["weekdays"])
        assertEquals("09:00:00", links.first { it["profile"] == "profile-b" }["from-time"])
        assertEquals("17:00:00", links.first { it["profile"] == "profile-b" }["till-time"])
        assertEquals("wed,thu", links.first { it["profile"] == "profile-b" }["weekdays"])
    }

    @Test
    fun `limitation rename rolls back name and links when replacement cannot be verified`() = runBlocking {
        val api = FakeRouterApi()
        api.tables["/user-manager/limitation"] = mutableListOf(
            mutableMapOf(".id" to "*l1", "name" to "old-limit")
        )
        api.tables["/user-manager/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*r1", "profile" to "profile-a", "limitation" to "old-limit",
                "from-time" to "08:00:00", "till-time" to "18:00:00", "weekdays" to "mon,tue")
        )
        api.interceptAdd = { path, _ -> path == "/user-manager/profile-limitation" }

        val error = runCatching { UserManV7Dialect().renameLimitation(api, "old-limit", "new-limit") }.exceptionOrNull()

        assertTrue(error is RouterCommandRejected)
        assertEquals("old-limit", api.tables["/user-manager/limitation"]!!.single()["name"])
        assertEquals(1, api.tables["/user-manager/profile-limitation"]!!.size)
        assertEquals("old-limit", api.tables["/user-manager/profile-limitation"]!!.single()["limitation"])
        assertEquals("08:00:00", api.tables["/user-manager/profile-limitation"]!!.single()["from-time"])
        assertEquals("mon,tue", api.tables["/user-manager/profile-limitation"]!!.single()["weekdays"])
    }

    @Test
    fun `shared limitation update is rejected without changing router values`() = runBlocking {
        val api = FakeRouterApi()
        api.tables["/user-manager/limitation"] = mutableListOf(
            mutableMapOf(".id" to "*l1", "name" to "shared-limit", "rate-limit-rx" to "1M")
        )
        api.tables["/user-manager/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*r1", "profile" to "profile-a", "limitation" to "shared-limit"),
            mutableMapOf(".id" to "*r2", "profile" to "profile-b", "limitation" to "shared-limit")
        )

        val error = runCatching {
            UserManV7Dialect().updateLimitation(api, UmLimitationSpec(name = "shared-limit", rxKbps = 2048))
        }.exceptionOrNull()

        assertTrue(error is RouterCommandRejected)
        assertEquals("1M", api.tables["/user-manager/limitation"]!!.single()["rate-limit-rx"])
        assertTrue(api.commands.isEmpty())
    }

    @Test
    fun `v7 user lifecycle create disable renew delete`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        d.createUser(api, "u1", "pw", "MGTIK-1", "gold-1m", disabled = false)
        assertEquals("gold-1m", d.findUser(api, "u1")!!.packageName)
        d.setDisabled(api, "u1", true)
        assertTrue(d.findUser(api, "u1")!!.disabled)
        d.activatePackage(api, "u1", "gold-1m", renew = true)
        assertEquals(2, api.tables["/user-manager/user-profile"]!!.size)
        assertTrue(d.deleteUser(api, "u1"))
        assertNull(d.findUser(api, "u1"))
        assertTrue(api.tables["/user-manager/user-profile"]!!.isEmpty())
        assertFalse(d.deleteUser(api, "u1"))
    }

    @Test
    fun `v7 activation does not accept an unrelated concurrent assignment as verification`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        api.tables["/user-manager/user"] = mutableListOf(
            mutableMapOf(".id" to "*u1", "username" to "u1")
        )
        api.interceptAdd = { path, attrs ->
            if (path == "/user-manager/user-profile" && attrs["profile"] == "gold-1m") {
                // محاكاة كتابة متزامنة أضافت باقة أخرى بينما إسناد gold لم يظهر.
                api.tables.getOrPut(path) { mutableListOf() }.add(
                    mutableMapOf(".id" to "*other", "user" to "u1", "profile" to "silver-1m", "state" to "running")
                )
                true
            } else false
        }

        val error = try {
            d.activatePackage(api, "u1", "gold-1m", renew = true)
            null
        } catch (e: RouterApiException) {
            e
        }

        assertNotNull("يجب ألا تُقبل زيادة صفوف غير مرتبطة بالباقة المطلوبة", error)
        assertEquals("silver-1m", api.tables["/user-manager/user-profile"]!!.single()["profile"])
    }

    @Test
    fun `v7 package deletion is blocked while a user has an assignment`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        api.tables["/user-manager/user"] = mutableListOf(
            mutableMapOf(".id" to "*u1", "name" to "u1")
        )
        api.tables["/user-manager/profile"] = mutableListOf(
            mutableMapOf(".id" to "*p1", "name" to "gold-1m")
        )
        api.tables["/user-manager/limitation"] = mutableListOf(
            mutableMapOf(".id" to "*l1", "name" to "mgtik-gold-1m")
        )
        api.tables["/user-manager/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*link", "profile" to "gold-1m", "limitation" to "mgtik-gold-1m")
        )
        api.tables["/user-manager/user-profile"] = mutableListOf(
            mutableMapOf(".id" to "*a1", "user" to "u1", "profile" to "gold-1m", "state" to "running")
        )

        val error = try { d.deletePackage(api, "gold-1m"); null } catch (e: RouterCommandRejected) { e }

        assertNotNull("يجب منع حذف باقة ما زالت مسندة لمستخدم", error)
        assertEquals(1, api.tables["/user-manager/profile"]!!.size)
        assertEquals(1, api.tables["/user-manager/limitation"]!!.size)
        assertEquals(1, api.tables["/user-manager/profile-limitation"]!!.size)
    }

    @Test
    fun `v6 package deletion is blocked while a user has an actual profile`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV6Dialect()
        api.tables["/tool/user-manager/user"] = mutableListOf(
            mutableMapOf(".id" to "*u1", "username" to "u1", "actual-profile" to "gold-1m")
        )
        api.tables["/tool/user-manager/profile"] = mutableListOf(
            mutableMapOf(".id" to "*p1", "name" to "gold-1m")
        )
        api.tables["/tool/user-manager/profile/limitation"] = mutableListOf(
            mutableMapOf(".id" to "*l1", "name" to "mgtik-gold-1m")
        )
        api.tables["/tool/user-manager/profile/profile-limitation"] = mutableListOf(
            mutableMapOf(".id" to "*link", "profile" to "gold-1m", "limitation" to "mgtik-gold-1m")
        )

        val error = try { d.deletePackage(api, "gold-1m"); null } catch (e: RouterCommandRejected) { e }

        assertNotNull("يجب منع حذف باقة v6 ما زالت مسندة لمستخدم", error)
        assertEquals(1, api.tables["/tool/user-manager/profile"]!!.size)
        assertEquals(1, api.tables["/tool/user-manager/profile/limitation"]!!.size)
        assertEquals(1, api.tables["/tool/user-manager/profile/profile-limitation"]!!.size)
    }

    @Test
    fun `v6 limitation uses legacy treshold spelling while v7 uses threshold`() = runBlocking {
        val burst = UmBurstDir(rateKbps = 2048, thresholdKbps = 1024, timeSeconds = 10)
        val v6Api = FakeRouterApi()
        UserManV6Dialect().upsertPackage(v6Api, spec.copy(burstRx = burst))
        val v6Limit = v6Api.tables["/tool/user-manager/profile/limitation"]!!.single()
        assertEquals("1024k", v6Limit["rate-limit-burst-treshold-rx"])
        assertFalse("rate-limit-burst-threshold-rx" in v6Limit)

        val v7Api = FakeRouterApi()
        UserManV7Dialect().upsertPackage(v7Api, spec.copy(burstRx = burst))
        val v7Limit = v7Api.tables["/user-manager/limitation"]!!.single()
        assertEquals("1024k", v7Limit["rate-limit-burst-threshold-rx"])
        assertFalse("rate-limit-burst-treshold-rx" in v7Limit)
    }

    @Test
    fun `v6 activation uses create-and-activate-profile with customer and user id`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV6Dialect()
        d.upsertPackage(api, spec)
        assertEquals("admin", api.tables["/tool/user-manager/profile"]!!.single()["owner"])
        d.createUser(api, "u1", "pw", "", "gold-1m", disabled = false)
        val (path, attrs) = api.commands.single()
        assertEquals("/tool/user-manager/user/create-and-activate-profile", path)
        assertEquals("admin", attrs["customer"]); assertEquals("gold-1m", attrs["profile"])
        assertEquals(api.tables["/tool/user-manager/user"]!!.single()[".id"], attrs["numbers"])
        assertNotNull(d.findUser(api, "u1"))
    }

    @Test
    fun `unit parsers handle routeros formats`() {
        assertEquals(93_784L, UmUnits.parseDurationSeconds("1d2h3m4s"))
        assertEquals(600L, UmUnits.parseDurationSeconds("00:10:00"))
        assertNull(UmUnits.parseDurationSeconds("abc"))
        assertEquals(512, UmUnits.parseRateKbps("512k")); assertEquals(2_000, UmUnits.parseRateKbps("2M"))
        assertEquals(1_500, UmUnits.parseRateKbps("1500000")); assertEquals(0, UmUnits.parseRateKbps(null))
    }

    // ───────────── تدقيق User Manager: إصلاحات مثبتة بالاختبار (محاكاة فقط، ليست دليل تشغيل حقيقي) ─────────────

    @Test
    fun `byte counters parse plain and routeros display formats without silently zeroing`() {
        assertEquals(5_368_709_120L, UmUnits.parseBytes("5368709120"))
        assertEquals(5_368_709_120L, UmUnits.parseBytes("5368709120B"))
        assertEquals(1_073_741_824L, UmUnits.parseBytes("1GiB"))
        assertEquals(1_048_576L, UmUnits.parseBytes("1.0 MiB"))
        assertNull(UmUnits.parseBytes("abc")); assertNull(UmUnits.parseBytes(""))
    }

    @Test
    fun `v7 session counters with unit suffix are counted`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        api.tables["/user-manager/session"] = mutableListOf(
            mutableMapOf(".id" to "*1", "user" to "u1", "upload" to "2048B", "download" to "1KiB", "uptime" to "1m")
        )
        val u = d.usage(api, "u1")
        assertEquals(2048L, u.uploadBytes); assertEquals(1024L, u.downloadBytes)
    }

    @Test
    fun `period start is end-time minus validity and unknown when open ended`() {
        val end = UmUnits.parseRouterDateTime("2026-11-06 08:00:00")!!
        assertEquals(end - 86_400L, UmUnits.periodStartSeconds("2026-11-06 08:00:00", 86_400L))
        assertNull(UmUnits.periodStartSeconds("unlimited", 86_400L))
        assertNull(UmUnits.periodStartSeconds("not-yet-running", 86_400L))
        assertNull(UmUnits.periodStartSeconds("2026-11-06 08:00:00", null))
        assertNull(UmUnits.periodStartSeconds("2026-11-06 08:00:00", 0L))
    }

    @Test
    fun `v7 period usage uses end-time and profile validity since user-profile has no start-time`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        api.tables["/user-manager/profile"] = mutableListOf(mutableMapOf(".id" to "*p", "name" to "gold", "validity" to "1d"))
        api.tables["/user-manager/user-profile"] = mutableListOf(
            mutableMapOf(".id" to "*a", "user" to "u1", "profile" to "gold", "state" to "running-active", "end-time" to "2026-11-06 08:00:00")
        )
        api.tables["/user-manager/session"] = mutableListOf(
            mutableMapOf(".id" to "*s1", "user" to "u1", "started" to "2026-11-04 09:00:00", "upload" to "100", "download" to "200", "uptime" to "1h"),
            mutableMapOf(".id" to "*s2", "user" to "u1", "started" to "2026-11-05 10:00:00", "upload" to "10", "download" to "20", "uptime" to "30m")
        )
        val p = d.periodUsage(api, "u1")
        assertEquals(10L, p.uploadBytes); assertEquals(20L, p.downloadBytes); assertEquals(1_800L, p.uptimeSeconds)
        assertEquals(110L, d.usage(api, "u1").uploadBytes)
    }

    @Test
    fun `unlinked own limitation is not reported as the package limits and does not match the spec`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        assertTrue(d.listPackages(api).single().matches(spec))
        api.tables["/user-manager/profile-limitation"]!!.clear() // إنشاء جزئي: القيد موجود والرابط ضائع
        val partial = d.listPackages(api).single()
        assertFalse(partial.limitationLinked); assertFalse(partial.matches(spec))
        assertTrue(partial.limitationOrphaned) // موجودة وغير مربوطة = إنشاء ناقص (يُمنع بسببها الإنشاء/التوليد)
        assertEquals(0, partial.rxKbps); assertNull(partial.uptimeSeconds)
        d.upsertPackage(api, spec) // إعادة المحاولة تُكمل الرابط دون تكرار
        assertTrue(d.listPackages(api).single().matches(spec))
        assertEquals(1, api.tables["/user-manager/profile-limitation"]!!.size)
    }

    @Test
    fun `package match detects value drift`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        val onRouter = d.listPackages(api).single()
        assertTrue(onRouter.matches(spec))
        assertFalse(onRouter.matches(spec.copy(txKbps = 2048)))
        assertFalse(onRouter.matches(spec.copy(transferBytes = 0L)))
        assertFalse(onRouter.matches(spec.copy(validityUnlimited = true)))
        assertTrue(onRouter.matches(spec.copy(transferBytes = null, validitySeconds = null))) // null = لا تُلمس
    }

    @Test
    fun `v7 package rename migrates every user profile assignment`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        api.tables["/user-manager/user"] = mutableListOf(
            mutableMapOf(".id" to "*u1", "name" to "u1"),
            mutableMapOf(".id" to "*u2", "name" to "u2")
        )
        api.tables["/user-manager/user-profile"] = mutableListOf(
            mutableMapOf(".id" to "*a1", "user" to "u1", "profile" to "gold-1m", "state" to "used"),
            mutableMapOf(".id" to "*a2", "user" to "u1", "profile" to "gold-1m", "state" to "running"),
            mutableMapOf(".id" to "*a3", "user" to "u2", "profile" to "gold-1m", "state" to "waiting")
        )

        assertTrue(d.renamePackage(api, "gold-1m", "gold-2m"))

        val assignments = api.tables["/user-manager/user-profile"]!!
        assertEquals(3, assignments.size)
        assertTrue(assignments.all { it["profile"] == "gold-2m" })
        assertEquals(mapOf("u1" to "gold-2m", "u2" to "gold-2m"), d.userPackages(api))
    }

    @Test
    fun `rename restores the profile-limitation link under the new names`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        assertTrue(d.renamePackage(api, "gold-1m", "gold-2m"))
        val links = api.tables["/user-manager/profile-limitation"]!!
        assertTrue(links.any { it["profile"] == "gold-2m" && it["limitation"] == "mgtik-gold-2m" })
        assertFalse("لا تبقى روابط بالاسم القديم", links.any { it["profile"] == "gold-1m" })
        assertTrue(d.listPackages(api).single().limitationLinked)
    }

    @Test
    fun `package rename keeps a shared limitation and other profile link intact`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        api.tables["/user-manager/profile"]!!.add(mutableMapOf(".id" to "*silver", "name" to "silver-profile"))
        d.linkLimitation(api, "silver-profile", "mgtik-gold-1m")

        assertTrue(d.renamePackage(api, "gold-1m", "gold-2m"))

        val limitations = api.tables["/user-manager/limitation"]!!
        assertTrue(limitations.any { it["name"] == "mgtik-gold-1m" })
        assertFalse(limitations.any { it["name"] == "mgtik-gold-2m" })
        val links = api.tables["/user-manager/profile-limitation"]!!
        assertTrue(links.any { it["profile"] == "gold-2m" && it["limitation"] == "mgtik-gold-1m" })
        assertTrue(links.any { it["profile"] == "silver-profile" && it["limitation"] == "mgtik-gold-1m" })
        assertFalse(links.any { it["profile"] == "gold-1m" })
    }

    @Test
    fun `v6 package rename is rejected while users reference actual profile`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV6Dialect()
        d.upsertPackage(api, spec)
        api.tables["/tool/user-manager/user"] = mutableListOf(
            mutableMapOf(".id" to "*u1", "username" to "u1", "actual-profile" to "gold-1m")
        )

        val error = try {
            d.renamePackage(api, "gold-1m", "gold-2m")
            null
        } catch (e: RouterCommandRejected) {
            e
        }

        assertNotNull(error)
        assertNotNull(api.tables["/tool/user-manager/profile"]!!.firstOrNull { it["name"] == "gold-1m" })
        assertNull(api.tables["/tool/user-manager/profile"]!!.firstOrNull { it["name"] == "gold-2m" })
        assertEquals("gold-1m", api.tables["/tool/user-manager/user"]!!.single()["actual-profile"])
    }

    @Test
    fun `v6 re-activation of the already running package is skipped but explicit renew goes through`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV6Dialect()
        d.upsertPackage(api, spec)
        d.createUser(api, "u1", "pw", "", "gold-1m", disabled = false)
        assertEquals(1, api.commands.size)
        api.tables["/tool/user-manager/user"]!!.single()["actual-profile"] = "gold-1m"
        d.activatePackage(api, "u1", "gold-1m")               // إعادة محاولة: لا تفعيل ثانٍ
        assertEquals(1, api.commands.size)
        d.activatePackage(api, "u1", "gold-1m", renew = true) // تجديد صريح: فترة جديدة
        assertEquals(2, api.commands.size)
    }

    @Test
    fun `v6 renewal with another package adds an assignment and never removes the earlier ones`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV6Dialect()
        d.upsertPackage(api, spec)
        d.upsertPackage(api, spec.copy(name = "silver-1m"))
        d.createUser(api, "u1", "pw", "", "silver-1m", disabled = false)
        val before = api.tables["/tool/user-manager/user"]!!.toList()
        d.activatePackage(api, "u1", "gold-1m", renew = true)
        assertEquals(2, api.commands.size)
        assertEquals("gold-1m", api.commands.last().second["profile"])
        assertEquals("/tool/user-manager/user/create-and-activate-profile", api.commands.last().first)
        // المستخدم نفسه (لا مستخدم جديد) وبياناته كما كانت
        assertEquals(before, api.tables["/tool/user-manager/user"]!!.toList())
    }

    @Test
    fun `radius incoming accept is checked advisory-only and fixed by provisioning`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        val cfg = ps.mgtik.hotspot.domain.model.UserManConfig(radiusSecret = "s")
        api.tables["/user-manager"] = mutableListOf(mutableMapOf(".id" to "*0", "enabled" to "yes", "use-profiles" to "yes"))
        // قائمة غير مقروءة = لا فحص
        assertTrue(d.inspect(api, cfg, "7.14").checks.none { it.key == UmCheckKeys.INCOMING })
        assertTrue(d.provision(api, cfg).none { it.step == UmStep.INCOMING })

        api.tables["/radius/incoming"] = mutableListOf(mutableMapOf(".id" to "*1", "accept" to "no"))
        val check = d.inspect(api, cfg, "7.14").checks.single { it.key == UmCheckKeys.INCOMING }
        assertFalse(check.ok)
        assertEquals(setOf(UmStep.INCOMING), UserManPlanner.stepsFor(listOf(check)))
        assertTrue(UserManPlanner.blockingChecks(listOf(check)).isEmpty()) // لا يوقف التوليد على إعداد كان يعمل

        val step = d.provision(api, cfg).single { it.step == UmStep.INCOMING }
        assertEquals(UmAction.UPDATED, step.action)
        assertEquals("yes", api.tables["/radius/incoming"]!!.single()["accept"])
        assertEquals(UmAction.UNCHANGED, d.provision(api, cfg).single { it.step == UmStep.INCOMING }.action)
    }

    @Test
    fun `unlimited shared users on the router is flagged not read as one and never matches a numeric spec`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        api.tables["/user-manager/profile"]!!.single()["override-shared-users"] = "unlimited"
        val p = d.listPackages(api).single()
        assertTrue(p.sharedUnlimited); assertFalse(p.matches(spec))
        d.upsertPackage(api, spec) // التطبيق يعيد فرض العدد المحدد
        assertFalse(d.listPackages(api).single().sharedUnlimited)
    }

    @Test
    fun `manual package with only a foreign limitation is not orphaned`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        assertFalse(d.listPackages(api).single().limitationOrphaned)
        // باقة يدوية: قيد التطبيق غير موجود أصلاً، والمربوط قيد باسم آخر
        api.tables["/user-manager/limitation"]!!.single()["name"] = "manual-lim"
        api.tables["/user-manager/profile-limitation"]!!.single()["limitation"] = "manual-lim"
        val p = d.listPackages(api).single()
        assertFalse(p.limitationOrphaned)
        assertFalse(p.limitationLinked) // لا تطابق spec التطبيق، لكنها ليست ناقصة الإنشاء
        assertNotNull(p.uptimeSeconds)  // القيم تُقرأ من القيد المربوط فعلاً
    }

    @Test
    fun `edit updates the existing linked limitation instead of creating mgtik one`() = runBlocking {
        val api = FakeRouterApi(); val d = UserManV7Dialect()
        d.upsertPackage(api, spec)
        // باقة موجودة مربوطة بـ Limitation باسم مختلف عن المشتق
        api.tables["/user-manager/limitation"]!!.single()["name"] = "manual-lim"
        api.tables["/user-manager/profile-limitation"]!!.single()["limitation"] = "manual-lim"
        val edit = spec.copy(rxKbps = 2048, txKbps = 4096, writes = setOf(UmWrite.SPEED))
        d.upsertPackage(api, edit)
        val lims = api.tables["/user-manager/limitation"]!!
        assertEquals(1, lims.size)
        assertEquals("manual-lim", lims.single()["name"])
        assertEquals("2048k", lims.single()["rate-limit-rx"])
        assertEquals("4096k", lims.single()["rate-limit-tx"])
        assertEquals(1, api.tables["/user-manager/profile-limitation"]!!.size)
        assertTrue(d.verifyPackage(api, edit).ok)
    }

    // ───────── v6: createUser لا ينجح قبل ظهور الباقة فعلاً على الراوتر ─────────

    private val v6Profile = "/tool/user-manager/profile"
    private val v6User = "/tool/user-manager/user"

    private fun v6Api(startsAt: String): FakeRouterApi {
        UmV6AssignmentSource.invalidate()
        val api = FakeRouterApi()
        api.tables.getOrPut(v6Profile) { mutableListOf() }.add(mutableMapOf(".id" to "*p1", "name" to "gold", "starts-at" to startsAt))
        return api
    }

    /** يحاكي راوتراً ينفّذ create-and-activate-profile فيضبط actual-profile، إلا عند أرقام المحاولات في [lost]. */
    private fun applyActivation(api: FakeRouterApi, lost: Set<Int> = emptySet()) {
        var call = 0
        api.onCommand = { _, attrs ->
            call++
            if (call !in lost) api.tables[v6User]!!.first { it[".id"] == attrs["numbers"] }["actual-profile"] = attrs["profile"].toString()
        }
    }

    @Test
    fun `v6 createUser succeeds when the activation is visible`() = runBlocking {
        val api = v6Api("now"); applyActivation(api)
        UserManV6Dialect().createUser(api, "u1", "pw", "c", "gold", false)
        assertEquals(1, api.commands.size)
        assertEquals("gold", api.tables[v6User]!!.single()["actual-profile"])
    }

    @Test
    fun `v6 createUser reissues once when the router answered done without assigning`() = runBlocking {
        val api = v6Api("now"); applyActivation(api, lost = setOf(1))
        UserManV6Dialect().createUser(api, "u1", "pw", "c", "gold", false)
        assertEquals(2, api.commands.size)
        assertEquals("gold", api.tables[v6User]!!.single()["actual-profile"])
    }

    @Test
    fun `v6 createUser fails retryable when the package never appears`() = runBlocking {
        val api = v6Api("now"); applyActivation(api, lost = setOf(1, 2))
        val e = runCatching { UserManV6Dialect().createUser(api, "u1", "pw", "c", "gold", false) }.exceptionOrNull()
        assertTrue(e is RouterApiException)
        assertEquals("ERR_USER_ROUTER_ACTIVATE_UNVERIFIED", (e as RouterApiException).error.code)
        assertTrue(e.error.retryable)
        assertEquals(2, api.commands.size) // لا تكرار بلا حدّ
    }

    @Test
    fun `v6 first-auth package with no readable assignment source is accepted as unverifiable`() = runBlocking {
        val api = v6Api("logon") // actual-profile تبقى فارغة مشروعاً قبل أول دخول
        UserManV6Dialect().createUser(api, "u1", "pw", "c", "gold", false)
        assertEquals(1, api.commands.size)
    }

    @Test
    fun `v6 findUser exposes the remaining row fields but list reads do not`() = runBlocking {
        val api = FakeRouterApi()
        api.tables.getOrPut("/tool/user-manager/user") { mutableListOf() }.add(
            mutableMapOf(".id" to "*1", "username" to "204586", "password" to "pw", "actual-profile" to "gold",
                "caller-id" to "AA:BB", "active-sessions" to "1", "last-seen" to "dec/01/2026 10:00:00", "empty" to "")
        )
        val d = UserManV6Dialect()
        val u = d.findUser(api, "204586")!!
        assertEquals("AA:BB", u.extras["caller-id"]); assertEquals("1", u.extras["active-sessions"])
        assertTrue("last-seen" in u.extras); assertFalse("empty" in u.extras); assertFalse("password" in u.extras)
        assertTrue(d.listUsers(api).single().extras.isEmpty())
    }
}
