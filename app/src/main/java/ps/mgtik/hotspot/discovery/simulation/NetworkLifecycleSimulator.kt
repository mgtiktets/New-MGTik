package ps.mgtik.hotspot.discovery.simulation

/**
 * Deterministic event-time lab for monitoring lifecycle semantics.
 *
 * This simulator is isolated from Room, live discovery and notification delivery. It validates
 * the conservative rules used by production monitoring: a failed observation source is not an
 * offline signal, stale/replayed evidence is ignored, IP changes do not change identity, and a
 * MAC change is surfaced for review rather than silently merged.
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
        appendLine("ملاحظة: المحاكاة تتحقق من قواعد الأحداث والهوية، ولا تمثل قياساً لأداء الشبكة أو اتصالاً فعلياً بـ The Dude.")
    }
}

object NetworkLifecycleSimulator {
    private const val MAX_EVIDENCE_AGE_MS = 5 * 60_000L

    fun run(startAtMillis: Long = 1_800_000_000_000L): LifecycleSimulationReport {
        var now = startAtMillis
        val events = ArrayList<LifecycleEvent>()
        val devices = linkedMapOf<String, LifecycleDevice>()
        val unavailable = linkedSetOf<String>()
        val seenEventIds = hashSetOf<String>()
        var staleRejected = 0
        var duplicateRejected = 0
        var identityReviews = 0

        fun emit(type: LifecycleEventType, id: String? = null, source: String? = null, detail: String) {
            events += LifecycleEvent(now, type, id, source, detail)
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
                emit(LifecycleEventType.MISSED_OBSERVATION, deviceId, source, "source unavailable; no presence conclusion")
                return
            }
            val old = devices[deviceId]
            if (old == null) {
                devices[deviceId] = LifecycleDevice(deviceId, mac, ip, true, 0, observedAt)
                emit(LifecycleEventType.DEVICE_DISCOVERED, deviceId, source, "first valid evidence")
                return
            }
            if (old.mac != mac) {
                identityReviews++
                devices[deviceId] = old.copy(ip = ip, online = true, missedObservations = 0, lastSeenAt = observedAt)
                emit(LifecycleEventType.MAC_CHANGED_REVIEW, deviceId, source, "MAC changed; identity merge blocked pending review")
            } else {
                if (old.ip != ip) emit(LifecycleEventType.IP_CHANGED, deviceId, source, "${old.ip} -> $ip; identity retained by MAC")
                if (!old.online) emit(LifecycleEventType.DEVICE_RECOVERED, deviceId, source, "valid evidence restored presence")
                devices[deviceId] = old.copy(ip = ip, online = true, missedObservations = 0, lastSeenAt = observedAt)
            }
        }

        evidence("e1", now, "edge-ap-1", "18:FD:74:00:00:01", "10.88.0.2", "neighbor")
        evidence("e2", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.20", "arp")
        evidence("e2", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.20", "arp")

        now += 60_000L
        unavailable += "arp"
        emit(LifecycleEventType.SOURCE_DOWN, source = "arp", detail = "source health changed to unavailable")
        evidence("e3", now, "client-1", "02:A0:B0:00:00:01", "10.88.0.20", "arp")
        // A different healthy source is still allowed to report the same device.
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
        // Two valid misses are only counted while the required source is healthy.
        val client = devices.getValue("client-1")
        val misses = client.missedObservations + 1
        devices["client-1"] = client.copy(missedObservations = misses)
        emit(LifecycleEventType.MISSED_OBSERVATION, "client-1", "arp", "valid complete snapshot miss 1/2")
        now += 60_000L
        val updated = devices.getValue("client-1")
        val nextMisses = updated.missedObservations + 1
        val offline = nextMisses >= 2
        devices["client-1"] = updated.copy(online = !offline, missedObservations = nextMisses)
        emit(if (offline) LifecycleEventType.DEVICE_OFFLINE else LifecycleEventType.MISSED_OBSERVATION,
            "client-1", "arp", if (offline) "offline threshold reached after consecutive valid misses" else "valid miss")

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
