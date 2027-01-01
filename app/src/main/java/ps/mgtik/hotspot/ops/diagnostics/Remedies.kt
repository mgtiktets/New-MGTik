package ps.mgtik.hotspot.ops.diagnostics

/** إجراء علاجي يُعرض بجانب خطوة تشخيص. لا ينفّذ شيئاً بنفسه: أوامر Terminal تُدرَج في المحرر وتُنفَّذ بقرار المستخدم. */
sealed interface RemedyAction {
    data class InsertTemplate(val templateId: String) : RemedyAction
    data object OpenConnectionDiagnostics : RemedyAction
}

/**
 * يربط رمز خطوة التشخيص بإجراء فعلي حيث يوجد إجراء مناسب فقط. كل قوالب Terminal هنا للقراءة (print) ويتحقق الاختبار من ذلك؛
 * الخطوات التي لا إجراء لها (مثل فحص ساعة الجهاز) تبقى نصاً.
 */
object Remedies {
    fun forStep(code: String): RemedyAction? = when (code) {
        "check_service_enabled", "check_port" -> RemedyAction.InsertTemplate("net-services")
        "check_firewall" -> RemedyAction.InsertTemplate("net-fw-filter")
        "check_router_load", "check_routeros_version" -> RemedyAction.InsertTemplate("sys-resource")
        "check_router_permissions" -> RemedyAction.InsertTemplate("sys-users")
        "check_router_connection_state", "check_route_to_host", "check_router_power" -> RemedyAction.OpenConnectionDiagnostics
        else -> null
    }
}
