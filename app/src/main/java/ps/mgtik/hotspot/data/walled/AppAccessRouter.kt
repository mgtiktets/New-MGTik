package ps.mgtik.hotspot.data.walled

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.repository.ISettingsRepository
import ps.mgtik.hotspot.domain.walled.AllowedApp
import ps.mgtik.hotspot.domain.walled.AppAccess
import javax.inject.Inject
import javax.inject.Singleton

enum class AppRules { ABSENT, IN_SYNC, OUT_OF_SYNC }

/** [learned] عدد العناوين في قائمة كل تطبيق (بمعرفه). */
data class AppRouterStatus(val rules: AppRules, val hasHotspot: Boolean, val dnsForClients: Boolean, val learned: Map<String, Int>)

@Singleton
class AppAccessRouter @Inject constructor(
    private val connections: RouterConnectionManager,
    private val settingsRepository: ISettingsRepository
) {
    private suspend fun <T> onRouter(block: suspend (RouterApi) -> T): AppResult<T> {
        val config = settingsRepository.getRouterConfig().first()
        if (config.host.isBlank()) return AppResult.Error(ApiError.routerNotConfigured())
        return connections.execute(config, kind = RouterOpKind.BULK, block = block)
    }

    suspend fun status(apps: List<AllowedApp>): AppResult<AppRouterStatus> = onRouter { api ->
        val script = api.print(SCRIPT, mapOf("name" to AppAccess.NAME)).firstOrNull()
        val wanted = AppAccess.rules(apps)
        val rules = when {
            script == null -> AppRules.ABSENT
            api.print(SCHEDULER, mapOf("name" to AppAccess.NAME))
                .none { it.string("disabled") != "true" } -> AppRules.OUT_OF_SYNC
            script.string("source").orEmpty().replace("\r", "").trim() != AppAccess.script(apps).trim() -> AppRules.OUT_OF_SYNC
            own(api, AppAccess.GARDEN).size < wanted.count { it.path == AppAccess.GARDEN } ||
                own(api, AppAccess.GARDEN_IP).size < wanted.count { it.path == AppAccess.GARDEN_IP } -> AppRules.OUT_OF_SYNC
            else -> AppRules.IN_SYNC
        }
        val learned = apps.associate { app -> app.id to api.print(AppAccess.ADDRESS, mapOf("list" to AppAccess.list(app))).size }
        AppRouterStatus(
            rules,
            hasHotspot = api.print("/ip/hotspot").isNotEmpty(),
            dnsForClients = api.print("/ip/dns").firstOrNull()?.string("allow-remote-requests") == "true",
            learned = learned
        )
    }

    /** يضيف الناقص أولاً ثم يحذف الزائد؛ أي فشل يزيل ما أضيف ويعيد السكربت السابق. */
    suspend fun publish(apps: List<AllowedApp>): AppResult<Unit> = onRouter { api ->
        val wanted = AppAccess.rules(apps)
        if (wanted.isEmpty()) {
            removeRules(api)
            removeLists(api)
            return@onRouter
        }
        val old = listOf(AppAccess.GARDEN, AppAccess.GARDEN_IP).associateWith { own(api, it) }
        val oldScript = api.print(SCRIPT, mapOf("name" to AppAccess.NAME)).firstOrNull()
        val oldScheduler = api.print(SCHEDULER, mapOf("name" to AppAccess.NAME)).firstOrNull()
        val kept = mutableSetOf<String>()
        val missing = wanted.filter { rule ->
            val same = old.getValue(rule.path).firstOrNull { row ->
                row.string(".id") !in kept && row.string("disabled") != "true" &&
                    rule.attrs.all { (k, v) -> row.string(k) == v }
            }
            same?.string(".id")?.let { kept += it }
            same == null
        }
        try {
            missing.forEach { api.add(it.path, it.attrs) }
            val source = AppAccess.script(apps)
            if (oldScript == null) api.add(SCRIPT, mapOf("name" to AppAccess.NAME, "policy" to "read,write", "source" to source))
            else api.set(SCRIPT, oldScript.string(".id")!!, mapOf("source" to source))
            // يُعاد إنشاء المجدول لأنه قد يكون معطلاً
            oldScheduler?.string(".id")?.let { api.remove(SCHEDULER, it) }
            api.add(SCHEDULER, mapOf("name" to AppAccess.NAME, "interval" to "30s", "policy" to "read,write",
                "on-event" to "/system script run ${AppAccess.NAME}"))
            run(api)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { restore(api, old, oldScript?.string("source")) }
            throw e
        }
        old.forEach { (path, rows) ->
            rows.mapNotNull { it.string(".id") }.filter { it !in kept }.forEach { api.remove(path, it) }
        }
        // يمسح عناوين النطاقات المحذوفة ثم يعيد التعلم فوراً
        removeLists(api)
        run(api)
    }

    private suspend fun run(api: RouterApi) {
        val id = api.print(SCRIPT, mapOf("name" to AppAccess.NAME)).first().string(".id")!!
        api.action(SCRIPT, "run", id)
    }

    private suspend fun restore(api: RouterApi, old: Map<String, List<kotlinx.serialization.json.JsonObject>>, source: String?) {
        if (source == null) {
            removeRules(api)
            removeLists(api)
            return
        }
        old.forEach { (path, rows) ->
            val ids = rows.mapNotNull { it.string(".id") }.toSet()
            own(api, path).mapNotNull { it.string(".id") }.filter { it !in ids }.forEach { api.remove(path, it) }
        }
        val id = api.print(SCRIPT, mapOf("name" to AppAccess.NAME)).first().string(".id")!!
        api.set(SCRIPT, id, mapOf("source" to source))
        removeLists(api)
        run(api)
    }

    suspend fun remove(): AppResult<Unit> = onRouter { api ->
        removeRules(api)
        removeLists(api)
    }

    private suspend fun own(api: RouterApi, path: String) =
        api.print(path).filter { it.string("comment").orEmpty().startsWith("${AppAccess.TAG}:") }

    private suspend fun removeRules(api: RouterApi) {
        listOf(SCHEDULER, SCRIPT).forEach { path ->
            api.print(path, mapOf("name" to AppAccess.NAME)).forEach { row -> row.string(".id")?.let { api.remove(path, it) } }
        }
        listOf(AppAccess.GARDEN, AppAccess.GARDEN_IP).forEach { path ->
            own(api, path).forEach { row -> row.string(".id")?.let { api.remove(path, it) } }
        }
    }

    private suspend fun removeLists(api: RouterApi) {
        own(api, AppAccess.ADDRESS).forEach { row -> row.string(".id")?.let { api.remove(AppAccess.ADDRESS, it) } }
    }

    private companion object {
        const val SCRIPT = "/system/script"
        const val SCHEDULER = "/system/scheduler"
    }
}
