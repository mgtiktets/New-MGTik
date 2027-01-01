package ps.mgtik.hotspot.ops.history

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import ps.mgtik.hotspot.ops.core.OpsRedactor

/** حالة التغيير كما يعلّمها RouterOS: U قابل للتراجع، R تُرووجع عنه، F أُجري في الوضع الآمن. */
enum class ChangeState { UNDOABLE, REDOABLE, FLOATING, UNKNOWN }

/** سطر من `/system/history`. [time] نص الراوتر كما هو (صيغته تختلف بين v6 وv7، وبتوقيت الراوتر). */
data class RouterChange(
    val action: String,
    val by: String,
    val time: String,
    val policy: String,
    val state: ChangeState,
    /** أمر الراوتر الذي طبّق التغيير، منقّى من الأسرار. للعرض فقط. */
    val redo: String,
    /** أمر الراوتر الذي يتراجع عنه، منقّى من الأسرار. للعرض فقط: التطبيق لا ينفّذه. */
    val undo: String,
    val trace: String
)

data class ChangeFilter(val query: String = "", val user: String? = null, val state: ChangeState? = null)

object SystemHistoryParser {
    const val PATH = "/system/history"
    val PROPS = listOf("action", "by", "policy", "time", "redo", "undo", "undoable", "redoable", "floating-undo", "trace")

    /** يحافظ على ترتيب الراوتر. الأسرار تُنقّى هنا فلا يصل نص خام إلى الواجهة أو النسخ. */
    fun parse(rows: List<JsonObject>): List<RouterChange> = rows.mapNotNull { row ->
        fun s(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        fun flag(key: String) = s(key).lowercase().let { it == "true" || it == "yes" }
        val action = s("action")
        val redo = s("redo")
        val undo = s("undo")
        if (action.isEmpty() && redo.isEmpty() && undo.isEmpty()) return@mapNotNull null
        RouterChange(
            action = OpsRedactor.redact(action), by = s("by"), time = s("time"), policy = s("policy"),
            state = when {
                flag("floating-undo") -> ChangeState.FLOATING
                flag("redoable") -> ChangeState.REDOABLE
                flag("undoable") -> ChangeState.UNDOABLE
                else -> ChangeState.UNKNOWN
            },
            redo = OpsRedactor.redact(redo), undo = OpsRedactor.redact(undo), trace = OpsRedactor.redact(s("trace"))
        )
    }

    fun filter(items: List<RouterChange>, f: ChangeFilter): List<RouterChange> {
        val q = f.query.trim()
        return items.filter { c ->
            (f.user == null || c.by == f.user) && (f.state == null || c.state == f.state) &&
                (q.isEmpty() || listOf(c.action, c.by, c.time, c.redo, c.undo).any { it.contains(q, ignoreCase = true) })
        }
    }

    /** نص للنسخ/المشاركة. */
    fun report(items: List<RouterChange>): String = items.joinToString("\n\n") { c ->
        buildString {
            append(c.time).append("  ").append(c.by.ifEmpty { "?" }).append("  ").append(c.action)
            if (c.redo.isNotEmpty()) append("\n  redo: ").append(c.redo)
            if (c.undo.isNotEmpty()) append("\n  undo: ").append(c.undo)
        }
    }
}
