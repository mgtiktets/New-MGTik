package ps.mgtik.hotspot.data.scripts

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.bool
import ps.mgtik.hotspot.core.network.long
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.scripts.ScriptRepeat
import ps.mgtik.hotspot.ops.tasks.RouterSchedulerEntry
import ps.mgtik.hotspot.ops.tasks.RouterTasks
import javax.inject.Inject
import javax.inject.Singleton

data class ScriptSchedule(
    val id: String,
    val name: String,
    val repeat: ScriptRepeat,
    /** HH:MM، أو النص كما في الراوتر (مثل startup). */
    val time: String,
    val disabled: Boolean,
    val nextRun: String,
    /** أنشأها التطبيق فيملك تعديلها؛ غيرها يُعرض فقط. */
    val managed: Boolean
)

data class RouterScript(
    val id: String,
    val name: String,
    val source: String,
    val comment: String,
    val lastStarted: String,
    val runCount: Long,
    val invalid: Boolean,
    val running: Boolean,
    val schedules: List<ScriptSchedule>
)

data class RouterScriptsData(val scripts: List<RouterScript>, val interfaces: List<String>)

/** طلب الحفظ. [repeat] = null يترك الجدولة كما هي. */
data class ScriptSaveRequest(val id: String?, val name: String, val comment: String, val source: String, val repeat: ScriptRepeat?, val time: String)

/** سكربتات الراوتر (`/system/script`) وجدولتها (`/system/scheduler`) فوق الاتصال المركزي. لا يكتب إلا بطلب صريح. */
@Singleton
class RouterScriptsSource @Inject constructor(
    private val conn: RouterConnectionManager,
    private val routerState: IRouterStateManager
) {
    private suspend fun <T> onRouter(block: suspend (RouterApi) -> T): AppResult<T> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        return conn.execute(config) { block(it) }
    }

    /** هوية الراوتر: الرقم التسلسلي، وإلا (CHR) العنوان. */
    suspend fun routerKey(): AppResult<String> = onRouter { api ->
        optional { api.print("/system/routerboard", props = listOf("serial-number")) }.firstOrNull()?.string("serial-number")?.takeIf { it.isNotBlank() }
            ?: routerState.status.value.config.host.lowercase()
    }

    suspend fun load(): AppResult<RouterScriptsData> = onRouter { api ->
        val scripts = api.print(SCRIPT)
        val schedulers = api.print(SCHEDULER)
        val jobs = optional { api.print(JOB) }.mapNotNull { it.string("script") }.toSet()
        val interfaces = optional { api.print("/interface", props = listOf("name")) }.mapNotNull { it.string("name") }
        RouterScriptsData(
            scripts.mapNotNull { row ->
                val id = row.string(".id") ?: return@mapNotNull null
                val name = row.string("name") ?: return@mapNotNull null
                RouterScript(
                    id = id, name = name, source = row.string("source").orEmpty(), comment = row.string("comment").orEmpty(),
                    lastStarted = row.string("last-started").orEmpty(), runCount = row.long("run-count") ?: 0L,
                    invalid = row.bool("invalid") == true, running = name in jobs,
                    schedules = schedulers.filter { runsScript(it.string("on-event").orEmpty(), name) }.mapNotNull { schedule(it, name) }
                )
            }.sortedBy { it.name.lowercase() },
            interfaces
        )
    }

    /** قراءة فقط لمركز المهام: كل `/system scheduler` مع آخر بدء للسكربت المرتبط. النصوص تُنقّى قبل مغادرة هذه الدالة. */
    suspend fun schedulers(): AppResult<List<RouterSchedulerEntry>> = onRouter { api ->
        val rows = api.print(SCHEDULER)
        val scripts = optional { api.print(SCRIPT, props = listOf("name", "last-started")) }
            .mapNotNull { r -> r.string("name")?.let { it to r.string("last-started").orEmpty() } }
        val jobs = optional { api.print(JOB) }.mapNotNull { it.string("script") }.toSet()
        rows.mapNotNull { row ->
            val id = row.string(".id") ?: return@mapNotNull null
            val name = row.string("name") ?: return@mapNotNull null
            val onEvent = row.string("on-event").orEmpty()
            val script = scripts.firstOrNull { runsScript(onEvent, it.first) }
            RouterSchedulerEntry(
                id = id, name = name, comment = RouterTasks.sanitize(row.string("comment").orEmpty()), disabled = row.bool("disabled") == true,
                startDate = row.string("start-date").orEmpty(), startTime = row.string("start-time").orEmpty(), interval = row.string("interval").orEmpty(),
                nextRun = row.string("next-run").orEmpty(), runCount = row.long("run-count"), onEvent = RouterTasks.sanitize(onEvent),
                scriptName = script?.first, scriptLastStarted = script?.second?.takeIf { it.isNotBlank() },
                running = script != null && script.first in jobs
            )
        }
    }

    suspend fun save(req: ScriptSaveRequest): AppResult<Unit> = onRouter { api ->
        val attrs = mapOf("name" to req.name, "source" to req.source, "comment" to req.comment)
        if (req.id == null) api.add(SCRIPT, attrs) else api.set(SCRIPT, req.id, attrs)
        val repeat = req.repeat
        if (repeat != null && repeat != ScriptRepeat.CUSTOM) {
            val schedulerName = managedName(req.name)
            val existing = api.print(SCHEDULER, query = mapOf("name" to schedulerName)).firstOrNull()?.string(".id")
            val interval = repeat.interval
            if (interval == null) {
                existing?.let { api.remove(SCHEDULER, it) }
            } else {
                val s = mapOf("name" to schedulerName, "on-event" to req.name, "start-time" to "${req.time}:00", "interval" to interval, "disabled" to "no")
                if (existing == null) api.add(SCHEDULER, s) else api.set(SCHEDULER, existing, s)
            }
        }
    }

    suspend fun runNow(id: String): AppResult<Unit> = onRouter { api -> api.command("$SCRIPT/run", mapOf(".id" to id)) }

    suspend fun setScheduleEnabled(id: String, enabled: Boolean): AppResult<Unit> =
        onRouter { api -> api.set(SCHEDULER, id, mapOf("disabled" to if (enabled) "no" else "yes")) }

    suspend fun delete(script: RouterScript): AppResult<Unit> = onRouter { api ->
        script.schedules.filter { it.managed }.forEach { api.remove(SCHEDULER, it.id) }
        if (!api.remove(SCRIPT, script.id)) throw RouterCommandRejected("no such item")
    }

    private suspend fun optional(read: suspend () -> List<JsonObject>): List<JsonObject> = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    private fun schedule(row: JsonObject, script: String): ScriptSchedule? {
        val id = row.string(".id") ?: return null
        val name = row.string("name").orEmpty()
        val time = row.string("start-time").orEmpty()
        val repeat = when (row.string("interval").orEmpty()) {
            "1h", "01:00:00" -> ScriptRepeat.HOURLY
            "1d" -> ScriptRepeat.DAILY
            "1w", "7d" -> ScriptRepeat.WEEKLY
            else -> ScriptRepeat.CUSTOM
        }
        return ScriptSchedule(id, name, repeat, if (time.length >= 5 && time.getOrNull(2) == ':') time.take(5) else time,
            row.bool("disabled") == true, row.string("next-run").orEmpty(), name == managedName(script))
    }

    companion object {
        const val SCRIPT = "/system/script"
        const val SCHEDULER = "/system/scheduler"
        const val JOB = "/system/script/job"

        fun managedName(script: String) = RouterScriptNames.managedName(script)

        fun runsScript(onEvent: String, name: String): Boolean = RouterScriptNames.runsScript(onEvent, name)
    }
}
