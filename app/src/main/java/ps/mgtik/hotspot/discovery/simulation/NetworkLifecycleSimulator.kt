package ps.mgtik.hotspot.discovery.simulation

import ps.mgtik.hotspot.discovery.monitor.MonitorPolicy
import ps.mgtik.hotspot.discovery.monitor.Observation
import ps.mgtik.hotspot.discovery.monitor.PresenceEvent
import ps.mgtik.hotspot.discovery.monitor.PresenceRecord
import ps.mgtik.hotspot.discovery.monitor.PresenceState
import ps.mgtik.hotspot.discovery.monitor.PresenceTracker

/**
 * Deterministic event-time lab for monitoring lifecycle semantics.
 *
 * Presence transitions use the same PresenceTracker state machine as live monitoring.
 * This simulator remains isolated from Room, live discovery and notification delivery.
 */
enum class LifecycleEventType {
    DEVICE_DISCOVERED, DUPLICATE_IGNORED, SOURCE_DOWN, SOURCE_RECOVERED,
    IP_CHANGED, MAC_CHANGED_REVIEW, STALE_EVIDENCE_IGNORED,
    MISSED_OBSERVATION, DEVICE_OFFLINE, DEVICE_RECOVERED
}

data class LifecycleEvent(
    val atMillis: Long,
    val type: LifecycleEventType,
    val deviceId: String? = null,
    val source: String? = null,
    val detail: String
)

data class LifecycleDevice(
    val id: String,
    val mac: String,
    val ip: String,
    val online: Boolean,
    val missedObservations: Int,
    val lastSeenAt: Long
)

data class LifecycleSimulationReport(
    val events: List<LifecycleEvent>,
    val devices: List<LifecycleDevice>,
    val unavailableSources: Set<String>,
    val staleEvidenceRejected: Int,
    val duplicateEvidenceRejected: Int,
    val identityChangesAwaitingReview: Int
) {
    fun render(): String = buildString {
        appendLine("دورة حياة المراقبة — محاكاة زمنية معزولة")
        appendLine("الأحداث: ${events.size} · الأجهزة النهائية: ${devices.size}")
        appendLine("مصادر متوقفة حالياً: ${unavailableSources.ifEmpty { setOf("لا يوجد") }.joinToString()}")
        appendLine("أدلة قديمة مرفوضة: $staleEvidenceRejected · أحداث مكررة مرفوضة: $duplicateEvidenceRejected")
        appendLine("تغييرات MAC بانتظار المراجعة: $identityChangesAwaitingReview")
        appendLine()
        appendLine("التسلسل الزمني:")
        events.forEach { event ->
            appendLine("${event.atMillis} | ${event.type} | ${event.deviceId ?: "network"} | ${event.detail}")
        }
        appendLine()
        appendLine("الحالة النهائية:")
        devices.forEach { device ->
            appendLine("${device.id} | MAC=${device.mac} | IP=${device.ip} | ${if (device.online) "ONLINE" else "OFFLINE"} | misses=${device.missedObservations}")
        }
        appendLine("ملاحظة: استخدمت المحاكاة PresenceTracker المستخدم في المراقبة الحية؛ لكنها لا تمثل قياساً لأداء الشبكة أو اتصالاً فعلياً بـ The Dude.")
    }
}

object NetworkLifecycleSimulator {
    private const val MAX_EVIDENCE_AGE_MS = 5 * 60_000L
    private val policy = MonitorPolicy(missesToSuspect = 1, missesToOffline = 2, graceMs = 0L, passiveOnlyGraceFactor = 1.0)

    fun run(startAtMillis: Long = 1_800_000_000_000L): LifecycleSimulationReport {
        var now = startAtMillis
        val events = ArrayList<LifecycleEvent>()
        val devices = linkedMapOf<String, LifecycleDevice>()
        val presence = linkedMapOf<String, PresenceRecord>()
        val unavailable = linkedSetOf<String>()
        val seenEventIds = hashSetOf<String>()
        var staleRejected = 0
        var duplicateRejected = 0
        var identityReviews = 0

        fun emit(type: LifecycleEventType, id: String? = null, source: String? = null, detail: String) {
            events += LifecycleEvent(now, type, id, source, detail)
        }

        fun applyPresence(deviceId: String, present: Boolean, ip: String?, valid: Boolean, source: String) {
            val result = PresenceTracker.step(
                prev = presence[deviceId],
                obs = Observation(deviceId, present, ip, activeChannel = true),
                snapshotValid = valid,
                afterGap = false,
                now = now,
                policy = policy
            )
            presence[deviceId] = result.record
            result.events.forEach { event ->
                when (event) {
                    is PresenceEvent.WentOffline -> emit(LifecycleEventType.DEVICE_OFFLINE, deviceId, source,
                        "PresenceTracker confirmed offline after valid consecutive misses")
                    is PresenceEvent.CameBack -> emit(LifecycleEventType.DEVICE_RECOVERED, deviceId, source,
                        "PresenceTracker accepted fresh presence after outage")
                    is PresenceEvent.BecameUnstable -> emit(LifecycleEventType.MISSED_OBSERVATION, deviceId, source,
                        "flapping detected: ${event.transitions} transitions")
                }
            }
            val record = result.record
            val old = devices[deviceId]
            if (old != null) devices[deviceId] = old.copy(
                online = record.state != PresenceState.OFFLINE,
                missedObservations = record.consecutiveMisses,
                lastSeenAt = record.lastSeenAt,
                ip = record.lastIp ?: old.ip
            )
        }

        fun evidence(eventId: String, observedAt: Long, deviceId: String, mac: String, ip: String, source: String) {
            if (eventId in seenEventIds) {
                duplicateRejected++
                emit(LifecycleEventType.DUPLICATE_IGNORED, deviceId, source, "replayed event $eventId")
                return
            }
            seenEventIds += eventId
            if (now - observedAt > MAX_EVIDENCE_AGE_MS || observedAt > now + 60_000L) {
                staleRejected++
                emit(LifecycleEventType.STALE_EVIDENCE_IGNORED, deviceId, source, "outside freshness window")
                return
            }
            if (source in unavailable) {
                applyPresence(deviceId, present = false, ip = ip, valid = false, source = source)
                emit(LifecycleEventType.MISSED_OBSERVATION, deviceId, source, "source unavailable; PresenceTracker received invalid snapshot")
                return
            }
            val old = devices[deviceId]
            if (old == null) {
                applyPresence(deviceId, present = true, ip = ip, valid = true, source = source)
                val record = presence.getValue(deviceId)
                devices[deviceId] = LifecycleDevice(deviceId, mac, ip, true, record.consecutiveMisses, record.lastSeenAt)
                emit(LifecycleEventType.DEVICE_DISCOVERED, deviceId, source, "first valid evidence")
                return
            }
            if (old.mac != mac) {
                identityReviews++
                applyPresence(deviceId, present = true, ip = ip, valid = true, source = source)
                devices[deviceId] = devices.getValue(deviceId).copy(ip = ip)
                emit(LifecycleEventType.MAC_CHANGED_REVIEW, deviceId, source, "MAC changed; identity merge blocked pending review")
            } else {
                val wasOffline = presence[deviceId]?.state == PresenceState.OFFLINE
                if (old.ip != ip) emit(LifecycleEventType.IP_CHANGED, deviceId, source, "${old.ip} -> $ip; identity retained by MAC")
                applyPresence(deviceId, present = true, ip = ip, valid = true, source = source)
                if (wasOffline) Unit // DEVICE_RECOVERED was emitted by PresenceTracker above.
                devices[deviceId] = devices.getValue(deviceId).copy(ip = ip)
            }
        }

        evidence("e1", now, "edge-ap-1", "18:FD:74:00:00:01", "10.88.0.2", "neighbor")
        evidence("e2", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.20", "arp")
        evidence("e2", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.20", "arp")

        now += 60_000L
        unavailable += "arp"
        emit(LifecycleEventType.SOURCE_DOWN, source = "arp", detail = "source health changed to unavailable")
        evidence("e3", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.20", "arp")
        evidence("e4", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.20", "neighbor")

        now += 60_000L
        unavailable -= "arp"
        emit(LifecycleEventType.SOURCE_RECOVERED, source = "arp", detail = "source recovered; baseline refresh required")
        evidence("e5", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.21", "arp")

        now += 60_000L
        evidence("e6", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.21", "arp")
        evidence("e7", now - 20 * 60_000L, "client-1", "02:A0:B0:00:00:01", "10.88.0.21", "arp")
        evidence("e8", now, "edge-ap-1", "18:FD:74:00:00:99", "10.88.0.2", "neighbor")

        now += 60_000L
        applyPresence("client-1", present = false, ip = "10.88.0.21", valid = true, source = "arp")
        emit(LifecycleEventType.MISSED_OBSERVATION, "client-1", "arp", "valid complete snapshot miss 1/2")
        now += 60_000L
        applyPresence("client-1", present = false, ip = "10.88.0.21", valid = true, source = "arp")

        now += 60_000L
        evidence("e9", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.22", "arp")

        return LifecycleSimulationReport(
            events = events,
            devices = devices.values.toList(),
            unavailableSources = unavailable,
            staleEvidenceRejected = staleRejected,
            duplicateEvidenceRejected = duplicateRejected,
            identityChangesAwaitingReview = identityReviews
        )
    }
}
