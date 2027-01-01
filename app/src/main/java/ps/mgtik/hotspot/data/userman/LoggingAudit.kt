package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi

/**
 * تدقيق قدرات التسجيل على الراوتر الحقيقي (قراءة فقط، لا add/set/remove/action إطلاقاً) لإثبات الواقع قبل بناء Smart Logs Center:
 *  1. ما تحت system/logging وsystem/logging/action وtool/user-manager من أوامر وقوائم (`/console/inspect`) ووسائط add (خصائص القاعدة/الوجهة المدعومة).
 *  2. القواعد والوجهات الحالية بكل حقولها.
 *  3. عيّنة /log: العدد الكلي، توزيع topics، هل تظهر أحداث user-manager/radius/hotspot فيه، وصيغة time.
 *  4. إثبات مرشّح topics على الخادم (مساواة تامة بأكثر قيمة topics تكراراً) بقياس ما عاد فعلاً.
 *  5. عيّنة UM Log وقيم type المميزة.
 * الناتج نص واحد يُنسخ؛ يُقتطع كل مصدر عند [MAX_ROWS] صفوف وتُحجب الأسرار.
 */
internal object LoggingAudit {
    private const val MAX_ROWS = 40
    private const val SAMPLE_ROWS = 6
    private const val MAX_CHARS = 18_000
    private val SECRET_KEYS = setOf("password", "shared-secret", "wireless-psk", "private-key", "remote-password")

    /** توزيع قيم topics (كما هي، مجموعة واحدة لكل صف) مرتّباً تنازلياً. نقية للاختبار. */
    fun topicCounts(rows: List<JsonObject>): List<Pair<String, Int>> =
        rows.map { (it["topics"] as? JsonPrimitive)?.content.orEmpty() }
            .groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }

    /** قيم topics التي تذكر UM/RADIUS/Hotspot/المحاسبة: دليل على ظهور هذه الأحداث في /log. نقية للاختبار. */
    fun relatedTopics(counts: List<Pair<String, Int>>): List<Pair<String, Int>> {
        val needles = listOf("user-manager", "radius", "hotspot", "account")
        return counts.filter { (t, _) -> needles.any { t.contains(it, ignoreCase = true) } }
    }

    suspend fun run(api: RouterApi, d: UserManDialect): String {
        val out = StringBuilder()
        fun line(s: String = "") { out.appendLine(s) }
        line("== Logging audit (read-only) ==")
        line("generation=${d.generation}")

        // 0) هوية الإصدار
        guarded(out, "system/resource") {
            api.print("/system/resource").firstOrNull()?.let { r ->
                line("version=${r.str("version")} board=${r.str("board-name")} uptime=${r.str("uptime")} free-memory=${r.str("free-memory")} total-memory=${r.str("total-memory")}")
            }
        }
        guarded(out, "system/clock") { api.print("/system/clock").firstOrNull()?.let { c -> line("clock date=${c.str("date")} time=${c.str("time")} tz=${c.str("time-zone-name")}") } }

        // 1) ما هو موجود فعلاً
        line(); line("== inspect (children / add args) ==")
        for (p in listOf(
            listOf("system", "logging"), listOf("system", "logging", "action"),
            listOf("system", "logging", "add"), listOf("system", "logging", "action", "add"),
            listOf("tool", "user-manager"), listOf("tool", "user-manager", "log")
        )) {
            val names = UmSchemaAudit.children(api, p)
            line("[inspect ${p.joinToString("/")}] " + (names?.joinToString(", ") ?: "UNAVAILABLE (console/inspect rejected)"))
        }

        // 2) القواعد والوجهات
        line(); line("== /system/logging (rules) ==")
        val rules = guarded(out, "/system/logging") { api.print("/system/logging") }
        rules?.let { dumpRows(it.take(MAX_ROWS), out, "rows=${it.size}") }
        line(); line("== /system/logging/action ==")
        val actions = guarded(out, "/system/logging/action") { api.print("/system/logging/action") }
        actions?.let { dumpRows(it.take(MAX_ROWS), out, "rows=${it.size}") }
        // أي قاعدة تشير إلى وجهة غير موجودة (تضارب إعداد)
        if (rules != null && actions != null) {
            val names = actions.mapNotNull { it.str("name") }.toSet()
            val dangling = rules.filter { (it.str("action") ?: "") !in names }.map { it.str("action").orEmpty() }.distinct()
            line("rules referencing unknown action: " + (dangling.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "none"))
        }

        // 3) عيّنة /log
        line(); line("== /log ==")
        val log = guarded(out, "/log") { api.print("/log", props = listOf(".id", "time", "topics", "message")) }
        var topTopics: String? = null
        log?.let { rows ->
            val counts = topicCounts(rows)
            line("rows=${rows.size}")
            line("distinct topics sets (top 25): " + counts.take(25).joinToString(" | ") { "${it.first.ifEmpty { "-" }}×${it.second}" })
            val rel = relatedTopics(counts)
            line("UM/RADIUS/Hotspot/accounting topics present: " + (rel.takeIf { it.isNotEmpty() }?.joinToString(" | ") { "${it.first}×${it.second}" } ?: "NONE in current memory buffer"))
            line("time samples: " + rows.take(3).joinToString(" | ") { it.str("time").orEmpty() } + "  ...  " + rows.takeLast(2).joinToString(" | ") { it.str("time").orEmpty() })
            dumpRows(rows.takeLast(SAMPLE_ROWS), out, "last $SAMPLE_ROWS")
            topTopics = counts.firstOrNull { it.first.isNotEmpty() }?.first
        }

        // 4) مرشّح topics على الخادم: ثبّت بالقياس لا بالافتراض
        line(); line("== server-side filter proof (/log topics=<exact>) ==")
        if (topTopics != null && log != null) {
            val t: String = checkNotNull(topTopics)
            val filtered = guarded(out, "/log topics=$t") { api.print("/log", query = mapOf("topics" to t), props = listOf(".id", "topics")) }
            filtered?.let { f ->
                val exact = f.all { it.str("topics") == t }
                val expected = log.count { it.str("topics") == t }
                line("query topics=$t -> returned=${f.size} expected(exact match in full read)=$expected allExactMatch=$exact")
                line("verdict: " + if (f.size == expected && exact) "SERVER-SIDE EQUALITY FILTER WORKS" else "NOT PROVEN (returned set differs from local exact-match set)")
            }
        } else line("skipped (no /log rows with topics)")

        // 5) UM Log
        val umLogPath = d.auditPaths()[2]
        line(); line("== $umLogPath (UM log) ==")
        val um = guarded(out, umLogPath) { api.print(umLogPath) }
        um?.let { rows ->
            line("rows=${rows.size} fields=${rows.firstOrNull()?.keys?.joinToString(",") ?: "-"}")
            val types = rows.mapNotNull { (it["type"] as? JsonPrimitive)?.content }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(12)
            if (types.isNotEmpty()) line("distinct type: " + types.joinToString(" | ") { "${it.key}×${it.value}" })
            dumpRows(rows.takeLast(SAMPLE_ROWS), out, "last $SAMPLE_ROWS")
        }
        return out.toString().take(MAX_CHARS)
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.content

    private suspend fun <T> guarded(out: StringBuilder, what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) { throw e } catch (e: Exception) {
        out.appendLine("ERROR $what: ${e.message?.take(140)}"); null
    }

    private fun dumpRows(rows: List<JsonObject>, out: StringBuilder, header: String) {
        out.appendLine("  $header")
        rows.forEachIndexed { i, r ->
            out.appendLine("  #${i + 1} " + r.entries.joinToString("; ") { (k, v) ->
                val raw = (v as? JsonPrimitive)?.content.orEmpty()
                "$k=" + if (k in SECRET_KEYS) "***" else raw.take(90)
            })
        }
    }
}
