package ps.mgtik.hotspot.domain.broadband

import java.time.LocalDate

/**
 * حالة اشتراك PPP المحفوظة **على الراوتر** داخل تعليق الحساب: معرّف ثابت (يصمد لإعادة التسمية)، تاريخ الانتهاء،
 * التعليق اليدوي، ورقم مراجعة. الأسماء والهواتف والملاحظات ليست هنا: تبقى في التطبيق.
 * الصيغة: `{mgtik id=1a2b3c4d exp=2027-01-31 hold rev=1798400000}` ويُحفظ أي نص آخر في التعليق كما هو.
 */
data class SubscriptionTag(val id: String, val end: Long?, val hold: Boolean, val rev: Long) {
    fun text() = buildString {
        append("{mgtik id=").append(id)
        if (end != null) append(" exp=").append(LocalDate.ofEpochDay(end))
        if (hold) append(" hold")
        append(" rev=").append(rev).append('}')
    }

    companion object {
        private val PATTERN = Regex("""\{mgtik id=([0-9a-f]{8})(?: exp=(\d{4}-\d{2}-\d{2}))?( hold)? rev=(\d{1,12})\}""")

        private val ANY = Regex("""\{mgtik [^}]*\}""")

        /** وسم عُدّل يدوياً أو تكرر: لا يُعتمد عليه. */
        fun broken(comment: String) = "{mgtik " in comment && parse(comment) == null

        fun parse(comment: String): SubscriptionTag? = ANY.findAll(comment).singleOrNull()?.let { PATTERN.matchEntire(it.value) }?.let { m ->
            val end = m.groupValues[2].takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it).toEpochDay() }.getOrNull() ?: return null }
            SubscriptionTag(m.groupValues[1], end, m.groupValues[3].isNotEmpty(), m.groupValues[4].toLong())
        }

        /** يستبدل الوسم ويبقي نص المشغل. */
        fun apply(comment: String, tag: SubscriptionTag): String {
            val rest = ANY.replace(comment, "").trim()
            return if (rest.isEmpty()) tag.text() else "$rest ${tag.text()}"
        }

        /** تعليق بترميز لا يُقرأ (مثل عربي من Winbox): إعادة كتابته تتلفه. */
        fun writable(comment: String) = '\uFFFD' !in comment
    }
}
