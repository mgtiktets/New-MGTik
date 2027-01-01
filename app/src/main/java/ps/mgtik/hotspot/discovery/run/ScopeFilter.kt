package ps.mgtik.hotspot.discovery.run

import ps.mgtik.hotspot.discovery.core.MergedDevice

enum class ScopeMode { FULL, RANGE, INTERFACE, UNKNOWN_ONLY, REFRESH }

/** نطاق الجولة: يحدّد **أي الأجهزة يُعاد تعريفها**؛ قراءة الراوتر تبقى واحدة مخزَّنة (لا استعلامات إضافية). */
data class DiscoveryScope(val mode: ScopeMode = ScopeMode.FULL, val cidr: String? = null, val iface: String? = null)

object ScopeFilter {
    private val CIDR = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})/(\d|[12]\d|3[0-2])$""")

    private fun ipToLong(ip: String): Long? {
        val p = ip.split(".").map { it.toIntOrNull() ?: return null }
        if (p.size != 4 || p.any { it !in 0..255 }) return null
        return p.fold(0L) { a, v -> a * 256 + v }
    }

    fun validCidr(s: String?): Boolean {
        val m = CIDR.matchEntire(s?.trim().orEmpty()) ?: return false
        return (1..4).all { m.groupValues[it].toInt() in 0..255 }
    }

    fun cidrContains(cidr: String, ip: String): Boolean {
        val m = CIDR.matchEntire(cidr.trim()) ?: return false
        val base = ipToLong("${m.groupValues[1]}.${m.groupValues[2]}.${m.groupValues[3]}.${m.groupValues[4]}") ?: return false
        val bits = m.groupValues[5].toInt()
        val addr = ipToLong(ip) ?: return false
        val mask = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        return (addr and mask) == (base and mask)
    }

    /**
     * يعيد الأجهزة المستهدفة بالتعريف وهل يُجبَر إعادة التعريف.
     *  UNKNOWN_ONLY: غير المعرَّفة/بلا نوع ولا موديل فقط (إعادة تعريف مجبَرة)؛ REFRESH: المعرَّفة فقط (مجبَرة)؛
     *  RANGE/INTERFACE: ضمن النطاق/الواجهة؛ FULL: الكل (مع تخطّي ما عُرّف حديثاً).
     */
    fun select(devices: List<MergedDevice>, scope: DiscoveryScope, needsWork: (MergedDevice) -> Boolean): Pair<List<MergedDevice>, Boolean> = when (scope.mode) {
        ScopeMode.FULL -> devices to false
        ScopeMode.RANGE -> devices.filter { d -> scope.cidr != null && d.ips.any { cidrContains(scope.cidr, it) } } to true
        ScopeMode.INTERFACE -> devices.filter { d -> scope.iface != null && (d.l3Interface == scope.iface || d.port == scope.iface) } to true
        ScopeMode.UNKNOWN_ONLY -> devices.filter(needsWork) to true
        ScopeMode.REFRESH -> devices.filterNot(needsWork) to true
    }
}
