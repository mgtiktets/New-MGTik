package ps.mgtik.hotspot.domain.queue

object QueueTemplates {
    enum class Method(val title: String) { SINGLE("فردي"), PCQ("توزيع عادل PCQ"), SERVICES("هرمي: هوتسبوت وبرودباند"), QOS("أولويات QoS"), CONGESTION("إدارة الازدحام") }
    data class Item(val path: String, val attrs: Map<String, String>)
    data class Answers(
        val method: Method, val name: String, val target: String = "", val target2: String = "",
        val lan: String = "", val wan: String = "", val up: String, val down: String,
        val userUp: String = "", val userDown: String = "", val users: Int = 0
    )

    private fun kbps(v: String): Long {
        require(Regex("[1-9][0-9]{0,5}[kM]").matches(v)) { "صيغة السرعة: 512k أو 20M" }
        return v.dropLast(1).toLong() * if (v.endsWith("M")) 1000 else 1
    }

    private fun perUser(cap: String, total: String, users: Int) = when {
        cap.isNotBlank() -> cap.also { kbps(it) }
        users > 0 -> "${maxOf(kbps(total) / users, 64)}k"
        else -> "0"
    }

    fun build(a: Answers): List<Item> {
        val n = a.name
        require(n.isNotBlank()) { "أدخل اسماً" }
        kbps(a.up); kbps(a.down)
        fun type(dir: String, classifier: String, rate: String) =
            Item("/queue/type", mapOf("name" to "$n-$dir", "kind" to "pcq", "pcq-classifier" to classifier, "pcq-rate" to rate))
        if (a.method == Method.SINGLE || a.method == Method.PCQ) {
            require(a.target.isNotBlank()) { "أدخل عنوان الهدف" }
            val simple = mapOf("name" to n, "target" to a.target, "max-limit" to "${a.up}/${a.down}")
            if (a.method == Method.SINGLE) return listOf(Item("/queue/simple", simple))
            return listOf(
                type("up", "src-address", perUser(a.userUp, a.up, a.users)),
                type("down", "dst-address", perUser(a.userDown, a.down, a.users)),
                Item("/queue/simple", simple + ("queue" to "$n-up/$n-down"))
            )
        }
        require(a.lan.isNotBlank() && a.wan.isNotBlank()) { "أدخل منفذي LAN وWAN" }
        val out = mutableListOf<Item>()
        var rule = 0
        fun mark(mark: String, match: Map<String, String>) {
            out += Item("/ip/firewall/mangle", match + mapOf("chain" to "forward", "action" to "mark-packet",
                "new-packet-mark" to mark, "passthrough" to "no", "comment" to "mgtik:$n:${rule++}"))
        }
        // (الاسم، الأولوية، نسبة الضمان)
        val classes: List<Triple<String, Int, Int>>
        when (a.method) {
            Method.SERVICES -> {
                require(a.target.isNotBlank() && a.target2.isNotBlank()) { "أدخل شبكتي الهوتسبوت والبرودباند" }
                listOf("hotspot" to a.target, "broadband" to a.target2).forEach { (s, net) ->
                    mark("$n-$s", mapOf("src-address" to net))
                    mark("$n-$s", mapOf("dst-address" to net))
                }
                classes = listOf(Triple("hotspot", 8, 50), Triple("broadband", 8, 50))
            }
            Method.QOS -> {
                mark("$n-voice", mapOf("protocol" to "udp", "port" to "5060,5061,3478"))
                mark("$n-dns", mapOf("protocol" to "udp", "port" to "53"))
                mark("$n-web", mapOf("protocol" to "tcp", "port" to "80,443"))
                mark("$n-other", emptyMap())
                classes = listOf(Triple("voice", 1, 15), Triple("dns", 2, 5), Triple("web", 4, 50), Triple("other", 8, 30))
            }
            else -> {
                mark("$n-all", emptyMap())
                out += type("up", "src-address", "0")
                out += type("down", "dst-address", "0")
                classes = listOf(Triple("all", 8, 90))
            }
        }
        listOf(Triple("down", a.lan, a.down), Triple("up", a.wan, a.up)).forEach { (dir, iface, total) ->
            out += Item("/queue/tree", mapOf("name" to "$n-$dir-total", "parent" to iface, "max-limit" to total))
            classes.forEach { (c, priority, share) ->
                val leaf = mutableMapOf("name" to "$n-$dir-$c", "parent" to "$n-$dir-total", "packet-mark" to "$n-$c",
                    "priority" to "$priority", "limit-at" to "${kbps(total) * share / 100}k", "max-limit" to total)
                if (a.method == Method.CONGESTION) leaf["queue"] = "$n-$dir"
                out += Item("/queue/tree", leaf)
            }
        }
        return out
    }
}
