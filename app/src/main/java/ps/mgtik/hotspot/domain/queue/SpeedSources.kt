package ps.mgtik.hotspot.domain.queue

/** تقرير قراءة فقط يشرح علاقة الجلسة النشطة بطوابير Simple Queue. */
object SpeedSources {
    enum class Policy(val title: String) {
        DOUBLE("حد مكرر: طابور ديناميكي وآخر ثابت"),
        DYNAMIC("طابور ديناميكي"),
        STATIC("طابور ثابت"),
        GROUP("طابور مجموعة فقط"),
        NONE("لا يوجد طابور Simple")
    }

    data class Subscriber(
        val user: String,
        val pppoe: Boolean,
        val radius: Boolean,
        val address: String,
        val policy: Policy,
        /** أسماء الطوابير المطابقة مباشرةً للجلسة، لأغراض التفسير والتدقيق. */
        val matchedQueues: List<String> = emptyList(),
        /** أسماء الطوابير الثابتة الأوسع التي تشمل عنوان الجلسة. */
        val groupQueues: List<String> = emptyList()
    )

    fun analyze(
        hotspot: List<Map<String, String>>,
        ppp: List<Map<String, String>>,
        simple: List<Map<String, String>>
    ): List<Subscriber> {
        val enabled = simple.filterNot { it.isDisabled() }

        fun of(row: Map<String, String>, pppoe: Boolean): Subscriber {
            val user = row[if (pppoe) "name" else "user"].orEmpty()
            val address = row["address"].orEmpty().substringBefore('/')
            val iface = "<${if (pppoe) "pppoe" else "hotspot"}-$user>"

            val direct = enabled.filter { queue ->
                queue["name"] == iface || queue.targets().any { target ->
                    target == iface || (address.isNotBlank() && target.isHost() && contains(target, address))
                }
            }
            val dynamic = direct.any { it.isDynamic() }
            val static = direct.any { !it.isDynamic() }
            val groups = if (address.isBlank()) emptyList() else enabled.filter { queue ->
                !queue.isDynamic() && queue !in direct &&
                    queue.targets().any { target -> contains(target, address) }
            }

            val policy = when {
                dynamic && static -> Policy.DOUBLE
                dynamic -> Policy.DYNAMIC
                static -> Policy.STATIC
                groups.isNotEmpty() -> Policy.GROUP
                else -> Policy.NONE
            }

            return Subscriber(
                user = user,
                pppoe = pppoe,
                radius = row["radius"].isTrue(),
                address = row["address"].orEmpty(),
                policy = policy,
                matchedQueues = direct.mapNotNull { it["name"]?.takeIf(String::isNotBlank) },
                groupQueues = groups.mapNotNull { it["name"]?.takeIf(String::isNotBlank) }
            )
        }

        return hotspot.map { of(it, false) } +
            ppp.filter { it["service"].equals("pppoe", ignoreCase = true) }.map { of(it, true) }
    }

    private fun Map<String, String>.targets(): List<String> =
        this["target"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** المطابقة المباشرة لمضيف واحد فقط؛ الشبكات الأوسع تُصنَّف طوابير مجموعة. */
    private fun String.isHost(): Boolean = '/' !in this || substringAfter('/').trim() == "32"

    private fun Map<String, String>.isDisabled(): Boolean =
        this["disabled"].isTrue()

    private fun Map<String, String>.isDynamic(): Boolean =
        this["dynamic"].isTrue()

    private fun String?.isTrue(): Boolean =
        this.equals("true", ignoreCase = true) || this.equals("yes", ignoreCase = true)

    /** يدعم عنوان مضيف منفرداً أو CIDR، مع إزالة الفراغات والتحقق من صحة IPv4. */
    private fun contains(subnet: String, address: String): Boolean {
        fun ip(value: String): Long? {
            val parts = value.trim().split('.').map { it.toIntOrNull() ?: return null }
            if (parts.size != 4 || parts.any { it !in 0..255 }) return null
            return parts.fold(0L) { result, octet -> (result shl 8) or octet.toLong() }
        }

        val network = subnet.trim().substringBefore('/')
        val prefix = if ('/' in subnet) {
            subnet.substringAfter('/').trim().toIntOrNull() ?: return false
        } else 32
        if (prefix !in 0..32) return false

        val networkAddress = ip(network) ?: return false
        val hostAddress = ip(address) ?: return false
        return (networkAddress shr (32 - prefix)) == (hostAddress shr (32 - prefix))
    }
}
