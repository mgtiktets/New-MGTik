package ps.mgtik.hotspot.ops.diagnostics

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind

/** CONFIRMED: ما يثبته الدليل نفسه. PROBABLE: التفسير الأرجح لكن يلزم فحص. POSSIBLE: احتمال فقط. */
enum class Confidence { CONFIRMED, PROBABLE, POSSIBLE }

/** دليل واحد: نوعه (رمز ثابت للعرض) وقيمته الخام من السجل. */
data class Evidence(val kind: String, val value: String)

/** `causeCode` و`stepCodes` رموز تُترجَم في الواجهة (ops_diag_cause_* / ops_diag_step_*)؛ لا نصوص مضمّنة هنا. */
data class Diagnosis(val causeCode: String, val confidence: Confidence, val evidence: List<Evidence>, val stepCodes: List<String>)

/**
 * مشخِّص قائم على الأدلة فقط: كل قاعدة تقرأ حقولاً موجودة في الحدث (صنف الاستثناء، رمز الخطأ، حالة العملية، الرسالة).
 * لا يخترع سبباً: ما لا تغطيه قاعدة يُعرض كـ `unclassified` مع الأدلة الخام. ولا يرفع الثقة إلى CONFIRMED إلا حين يثبت الدليل
 * الحقيقة المذكورة نفسها (مثلاً: الراوتر ردّ برفض ⇒ الاتصال سليم والأمر هو المرفوض).
 */
object Diagnoser {

    fun diagnose(e: OpsEvent): Diagnosis {
        val ev = baseEvidence(e)
        return byKind(e, ev) ?: byStack(e, ev) ?: byCode(e, ev) ?: byCloudMessage(e, ev) ?: Diagnosis(
            "unclassified", Confidence.POSSIBLE, ev, listOf("open_correlated_events", "copy_report")
        )
    }

    private fun baseEvidence(e: OpsEvent): List<Evidence> = buildList {
        e.errorCode?.let { add(Evidence("error_code", it)) }
        e.stackTrace?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let { add(Evidence("exception", it.trim().take(300))) }
        topAppFrame(e)?.let { add(Evidence("top_frame", it)) }
        e.errorMessage?.takeIf { it.isNotBlank() && e.stackTrace == null }?.let { add(Evidence("message", it.take(300))) }
        if (e.status.name != "NONE") add(Evidence("status", e.status.name))
        e.durationMs?.let { add(Evidence("duration_ms", it.toString())) }
        e.target?.let { add(Evidence("target", it)) }
    }

    private fun topAppFrame(e: OpsEvent): String? {
        val lines = e.stackTrace?.lineSequence()?.map { it.trim() }?.filter { it.startsWith("at ") }?.toList().orEmpty()
        return (lines.firstOrNull { it.removePrefix("at ").startsWith(IssueFingerprint.APP_PACKAGE_PREFIX) } ?: lines.firstOrNull())?.removePrefix("at ")
    }

    private fun byKind(e: OpsEvent, ev: List<Evidence>): Diagnosis? {
        val code = e.errorCode.orEmpty()
        return when {
            e.kind == OpsKind.ANR -> {
                val blocking = e.stackTrace?.let { t -> BLOCKING_MARKERS.firstOrNull { t.contains(it) } }
                when {
                    e.stackTrace.isNullOrBlank() -> Diagnosis("anr_no_trace", Confidence.POSSIBLE, ev, listOf("open_correlated_events", "check_main_thread_work"))
                    blocking != null -> Diagnosis("anr_blocked_main_thread", Confidence.PROBABLE, ev + Evidence("blocking_call", blocking), listOf("check_main_thread_work", "open_correlated_events"))
                    else -> Diagnosis("anr_blocked_main_thread", Confidence.POSSIBLE, ev, listOf("check_main_thread_work", "open_correlated_events"))
                }
            }
            code == ExitInfoMapper.CODE_UNKNOWN_EXIT -> Diagnosis("unclean_exit_unknown", Confidence.POSSIBLE, ev, listOf("enable_exit_info_note", "open_correlated_events"))
            e.kind == OpsKind.CRASH && code == "EXIT_LOW_MEMORY" -> Diagnosis("system_low_memory", Confidence.CONFIRMED, ev, listOf("check_memory_usage"))
            e.kind == OpsKind.CRASH && code == "EXIT_EXCESSIVE_RESOURCE_USAGE" -> Diagnosis("system_excessive_resources", Confidence.CONFIRMED, ev, listOf("check_memory_usage", "check_background_work"))
            e.kind == OpsKind.CRASH && code == "EXIT_DEPENDENCY_DIED" -> Diagnosis("system_dependency_died", Confidence.CONFIRMED, ev, listOf("open_correlated_events"))
            e.kind == OpsKind.CRASH && code == "EXIT_CRASH_NATIVE" -> Diagnosis("native_crash", Confidence.CONFIRMED, ev, listOf("check_native_libs", "copy_report"))
            e.kind == OpsKind.CRASH && code == "EXIT_INITIALIZATION_FAILURE" -> Diagnosis("init_failure", Confidence.CONFIRMED, ev, listOf("check_startup_code", "copy_report"))
            e.kind == OpsKind.CRASH && code.startsWith("EXIT_") -> Diagnosis("system_process_killed", Confidence.CONFIRMED, ev, listOf("open_correlated_events"))
            else -> null
        }
    }

    private val BLOCKING_MARKERS = listOf("Object.wait", "Thread.sleep", "SQLite", "java.net.Socket", "FileInputStream", "FileOutputStream", "monitor contention", "park(", "Future.get", "runBlocking")

    private fun byStack(e: OpsEvent, ev: List<Evidence>): Diagnosis? {
        val stack = e.stackTrace ?: return null
        val chain = stack.lineSequence().map { it.trim() }.filter { !it.startsWith("at ") && it.isNotEmpty() && !it.startsWith("...") }.map { it.removePrefix("Caused by:").trim() }.toList()
        fun has(vararg names: String) = chain.firstOrNull { l -> names.any { l.substringBefore(':').endsWith(it) } }
        val msgLine = chain.joinToString("\n")
        return when {
            has("OutOfMemoryError") != null -> Diagnosis("out_of_memory", Confidence.CONFIRMED, ev, listOf("check_memory_usage", "open_correlated_events"))
            has("NetworkOnMainThreadException") != null -> Diagnosis("network_on_main_thread", Confidence.CONFIRMED, ev, listOf("check_main_thread_work"))
            has("UnknownHostException") != null -> Diagnosis("dns_resolution_failed", Confidence.CONFIRMED, ev, listOf("check_internet", "check_dns", "check_hostname"))
            has("SSLHandshakeException", "CertPathValidatorException", "SSLPeerUnverifiedException") != null -> Diagnosis("tls_failure", Confidence.CONFIRMED, ev, listOf("check_certificate", "check_device_clock"))
            has("ConnectException") != null && msgLine.contains("refused", ignoreCase = true) -> Diagnosis("connection_refused", Confidence.CONFIRMED, ev, listOf("check_service_enabled", "check_port", "check_firewall"))
            has("SocketTimeoutException") != null || (has("ConnectException") != null && msgLine.contains("timed out", ignoreCase = true)) ->
                Diagnosis("network_timeout", Confidence.PROBABLE, ev, listOf("check_internet", "check_route_to_host", "check_firewall"))
            has("NoRouteToHostException") != null -> Diagnosis("no_route_to_host", Confidence.CONFIRMED, ev, listOf("check_route_to_host", "check_internet"))
            has("SQLiteFullException") != null -> Diagnosis("disk_full", Confidence.CONFIRMED, ev, listOf("check_storage"))
            has("SQLiteDatabaseCorruptException") != null -> Diagnosis("database_corrupt", Confidence.CONFIRMED, ev, listOf("check_storage", "copy_report"))
            has("SQLiteException", "SQLiteConstraintException") != null -> Diagnosis("database_error", Confidence.PROBABLE, ev, listOf("check_migration_schema", "copy_report"))
            has("CancellationException") != null -> Diagnosis("coroutine_cancelled", Confidence.PROBABLE, ev, listOf("open_correlated_events"))
            // استثناء غير ممسوك عام: الموضع مثبت (الإطار)، أما السبب فغير معروف ⇒ لا نخترعه
            e.kind == OpsKind.CRASH || e.kind == OpsKind.ERROR -> Diagnosis("unhandled_exception", Confidence.POSSIBLE, ev, listOf("inspect_top_frame", "open_correlated_events", "copy_report"))
            else -> null
        }
    }

    private fun byCode(e: OpsEvent, ev: List<Evidence>): Diagnosis? = when (e.errorCode) {
        "ERR_ROUTER_REJECTED" -> Diagnosis("router_rejected_command", Confidence.CONFIRMED, ev, listOf("check_command_syntax", "check_router_permissions", "check_routeros_version"))
        "ERR_ROUTER_PERMISSION_DENIED" -> Diagnosis("router_permission_denied", Confidence.CONFIRMED, ev, listOf("check_router_permissions"))
        "ERR_ROUTER_AUTH_FAILED" -> Diagnosis("router_auth_failed", Confidence.CONFIRMED, ev, listOf("check_router_credentials"))
        "ERR_ROUTER_NOT_CONFIGURED" -> Diagnosis("router_not_configured", Confidence.CONFIRMED, ev, listOf("configure_router"))
        "ERR_ROUTER_SSL_UNTRUSTED" -> Diagnosis("router_ssl_untrusted", Confidence.CONFIRMED, ev, listOf("check_certificate"))
        "ERR_ROUTER_PORT_CLOSED" -> Diagnosis("router_port_closed", Confidence.PROBABLE, ev, listOf("check_service_enabled", "check_port", "check_firewall"))
        "ERR_ROUTER_REST_UNAVAILABLE" -> Diagnosis("router_rest_unavailable", Confidence.PROBABLE, ev, listOf("check_service_enabled", "check_routeros_version"))
        "ERR_ROUTER_HOST_UNREACHABLE" -> Diagnosis("router_host_unreachable", Confidence.PROBABLE, ev, listOf("check_route_to_host", "check_router_power"))
        "ERR_ROUTER_OFFLINE", "CONNECTION_FAILED" -> Diagnosis("router_offline", Confidence.PROBABLE, ev, listOf("check_route_to_host", "check_router_power", "check_port"))
        "ERR_OPERATION_TIMEOUT", "OPERATION_TIMEOUT" -> Diagnosis("router_operation_timeout", Confidence.POSSIBLE, ev, listOf("check_router_load", "avoid_heavy_commands"))
        "ERR_TIMEOUT", "TIMEOUT" -> Diagnosis("router_timeout", Confidence.POSSIBLE, ev, listOf("check_route_to_host", "check_router_load"))
        "NOT_SENT" -> Diagnosis("not_sent", Confidence.CONFIRMED, ev, listOf("check_router_connection_state"))
        else -> null
    }

    private fun byCloudMessage(e: OpsEvent, ev: List<Evidence>): Diagnosis? {
        val m = (e.errorCode.orEmpty() + " " + e.errorMessage.orEmpty())
        return when {
            m.contains("PERMISSION_DENIED") -> Diagnosis("cloud_permission_denied", Confidence.CONFIRMED, ev, listOf("check_cloud_rules", "check_signed_in"))
            m.contains("UNAUTHENTICATED") -> Diagnosis("cloud_unauthenticated", Confidence.CONFIRMED, ev, listOf("check_signed_in"))
            m.contains("DEADLINE_EXCEEDED") -> Diagnosis("cloud_deadline_exceeded", Confidence.PROBABLE, ev, listOf("check_internet"))
            m.contains("UNAVAILABLE") -> Diagnosis("cloud_unavailable", Confidence.PROBABLE, ev, listOf("check_internet", "check_cloud_status"))
            else -> null
        }
    }

    /** كل رموز الأسباب والخطوات الممكنة: تُستعمل لاختبار اكتمال الترجمة في الواجهة. */
    val ALL_CAUSES = listOf(
        "anr_no_trace", "anr_blocked_main_thread", "unclean_exit_unknown", "system_low_memory", "system_excessive_resources", "system_dependency_died",
        "native_crash", "init_failure", "system_process_killed", "out_of_memory", "network_on_main_thread", "dns_resolution_failed", "tls_failure",
        "connection_refused", "network_timeout", "no_route_to_host", "disk_full", "database_corrupt", "database_error", "coroutine_cancelled",
        "unhandled_exception", "router_rejected_command", "router_permission_denied", "router_auth_failed", "router_not_configured", "router_ssl_untrusted",
        "router_port_closed", "router_rest_unavailable", "router_host_unreachable", "router_offline", "router_operation_timeout", "router_timeout", "not_sent",
        "cloud_permission_denied", "cloud_unauthenticated", "cloud_deadline_exceeded", "cloud_unavailable", "unclassified"
    )
    val ALL_STEPS = listOf(
        "open_correlated_events", "check_main_thread_work", "enable_exit_info_note", "check_memory_usage", "check_background_work", "check_native_libs",
        "check_startup_code", "check_internet", "check_dns", "check_hostname", "check_certificate", "check_device_clock", "check_service_enabled", "check_port",
        "check_firewall", "check_route_to_host", "check_storage", "check_migration_schema", "inspect_top_frame", "copy_report", "check_command_syntax",
        "check_router_permissions", "check_routeros_version", "check_router_credentials", "configure_router", "check_router_power", "check_router_load",
        "avoid_heavy_commands", "check_router_connection_state", "check_cloud_rules", "check_signed_in", "check_cloud_status"
    )
}
