package ps.mgtik.hotspot.discovery.report

import ps.mgtik.hotspot.discovery.core.MergedDevice
import ps.mgtik.hotspot.discovery.id.*

/** الحقيقة المعروفة لجهاز (يدخلها المختبِر): تُقارَن بنتيجة المحرك ولا تدخل في التعرف أبداً. */
data class GroundTruth(val mac: String, val vendor: String? = null, val model: String? = null, val kind: DeviceKind? = null, val label: String? = null)

enum class Match { CORRECT, WRONG, NOT_IDENTIFIED, NO_TRUTH }

data class FieldVerdict(val value: String?, val level: Level, val conflict: Boolean, val evidence: List<String>, val match: Match)

data class DeviceVerdict(
    val key: String, val mac: String, val ip: String?, val label: String?,
    val discoveredBy: List<String>,
    val vendor: FieldVerdict, val model: FieldVerdict, val kind: FieldVerdict,
    val attempts: List<String>, val unknowns: List<String>, val next: List<String>
)

object AcceptanceReport {
    private fun cmp(value: String?, truth: String?, conflict: Boolean, canon: (String) -> String): Match = when {
        truth == null -> Match.NO_TRUTH
        value == null || conflict -> Match.NOT_IDENTIFIED
        canon(value) == canon(truth) -> Match.CORRECT
        else -> Match.WRONG
    }

    private fun evidenceFor(fa: FieldAssessment): List<String> =
        fa.candidates.flatMap { c -> c.facts.map { f -> "${f.source}:${f.status} «${f.value}»" + (f.raw?.let { " [$it]" } ?: "") + if (fa.candidates.size > 1) " ← مرشح ${c.value} (${"%.2f".format(c.score)})" else "" } }

    fun verdict(d: MergedDevice, r: IdentificationReport?, truth: GroundTruth?): DeviceVerdict {
        val a = r?.assessment
        fun fv(fa: FieldAssessment?, m: Match) = FieldVerdict(fa?.value, fa?.level ?: Level.UNKNOWN, fa?.conflict ?: false, fa?.let { evidenceFor(it) }.orEmpty(), m)
        val v = a?.vendor; val mo = a?.model; val k = a?.kind
        return DeviceVerdict(
            d.key, d.mac, d.primaryIp, truth?.label,
            d.sources.map { it.name },
            fv(v, cmp(v?.value, truth?.vendor, v?.conflict ?: false) { VendorNames.canonical(it) }),
            fv(mo, cmp(mo?.value, truth?.model, mo?.conflict ?: false) { it.trim().lowercase() }),
            fv(k, cmp(k?.value, truth?.kind?.name, k?.conflict ?: false) { it.trim().uppercase() }),
            r?.probes?.map { "${it.protocol}: ${it.outcome}" + (it.detail?.let { d2 -> " — $d2" } ?: "") }.orEmpty(),
            r?.explanation?.missing?.map { missingText(it) }.orEmpty(),
            r?.explanation?.next?.map { stepText(it) }.orEmpty()
        )
    }

    fun missingText(m: Missing) = when (m) {
        Missing.NO_HOSTNAME -> "لا يوجد Hostname"
        Missing.RANDOM_MAC -> "MAC محلي/عشوائي: لا OUI حقيقي"
        Missing.NO_MODEL_EVIDENCE -> "لا دليل مباشر على الموديل"
        Missing.SNMP_NOT_ATTEMPTED -> "SNMP لم يُحاوَل (لا community مقدَّمة)"
        Missing.SNMP_TIMEOUT -> "SNMP لم يردّ (غير مدعوم أو مرشَّح أو community خاطئة)"
        Missing.SSDP_SILENT -> "SSDP/UPnP لم يستجب"
        Missing.MDNS_SILENT -> "mDNS لم يستجب على الاستعلام أحادي الإرسال"
        Missing.HTTP_CLOSED -> "لا خدمة ويب على المنفذ المفحوص"
        Missing.HTTP_LOGIN_ONLY -> "واجهة الويب تطلب تسجيل دخول ولم تُحاوَل بيانات دخول"
        Missing.VENDOR_REGISTRY_ONLY -> "الشركة معروفة من IEEE فقط: لا تكفي لمعرفة النوع/الموديل"
        Missing.ALL_ATTEMPTS_FAILED -> "فشلت كل المحاولات المتاحة"
        Missing.VENDOR_CLASS_UNAVAILABLE -> "Vendor Class غير متاح في نظام مايكروتك 6"
    }

    fun stepText(s: Step) = when (s) {
        Step.PROVIDE_SNMP -> "أدخل SNMP community مصرَّحاً بها لهذا الجهاز وأعد المحاولة"
        Step.OPEN_ADMIN -> "افتح واجهة إدارة الجهاز لقراءة الموديل"
        Step.RETRY_LATER -> "أعد المحاولة لاحقاً حين يكون الجهاز نشطاً"
        Step.MANUAL_CLASSIFY -> "حدّد النوع يدوياً إن كنت تعرف الجهاز"
        Step.REVIEW_CONFLICT -> "راجع التعارض في الأدلة"
        Step.NONE -> "لا إجراء مقترح"
    }

    private fun mark(m: Match) = when (m) { Match.CORRECT -> "✅ صحيح"; Match.WRONG -> "❌ خاطئ"; Match.NOT_IDENTIFIED -> "⚪ لم يُحدَّد"; Match.NO_TRUTH -> "—" }
    private fun fieldLine(name: String, f: FieldVerdict) =
        "- **$name**: ${f.value ?: (if (f.conflict) "⚠ تعارض (لم يُختر)" else "غير محدد")} · الثقة ${f.level}" + (if (f.match != Match.NO_TRUTH) " · ${mark(f.match)}" else "")

    /** تقرير Markdown: نتيجة منفصلة لكل جهاز + ملخص. لا يدّعي شيئاً لم يُقِسه المحرك. */
    fun markdown(title: String, verdicts: List<DeviceVerdict>, header: List<String> = emptyList()): String = buildString {
        appendLine("# $title"); header.forEach { appendLine("- $it") }; appendLine()
        val withTruth = verdicts.filter { listOf(it.vendor, it.model, it.kind).any { f -> f.match != Match.NO_TRUTH } }
        appendLine("## الملخص"); appendLine("- الأجهزة المكتشفة: ${verdicts.size}")
        appendLine("- بشركة محددة: ${verdicts.count { it.vendor.value != null }} · بموديل: ${verdicts.count { it.model.value != null }} · بنوع: ${verdicts.count { it.kind.value != null }}")
        if (withTruth.isNotEmpty()) for ((n, sel) in listOf<Pair<String, (DeviceVerdict) -> FieldVerdict>>("الشركة" to { it.vendor }, "الموديل" to { it.model }, "النوع" to { it.kind })) {
            val ms = withTruth.map(sel).filter { it.match != Match.NO_TRUTH }
            appendLine("- دقة $n على ${ms.size} جهاز معروف: صحيح ${ms.count { it.match == Match.CORRECT }} · خاطئ ${ms.count { it.match == Match.WRONG }} · لم يُحدَّد ${ms.count { it.match == Match.NOT_IDENTIFIED }}")
        }
        appendLine()
        for (v in verdicts) {
            appendLine("## ${v.label ?: v.ip ?: v.mac}"); appendLine("- IP: ${v.ip ?: "—"} · MAC: ${v.mac}"); appendLine("- اكتُشف عبر: ${v.discoveredBy.joinToString("، ")}")
            appendLine(fieldLine("الشركة", v.vendor)); appendLine(fieldLine("الموديل", v.model)); appendLine(fieldLine("النوع", v.kind))
            val ev = (v.vendor.evidence + v.model.evidence + v.kind.evidence); if (ev.isNotEmpty()) { appendLine("- الأدلة:"); ev.forEach { appendLine("  - $it") } }
            if (v.attempts.isNotEmpty()) { appendLine("- المحاولات:"); v.attempts.forEach { appendLine("  - $it") } }
            if (v.unknowns.isNotEmpty()) { appendLine("- ما لم يُعرف ولماذا:"); v.unknowns.forEach { appendLine("  - $it") } }
            if (v.next.isNotEmpty()) { appendLine("- الخطوة التالية:"); v.next.forEach { appendLine("  - $it") } }
            appendLine()
        }
    }
}
