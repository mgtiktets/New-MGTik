package ps.mgtik.hotspot.discovery.access

import ps.mgtik.hotspot.discovery.core.MacClass
import ps.mgtik.hotspot.discovery.id.DeviceKind
import ps.mgtik.hotspot.discovery.id.Fact
import ps.mgtik.hotspot.discovery.id.Level

enum class EndpointKind { HTTP_ADMIN, HTTPS_ADMIN, HTTP_ALT, WINBOX, USER_URL }

/** وسيلة وصول. [verified]=شوهد المنفذ مفتوحاً فعلاً؛ رابط المستخدم غير مُتحقَّق منه ويُعرض كذلك. */
data class Endpoint(val kind: EndpointKind, val host: String, val port: Int?, val url: String?, val verified: Boolean, val label: String)

object AccessOptions {
    /**
     * يبني وسائل الوصول من **منافذ شوهدت مفتوحة** (`tcp-open=`) + رابط يضعه المستخدم. لا افتراض لواجهة غير مثبتة.
     * WinBox (8291) تُعرض لأنها منفذ مفتوح فعلاً على الجهاز؛ تسميتها تعتمد على كون المنفذ 8291 (خدمة WinBox لدى MikroTik).
     */
    fun from(ip: String?, facts: List<Fact>, userUrl: String? = null): List<Endpoint> {
        val out = ArrayList<Endpoint>()
        if (ip != null) {
            val open = facts.mapNotNull { f -> f.value?.takeIf { it.startsWith("tcp-open=") }?.substringAfter('=')?.toIntOrNull() }.toSortedSet()
            for (p in open) when (p) {
                80 -> out += Endpoint(EndpointKind.HTTP_ADMIN, ip, 80, "http://$ip", true, "HTTP")
                443 -> out += Endpoint(EndpointKind.HTTPS_ADMIN, ip, 443, "https://$ip", true, "HTTPS")
                8080 -> out += Endpoint(EndpointKind.HTTP_ALT, ip, 8080, "http://$ip:8080", true, "HTTP :8080")
                8291 -> out += Endpoint(EndpointKind.WINBOX, ip, 8291, null, true, "WinBox")
            }
        }
        sanitizeUrl(userUrl)?.let { out += Endpoint(EndpointKind.USER_URL, ip ?: "", null, it, false, "URL") }
        return out
    }

    /** يقبل http/https فقط؛ يمنع intent: وjavascript: وfile: وما شابه. */
    fun sanitizeUrl(u: String?): String? {
        val s = u?.trim().orEmpty()
        if (s.isEmpty() || s.length > 300 || s.any { it.isWhitespace() }) return null
        val url = runCatching { java.net.URI(s) }.getOrNull() ?: return null
        return if ((url.scheme == "http" || url.scheme == "https") && !url.host.isNullOrBlank()) s else null
    }
}

data class AdoptionSettings(
    val autoRegister: Boolean = false,
    val minStableMs: Long = 10 * 60_000L,
    val kinds: Set<DeviceKind> = setOf(DeviceKind.ROUTER, DeviceKind.ACCESS_POINT, DeviceKind.SWITCH, DeviceKind.REPEATER, DeviceKind.NETWORK_CONTROLLER),
    val minKindLevel: Level = Level.MEDIUM
)

enum class AdoptionDecision { AUTO, SUGGEST, NOT_ELIGIBLE }

object AdoptionPolicy {
    /**
     * تسجيل تلقائي فقط لأجهزة **البنية** (راوتر/AP/سويتش/مقوّي/متحكم) ذات نوع موثوق (≥ MEDIUM) بلا تعارض وبـ MAC عام ثابت وحضور مستقر؛
     * وإلا تُقترح للاعتماد اليدوي. الهاتف/الحاسوب/MAC العشوائي لا يُسجَّل تلقائياً أبداً (هويته غير مستقرة).
     */
    fun decide(registered: Boolean, kind: DeviceKind?, kindLevel: Level, macClass: MacClass, hasConflict: Boolean, stableMs: Long, s: AdoptionSettings = AdoptionSettings()): AdoptionDecision {
        if (registered || kind == null || kind !in s.kinds || kindLevel.rank < s.minKindLevel.rank || macClass != MacClass.UNICAST_GLOBAL || hasConflict) return AdoptionDecision.NOT_ELIGIBLE
        return if (s.autoRegister && stableMs >= s.minStableMs) AdoptionDecision.AUTO else AdoptionDecision.SUGGEST
    }
}
