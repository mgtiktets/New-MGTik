package ps.mgtik.hotspot.domain.walled

/** تطبيق مسموح قبل تسجيل الدخول. [domains] تشمل نطاقاتها الفرعية. [ports] بصيغة tcp:443. */
data class AllowedApp(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val domains: List<String>,
    val cidrs: List<String>,
    val ports: List<String>
)

data class WalledRule(val path: String, val attrs: Map<String, String>)

/**
 * ثلاث وسائل على الراوتر: walled-garden لأسماء المواقع، وwalled-garden ip بقائمة عناوين لكل تطبيق ومنافذه،
 * وسكربت يملأ القائمة من ذاكرة DNS للراوتر (مع تتبع CNAME). لم يُختبر على RouterOS 6.49.23.
 */
object AppAccess {
    const val TAG = "MGTIK_APPS"
    const val NAME = "mgtik-apps"
    const val GARDEN = "/ip/hotspot/walled-garden"
    const val GARDEN_IP = "/ip/hotspot/walled-garden/ip"
    const val ADDRESS = "/ip/firewall/address-list"
    val DEFAULT_PORTS = listOf("tcp:80", "tcp:443", "udp:443")

    private val DOMAIN = Regex("^([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z]{2,}$")
    private val CIDR = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)(/([89]|[12]\\d|3[0-2]))?$")
    /** نطاقات استضافة مشتركة: فتحها يمرر مواقع كثيرة مجاناً. */
    private val BROAD = setOf("google.com", "googleapis.com", "gstatic.com", "googleusercontent.com", "cloudflare.com",
        "cloudfront.net", "amazonaws.com", "akamai.net", "akamaiedge.net", "azureedge.net", "fastly.net")

    fun domain(text: String): String? = text.trim().lowercase()
        .removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("*.").removePrefix(".")
        .takeIf { DOMAIN.matches(it) }

    /** لا يقبل أوسع من /8. */
    fun cidr(text: String): String? = text.trim().takeIf { CIDR.matches(it) }

    /** الصيغة التي يخزنها الراوتر: أصفار لبتات المضيف وبلا /32، وإلا لا يجده السكربت فيضيفه ثانية ويتوقف. */
    fun canonical(cidr: String): String {
        val prefix = cidr.substringAfter('/', "32").toInt()
        val value = cidr.substringBefore('/').split('.').fold(0L) { acc, part -> acc * 256 + part.toInt() }
        val network = value and (0xFFFFFFFFL shl (32 - prefix))
        val address = listOf(24, 16, 8, 0).joinToString(".") { ((network shr it) and 255).toString() }
        return if (prefix == 32) address else "$address/$prefix"
    }

    fun port(text: String): String? {
        val t = text.trim().lowercase()
        val protocol = t.substringBefore(':', "")
        val number = t.substringAfter(':').toIntOrNull() ?: return null
        return if ((protocol == "tcp" || protocol == "udp") && number in 1..65535) "$protocol:$number" else null
    }

    fun isBroad(domain: String) = domain in BROAD

    fun isValid(app: AllowedApp) = app.name.isNotBlank() && (app.domains.isNotEmpty() || app.cidrs.isNotEmpty()) &&
        app.ports.isNotEmpty() && app.domains.all { domain(it) == it } && app.cidrs.all { cidr(it) == it } &&
        app.ports.all { port(it) == it }

    /** قوالب جاهزة تبدأ معطلة. عناوين Telegram من core.telegram.org/resources/cidr.txt. */
    val presets = listOf(
        AllowedApp("whatsapp", "WhatsApp", false, listOf("whatsapp.com", "whatsapp.net", "wa.me"), emptyList(),
            DEFAULT_PORTS + listOf("tcp:5222", "udp:3478")),
        AllowedApp("telegram", "Telegram", false, listOf("telegram.org", "t.me", "telegram.me"),
            listOf("91.108.4.0/22", "91.108.8.0/22", "91.108.12.0/22", "91.108.16.0/22", "91.108.20.0/22",
                "91.108.56.0/22", "91.105.192.0/23", "149.154.160.0/20", "185.76.151.0/24"),
            DEFAULT_PORTS + "tcp:5222"),
        AllowedApp("push", "إشعارات الهواتف", false, listOf("mtalk.google.com", "push.apple.com"), emptyList(),
            listOf("tcp:443", "tcp:5223", "tcp:5228"))
    )

    fun list(app: AllowedApp) = "$NAME-${app.id}"
    private fun comment(app: AllowedApp) = "$TAG:${app.id}"

    /** قواعد السماح للتطبيقات المفعّلة. */
    fun rules(apps: List<AllowedApp>): List<WalledRule> = apps.filter { it.enabled && isValid(it) }.flatMap { app ->
        val web = app.domains.flatMap { d ->
            listOf(d, "*.$d").map { WalledRule(GARDEN, mapOf("dst-host" to it, "action" to "allow", "comment" to comment(app))) }
        }
        val ip = app.ports.map { p ->
            WalledRule(GARDEN_IP, mapOf("action" to "accept", "dst-address-list" to list(app),
                "protocol" to p.substringBefore(':'), "dst-port" to p.substringAfter(':'), "comment" to comment(app)))
        }
        web + ip
    }

    /** سكربت الراوتر؛ سطر التوقيع يكشف أن القواعد المثبتة قديمة. */
    fun script(apps: List<AllowedApp>): String = buildString {
        appendLine("# rules ${rules(apps).hashCode()}")
        val active = apps.filter { it.enabled && isValid(it) }
        active.forEach { app ->
            val list = list(app)
            val add = { value: String ->
                ":do { /ip firewall address-list add list=\"$list\" address=$value timeout=1d comment=\"${comment(app)}\" } " +
                    "on-error={ :do { /ip firewall address-list set [find list=\"$list\" address=$value] timeout=1d } on-error={} }"
            }
            app.cidrs.map { canonical(it) }.distinct().forEach { cidr ->
                appendLine(":if ([:len [/ip firewall address-list find list=\"$list\" address=\"$cidr\"]] = 0) do={ " +
                    ":do { /ip firewall address-list add list=\"$list\" address=$cidr comment=\"${comment(app)}\" } on-error={} }")
            }
            app.domains.forEach { domain ->
                val match = "(^|\\\\.)" + domain.replace(".", "\\\\.") + "\\\$"
                appendLine(":foreach r in=[/ip dns cache all find where name~\"$match\"] do={")
                appendLine(":local type [/ip dns cache all get \$r type]")
                appendLine(":local data [/ip dns cache all get \$r data]")
                appendLine(":if (\$type = \"A\") do={ ${add("\$data")} }")
                // مستويان من CNAME: التطبيق يشير غالباً إلى اسم لدى شبكة توزيع
                appendLine(":if (\$type = \"CNAME\") do={")
                appendLine(":foreach s in=[/ip dns cache all find where name=\$data] do={")
                appendLine(":local v [/ip dns cache all get \$s data]")
                appendLine(":if ([/ip dns cache all get \$s type] = \"A\") do={ ${add("\$v")} }")
                appendLine(":if ([/ip dns cache all get \$s type] = \"CNAME\") do={")
                appendLine(":foreach q in=[/ip dns cache all find where name=\$v type=\"A\"] do={")
                appendLine(":local w [/ip dns cache all get \$q data]")
                appendLine(add("\$w"))
                appendLine("}")
                appendLine("}")
                appendLine("}")
                appendLine("}")
                appendLine("}")
            }
        }
    }

    // حقول مفصولة بـ | وقوائم بفاصلة؛ القيم المتحقق منها لا تحوي أياً منهما
    fun encode(app: AllowedApp) = listOf(
        app.id, app.name.replace('|', ' ').replace('\n', ' '), app.enabled.toString(),
        app.domains.joinToString(","), app.cidrs.joinToString(","), app.ports.joinToString(",")
    ).joinToString("|")

    fun decode(line: String): AllowedApp? {
        val p = line.split('|')
        if (p.size != 6 || !p[0].matches(Regex("[a-z0-9-]+"))) return null
        fun items(s: String) = s.split(',').filter { it.isNotEmpty() }
        return AllowedApp(p[0], p[1], p[2] == "true", items(p[3]), items(p[4]), items(p[5])).takeIf { isValid(it) }
    }
}
