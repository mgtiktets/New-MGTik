package ps.mgtik.hotspot.discovery.id

import ps.mgtik.hotspot.discovery.core.MacClass

enum class Level(val rank: Int) { UNKNOWN(0), LOW(1), MEDIUM(2), HIGH(3), CONFIRMED(4) }

enum class Why { SELF_ANNOUNCED, MULTIPLE_AGREE, SINGLE_SOURCE, REGISTRY_ONLY, CONFLICT, STALE_EVIDENCE, NO_EVIDENCE }

data class Candidate(val value: String, val score: Double, val facts: List<Fact>)

/** تقييم حقل واحد؛ مستقل تماماً عن بقية الحقول (تأكيد الشركة لا يرفع ثقة الموديل). */
data class FieldAssessment(
    val field: Field,
    /** null عند التعارض (لا اختيار اعتباطي) أو انعدام الدليل. */
    val value: String?,
    val level: Level,
    val score: Double,
    val conflict: Boolean,
    val candidates: List<Candidate>,
    val why: List<Why>
)

data class IdentityAssessment(
    val vendor: FieldAssessment, val model: FieldAssessment, val kind: FieldAssessment, val hostname: FieldAssessment, val firmware: FieldAssessment
) {
    val all get() = listOf(vendor, model, kind, hostname, firmware)
    val hasConflict get() = all.any { it.conflict }
}

/** أسماء الشركات: توحيد الصيغ واللواحق وأسماء مستعارة معروفة، كي لا يُحسب «Routerboard.com» و«MikroTik» تعارضاً. */
object VendorNames {
    private val aliases = mapOf("routerboard" to "mikrotik", "mikrotikls" to "mikrotik", "tplink" to "tp-link", "netisystems" to "netis")
    private val suffix = Regex("\\b(inc|ltd|llc|co|corp|corporation|company|limited|gmbh|technologies|technology|systems|electronics|industries|telecommunications)\\b")
    fun canonical(name: String): String {
        var s = name.lowercase().replace(Regex("[.,()]"), " ").replace(Regex("\\bcom\\b"), " ")
        s = suffix.replace(s, " ").replace(Regex("\\s+"), " ").trim()
        val compact = s.replace(" ", "").replace("-", "")
        return aliases[compact] ?: s
    }
}

/**
 * Identity Confidence Engine — قواعد صريحة، لا أرقام عشوائية:
 *  وزن الدليل = موثوقية المصدر × عامل الحالة (DIRECT 1 / INFERRED 0.6؛ للقواعد 1) × قوة الدليل × عامل العمر.
 *  درجة القيمة = 1 − Π(1 − وزن) على أدلتها المستقلة (التوافق يرفع، ولا يتجاوز 1).
 *  المستوى: CONFIRMED = دليل مباشر من مصدر يعلن عن نفسه (Neighbor/SNMP/SSDP/المستخدم) بلا تعارض؛
 *           HIGH ≥ 0.80 · MEDIUM ≥ 0.50 · LOW ≥ 0.25 · وإلا UNKNOWN. لا استنتاج (OUI/HTTP/mDNS/DHCP/قاعدة) يصل CONFIRMED.
 *  التعارض (للشركة/الموديل/النوع): قيمتان مختلفتان ثانيتهما ≥ 0.40 وفارقهما < 0.30 ⇒ لا قيمة مختارة، المستوى ≤ LOW، وتُحفظ المرشحات.
 */
class ConfidenceEngine(private val nowMillis: () -> Long = System::currentTimeMillis) {
    private val conflictFields = setOf(Field.VENDOR, Field.MODEL, Field.KIND)

    fun assess(facts: List<Fact>): IdentityAssessment = IdentityAssessment(
        assessField(Field.VENDOR, facts), assessField(Field.MODEL, facts), assessField(Field.KIND, facts),
        assessField(Field.HOSTNAME, facts), assessField(Field.FIRMWARE, facts)
    )

    private fun ageFactor(f: Fact): Double {
        if (f.observedAtMillis <= 0L) return 1.0
        val days = (nowMillis() - f.observedAtMillis) / 86_400_000.0
        return when { days <= 7 -> 1.0; days <= 30 -> 0.85; days <= 90 -> 0.65; else -> 0.4 }
    }

    internal fun weight(f: Fact): Double = f.source.reliability * (if (f.source == EvSource.RULE) 1.0 else f.status.factor) * f.strength * ageFactor(f)

    private fun key(field: Field, v: String) = if (field == Field.VENDOR) VendorNames.canonical(v) else v.trim().lowercase()

    fun assessField(field: Field, all: List<Fact>): FieldAssessment {
        val usable = all.filter { it.field == field && it.status != FactStatus.UNAVAILABLE && !it.value.isNullOrBlank() }
        if (usable.isEmpty()) return FieldAssessment(field, null, Level.UNKNOWN, 0.0, false, emptyList(), listOf(Why.NO_EVIDENCE))
        val cands = usable.groupBy { key(field, it.value!!) }.map { (_, fs) ->
            val shown = fs.maxByOrNull { weight(it) }!!.value!!
            Candidate(shown, 1.0 - fs.fold(1.0) { a, f -> a * (1.0 - weight(f).coerceIn(0.0, 1.0)) }, fs)
        }.sortedByDescending { it.score }
        val top = cands[0]; val second = cands.getOrNull(1)
        val conflict = field in conflictFields && second != null && second.score >= 0.40 && top.score - second.score < 0.30
        val why = ArrayList<Why>()
        if (conflict) {
            why += Why.CONFLICT
            return FieldAssessment(field, null, if (top.score >= 0.25) Level.LOW else Level.UNKNOWN, top.score, true, cands, why)
        }
        val selfDirect = top.facts.any { it.status == FactStatus.DIRECT && it.source.selfAnnounced }
        val level = when {
            selfDirect -> Level.CONFIRMED
            top.score >= 0.80 -> Level.HIGH
            top.score >= 0.50 -> Level.MEDIUM
            top.score >= 0.25 -> Level.LOW
            else -> Level.UNKNOWN
        }
        if (selfDirect) why += Why.SELF_ANNOUNCED
        val sources = top.facts.map { it.source }.toSet()
        if (sources.size > 1) why += Why.MULTIPLE_AGREE else if (!selfDirect) why += if (sources.single() == EvSource.OUI) Why.REGISTRY_ONLY else Why.SINGLE_SOURCE
        if (top.facts.any { ageFactor(it) < 1.0 }) why += Why.STALE_EVIDENCE
        return FieldAssessment(field, top.value, level, top.score, false, cands, why)
    }
}

// ───────────── التفسير ─────────────

enum class Missing { NO_HOSTNAME, RANDOM_MAC, NO_MODEL_EVIDENCE, SNMP_NOT_ATTEMPTED, SNMP_TIMEOUT, SSDP_SILENT, MDNS_SILENT, HTTP_CLOSED, HTTP_LOGIN_ONLY, VENDOR_REGISTRY_ONLY, ALL_ATTEMPTS_FAILED, VENDOR_CLASS_UNAVAILABLE }
enum class Step { PROVIDE_SNMP, OPEN_ADMIN, RETRY_LATER, MANUAL_CLASSIFY, REVIEW_CONFLICT, NONE }

data class Explanation(val missing: List<Missing>, val next: List<Step>, val conflicts: List<Field>)

object Explainer {
    fun explain(a: IdentityAssessment, probes: List<ProbeResult>, mac: MacClass, hasHostname: Boolean): Explanation {
        val miss = LinkedHashSet<Missing>()
        fun p(proto: String) = probes.firstOrNull { it.protocol == proto }
        if (!hasHostname) miss += Missing.NO_HOSTNAME
        if (mac == MacClass.UNICAST_LOCAL) miss += Missing.RANDOM_MAC
        if (a.model.value == null) miss += Missing.NO_MODEL_EVIDENCE
        when (p("SNMP")?.outcome) { null, Outcome.SKIPPED -> miss += Missing.SNMP_NOT_ATTEMPTED; Outcome.TIMEOUT -> miss += Missing.SNMP_TIMEOUT; else -> Unit }
        if (p("SSDP")?.outcome.let { it == Outcome.TIMEOUT || it == Outcome.NOT_SUPPORTED }) miss += Missing.SSDP_SILENT
        if (p("mDNS")?.outcome.let { it == Outcome.TIMEOUT || it == Outcome.NOT_SUPPORTED }) miss += Missing.MDNS_SILENT
        val http = p("HTTP")?.outcome
        if (http == Outcome.NOT_SUPPORTED || http == Outcome.TIMEOUT) miss += Missing.HTTP_CLOSED
        if (http == Outcome.AUTH_REJECTED) miss += Missing.HTTP_LOGIN_ONLY
        if (a.vendor.why.contains(Why.REGISTRY_ONLY) && a.model.value == null) miss += Missing.VENDOR_REGISTRY_ONLY
        val attempted = probes.filter { it.outcome != Outcome.SKIPPED }
        if (attempted.isNotEmpty() && attempted.none { it.outcome == Outcome.SUCCESS } && a.kind.value == null) miss += Missing.ALL_ATTEMPTS_FAILED

        val conflicts = a.all.filter { it.conflict }.map { it.field }
        val next = ArrayList<Step>()
        if (conflicts.isNotEmpty()) next += Step.REVIEW_CONFLICT
        if (a.model.value == null) {
            if (Missing.SNMP_NOT_ATTEMPTED in miss) next += Step.PROVIDE_SNMP
            if (http == Outcome.SUCCESS || http == Outcome.AUTH_REJECTED) next += Step.OPEN_ADMIN
        }
        if (a.kind.value == null && conflicts.isEmpty()) next += Step.MANUAL_CLASSIFY
        if (next.isEmpty() && a.all.any { it.level.rank < Level.MEDIUM.rank && it.field != Field.HOSTNAME && it.field != Field.FIRMWARE }) next += Step.RETRY_LATER
        if (next.isEmpty()) next += Step.NONE
        return Explanation(miss.toList(), next.distinct(), conflicts)
    }
}
