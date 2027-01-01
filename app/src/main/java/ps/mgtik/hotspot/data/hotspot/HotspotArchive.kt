package ps.mgtik.hotspot.data.hotspot

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.bool
import ps.mgtik.hotspot.core.network.long
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.data.local.dao.HotspotArchiveDao
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity
import ps.mgtik.hotspot.domain.model.RouterConfig
import java.util.UUID

enum class ArchiveReason { SINGLE, BULK, CLEANUP }

/** تعذّر حفظ النسخة المحلية: المستخدم لم يُحذف. */
class ArchiveFailedException(cause: Throwable) : Exception(MESSAGE, cause) {
    companion object { const val MESSAGE = "local archive failed; user not deleted" }
}

fun RouterConfig.archiveKey(): String = "${host.trim().lowercase()}:$port"

class HotspotArchiver(private val dao: HotspotArchiveDao, private val now: () -> Long = System::currentTimeMillis) {

    /**
     * الطريق الوحيد لحذف مستخدم Hotspot: نسخة محلية أولاً، ثم الحذف. فشل الحفظ يمنع الحذف.
     * رفض الراوتر يلغي النسخة المعلّقة؛ وانقطاع الاتصال يبقيها PENDING لأن نتيجة الحذف مجهولة.
     * يعيد (معرّف النسخة، نتيجة remove).
     */
    suspend fun archiveAndRemove(
        api: RouterApi, routerKey: String, user: JsonObject, profile: JsonObject?, reason: ArchiveReason
    ): Pair<String, Boolean> {
        val rowId = user.string(".id").orEmpty()
        val id = try {
            dao.putPending(snapshot(routerKey, user, profile, reason))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ArchiveFailedException(e)
        }
        val removed = try {
            api.remove(USER_PATH, rowId)
        } catch (e: RouterCommandRejected) {
            quietly { dao.deletePending(id) }
            throw e
        }
        quietly { dao.setState(id, HotspotArchiveEntity.DELETED) }
        return id to removed
    }

    /** المستخدم اختفى من الراوتر: إن كانت له نسخة معلّقة من محاولة سابقة فقد تأكد حذفه. */
    suspend fun confirmGone(routerKey: String, rowId: String, username: String) = quietly {
        dao.findPendingId(routerKey, rowId, username)?.let { dao.setState(it, HotspotArchiveEntity.DELETED) }
    }

    /** التحقق بعد الحذف وجد المستخدم ما زال موجوداً. */
    suspend fun markPending(id: String) = quietly { dao.setState(id, HotspotArchiveEntity.PENDING) }

    /** فشل تحديث الحالة لا يغيّر ما حدث على الراوتر: النسخة محفوظة وتبقى PENDING. */
    private suspend fun quietly(block: suspend () -> Unit) = withContext(NonCancellable) {
        try { block() } catch (e: Exception) { }
    }

    private fun snapshot(routerKey: String, u: JsonObject, profile: JsonObject?, reason: ArchiveReason) = HotspotArchiveEntity(
        archiveId = UUID.randomUUID().toString(),
        routerKey = routerKey,
        routerRowId = u.string(".id").orEmpty(),
        username = u.string("name").orEmpty(),
        password = u.string("password"),
        profile = u.string("profile"),
        comment = u.string("comment"),
        disabled = if ("disabled" in u) u.bool("disabled") else null,
        server = u.string("server"),
        uptime = u.string("uptime"),
        bytesIn = u.long("bytes-in"),
        bytesOut = u.long("bytes-out"),
        limitUptime = u.string("limit-uptime"),
        limitBytesTotal = u.long("limit-bytes-total"),
        userJson = u.toString(),
        profileJson = profile?.toString(),
        reason = reason.name,
        deleteState = HotspotArchiveEntity.PENDING,
        archivedAt = now(),
        searchText = listOf("name", "profile", "comment", "server", "email", "mac-address", "address")
            .mapNotNull { u.string(it) }.joinToString(" ")
    )

    private companion object { const val USER_PATH = "/ip/hotspot/user" }
}

/** صفوف Profiles بالاسم لإرفاقها بالنسخ؛ تعذّر قراءتها لا يمنع الأرشفة (يبقى profileJson فارغاً). */
internal suspend fun readHotspotProfiles(api: RouterApi): Map<String, JsonObject> = try {
    api.print("/ip/hotspot/user/profile").associateBy { it.string("name").orEmpty() }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    emptyMap()
}
