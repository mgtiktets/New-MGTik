package ps.mgtik.hotspot.ops.terminal

/**
 * تنظيف النص الملصوق: ما يأتي من المحادثات والمستندات يحمل غالباً علامات اقتباس ذكية ومسافات غير قابلة للكسر
 * وأسطراً بنهاية Windows، وهذه كلها تكسر أوامر RouterOS. دالة نقية وآمنة لإعادة التطبيق (idempotent).
 */
object InputNormalizer {
    /** موجّه Winbox/CLI البسيط في بداية السطر: `[admin@MikroTik] > `. */
    private val PROMPT = Regex("""^\s*\[[^\]\n@]+@[^\]\n]+\]\s*>\s?""")

    fun normalize(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length)
        for (c in text) {
            when (c) {
                '\u201C', '\u201D', '\u201E', '\u00AB', '\u00BB' -> sb.append('"')
                '\u2018', '\u2019' -> sb.append('\'')
                '\u00A0', '\u2007', '\u202F' -> sb.append(' ')
                '\u200B', '\uFEFF' -> Unit // محارف غير مرئية: تُحذف
                else -> sb.append(c)
            }
        }
        return sb.toString()
            .replace("\r\n", "\n").replace('\r', '\n')
            .lines().joinToString("\n") { PROMPT.replace(it, "") }
    }

    /** يضيف نصاً ملصوقاً في نهاية المحرر مع فاصل سطر عند الحاجة. */
    fun append(current: String, pasted: String): String {
        val p = normalize(pasted).trim('\n')
        if (p.isBlank()) return current
        if (current.isBlank()) return p
        return current.trimEnd('\n') + "\n" + p
    }
}

/** تحليل سطر واحد من المحرر. */
data class LineInfo(val number: Int, val text: String, val error: ParseError?, val detail: String, val safety: Safety?, val expects: List<Expect> = emptyList())

/** نتيجة تحليل المحرر كله قبل التنفيذ؛ تغذي المؤشر الحي (عدد الأوامر، الأخطاء، الحساسية). */
data class InputAnalysis(val lines: List<LineInfo>) {
    /** عدد الأوامر الفعلي (التعليمات الخاطئة تظهر في القائمة كأخطاء ولا تُعدّ أوامر). */
    val commandCount: Int get() = lines.count { it.error != ParseError.BAD_DIRECTIVE }
    val firstError: LineInfo? get() = lines.firstOrNull { it.error != null }
    val hasErrors: Boolean get() = firstError != null
    val needsConfirmation: Boolean get() = lines.any { it.safety?.needsConfirmation == true }
    val isEmpty: Boolean get() = lines.isEmpty()
    val runnable: Boolean get() = lines.isNotEmpty() && !hasErrors

    companion object {
        val EMPTY = InputAnalysis(emptyList())

        fun of(text: String): InputAnalysis {
            val plan = ScriptPlan.parse(text)
            val commands = plan.commands.mapIndexed { i, c ->
                when (val r = RouterOsCommandParser.parse(c.text)) {
                    is ParseResult.Ok -> LineInfo(i + 1, c.text, null, "", CommandSafety.classify(r.command), c.expects)
                    is ParseResult.Err -> LineInfo(i + 1, c.text, r.error, r.detail, null, c.expects)
                }
            }
            val directives = plan.directiveErrors.mapIndexed { k, d -> LineInfo(plan.commands.size + k + 1, d.text, ParseError.BAD_DIRECTIVE, d.problem.name, null) }
            return InputAnalysis(commands + directives)
        }
    }
}
