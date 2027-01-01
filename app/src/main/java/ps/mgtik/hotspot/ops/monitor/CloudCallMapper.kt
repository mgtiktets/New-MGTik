package ps.mgtik.hotspot.ops.monitor

import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.ops.core.OpsCorrelation
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.core.OpsTelemetry

/**
 * أحداث الطلبات السحابية. التغطية صريحة وليست شاملة:
 *  - منفذ الساغا (CloudGateway): كل نداء، نجاحاً وفشلاً، باسم عملية ومدة.
 *  - بقية المصادر السحابية التي تمر عبر safeApiCall: **الإخفاقات فقط** (لا نجاحات)، باسم مستخرج من الـ stack.
 *  - ما يتجاوز الاثنين (مستمعات snapshots، نداءات مباشرة بلا غلاف) غير مرصود.
 */
object CloudCallMapper {
    const val OP_PREFIX = "cloud:"
    const val SLOW_MS = 5_000L
    private val TIMEOUT_CODES = setOf(ApiError.CODE_TIMEOUT, ApiError.CODE_OPERATION_TIMEOUT)

    fun event(name: String, startedMs: Long, durationMs: Long, errorCode: String?, errorMessage: String?, corr: OpsCorrelation?): OpsEvent {
        val failed = errorCode != null
        val slow = !failed && durationMs >= SLOW_MS
        return OpsEvent(
            timestampMs = startedMs, source = OpsSource.CLOUD, kind = OpsKind.REQUEST,
            severity = when { failed -> OpsSeverity.ERROR; slow -> OpsSeverity.WARN; else -> OpsSeverity.DEBUG },
            status = when { !failed -> OpsStatus.SUCCESS; errorCode in TIMEOUT_CODES -> OpsStatus.TIMEOUT; else -> OpsStatus.FAILED },
            correlationId = corr?.id, operation = "$OP_PREFIX$name", module = corr?.module ?: "cloud", target = "firestore", transport = "FIRESTORE",
            durationMs = durationMs, errorCode = errorCode, errorMessage = errorMessage ?: if (slow) "slow: ${durationMs}ms (threshold ${SLOW_MS}ms)" else null
        )
    }

    /** هل الاستثناء قادم من Firebase/gRPC؟ (بالاسم وبإطارات الـ stack، بلا اعتماد على مكتبة Firebase هنا). */
    fun isCloudFailure(e: Throwable): Boolean {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth++ < 6) {
            val n = t.javaClass.name
            if (n.startsWith("com.google.firebase") || n.startsWith("io.grpc")) return true
            if (t.stackTrace.take(25).any { it.className.startsWith("com.google.firebase.firestore") }) return true
            t = t.cause
        }
        return false
    }

    /** `Class.method` لأول إطار من كود التطبيق في طبقة البيانات (أو أول إطار من التطبيق)، لتسمية العملية. */
    fun operationName(e: Throwable): String {
        val frames = e.stackTrace.filter { it.className.startsWith("ps.mgtik.hotspot.") && !it.className.startsWith("ps.mgtik.hotspot.core.result.") && !it.className.startsWith("ps.mgtik.hotspot.ops.") }
        val f = frames.firstOrNull { it.className.contains(".data.") } ?: frames.firstOrNull() ?: return "unknown"
        val cls = f.className.substringAfterLast('.').substringBefore('$')
        // أسماء lambda/الكوروتين المولَّدة (invokeSuspend/invoke) لا تفيد؛ يُكتفى بالصنف حينها
        val m = f.methodName.takeUnless { it.startsWith("invoke") || it.startsWith("lambda") || it.contains('$') }
        return if (m != null) "$cls.$m" else cls
    }

    /** تُستدعى من safeApiCall عند الفشل. لا ترمي ولا تعمل شيئاً لما ليس سحابياً. */
    fun reportFailure(e: Throwable, error: ApiError, corr: OpsCorrelation?) {
        try {
            if (!isCloudFailure(e)) return
            val now = System.currentTimeMillis()
            OpsTelemetry.record(
                event(operationName(e), now, 0, error.code, error.message, corr).copy(kind = OpsKind.ERROR, stackTrace = e.stackTraceToString(), durationMs = null)
            )
        } catch (_: Throwable) { }
    }
}
