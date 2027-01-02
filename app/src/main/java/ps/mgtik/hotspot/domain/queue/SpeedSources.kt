package ps.mgtik.hotspot.domain.queue

/** تقرير للقراءة فقط: مصدر حساب كل متصل، والطوابير التي تحدد سرعته. */
object SpeedSources {
    enum class Policy(val title: String) {
        DOUBLE("حد مكرر: طابور ديناميكي وآخر ثابت"), DYNAMIC("طابور ديناميكي"),
        STATIC("طابور ثابت"), GROUP("طابور مجموعة فقط"), NONE("لا يوجد طابور Simple")
    }
    data class Subscriber(val user: String, val pppoe: Boolean, val radius: Boolean, val address: String, val policy: Policy)

    fun analyze(hotspot: List<Map<String, String>>, ppp: List<Map<String, String>>, simple: List<Map<String, String>>): List<Subscriber> {
        val on = simple.filter { it["disabled"] != "true" }
        fun of(row: Map<String, String>, pppoe: Boolean): Subscriber {
            val user = row[if (pppoe) "name" else "user"].orEmpty()
            val address = row["address"].orEmpty()
            val iface = "<${if (pppoe) "pppoe" else "hotspot"}-$user>"
            val own = on.filter { q ->
                q["name"] == iface || q["target"].orEmpty().split(',').any { it == iface || (address.isNotEmpty() && it == "$address/32") }
            }
            val dynamic = own.any { it["dynamic"] == "true" }
            val static = own.any { it["dynamic"] != "true" }
            val policy = when {
                dynamic && static -> Policy.DOUBLE
                dynamic -> Policy.DYNAMIC
                static -> Policy.STATIC
                on.any { q -> q["dynamic"] != "true" && q["target"].orEmpty().split(',').any { contains(it, address) } } -> Policy.GROUP
                else -> Policy.NONE
            }
            return Subscriber(user, pppoe, row["radius"] == "true", address, policy)
        }
        return hotspot.map { of(it, false) } + ppp.filter { it["service"] == "pppoe" }.map { of(it, true) }
    }

    private fun contains(subnet: String, address: String): Boolean {
        fun ip(s: String): Long? {
            val p = s.split('.').map { it.toIntOrNull() ?: return null }
            if (p.size != 4 || p.any { it !in 0..255 }) return null
            return p.fold(0L) { a, n -> (a shl 8) or n.toLong() }
        }
        val prefix = if ('/' in subnet) {
            subnet.substringAfter('/').toIntOrNull() ?: return false
        } else 32
        if (prefix !in 0..32) return false
        val a = ip(subnet.substringBefore('/')) ?: return false
        val b = ip(address) ?: return false
        return a shr (32 - prefix) == b shr (32 - prefix)
    }
}
