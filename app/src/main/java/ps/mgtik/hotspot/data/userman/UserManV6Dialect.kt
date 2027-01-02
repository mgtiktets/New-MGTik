package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.domain.model.UserManConfig

/**
 * RouterOS v6: القائمة /tool/user-manager بنموذج العملاء (customer). كل المستخدمين والباقات تتبع عميلاً واحداً [customer]
 * (الافتراضي admin كما يُنشئه الراوتر). يعمل عبر API الثنائي فقط (لا REST على v6).
 */
internal class UserManV6Dialect(private val customer: String = "admin") : BaseDialect() {
    override val generation = UmGeneration.V6

    // v6 لا يملك reset-counters-interval على Limitation (التصفير الدوري هناك بسكربت مجدول خارجي على /tool user-manager user reset-counters)
    override val supportsResetInterval = false

    // RouterOS v6.49 reports the historical `treshold` spelling on profile/limitation (confirmed on a live v6 router).
    override val burstThresholdPrefix = "rate-limit-burst-treshold"

    private val base = "/tool/user-manager"
    private val user = "$base/user"
    private val profile = "$base/profile"
    private val limitation = "$base/profile/limitation"
    private val profileLimitation = "$base/profile/profile-limitation"

    // v6: starts-at = logon (أول مصادقة) | now (لحظة الإسناد)؛ الملكية للعميل (owner) عند الإنشاء
    override val startAttr = "starts-at"
    override fun startValue(mode: UmStartMode) = if (mode == UmStartMode.ON_ASSIGN) "now" else "logon"
    override fun startModeOf(row: JsonObject): UmStartMode? = when (row.string("starts-at")?.trim()?.lowercase()) {
        "logon" -> UmStartMode.FIRST_AUTH
        "now" -> UmStartMode.ON_ASSIGN
        else -> null
    }
    override val createExtras: Map<String, Any?> get() = mapOf("owner" to customer)

    private fun toUser(row: JsonObject, withExtras: Boolean = false): UmUser {
        val name = row.string("username").orEmpty()
        val pkg = row.string("actual-profile")?.takeIf { it.isNotBlank() }
        // كل ما يعرضه الراوتر في صف المستخدم ولم يُنمذَج صراحةً يُمرَّر كما هو (لا افتراض لأسماء حقول v6.49 غير الموثّقة)
        val extras = if (!withExtras) emptyMap() else row.keys.filter { it !in MODELED_USER_KEYS }
            .mapNotNull { k -> row.string(k)?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
        return UmUser(row.string(".id").orEmpty(), name, row.isTrue("disabled"), pkg, row.string("comment"), row.string("password"), extras)
    }

    /**
     * كل تعيينات الباقات للمستخدم (لا الجارية وحدها) من مصدر يُكتشف على الراوتر نفسه ([UmV6AssignmentSource]). لا مصدر موثوق ⇒ فارغة (السلوك السابق).
     * الحالة الخام تُحوَّل بجدول المحرك؛ القيمة غير المعروفة UNKNOWN لا تخمين. «running» تُقابل ACTIVE في هذا النموذج القديم كما في v7
     * (التمييز الدقيق RUNNING≠ACTIVE في domain.umengine).
     */
    override suspend fun profileAssignments(api: RouterApi, username: String): List<ps.mgtik.hotspot.domain.model.UserProfileAssignment> {
        val rows = UmV6AssignmentSource.read(api, base, user, username).orEmpty()
        if (rows.isEmpty()) return emptyList()
        val ends = rows.map { UmUnits.parseRouterDateTime(it.string("end-time")) }
        val routerNow = if (ends.any { it != null }) routerClockSeconds(api) else null
        val appNow = System.currentTimeMillis() / 1000
        return rows.mapIndexed { i, r ->
            val state = when (ps.mgtik.hotspot.domain.umengine.ProfileStateMapping.DEFAULT.resolve(r.string("state"))) {
                ps.mgtik.hotspot.domain.umengine.ProfileState.ACTIVE, ps.mgtik.hotspot.domain.umengine.ProfileState.RUNNING -> ps.mgtik.hotspot.domain.model.UserProfileState.ACTIVE
                ps.mgtik.hotspot.domain.umengine.ProfileState.WAITING -> ps.mgtik.hotspot.domain.model.UserProfileState.WAITING
                ps.mgtik.hotspot.domain.umengine.ProfileState.USED -> ps.mgtik.hotspot.domain.model.UserProfileState.USED
                ps.mgtik.hotspot.domain.umengine.ProfileState.UNKNOWN -> ps.mgtik.hotspot.domain.model.UserProfileState.UNKNOWN
            }
            val end = ends[i]
            ps.mgtik.hotspot.domain.model.UserProfileAssignment(
                r.string("profile").orEmpty(), state, if (end != null && routerNow != null) appNow + (end - routerNow) else null
            )
        }
    }

    override suspend fun assignmentStates(api: RouterApi, username: String): List<ps.mgtik.hotspot.domain.umengine.ProfileState>? =
        UmV6AssignmentSource.read(api, base, user, username)
            ?.map { ps.mgtik.hotspot.domain.umengine.ProfileStateMapping.DEFAULT.resolve(it.string("state")) }

    override suspend fun allAssignmentRows(api: RouterApi): ps.mgtik.hotspot.domain.umengine.UmAssignmentBulk? =
        allAssignmentRows(api, listUserNames(api).map { it.first })

    override suspend fun allAssignmentRows(api: RouterApi, usernames: List<String>): ps.mgtik.hotspot.domain.umengine.UmAssignmentBulk? {
        val bulk = UmV6AssignmentSource.readAll(api, base, user, usernames.filter { it.isNotBlank() }.take(3)) ?: return null
        return ps.mgtik.hotspot.domain.umengine.UmAssignmentBulk(
            bulk.byUser.mapValues { (_, rows) -> rows.map { ps.mgtik.hotspot.domain.umengine.RawAssignmentRow(it.string(".id"), it.string("profile"), it.string("state")) } },
            bulk.complete, bulk.sourcePath, bulk.userField
        )
    }

    override suspend fun readInventory(api: RouterApi): UmUserInventory {
        val users = listUsers(api)
        return UmUserInventory(users, allAssignmentRows(api, users.map { it.name }))
    }

    override suspend fun createUsersBulk(
        api: RouterApi, requests: List<UmUserCreateRequest>, existing: UmUserInventory
    ): Map<String, String> {
        val errors = linkedMapOf<String, String>()
        val failedToCreate = HashSet<String>()
        for (request in requests) {
            if (existing.users.any { it.name.equals(request.name, true) }) continue
            val attrs = linkedMapOf(
                "customer" to customer,
                "username" to request.name,
                "password" to request.password,
                "disabled" to if (request.disabled) "yes" else "no"
            )
            if (request.comment.isNotBlank()) attrs["comment"] = request.comment
            try { api.add(user, attrs) }
            catch (e: RouterCommandRejected) {
                errors[request.name] = e.routerMessage.take(160)
                failedToCreate += request.name.lowercase()
            }
        }

        // قراءة واحدة لهويات المستخدمين بعد الإضافات، بدلاً من findUser/idOf لكل مستخدم.
        val idByName = api.print(user, props = listOf(".id", "username", "actual-profile"))
            .mapNotNull { row ->
                val name = row.string("username")?.lowercase() ?: return@mapNotNull null
                val id = row.string(".id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                name to id
            }.toMap()

        for (request in requests) {
            if (request.name.lowercase() in failedToCreate) continue
            val existingUser = existing.users.firstOrNull { it.name.equals(request.name, true) }
            val alreadyAssigned = existingUser?.packageName.equals(request.profileName, true) ||
                existing.assignments?.byUser?.get(request.name.lowercase()).orEmpty()
                    .any { it.profile.equals(request.profileName, true) }
            if (alreadyAssigned) continue
            if (existingUser != null && (existing.assignments == null || !existing.assignments.complete) &&
                existingUser.packageName.isNullOrBlank()
            ) {
                errors[request.name] = "Profile-assignment inventory unavailable; refusing a duplicate assignment"
                continue
            }
            val id = idByName[request.name.lowercase()]
            if (id == null) {
                errors.putIfAbsent(request.name, "RouterOS did not return the user identifier")
                continue
            }
            try {
                api.command(
                    "$user/create-and-activate-profile",
                    mapOf("customer" to customer, "profile" to request.profileName, "numbers" to id)
                )
            } catch (e: RouterCommandRejected) {
                errors[request.name] = e.routerMessage.take(160)
            }
        }
        return errors
    }

    override suspend fun deleteUsersBulk(
        api: RouterApi, users: List<UmUser>, assignments: ps.mgtik.hotspot.domain.umengine.UmAssignmentBulk?
    ): Set<String> {
        val links = assignments ?: throw IllegalStateException("v6 profile-assignment inventory unavailable; refusing deletion")
        if (!links.complete) throw IllegalStateException("v6 profile-assignment inventory incomplete; refusing deletion")
        val path = links.sourcePath ?: throw IllegalStateException("v6 profile-assignment path unavailable; refusing deletion")
        val deleted = linkedSetOf<String>()
        for (account in users) {
            for (row in links.byUser[account.name.lowercase()].orEmpty()) {
                val id = row.sourceId?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Profile-assignment row has no RouterOS id for " + account.name)
                if (!api.remove(path, id)) throw IllegalStateException("Could not remove profile assignment for " + account.name)
            }
            val id = account.id.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("User row has no RouterOS id for " + account.name)
            if (!api.remove(user, id)) throw IllegalStateException("Could not remove User Manager account " + account.name)
            deleted += account.name.lowercase()
        }
        return deleted
    }

    override suspend fun listUsers(api: RouterApi): List<UmUser> = api.print(user).map { toUser(it) }

    /**
     * actual-profile الحاضرة دليل إيجابي على باقة جارية. غيابها لا يعني «منتهٍ»: هي تغيب أيضاً قبل أول دخول وبعد انتهاء الباقة وعند وجود باقة منتظِرة.
     * فلمن غابت باقته نقرأ حالات تعييناته (إن وُجد مصدرها على الراوتر) ونشتق الفترة منها؛ الأدلة غير الكافية ⇒ الاستنتاج الاحتياطي السابق.
     */
    override suspend fun readUsersAndPeriods(api: RouterApi): Pair<List<UmUser>, Map<String, UmPeriodInfo>> {
        val (users, fallback) = super.readUsersAndPeriods(api)
        if (users.none { it.packageName == null && it.name.isNotBlank() }) return users to fallback
        val bulk = try { allAssignmentRows(api) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            ?: return users to fallback
        val now = System.currentTimeMillis()
        val periods = fallback.toMutableMap()
        for (u in users) {
            if (u.packageName != null || u.name.isBlank()) continue
            val key = u.name.lowercase()
            val rows = bulk.byUser[key].orEmpty()
            val assignments = ps.mgtik.hotspot.domain.umengine.AssignmentFactory.build(u.name, rows, now)
            UmUserStatus.periodOf(assignments, bulk.complete)?.let { periods[key] = it }
        }
        return users to periods
    }

    override suspend fun listUserNames(api: RouterApi): List<Pair<String, String>> =
        api.print(user, props = listOf("username", "comment")).map { it.string("username").orEmpty() to it.string("comment").orEmpty() }

    override suspend fun findUser(api: RouterApi, name: String): UmUser? =
        api.print(user, query = mapOf("username" to name)).firstOrNull()?.let { toUser(it, withExtras = true) }

    override suspend fun userRowStats(api: RouterApi, name: String): UmUserRowStats? =
        api.print(
            user, query = mapOf("username" to name),
            props = listOf(".id", "username", "uptime-used", "download-used", "upload-used", "last-seen", "active-sessions")
        ).firstOrNull()?.let { row ->
            val seen = row.string("last-seen")?.takeIf { it.isNotBlank() && !it.equals("never", true) }
            UmUserRowStats(
                uptimeSeconds = UmUnits.parseDurationSeconds(row.string("uptime-used")),
                downloadBytes = UmUnits.parseBytes(row.string("download-used")),
                uploadBytes = UmUnits.parseBytes(row.string("upload-used")),
                lastSeenRaw = seen,
                activeSessions = row.string("active-sessions")?.trim()?.toIntOrNull(),
                routerClockSeconds = if (seen != null) routerClockSeconds(api) else null
            )
        }

    // v6: قوائم /tool/user-manager الموثَّقة (customer, history, payment, router, user, database, log, profile, session)؛ قائمة user فيها
    // actual-profile (الجارية) فقط، و«user-profile» (حالات waiting/running/used) من v7 وليست موثَّقة في v6. لذا لا نطلب مساراً مخمَّناً
    // (كان طلباً فاشلاً في كل لقطة)؛ profileAssignments تبقى الافتراضية (فارغة) فتُعرض الباقة الجارية وحدها دون اختلاق حالات.

    /**
     * v6 exposes only actual-profile on the user row, with no independently writable user-profile table.
     * Refuse an unsafe rename while users currently reference this package. The base flow restores the
     * Profile name when this guard rejects the operation.
     */
    override suspend fun migratePackageAssignments(api: RouterApi, oldName: String, newName: String) {
        val assigned = api.print(umUserPath, props = listOf("username", "actual-profile"))
            .filter { it.string("actual-profile").equals(oldName, ignoreCase = true) }
        if (assigned.isNotEmpty()) {
            throw RouterCommandRejected(
                "cannot safely rename v6 package '$oldName' while " + assigned.size + " user(s) have it as actual-profile"
            )
        }
    }

    override suspend fun createUser(api: RouterApi, name: String, password: String, comment: String, packageName: String?, disabled: Boolean) {
        val attrs = buildMap<String, Any?> {
            put("customer", customer); put("username", name); put("password", password)
            if (disabled) put("disabled", "yes")
            if (comment.isNotBlank()) put("comment", comment.trim())
        }
        api.add(user, attrs)
        if (packageName != null) {
            try {
                activatePackage(api, name, packageName)
                ensureAssigned(api, name, packageName)
            } catch (e: RouterCommandRejected) {
                // رفض نهائي لإسناد الباقة (غير موجودة/مرفوضة): لا نترك حساباً بلا Profile على User Manager.
                // الأعطال العابرة لا تصل هنا (ليست RouterCommandRejected) فيبقى الإكمال الآمن عند إعادة المحاولة
                try { deleteUser(api, name) } catch (_: Exception) { }
                throw e
            }
        }
    }

    /**
     * v6: create-and-activate-profile يعيد !done حتى حين لا يُسند شيئاً، فلا يكفي نجاح الأمر دليلاً على الإسناد (كان سبب مستخدمين
     * بلا باقة بعد توليد «ناجح»). نقرأ الأثر فعلاً: actual-profile، أو صفوف الإسناد لباقة تبدأ عند أول دخول (actual-profile فارغة مشروعاً).
     * لا أثر بعد مهلة قصيرة ⇒ الأمر لم يُنفَّذ فيُعاد مرة واحدة (الحساب جديد فلا إسناد سابق يتكرر)، ثم خطأ قابل لإعادة المحاولة.
     * مصدر إسناد غير مكتشف لباقة «عند أول دخول» = غير قابل للتحقق فيُقبل كما كان.
     */
    private suspend fun ensureAssigned(api: RouterApi, name: String, packageName: String) {
        val onAssign = api.print(profile, query = mapOf("name" to packageName)).firstOrNull()
            ?.let { startModeOf(it) } == UmStartMode.ON_ASSIGN
        if (confirmAssigned(api, name, packageName, onAssign) != false) return
        activatePackage(api, name, packageName, renew = true)
        if (confirmAssigned(api, name, packageName, onAssign) != false) return
        throw RouterApiException(ApiError(ERR_ACTIVATE_UNVERIFIED, "Package '$packageName' not visible for '$name' after activation", retryable = true))
    }

    /** true = الباقة ظاهرة، false = غائبة بعد المحاولات، null = غير قابلة للتحقق (لا مصدر إسناد لباقة تبدأ عند أول دخول). */
    private suspend fun confirmAssigned(api: RouterApi, name: String, packageName: String, onAssign: Boolean): Boolean? {
        repeat(CONFIRM_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(CONFIRM_DELAY_MS)
            val actual = api.print(user, query = mapOf("username" to name), props = listOf("actual-profile")).firstOrNull()?.string("actual-profile")
            if (actual == packageName) return true
            if (!onAssign) {
                val rows = UmV6AssignmentSource.read(api, base, user, name) ?: return null
                if (rows.any { it.string("profile") == packageName }) return true
            }
        }
        return false
    }

    private companion object {
        /** حقول الصف المنمذَجة في [UmUser] أو المعروضة في مكان آخر؛ ما عداها يُمرَّر في extras. */
        val MODELED_USER_KEYS = setOf(".id", "username", "password", "disabled", "comment", "actual-profile")
        const val CONFIRM_ATTEMPTS = 3
        const val CONFIRM_DELAY_MS = 300L
        const val ERR_ACTIVATE_UNVERIFIED = "ERR_USER_ROUTER_ACTIVATE_UNVERIFIED"
    }

    override suspend fun updateUserDetails(api: RouterApi, name: String, password: String?, comment: String?): Boolean {
        val id = api.idOf(user, "username", name) ?: return false
        val attrs = linkedMapOf<String, Any?>()
        if (password != null) attrs["password"] = password
        if (comment != null) attrs["comment"] = comment.trim()
        if (attrs.isEmpty()) return true
        api.set(user, id, attrs)
        return true
    }

    override suspend fun setDisabled(api: RouterApi, name: String, disabled: Boolean) {
        val id = requireId(api.idOf(user, "username", name), "user: $name")
        api.set(user, id, mapOf("disabled" to if (disabled) "yes" else "no"))
    }

    override suspend fun deleteUser(api: RouterApi, name: String): Boolean {
        val id = api.idOf(user, "username", name) ?: return false
        return api.remove(user, id)
    }

    override suspend fun usage(api: RouterApi, name: String): UmUsage = sumSessions(api, "$base/session", name)

    /** v6 لا يعرف بدء الفترة: استهلاك الفترة = الإجمالي، فقراءة واحدة تكفي (كانت قراءتين متطابقتين لكل لقطة مستخدم). */
    override suspend fun periodAndTotalUsage(api: RouterApi, name: String, rows: List<UmSession>?): Pair<UmUsage, UmUsage> {
        val u = rows?.let { sumRows(it, null) } ?: usage(api, name)
        return u to u
    }

    // v6: create-and-activate-profile أمر لا قائمة تفعيلات قابلة للقراءة بثبات؛ كشف التكرار الوحيد المتاح هو actual-profile
    // (الباقة الجارية الآن). تفعيل منتظر/منتهٍ لا يُكشف هنا، فمنع التكرار فيهما يبقى على المستدعي (createUserClassified، والاشتراكات).
    override suspend fun activatePackage(api: RouterApi, userName: String, packageName: String, renew: Boolean) {
        val row = api.print(user, query = mapOf("username" to userName)).firstOrNull()
        val id = requireId(row?.string(".id"), "user: $userName")
        // إعادة محاولة بعد نجاح ضاع إقراره: الباقة جارية فعلاً (actual-profile) فلا نُنشئ تفعيلاً ثانياً. التجديد الصريح يمرّ دائماً.
        if (!renew && row?.string("actual-profile") == packageName) return
        api.command("$user/create-and-activate-profile", mapOf("customer" to customer, "profile" to packageName, "numbers" to id))
    }

    // ───────────── الحالة والتهيئة والصيانة ─────────────

    override val umUserPath = user
    override val umProfilePath = profile
    override val umLimitationPath = limitation
    override val umProfileLimitationPath = profileLimitation
    override val umNasPath = "$base/router"
    override val umDatabasePath = "$base/database"
    override val umSessionPath = "$base/session"
    // UM Log في v6: القائمة /tool/user-manager/log (user وtime وmessage وحقول المصادقة/المحاسبة حيثما وُجدت)
    override val logPath = "$base/log"
    override val logSystemTopics = false
    // أسماء v6 مطابقة لمثال session print في وثيقة MikroTik (from-time/till-time/user-ip)؛ لم تُجرَّب على راوتر حقيقي
    // موثَّق في v6 (session print): user-ip وhost-ip وfrom-time وtill-time وstatus وuptime وdownload وupload؛ started/ended/user-address أسماء v7 احتياطاً فقط
    override val sessionAddressKeys = listOf("user-ip", "user-address")
    override val sessionStartKeys = listOf("from-time", "started")
    override val sessionEndKeys = listOf("till-time", "ended")
    // مثبت على 6.49.23: till-time في جلسة حيّة = آخر تحديث Interim (لا نهاية)؛ ينتهي معناه «نهاية» فقط حين تنتهي الجلسة
    override val sessionLastUpdateKeys = listOf("till-time")

    override suspend fun inspectEngine(api: RouterApi, cfg: UserManConfig): Engine {
        val customers = lenient { api.print("$base/customer") }
        val installed = customers != null
        val checks = mutableListOf(UmCheck(UmCheckKeys.PACKAGE, installed, if (installed) "user-manager menu present" else "user-manager package missing or not accessible"))
        checks += UmCheck(UmCheckKeys.CUSTOMER, customers?.any { it.string("login") == customer || it.string("name") == customer } == true, "customer '$customer' exists")

        val nas = lenient { api.print(umNasPath) }.orEmpty()
            .firstOrNull { addressMatches(it.string("ip-address"), cfg.radiusAddress) && !it.isTrue("disabled") }
        checks += UmCheck(UmCheckKeys.UM_ROUTER, nas != null, "user-manager router entry for ${cfg.radiusAddress}")
        return Engine(installed, null, null, null, null, nas?.string("shared-secret"), checks)
    }

    override suspend fun ensureNas(api: RouterApi, cfg: UserManConfig): Pair<UmAction, String> {
        val rows = api.print(umNasPath)
        val entry = rows.firstOrNull { addressMatches(it.string("ip-address"), cfg.radiusAddress) }
        if (entry == null) {
            val common = mapOf<String, Any?>("ip-address" to cfg.radiusAddress, "shared-secret" to cfg.radiusSecret)
            try {
                api.add(umNasPath, common + ("customer" to customer))
            } catch (e: RouterCommandRejected) {
                // v5 وبعض بناءات v6 تسمّي الخاصية subscriber بدل customer: نعيد المحاولة بالاسم الآخر فقط عند «خاصية مجهولة»
                if (!looksLikeUnknownParameter(e.routerMessage)) throw e
                api.add(umNasPath, common + ("subscriber" to customer))
            }
            return UmAction.CREATED to cfg.radiusAddress
        }
        val attrs = buildMap<String, Any?> {
            if (entry.string("shared-secret") != cfg.radiusSecret) put("shared-secret", cfg.radiusSecret)
            if (entry.isTrue("disabled")) put("disabled", "no")
        }
        if (attrs.isEmpty()) return UmAction.UNCHANGED to cfg.radiusAddress
        api.set(umNasPath, requireId(entry.string(".id"), "user-manager router"), attrs)
        return UmAction.UPDATED to cfg.radiusAddress
    }

    private fun looksLikeUnknownParameter(message: String): Boolean =
        message.contains("unknown", ignoreCase = true) || message.contains("expected end of command", ignoreCase = true)
}
