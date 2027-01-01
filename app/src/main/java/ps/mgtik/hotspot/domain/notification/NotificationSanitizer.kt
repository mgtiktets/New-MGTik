package ps.mgtik.hotspot.domain.notification

/**
 * NotificationSanitizer - تنقية النصوص التشخيصية قبل تخزينها في سجل الإشعارات (§4.3).
 * يزيل: كلمات المرور والرموز والأسرار (key=value / JSON / ترويسات Authorization)، بيانات الاعتماد داخل الروابط،
 * عناوين IPv4 (بيانات اتصال الراوتر)، المسارات المطلقة (تُختصر لاسم الملف)، والسلاسل الطويلة الشبيهة بالرموز.
 * ثم يزيل محارف التحكم ويقصّ الطول. دالة نقية بلا اعتماد على Android.
 */
object NotificationSanitizer {
    const val MAX_DETAIL_LENGTH = 500
    const val MASK = "***"

    private const val SECRET_KEYS =
        "password|passwd|pass|pwd|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|credentials?|authorization|cookie"

    // "password": "x" | password=x | password: x (القيمة حتى فاصل/فراغ/نهاية)
    private val keyValue = Regex(
        "(?i)(?<![A-Za-z0-9_])(\"?(?:$SECRET_KEYS)\"?\\s*[:=]\\s*)((?:bearer|basic)\\s+[^\\s,;&}\\]]+|\"[^\"]*\"|'[^']*'|[^\\s,;&}\\]]+)"
    )
    private val bearer = Regex("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]{6,}")
    private val urlCreds = Regex("(?i)\\b([a-z][a-z0-9+.-]*://)[^\\s/@:]+(?::[^\\s/@]*)?@")
    private val ipv4 = Regex("\\b(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?::\\d{1,5})?\\b")
    // مسارات نظام الملفات فقط (لا أوامر RouterOS مثل /ip/hotspot/user): تُختصر لاسم الملف
    private val absPath = Regex("(?<![A-Za-z0-9])/(?:data|storage|sdcard|mnt|home|Users|var|tmp|proc|system|cache)(?:/[^\\s/]+)*/([^\\s/]+)")
    // سلسلة طويلة تحوي رقماً (رمز/مفتاح)؛ رموز الأخطاء الثابتة (ERR_X_Y بلا أرقام) لا تُمسّ
    private val longToken = Regex("\\b(?=[A-Za-z0-9_\\-+/=]*\\d)[A-Za-z0-9_\\-+/=]{32,}\\b")
    private val control = Regex("[\\p{Cntrl}&&[^\\n\\t]]")
    private val spaces = Regex("[ \\t]{2,}")

    /** يُرجع null للمدخل الفارغ؛ وإلا نصاً منقّى ومقصوصاً بطول أقصاه [MAX_DETAIL_LENGTH]. */
    fun sanitize(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var s = raw
        s = urlCreds.replace(s) { it.groupValues[1] + MASK + "@" }
        s = keyValue.replace(s) { it.groupValues[1] + MASK }
        s = bearer.replace(s) { it.groupValues[1] + " " + MASK }
        s = ipv4.replace(s, MASK)
        s = absPath.replace(s) { it.groupValues[1] }
        s = longToken.replace(s, MASK)
        s = control.replace(s, " ")
        s = spaces.replace(s, " ").trim()
        if (s.isEmpty()) return null
        return if (s.length > MAX_DETAIL_LENGTH) s.take(MAX_DETAIL_LENGTH - 1) + "…" else s
    }
}
