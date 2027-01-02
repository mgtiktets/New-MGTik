package ps.mgtik.hotspot.discovery.id

/**
 * مصدر الدليل وموثوقيته الأساسية (تُستعمل في محرك الثقة؛ ليست أرقاماً عشوائية بل قاعدة موثّقة):
 *  - [selfAnnounced]: الجهاز يعلن عن نفسه (Neighbor/SNMP/SSDP) أو المستخدم أكّد ⇒ يصلح لـ «مؤكد».
 *  - غير ذلك (OUI/HTTP/mDNS/DHCP/قاعدة) استنتاجي: أقصى مستوى له «عالية».
 */
enum class EvSource(val reliability: Double, val selfAnnounced: Boolean) {
    USER(1.0, true),
    NEIGHBOR(0.90, true),   // MNDP/CDP/LLDP عبر /ip neighbor
    SNMP(0.90, true),
    SSDP(0.85, true),
    OUI(0.80, false),       // صاحب كتلة العناوين، لا بالضرورة مصنّع الجهاز النهائي
    MDNS(0.60, false),
    HTTP(0.50, false),
    EXTERNAL(0.40, false),  // بحث خارجي بـ OUI فقط: غير موثّق، لا يعلو على IEEE ولا يؤكد شيئاً
    DHCP(0.40, false),      // Hostname يضعه المستخدم/النظام؛ لا خيارات DHCP كاملة في RouterOS 6
    RULE(1.0, false)        // تصنيف مشتق؛ قوته في strength لكل دليل
}

enum class Field { VENDOR, MODEL, KIND, HOSTNAME, FIRMWARE, SERVICES }

/** DIRECT: القيمة كما أعلنها المصدر. INFERRED: استنتاج من نمط. UNAVAILABLE: حاولنا ولم تتوفر. */
enum class FactStatus(val factor: Double) { DIRECT(1.0), INFERRED(0.6), UNAVAILABLE(0.0) }

data class Fact(
    val field: Field,
    val value: String?,
    val status: FactStatus,
    val source: EvSource,
    /** قوة إضافية (0..1): للتصنيف المشتق = درجة القاعدة؛ 1 للبقية. */
    val strength: Double = 1.0,
    val observedAtMillis: Long = 0L,
    /** القيمة الخام/ملاحظة (مثل sysDescr كاملاً) للعرض. */
    val raw: String? = null
)

/** نتيجة محاولة: التمييز المطلوب بين انتهاء المهلة وعدم الدعم والحجب ورفض المصادقة. */
enum class Outcome { SUCCESS, TIMEOUT, NOT_SUPPORTED, BLOCKED, AUTH_REJECTED, SKIPPED, ERROR }

data class ProbeResult(
    val protocol: String,
    val source: EvSource,
    val outcome: Outcome,
    val facts: List<Fact> = emptyList(),
    val detail: String? = null,
    val durationMs: Long = 0L
)

/** هدف محاولة: العنوان فقط + منافذ قابلة للتجاوز (للاختبار) + بيانات اعتماد **قدّمها المستخدم** إن وُجدت (لا تخمين). */
/** Ephemeral SNMPv3 authPriv credentials. Never persisted or included in diagnostics/log output. */
data class SnmpV3Credentials(
    val username: String,
    val authPassphrase: String,
    val privacyPassphrase: String
) {
    val valid: Boolean get() = username.isNotBlank() && username.length <= 32 &&
        authPassphrase.length >= 8 && privacyPassphrase.length >= 8
}

data class ProbeTarget(
    val ip: String,
    val timeoutMs: Int = 3_000,
    val snmpCommunity: String? = null,
    val snmpPort: Int = 161,
    val ssdpPort: Int = 1900,
    val mdnsPort: Int = 5353,
    val httpPort: Int = 80,
    /** منافذ الإدارة المعروفة لفحص «مفتوح/مغلق» فقط (اتصال TCP بلا إرسال بيانات). */
    val managementPorts: List<Int> = listOf(80, 443, 8080, 8291),
    val portTimeoutMs: Int = 1_500,
    val snmpV3Credentials: SnmpV3Credentials? = null
)

/** وحدة تعرّف قابلة للإضافة/التعطيل دون المساس بغيرها. blocking (مهلة مقبس)؛ المنسّق يشغّلها خارج الخيط الرئيسي. */
interface IdentificationProbe {
    val protocol: String
    fun probe(target: ProbeTarget): ProbeResult
}

/** شكل مشترك لتنفيذ آمن: أي استثناء داخل الوحدة يصير ERROR لهذه الوحدة فقط. */
internal inline fun guarded(protocol: String, source: EvSource, block: () -> ProbeResult): ProbeResult {
    val t0 = System.nanoTime()
    val r = try { block() } catch (e: Exception) {
        ProbeResult(protocol, source, Outcome.ERROR, detail = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
    }
    return r.copy(durationMs = (System.nanoTime() - t0) / 1_000_000)
}
