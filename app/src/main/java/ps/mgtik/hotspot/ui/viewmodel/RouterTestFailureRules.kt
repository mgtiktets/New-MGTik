package ps.mgtik.hotspot.ui.viewmodel

import ps.mgtik.hotspot.core.result.ApiError

/**
 * أي خطوة اختبار فشلت لكل سبب (وصول ← مصادقة ← قراءة):
 * - مضيف غير قابل للوصول/مهلة/فشل اتصال/منفذ مغلق = فشل الوصول؛ المصادقة والقراءة لم تُجرَيا (IDLE).
 * - TLS handshake وREST غير متاح وفشل المصادقة = الوصول نجح والمصادقة فشلت.
 * - HTTP 5xx بعد الاتصال = الوصول نجح، المصادقة لم تُثبَت (IDLE)، والقراءة فشلت.
 * - صلاحيات غير كافية = الوصول والمصادقة نجحا والقراءة فشلت.
 */
internal object RouterTestFailureRules {
    fun statuses(code: String?): List<TestStepStatus> = when {
        code == ApiError.CODE_ROUTER_AUTH_FAILED ||
            code == ApiError.CODE_ROUTER_REST_UNAVAILABLE ||
            code == ApiError.CODE_ROUTER_SSL_UNTRUSTED ->
            listOf(TestStepStatus.SUCCESS, TestStepStatus.ERROR, TestStepStatus.IDLE)
        code == ApiError.CODE_ROUTER_PERMISSION_DENIED ->
            listOf(TestStepStatus.SUCCESS, TestStepStatus.SUCCESS, TestStepStatus.ERROR)
        code != null && code.startsWith(ApiError.CODE_HTTP_ERROR) ->
            listOf(TestStepStatus.SUCCESS, TestStepStatus.IDLE, TestStepStatus.ERROR)
        else -> listOf(TestStepStatus.ERROR, TestStepStatus.IDLE, TestStepStatus.IDLE)
    }
}
