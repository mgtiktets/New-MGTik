package ps.mgtik.hotspot.discovery.monitor

enum class PresenceState { UNKNOWN, ONLINE, SUSPECT, OFFLINE }

/**
 * سياسة المراقبة (كلها قابلة للضبط ومختبَرة). الهدف: **لا إنذار كاذب** من انقطاع لحظي أو بطء استجابة،
 * مع كشف الانقطاع الفعلي خلال دقائق.
 *  - الانقطاع يتطلب [missesToOffline] عيّنات غياب متتالية **و** مرور [graceMs] على آخر ظهور (أيهما أبطأ).
 *  - جهاز بلا قناة فحص نشط (لا منفذ معروف) يحتاج مهلة أطول [passiveOnlyGraceFactor] لأن الاعتماد على جداول الراوتر وحدها أضعف.
 *  - العودة تُقبل بعيّنة حضور واحدة.
 *  - تذبذب: [flapMaxTransitions] تحوّلاً أو أكثر خلال [flapWindowMs] ⇒ إشعار «غير مستقر» واحد فقط ثم كتم الانقطاع/العودة حتى يستقر.
 *  - لا إشعار انقطاع آخر لنفس الجهاز قبل [alertCooldownMs].
 */
data class MonitorPolicy(
    val missesToSuspect: Int = 2,
    val missesToOffline: Int = 3,
    val graceMs: Long = 3 * 60_000L,
    val passiveOnlyGraceFactor: Double = 1.7,
    val flapWindowMs: Long = 30 * 60_000L,
    val flapMaxTransitions: Int = 4,
    val alertCooldownMs: Long = 15 * 60_000L,
    /** عدد العيّنات الصالحة التي تُتجاهل فيها حالات الغياب بعد استعادة اتصال الراوتر (ريثما تمتلئ جداوله). */
    val ticksToIgnoreAfterGap: Int = 2
)

/** حالة الحضور المحفوظة لجهاز واحد (تُحدَّث ولا تتكرر). */
data class PresenceRecord(
    val key: String,
    val state: PresenceState = PresenceState.UNKNOWN,
    val lastSeenAt: Long = 0L,
    val lastIp: String? = null,
    val consecutiveMisses: Int = 0,
    val offlineSince: Long? = null,
    /** هل أُرسل فعلاً إشعار الانقطاع لهذه الحادثة؟ (إشعار العودة لا يُرسل إلا إن أُرسل الأول.) */
    val offlineAlertSent: Boolean = false,
    val lastOfflineAlertAt: Long = 0L,
    /** أزمنة التحوّلات الأخيرة (ONLINE↔OFFLINE) ضمن نافذة التذبذب. */
    val transitions: List<Long> = emptyList(),
    val unstableAlerted: Boolean = false,
    val ignoreTicks: Int = 0
)

/** ملاحظة واحدة: هل شوهد الجهاز في هذه الدورة؟ [activeChannel]=هل للجهاز فحص نشط (منفذ TCP معروف) متاح. */
data class Observation(val key: String, val present: Boolean, val ip: String?, val activeChannel: Boolean = false)

sealed interface PresenceEvent {
    val key: String
    /** انتقل إلى غير متصل. [since]=وقت آخر ظهور (بداية الانقطاع المقدّرة). */
    data class WentOffline(override val key: String, val since: Long, val detectedAt: Long, val lastIp: String?) : PresenceEvent
    data class CameBack(override val key: String, val outageStart: Long, val backAt: Long, val ip: String?) : PresenceEvent
    data class BecameUnstable(override val key: String, val transitions: Int, val windowMs: Long) : PresenceEvent
}

/** ما يُنشر للمستخدم (مفصول عن الحدث التاريخي: قد يحدث انقطاع بلا إشعار بسبب الكتم). */
sealed interface Alert {
    val key: String
    data class DeviceOffline(override val key: String, val lastSeenAt: Long, val lastIp: String?) : Alert
    data class DeviceBack(override val key: String, val outageMs: Long, val ip: String?) : Alert
    data class DeviceUnstable(override val key: String, val transitions: Int) : Alert
}

data class TrackResult(val record: PresenceRecord, val events: List<PresenceEvent>, val alerts: List<Alert>)

/**
 * آلة حالات حضور الجهاز (نقية، بلا شبكة/زمن حقيقي). الحقيقة الأساسية: **غياب الدليل ≠ غياب الجهاز**؛ لذلك:
 *  - عيّنة غير صالحة (الراوتر منقطع أو مصادر الحضور فشلت) لا تغيّر شيئاً ولا تراكم غياباً ([step] مع [snapshotValid] = false).
 *  - بعد فجوة (انقطاع الراوتر) تُتجاهل أول [MonitorPolicy.ticksToIgnoreAfterGap] عيّنات غياب.
 */
object PresenceTracker {
    fun step(prev: PresenceRecord?, obs: Observation, snapshotValid: Boolean, afterGap: Boolean, now: Long, policy: MonitorPolicy = MonitorPolicy()): TrackResult {
        var r = prev ?: PresenceRecord(obs.key)
        if (!snapshotValid) return TrackResult(r, emptyList(), emptyList())
        if (afterGap && !obs.present) r = r.copy(ignoreTicks = policy.ticksToIgnoreAfterGap)
        val events = ArrayList<PresenceEvent>(); val alerts = ArrayList<Alert>()
        r = r.copy(transitions = r.transitions.filter { now - it <= policy.flapWindowMs })
        // بعد استقرار كامل نافذة التذبذب يُعاد تسليح إشعار «غير مستقر»
        if (r.unstableAlerted && r.transitions.size < policy.flapMaxTransitions) r = r.copy(unstableAlerted = false)

        if (obs.present) {
            val wasOffline = r.state == PresenceState.OFFLINE
            val outageStart = r.offlineSince ?: r.lastSeenAt
            r = r.copy(state = PresenceState.ONLINE, lastSeenAt = now, lastIp = obs.ip ?: r.lastIp, consecutiveMisses = 0, ignoreTicks = 0)
            if (wasOffline) {
                r = r.copy(transitions = r.transitions + now, offlineSince = null)
                events += PresenceEvent.CameBack(r.key, outageStart, now, r.lastIp)
                val flapping = r.transitions.size >= policy.flapMaxTransitions
                if (r.offlineAlertSent && !flapping) alerts += Alert.DeviceBack(r.key, now - outageStart, r.lastIp)
                if (flapping && !r.unstableAlerted) { events += PresenceEvent.BecameUnstable(r.key, r.transitions.size, policy.flapWindowMs); alerts += Alert.DeviceUnstable(r.key, r.transitions.size); r = r.copy(unstableAlerted = true) }
                r = r.copy(offlineAlertSent = false)
            } else if (r.state == PresenceState.UNKNOWN) Unit
            return TrackResult(r, events, alerts)
        }

        // غياب
        if (r.state == PresenceState.UNKNOWN && r.lastSeenAt == 0L) return TrackResult(r.copy(consecutiveMisses = 0), emptyList(), emptyList()) // لم يُرَ قط: لا انقطاع
        if (r.ignoreTicks > 0) return TrackResult(r.copy(ignoreTicks = r.ignoreTicks - 1), emptyList(), emptyList())
        if (r.state == PresenceState.OFFLINE) return TrackResult(r.copy(consecutiveMisses = r.consecutiveMisses + 1), emptyList(), emptyList())
        val misses = r.consecutiveMisses + 1
        val grace = (if (obs.activeChannel) policy.graceMs else (policy.graceMs * policy.passiveOnlyGraceFactor).toLong())
        val elapsed = now - r.lastSeenAt
        r = r.copy(consecutiveMisses = misses, lastIp = r.lastIp ?: obs.ip)
        if (misses >= policy.missesToOffline && elapsed >= grace) {
            r = r.copy(state = PresenceState.OFFLINE, offlineSince = r.lastSeenAt, transitions = r.transitions + now)
            events += PresenceEvent.WentOffline(r.key, r.lastSeenAt, now, r.lastIp)
            val flapping = r.transitions.size >= policy.flapMaxTransitions
            val cooled = r.lastOfflineAlertAt == 0L || now - r.lastOfflineAlertAt >= policy.alertCooldownMs
            if (flapping) {
                if (!r.unstableAlerted) { events += PresenceEvent.BecameUnstable(r.key, r.transitions.size, policy.flapWindowMs); alerts += Alert.DeviceUnstable(r.key, r.transitions.size); r = r.copy(unstableAlerted = true) }
            } else if (cooled) {
                alerts += Alert.DeviceOffline(r.key, r.lastSeenAt, r.lastIp)
                r = r.copy(offlineAlertSent = true, lastOfflineAlertAt = now)
            }
        } else if (misses >= policy.missesToSuspect && r.state == PresenceState.ONLINE) {
            r = r.copy(state = PresenceState.SUSPECT)
        }
        return TrackResult(r, events, alerts)
    }

    /** هل يستحق الجهاز فحصاً نشطاً الآن؟ (مشتبه به وله قناة فحص؛ لا يُفحص كل جهاز كل دورة.) */
    fun needsActiveProbe(r: PresenceRecord?, hasChannel: Boolean): Boolean = hasChannel && r != null && (r.state == PresenceState.SUSPECT || r.consecutiveMisses > 0) && r.state != PresenceState.OFFLINE
}
