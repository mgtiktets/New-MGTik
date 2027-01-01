package ps.mgtik.hotspot.ops.core

/** أسماء الحقول السرية، مقارنةً بعد توحيد الشكل (بلا `-`/`_`/`.` وبأحرف صغيرة) فتغطي `pre-shared-key` و`preSharedKey` معاً. */
object SecretKeys {
    private val NORMALIZED = setOf(
        "password", "secret", "community", "key", "privatekey", "psk", "presharedkey", "passphrase", "wpapresharedkey", "wpa2presharedkey",
        "authenticationpassword", "encryptionpassword", "token", "apikey", "httpproxypassword", "snifferpassword",
        "accesstoken", "refreshtoken", "idtoken", "authorization", "proxyauthorization", "clientsecret", "cookie", "setcookie"
    )

    fun normalize(key: String): String = buildString(key.length) { for (c in key) if (c != '-' && c != '_' && c != '.') append(c.lowercaseChar()) }
    fun isSecret(key: String): Boolean = normalize(key) in NORMALIZED
}

/**
 * تنقية النصوص التشغيلية قبل أي حفظ أو تصدير: أزواج `key=value` بأسلوب RouterOS/Binary API، وحقول JSON،
 * وترويسات المصادقة، وبيانات الاعتماد داخل عناوين URL، وأنماط الرموز المعروفة (Google/JWT/Bearer/Basic).
 * دالة نقية ومتكررة الأمان (تطبيقها مرتين يعطي النتيجة نفسها).
 */
object OpsRedactor {
    const val MASK = "***"

    private val KV = Regex("""(?<![\w.-])([A-Za-z0-9._-]+)=("(?:[^"\\]|\\.)*"|\S*)""")
    private val JSON_KV = Regex("""("([A-Za-z0-9_.-]+)"\s*:\s*)("(?:[^"\\]|\\.)*"|[^,}\]\s]+)""")
    private val HEADER = Regex("""(?im)^(\s*(?:authorization|proxy-authorization|cookie|set-cookie|x-api-key|x-auth-token)\s*:\s*)(.+)$""")
    private val URL_CRED = Regex("""(://[^/\s:@]+:)([^@/\s]+)(@)""")
    private val BEARER = Regex("""(?i)\b(Bearer|Basic)\s+[A-Za-z0-9._~+/=-]{8,}""")
    private val GOOGLE_KEY = Regex("""AIza[0-9A-Za-z_-]{20,}""")
    private val OAUTH = Regex("""ya29\.[0-9A-Za-z_-]+""")
    private val JWT = Regex("""eyJ[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]*""")

    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var s = HEADER.replace(text) { it.groupValues[1] + MASK }
        s = JSON_KV.replace(s) { m -> if (SecretKeys.isSecret(m.groupValues[2])) "${m.groupValues[1]}\"$MASK\"" else m.value }
        s = KV.replace(s) { m -> if (SecretKeys.isSecret(m.groupValues[1])) "${m.groupValues[1]}=$MASK" else m.value }
        s = URL_CRED.replace(s) { it.groupValues[1] + MASK + it.groupValues[3] }
        s = BEARER.replace(s) { "${it.groupValues[1]} $MASK" }
        s = GOOGLE_KEY.replace(s, MASK)
        s = OAUTH.replace(s, MASK)
        s = JWT.replace(s, MASK)
        return s
    }

    /** يقتطع نصاً طويلاً مع علامة تُبيّن حجم ما حُذف. */
    fun cap(text: String, maxChars: Int): String =
        if (text.length <= maxChars) text else text.substring(0, maxChars) + "\n…[truncated ${text.length - maxChars} chars]"

    /** اقتطاع أولي (لتحديد كلفة التنقية) ثم تنقية ثم الاقتطاع النهائي. */
    fun sanitizeBody(text: String?, maxChars: Int): String? {
        if (text == null) return null
        val pre = if (text.length > maxChars * OpsLimits.PRE_REDACT_FACTOR) text.substring(0, maxChars * OpsLimits.PRE_REDACT_FACTOR) else text
        return cap(redact(pre), maxChars)
    }

    /** نسخة آمنة من الحدث: كل الحقول النصية الحرة تُنقّى وتُقتطع. */
    fun sanitize(e: OpsEvent): OpsEvent = e.copy(
        operation = sanitizeBody(e.operation, OpsLimits.MAX_SHORT_CHARS).orEmpty(),
        module = sanitizeBody(e.module, OpsLimits.MAX_SHORT_CHARS),
        target = sanitizeBody(e.target, OpsLimits.MAX_SHORT_CHARS),
        requestBody = sanitizeBody(e.requestBody, OpsLimits.MAX_BODY_CHARS),
        responseBody = sanitizeBody(e.responseBody, OpsLimits.MAX_BODY_CHARS),
        errorMessage = sanitizeBody(e.errorMessage, OpsLimits.MAX_MESSAGE_CHARS),
        stackTrace = sanitizeBody(e.stackTrace, OpsLimits.MAX_STACK_CHARS)
    )
}
