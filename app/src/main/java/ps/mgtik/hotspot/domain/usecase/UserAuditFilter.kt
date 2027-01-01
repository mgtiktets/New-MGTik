package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.AuditLog

/**
 * UserAuditFilter - ربط سجل التدقيق المحلي بمستخدم واحد.
 * المطابقة على «كلمة» كاملة لاسم المستخدم (لا جزء من اسم آخر: ali لا تطابق ali2 ولا khalid)، وبمعرّف السجل حرفياً.
 */
object UserAuditFilter {

    private fun isNameChar(c: Char) = c.isLetterOrDigit() || c == '.' || c == '_' || c == '-' || c == '@'

    /** فاصل بعد الاسم: نهاية النص أو محرف غير اسمي، أو '.'/'-' الختامية (نهاية جملة) غير المتبوعة بمحرف اسمي. */
    private fun endsToken(text: String, end: Int): Boolean {
        val c = text.getOrNull(end) ?: return true
        if (!isNameChar(c)) return true
        if (c == '.' || c == '-') {
            val next = text.getOrNull(end + 1)
            return next == null || !isNameChar(next)
        }
        return false
    }

    fun containsToken(text: String, token: String): Boolean {
        if (token.isBlank()) return false
        var from = 0
        while (true) {
            val i = text.indexOf(token, from, ignoreCase = true)
            if (i < 0) return false
            val startsToken = i == 0 || !isNameChar(text[i - 1])
            if (startsToken && endsToken(text, i + token.length)) return true
            from = i + 1
        }
    }

    fun matches(detail: String, username: String, recordUuid: String?): Boolean =
        containsToken(detail, username) || (!recordUuid.isNullOrBlank() && detail.contains(recordUuid))

    fun filter(logs: List<AuditLog>, username: String, recordUuid: String?, limit: Int): List<AuditLog> =
        logs.filter { matches(it.detail, username, recordUuid) }.take(limit)
}
