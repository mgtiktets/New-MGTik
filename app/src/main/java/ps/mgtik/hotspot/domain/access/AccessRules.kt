package ps.mgtik.hotspot.domain.access

/** NETWORK وFULL على طبقة 2 وIP؛ INTERNET وSERVICES على IP فقط. */
enum class BlockType { INTERNET, NETWORK, SERVICES, FULL }

enum class BlockRefusal { BAD_ADDRESS, MAC_REQUIRED, ROUTER_ITSELF, OPERATOR, OPERATOR_UNKNOWN, INFRASTRUCTURE, BAD_SERVICE, NO_SERVICE }

/** [mac] أو [ip]؛ المطابقة بالـ MAC متى توفر لأن العنوان يتغير. */
data class BlockTarget(val mac: String?, val ip: String?) {
    val key: String get() = mac ?: ip.orEmpty()
}

/** حقائق من الراوتر لحماية المشغل. */
data class Protected(
    val routerMacs: Set<String>,
    val routerIps: Set<String>,
    val operatorIps: Set<String>,
    val operatorMacs: Set<String>,
    val infrastructureMacs: Set<String>
)

data class RouterRule(val path: String, val attrs: Map<String, String>)

/** ما تقوله قواعد الراوتر نفسها؛ [expires] = 0 دائم، وإلا yyyyMMddHHmm بتوقيت الراوتر. */
data class ActiveBlock(val key: String, val type: BlockType, val expires: Long)

object AccessRules {
    const val TAG = "MGTIK_DAC"
    const val LOCAL_LIST = "mgtik-dac-local"
    const val FILTER = "/ip/firewall/filter"
    const val BRIDGE = "/interface/bridge/filter"
    const val BINDING = "/ip/hotspot/ip-binding"
    const val FILTER6 = "/ipv6/firewall/filter"
    val PATHS = listOf(FILTER, BRIDGE, BINDING, FILTER6)
    val LOCAL_NETWORKS6 = listOf("fc00::/7", "fe80::/10", "ff00::/8")
    val LOCAL_NETWORKS = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")

    private val MAC = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")
    private val IP = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")

    fun mac(text: String): String? = text.trim().uppercase().replace('-', ':').takeIf { MAC.matches(it) }
    fun ip(text: String): String? = text.trim().takeIf { IP.matches(it) }

    /** عنوان MAC عشوائي (بت الإدارة المحلية): قد يغيّره الجهاز فيتجاوز الحظر. */
    fun isRandomMac(mac: String) = mac.take(2).toIntOrNull(16)?.let { it and 2 != 0 } == true

    /** «tcp:443» أو «udp:53» أو عنوان/شبكة وجهة. */
    fun service(text: String): Map<String, String>? {
        val t = text.trim().lowercase()
        val protocol = t.substringBefore(':', "")
        if (protocol == "tcp" || protocol == "udp") {
            val port = t.substringAfter(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return mapOf("protocol" to protocol, "dst-port" to port.toString())
        }
        val prefix = t.substringAfter('/', "32").toIntOrNull()?.takeIf { it in 8..32 } ?: return null
        val address = ip(t.substringBefore('/')) ?: return null
        return mapOf("dst-address" to "$address/$prefix")
    }

    fun check(target: BlockTarget, type: BlockType, services: List<String>, p: Protected): BlockRefusal? {
        val mac = target.mac
        val ip = target.ip
        return when {
            mac == null && ip == null -> BlockRefusal.BAD_ADDRESS
            mac == null && (type == BlockType.NETWORK || type == BlockType.FULL) -> BlockRefusal.MAC_REQUIRED
            mac in p.routerMacs && mac != null || ip in p.routerIps && ip != null -> BlockRefusal.ROUTER_ITSELF
            // بلا معرفة جهاز الإدارة لا نحظر
            p.operatorIps.isEmpty() -> BlockRefusal.OPERATOR_UNKNOWN
            ip != null && ip in p.operatorIps || mac != null && mac in p.operatorMacs -> BlockRefusal.OPERATOR
            mac != null && mac in p.infrastructureMacs -> BlockRefusal.INFRASTRUCTURE
            type == BlockType.SERVICES && services.isEmpty() -> BlockRefusal.NO_SERVICE
            type == BlockType.SERVICES && services.any { service(it) == null } -> BlockRefusal.BAD_SERVICE
            else -> null
        }
    }

    fun comment(key: String, type: BlockType, expires: Long) = "$TAG|${type.name}|$key|${expires.toString().padStart(12, '0')}"

    fun parse(comment: String): ActiveBlock? {
        val parts = comment.split('|')
        if (parts.size != 4 || parts[0] != TAG) return null
        val type = BlockType.entries.firstOrNull { it.name == parts[1] } ?: return null
        return ActiveBlock(parts[2], type, parts[3].toLongOrNull() ?: return null)
    }

    fun rules(target: BlockTarget, type: BlockType, services: List<String>, expires: Long, ipv6: Boolean = false): List<RouterRule> {
        val tag = comment(target.key, type, expires)
        val match = target.mac?.let { "src-mac-address" to it } ?: ("src-address" to target.ip!!)
        fun filter(chain: String, extra: Map<String, String> = emptyMap()) =
            RouterRule(FILTER, mapOf("chain" to chain, match, "action" to "drop", "comment" to tag) + extra)
        fun bridge(chain: String) = RouterRule(BRIDGE, mapOf(
            "chain" to chain, "src-mac-address" to "${target.mac}/FF:FF:FF:FF:FF:FF", "action" to "drop", "comment" to tag
        ))
        val layer2 = { listOf(bridge("input"), bridge("forward"), filter("input"), filter("forward")) }
        val v4 = when (type) {
            BlockType.INTERNET -> listOf(filter("forward", mapOf("dst-address-list" to "!$LOCAL_LIST")))
            BlockType.SERVICES -> services.mapNotNull { service(it) }.map { filter("forward", it) }
            BlockType.NETWORK -> layer2()
            BlockType.FULL -> layer2() +
                RouterRule(BINDING, mapOf("mac-address" to target.mac!!, "type" to "blocked", "comment" to tag))
        }
        // IPv6 يطابق بالـ MAC فقط؛ وجهات IPv4 لا مقابل لها
        if (!ipv6 || target.mac == null) return v4
        return v4 + v4.filter { it.path == FILTER && "dst-address" !in it.attrs }.map { it.copy(path = FILTER6) }
    }

    /** لحظة الانتهاء بتوقيت الراوتر: من تاريخه ووقته (صيغة v6 أو v7) مع دقائق إضافية. */
    fun expiry(date: String, time: String, addMinutes: Long): Long? = runCatching {
        val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        val iso = date.length > 4 && date[4] == '-'
        val year = if (iso) date.substring(0, 4).toInt() else date.substring(7, 11).toInt()
        val month = if (iso) date.substring(5, 7).toInt() else months.indexOf(date.substring(0, 3).lowercase()) + 1
        val day = if (iso) date.substring(8, 10).toInt() else date.substring(4, 6).toInt()
        require(month in 1..12)
        val calendar = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, time.substring(0, 2).toInt(), time.substring(3, 5).toInt())
            add(java.util.Calendar.MINUTE, addMinutes.toInt())
        }
        stamp(calendar)
    }.getOrNull()

    /** نهاية يوم مكتوب YYYY-MM-DD؛ null = غير صالح. */
    fun endOfDay(text: String): Long? = runCatching {
        val format = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { isLenient = false }
        require(text.trim().length == 10)
        format.parse(text.trim())
        text.trim().replace("-", "").toLong() * 10_000 + 2359
    }.getOrNull()

    private fun stamp(c: java.util.Calendar) =
        c.get(java.util.Calendar.YEAR) * 100_000_000L + (c.get(java.util.Calendar.MONTH) + 1) * 1_000_000L +
            c.get(java.util.Calendar.DAY_OF_MONTH) * 10_000L + c.get(java.util.Calendar.HOUR_OF_DAY) * 100L + c.get(java.util.Calendar.MINUTE)

    const val EXPIRY_NAME = "mgtik-dac-expiry"

    /** يعمل على الراوتر كل دقيقة فيرفع الحظر المؤقت والتطبيق مغلق. يعتمد على صحة ساعة الراوتر (NTP). */
    fun expiryScript(ipv6: Boolean): String = buildString {
        appendLine(":local d [/system clock get date]")
        appendLine(":local t [/system clock get time]")
        appendLine(":local y; :local m; :local dd")
        appendLine(":if ([:pick \$d 4 5] = \"-\") do={")
        appendLine(":set y [:pick \$d 0 4]; :set m [:pick \$d 5 7]; :set dd [:pick \$d 8 10]")
        appendLine("} else={")
        appendLine(":set y [:pick \$d 7 11]; :set dd [:pick \$d 4 6]")
        appendLine(":set m (([:find \"janfebmaraprmayjunjulaugsepoctnovdec\" [:pick \$d 0 3]] / 3) + 1)")
        appendLine(":if (\$m < 10) do={ :set m (\"0\" . \$m) }")
        appendLine("}")
        appendLine(":local now [:tonum (\$y . \$m . \$dd . [:pick \$t 0 2] . [:pick \$t 3 5])]")
        // قائمة غير موجودة تُفشل السكربت كله، فلا تُذكر IPv6 إلا إن كانت مدعومة
        (listOf("/ip firewall filter", "/interface bridge filter", "/ip hotspot ip-binding") +
            listOfNotNull("/ipv6 firewall filter".takeIf { ipv6 })).forEach { menu ->
            appendLine(":foreach r in=[$menu find comment~\"^$TAG\"] do={")
            appendLine(":local c [$menu get \$r comment]")
            appendLine(":local s [:tonum [:pick \$c ([:len \$c] - 12) [:len \$c]]]")
            appendLine(":if ((\$s > 0) && (\$s <= \$now)) do={ $menu remove \$r }")
            appendLine("}")
        }
    }
}
