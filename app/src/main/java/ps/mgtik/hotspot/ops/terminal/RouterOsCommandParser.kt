package ps.mgtik.hotspot.ops.terminal

import ps.mgtik.hotspot.ops.core.SecretKeys

/**
 * محلل أوامر RouterOS النصية إلى [TerminalCommand]. دالة نقية بلا اعتماد على أندرويد.
 *
 * المدعوم (سطر واحد = أمر واحد): `/ip hotspot user print where name=x`، `/ip/hotspot/user/add name=a password=b`،
 * `set <اسم|*ID|[find k=v]> k=v`، `remove ...`، `enable/disable ...`، `reset-counters ...`، وأوامر المسار مثل `/system reboot`.
 * غير المدعوم يُرفض برمز صريح ولا يُنفَّذ تقريبياً: سكربتات، عوامل where غير المساواة، أرقام العناصر.
 */
object RouterOsCommandParser {

    private val VERBS = setOf("print", "add", "set", "remove", "enable", "disable", "reset-counters", "reset-counters-all")
    private val PRINT_FLAGS = setOf("detail", "without-paging", "terse", "brief", "as-value", "value-list", "verbose", "interval")
    private val KEY = Regex("^[A-Za-z0-9._-]+$")
    private val DIGITS = Regex("^\\d+(,\\d+)*$")
    private const val FORBIDDEN_UNQUOTED = ";{}|$()"

    private data class Tok(val text: String, val bracket: Boolean = false)

    fun parse(line: String): ParseResult {
        val result = parseSyntax(line)
        // السجل والمفضلة يحفظان الأسرار «***»؛ إعادة تشغيلها كانت ستكتب *** مكان كلمة المرور في الراوتر
        val masked = (result as? ParseResult.Ok)?.command?.values()?.entries?.firstOrNull { it.value == CommandRedactor.MASK && SecretKeys.isSecret(it.key) }
        return if (masked != null) ParseResult.Err(ParseError.MASKED_SECRET, masked.key) else result
    }

    private fun TerminalCommand.values(): Map<String, String> = when (this) {
        is TerminalCommand.Print -> query
        is TerminalCommand.Add -> attrs
        is TerminalCommand.Update -> attrs
        is TerminalCommand.Generic -> attrs
        else -> emptyMap()
    }

    private fun parseSyntax(line: String): ParseResult {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return ParseResult.Err(ParseError.EMPTY)
        if (trimmed.startsWith(":")) return ParseResult.Err(ParseError.UNSUPPORTED_SCRIPTING, trimmed.substringBefore(' '))
        val tokens = when (val t = tokenize(trimmed)) {
            is Tokenized.Ok -> t.tokens
            is Tokenized.Fail -> return ParseResult.Err(t.error, t.detail)
        }
        if (tokens.isEmpty()) return ParseResult.Err(ParseError.EMPTY)

        // 1) المسار حتى كلمة الأمر المعروفة
        val pathWords = ArrayList<String>()
        var verb: String? = null
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.bracket || '=' in t.text) break
            val parts = t.text.split('/').filter { it.isNotEmpty() }
            var hitVerb = false
            for (p in parts) {
                val lower = p.lowercase()
                // كلمة أمر بلا مسار قبلها (مثل `print` وحدها): لا مسار لتنفيذه عليه
                if (verb == null && lower in VERBS && pathWords.isEmpty()) return ParseResult.Err(ParseError.MISSING_PATH, p)
                if (verb == null && lower in VERBS && pathWords.isNotEmpty()) { verb = lower; hitVerb = true } else if (verb == null) pathWords += p else {
                    // كلمات بعد الأمر داخل نفس الرمز (نادر): ليست مساراً
                    return ParseResult.Err(ParseError.BAD_ARGUMENT, t.text)
                }
            }
            i++
            if (hitVerb) break
        }
        if (pathWords.isEmpty()) return ParseResult.Err(ParseError.MISSING_PATH)
        val rest = tokens.subList(i, tokens.size)

        if (verb == null) {
            // أمر على المسار نفسه: كل الكلمات مسار، والباقي k=v
            val attrs = keyValues(rest) ?: return ParseResult.Err(ParseError.BAD_ARGUMENT, rest.firstOrNull { it.bracket || '=' !in it.text }?.text.orEmpty())
            return ok(TerminalCommand.Generic(path(pathWords), attrs))
        }
        val p = path(pathWords)
        return when (verb) {
            "print" -> parsePrint(p, rest)
            "add" -> {
                val attrs = keyValues(rest) ?: return ParseResult.Err(ParseError.BAD_ARGUMENT, rest.firstOrNull { it.bracket || '=' !in it.text }?.text.orEmpty())
                if (attrs.isEmpty()) ParseResult.Err(ParseError.MISSING_ATTRS) else ok(TerminalCommand.Add(p, attrs))
            }
            "set" -> parseTargetAndAttrs(rest, requireTarget = false) { target, attrs ->
                if (attrs.isEmpty()) ParseResult.Err(ParseError.MISSING_ATTRS) else ok(TerminalCommand.Update(p, target, attrs))
            }
            "remove" -> parseTargetOnly(rest) { ok(TerminalCommand.Remove(p, it)) }
            "enable" -> parseTargetOnly(rest) { ok(TerminalCommand.Toggle(p, it, disabled = false)) }
            "disable" -> parseTargetOnly(rest) { ok(TerminalCommand.Toggle(p, it, disabled = true)) }
            "reset-counters" -> parseTargetOnly(rest) { ok(TerminalCommand.Action(p, "reset-counters", it)) }
            "reset-counters-all" -> if (rest.isEmpty()) ok(TerminalCommand.Action(p, "reset-counters-all", null)) else ParseResult.Err(ParseError.BAD_ARGUMENT, rest.first().text)
            else -> ParseResult.Err(ParseError.BAD_ARGUMENT, verb)
        }
    }

    // ───────────── print ─────────────

    private fun parsePrint(path: String, rest: List<Tok>): ParseResult {
        val query = LinkedHashMap<String, String>()
        var props = emptyList<String>()
        var countOnly = false
        var inWhere = false
        for (t in rest) {
            val text = t.text
            when {
                t.bracket -> return ParseResult.Err(ParseError.UNSUPPORTED_SCRIPTING, "[${t.text}]")
                text == "where" -> inWhere = true
                text == "count-only" -> countOnly = true
                text in PRINT_FLAGS -> Unit // تنسيق العرض فقط؛ العرض الخام ثابت
                text.startsWith("proplist=") || text.startsWith(".proplist=") ->
                    props = text.substringAfter('=').split(',').map { it.trim() }.filter { it.isNotEmpty() }
                text == "and" || text == "or" || text == "&&" || text == "||" || text.startsWith("!") ->
                    return ParseResult.Err(ParseError.UNSUPPORTED_WHERE_OPERATOR, text)
                DIGITS.matches(text) -> return ParseResult.Err(ParseError.NUMBERS_NOT_SUPPORTED, text)
                inWhere -> {
                    val (k, v) = splitKv(text) ?: return ParseResult.Err(ParseError.UNSUPPORTED_WHERE_OPERATOR, text)
                    query[k] = v
                }
                else -> return ParseResult.Err(ParseError.BAD_ARGUMENT, text)
            }
        }
        return ok(TerminalCommand.Print(path, query, props, countOnly))
    }

    // ───────────── الأهداف ─────────────

    private fun parseTargetOnly(rest: List<Tok>, build: (Target) -> ParseResult): ParseResult =
        parseTargetAndAttrs(rest, requireTarget = true) { target, attrs ->
            if (attrs.isNotEmpty()) ParseResult.Err(ParseError.BAD_ARGUMENT, attrs.keys.first())
            else build(target!!)
        }

    private fun parseTargetAndAttrs(rest: List<Tok>, requireTarget: Boolean, build: (Target?, Map<String, String>) -> ParseResult): ParseResult {
        var target: Target? = null
        val attrs = LinkedHashMap<String, String>()
        for (t in rest) {
            when {
                t.bracket -> {
                    if (target != null) return ParseResult.Err(ParseError.BAD_ARGUMENT, "[${t.text}]")
                    target = parseFind(t.text) ?: return ParseResult.Err(ParseError.UNSUPPORTED_SCRIPTING, "[${t.text}]")
                }
                '=' in t.text -> {
                    val (k, v) = splitKv(t.text) ?: return ParseResult.Err(ParseError.BAD_ARGUMENT, t.text)
                    if (k == "numbers") {
                        if (target != null) return ParseResult.Err(ParseError.BAD_ARGUMENT, t.text)
                        target = refs(v) ?: return ParseResult.Err(ParseError.NUMBERS_NOT_SUPPORTED, v)
                    } else attrs[k] = v
                }
                t.text.startsWith("!") -> return ParseResult.Err(ParseError.BAD_ARGUMENT, t.text)
                else -> {
                    if (target != null) return ParseResult.Err(ParseError.BAD_ARGUMENT, t.text)
                    target = refs(t.text) ?: return ParseResult.Err(ParseError.NUMBERS_NOT_SUPPORTED, t.text)
                }
            }
        }
        if (requireTarget && target == null) return ParseResult.Err(ParseError.MISSING_TARGET)
        return build(target, attrs)
    }

    /** null = أرقام نسبية غير مدعومة. */
    private fun refs(text: String): Target? {
        if (DIGITS.matches(text)) return null
        val values = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return if (values.isEmpty() || values.any { DIGITS.matches(it) }) null else Target.Refs(values)
    }

    private fun parseFind(inner: String): Target? {
        val tokens = (tokenize(inner.trim()) as? Tokenized.Ok)?.tokens ?: return null
        if (tokens.isEmpty() || tokens[0].bracket || tokens[0].text != "find") return null
        val q = LinkedHashMap<String, String>()
        for (t in tokens.drop(1)) {
            if (t.bracket || t.text == "where") { if (t.bracket) return null else continue }
            val (k, v) = splitKv(t.text) ?: return null
            q[k] = v
        }
        return Target.Find(q)
    }

    // ───────────── أدوات ─────────────

    private fun keyValues(tokens: List<Tok>): Map<String, String>? {
        val m = LinkedHashMap<String, String>()
        for (t in tokens) {
            if (t.bracket) return null
            val (k, v) = splitKv(t.text) ?: return null
            m[k] = v
        }
        return m
    }

    private fun splitKv(text: String): Pair<String, String>? {
        val idx = text.indexOf('=')
        if (idx <= 0) return null
        val k = text.substring(0, idx)
        return if (KEY.matches(k)) k to text.substring(idx + 1) else null
    }

    private fun path(words: List<String>) = words.joinToString("/", prefix = "/")
    private fun ok(c: TerminalCommand): ParseResult = ParseResult.Ok(c)

    // ───────────── المقطِّع ─────────────

    private sealed interface Tokenized {
        data class Ok(val tokens: List<Tok>) : Tokenized
        data class Fail(val error: ParseError, val detail: String = "") : Tokenized
    }

    private fun tokenize(s: String): Tokenized {
        val out = ArrayList<Tok>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isWhitespace()) { i++; continue }
            if (c == '[') {
                // قوس واحد بلا تداخل؛ علامات الاقتباس داخله تُحترم
                var j = i + 1
                var quoted = false
                val sb = StringBuilder()
                var closed = false
                while (j < s.length) {
                    val d = s[j]
                    if (quoted) {
                        if (d == '\\' && j + 1 < s.length) { sb.append(d).append(s[j + 1]); j += 2; continue }
                        if (d == '"') quoted = false
                        sb.append(d); j++; continue
                    }
                    if (d == '"') { quoted = true; sb.append(d); j++; continue }
                    if (d == '[') return Tokenized.Fail(ParseError.UNSUPPORTED_SCRIPTING, "[")
                    if (d == ']') { closed = true; break }
                    sb.append(d); j++
                }
                if (quoted) return Tokenized.Fail(ParseError.UNBALANCED_QUOTE)
                if (!closed) return Tokenized.Fail(ParseError.UNBALANCED_BRACKET)
                out += Tok(sb.toString(), bracket = true)
                i = j + 1
                continue
            }
            val sb = StringBuilder()
            var quoted = false
            while (i < s.length) {
                val d = s[i]
                if (quoted) {
                    if (d == '\\' && i + 1 < s.length) { sb.append(s[i + 1]); i += 2; continue }
                    if (d == '"') { quoted = false; i++; continue }
                    sb.append(d); i++; continue
                }
                if (d == '"') { quoted = true; i++; continue }
                if (d.isWhitespace()) break
                if (d in FORBIDDEN_UNQUOTED) return Tokenized.Fail(ParseError.UNSUPPORTED_SCRIPTING, d.toString())
                if (d == ']') return Tokenized.Fail(ParseError.UNBALANCED_BRACKET)
                sb.append(d); i++
            }
            if (quoted) return Tokenized.Fail(ParseError.UNBALANCED_QUOTE)
            out += Tok(sb.toString())
        }
        return Tokenized.Ok(out)
    }

    /**
     * يقسّم نصاً متعدد الأسطر إلى أوامر: سطر = أمر، `\` في نهاية السطر يصل بالتالي، والأسطر الفارغة وتعليقات `#` تُهمل.
     */
    fun splitLines(text: String): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        for (raw in text.lines()) {
            val line = raw.trimEnd()
            if (line.endsWith("\\")) { current.append(line.dropLast(1)).append(' '); continue }
            current.append(line)
            val cmd = current.toString().trim()
            current.setLength(0)
            if (cmd.isNotEmpty() && !cmd.startsWith("#")) result += cmd
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty() && !tail.startsWith("#")) result += tail
        return result
    }
}
