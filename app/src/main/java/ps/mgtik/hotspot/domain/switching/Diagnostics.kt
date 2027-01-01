package ps.mgtik.hotspot.domain.switching

/** جهاز أعلن عن نفسه (MNDP/LLDP/CDP). الإعلان لا يثبت أنه سويتش ولا أنه متصل مباشرة، ولا أننا نديره. */
data class NeighborDevice(
    val identity: String?,
    val platform: String?,
    val board: String?,
    val version: String?,
    val address: String?,
    val mac: String?,
    val port: String,
    /** لا يوفّره كل إصدار. */
    val discoveredBy: String?
) {
    val isMikroTik: Boolean get() = platform.equals("MikroTik", ignoreCase = true)
    val title: String get() = identity ?: mac ?: address ?: port
}

/** حدث أو حالة واحدة بصيغة موحّدة للتشخيص. */
data class Signal(val code: AlertCode, val confidence: Confidence, val subject: String, val detail: String, val atMs: Long)

data class Diagnosis(
    val code: AlertCode,
    val subject: String,
    val confidence: Confidence,
    val occurrences: Int,
    val firstAtMs: Long,
    val lastAtMs: Long,
    /** أحدث الأدلة أولاً. */
    val evidence: List<String>,
    val port: String?,
    /** أوامر قراءة فقط، تُنسخ إلى Terminal. */
    val commands: List<String>
)

object SwitchDiagnostics {
    const val WINDOW_MS = 24L * 60 * 60 * 1000
    private const val MAX_EVIDENCE = 5

    /** يجمع تكرارات المشكلة الواحدة خلال آخر 24 ساعة. المعلومات العامة (MAC جديد) ليست مشكلة. */
    fun diagnose(signals: List<Signal>, portNames: Set<String>, nowMs: Long): List<Diagnosis> =
        signals.filter { it.atMs >= nowMs - WINDOW_MS && it.code != AlertCode.MAC_NEW }
            .groupBy { it.code to it.subject }
            .map { (key, group) ->
                val (code, subject) = key
                val sorted = group.sortedByDescending { it.atMs }
                // انتقال MAC يحمل المنفذ في التفصيل "ether1 → ether2"، لا في الاسم
                val port = subject.takeIf { it in portNames }
                    ?: sorted.first().detail.substringAfter("→ ", "").trim().takeIf { it in portNames }
                Diagnosis(
                    code, subject, sorted.maxOf { it.confidence }, sorted.size,
                    sorted.last().atMs, sorted.first().atMs,
                    sorted.map { it.detail }.filter { it.isNotEmpty() }.distinct().take(MAX_EVIDENCE),
                    port, commands(code, subject, port)
                )
            }
            .sortedWith(compareByDescending<Diagnosis> { it.confidence }.thenByDescending { it.lastAtMs })

    private fun commands(code: AlertCode, subject: String, port: String?): List<String> {
        val monitor = port?.let { "/interface ethernet monitor ${quote(it)} once" }
        val stats = port?.let { "/interface ethernet print stats where name=${quote(it)}" }
        val hosts = port?.let { "/interface bridge host print where on-interface=${quote(it)}" }
        return when (code) {
            AlertCode.LOOP_PROTECT_TRIGGERED -> listOfNotNull(port?.let { "/interface ethernet print detail where name=${quote(it)}" }, hosts)
            AlertCode.LINK_FLAPPING, AlertCode.SPEED_DROPPED, AlertCode.LOW_SPEED -> listOfNotNull(monitor, stats)
            AlertCode.ERRORS_RISING -> listOfNotNull(stats, monitor)
            AlertCode.MAC_MOVED, AlertCode.MAC_NEW -> listOfNotNull("/interface bridge host print", hosts)
            AlertCode.ROOT_CHANGED, AlertCode.TOPOLOGY_CHANGED -> listOf("/interface bridge monitor ${quote(subject)} once", "/interface bridge port print")
            AlertCode.VLAN_NO_HW_OFFLOAD -> listOf("/interface bridge port print", "/interface bridge print detail")
        }
    }

    /** أسماء الواجهات قد تحوي مسافات أو رموزاً يفسّرها الطرفية. */
    private fun quote(name: String): String =
        if (name.all { it.isLetterOrDigit() || it == '-' || it == '_' }) name
        else "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
}
