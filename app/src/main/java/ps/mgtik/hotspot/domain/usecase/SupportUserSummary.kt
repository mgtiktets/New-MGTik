package ps.mgtik.hotspot.domain.usecase

/**
 * ملخص بيانات المستخدم المُرسَل داخل محادثة طلب الدعم (نقي). القيم المجهولة (null/فارغة) تُحذف أسطرها ولا يُعرض رقم افتراضي.
 * لا كلمة مرور فيه عمداً: المحادثة يطّلع عليها صاحب الطلب برمز التذكرة، فلا تُنشر بيانات دخول فيها.
 */
object SupportUserSummary {
    data class Labels(
        val heading: String, val username: String, val status: String, val packageName: String,
        val validityLeft: String, val dataUsage: String, val timeUsage: String
    )

    data class Data(
        val username: String, val status: String?, val packageName: String?,
        val validityLeft: String?, val dataUsage: String?, val timeUsage: String?
    )

    fun build(labels: Labels, data: Data): String = buildString {
        append(labels.heading)
        fun row(label: String, value: String?) {
            value?.trim()?.takeIf { it.isNotEmpty() }?.let { append('\n').append(label).append(": ").append(it) }
        }
        row(labels.username, data.username)
        row(labels.status, data.status)
        row(labels.packageName, data.packageName)
        row(labels.validityLeft, data.validityLeft)
        row(labels.dataUsage, data.dataUsage)
        row(labels.timeUsage, data.timeUsage)
    }

    /** «المستهلك / الحد»: الحد المجهول لا يُعرض (لا «غير محدد» مفترضة)؛ المستهلك المجهول ⇒ لا سطر. */
    fun usageText(used: String?, limit: String?): String? = when {
        used == null -> null
        limit == null -> used
        else -> "$used / $limit"
    }

    /** حالة مستخدم Hotspot كما تُعرف من حقول الراوتر نفسها: معطّل، أو بلغ حدّ البيانات/الوقت، وإلا نشط. */
    enum class HotspotState { DISABLED, EXHAUSTED, ACTIVE }

    /** حدّ Hotspot: 0 أو غير مقروء = بلا حدّ ⇒ null (لا يُعرض ولا يُحسب عليه). */
    fun hotspotLimit(value: Long?): Long? = value?.takeIf { it > 0L }

    fun hotspotState(
        disabled: Boolean, usedBytes: Long, limitBytes: Long?, usedUptimeSeconds: Long?, limitUptimeSeconds: Long?
    ): HotspotState = when {
        disabled -> HotspotState.DISABLED
        limitBytes != null && usedBytes >= limitBytes -> HotspotState.EXHAUSTED
        limitUptimeSeconds != null && usedUptimeSeconds != null && usedUptimeSeconds >= limitUptimeSeconds -> HotspotState.EXHAUSTED
        else -> HotspotState.ACTIVE
    }
}
