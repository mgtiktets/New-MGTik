package ps.mgtik.hotspot.ops.monitor

import ps.mgtik.hotspot.core.network.RouterCallInfo
import ps.mgtik.hotspot.core.network.RouterCallOutcome
import ps.mgtik.hotspot.core.network.RouterCallResult
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.RouterExecuteResult
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.ops.core.OpsCorrelation
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import kotlin.coroutines.CoroutineContext

/** عتبات "البطء": طلب ناجح تجاوزها يُسجَّل بخطورة WARN ليظهر في المراقب والفلاتر. */
object MonitorThresholds {
    fun slowMs(kind: RouterOpKind): Long = when (kind) { RouterOpKind.BULK -> 15_000L; else -> 3_000L }
    /** طلب جارٍ أطول من هذا يُعدّ معلّقاً في الواجهة. */
    const val STALLED_MS = 10_000L
}

/**
 * يحوّل أحداث طبقة النقل إلى [OpsEvent]. نقي: لا وقت ولا I/O ولا إرسال. بادئة العملية `api:` تميّز طبقة النقل عن طبقة الأمر (`terminal:`).
 * التنقية تجري لاحقاً في المسجّل؛ هنا يُجمَّع النص الخام بحدود تكلفة ([BodyRenderer]).
 */
object RouterCallMapper {

    const val OP_PREFIX = "api:"
    private val TIMEOUT_CODES = setOf(ApiError.CODE_TIMEOUT, ApiError.CODE_OPERATION_TIMEOUT)

    /** مفتاح المحدِّد: العملية + (رمز الخطأ). */
    fun samplerKey(info: RouterCallInfo, errorCode: String? = null) = "${info.method} ${info.path}" + (errorCode?.let { "|$it" } ?: "")

    fun quiet(bypassGate: Boolean, kind: RouterOpKind) = bypassGate || kind == RouterOpKind.PROBE

    fun correlation(ctx: CoroutineContext, executeId: String): Triple<String, String?, Boolean> {
        val c = ctx[OpsCorrelation.Key]
        return Triple(c?.id ?: executeId, c?.module, c?.reportsOwnFailures == true)
    }

    fun callEvent(info: RouterCallInfo, r: RouterCallResult, repeats: Int = 1): OpsEvent {
        val (corr, module, ownsFailures) = correlation(info.context, info.executeId)
        val failed = r.outcome == RouterCallOutcome.REJECTED || r.outcome == RouterCallOutcome.FAILED
        val slowLimit = MonitorThresholds.slowMs(info.opKind)
        val slow = r.outcome == RouterCallOutcome.SUCCESS && r.durationMs >= slowLimit
        val severity = when {
            failed && ownsFailures -> OpsSeverity.WARN // الطبقة الأعلى تعدّ الفشل
            r.outcome == RouterCallOutcome.REJECTED -> OpsSeverity.WARN
            r.outcome == RouterCallOutcome.FAILED -> OpsSeverity.ERROR
            r.outcome == RouterCallOutcome.CANCELLED -> OpsSeverity.INFO
            slow -> OpsSeverity.WARN
            else -> OpsSeverity.DEBUG
        }
        val status = when (r.outcome) {
            RouterCallOutcome.SUCCESS -> OpsStatus.SUCCESS
            RouterCallOutcome.CANCELLED -> OpsStatus.CANCELLED
            else -> if (r.error?.code in TIMEOUT_CODES) OpsStatus.TIMEOUT else OpsStatus.FAILED
        }
        val unexpected = r.throwable != null && failed && r.throwable !is RouterApiException && r.outcome != RouterCallOutcome.REJECTED
        return OpsEvent(
            timestampMs = info.startedAtMs, source = OpsSource.ROUTEROS,
            kind = if (failed && ownsFailures) OpsKind.EVENT else OpsKind.REQUEST,
            severity = severity, status = status, correlationId = corr,
            operation = "$OP_PREFIX${info.method} ${info.path}", module = module, target = "${info.host}:${info.port}", transport = info.transport.name,
            durationMs = r.durationMs, attempts = repeats,
            requestBody = BodyRenderer.request(info.path, info.ref, info.query, info.props, info.attrs),
            responseBody = r.rows?.let(BodyRenderer::rows) ?: r.note,
            errorCode = r.error?.code, errorMessage = r.error?.message ?: if (slow) "slow: ${r.durationMs}ms (threshold ${slowLimit}ms)" else null,
            stackTrace = if (unexpected) r.throwable?.stackTraceToString() else null
        )
    }

    /** حدث لعملية لم تصل إلى أي طلب (بوابة مغلقة/فشل اتصال) أو انتهت بمهلة كلية؛ null إن كان ما سبق مسجَّلاً على مستوى الطلب. */
    fun executeEvent(e: RouterExecuteResult, repeats: Int = 1): OpsEvent? {
        val timedOut = e.error?.code in TIMEOUT_CODES
        if (e.calls() > 0 && !timedOut) return null
        if (e.error == null && !(e.cancelled && e.callCount == 0)) return null
        val (corr, module, ownsFailures) = correlation(e.context, e.executeId)
        val cancelled = e.cancelled
        return OpsEvent(
            timestampMs = e.startedAtMs, source = OpsSource.ROUTEROS,
            kind = if (ownsFailures || cancelled) OpsKind.EVENT else OpsKind.REQUEST,
            severity = when { cancelled -> OpsSeverity.INFO; ownsFailures -> OpsSeverity.WARN; else -> OpsSeverity.ERROR },
            status = when { cancelled -> OpsStatus.CANCELLED; timedOut -> OpsStatus.TIMEOUT; else -> OpsStatus.FAILED },
            correlationId = corr, operation = "${OP_PREFIX}execute", module = module, target = e.host.takeIf { it.isNotBlank() },
            durationMs = e.durationMs, attempts = repeats, errorCode = e.error?.code, errorMessage = e.error?.message ?: "cancelled before any router call"
        )
    }

    private fun RouterExecuteResult.calls() = callCount

    fun rateLimitSummary(count: Int, nowMs: Long) = OpsEvent(
        timestampMs = nowMs, source = OpsSource.ROUTEROS, kind = OpsKind.EVENT, severity = OpsSeverity.INFO, status = OpsStatus.NONE,
        operation = "${OP_PREFIX}rate-limited", module = "monitor", errorMessage = "$count successful router calls were not logged (rate limit) in the previous window"
    )
}
