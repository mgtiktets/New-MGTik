package ps.mgtik.hotspot.domain.network

enum class HistoryFilter { ALL, WAN, INTERFACES, DEVICES, CHECKS }

object NetHistory {
    /** فئة الحدث حسب رمز النوع المخزن. */
    fun category(kind: String): HistoryFilter = when (kind) {
        "WAN_STATE", "AUTO_HEAL", "EXT_IP" -> HistoryFilter.WAN
        "DEVICE_NEW", "DEVICE_IP", "LAN_ACTION" -> HistoryFilter.DEVICES
        "DNS_FAIL", "SPEED_TEST" -> HistoryFilter.CHECKS
        else -> HistoryFilter.INTERFACES
    }

    fun matches(kind: String, filter: HistoryFilter) = filter == HistoryFilter.ALL || category(kind) == filter
}
