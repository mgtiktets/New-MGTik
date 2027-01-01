package ps.mgtik.hotspot.data.userman

import ps.mgtik.hotspot.core.result.ApiError

/** حالة خدمة User Manager. تخص وحدة UM وحدها ولا تؤثر على تشغيل التطبيق أو بقية الوحدات. */
enum class UmAvailability {
    UNKNOWN, DISCOVERING, AVAILABLE,
    NOT_INSTALLED,
    /** مثبت لكنه غير جاهز (معطّل أو Consumer غير صالح). */
    UNAVAILABLE,
    UNSUPPORTED, PERMISSION_DENIED,
    ROUTER_OFFLINE,
    /** فشلت عملية الفحص نفسها: لا نعرف إن كانت الخدمة مثبتة. */
    CHECK_FAILED
}

fun umAvailabilityOf(packageInstalled: Boolean, ready: Boolean): UmAvailability = when {
    !packageInstalled -> UmAvailability.NOT_INSTALLED
    !ready -> UmAvailability.UNAVAILABLE
    else -> UmAvailability.AVAILABLE
}

fun umAvailabilityOfError(code: String): UmAvailability = when {
    code == ApiError.CODE_ROUTER_PERMISSION_DENIED -> UmAvailability.PERMISSION_DENIED
    code == UserManSource.ERR_ROUTER_VERSION_UNKNOWN -> UmAvailability.UNSUPPORTED
    code == ApiError.CODE_ROUTER_OFFLINE || code == ApiError.CODE_ROUTER_NOT_CONFIGURED ||
        ApiError.isRouterConnectivityCode(code) -> UmAvailability.ROUTER_OFFLINE
    else -> UmAvailability.CHECK_FAILED
}
