package ps.mgtik.hotspot.ops.monitor

import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.ops.core.OpsLimits

/**
 * تحويل أجسام الطلب/الاستجابة إلى نص بتكلفة محدودة (يُنفَّذ على مسار الطلب فلا يجوز أن يتناسب مع حجم الجدول):
 * أول [MAX_ROWS] صفاً فقط ثم عدّاد الباقي. التنقية الكاملة (أسرار) تجري لاحقاً على خيط الكاتب في [ps.mgtik.hotspot.ops.core.OpsRecorder].
 */
object BodyRenderer {
    const val MAX_ROWS = 50
    private const val MAX_ARG_CHARS = 8_000

    fun rows(rows: List<JsonObject>): String {
        val sb = StringBuilder()
        var shown = 0
        for (r in rows) {
            if (shown >= MAX_ROWS || sb.length >= OpsLimits.MAX_BODY_CHARS) break
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(r.toString())
            shown++
        }
        if (rows.size > shown) sb.append("\n… (+").append(rows.size - shown).append(" rows not shown, total ").append(rows.size).append(')')
        return sb.toString().take(OpsLimits.MAX_BODY_CHARS * OpsLimits.PRE_REDACT_FACTOR)
    }

    /** `k=v k2="v with spaces"`، بالصيغة التي تفهمها تنقية الأسرار (مفاتيح password/token...). */
    fun args(attrs: Map<String, Any?>): String {
        val sb = StringBuilder()
        for ((k, v) in attrs) {
            if (sb.length >= MAX_ARG_CHARS) { sb.append(" …"); break }
            if (sb.isNotEmpty()) sb.append(' ')
            val s = v?.toString().orEmpty()
            sb.append(k).append('=').append(if (s.any { it.isWhitespace() || it == '"' }) "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" else s)
        }
        return sb.toString()
    }

    /** مسار + معاملات الاستعلام/الخصائص كما أُرسلت. */
    fun request(path: String, ref: String?, query: Map<String, String>, props: List<String>, attrs: Map<String, Any?>?): String {
        val sb = StringBuilder(path)
        ref?.let { sb.append(" ref=").append(it) }
        if (query.isNotEmpty()) sb.append(" ?").append(args(query))
        if (props.isNotEmpty()) sb.append(" props=").append(props.joinToString(","))
        if (!attrs.isNullOrEmpty()) sb.append(' ').append(args(attrs))
        return sb.toString()
    }
}
