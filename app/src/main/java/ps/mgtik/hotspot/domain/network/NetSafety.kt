package ps.mgtik.hotspot.domain.network

object NetSafety {
    /** هل يُسقط تعطيل [iface] آخر طريق إنترنت عامل؟ يشمل PPPoE المحمول على الواجهة. */
    fun cutsLastInternet(snapshot: NetSnapshot, states: Map<String, WanState>, iface: String): Boolean {
        val carried = snapshot.raw.pppoeClients.filter { it.text("interface") == iface }.map { it.text("name") }
        val affected = carried.toSet() + iface
        if (snapshot.wans.none { it.iface in affected }) return false
        val usable = snapshot.interfaces.filter { it.running && !it.disabled }.map { it.name }.toSet()
        return snapshot.wans.none { it.iface !in affected && it.iface in usable && !NetAdvisor.isDown(states[it.iface]) }
    }

    /** فحص DNS من الهاتف له معنى فقط إن كان [host] عنوان الراوتر على واجهة ليست جهة مزود. */
    fun isLanAddress(snapshot: NetSnapshot, host: String): Boolean =
        snapshot.interfaces.any { it.role != IfRole.WAN && it.role != IfRole.WAN_CARRIER && it.name in addressOwners(snapshot, host) }

    private fun addressOwners(snapshot: NetSnapshot, host: String) =
        snapshot.raw.addresses.filter { it.text("address").substringBefore('/') == host }.map { it.text("interface") }.toSet()
}
