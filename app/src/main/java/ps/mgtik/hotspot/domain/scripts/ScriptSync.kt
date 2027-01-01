package ps.mgtik.hotspot.domain.scripts

import java.security.MessageDigest

/** DRAFT لم يُنشر، SYNCED متطابق، LOCAL_CHANGED/ROUTER_CHANGED طرف واحد تغيّر، CONFLICT الطرفان، MISSING لم يعد على الراوتر. */
enum class ScriptSyncState { DRAFT, SYNCED, LOCAL_CHANGED, ROUTER_CHANGED, CONFLICT, MISSING }

data class LinkedScript(val localId: String, val routerId: String?, val routerName: String, val contentHash: String, val baseHash: String?, val routerHash: String?)

data class RemoteScript(val id: String, val name: String, val source: String)

data class ScriptMatches(val matched: Map<String, RemoteScript>, val missing: Set<String>, val unknown: List<RemoteScript>)

object ScriptSync {
    fun fingerprint(source: String): String =
        MessageDigest.getInstance("SHA-256").digest(source.replace("\r\n", "\n").trimEnd().toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun state(local: String, base: String?, router: String): ScriptSyncState = when {
        local == router -> ScriptSyncState.SYNCED
        base == null -> ScriptSyncState.CONFLICT
        local == base -> ScriptSyncState.ROUTER_CHANGED
        router == base -> ScriptSyncState.LOCAL_CHANGED
        else -> ScriptSyncState.CONFLICT
    }

    /**
     * يطابق السجلات المحلية المرتبطة (لها اسم راوتر) مع سكربتات الراوتر: بالاسم أولاً، ثم إعادة التسمية
     * بشرط تطابق البصمة (نفس المعرّف، أو مرشح وحيد). ما عدا ذلك لا يُخمَّن: يصبح مفقوداً ويبقى سجله.
     */
    fun match(local: List<LinkedScript>, remote: List<RemoteScript>): ScriptMatches {
        val free = remote.toMutableList()
        val matched = LinkedHashMap<String, RemoteScript>()
        val linked = local.filter { it.routerName.isNotBlank() }
        fun take(l: LinkedScript, r: RemoteScript?) {
            if (r != null && free.remove(r)) matched[l.localId] = r
        }
        linked.forEach { l -> take(l, free.firstOrNull { it.name == l.routerName }) }
        linked.filter { it.localId !in matched }.forEach { l ->
            val same = free.filter { fingerprint(it.source).let { h -> h == l.routerHash || h == l.baseHash } }
            take(l, same.firstOrNull { it.id == l.routerId } ?: same.singleOrNull())
        }
        return ScriptMatches(matched, linked.map { it.localId }.toSet() - matched.keys, free)
    }
}
