package ps.mgtik.hotspot.ops.diagnostics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import ps.mgtik.hotspot.ops.core.Breadcrumb
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsLimits
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

/**
 * سجل انهيار يُكتب بشكل متزامن في الملف عند استثناء غير ممسوك (لا Room ولا coroutines في عملية تحتضر)،
 * ثم يُستورد إلى `ops_events` عند الإقلاع التالي. التنقية الكاملة تحدث عند الاستيراد (المسجّل)، والملف نفسه
 * لا يحتوي إلا ما يلزم: الـ stack والخيط والشاشة والذاكرة والإصدار وآثار الأحداث الحديثة الآمنة.
 */
data class CrashRecord(
    val timestampMs: Long,
    val thread: String,
    val stackTrace: String,
    val appVersion: String?,
    val screen: String?,
    val usedHeapMb: Long,
    val maxHeapMb: Long,
    val sdkInt: Int,
    val device: String?,
    val breadcrumbs: List<Breadcrumb>
)

object CrashFile {
    const val DIR = "ops"
    const val PREFIX = "crash_"
    const val SUFFIX = ".json"
    /** ملف لكل انهيار (بالطابع الزمني) حتى لا يمحو انهيارٌ ثانٍ قبل الاستيراد الأول. */
    fun fileName(timestampMs: Long) = "$PREFIX$timestampMs$SUFFIX"
    fun isCrashFile(name: String) = name.startsWith(PREFIX) && name.endsWith(SUFFIX)
    const val MAX_PENDING = 5
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(r: CrashRecord): String = buildJsonObject {
        put("v", 1)
        put("ts", r.timestampMs)
        put("thread", r.thread.take(OpsLimits.MAX_SHORT_CHARS))
        put("stack", r.stackTrace.take(OpsLimits.MAX_STACK_CHARS * OpsLimits.PRE_REDACT_FACTOR))
        put("app", r.appVersion)
        put("screen", r.screen)
        put("usedMb", r.usedHeapMb)
        put("maxMb", r.maxHeapMb)
        put("sdk", r.sdkInt)
        put("device", r.device)
        put("crumbs", buildJsonArray {
            r.breadcrumbs.forEach { b ->
                add(buildJsonObject {
                    put("ts", b.timestampMs); put("src", b.source.name); put("kind", b.kind.name); put("sev", b.severity.name)
                    put("st", b.status.name); put("op", b.operation); put("code", b.errorCode); put("corr", b.correlationId); put("ms", b.durationMs)
                })
            }
        })
    }.toString()

    /** يرجع null لملف تالف/ناقص (انقطع الكتابة أثناء الموت): لا يُرمى استثناء. */
    fun decode(text: String): CrashRecord? = try {
        val o = json.parseToJsonElement(text).jsonObject
        CrashRecord(
            timestampMs = o["ts"]!!.jsonPrimitive.long(), thread = o.str("thread") ?: "?", stackTrace = o["stack"]!!.jsonPrimitive.content,
            appVersion = o.str("app"), screen = o.str("screen"), usedHeapMb = o["usedMb"]?.jsonPrimitive?.longOrNull ?: 0,
            maxHeapMb = o["maxMb"]?.jsonPrimitive?.longOrNull ?: 0, sdkInt = (o["sdk"]?.jsonPrimitive?.longOrNull ?: 0).toInt(), device = o.str("device"),
            breadcrumbs = (o["crumbs"] as? JsonArray)?.mapNotNull { runCatching { crumb(it.jsonObject) }.getOrNull() }.orEmpty()
        )
    } catch (_: Throwable) { null }

    private fun crumb(o: JsonObject) = Breadcrumb(
        o["ts"]!!.jsonPrimitive.long(), enumOr(o.str("src"), OpsSource.APP), enumOr(o.str("kind"), OpsKind.EVENT), enumOr(o.str("sev"), OpsSeverity.INFO),
        enumOr(o.str("st"), OpsStatus.NONE), o.str("op") ?: "?", o.str("code"), o.str("corr"), o["ms"]?.jsonPrimitive?.longOrNull
    )

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonPrimitive.long(): Long = longOrNull ?: error("not a number")
    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E = enumValues<E>().firstOrNull { it.name == name } ?: default

    /** حدث الانهيار: CRITICAL، والآثار الحديثة في responseBody بصيغة نصية بإزاحات زمنية نسبية للانهيار (مستقلة عن المنطقة الزمنية). */
    fun toEvent(r: CrashRecord): OpsEvent {
        val head = r.stackTrace.lineSequence().firstOrNull().orEmpty()
        return OpsEvent(
            timestampMs = r.timestampMs, source = OpsSource.APP, kind = OpsKind.CRASH, severity = OpsSeverity.CRITICAL, status = OpsStatus.FAILED,
            operation = "crash", module = r.screen, errorCode = "UNCAUGHT_EXCEPTION",
            errorMessage = (head.substringAfter(':', "").trim().ifEmpty { head }).take(OpsLimits.MAX_MESSAGE_CHARS),
            stackTrace = r.stackTrace, responseBody = breadcrumbText(r), appVersion = r.appVersion
        )
    }

    fun breadcrumbText(r: CrashRecord): String = buildString {
        append("thread=").append(r.thread).append(" heap=").append(r.usedHeapMb).append('/').append(r.maxHeapMb).append("MB sdk=").append(r.sdkInt)
        r.device?.let { append(" device=").append(it) }
        append("\nBREADCRUMBS (relative to crash, oldest first)\n")
        r.breadcrumbs.forEach { b ->
            append(b.timestampMs - r.timestampMs).append("ms ").append(b.source.name).append(' ').append(b.kind.name).append(' ').append(b.severity.name)
            append(' ').append(b.status.name).append(' ').append(b.operation)
            b.errorCode?.let { append(" code=").append(it) }
            b.correlationId?.let { append(" corr=").append(it) }
            b.durationMs?.let { append(" ").append(it).append("ms") }
            append('\n')
        }
    }
}
