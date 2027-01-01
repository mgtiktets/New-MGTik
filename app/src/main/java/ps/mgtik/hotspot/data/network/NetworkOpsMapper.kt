package ps.mgtik.hotspot.data.network

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

/**
 * ما يستحق الظهور في مركز العمليات فقط: انقطاع مزود (خطأ يُجمَّع مشكلةً)، تعافيه، فشل DNS، وتغييرات نفّذها التطبيق.
 * ومضات الروابط وظهور الأجهزة تبقى في سجل الوحدة حتى لا تُغرق مركز العمليات.
 */
object NetworkOpsMapper {
    private val DOWN = setOf("LINK_DOWN", "NO_ADDRESS", "GATEWAY_DOWN", "NO_INTERNET")

    fun toOps(e: NetEventEntity): OpsEvent? = when (e.kind) {
        "WAN_STATE" ->
            if (e.state in DOWN) event(e, OpsKind.ERROR, OpsSeverity.ERROR, OpsStatus.FAILED, "network.wan", "WAN ${e.subject} ${e.state}", e.state)
            else if (e.state == "ONLINE") event(e, OpsKind.EVENT, OpsSeverity.INFO, OpsStatus.SUCCESS, "network.wan", "WAN ${e.subject} ONLINE")
            else null
        NetworkEngine.DNS_FAIL -> event(e, OpsKind.EVENT, OpsSeverity.WARN, OpsStatus.FAILED, "network.dns", "DNS ${e.subject}")
        NetworkEngine.AUTO_HEAL -> event(e, OpsKind.EVENT, OpsSeverity.WARN, OpsStatus.SUCCESS, "network.auto_heal", "${e.subject} excluded=${e.state.orEmpty()}")
        NetworkEngine.LAN_ACTION -> event(e, OpsKind.EVENT, OpsSeverity.INFO, OpsStatus.SUCCESS, "network.action", "${e.subject} ${e.state.orEmpty()}")
        else -> null
    }

    fun action(host: String, subject: String, what: String, success: Boolean, atMs: Long): OpsEvent = OpsEvent(
        timestampMs = atMs, source = OpsSource.APP, kind = if (success) OpsKind.EVENT else OpsKind.ERROR,
        severity = if (success) OpsSeverity.INFO else OpsSeverity.ERROR,
        status = if (success) OpsStatus.SUCCESS else OpsStatus.FAILED,
        operation = "network.action", module = "network", target = host,
        errorMessage = "$what $subject"
    )

    private fun event(
        e: NetEventEntity, kind: OpsKind, severity: OpsSeverity, status: OpsStatus, operation: String, message: String, code: String? = null
    ) = OpsEvent(
        timestampMs = e.atMs, source = OpsSource.ROUTEROS, kind = kind, severity = severity, status = status,
        operation = operation, module = "network", target = e.host, errorCode = code, errorMessage = message
    )
}
