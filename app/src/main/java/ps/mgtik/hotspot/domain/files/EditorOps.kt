package ps.mgtik.hotspot.domain.files

/** نص مع موضع المؤشر أو التحديد. */
data class Edit(val text: String, val start: Int, val end: Int = start) {
    val from get() = minOf(start, end)
    val to get() = maxOf(start, end)
}

data class SearchOptions(val regex: Boolean = false, val caseSensitive: Boolean = false, val wholeWord: Boolean = false)

enum class DiffKind { SAME, ADDED, REMOVED }

/** [line]: رقم السطر في النص الجديد (أو القديم للمحذوف). */
data class DiffLine(val kind: DiffKind, val line: Int, val text: String)

/** تراجع وإعادة. الكتابة المتتالية خلال [MERGE_MS] تُجمع في خطوة واحدة. */
class EditHistory(private val limit: Int = 200) {
    private val past = ArrayDeque<Edit>()
    private val future = ArrayDeque<Edit>()
    private var lastAt = 0L
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun record(before: Edit, after: Edit, now: Long) {
        if (before.text == after.text) return
        val typing = after.text.length - before.text.length == 1 && after.text.getOrNull(after.start - 1)?.isWhitespace() == false
        if (!typing || now - lastAt > MERGE_MS || past.isEmpty()) {
            past.addLast(before)
            // حد للذاكرة: عدد الخطوات ومجموع حروفها
            while (past.size > limit || past.sumOf { it.text.length } > MAX_CHARS && past.size > 1) past.removeFirst()
        }
        lastAt = now
        future.clear()
    }

    fun undo(current: Edit): Edit? = past.removeLastOrNull()?.also { future.addLast(current); lastAt = 0 }
    fun redo(current: Edit): Edit? = future.removeLastOrNull()?.also { past.addLast(current); lastAt = 0 }

    private companion object { const val MERGE_MS = 800L; const val MAX_CHARS = 4_000_000 }
}

/** منطق المحرر، بلا واجهة. */
object EditorOps {
    private const val INDENT = "    "
    private val PAIRS = mapOf('(' to ')', '[' to ']', '{' to '}', '"' to '"')
    const val MAX_MATCHES = 2000

    fun lineStarts(text: String): IntArray {
        val out = ArrayList<Int>().apply { add(0) }
        text.forEachIndexed { i, c -> if (c == '\n') out.add(i + 1) }
        return out.toIntArray()
    }

    /** (السطر، العمود) يبدآن من 1. */
    fun lineCol(starts: IntArray, offset: Int): Pair<Int, Int> {
        val found = starts.binarySearch(offset)
        val line = if (found >= 0) found else -found - 2
        return line + 1 to offset - starts[line] + 1
    }

    fun offsetOfLine(starts: IntArray, line: Int) = starts[(line - 1).coerceIn(0, starts.lastIndex)]

    /** إكمال ذكي لحرف واحد كتبه المستخدم: إغلاق الأقواس، تجاوز المغلق، ومسافة بادئة للسطر الجديد. */
    fun typed(old: Edit, new: Edit): Edit {
        val at = old.start
        if (old.start != old.end || new.start != at + 1 || new.end != new.start || new.text.length != old.text.length + 1) return new
        val c = new.text[at]
        if (new.text != old.text.substring(0, at) + c + old.text.substring(at)) return new
        val next = old.text.getOrNull(at)
        if (c == '\n') {
            val lineStart = old.text.lastIndexOf('\n', at - 1) + 1
            val line = old.text.substring(if (at == 0) 0 else lineStart, at)
            val base = line.takeWhile { it == ' ' || it == '\t' }
            val open = line.trimEnd().endsWith("{")
            val indent = if (open) base + INDENT else base
            val tail = if (open && next == '}') "\n$base" else ""
            return Edit(new.text.substring(0, at + 1) + indent + tail + new.text.substring(at + 1), at + 1 + indent.length)
        }
        if ((c == ')' || c == ']' || c == '}' || c == '"') && next == c) return Edit(old.text, at + 1)
        val close = PAIRS[c] ?: return new
        if (next != null && !next.isWhitespace() && next !in ")]}") return new
        if (c == '"' && old.text.getOrNull(at - 1)?.isLetterOrDigit() == true) return new
        return Edit(new.text.substring(0, at + 1) + close + new.text.substring(at + 1), at + 1)
    }

    fun insert(e: Edit, s: String): Edit = Edit(e.text.substring(0, e.from) + s + e.text.substring(e.to), e.from + s.length)

    /** حدود الأسطر الكاملة التي يمسها التحديد: [من، إلى) دون نهاية السطر الأخيرة. */
    fun lineRange(e: Edit): Pair<Int, Int> {
        val from = if (e.from == 0) 0 else e.text.lastIndexOf('\n', e.from - 1) + 1
        // تحديد ينتهي أول سطر لا يشمل ذلك السطر
        val last = if (e.to > e.from && e.text[e.to - 1] == '\n') e.to - 1 else e.to
        val end = e.text.indexOf('\n', last).let { if (it < 0) e.text.length else it }
        return from to end
    }

    private fun mapLines(e: Edit, change: (List<String>) -> List<String>): Edit {
        val (a, b) = lineRange(e)
        val block = e.text.substring(a, b)
        val next = change(block.split('\n')).joinToString("\n")
        val text = e.text.substring(0, a) + next + e.text.substring(b)
        if (e.start != e.end) return Edit(text, a, a + next.length)
        val caret = (e.start + next.length - block.length).coerceIn(a, a + next.length)
        return Edit(text, caret)
    }

    fun indent(e: Edit): Edit = mapLines(e) { lines -> lines.map { INDENT + it } }

    fun outdent(e: Edit): Edit = mapLines(e) { lines ->
        lines.map { l -> if (l.startsWith("\t")) l.drop(1) else l.drop(minOf(INDENT.length, l.takeWhile { it == ' ' }.length)) }
    }

    fun toggleComment(e: Edit): Edit = mapLines(e) { lines ->
        val filled = lines.filter { it.isNotBlank() }
        if (filled.isNotEmpty() && filled.all { it.trimStart().startsWith("#") }) {
            lines.map { l -> if (l.isBlank()) l else l.takeWhile { it.isWhitespace() } + l.trimStart().removePrefix("#").removePrefix(" ") }
        } else lines.map { if (it.isBlank() && lines.size > 1) it else "# $it" }
    }

    fun duplicateLines(e: Edit): Edit {
        val (a, b) = lineRange(e)
        val block = e.text.substring(a, b)
        val shift = block.length + 1
        return Edit(e.text.substring(0, b) + "\n" + block + e.text.substring(b), e.start + shift, e.end + shift)
    }

    fun deleteLines(e: Edit): Edit {
        val (a, b) = lineRange(e)
        return when {
            b < e.text.length -> Edit(e.text.removeRange(a, b + 1), a)
            a > 0 -> Edit(e.text.removeRange(a - 1, b), e.text.lastIndexOf('\n', a - 2) + 1)
            else -> Edit("", 0)
        }
    }

    fun moveLines(e: Edit, up: Boolean): Edit {
        val (a, b) = lineRange(e)
        val block = e.text.substring(a, b)
        if (up) {
            if (a == 0) return e
            val prev = if (a < 2) 0 else e.text.lastIndexOf('\n', a - 2) + 1
            val other = e.text.substring(prev, a - 1)
            val shift = -(other.length + 1)
            return Edit(e.text.substring(0, prev) + block + "\n" + other + e.text.substring(b), e.start + shift, e.end + shift)
        }
        if (b >= e.text.length) return e
        val nextEnd = e.text.indexOf('\n', b + 1).let { if (it < 0) e.text.length else it }
        val other = e.text.substring(b + 1, nextEnd)
        val shift = other.length + 1
        return Edit(e.text.substring(0, a) + other + "\n" + block + e.text.substring(nextEnd), e.start + shift, e.end + shift)
    }

    // ───────────── بحث واستبدال ─────────────

    /** null = نمط regex غير صالح. */
    fun searchPattern(query: String, o: SearchOptions): Regex? {
        if (query.isEmpty()) return null
        var p = if (o.regex) query else Regex.escape(query)
        if (o.wholeWord) p = "(?<![\\p{L}\\p{N}_])(?:$p)(?![\\p{L}\\p{N}_])"
        val flags = buildSet {
            add(RegexOption.MULTILINE)
            if (!o.caseSensitive) add(RegexOption.IGNORE_CASE)
        }
        return runCatching { Regex(p, flags) }.getOrNull()
    }

    fun matches(text: String, pattern: Regex?): List<IntRange> =
        pattern?.findAll(text)?.map { it.range }?.filter { !it.isEmpty() }?.take(MAX_MATCHES)?.toList().orEmpty()

    /** يستبدل التطابق الذي يبدأ عند [at]. null إن لم يوجد أو كان نص الاستبدال غير صالح. */
    fun replaceOne(text: String, pattern: Regex, at: Int, replacement: String, o: SearchOptions): Edit? = runCatching {
        val m = pattern.find(text, at)?.takeIf { it.range.first == at } ?: return null
        val tail = text.length - m.range.last - 1
        val result = pattern.replaceFirst(text.substring(at), if (o.regex) replacement else Regex.escapeReplacement(replacement))
        // النمط قد يعتمد على ما قبله: نقبل فقط إن بقي ما بعد التطابق كما هو
        val next = text.substring(0, at) + result
        Edit(next, next.length - tail)
    }.getOrNull()

    fun replaceAll(text: String, pattern: Regex, replacement: String, o: SearchOptions): String? =
        runCatching { pattern.replace(text, if (o.regex) replacement else Regex.escapeReplacement(replacement)) }.getOrNull()

    // ───────────── إكمال ─────────────

    private val routerWords = listOf(
        "/ip address", "/ip route", "/ip firewall filter", "/ip firewall nat", "/ip firewall mangle", "/ip firewall address-list",
        "/ip hotspot", "/ip hotspot user", "/ip hotspot user profile", "/ip hotspot walled-garden", "/ip dhcp-server", "/ip dhcp-server lease",
        "/ip dns", "/ip pool", "/ip service", "/interface", "/interface bridge", "/interface bridge port", "/interface vlan",
        "/interface wireless", "/queue simple", "/queue tree", "/system identity", "/system clock", "/system scheduler", "/system script",
        "/system backup", "/system resource", "/system logging", "/tool fetch", "/tool netwatch", "/tool user-manager", "/user-manager",
        "/file", "/log", "/export", "/radius", "/ppp secret", "/ppp profile",
        "add", "set", "remove", "print", "enable", "disable", "find", "where", "comment=", "name=", "disabled=", "address=", "interface=",
        "chain=", "action=", "src-address=", "dst-address=", "src-address-list=", "dst-port=", "protocol=", "to-addresses=", "gateway=",
        "password=", "profile=", "server=", "interval=", "on-event=", "source=", "rate-limit=", "shared-users=", "limit-uptime=",
        "accept", "drop", "reject", "masquerade", "dst-nat", "src-nat",
        ":local", ":global", ":foreach", ":for", ":if", ":put", ":log info", ":log warning", ":log error", ":delay", ":do", ":while", "on-error="
    )

    /** بداية الكلمة التي ينتهي عندها المؤشر. */
    fun wordStart(e: Edit): Int {
        var i = e.from
        while (i > 0 && (e.text[i - 1].isLetterOrDigit() || e.text[i - 1] in "-_:/")) i--
        return i
    }

    /** اقتراحات: قاموس RouterOS (للسكربتات) ثم كلمات الملف نفسه. */
    fun completions(e: Edit, script: Boolean, max: Int = 8): List<String> {
        if (e.start != e.end) return emptyList()
        val prefix = e.text.substring(wordStart(e), e.start)
        if (prefix.length < 2 && prefix != "/" && prefix != ":") return emptyList()
        val fromDoc = if (e.text.length > 64 * 1024) emptyList()
        else Regex("[\\p{L}\\p{N}_-]{3,}").findAll(e.text).map { it.value }.distinct().toList()
        return ((if (script) routerWords else emptyList()) + fromDoc)
            .filter { it.length > prefix.length && it.startsWith(prefix, ignoreCase = true) }.distinct().take(max)
    }

    fun complete(e: Edit, word: String): Edit = insert(Edit(e.text, wordStart(e), e.start), word)

    // ───────────── مراجعة التغييرات ─────────────

    /** الأسطر المتغيرة مع [context] حولها. null = الفرق أكبر من أن يُحسب على الهاتف. */
    fun diff(old: String, new: String, context: Int = 2): List<DiffLine>? {
        val a = old.split('\n')
        val b = new.split('\n')
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val x = a.subList(head, a.size - tail)
        val y = b.subList(head, b.size - tail)
        if (x.isEmpty() && y.isEmpty()) return emptyList()
        if (x.size.toLong() * y.size > 2_000_000L) return null
        val lcs = Array(x.size + 1) { IntArray(y.size + 1) }
        for (i in x.indices.reversed()) for (j in y.indices.reversed()) {
            lcs[i][j] = if (x[i] == y[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        val all = ArrayList<DiffLine>()
        for (k in maxOf(0, head - context) until head) all += DiffLine(DiffKind.SAME, k + 1, b[k])
        var i = 0
        var j = 0
        while (i < x.size || j < y.size) {
            if (i < x.size && j < y.size && x[i] == y[j]) { all += DiffLine(DiffKind.SAME, head + j + 1, y[j]); i++; j++ }
            else if (j >= y.size || (i < x.size && lcs[i + 1][j] >= lcs[i][j + 1])) { all += DiffLine(DiffKind.REMOVED, head + i + 1, x[i]); i++ }
            else { all += DiffLine(DiffKind.ADDED, head + j + 1, y[j]); j++ }
        }
        for (k in b.size - tail until minOf(b.size, b.size - tail + context)) all += DiffLine(DiffKind.SAME, k + 1, b[k])
        // أسطر متطابقة بعيدة عن أي تغيير لا تُعرض
        val changed = all.indices.filter { all[it].kind != DiffKind.SAME }
        var next = 0
        return all.filterIndexed { n, _ ->
            while (next < changed.size && changed[next] < n - context) next++
            next < changed.size && changed[next] <= n + context
        }
    }
}
