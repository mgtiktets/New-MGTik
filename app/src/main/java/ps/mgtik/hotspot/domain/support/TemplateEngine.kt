package ps.mgtik.hotspot.domain.support

/**
 * TemplateEngine - قوالب الردود الديناميكية (دوال نقية).
 *
 * الصيغ المدعومة:
 *  - `{{name}}` متغير. ناقص ⇒ يبقى ظاهراً في النص ويُعاد في [Rendered.missing] ليُملأ قبل الإرسال.
 *  - `{{name|نص}}` متغير بقيمة افتراضية تُستعمل عند غيابه (ولا يُعدّ ناقصاً). `{{name|}}` = اختياري: يُحذف عند غيابه.
 *  - `{{#if flag}}…{{#else}}…{{/if}}` و`{{#unless flag}}…{{/unless}}`: كتلة شرطية على وجود قيمة (غير فارغة وليست false/0). `#else` اختياري.
 *  - `{{#pick}}صيغة أ||صيغة ب||صيغة ج{{/pick}}`: تنويع الردود؛ تُختار صيغة واحدة ثابتة لنفس [seed] (فلا تتغير عند إعادة العرض).
 *
 * ضمانات: الشروط والتنويع تُحلّ على نص القالب وحده قبل إدراج أي قيمة، ثم يمر إدراج المتغيرات مرة واحدة، فالقيمة المُدرَجة
 * (اسم عميل مثلاً) لا تُفسَّر أبداً ولا تستطيع حقن متغيرات أو كتل. لا تداخل لكتلة شرط في شرط ولا تنويع في تنويع ([validate]).
 * المتغيرات الحساسة [SENSITIVE] تُعلَم في [Rendered.usesSensitive] (فحص محافظ على كل الفروع) لتطبّق الواجهة التأكيد ومنع الجماعي.
 */
object TemplateEngine {
    private val VAR = Regex("""\{\{\s*([A-Za-z_][A-Za-z0-9_]*)\s*(?:\|([^{}]*))?\}\}""")
    private val COND = Regex("""\{\{#(if|unless)\s+([A-Za-z_][A-Za-z0-9_]*)\s*\}\}(.*?)(?:\{\{#else\}\}(.*?))?\{\{/\1\}\}""", RegexOption.DOT_MATCHES_ALL)
    private val PICK = Regex("""\{\{#pick\}\}(.*?)\{\{/pick\}\}""", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("""\{\{\s*([#/])\s*([A-Za-z_]+)([^{}]*)\}\}""")
    private const val SEP = "||"

    /** متغيرات تحمل أسراراً: لا تُرسل جماعياً ولا تُخزَّن قيمها في أي سجل. */
    val SENSITIVE: Set<String> = setOf("password")

    /** الكتالوج المعتمد (الاسم → وصف عربي للمحرر). أي اسم آخر مسموح ويُطلب إدخاله يدوياً. */
    val CATALOG: Map<String, String> = linkedMapOf(
        "customer_name" to "اسم العميل", "first_name" to "الاسم الأول للعميل", "phone" to "رقم الهاتف", "username" to "اسم المستخدم", "password" to "كلمة المرور",
        "package_name" to "اسم الباقة", "package_size" to "حجم الباقة", "usage" to "الاستهلاك",
        "expiry_date" to "تاريخ انتهاء الصلاحية", "days_left" to "الأيام المتبقية للصلاحية", "usage_duration" to "مدة الاستخدام", "outage_time" to "وقت الانقطاع",
        "greeting" to "تحية حسب الوقت", "today" to "تاريخ اليوم", "ticket_number" to "رقم التذكرة", "issue_topic" to "نوع المشكلة", "ticket_status" to "حالة التذكرة",
        "agent_name" to "اسم موظف الدعم"
    )

    /** أعلام سياق المحادثة لشروط `{{#if}}` (تُعرَّف بقيمة «نعم» عند تحققها وتغيب وإلا). */
    val FLAGS: Map<String, String> = linkedMapOf(
        "repeated_issue" to "مشكلة متكررة للعميل", "first_reply" to "أول رد على التذكرة", "follow_up" to "متابعة (سبق رد الدعم)"
    )

    data class Rendered(val text: String, val missing: List<String>, val usesSensitive: Boolean) {
        val complete: Boolean get() = missing.isEmpty()
    }

    /** أسماء المتغيرات في النص (كل الفروع) بترتيب أول ظهور وبلا تكرار. أسماء شروط `#if` ليست متغيرات إدراج فلا تُعاد. */
    fun variablesOf(body: String): List<String> = VAR.findAll(body).map { it.groupValues[1] }.distinct().toList()

    fun usesSensitive(body: String): Boolean = variablesOf(body).any { it in SENSITIVE }

    private fun truthy(v: String?): Boolean {
        val t = v?.trim().orEmpty()
        return t.isNotEmpty() && !t.equals("false", true) && t != "0"
    }

    fun render(body: String, values: Map<String, String?>, seed: Int = 0): Rendered {
        val missing = linkedSetOf<String>()
        val sensitive = usesSensitive(body)
        val afterCond = COND.replace(body) { m ->
            val on = truthy(values[m.groupValues[2]])
            val show = if (m.groupValues[1] == "if") on else !on
            if (show) m.groupValues[3] else m.groupValues[4]
        }
        var n = 0
        val afterPick = PICK.replace(afterCond) { m ->
            val alts = m.groupValues[1].split(SEP).map { it.trim() }.filter { it.isNotEmpty() }
            val i = n++
            if (alts.isEmpty()) "" else alts[Math.floorMod(seed * 31 + i * 17 + alts.size, alts.size)]
        }
        val out = VAR.replace(afterPick) { m ->
            val name = m.groupValues[1]
            val v = values[name]?.trim()
            when {
                !v.isNullOrEmpty() -> v
                m.groups[2] != null -> m.groupValues[2].trim()
                else -> { missing += name; m.value }
            }
        }
        return Rendered(out, missing.toList(), sensitive)
    }

    /** مشكلة في بنية القالب: [code] ثابت للترجمة في الواجهة، و[tag] الوسم المعني. */
    data class Issue(val code: String, val tag: String = "")

    object IssueCode {
        const val UNKNOWN_TAG = "UNKNOWN_TAG"
        const val UNCLOSED = "UNCLOSED"
        const val STRAY_CLOSE = "STRAY_CLOSE"
        const val NESTED = "NESTED"
        const val ELSE_MISPLACED = "ELSE_MISPLACED"
        const val EMPTY_ALTERNATIVE = "EMPTY_ALTERNATIVE"
    }

    /** فحص بنية الوسوم (فارغ = سليم). يمنع حفظ/استيراد قالب بوسم غير مغلق أو متداخل أو مجهول. */
    fun validate(body: String): List<Issue> {
        val issues = ArrayList<Issue>()
        class Frame(val kind: String, val tag: String, var hasElse: Boolean = false)
        val stack = ArrayList<Frame>()
        for (m in TAG.findAll(body)) {
            val dir = m.groupValues[1]; val word = m.groupValues[2]; val rest = m.groupValues[3]
            val tag = m.value
            val kind = when (word) { "if", "unless" -> "cond"; "pick" -> "pick"; "else" -> "else"; else -> { issues += Issue(IssueCode.UNKNOWN_TAG, tag); continue } }
            if (dir == "#") when (kind) {
                "cond" -> {
                    if (!Regex("""\s+[A-Za-z_][A-Za-z0-9_]*\s*""").matches(rest)) { issues += Issue(IssueCode.UNKNOWN_TAG, tag); continue }
                    if (stack.any { it.kind == "cond" }) issues += Issue(IssueCode.NESTED, tag)
                    stack += Frame("cond", word)
                }
                "pick" -> {
                    if (rest.isNotBlank()) { issues += Issue(IssueCode.UNKNOWN_TAG, tag); continue }
                    if (stack.any { it.kind == "pick" }) issues += Issue(IssueCode.NESTED, tag)
                    stack += Frame("pick", word)
                }
                else -> { // #else
                    val top = stack.lastOrNull()
                    if (rest.isNotBlank() || top == null || top.kind != "cond" || top.hasElse) issues += Issue(IssueCode.ELSE_MISPLACED, tag) else top.hasElse = true
                }
            } else {
                if (kind == "else" || rest.isNotBlank()) { issues += Issue(IssueCode.UNKNOWN_TAG, tag); continue }
                val top = stack.lastOrNull()
                if (top == null || top.kind != kind || (kind == "cond" && top.tag != word)) issues += Issue(IssueCode.STRAY_CLOSE, tag) else stack.removeAt(stack.lastIndex)
            }
        }
        stack.forEach { issues += Issue(IssueCode.UNCLOSED, "{{#${it.tag}}}") }
        PICK.findAll(body).forEach { m -> if (m.groupValues[1].split(SEP).any { it.isBlank() }) issues += Issue(IssueCode.EMPTY_ALTERNATIVE, "{{#pick}}") }
        return issues
    }

    /** معاينة آمنة تُخزَّن في lastMessagePreview: أول 80 حرفاً، أو نص عام إن كانت الرسالة تحمل سراً. */
    fun safePreview(rendered: Rendered, sensitivePlaceholder: String = "🔒 بيانات دخول"): String =
        if (rendered.usesSensitive) sensitivePlaceholder else rendered.text.replace(Regex("\\s+"), " ").take(80)
}
