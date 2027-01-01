package ps.mgtik.hotspot.domain.umengine

enum class SessionKind {
    ACTIVE, HISTORICAL,
    /** تبدو مفتوحة (بلا نهاية) لكن لا دليل حديث على استمرارها: قد تكون بلا Stop (فقدان Accounting)؛ لا تُعد نشطة ولا منتهية. */
    UNCONFIRMED_OPEN
}

/** جلسة كما قرأتها طبقة البيانات من `/tool/user-manager/session`؛ كل حقل اختياري لأن v6 قد لا يعرضه. */
data class RawSession(
    val sourceId: String?,
    val acctSessionId: String?,
    val user: String,
    val status: String? = null,
    /** حقل active الصريح إن عرضه الراوتر (null = لا حقل). */
    val activeFlag: Boolean? = null,
    val fromEpoch: Long? = null,
    val tillEpoch: Long? = null,
    val uptimeSeconds: Long? = null,
    val bytesDown: Long? = null,
    val bytesUp: Long? = null,
    val userIp: String? = null,
    val callingStationId: String? = null,
    val nas: String? = null,
    val terminateCause: String? = null,
    val lastUpdateEpoch: Long? = null
)

data class UserSession(val key: String, val raw: RawSession, val kind: SessionKind, val durationSeconds: Long?)

object SessionClassifier {
    private val STOP = setOf("stop", "stopped", "ended", "closed")
    private val OPEN = setOf("start", "started", "interim-update", "interim", "active", "running")
    /** بعد هذه المدة بلا تحديث تُعد الجلسة المفتوحة غير مؤكدة (تُضبط حسب فاصل Interim الفعلي بعد التدقيق). */
    const val DEFAULT_STALE_SECONDS = 1800L

    fun classify(r: RawSession, nowSec: Long, staleAfterSec: Long = DEFAULT_STALE_SECONDS): SessionKind {
        r.activeFlag?.let { return if (it) SessionKind.ACTIVE else SessionKind.HISTORICAL }   // حقل الراوتر الصريح يحسم
        // الحالة bit set مفصولة بفواصل (مثل start,interim في v6)
        val parts = r.status?.split(',')?.map { it.trim().lowercase() }.orEmpty().filter { it.isNotEmpty() }
        // till-time في v6 قد يكون آخر تحديث لجلسة حيّة: لا يُعدّ نهاية وحده (الحسم بالحقل الصريح active أو بحالة Stop)
        if (parts.any { it in STOP } || (r.tillEpoch != null && parts.none { it in OPEN })) return SessionKind.HISTORICAL
        if (parts.any { it in OPEN }) {
            val ref = r.lastUpdateEpoch ?: r.fromEpoch
            return if (ref != null && nowSec - ref <= staleAfterSec) SessionKind.ACTIVE else SessionKind.UNCONFIRMED_OPEN
        }
        return SessionKind.UNCONFIRMED_OPEN
    }

    /** هوية الجلسة: معرّف الراوتر، ثم acct-session-id، ثم بصمة (مستخدم+بداية+جهاز). */
    fun identity(r: RawSession): String =
        r.sourceId?.takeIf { it.isNotBlank() }
            ?: r.acctSessionId?.takeIf { it.isNotBlank() }?.let { "acct:$it" }
            ?: "${r.user}|${r.fromEpoch}|${r.callingStationId}|${r.userIp}"

    /** يدمج المكرر بالهوية (يفضَّل صف فيه نهاية ثم الأحدث تحديثاً) ويصنّف؛ الترتيب: الأحدث بداية أولاً، بلا بداية أخيراً. */
    fun build(rows: List<RawSession>, nowSec: Long, staleAfterSec: Long = DEFAULT_STALE_SECONDS): List<UserSession> =
        rows.groupBy(::identity).map { (key, group) ->
            val pick = group.maxWithOrNull(compareBy<RawSession>({ it.tillEpoch != null }, { it.lastUpdateEpoch ?: 0L }))!!
            val kind = classify(pick, nowSec, staleAfterSec)
            val duration = pick.uptimeSeconds
                ?: if (pick.fromEpoch != null && pick.tillEpoch != null) pick.tillEpoch - pick.fromEpoch
                else if (kind == SessionKind.ACTIVE && pick.fromEpoch != null) nowSec - pick.fromEpoch else null
            UserSession(key, pick, kind, duration)
        }.sortedByDescending { it.raw.fromEpoch ?: Long.MIN_VALUE }
}
