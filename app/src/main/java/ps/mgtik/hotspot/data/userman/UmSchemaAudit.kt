package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi

/**
 * تدقيق مصادر بيانات User Manager على الراوتر الحقيقي (قراءة فقط، لا كتابة إطلاقاً) لاستخراج «الواقع» بدل الافتراض:
 *  1. `/console/inspect` يسرد الأوامر والقوائم الفرعية الموجودة فعلاً تحت tool/user-manager (وتحت user وsession وlog) على هذا الإصدار.
 *  2. لكل مسار ارتباط مستخدم/باقة يعلنه الراوتر فعلياً نحاول print؛ لا نخلط profile-limitation (ربط باقة بقيد) مع إسناد باقة لمستخدم.
 *  3. صف المستخدم نفسه وجلساته وسجلاته: أسماء الحقول الحقيقية وقيم الحالة/النوع المميّزة.
 * الناتج نص واحد يُنسخ ويُرسل؛ كلمات المرور تُحجب. لا يُحمّل التقرير أكثر من [MAX_ROWS] صفوف لكل مصدر.
 */
internal object UmSchemaAudit {
    private const val MAX_ROWS = 4
    private const val MAX_CHARS = 14_000
    private val SECRET_KEYS = setOf("password", "shared-secret", "wireless-psk", "private-key")

    suspend fun run(api: RouterApi, d: UserManDialect, username: String): String {
        val out = StringBuilder()
        fun line(s: String = "") { out.appendLine(s) }
        line("== UM schema audit (read-only) ==")
        line("generation=${d.generation} user=$username")
        val (userPath, sessionPath, logPath) = d.auditPaths()

        // 1) ما هو موجود فعلاً على هذا الراوتر
        val umPath = userPath.removePrefix("/").split('/').dropLast(1)          // tool,user-manager
        val discovered = mutableMapOf<String, List<String>>()
        for (p in listOf(umPath, umPath + "user", umPath + "session", umPath + "log")) {
            val names = children(api, p)
            discovered[p.joinToString(",")] = names ?: emptyList()
            line("[inspect ${p.joinToString("/")}] " + (names?.joinToString(", ") ?: "UNAVAILABLE (console/inspect rejected)"))
        }
        // وسائط print للمستخدم (توضح المرشحات المدعومة)
        children(api, umPath + "user" + "print")?.let { line("[inspect user/print args] " + it.joinToString(", ")) }

        // 2) مسارات ارتباط المستخدم بالباقات التي أعلنها الراوتر (إن وجدت)
        val base = userPath.substringBeforeLast('/')                              // /tool/user-manager
        val dynamic = (discovered[(umPath + "user").joinToString(",")].orEmpty().filter { it.contains("profile", true) }.map { "${userPath}/$it" } +
            discovered[umPath.joinToString(",")].orEmpty().filter { it.contains("profile", true) && it != "profile" && it != "profile-limitation" }.map { "$base/$it" })
        // لا نجرّب مسارات ثابتة أو متوقعة؛ بعض إصدارات User Manager لا تملك user-profile.
        // نعرض فقط المسارات التي أعلن عنها الراوتر عبر inspect فعلياً.
        val candidates = dynamic.distinct()
        line()
        line("== candidate assignment sources ==")
        for (path in candidates) section(api, path, mapOf("username" to username), listOf("user", "customer", "name"), out)

        // 3) صف المستخدم الفعلي (كل الحقول كما يعيدها الراوتر)
        line()
        line("== user row (all fields) ==")
        dump(try { api.print(userPath, query = mapOf("username" to username)) } catch (e: CancellationException) { throw e } catch (e: Exception) { return fail(out, "user", e) }, out)

        // 4) الجلسات
        line()
        section(api, sessionPath, mapOf("user" to username), emptyList(), out, distinct = listOf("status", "active", "state"))

        // 5) السجلات: نجرب مرشّح المستخدم على الراوتر ثم نسجّل ما رُفض
        line()
        section(api, logPath, mapOf("user" to username), emptyList(), out, distinct = listOf("topics", "type", "message"))
        return out.toString().take(MAX_CHARS)
    }

    internal suspend fun children(api: RouterApi, path: List<String>): List<String>? = try {
        api.raw("/console/inspect", attrs = mapOf("request" to "child", "path" to path.joinToString(",")))
            .mapNotNull { r -> (r["name"] as? JsonPrimitive)?.content }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    private suspend fun section(
        api: RouterApi, path: String, query: Map<String, String>, fallbackQueryKeys: List<String>, out: StringBuilder, distinct: List<String> = emptyList()
    ) {
        out.appendLine("[$path] query=$query")
        val rows = try { api.print(path, query = query) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            out.appendLine("  ERROR: ${e.message?.take(120)}"); return
        }
        out.appendLine("  rows=${rows.size} fields=${rows.firstOrNull()?.keys?.joinToString(",") ?: "-"}")
        distinct.forEach { k ->
            val vals = rows.mapNotNull { (it[k] as? JsonPrimitive)?.content }.distinct().take(8)
            if (vals.isNotEmpty() && k != "message") out.appendLine("  distinct $k: ${vals.joinToString(" | ")}")
        }
        dump(rows.take(MAX_ROWS), out)
    }

    private fun dump(rows: List<JsonObject>, out: StringBuilder) {
        rows.forEachIndexed { i, r ->
            out.appendLine("  #${i + 1} " + r.entries.joinToString("; ") { (k, v) ->
                val raw = (v as? JsonPrimitive)?.content.orEmpty()
                "$k=" + if (k in SECRET_KEYS) "***" else raw.take(80)
            })
        }
    }

    private fun fail(out: StringBuilder, what: String, e: Exception): String {
        out.appendLine("ERROR reading $what: ${e.message?.take(160)}")
        return out.toString()
    }
}
