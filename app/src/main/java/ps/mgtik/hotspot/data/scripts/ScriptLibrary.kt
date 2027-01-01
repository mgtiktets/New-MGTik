package ps.mgtik.hotspot.data.scripts

import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.local.dao.RouterScriptDao
import ps.mgtik.hotspot.data.local.entity.RouterScriptEntity
import ps.mgtik.hotspot.data.local.entity.RouterScriptHistoryEntity
import ps.mgtik.hotspot.domain.scripts.LinkedScript
import ps.mgtik.hotspot.domain.scripts.RemoteScript
import ps.mgtik.hotspot.domain.scripts.ScriptSync
import ps.mgtik.hotspot.domain.scripts.ScriptSyncState
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ScriptOutcome {
    data class Done(val routerKey: String) : ScriptOutcome
    data class Failed(val error: ApiError) : ScriptOutcome
    data object NameTaken : ScriptOutcome
    data object Conflict : ScriptOutcome
    data object Missing : ScriptOutcome
    data object OtherRouter : ScriptOutcome
}

/** المكتبة المحلية للسكربتات ومزامنتها. لا تكتب على الراوتر إلا في [publish] و[deleteFromRouter] و[run]. */
@Singleton
class ScriptLibrary @Inject constructor(
    private val dao: RouterScriptDao,
    private val source: RouterScriptsSource
) {
    val scripts = dao.observe()
    fun history(localId: String) = dao.history(localId)

    private fun now() = System.currentTimeMillis()
    private fun entry(row: RouterScriptEntity, action: String, previous: String = row.content) =
        RouterScriptHistoryEntity(localId = row.localId, at = now(), action = action, content = previous)

    private class Snapshot(val key: String, val scripts: List<RouterScript>)

    private suspend fun snapshot(): AppResult<Snapshot> {
        val key = when (val k = source.routerKey()) {
            is AppResult.Success -> k.data
            is AppResult.Error -> return AppResult.Error(k.error)
            is AppResult.Loading -> return AppResult.Loading
        }
        return when (val r = source.load()) {
            is AppResult.Success -> AppResult.Success(Snapshot(key, r.data.scripts))
            is AppResult.Error -> AppResult.Error(r.error)
            is AppResult.Loading -> AppResult.Loading
        }
    }

    /** يقرأ الراوتر ويحدّث حالات الارتباط؛ لا يبدّل المحتوى المحلي أبداً. */
    suspend fun sync(): ScriptOutcome {
        val snap = when (val r = snapshot()) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return ScriptOutcome.Failed(r.error)
            is AppResult.Loading -> return ScriptOutcome.Missing
        }
        apply(snap)
        return ScriptOutcome.Done(snap.key)
    }

    private suspend fun apply(snap: Snapshot) {
        val local = dao.forRouter(snap.key).filter { it.routerKey == snap.key }
        val matches = ScriptSync.match(
            local.map { LinkedScript(it.localId, it.routerId, it.routerName, ScriptSync.fingerprint(it.content), it.baseHash, it.routerHash) },
            snap.scripts.map { RemoteScript(it.id, it.name, it.source) }
        )
        val history = mutableListOf<RouterScriptHistoryEntity>()
        val rows = local.mapNotNull { row ->
            val remote = matches.matched[row.localId]
            when {
                remote != null -> {
                    val routerHash = ScriptSync.fingerprint(remote.source)
                    val state = ScriptSync.state(ScriptSync.fingerprint(row.content), row.baseHash, routerHash)
                    if (remote.name != row.routerName) history += entry(row, "RENAMED")
                    row.copy(
                        routerId = remote.id, routerName = remote.name, routerHash = routerHash, routerContent = remote.source,
                        baseHash = if (state == ScriptSyncState.SYNCED) routerHash else row.baseHash, state = state.name, checkedAt = now()
                    )
                }
                row.localId in matches.missing -> {
                    if (row.state != ScriptSyncState.MISSING.name) history += entry(row, "LOST")
                    row.copy(routerId = null, state = ScriptSyncState.MISSING.name, checkedAt = now())
                }
                else -> null
            }
        }
        val imported = matches.unknown.map { r ->
            val hash = ScriptSync.fingerprint(r.source)
            RouterScriptEntity(
                localId = UUID.randomUUID().toString(), routerKey = snap.key, routerId = r.id, routerName = r.name, localName = r.name,
                description = "", category = "", tags = "", notes = "", content = r.source, baseHash = hash, routerHash = hash,
                routerContent = r.source, origin = "ROUTER", state = ScriptSyncState.SYNCED.name, createdAt = now(), updatedAt = now(), checkedAt = now()
            ).also { history += entry(it, "IMPORTED", "") }
        }
        dao.save(rows + imported, history)
    }

    /** حفظ محلي فقط. يعيد معرّف السجل. */
    suspend fun saveLocal(
        localId: String?, localName: String, routerName: String, description: String, category: String, tags: String, notes: String, content: String
    ): String {
        val old = localId?.let { dao.byId(it) }
        val base = old ?: RouterScriptEntity(
            localId = UUID.randomUUID().toString(), routerKey = "", routerId = null, routerName = "", localName = "", description = "",
            category = "", tags = "", notes = "", content = "", baseHash = null, routerHash = null, routerContent = null,
            origin = "APP", state = ScriptSyncState.DRAFT.name, createdAt = now(), updatedAt = now(), checkedAt = null
        )
        val unlinked = base.state == ScriptSyncState.DRAFT.name || base.state == ScriptSyncState.MISSING.name
        val state = if (unlinked || base.routerHash == null) base.state
        else ScriptSync.state(ScriptSync.fingerprint(content), base.baseHash, base.routerHash).name
        val row = base.copy(
            localName = localName.trim(), routerName = if (unlinked) routerName.trim() else base.routerName,
            description = description.trim(), category = category.trim(), tags = tags.trim(), notes = notes, content = content,
            state = state, updatedAt = now()
        )
        val history = when {
            old == null -> listOf(entry(row, "CREATED", ""))
            old.content != content -> listOf(entry(row, "EDITED", old.content))
            else -> emptyList()
        }
        dao.save(listOf(row), history)
        return row.localId
    }

    /** يعيد قراءة الراوتر قبل الكتابة: لا يُستبدل تعديل خارجي إلا بـ [force]. */
    suspend fun publish(localId: String, force: Boolean = false): ScriptOutcome {
        val snap = when (val r = snapshot()) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return ScriptOutcome.Failed(r.error)
            is AppResult.Loading -> return ScriptOutcome.Missing
        }
        apply(snap)
        val row = dao.byId(localId) ?: return ScriptOutcome.Missing
        if (row.routerKey.isNotBlank() && row.routerKey != snap.key) return ScriptOutcome.OtherRouter
        val linked = row.state != ScriptSyncState.DRAFT.name && row.state != ScriptSyncState.MISSING.name
        val remote = snap.scripts.firstOrNull { it.name == row.routerName }
        if (!linked && remote != null) return ScriptOutcome.NameTaken
        if (linked && remote == null) return ScriptOutcome.Missing
        if (!force && (row.state == ScriptSyncState.CONFLICT.name || row.state == ScriptSyncState.ROUTER_CHANGED.name)) return ScriptOutcome.Conflict
        val result = source.save(ScriptSaveRequest(remote?.id, row.routerName, remote?.comment.orEmpty(), row.content, null, ""))
        if (result is AppResult.Error) return ScriptOutcome.Failed(result.error)
        val hash = ScriptSync.fingerprint(row.content)
        dao.save(
            listOf(row.copy(routerKey = snap.key, routerId = remote?.id, baseHash = hash, routerHash = hash, routerContent = row.content,
                state = ScriptSyncState.SYNCED.name, updatedAt = now())),
            listOf(entry(row, "PUBLISHED", remote?.source ?: ""))
        )
        return sync()
    }

    /** يأخذ نسخة الراوتر المقروءة آخر مرة؛ المحتوى المحلي السابق يبقى في السجل. */
    suspend fun takeRouterVersion(localId: String) {
        val row = dao.byId(localId) ?: return
        val remote = row.routerContent ?: return
        dao.save(
            listOf(row.copy(content = remote, baseHash = row.routerHash, state = ScriptSyncState.SYNCED.name, updatedAt = now())),
            listOf(entry(row, "PULLED"))
        )
    }

    suspend fun deleteFromRouter(localId: String): ScriptOutcome {
        val snap = when (val r = snapshot()) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return ScriptOutcome.Failed(r.error)
            is AppResult.Loading -> return ScriptOutcome.Missing
        }
        val row = dao.byId(localId) ?: return ScriptOutcome.Missing
        if (row.routerKey != snap.key) return ScriptOutcome.OtherRouter
        val remote = snap.scripts.firstOrNull { it.name == row.routerName } ?: return ScriptOutcome.Missing
        val result = source.delete(remote)
        if (result is AppResult.Error) return ScriptOutcome.Failed(result.error)
        return sync()
    }

    /** يشغّل المحفوظ على الراوتر، فيرفض إن لم يطابق المحتوى المعروض. */
    suspend fun run(localId: String): ScriptOutcome {
        val synced = sync()
        if (synced !is ScriptOutcome.Done) return synced
        val row = dao.byId(localId) ?: return ScriptOutcome.Missing
        if (row.routerKey != synced.routerKey) return ScriptOutcome.OtherRouter
        if (row.state != ScriptSyncState.SYNCED.name) return ScriptOutcome.Conflict
        val id = row.routerId ?: return ScriptOutcome.Missing
        val result = source.runNow(id)
        return if (result is AppResult.Error) ScriptOutcome.Failed(result.error) else synced
    }

    /** للسجلات غير المرتبطة فقط. */
    suspend fun deleteLocal(localId: String) = dao.delete(localId)
}
