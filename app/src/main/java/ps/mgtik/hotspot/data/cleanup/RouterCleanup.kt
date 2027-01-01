package ps.mgtik.hotspot.data.cleanup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.long
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.hotspot.ArchiveFailedException
import ps.mgtik.hotspot.data.hotspot.ArchiveReason
import ps.mgtik.hotspot.data.hotspot.HotspotArchiver
import ps.mgtik.hotspot.data.hotspot.HotspotSource
import ps.mgtik.hotspot.data.hotspot.archiveKey
import ps.mgtik.hotspot.data.hotspot.readHotspotProfiles
import ps.mgtik.hotspot.data.hotspot.HotspotUser
import ps.mgtik.hotspot.data.hotspot.HotspotUserStats
import ps.mgtik.hotspot.data.userman.UmUnits
import ps.mgtik.hotspot.domain.cleanup.*
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules
import ps.mgtik.hotspot.domain.usecase.UserStatus
import javax.inject.Inject
import javax.inject.Singleton

/** يحوّل قراءات الراوتر نفسه (Hotspot users / log) إلى عناصر تنظيف. نقي (لا شبكة) ليُختبر. القيمة غير المقروءة تبقى غائبة ولا تُستبدل بصفر. */
object RouterCleanupDatasets {

    fun hotspotUsers(users: List<HotspotUser>, activeNames: Set<String>?, protection: CleanupProtection, readAtMillis: Long): CleanupDataset {
        var skipped = 0
        val items = users.mapNotNull { u ->
            if (u.id.isBlank() || u.name.isBlank()) { skipped++; return@mapNotNull null }
            val key = u.name.lowercase()
            val uptime = LiveSessionRules.parseUptimeSeconds(u.uptime)
            val bytes = u.bytesIn + u.bytesOut
            val state = when {
                u.disabled -> "DISABLED"
                HotspotUserStats.status(u) == UserStatus.EXPIRED -> "EXPIRED"
                bytes == 0L && (uptime ?: 0L) == 0L -> "UNUSED"
                else -> "USED"
            }
            val values = buildMap<CleanupField, CleanupValue> {
                put(CleanupField.HS_USER_NAME, CleanupValue.Text(u.name))
                u.profile.takeIf { it.isNotBlank() }?.let { put(CleanupField.HS_USER_PROFILE, CleanupValue.Text(it)) }
                put(CleanupField.HS_USER_COMMENT, CleanupValue.Text(u.comment))
                put(CleanupField.HS_USER_STATE, CleanupValue.State(state))
                put(CleanupField.HS_USER_DISABLED, CleanupValue.State(if (u.disabled) "YES" else "NO"))
                put(CleanupField.HS_USER_TOTAL_BYTES, CleanupValue.Num(bytes))
                uptime?.let { put(CleanupField.HS_USER_UPTIME, CleanupValue.Num(it)) }
            }
            val reason = when {
                activeNames != null && key in activeNames -> ProtectReason.LIVE_SESSION
                key in protection.usernames -> ProtectReason.PROTECTED_USERNAME
                u.profile.lowercase() in protection.profiles -> ProtectReason.PROTECTED_PROFILE
                else -> null
            }
            CleanupItem(CleanupTarget.HOTSPOT_USERS, key, u.id, u.name, values, reason)
        }
        return CleanupDataset(CleanupTarget.HOTSPOT_USERS, items, skipped, null, readAtMillis)
    }

    fun logs(rows: List<RouterLogRow>, routerNowSeconds: Long?, readAtMillis: Long): CleanupDataset {
        var skipped = 0
        val items = rows.mapNotNull { r ->
            if (r.id.isBlank()) { skipped++; return@mapNotNull null }
            val t = RouterLogTime.resolve(r.timeRaw, routerNowSeconds)
            val level = RouterLogTime.levelOf(r.topics)
            val values = buildMap<CleanupField, CleanupValue> {
                put(CleanupField.LOG_MESSAGE, CleanupValue.Text(r.message))
                r.topics.takeIf { it.isNotBlank() }?.let { put(CleanupField.LOG_TOPICS, CleanupValue.Text(it)) }
                level?.let { put(CleanupField.LOG_LEVEL, CleanupValue.State(it)) }
                t?.let { put(CleanupField.LOG_TIME, CleanupValue.Num(it)) }
                if (t != null && routerNowSeconds != null) put(CleanupField.LOG_AGE, CleanupValue.Num((routerNowSeconds - t).coerceAtLeast(0L)))
            }
            CleanupItem(CleanupTarget.ROUTER_LOGS, r.id, r.id, r.message.take(80), values)
        }
        return CleanupDataset(CleanupTarget.ROUTER_LOGS, items, skipped, routerNowSeconds, readAtMillis)
    }
}

/** نتيجة مسح مخزن السجل. [after] = null إن تعذّرت القراءة الثانية؛ [restored] = false تعني أن memory-lines بقيت 1 ويجب إعادتها يدوياً إلى [originalLines]. */
data class LogsClearResult(val before: Int, val after: Int?, val originalLines: Long, val restored: Boolean, val error: String? = null) {
    val removed: Int get() = if (after == null) 0 else (before - after).coerceAtLeast(0)
    /** الأمر قُبل لكن عدد السطور لم ينقص: لا يُعرض كنجاح. */
    val unchanged: Boolean get() = after != null && before > 5 && after >= before
}

/** قراءة بيانات تنظيف الراوتر: مستخدمو Hotspot (مع الجلسات الحية) والسجل (مع ساعة الراوتر). */
@Singleton
class RouterCleanupReader @Inject constructor(
    private val hotspot: HotspotSource,
    private val conn: RouterConnectionManager,
    private val routerState: IRouterStateManager,
    private val history: CleanupHistory
) {
    suspend fun load(target: CleanupTarget, protection: CleanupProtection): AppResult<CleanupDataset> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: return AppResult.Error(ApiError.routerNotConfigured())
        val now = System.currentTimeMillis()
        return when (target) {
            CleanupTarget.HOTSPOT_USERS -> {
                when (val users = hotspot.listUsers(config)) {
                    is AppResult.Error -> AppResult.Error(users.error)
                    is AppResult.Loading -> AppResult.Loading
                    is AppResult.Success -> {
                        // الجلسات الحية: إن تعذّرت قراءتها لا نفشل المعاينة (الحذف نفسه يعيد فحص المتصلين قبل كل دفعة)
                        val active = (hotspot.listSessions(config) as? AppResult.Success)?.data?.map { it.user.lowercase() }?.toSet()
                        history.seenActive(config.archiveKey(), users.data.map { it.name }.filter { active?.contains(it.lowercase()) == true })
                        AppResult.Success(RouterCleanupDatasets.hotspotUsers(users.data, active, protection, now))
                    }
                }
            }
            CleanupTarget.ROUTER_LOGS -> conn.execute(config, kind = RouterOpKind.BULK) { api ->
                val routerNow = readRouterNow(api)
                val rows = api.print("/log", props = listOf(".id", "time", "topics", "message")).map {
                    RouterLogRow(it.string(".id").orEmpty(), it.string("time").orEmpty(), it.string("topics").orEmpty(), it.string("message").orEmpty())
                }
                RouterCleanupDatasets.logs(rows, routerNow, now)
            }
            else -> AppResult.Error(ApiError(CleanupService.ERR_INVALID_TARGET, "not a router target: $target"))
        }
    }
}

/** ساعة الراوتر على محور وحدة التنظيف؛ null إن تعذّرت قراءتها. */
internal suspend fun readRouterNow(api: RouterApi): Long? = try {
    val c = api.print("/system/clock").firstOrNull()
    UmUnits.parseRouterDateTime("${c?.string("date").orEmpty()} ${c?.string("time").orEmpty()}")
} catch (e: CancellationException) { throw e } catch (e: Exception) { null }

/** الحذف على الراوتر نفسه: مستخدمو Hotspot عنصراً عنصراً بتحقق، ومسح مخزن السجل بتحقق. اتصال الراوتر الحالي دون أي بديل. */
@Singleton
class RouterCleanupBackend @Inject constructor(
    private val conn: RouterConnectionManager,
    private val routerState: IRouterStateManager,
    private val archiver: HotspotArchiver,
    private val logArchive: RouterLogArchive,
    private val logEvents: RouterLogEventStore
) : CleanupBackend {

    override suspend fun deleteBatch(target: CleanupTarget, items: List<CleanupItem>): BatchResult {
        val out = LinkedHashMap<String, ItemOutcome>()
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
        if (config == null) {
            items.forEach { out[it.key] = ItemOutcome(OutcomeKind.NOT_ATTEMPTED, "router not configured") }
            return BatchResult(out, connectionLost = true)
        }
        if (target != CleanupTarget.HOTSPOT_USERS) {
            items.forEach { out[it.key] = ItemOutcome(OutcomeKind.FAILED, "per-item deletion is not supported for $target") }
            return BatchResult(out)
        }
        val res = conn.execute(config, kind = RouterOpKind.STANDARD) { api -> HsCleanupOps.deleteUsers(api, items, out, archiver, config.archiveKey()) }
        val lost = when (res) {
            is AppResult.Success -> res.data
            is AppResult.Error -> { items.forEach { if (it.key !in out) out[it.key] = ItemOutcome(OutcomeKind.NOT_ATTEMPTED, res.error.message) }; true }
            is AppResult.Loading -> true
        }
        return BatchResult(out, connectionLost = lost)
    }

    /** RouterOS: قاعدة logging لكل من critical وerror إلى action=disk إن لم تكن موجودة، ثم تحقق. يعيد عدد المضاف. */
    suspend fun ensureDiskLogging(): AppResult<Int> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: return AppResult.Error(ApiError.routerNotConfigured())
        return conn.execute(config, kind = RouterOpKind.STANDARD) { api ->
            val path = "/system/logging"
            suspend fun onDisk() = api.print(path, props = listOf("topics", "action", "disabled"))
                .filter { it.string("action") == "disk" && it.string("disabled") != "true" }
                .mapNotNull { it.string("topics") }.toSet()
            val missing = listOf("critical", "error") - onDisk()
            missing.forEach { api.add(path, mapOf("topics" to it, "action" to "disk")) }
            if (!onDisk().containsAll(listOf("critical", "error"))) throw RouterCommandRejected("disk logging rules were not applied")
            missing.size
        }
    }

    suspend fun clearLogBuffer(): AppResult<LogsClearResult> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: return AppResult.Error(ApiError.routerNotConfigured())
        return conn.execute(config, kind = RouterOpKind.BULK) { api ->
            LogClearOps.clear(api) { rows ->
                logEvents.archive(config.archiveKey(), rows, readRouterNow(api))
                logArchive.save(rows)
            }
        }
    }
}

internal object HsCleanupOps {
    const val USER_PATH = "/ip/hotspot/user"
    const val ACTIVE_PATH = "/ip/hotspot/active"

    private suspend fun find(api: RouterApi, name: String, props: List<String> = listOf(".id", "name", "profile")): JsonObject? =
        api.print(USER_PATH, query = mapOf("name" to name), props = props)
            .firstOrNull { it.string("name").equals(name, ignoreCase = true) }

    /** كل عنصر يُعاد فحصه على الراوتر قبل حذفه (موجود بالمعرّف نفسه، الباقة نفسها، غير متصل) ويُتحقق من غيابه بعده. يرجع true عند انقطاع الاتصال. */
    suspend fun deleteUsers(
        api: RouterApi, items: List<CleanupItem>, out: MutableMap<String, ItemOutcome>, archiver: HotspotArchiver, routerKey: String
    ): Boolean {
        val live: Set<String> = try {
            api.print(ACTIVE_PATH, props = listOf("user")).mapNotNull { it.string("user")?.lowercase() }.toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            items.forEach { out[it.key] = ItemOutcome(OutcomeKind.FAILED, "live-session check failed: ${e.message.orEmpty().take(120)}") }
            return e !is RouterCommandRejected
        }
        val profiles = readHotspotProfiles(api)
        for ((i, item) in items.withIndex()) {
            try {
                // كل الخصائص (props فارغة) لأن الصف نفسه يُؤرشف
                val cur = find(api, item.label, emptyList())
                if (cur == null) archiver.confirmGone(routerKey, item.rowId, item.label)
                out[item.key] = when {
                    cur == null -> ItemOutcome(OutcomeKind.ALREADY_GONE)
                    cur.string(".id") != item.rowId || cur.string("name")?.lowercase() != item.key -> ItemOutcome(OutcomeKind.SKIPPED_CHANGED, "row changed")
                    !item.text(CleanupField.HS_USER_PROFILE).orEmpty().equals(cur.string("profile").orEmpty(), ignoreCase = true) -> ItemOutcome(OutcomeKind.SKIPPED_CHANGED, "profile changed")
                    item.key in live -> ItemOutcome(OutcomeKind.SKIPPED_LIVE)
                    else -> {
                        val (archiveId, _) = archiver.archiveAndRemove(api, routerKey, cur, profiles[cur.string("profile").orEmpty()], ArchiveReason.CLEANUP)
                        if (find(api, item.label) == null) ItemOutcome(OutcomeKind.DELETED) else {
                            archiver.markPending(archiveId)
                            ItemOutcome(OutcomeKind.UNVERIFIED, "user still present after remove")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ArchiveFailedException) {
                out[item.key] = ItemOutcome(OutcomeKind.FAILED, ArchiveFailedException.MESSAGE)
            } catch (e: RouterCommandRejected) {
                out[item.key] = ItemOutcome(OutcomeKind.FAILED, e.routerMessage.take(160))
            } catch (e: Exception) {
                out[item.key] = ItemOutcome(OutcomeKind.UNVERIFIED, e.message.orEmpty().take(160))
                for (j in i + 1 until items.size) out[items[j].key] = ItemOutcome(OutcomeKind.NOT_ATTEMPTED, "connection lost")
                return true
            }
        }
        return false
    }
}

/**
 * مسح سجل الذاكرة. RouterOS لا يملك حذف سطور مفردة؛ الطريقة الوحيدة المعروفة: ضبط memory-lines على 1 ثم إعادته لقيمته الأصلية.
 * هذا يمسح **كل** سجل الذاكرة. القيمة الأصلية تُقرأ قبل أي تغيير، وإعادتها تُحاوَل 3 مرات داخل NonCancellable
 * (إلغاء الكوروتين لا يترك memory-lines عالقة على 1)، وفشلها يُبلَّغ في النتيجة.
 */
internal object LogClearOps {
    const val ACTION_PATH = "/system/logging/action"
    const val DEFAULT_LINES = 1000L
    private const val RESTORE_ATTEMPTS = 3
    private const val RESTORE_DELAY_MS = 500L
    private const val MARKER_SETTLE_MS = 300L
    private const val MARKER = "MGTik: router log cleared"

    suspend fun clear(api: RouterApi, archive: suspend (List<RouterLogRow>) -> Unit): LogsClearResult {
        // قد توجد أكثر من وجهة ذاكرة (غير "memory" الافتراضية) وسطور /log تأتي منها كلها، فتُفرَّغ جميعاً
        val targets = api.print(ACTION_PATH, props = listOf(".id", "name", "target", "memory-lines"))
            .filter { it.string("target") == "memory" }
            .mapNotNull { row ->
                val id = row.string(".id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                id to (row.long("memory-lines")?.takeIf { it >= 1 } ?: DEFAULT_LINES)
            }
        if (targets.isEmpty()) throw RouterCommandRejected("no logging action with target=memory")
        val original = targets.first().second
        val rows = api.print("/log", props = listOf(".id", "time", "topics", "message")).map {
            RouterLogRow(it.string(".id").orEmpty(), it.string("time").orEmpty(), it.string("topics").orEmpty(), it.string("message").orEmpty())
        }
        // الأرشفة قبل أي تغيير على الراوتر: فشلها يلغي المسح
        try {
            archive(rows)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw RouterCommandRejected("log archive failed; nothing was cleared: ${e.message.orEmpty().take(120)}")
        }
        val before = rows.size

        var failure: Exception? = null
        var restored = true
        try {
            targets.forEach { (id, _) -> api.set(ACTION_PATH, id, mapOf("memory-lines" to "1")) }
            // الراوتر قد لا يقصّ المخزن إلا عند وصول سطر جديد؛ نكتب سطراً قبل إعادة القيمة (أفضل جهد)
            writeMarker(api)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        } finally {
            // الإعادة دائماً، حتى عند الإلغاء
            withContext(NonCancellable) {
                targets.forEach { (id, lines) -> if (!restore(api, id, lines)) restored = false }
            }
        }
        failure?.let {
            return if (restored) throw it
            else LogsClearResult(before, null, original, restored = false, error = it.message)
        }
        val after = try { api.print("/log", props = listOf(".id")).size } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        return LogsClearResult(before, after, original, restored)
    }

    private suspend fun writeMarker(api: RouterApi) {
        try {
            api.command("/log/info", mapOf("message" to MARKER))
            delay(MARKER_SETTLE_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // المسح لا يفشل لأن سطر العلامة لم يُكتب؛ التحقق بعده هو الحكم
        }
    }

    private suspend fun restore(api: RouterApi, id: String, original: Long): Boolean {
        repeat(RESTORE_ATTEMPTS) { attempt ->
            try {
                api.set(ACTION_PATH, id, mapOf("memory-lines" to original.toString()))
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt < RESTORE_ATTEMPTS - 1) delay(RESTORE_DELAY_MS)
            }
        }
        return false
    }
}
