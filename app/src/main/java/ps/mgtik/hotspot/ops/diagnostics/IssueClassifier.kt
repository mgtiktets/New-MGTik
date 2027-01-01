package ps.mgtik.hotspot.ops.diagnostics

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

/** المجال: فصل أخطاء النظام عن أخطاء التطبيق عن أخطاء الشبكة (مطلب صريح في المواصفات). */
enum class IssueDomain { APP, SYSTEM, NETWORK }

enum class IssueCategory(val domain: IssueDomain) {
    APP_CRASH(IssueDomain.APP),
    APP_ANR(IssueDomain.APP),
    APP_ERROR(IssueDomain.APP),
    /** الراوتر رفض الأمر (الاتصال سليم، والأمر هو الفاشل). */
    ROUTER_COMMAND(IssueDomain.APP),
    /** تعذّر الوصول للراوتر (غير متصل، منفذ مغلق، مضيف غير قابل للوصول، مصادقة). */
    ROUTER_CONNECTION(IssueDomain.NETWORK),
    /** انتهت مهلة الاتصال أو العملية. */
    ROUTER_TIMEOUT(IssueDomain.NETWORK),
    CLOUD_ERROR(IssueDomain.NETWORK),
    NETWORK_ERROR(IssueDomain.NETWORK),
    /** قتل/إغلاق من النظام (ذاكرة، إعادة تشغيل، تبعية ماتت...). */
    SYSTEM_KILL(IssueDomain.SYSTEM),
    UNKNOWN_EXIT(IssueDomain.SYSTEM)
}

object IssueClassifier {

    private val ROUTER_TIMEOUT_CODES = setOf("ERR_TIMEOUT", "ERR_OPERATION_TIMEOUT", "TIMEOUT", "OPERATION_TIMEOUT")
    private val ROUTER_CONNECTION_CODES = setOf(
        "ERR_ROUTER_OFFLINE", "ERR_ROUTER_NOT_CONFIGURED", "ERR_ROUTER_HOST_UNREACHABLE", "ERR_ROUTER_PORT_CLOSED",
        "ERR_ROUTER_AUTH_FAILED", "ERR_ROUTER_REST_UNAVAILABLE", "ERR_ROUTER_SSL_UNTRUSTED", "ERR_ROUTER_PERMISSION_DENIED",
        "ERR_NETWORK_UNAVAILABLE", "CONNECTION_FAILED", "NOT_SENT"
    )

    fun categorize(e: OpsEvent): IssueCategory {
        val code = e.errorCode.orEmpty()
        return when {
            e.kind == OpsKind.ANR -> IssueCategory.APP_ANR
            e.kind == OpsKind.CRASH && code == ExitInfoMapper.CODE_UNKNOWN_EXIT -> IssueCategory.UNKNOWN_EXIT
            e.kind == OpsKind.CRASH && code in ExitInfoMapper.APP_FAULT_CODES -> IssueCategory.APP_CRASH
            e.kind == OpsKind.CRASH && code.startsWith("EXIT_") -> IssueCategory.SYSTEM_KILL
            e.kind == OpsKind.CRASH -> IssueCategory.APP_CRASH
            e.source == OpsSource.ROUTEROS && (e.status == OpsStatus.TIMEOUT || code in ROUTER_TIMEOUT_CODES) -> IssueCategory.ROUTER_TIMEOUT
            e.source == OpsSource.ROUTEROS && code in ROUTER_CONNECTION_CODES -> IssueCategory.ROUTER_CONNECTION
            e.source == OpsSource.ROUTEROS -> IssueCategory.ROUTER_COMMAND
            e.source == OpsSource.CLOUD -> IssueCategory.CLOUD_ERROR
            looksLikeNetwork(e) -> IssueCategory.NETWORK_ERROR
            else -> IssueCategory.APP_ERROR
        }
    }

    private fun looksLikeNetwork(e: OpsEvent): Boolean {
        val head = (e.stackTrace?.lineSequence()?.firstOrNull() ?: e.errorMessage).orEmpty()
        return NETWORK_EXCEPTIONS.any { head.contains(it) }
    }

    internal val NETWORK_EXCEPTIONS = listOf("UnknownHostException", "ConnectException", "SocketTimeoutException", "SocketException", "SSLException", "SSLHandshakeException", "NoRouteToHostException")

    /** مستوى المشكلة = أعلى خطورة لحدث فيها؛ الانهيار حرج دائماً. */
    fun severityOf(category: IssueCategory, eventSeverity: OpsSeverity): OpsSeverity = when (category) {
        IssueCategory.APP_CRASH, IssueCategory.APP_ANR -> OpsSeverity.CRITICAL
        else -> eventSeverity
    }
}
