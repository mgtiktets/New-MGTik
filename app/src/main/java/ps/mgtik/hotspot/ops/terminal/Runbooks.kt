package ps.mgtik.hotspot.ops.terminal

enum class ExpectKind { CONTAINS, NOT_CONTAINS }

/**
 * تحقق على ناتج الأمر السابق مباشرة (بلا اعتبار لحالة الأحرف): `@expect نص` يجب أن يظهر، و`@expect-not نص` يجب ألا يظهر.
 * فشل التحقق يوقف الدفعة دائماً (حتى مع «متابعة بعد الفشل»): هو بوابة عمدية لا خطأ عابر.
 */
data class Expect(val kind: ExpectKind, val text: String) {
    fun check(output: String): Boolean = when (kind) {
        ExpectKind.CONTAINS -> output.contains(text, ignoreCase = true)
        ExpectKind.NOT_CONTAINS -> !output.contains(text, ignoreCase = true)
    }
    fun directive(): String = (if (kind == ExpectKind.CONTAINS) "@expect " else "@expect-not ") + text
    fun failureDetail(): String = when (kind) {
        ExpectKind.CONTAINS -> "expected output to contain \"$text\""
        ExpectKind.NOT_CONTAINS -> "expected output not to contain \"$text\""
    }
}

data class PlannedCommand(val text: String, val expects: List<Expect> = emptyList())

enum class DirectiveProblem { ORPHAN, EMPTY, UNKNOWN }
data class DirectiveError(val text: String, val problem: DirectiveProblem)

/**
 * خطة تنفيذ لنص المحرر: أوامر RouterOS يتبع كلاً منها تحققاته (`@expect`). هذا ما يجعل أي نص ملصوق Runbook:
 * الأسطر التي تبدأ بـ `@` تعليمات لا أوامر، وما عداها يمر بالمحلّل والأمان كالمعتاد.
 */
data class ScriptPlan(val commands: List<PlannedCommand>, val directiveErrors: List<DirectiveError>) {

    /** نص المحرر المكافئ (أوامر وتحققاتها بلا تعليقات ولا تعليمات خاطئة). */
    fun toText(): String = commands.joinToString("\n") { c -> (listOf(c.text) + c.expects.map { it.directive() }).joinToString("\n") }

    companion object {
        fun parse(text: String): ScriptPlan {
            val commands = ArrayList<Pair<String, MutableList<Expect>>>()
            val errors = ArrayList<DirectiveError>()
            for (line in RouterOsCommandParser.splitLines(text)) {
                if (!line.startsWith("@")) { commands += line to ArrayList(); continue }
                val lower = line.lowercase()
                val (kind, rest) = when {
                    lower == "@expect" || lower.startsWith("@expect ") -> ExpectKind.CONTAINS to line.drop("@expect".length).trim()
                    lower == "@expect-not" || lower.startsWith("@expect-not ") -> ExpectKind.NOT_CONTAINS to line.drop("@expect-not".length).trim()
                    else -> { errors += DirectiveError(line, DirectiveProblem.UNKNOWN); continue }
                }
                val value = if (rest.length >= 2 && rest.startsWith("\"") && rest.endsWith("\"")) rest.substring(1, rest.length - 1) else rest
                when {
                    value.isEmpty() -> errors += DirectiveError(line, DirectiveProblem.EMPTY)
                    commands.isEmpty() -> errors += DirectiveError(line, DirectiveProblem.ORPHAN)
                    else -> commands.last().second += Expect(kind, value)
                }
            }
            return ScriptPlan(commands.map { PlannedCommand(it.first, it.second.toList()) }, errors)
        }
    }
}

data class RunbookVar(val name: String, /** null = مطلوب بلا قيمة افتراضية. */ val default: String?)

data class RenderedRunbook(val text: String, val missing: List<String>)

/** متغيرات Runbook: `{name}` مطلوب أو `{name=افتراضي}`. تُملأ قبل الإدراج في المحرر فيرى المستخدم الأوامر النهائية كاملة. */
object RunbookVars {
    private val TOKEN = Regex("""\{([A-Za-z][A-Za-z0-9_]*)(?:=([^{}\n]*))?\}""")
    private const val SAFE_CHARS = "._:/*,-"

    fun hasVars(body: String): Boolean = TOKEN.containsMatchIn(body)

    /** هل النص Runbook (متغيرات أو تحققات)؟ يحدد معاملة المفضلة. */
    fun isRunbook(body: String): Boolean = hasVars(body) || body.lineSequence().any { it.trimStart().startsWith("@expect", ignoreCase = true) }

    fun extract(body: String): List<RunbookVar> {
        val out = LinkedHashMap<String, String?>()
        TOKEN.findAll(body).forEach { m ->
            val name = m.groupValues[1]
            val default = m.groups[2]?.value
            if (name !in out || (out[name] == null && default != null)) out[name] = default
        }
        return out.map { RunbookVar(it.key, it.value) }
    }

    /**
     * يملأ المتغيرات. القيمة تُنظَّف من فواصل الأسطر (لا تحقن أمراً إضافياً) وتُحاط بعلامات اقتباس تلقائياً إن احتوت ما يفصل
     * الرموز (مسافة، `=`، `]`...) ما لم تكن داخل علامات اقتباس في النص أصلاً. المتغير بلا قيمة ولا افتراضي يُسجَّل ناقصاً ويبقى مكانه.
     */
    fun render(body: String, values: Map<String, String>): RenderedRunbook {
        val missing = LinkedHashSet<String>()
        val text = TOKEN.replace(body) { m ->
            val name = m.groupValues[1]
            val raw = values[name]?.replace(Regex("[\\r\\n]+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: m.groups[2]?.value
            if (raw == null) { missing += name; return@replace m.value }
            val insideQuotes = m.range.first > 0 && body[m.range.first - 1] == '"'
            val escaped = raw.replace("\\", "\\\\").replace("\"", "\\\"")
            if (insideQuotes || raw.all { it.isLetterOrDigit() || it in SAFE_CHARS }) (if (insideQuotes) escaped else raw) else "\"$escaped\""
        }
        return RenderedRunbook(text, missing.toList())
    }
}

/** Runbooks جاهزة للقراءة فقط (يتحقق الاختبار أن كل أوامرها READ). العناوين في الموارد حسب [id]. */
data class BuiltInRunbook(val id: String, val body: String)

object BuiltInRunbooks {
    val all: List<BuiltInRunbook> = listOf(
        BuiltInRunbook(
            "user-lookup",
            """
            # ابحث عن مستخدم Hotspot وجلساته
            /ip hotspot user print where name={user}
            @expect name={user}
            /ip hotspot active print where user={user}
            """.trimIndent()
        ),
        BuiltInRunbook(
            "access-check",
            """
            # فحص أساسي: هوية الراوتر وموارده وخدمة API
            /system identity print
            /system resource print
            @expect uptime
            /ip service print where disabled=no
            @expect api
            """.trimIndent()
        ),
        BuiltInRunbook(
            "hotspot-overview",
            """
            # نظرة على خوادم Hotspot وملفاتها وجلساتها
            /ip hotspot print
            /ip hotspot profile print
            /ip hotspot active print
            """.trimIndent()
        )
    )
    fun byId(id: String): BuiltInRunbook? = all.firstOrNull { it.id == id }
}
