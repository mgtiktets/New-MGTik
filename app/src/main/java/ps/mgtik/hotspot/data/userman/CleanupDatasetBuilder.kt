package ps.mgtik.hotspot.data.userman

import ps.mgtik.hotspot.domain.cleanup.CleanupDataset
import ps.mgtik.hotspot.domain.cleanup.CleanupField
import ps.mgtik.hotspot.domain.cleanup.CleanupItem
import ps.mgtik.hotspot.domain.cleanup.CleanupProtection
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.CleanupValue
import ps.mgtik.hotspot.domain.cleanup.ProtectReason
import ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence

/** قراءة الجلسات لوحدة التنظيف: كل الصفوف بـ .id مع ساعة الراوتر وقت القراءة (null = غير مقروءة). */
data class UmSessionsRead(val sessions: List<UmSession>, val routerNowSeconds: Long?)

/**
 * يحوّل قراءات User Manager v6 إلى عناصر تنظيف. نقي (لا شبكة): كل القيم مشتقة مما قرأه الراوتر فعلاً؛
 * ما لم يُقرأ يُترك غائباً من [CleanupItem.values] ولا يُستبدل بصفر.
 * الأوقات كلها على محور ساعة الراوتر (UmUnits.parseRouterDateTime) والأعمار = ساعة الراوتر − الوقت، فلا أثر لمنطقة الجهاز الزمنية.
 */
object CleanupDatasetBuilder {

    fun users(
        o: UmUsageOverview, protection: CleanupProtection, readAtMillis: Long,
        evidence: Map<String, SubscriptionEvidence> = emptyMap(),
        preferAssignmentEvidence: Boolean = false
    ): CleanupDataset {
        val byUser = o.sessions.filter { it.username.isNotBlank() }.groupBy { it.username.lowercase() }
        val now = o.routerNowSeconds
        var skipped = 0
        val items = o.users.mapNotNull { u ->
            if (u.id.isBlank() || u.name.isBlank()) { skipped++; return@mapNotNull null }
            val key = u.name.lowercase()
            val rows = byUser[key].orEmpty()
            val unique = UmSessionHistory.dedupe(rows)
            val live = rows.any { it.isLive }
            // actual-profile الحاضرة = باقة جارية؛ غيابها يُحسم من حالات التعيينات وحدها، وغياب الدليل = UNKNOWN
            val sub = if (preferAssignmentEvidence) evidence[key] ?: SubscriptionEvidence.UNKNOWN
                else if (u.packageName != null) SubscriptionEvidence.RUNNING else evidence[key] ?: SubscriptionEvidence.UNKNOWN
            val state = when {
                u.disabled -> "DISABLED"
                sub == SubscriptionEvidence.RUNNING -> "ACTIVE"
                sub == SubscriptionEvidence.WAITING -> "UNUSED"
                sub == SubscriptionEvidence.ENDED -> "EXPIRED"
                sub == SubscriptionEvidence.NONE -> if (rows.isEmpty()) "UNUSED" else "EXPIRED"
                else -> null
            }
            val lastSeen = rows.mapNotNull { s ->
                if (s.isLive) now else (UmUnits.parseRouterDateTime(s.endedRaw) ?: UmUnits.parseRouterDateTime(s.startedRaw))
            }.maxOrNull()
            val values = buildMap<CleanupField, CleanupValue> {
                put(CleanupField.USER_USERNAME, CleanupValue.Text(u.name))
                u.packageName?.let { put(CleanupField.USER_PROFILE, CleanupValue.Text(it)) }
                put(CleanupField.USER_COMMENT, CleanupValue.Text(u.comment.orEmpty()))
                state?.let { put(CleanupField.USER_STATE, CleanupValue.State(it)) }
                put(CleanupField.USER_TOTAL_BYTES, CleanupValue.Num(unique.sumOf { it.uploadBytes + it.downloadBytes }))
                put(CleanupField.USER_TOTAL_UPTIME, CleanupValue.Num(unique.sumOf { it.uptimeSeconds ?: 0L }))
                put(CleanupField.USER_SESSION_COUNT, CleanupValue.Num(unique.size.toLong()))
                lastSeen?.let { put(CleanupField.USER_LAST_SEEN, CleanupValue.Num(it)) }
                if (lastSeen != null && now != null) put(CleanupField.USER_LAST_SEEN_AGE, CleanupValue.Num((now - lastSeen).coerceAtLeast(0L)))
            }
            val reason = when {
                live -> ProtectReason.LIVE_SESSION
                key in protection.usernames -> ProtectReason.PROTECTED_USERNAME
                u.packageName?.lowercase() in protection.profiles -> ProtectReason.PROTECTED_PROFILE
                sub == SubscriptionEvidence.UNKNOWN -> ProtectReason.NEEDS_REVIEW
                !sub.allowsDelete -> ProtectReason.VALID_SUBSCRIPTION
                else -> null
            }
            CleanupItem(CleanupTarget.USERS, key, u.id, u.name, values, reason)
        }
        return CleanupDataset(CleanupTarget.USERS, items, skipped, now, readAtMillis)
    }

    /**
     * [running]: مستخدمو الباقات الجارية (بأحرف صغيرة) ← صلاحية باقتهم بالثواني (null = غير معروفة).
     * جلسة بدأت قبل (الآن − الصلاحية − يوم) من فترة سابقة حتماً؛ غيرها محمية.
     */
    fun sessions(
        read: UmSessionsRead, protection: CleanupProtection, readAtMillis: Long,
        running: Map<String, Long?> = emptyMap()
    ): CleanupDataset {
        val now = read.routerNowSeconds
        var skipped = 0
        val duplicateIds = duplicateSessionIds(read.sessions)
        val items = read.sessions.mapNotNull { s ->
            if (s.id.isBlank()) { skipped++; return@mapNotNull null }
            val started = UmUnits.parseRouterDateTime(s.startedRaw)
            val ended = UmUnits.parseRouterDateTime(s.endedRaw)
            val values = buildMap<CleanupField, CleanupValue> {
                put(CleanupField.SESSION_USERNAME, CleanupValue.Text(s.username))
                put(CleanupField.SESSION_STATE, CleanupValue.State(if (s.isLive) "LIVE" else "ENDED"))
                started?.let { put(CleanupField.SESSION_STARTED, CleanupValue.Num(it)) }
                ended?.let { put(CleanupField.SESSION_ENDED, CleanupValue.Num(it)) }
                if (started != null && now != null) put(CleanupField.SESSION_AGE, CleanupValue.Num((now - started).coerceAtLeast(0L)))
                if (ended != null && now != null) put(CleanupField.SESSION_ENDED_AGE, CleanupValue.Num((now - ended).coerceAtLeast(0L)))
                s.uptimeSeconds?.let { put(CleanupField.SESSION_UPTIME, CleanupValue.Num(it)) }
                put(CleanupField.SESSION_BYTES, CleanupValue.Num(s.uploadBytes + s.downloadBytes))
                s.terminateCause.takeIf { it.isNotBlank() }?.let { put(CleanupField.SESSION_TERMINATE_CAUSE, CleanupValue.Text(it)) }
                put(CleanupField.SESSION_DUPLICATE, CleanupValue.State(if (s.id in duplicateIds) "YES" else "NO"))
            }
            val reason = when {
                s.isLive -> ProtectReason.LIVE_SESSION
                s.username.lowercase() in protection.usernames -> ProtectReason.PROTECTED_USERNAME
                s.id !in duplicateIds && mayBeCurrentPeriod(s.username.lowercase(), started, now, running) -> ProtectReason.CURRENT_PERIOD
                else -> null
            }
            CleanupItem(CleanupTarget.SESSIONS, s.id, s.id, s.username, values, reason)
        }
        return CleanupDataset(CleanupTarget.SESSIONS, items, skipped, now, readAtMillis)
    }

    private fun mayBeCurrentPeriod(user: String, started: Long?, now: Long?, running: Map<String, Long?>): Boolean {
        if (user !in running) return false
        val validity = running[user]
        if (validity == null || validity <= 0 || started == null || now == null) return true
        return started >= now - validity - 86_400L
    }

    /**
     * معرّفات صفوف الجلسات المكررة: صفوف تحمل هوية الجلسة نفسها ([UmSessionHistory.identity]). يُستثنى من كل مجموعة صف واحد يُحتفَظ به:
     * الصف الحيّ إن وُجد، وإلا ذو العدّادات الأكبر (نفس قاعدة [UmSessionHistory.dedupe])، فلا يُقترح حذف آخر نسخة من جلسة.
     */
    internal fun duplicateSessionIds(rows: List<UmSession>): Set<String> =
        rows.filter { it.id.isNotBlank() }.groupBy(UmSessionHistory::identity).values.flatMap { g ->
            if (g.size < 2) emptyList()
            else {
                val keeper = g.firstOrNull { it.isLive }
                    ?: g.maxWith(compareBy<UmSession>({ it.uploadBytes + it.downloadBytes }, { it.uptimeSeconds ?: 0L }))
                g.filter { it !== keeper }.map { it.id }
            }
        }.toSet()
}
