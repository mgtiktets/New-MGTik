package ps.mgtik.hotspot.domain.network

/** يبني خطة دمج موزون جديدة لـ RouterOS v6 للمعاينة فقط؛ لا ينفّذ شيئاً على الراوتر. */
object BalanceBuilder {
    const val TAG = "MGTIK-BAL"
    private const val MAX_SLOTS = 32

    enum class Method { PCC, NTH }
    data class Line(val iface: String, val gateway: String, val weight: Int)
    data class Cmd(val menu: String, val params: Map<String, String>)
    enum class Refusal { NEEDS_TWO_LINES, BAD_LINE, TOO_MANY_SLOTS, UNREADABLE_STATE, EXISTING_BALANCER, FASTTRACK_ENABLED, ROUTEROS_7 }
    sealed interface Result {
        data class Preview(val add: List<Cmd>) : Result
        data class Refused(val reason: Refusal) : Result
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    fun build(method: Method, lines: List<Line>, lan: String, lanSubnet: String, raw: NetRaw): Result {
        fun no(r: Refusal) = Result.Refused(r)
        if (lines.size < 2) return no(Refusal.NEEDS_TWO_LINES)
        if (lines.any { it.weight !in 1..1000 || it.gateway.isBlank() || it.iface == lan } ||
            lines.map { it.iface }.distinct().size != lines.size
        ) return no(Refusal.BAD_LINE)
        if (raw.unavailable.isNotEmpty()) return no(Refusal.UNREADABLE_STATE)
        // أوامر الخطة بصيغة v6؛ مسارات v7 تحمل routing-table وتحتاج /routing/table
        if (raw.routes.any { "routing-table" in it }) return no(Refusal.ROUTEROS_7)
        // لا نضيف توزيعاً فوق توزيع موجود ولا نستبدله
        if (raw.mangle.any { !it.flag("disabled") && (it.text("per-connection-classifier").isNotBlank() || it.text("nth").isNotBlank()) })
            return no(Refusal.EXISTING_BALANCER)
        if (raw.fasttrack.any { !it.flag("disabled") }) return no(Refusal.FASTTRACK_ENABLED)

        val g = lines.map { it.weight }.reduce(::gcd)
        val slots = lines.flatMap { line -> List(line.weight / g) { line } }
        if (slots.size > MAX_SLOTS) return no(Refusal.TOO_MANY_SLOTS)

        val out = mutableListOf<Cmd>()
        fun add(menu: String, vararg p: Pair<String, String>) {
            out += Cmd(menu, mapOf(*p) + ("comment" to "$TAG|${out.size}"))
        }
        fun mangle(vararg p: Pair<String, String>) = add("/ip/firewall/mangle", *p)
        fun conn(i: Int) = "mgtik_c$i"
        fun table(i: Int) = "mgtik_r$i"

        // الشبكة المحلية تخرج من سلسلة التوزيع قبل أي تعليم
        mangle("chain" to "prerouting", "action" to "accept", "in-interface" to lan, "dst-address" to lanSubnet)
        // الاتصالات الواردة من مزود تعود عبره
        lines.forEachIndexed { i, l ->
            mangle("chain" to "prerouting", "action" to "mark-connection", "in-interface" to l.iface,
                "connection-mark" to "no-mark", "new-connection-mark" to conn(i), "passthrough" to "yes")
        }
        slots.forEachIndexed { slot, line ->
            val match = when (method) {
                Method.PCC -> arrayOf("per-connection-classifier" to "both-addresses-and-ports:${slots.size}/$slot")
                // كل قاعدة لا ترى إلا ما تبقّى بعد سابقاتها، لذا يتناقص العدد
                Method.NTH -> arrayOf("connection-state" to "new", "nth" to "${slots.size - slot},1")
            }
            mangle("chain" to "prerouting", "action" to "mark-connection", "in-interface" to lan,
                "connection-mark" to "no-mark", "dst-address-type" to "!local",
                "new-connection-mark" to conn(lines.indexOf(line)), "passthrough" to "yes", *match)
        }
        lines.forEachIndexed { i, l ->
            mangle("chain" to "prerouting", "action" to "mark-routing", "in-interface" to lan,
                "connection-mark" to conn(i), "new-routing-mark" to table(i), "passthrough" to "no")
            mangle("chain" to "output", "action" to "mark-routing", "connection-mark" to conn(i),
                "new-routing-mark" to table(i), "passthrough" to "no")
            add("/ip/route", "dst-address" to "0.0.0.0/0", "gateway" to l.gateway, "routing-mark" to table(i),
                "distance" to "1", "check-gateway" to "ping")
            // احتياط: الخط التالي عند سقوط بوابة هذا الخط
            add("/ip/route", "dst-address" to "0.0.0.0/0", "gateway" to lines[(i + 1) % lines.size].gateway,
                "routing-mark" to table(i), "distance" to "2", "check-gateway" to "ping")
            // لا نكرر masquerade موجوداً على الواجهة نفسها
            if (raw.nat.none { !it.flag("disabled") && it.text("action") == "masquerade" && it.text("out-interface") == l.iface })
                add("/ip/firewall/nat", "chain" to "srcnat", "action" to "masquerade", "out-interface" to l.iface)
        }
        return Result.Preview(out)
    }
}
