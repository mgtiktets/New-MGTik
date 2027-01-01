package ps.mgtik.hotspot.discovery.alerts

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

/**
 * أحداث Smart Logs لوحدة الاكتشاف (مسجّل OPS الموجود؛ لا نظام سجلات موازياً). **أحداث تشغيلية مهمة فقط**:
 * بدء/نهاية جولة، جهاز جديد، تغيّر IP، تغيّر هوية، تعارض، انقطاع/عودة/عدم استقرار جهاز مسجَّل، فشل جولة.
 * لا استجابة بروتوكول ولا قراءة دورية. المعرّفات المرجعية: `correlationId` = جولة (nd-run-ID) أو انقطاع (nd-outage-KEY-START)،
 * و`target` = مفتاح الجهاز (routerId|MAC) للانتقال من السجل إلى الجهاز.
 */
object DiscoveryOpsEvents {
    const val MODULE = "discovery"

    private fun ev(at: Long, op: String, sev: OpsSeverity, msg: String?, target: String?, corr: String?, status: OpsStatus = OpsStatus.NONE, code: String? = null) = OpsEvent(
        timestampMs = at, source = OpsSource.ROUTEROS, kind = OpsKind.EVENT, severity = sev, status = status, correlationId = corr,
        operation = op, module = MODULE, target = target, errorCode = code, errorMessage = msg
    )

    fun runStarted(at: Long, runId: Long, routerId: String) = ev(at, "nd.run.start", OpsSeverity.INFO, null, routerId, "nd-run-$runId")
    fun runFinished(at: Long, runId: Long, routerId: String, status: String, devices: Int, failedSources: List<String>): OpsEvent {
        val ok = status == "COMPLETED"
        return ev(at, "nd.run.finish", if (ok) OpsSeverity.INFO else OpsSeverity.WARN, "status=$status devices=$devices" + if (failedSources.isNotEmpty()) " failedSources=${failedSources.joinToString(",")}" else "", routerId, "nd-run-$runId", if (ok) OpsStatus.SUCCESS else OpsStatus.FAILED)
    }
    fun runFailed(at: Long, runId: Long, routerId: String, reason: String) = ev(at, "nd.run.failed", OpsSeverity.ERROR, reason, routerId, "nd-run-$runId", OpsStatus.FAILED, reason)
    fun deviceNew(at: Long, runId: Long, key: String, ip: String?) = ev(at, "nd.device.new", OpsSeverity.INFO, ip?.let { "ip=$it" }, key, "nd-run-$runId")
    fun deviceUnknown(at: Long, runId: Long, key: String, ip: String?) = ev(at, "nd.device.unknown", OpsSeverity.WARN, ip?.let { "ip=$it" }, key, "nd-run-$runId")
    fun ipChanged(at: Long, key: String, from: String?, to: String?) = ev(at, "nd.device.ip_changed", OpsSeverity.INFO, "$from -> $to", key, null)
    fun identityChanged(at: Long, runId: Long, key: String, field: String?, from: String?, to: String?) = ev(at, "nd.device.identity_changed", OpsSeverity.WARN, "$field: $from -> $to", key, "nd-run-$runId")
    fun conflict(at: Long, runId: Long, key: String) = ev(at, "nd.device.conflict", OpsSeverity.WARN, null, key, "nd-run-$runId")
    fun offline(at: Long, key: String, since: Long, lastIp: String?) = ev(at, "nd.device.offline", OpsSeverity.ERROR, "lastSeen=$since lastIp=$lastIp", key, "nd-outage-$key-$since", OpsStatus.FAILED)
    fun back(at: Long, key: String, since: Long, ip: String?) = ev(at, "nd.device.back", OpsSeverity.INFO, "outageMs=${at - since} ip=$ip", key, "nd-outage-$key-$since", OpsStatus.SUCCESS)
    fun unstable(at: Long, key: String, transitions: Int) = ev(at, "nd.device.unstable", OpsSeverity.WARN, "transitions=$transitions", key, null)
}
