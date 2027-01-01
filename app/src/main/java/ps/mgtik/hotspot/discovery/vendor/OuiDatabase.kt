package ps.mgtik.hotspot.discovery.vendor

import ps.mgtik.hotspot.discovery.core.Mac
import ps.mgtik.hotspot.discovery.core.MacClass
import java.io.Reader

/** سجلات IEEE لتخصيص العناوين: MA-L (24 بتّ) وMA-M (28) وMA-S (36؛ ويشمل IAB القديم). */
enum class OuiRegistry(val bits: Int, val hexLength: Int, val label: String) {
    MA_L(24, 6, "MA-L"), MA_M(28, 7, "MA-M"), MA_S(36, 9, "MA-S")
}

data class OuiEntry(val registry: OuiRegistry, val prefix: String, val organization: String)

/** نتيجة البحث المحلي. لا تعني أبداً «الشركة التي صنعت الجهاز النهائي»، بل صاحب كتلة العناوين المسجَّلة. */
sealed interface VendorLookup {
    data class Found(val organization: String, val registry: OuiRegistry, val prefix: String) : VendorLookup
    /** الكتلة موزّعة على مسجَّلين فرعيين (تعود لـ IEEE RA) ولم يُحمَّل ملف MA-M/MA-S الذي يحسمها. */
    data class SubBlockNotLoaded(val prefix: String) : VendorLookup
    /** عنوان عام لكن لا تخصيص له في القاعدة المحمَّلة. */
    data object NotAllocated : VendorLookup
    /** بتّ U/L: عنوان محلي/عشوائي، لا يُجرى له بحث (لا OUI حقيقي). */
    data object LocalAddress : VendorLookup
    /** جماعي أو بث أو صفري أو صيغة غير صالحة. */
    data object NotADeviceAddress : VendorLookup
    /** لا قاعدة محمَّلة. */
    data object DatabaseEmpty : VendorLookup
}

/** واجهة البحث المحلي: تنفّذها القاعدة التي في الذاكرة (اختبارات/صغيرة) والفهرس على القرص (الإنتاج). */
interface OuiLookup {
    fun lookup(mac: String?): VendorLookup
    val counts: Map<OuiRegistry, Int>
    val size: Int get() = counts.values.sum()
}

/** منطق المطابقة الموحّد (أطول مطابقة أولاً، رفض المحلي/الجماعي، الكتل المقسّمة) فوق أي مخزن. */
internal fun resolveOui(mac: String?, size: Int, get: (OuiRegistry, String) -> String?): VendorLookup {
    when (Mac.classify(mac)) {
        MacClass.INVALID, MacClass.MULTICAST -> return VendorLookup.NotADeviceAddress
        MacClass.UNICAST_LOCAL -> return VendorLookup.LocalAddress
        MacClass.UNICAST_GLOBAL -> Unit
    }
    if (size == 0) return VendorLookup.DatabaseEmpty
    val hex = Mac.hex(mac)!!
    for (reg in listOf(OuiRegistry.MA_S, OuiRegistry.MA_M, OuiRegistry.MA_L)) {
        val p = hex.substring(0, reg.hexLength)
        get(reg, p)?.let { org ->
            if (reg == OuiRegistry.MA_L && org.contains(OuiDatabase.IEEE_RA, ignoreCase = true)) return VendorLookup.SubBlockNotLoaded(p)
            return VendorLookup.Found(org, reg, p)
        }
    }
    return VendorLookup.NotAllocated
}

/** قاعدة IEEE في الذاكرة (للاختبارات وكمُنشئ للفهرس). الإنتاج يستعمل [OuiIndex] على القرص. */
class OuiDatabase private constructor(
    private val maps: Map<OuiRegistry, Map<String, String>>,
    val sourceLabel: String,
    val updatedAtMillis: Long?
) : OuiLookup {
    override val counts: Map<OuiRegistry, Int> = OuiRegistry.entries.associateWith { maps[it]?.size ?: 0 }
    val isEmpty: Boolean get() = size == 0

    override fun lookup(mac: String?): VendorLookup = resolveOui(mac, size) { reg, p -> maps[reg]?.get(p) }

    companion object {
        /** اسم مالك الكتل المقسّمة إلى MA-M/MA-S في ملف MA-L. */
        const val IEEE_RA = "IEEE Registration Authority"

        fun empty() = OuiDatabase(emptyMap(), "none", null)

        fun of(entries: Iterable<OuiEntry>, sourceLabel: String = "IEEE", updatedAtMillis: Long? = null): OuiDatabase {
            val m = OuiRegistry.entries.associateWith { HashMap<String, String>() }
            for (e in entries) m.getValue(e.registry)[e.prefix.uppercase()] = e.organization
            return OuiDatabase(m, sourceLabel, updatedAtMillis)
        }
    }
}

/**
 * قارئ ملفات IEEE CSV (`oui.csv` وmam.csv وoui36.csv وiab.csv): `Registry,Assignment,Organization Name,Organization Address`.
 * يدعم الاقتباس والاقتباس المزدوج وCRLF وBOM وحقولاً متعددة الأسطر. صفوف CID وأي سجل آخر تُتخطّى؛ والصف التالف يُعدّ ولا يوقف القراءة.
 */
object IeeeCsv {
    data class Parsed(val entries: List<OuiEntry>, val skipped: Int)

    fun parse(reader: Reader): Parsed {
        val entries = ArrayList<OuiEntry>()
        var skipped = 0
        val row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var first = true
        var pendingQuote = false
        var rowHasData = false

        fun endField() { row += field.toString(); field.setLength(0) }
        fun endRow() {
            endField()
            if (rowHasData) {
                val reg = row.getOrNull(0)?.trim()
                val assign = row.getOrNull(1)?.trim()?.uppercase()
                val org = row.getOrNull(2)?.trim()
                val registry = when (reg) { "MA-L" -> OuiRegistry.MA_L; "MA-M" -> OuiRegistry.MA_M; "MA-S", "IAB" -> OuiRegistry.MA_S; else -> null }
                when {
                    reg == "Registry" || reg == "CID" -> Unit
                    registry == null -> skipped++
                    assign == null || org.isNullOrEmpty() || assign.length != registry.hexLength || !assign.all { it in '0'..'9' || it in 'A'..'F' } -> skipped++
                    else -> entries += OuiEntry(registry, assign, org)
                }
            }
            row.clear(); rowHasData = false
        }

        val buf = CharArray(8192)
        while (true) {
            val n = reader.read(buf)
            if (n < 0) break
            for (i in 0 until n) {
                var c = buf[i]
                if (first) { first = false; if (c == '\uFEFF') continue }
                if (pendingQuote) {
                    pendingQuote = false
                    if (c == '"') { field.append('"'); continue } else inQuotes = false
                }
                if (inQuotes) {
                    if (c == '"') pendingQuote = true else field.append(c)
                    continue
                }
                when (c) {
                    '"' -> { inQuotes = true; rowHasData = true }
                    ',' -> { endField(); rowHasData = true }
                    '\n' -> endRow()
                    '\r' -> Unit
                    else -> { field.append(c); rowHasData = true }
                }
            }
        }
        if (pendingQuote) inQuotes = false
        if (rowHasData || field.isNotEmpty() || row.isNotEmpty()) endRow()
        return Parsed(entries, skipped)
    }
}
