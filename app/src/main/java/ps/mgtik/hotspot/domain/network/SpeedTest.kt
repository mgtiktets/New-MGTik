package ps.mgtik.hotspot.domain.network

/** هوية مزود الإنترنت كما تعرفها خدمة خارجية من العنوان العام (تقديرية). */
data class IspIdentity(val ip: String, val isp: String?, val asn: Long?, val city: String?, val country: String?)

data class SiteTarget(val name: String, val host: String)

/** [sent] = 0 يعني أن الفحص تعذّر (غير معروف)، لا أن الموقع منقطع. */
data class SiteResult(val name: String, val sent: Int, val received: Int, val avgMs: Double?) {
    val lossPercent: Int? get() = if (sent == 0) null else (sent - received) * 100 / sent
}

enum class BalanceKind { NONE, PCC, NTH, MIXED }

/** طريقة توزيع الأحمال كما تظهر في قواعد mangle المفعّلة. [bySourceOnly]: PCC يصنّف بعنوان المصدر فقط. */
data class Balancing(val kind: BalanceKind, val bySourceOnly: Boolean = false)

object SpeedTestMath {
    val SITES = listOf(
        SiteTarget("Google", "google.com"),
        SiteTarget("YouTube", "youtube.com"),
        SiteTarget("Facebook", "facebook.com"),
        SiteTarget("WhatsApp", "web.whatsapp.com"),
        SiteTarget("Instagram", "instagram.com"),
        SiteTarget("TikTok", "tiktok.com"),
        SiteTarget("Cloudflare", "one.one.one.one")
    )

    fun balancing(mangle: List<Map<String, String>>): Balancing {
        val active = mangle.filter { it["disabled"] != "true" && it["disabled"] != "yes" }
        val pcc = active.mapNotNull { it["per-connection-classifier"]?.takeIf(String::isNotBlank) }
        val nth = active.any { !it["nth"].isNullOrBlank() }
        val kind = when {
            pcc.isNotEmpty() && nth -> BalanceKind.MIXED
            pcc.isNotEmpty() -> BalanceKind.PCC
            nth -> BalanceKind.NTH
            else -> BalanceKind.NONE
        }
        return Balancing(kind, kind == BalanceKind.PCC && pcc.all { it.substringBefore(':') == "src-address" })
    }

    /** اتصالات متوازية حتى يوزعها PCC/NTH على المنافذ؛ بلا توازن أو بمنفذ واحد يكفي اتصال واحد. */
    fun streams(kind: BalanceKind, wans: Int): Int = if (kind == BalanceKind.NONE || wans < 2) 1 else (wans * 4).coerceAtMost(12)

    private val PART = Regex("(\\d+)(ms|us|s)")

    /** زمن ping في نظام مايكروتك: "32ms" أو "4ms512us" أو "1s20ms". */
    fun pingMillis(text: String?): Double? {
        val parts = PART.findAll(text.orEmpty()).toList()
        if (parts.isEmpty()) return null
        return parts.sumOf {
            val v = it.groupValues[1].toDouble()
            when (it.groupValues[2]) { "s" -> v * 1000; "ms" -> v; else -> v / 1000 }
        }
    }

    fun summarize(name: String, replies: List<Double?>): SiteResult {
        val ok = replies.filterNotNull()
        return SiteResult(name, replies.size, ok.size, if (ok.isEmpty()) null else ok.average())
    }

    /** عنوان IPv4 عام يصلح للتعريف؛ الخاص وCGNAT لا يدلان على المزود. */
    fun isPublicIpv4(address: String): Boolean {
        val p = address.split('.').map { it.toIntOrNull() ?: return false }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        val (a, b) = p
        return !(a == 0 || a == 10 || a == 127 || a >= 224 || (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 100 && b in 64..127))
    }
}
