package ps.mgtik.hotspot.domain.servicespackages

import java.net.InetAddress

/** تغيير مطلوب على خدمة؛ null = الخاصية لا تتغيّر. */
data class ServiceChange(
    val serviceName: String,
    val disabled: Boolean? = null,
    val port: Int? = null,
    val allowedFrom: List<String>? = null
)

/** سبب يمنع التنفيذ. */
enum class ChangeBlock {
    SERVICE_NOT_FOUND, NOTHING_TO_CHANGE, INVALID_PORT, PORT_IN_USE, INVALID_ADDRESS,
    /** التغيير قد يقطع اتصال التطبيق نفسه بالراوتر. */
    CUTS_APP_CONNECTION
}

/** أثر يجب أن يوافق عليه المستخدم قبل التنفيذ. */
enum class ChangeWarning {
    ENABLES_PLAINTEXT, NEEDS_CERTIFICATE, OPEN_TO_ANY_ADDRESS, ADDRESS_MAY_LOCK_OUT,
    CLIENTS_MUST_USE_NEW_PORT, DISABLES_REMOTE_MANAGEMENT, DISABLES_SERVICE, LAST_REMOTE_MANAGEMENT
}

data class ChangePlan(
    val change: ServiceChange,
    val before: RouterService?,
    val blocks: List<ChangeBlock>,
    val warnings: List<ChangeWarning>
) {
    val allowed: Boolean get() = blocks.isEmpty()
}

object ServiceRules {

    private val MANAGEMENT = setOf(ServiceKind.SSH, ServiceKind.TELNET, ServiceKind.WINBOX, ServiceKind.WWW, ServiceKind.WWW_SSL)

    fun risk(s: RouterService): RiskLevel = when {
        s.kind == ServiceKind.UNKNOWN -> RiskLevel.UNKNOWN
        s.disabled -> RiskLevel.LOW
        s.kind == ServiceKind.TELNET || s.kind == ServiceKind.FTP -> RiskLevel.HIGH
        !s.kind.encrypted -> if (s.allowedFrom.isEmpty()) RiskLevel.HIGH else RiskLevel.MEDIUM
        s.allowedFrom.isEmpty() -> RiskLevel.MEDIUM
        else -> RiskLevel.LOW
    }

    fun plan(change: ServiceChange, services: List<RouterService>, link: ActiveLink): ChangePlan {
        val s = services.firstOrNull { it.name == change.serviceName }
            ?: return ChangePlan(change, null, listOf(ChangeBlock.SERVICE_NOT_FOUND), emptyList())
        val disable = change.disabled?.takeIf { it != s.disabled }
        val port = change.port?.takeIf { it != s.port }
        val from = change.allowedFrom?.takeIf { normalized(it) != normalized(s.allowedFrom) }
        val blocks = mutableListOf<ChangeBlock>()
        val warnings = mutableListOf<ChangeWarning>()

        if (disable == null && port == null && from == null) blocks += ChangeBlock.NOTHING_TO_CHANGE
        if (port != null) {
            if (port !in 1..65535) blocks += ChangeBlock.INVALID_PORT
            else if (services.any { it.name != s.name && it.enabled && it.port == port && it.kind != ServiceKind.REVERSE_PROXY })
                blocks += ChangeBlock.PORT_IN_USE
        }
        if (from != null && from.any { !isAddressPrefix(it) }) blocks += ChangeBlock.INVALID_ADDRESS
        // الخدمة التي يمر عبرها التطبيق: لا تعطيل ولا تغيير منفذ ولا تقييد عناوين (لا نعرف عنوان الهاتف كما يراه الراوتر)
        if (s.name == link.serviceName && (disable == true || port != null || !from.isNullOrEmpty())) blocks += ChangeBlock.CUTS_APP_CONNECTION

        val enabledAfter = disable?.not() ?: s.enabled
        if (disable == false) {
            if (!s.kind.encrypted && s.kind != ServiceKind.UNKNOWN) warnings += ChangeWarning.ENABLES_PLAINTEXT
            if ((from ?: s.allowedFrom).isEmpty()) warnings += ChangeWarning.OPEN_TO_ANY_ADDRESS
        }
        if (disable == false && s.kind.needsCertificate && !s.hasCertificate) warnings += ChangeWarning.NEEDS_CERTIFICATE
        if (disable == true) {
            warnings += if (s.kind in MANAGEMENT) ChangeWarning.DISABLES_REMOTE_MANAGEMENT else ChangeWarning.DISABLES_SERVICE
            if (s.kind in MANAGEMENT && services.none { it.name != s.name && it.enabled && it.kind in MANAGEMENT })
                warnings += ChangeWarning.LAST_REMOTE_MANAGEMENT
        }
        if (port != null && enabledAfter) warnings += ChangeWarning.CLIENTS_MUST_USE_NEW_PORT
        if (from != null) {
            if (from.isNotEmpty()) warnings += ChangeWarning.ADDRESS_MAY_LOCK_OUT
            else if (enabledAfter && disable == null) warnings += ChangeWarning.OPEN_TO_ANY_ADDRESS
        }
        return ChangePlan(change.copy(disabled = disable, port = port, allowedFrom = from), s, blocks, warnings)
    }

    /** هل تطابق الحالة المقروءة بعد التنفيذ ما طُلب؟ */
    fun matches(change: ServiceChange, after: RouterService): Boolean =
        (change.disabled == null || after.disabled == change.disabled) &&
            (change.port == null || after.port == change.port) &&
            (change.allowedFrom == null || normalized(after.allowedFrom) == normalized(change.allowedFrom))

    fun isAddressPrefix(value: String): Boolean = canonical(value) != null

    private fun normalized(list: List<String>): Set<String> = list.map { canonical(it) ?: it.lowercase() }.toSet()

    private val IPV4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val IPV6_CHARS = Regex("""^[0-9a-fA-F:.]+$""")

    /** صيغة موحدة "عنوان الشبكة/الطول" (الراوتر يضيف /32 ونحوه)؛ null = ليس عنواناً صالحاً. */
    private fun canonical(value: String): String? {
        val parts = value.trim().split('/')
        if (parts.size > 2) return null
        val host = parts[0]
        val bytes: ByteArray = IPV4.matchEntire(host)?.let { m ->
            val octets = m.groupValues.drop(1).map { it.toInt() }
            if (octets.any { it > 255 }) return null
            ByteArray(4) { octets[it].toByte() }
        } ?: run {
            // وجود ":" يضمن أنه عنوان حرفي فلا يُجرى أي استعلام DNS
            if (':' !in host || !IPV6_CHARS.matches(host)) return null
            runCatching { InetAddress.getByName(host).address }.getOrNull() ?: return null
        }
        val max = bytes.size * 8
        val length = if (parts.size == 2) parts[1].toIntOrNull()?.takeIf { it in 0..max } ?: return null else max
        val masked = ByteArray(bytes.size) { i ->
            val bits = (length - i * 8).coerceIn(0, 8)
            (bytes[i].toInt() and (0xFF shl (8 - bits))).toByte()
        }
        return masked.joinToString(".") { (it.toInt() and 0xFF).toString() } + "/" + length
    }
}
