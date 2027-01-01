package ps.mgtik.hotspot.domain.usecase

/**
 * مواصفات حقول تعديل Hotspot (المستخدمون والبروفايلات) كما يقبلها RouterOS، ومحلّل رفض الراوتر.
 * قيم «المسح» هي افتراضيات RouterOS الموثّقة للخاصية؛ ما له افتراضي غير فارغ بلا قيمة «لا شيء» يمنع إفراغه ([ClearRule.Forbidden]).
 */
object HotspotEditSpecs {

    object U {
        const val NAME = "name"; const val PASSWORD = "password"; const val PROFILE = "profile"; const val COMMENT = "comment"
        const val LIMIT_UPTIME = "limitUptime"; const val LIMIT_TOTAL = "limitBytesTotal"; const val LIMIT_IN = "limitBytesIn"
        const val LIMIT_OUT = "limitBytesOut"; const val EMAIL = "email"; const val MAC = "mac"; const val ADDRESS = "address"; const val SERVER = "server"
    }

    object P {
        const val NAME = "name"; const val RATE = "rateLimit"; const val SHARED = "sharedUsers"; const val SESSION = "sessionTimeout"
        const val IDLE = "idleTimeout"; const val KEEPALIVE = "keepaliveTimeout"; const val POOL = "addressPool"
        const val AUTOREFRESH = "statusAutorefresh"; const val MAC_COOKIE_TIMEOUT = "macCookieTimeout"; const val ADD_MAC_COOKIE = "addMacCookie"
        const val PROXY = "transparentProxy"; const val ON_LOGIN = "onLogin"; const val ON_LOGOUT = "onLogout"
    }

    val USER: List<FieldSpec> = listOf(
        FieldSpec(U.NAME, "name", FieldKind.NAME, required = true, readOnlyOnEdit = true),
        FieldSpec(U.PASSWORD, "password", FieldKind.SECRET),
        FieldSpec(U.PROFILE, "profile", FieldKind.PROFILE_REF, ClearRule.Forbidden, required = true),
        FieldSpec(U.COMMENT, "comment", FieldKind.TEXT),
        FieldSpec(U.LIMIT_UPTIME, "limit-uptime", FieldKind.TIME, ClearRule.ToValue("0s"), unsetAliases = setOf("0s", "0")),
        FieldSpec(U.LIMIT_TOTAL, "limit-bytes-total", FieldKind.BYTES, ClearRule.ToValue("0"), unsetAliases = setOf("0")),
        FieldSpec(U.LIMIT_IN, "limit-bytes-in", FieldKind.BYTES, ClearRule.ToValue("0"), unsetAliases = setOf("0")),
        FieldSpec(U.LIMIT_OUT, "limit-bytes-out", FieldKind.BYTES, ClearRule.ToValue("0"), unsetAliases = setOf("0")),
        FieldSpec(U.EMAIL, "email", FieldKind.EMAIL),
        FieldSpec(U.MAC, "mac-address", FieldKind.MAC, ClearRule.ToValue("00:00:00:00:00:00"), unsetAliases = setOf("00:00:00:00:00:00")),
        FieldSpec(U.ADDRESS, "address", FieldKind.IPV4, ClearRule.ToValue("0.0.0.0"), unsetAliases = setOf("0.0.0.0")),
        FieldSpec(U.SERVER, "server", FieldKind.TEXT, ClearRule.ToValue("all"), unsetAliases = setOf("all"))
    )

    val PROFILE: List<FieldSpec> = listOf(
        FieldSpec(P.NAME, "name", FieldKind.NAME, required = true, readOnlyOnEdit = true),
        FieldSpec(P.RATE, "rate-limit", FieldKind.RATE),
        FieldSpec(P.SHARED, "shared-users", FieldKind.SHARED_USERS, ClearRule.Forbidden),
        FieldSpec(P.SESSION, "session-timeout", FieldKind.TIME, ClearRule.ToValue("0s"), unsetAliases = setOf("0s", "0")),
        FieldSpec(P.IDLE, "idle-timeout", FieldKind.TIME_OR_NONE, ClearRule.ToValue("none"), unsetAliases = setOf("none")),
        FieldSpec(P.KEEPALIVE, "keepalive-timeout", FieldKind.TIME_OR_NONE, ClearRule.Forbidden),
        FieldSpec(P.POOL, "address-pool", FieldKind.TEXT, ClearRule.ToValue("none"), unsetAliases = setOf("none")),
        FieldSpec(P.AUTOREFRESH, "status-autorefresh", FieldKind.TIME, ClearRule.Forbidden),
        FieldSpec(P.MAC_COOKIE_TIMEOUT, "mac-cookie-timeout", FieldKind.TIME, ClearRule.Forbidden),
        FieldSpec(P.ADD_MAC_COOKIE, "add-mac-cookie", FieldKind.YES_NO, ClearRule.Forbidden),
        FieldSpec(P.PROXY, "transparent-proxy", FieldKind.YES_NO, ClearRule.Forbidden),
        FieldSpec(P.ON_LOGIN, "on-login", FieldKind.MULTILINE),
        FieldSpec(P.ON_LOGOUT, "on-logout", FieldKind.MULTILINE)
    )
}

/** سبب فشل الحفظ كما فهمناه من نص رفض الراوتر. */
data class RouterRejection(
    /** معرّف حقل النموذج المعني إن أمكن استنتاجه من النص؛ null = رفض عام للعملية. */
    val fieldId: String?,
    /** العنصر لم يعد موجوداً على الراوتر (حُذف أثناء التعديل). */
    val itemMissing: Boolean,
    /** نص الراوتر كما وصل (مقصوص). */
    val detail: String
)

object RouterRejectionParser {
    private val MISSING = Regex("no such item|no such command or directory|not found", RegexOption.IGNORE_CASE)
    private val SUCH_NAME = Regex("already have such (user|profile)", RegexOption.IGNORE_CASE)

    /**
     * يستنتج الحقل من أسماء خصائص RouterOS الواردة في الرسالة («invalid value for argument address»،
     * «input does not match any value of profile»...). الأطول أولاً وبحدود لا تلتبس فيها `address` مع `mac-address`/`address-pool`.
     */
    fun parse(message: String, specs: List<FieldSpec>): RouterRejection {
        val text = message.trim().take(160)
        if (MISSING.containsMatchIn(text)) return RouterRejection(null, true, text)
        if (SUCH_NAME.containsMatchIn(text)) {
            specs.firstOrNull { it.kind == FieldKind.NAME }?.let { return RouterRejection(it.id, false, text) }
        }
        val hit = specs.filter { it.kind != FieldKind.NAME }.sortedByDescending { it.wire.length }.firstOrNull {
            Regex("(?<![A-Za-z0-9-])" + Regex.escape(it.wire) + "(?![A-Za-z0-9-])", RegexOption.IGNORE_CASE).containsMatchIn(text)
        }
        return RouterRejection(hit?.id, false, text)
    }
}
