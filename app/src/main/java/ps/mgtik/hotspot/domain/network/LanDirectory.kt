package ps.mgtik.hotspot.domain.network

/** جهاز محفوظ محلياً من قراءات سابقة. */
data class SavedDevice(val mac: String, val ip: String?, val name: String?, val firstSeenMs: Long, val lastSeenMs: Long)

/** صف في قائمة الأجهزة: ما يقرؤه الراوتر الآن مدموجاً بالمحفوظ. [onRouter] = false يعني أنه من الحفظ فقط. */
data class LanEntry(
    val device: LanDevice,
    val alias: String?,
    val onRouter: Boolean,
    val firstSeenMs: Long?,
    val lastSeenMs: Long?
) {
    val title: String get() = alias ?: device.name ?: device.ip ?: device.mac
}

enum class LanFilter { ALL, ONLINE, OFFLINE, BLOCKED }

enum class LeaseOp { MAKE_STATIC, BLOCK, UNBLOCK }

enum class LeaseRefusal { NO_LEASE, ALREADY, MANAGEMENT_UNKNOWN, MANAGEMENT_DEVICE, INFRASTRUCTURE }

object LanDirectory {
    fun merge(current: List<LanDevice>, saved: List<SavedDevice>, aliases: Map<String, String>): List<LanEntry> {
        val byMac = saved.associateBy { it.mac.uppercase() }
        val live = current.map { d ->
            val s = byMac[d.mac]
            LanEntry(d, aliases[d.mac], true, s?.firstSeenMs, s?.lastSeenMs)
        }
        val present = current.mapTo(HashSet()) { it.mac }
        val remembered = saved.filter { it.mac.uppercase() !in present }.map { s ->
            val mac = s.mac.uppercase()
            val random = mac.take(2).toIntOrNull(16)?.let { it and 2 != 0 } == true
            LanEntry(LanDevice(mac, s.ip, s.name, null, false, random), aliases[mac], false, s.firstSeenMs, s.lastSeenMs)
        }
        return (live + remembered).sortedWith(compareByDescending<LanEntry> { it.device.online }.thenBy { it.title.lowercase() })
    }

    fun filter(entries: List<LanEntry>, query: String, filter: LanFilter): List<LanEntry> {
        val q = query.trim().lowercase()
        return entries.filter { e ->
            val state = when (filter) {
                LanFilter.ALL -> true
                LanFilter.ONLINE -> e.device.online
                LanFilter.OFFLINE -> !e.device.online
                LanFilter.BLOCKED -> e.device.lease?.blocked == true
            }
            state && (q.isEmpty() || listOfNotNull(e.alias, e.device.name, e.device.ip, e.device.mac).any { q in it.lowercase() })
        }
    }

    /**
     * فحص أمان قبل أي تغيير على العقد. الحظر يُرفض إن تعذّر تحديد جهاز الإدارة، أو كان هو المستهدف،
     * أو كان الهدف معدّة شبكة. [managementAddresses]/[managementMacs] من جلسات API الفعّالة وARP.
     */
    fun check(device: LanDevice, op: LeaseOp, managementAddresses: Set<String>, managementMacs: Set<String>): LeaseRefusal? {
        val lease = device.lease ?: return LeaseRefusal.NO_LEASE
        return when (op) {
            LeaseOp.MAKE_STATIC -> if (lease.dynamic) null else LeaseRefusal.ALREADY
            LeaseOp.UNBLOCK -> if (lease.blocked) null else LeaseRefusal.ALREADY
            LeaseOp.BLOCK -> when {
                lease.blocked -> LeaseRefusal.ALREADY
                managementAddresses.isEmpty() -> LeaseRefusal.MANAGEMENT_UNKNOWN
                device.ip in managementAddresses || device.mac in managementMacs -> LeaseRefusal.MANAGEMENT_DEVICE
                device.infrastructure -> LeaseRefusal.INFRASTRUCTURE
                else -> null
            }
        }
    }
}
