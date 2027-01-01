package ps.mgtik.hotspot.domain.usecase

/**
 * نص «نسخ بيانات مستخدم Hotspot» (دالة نقية بلا Android): اسم المستخدم، كلمة المرور، الوقت المستخدم، إجمالي الاستهلاك، التعليق.
 * حقائق Hotspot: لا وقت بدء ولا صلاحية بتاريخ، فالوقت هنا هو مدة الاتصال التراكمية (uptime) والاستهلاك = رفع + تنزيل منذ آخر تصفير.
 * كلمة المرور يظهر سطرها دائماً ([unavailable] إن كانت فارغة)؛ الوقت والتعليق يُحذف سطرهما كاملاً إن لم يكونا معروفين (لا أصفار ولا تخمين).
 */
object HotspotUserCopyText {
    data class Labels(val username: String, val password: String, val time: String, val total: String, val comment: String)

    fun build(
        labels: Labels, username: String, password: String?, time: String?, total: String, comment: String?,
        unavailable: String = "—"
    ): String = buildString {
        append(labels.username).append(": ").append(username).append('\n')
        append(labels.password).append(": ").append(password?.takeIf { it.isNotBlank() } ?: unavailable)
        time?.takeIf { it.isNotBlank() }?.let { append('\n').append(labels.time).append(": ").append(it) }
        append('\n').append(labels.total).append(": ").append(total)
        comment?.trim()?.takeIf { it.isNotEmpty() }?.let { append('\n').append(labels.comment).append(": ").append(it) }
    }
}
