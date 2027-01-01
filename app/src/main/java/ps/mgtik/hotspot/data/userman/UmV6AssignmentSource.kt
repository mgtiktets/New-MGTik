package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.string

/**
 * مصدر ارتباطات المستخدم بالباقات على RouterOS 6 (user-profile). مسار القائمة في v6.49.23 غير مثبت على راوتر،
 * لا يُفترض وجوده: هذا الراوتر يرفض `/console/inspect` كما يرفض المسار الاحتياطي `/tool/user-manager/user-profile`.
 * لذلك لا نرسل أوامر تخمينية؛ عند غياب مسار مثبت نعيد null ويبقى الاعتماد على الباقة الجارية وحدها. النتيجة السلبية تُخزَّن مؤقتاً.
 * قراءة فقط. الصفوف تُنسب للمستخدم بحقل user/username فعلياً؛ صف بلا حقل مستخدم لا يُنسب لأحد.
 */
internal object UmV6AssignmentSource {
    private const val POSITIVE_TTL_MS = 600_000L
    private const val NEGATIVE_TTL_MS = 600_000L
    private const val MAX_CANDIDATES = 6
    private const val MAX_ROWS = 20_000
    private const val MAX_PROBES = 3
    private val USER_KEYS = listOf("user", "username")

    private data class Found(val path: String?, val userKey: String?, val atMs: Long)
    @Volatile private var cached: Found? = null

    fun invalidate() { cached = null }

    // ── دوال نقية (قابلة للاختبار)

    /** يستخرج صفوف مستخدم واحد. [attributable] = وُجد حقل مستخدم في صف واحد على الأقل (وإلا لا يمكن النسب فلا يُعتمد المصدر). */
    data class Attribution(val rows: List<JsonObject>, val attributable: Boolean)

    fun attribute(rows: List<JsonObject>, username: String): Attribution {
        var attributable = false
        val mine = rows.filter { r ->
            val owner = USER_KEYS.firstNotNullOfOrNull { k -> r.string(k) }
            if (owner != null) attributable = true
            owner != null && owner.equals(username, ignoreCase = true)
        }
        return Attribution(mine, attributable)
    }

    fun hasProfileField(rows: List<JsonObject>): Boolean = rows.any { !it.string("profile").isNullOrBlank() }

    /** لا تُنشأ مسارات من التخمين؛ تُقبل فقط قوائم فرعية اكتُشفت فعلياً. */
    fun candidatePaths(base: String, userPath: String, baseChildren: List<String>, userChildren: List<String>): List<String> {
        val definitions = setOf("profile", "profile-limitation", "limitation")
        val fromBase = baseChildren.filter { it.contains("profile", true) && it.lowercase() !in definitions }.map { "$base/$it" }
        val fromUser = userChildren.filter { it.contains("profile", true) }.map { "$userPath/$it" }
        return (fromBase.sortedBy { if (it.endsWith("/user-profile")) 0 else 1 } + fromUser).distinct().take(MAX_CANDIDATES)
    }

    // ── القراءة

    /**
     * صفوف تعيينات [username] الخام، أو null إن لم يوجد مصدر موثوق. [bulk] = كل صفوف المصدر بلا تصفية (للفلاتر)، مقيّدة بسقف.
     */
    suspend fun read(api: RouterApi, base: String, userPath: String, username: String): List<JsonObject>? {
        val src = locate(api, base, userPath, listOf(username)) ?: return null
        // لا نفترض أن cache قديم أو غير مكتمل يحتوي دائماً المفتاحين؛ فشل المصدر هنا يعني غير قابل للتحقق لا انهياراً.
        val path = src.path?.takeIf { it.isNotBlank() }
        val userKey = src.userKey?.takeIf { it in USER_KEYS }
        if (path == null || userKey == null) {
            invalidate()
            return null
        }
        val rows = fetch(api, path, userKey, username) ?: run { invalidate(); return null }
        return attribute(rows, username).rows
    }

    /** كل التعيينات مجمّعة بالمستخدم (حروف صغيرة) للفلاتر، أو null إن لم يُكتشف المصدر. [complete] false إن بلغ السقف. */
    data class Bulk(
        val byUser: Map<String, List<JsonObject>>,
        val complete: Boolean,
        val sourcePath: String,
        val userField: String
    )

    suspend fun readAll(api: RouterApi, base: String, userPath: String, probeUsers: List<String>): Bulk? {
        val src = (cached?.takeIf { it.path?.isNotBlank() == true && it.userKey in USER_KEYS && System.currentTimeMillis() - it.atMs < POSITIVE_TTL_MS }
            ?: locate(api, base, userPath, probeUsers)) ?: return null
        val path = src.path?.takeIf { it.isNotBlank() }
        val userKey = src.userKey?.takeIf { it in USER_KEYS }
        if (path == null || userKey == null) {
            invalidate()
            return null
        }
        val rows = try { api.print(path) } catch (e: CancellationException) { throw e } catch (e: Exception) { invalidate(); return null }
        val capped = rows.take(MAX_ROWS)
        val grouped = capped.groupBy { r -> USER_KEYS.firstNotNullOfOrNull { k -> r.string(k) }?.lowercase() ?: "" }.filterKeys { it.isNotEmpty() }
        return Bulk(grouped, complete = rows.size <= MAX_ROWS, sourcePath = path, userField = userKey)
    }

    /**
     * اكتشاف آمن: إذا رفض الراوتر console/inspect نتوقف ولا نجرب مسارات تخمينية.
     * عند نجاح الاكتشاف نجرب فقط القوائم الفرعية التي أعلنها الراوتر فعلياً.
     */
    private suspend fun locate(api: RouterApi, base: String, userPath: String, probes: List<String>): Found? {
        cached?.let { c ->
            val ttl = if (c.path != null) POSITIVE_TTL_MS else NEGATIVE_TTL_MS
            if (System.currentTimeMillis() - c.atMs < ttl) return c.takeIf { it.path != null }
        }
        val baseChildren = UmSchemaAudit.children(api, base.removePrefix("/").split('/'))
            ?: return Found(null, null, System.currentTimeMillis()).also { cached = it }
        val userChildren = UmSchemaAudit.children(api, userPath.removePrefix("/").split('/')).orEmpty()
        val candidates = candidatePaths(base, userPath, baseChildren, userChildren)
        for (path in candidates) for (key in USER_KEYS) for (probeUser in probes.take(MAX_PROBES)) {
            val rows = try {
                api.print(path, query = mapOf(key to probeUser))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                break
            }
            val attr = attribute(rows, probeUser)
            if (attr.attributable && hasProfileField(rows)) {
                return Found(path, key, System.currentTimeMillis()).also { cached = it }
            }
        }
        return Found(null, null, System.currentTimeMillis()).also { cached = it }
    }

    private suspend fun fetch(api: RouterApi, path: String, userKey: String, username: String): List<JsonObject>? =
        try { api.print(path, query = mapOf(userKey to username)) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
}
