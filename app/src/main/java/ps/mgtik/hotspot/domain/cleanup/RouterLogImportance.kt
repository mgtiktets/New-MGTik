package ps.mgtik.hotspot.domain.cleanup

/** سبب اعتبار سطر السجل مهماً. [NORMAL] وحده يخضع لقاعدة التنظيف المحلي. */
enum class RouterLogImportance {
    UNCLEAN_REBOOT, CRITICAL, ERROR, LINK_CHANGE, CONFIG_CHANGE, WARNING, NORMAL;

    companion object {
        private val configChange = Regex("""\b(changed|added|removed) by\b""")
        private val linkChange = Regex("""\blink (up|down)\b""")
        private val tunnelState = Regex("""\b(connected|disconnected|terminating)\b""")
        private val tunnelTopics = setOf("pppoe", "l2tp", "pptp", "sstp", "lte", "ovpn", "ppp")

        /** تصنيف نقي بالوسوم ونص الرسالة (إنجليزي كما يكتبه RouterOS). عند التعارض يغلب الأسبق في التعداد. */
        fun classify(topics: String, message: String): RouterLogImportance {
            val t = topics.split(',').map { it.trim().lowercase() }.toSet()
            val m = message.lowercase()
            return when {
                "without proper shutdown" in m -> UNCLEAN_REBOOT
                "critical" in t -> CRITICAL
                "error" in t -> ERROR
                linkChange.containsMatchIn(m) -> LINK_CHANGE
                // مستخدمو PPP العاديون يكثرون هذه السطور؛ تُعتمد فقط لواجهات الأنفاق (topics دون "account")
                t.any { it in tunnelTopics } && "account" !in t && tunnelState.containsMatchIn(m) -> LINK_CHANGE
                "system" in t && configChange.containsMatchIn(m) -> CONFIG_CHANGE
                "warning" in t -> WARNING
                else -> NORMAL
            }
        }
    }
}
