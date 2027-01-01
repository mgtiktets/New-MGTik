package ps.mgtik.hotspot.domain.usecase

/** نوع قيمة الحقل: يحدد قاعدة التحقق وطريقة التطبيع. */
enum class FieldKind { TEXT, SECRET, MULTILINE, TIME, TIME_OR_NONE, YES_NO, BYTES, MAC, IPV4, EMAIL, RATE, SHARED_USERS, NAME, PROFILE_REF }

/** سبب رفض قيمة حقل محلياً (قبل الإرسال للراوتر). */
enum class FieldProblem {
    REQUIRED, CANNOT_BE_EMPTY, DUPLICATE, NAME_INVALID, TIME_FORMAT, BYTES_FORMAT, MAC_FORMAT, IP_FORMAT,
    EMAIL_FORMAT, RATE_FORMAT, SHARED_RANGE, YES_NO, UNKNOWN_PROFILE
}

/** ما يُرسل إلى RouterOS عندما يُفرغ المستخدم حقلاً كان له قيمة. */
sealed interface ClearRule {
    /** الحقل النصي يقبل القيمة الفارغة لمسحه. */
    object ToEmpty : ClearRule
    /** الحقل لا يقبل فارغاً على الراوتر؛ يُمسح بقيمته الافتراضية الصريحة (مثل 0.0.0.0 أو none). */
    data class ToValue(val value: String) : ClearRule
    /** لا قيمة «فارغة» صالحة (له افتراضي غير فارغ): الإفراغ خطأ يُوضَّح للمستخدم بدل إرسال طلب مرفوض حتماً. */
    object Forbidden : ClearRule
}

/**
 * وصف حقل نموذج: [id] مفتاح الواجهة، [wire] اسم الخاصية في RouterOS، و[unsetAliases] قيم يعيدها الراوتر
 * للدلالة على «غير مضبوط» (مثل 0.0.0.0) فتُعامل كفارغة عند المقارنة والعرض.
 */
data class FieldSpec(
    val id: String,
    val wire: String,
    val kind: FieldKind,
    val clear: ClearRule = ClearRule.ToEmpty,
    val required: Boolean = false,
    val unsetAliases: Set<String> = emptySet(),
    val readOnlyOnEdit: Boolean = false
)

/**
 * محرك تعديل النماذج (نقي، بلا اعتماد على أندرويد): يقارن القيم الحالية بالأصلية، ويتحقق من الحقول المتغيّرة فقط،
 * ويبني الحمولة المرسلة (المتغيّر فقط، مع مسح الحقول بالقيمة الصحيحة لكل نوع). مشترك بين المستخدمين والبروفايلات.
 */
object FormEditEngine {

    data class Context(
        val isNew: Boolean = false,
        val existingNames: Set<String> = emptySet(),
        /** أسماء الـ Profiles المعروفة؛ فارغة = لم تُقرأ بعد فلا يُتحقق من المرجع. */
        val knownProfiles: Set<String> = emptySet()
    )

    private const val MAX_NAME = 63
    private val MAC = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")
    private val IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")
    private val EMAIL = Regex("^[^\\s@]+@[^\\s@]+$")
    private val DIGITS = Regex("^\\d{1,18}$")

    /** القيمة بصيغتها القياسية للمقارنة: قص الفراغات، تحويل «غير مضبوط» إلى فارغ، وتوحيد شكل MAC. */
    fun normalize(spec: FieldSpec, raw: String): String {
        if (spec.kind == FieldKind.SECRET) return raw
        var t = raw.trim()
        if (spec.kind == FieldKind.MAC) t = t.replace('-', ':').uppercase()
        if (spec.unsetAliases.any { it.equals(t, ignoreCase = true) }) return ""
        return t
    }

    private fun editable(specs: List<FieldSpec>, ctx: Context) = specs.filter { ctx.isNew || !it.readOnlyOnEdit }

    /** معرّفات الحقول التي تختلف قيمتها عن الأصلية (الحقول للقراءة فقط عند التعديل مستثناة). */
    fun changedIds(specs: List<FieldSpec>, original: Map<String, String>, current: Map<String, String>): Set<String> =
        specs.filter { !it.readOnlyOnEdit }.filter {
            normalize(it, original[it.id].orEmpty()) != normalize(it, current[it.id].orEmpty())
        }.map { it.id }.toSet()

    /**
     * التحقق: عند الإنشاء تُفحص كل الحقول؛ وعند التعديل المتغيّرة فقط، فقيمة قديمة لا يفهمها فاحصنا
     * (قادمة من الراوتر) لا تمنع حفظ تعديل غير مرتبط بها.
     */
    fun validate(
        specs: List<FieldSpec>, original: Map<String, String>, current: Map<String, String>, ctx: Context = Context()
    ): Map<String, FieldProblem> {
        val changed = changedIds(specs, original, current)
        val out = LinkedHashMap<String, FieldProblem>()
        for (s in editable(specs, ctx)) {
            if (!ctx.isNew && s.id !in changed) continue
            val v = normalize(s, current[s.id].orEmpty())
            val was = normalize(s, original[s.id].orEmpty())
            val problem: FieldProblem? = if (v.isEmpty()) when {
                s.required && s.kind != FieldKind.SECRET -> FieldProblem.REQUIRED
                !ctx.isNew && was.isNotEmpty() && s.clear == ClearRule.Forbidden -> FieldProblem.CANNOT_BE_EMPTY
                else -> null
            } else check(s, v, ctx)
            if (problem != null) out[s.id] = problem
        }
        return out
    }

    private fun check(s: FieldSpec, v: String, ctx: Context): FieldProblem? = when (s.kind) {
        FieldKind.TEXT, FieldKind.SECRET, FieldKind.MULTILINE -> null
        FieldKind.TIME -> if (HotspotProfileRules.timeOk(v, false)) null else FieldProblem.TIME_FORMAT
        FieldKind.TIME_OR_NONE -> if (HotspotProfileRules.timeOk(v, true)) null else FieldProblem.TIME_FORMAT
        FieldKind.YES_NO -> if (HotspotProfileRules.yesNoOk(v)) null else FieldProblem.YES_NO
        FieldKind.BYTES -> if (DIGITS.matches(v)) null else FieldProblem.BYTES_FORMAT
        FieldKind.MAC -> if (MAC.matches(v)) null else FieldProblem.MAC_FORMAT
        FieldKind.IPV4 -> if (IPV4.matches(v)) null else FieldProblem.IP_FORMAT
        FieldKind.EMAIL -> if (EMAIL.matches(v)) null else FieldProblem.EMAIL_FORMAT
        FieldKind.RATE -> if (HotspotProfileRules.rateLimitOk(v)) null else FieldProblem.RATE_FORMAT
        FieldKind.SHARED_USERS -> if (HotspotProfileRules.sharedUsersOk(v)) null else FieldProblem.SHARED_RANGE
        FieldKind.NAME -> when {
            !ctx.isNew -> null
            v.length > MAX_NAME || v.any { it.isISOControl() } -> FieldProblem.NAME_INVALID
            ctx.existingNames.any { it.equals(v, ignoreCase = true) } -> FieldProblem.DUPLICATE
            else -> null
        }
        FieldKind.PROFILE_REF ->
            if (ctx.knownProfiles.isNotEmpty() && v !in ctx.knownProfiles) FieldProblem.UNKNOWN_PROFILE else null
    }

    /**
     * الحمولة المرسلة عند التعديل: wire → قيمة، للحقول المتغيّرة فقط. حقل أُفرغ يُرسل بقاعدة مسحه ([ClearRule]);
     * وما لا يقبل الإفراغ ([ClearRule.Forbidden]) لا يُرسل أبداً (يمنعه التحقق قبل ذلك).
     */
    fun payload(specs: List<FieldSpec>, original: Map<String, String>, current: Map<String, String>): Map<String, String> {
        val changed = changedIds(specs, original, current)
        val out = LinkedHashMap<String, String>()
        for (s in specs) {
            if (s.id !in changed) continue
            val v = normalize(s, current[s.id].orEmpty())
            if (v.isNotEmpty()) { out[s.wire] = v; continue }
            when (val c = s.clear) {
                ClearRule.ToEmpty -> out[s.wire] = ""
                is ClearRule.ToValue -> out[s.wire] = c.value
                ClearRule.Forbidden -> Unit
            }
        }
        return out
    }
}
