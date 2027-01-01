package ps.mgtik.hotspot.domain.usecase

/**
 * نص مشاركة بيانات مستخدم (دالة نقية، بلا Android): اسم المستخدم، كلمة المرور، الحالة، وإن كان استُخدم/فُعِّل من قبل فإحصاءاته
 * (وقت البدء، المدة المتبقية، إجمالي الاستخدام، وقت الاستخدام الفعلي). كل قيمة غير معروفة تُحذف سطرها كاملاً (لا أصفار ولا تخمين)،
 * ما عدا كلمة المرور التي يظهر سطرها دائماً بقيمة [unavailable] إن تعذّرت، كي لا يظن المستلم أنها فارغة عن قصد.
 */
object UserShareText {
    data class Labels(
        val username: String, val password: String, val status: String,
        val start: String, val remaining: String, val total: String, val uptime: String
    )

    /** قيم مُنسَّقة للعرض؛ null = غير معروفة فيُحذف سطرها. */
    data class Usage(val start: String?, val remaining: String?, val total: String?, val uptime: String?) {
        val isEmpty: Boolean get() = start == null && remaining == null && total == null && uptime == null
    }

    fun build(
        labels: Labels, username: String, password: String?, statusText: String,
        usage: Usage?, unavailable: String = "—"
    ): String = buildString {
        append(labels.username).append(": ").append(username).append('\n')
        append(labels.password).append(": ").append(password?.takeIf { it.isNotBlank() } ?: unavailable).append('\n')
        append(labels.status).append(": ").append(statusText)
        if (usage != null) {
            usage.start?.let { append('\n').append(labels.start).append(": ").append(it) }
            usage.remaining?.let { append('\n').append(labels.remaining).append(": ").append(it) }
            usage.total?.let { append('\n').append(labels.total).append(": ").append(it) }
            usage.uptime?.let { append('\n').append(labels.uptime).append(": ").append(it) }
        }
    }
}
