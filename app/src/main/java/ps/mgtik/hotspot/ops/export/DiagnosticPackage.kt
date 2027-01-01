package ps.mgtik.hotspot.ops.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsRedactor
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy
import ps.mgtik.hotspot.ops.diagnostics.Diagnoser
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary
import java.time.Instant

/** بيانات وصفية آمنة للحزمة: لا معرّفات أجهزة ولا حسابات ولا عناوين راوتر خارج ما في الأحداث المنقّاة. */
data class PackageMeta(
    val appVersion: String,
    val androidSdk: Int,
    val device: String,
    val generatedAtMs: Long,
    /** وصف نطاق التصدير (فلاتر/نافذة) بنص حر قصير يُنقّى قبل الكتابة. */
    val scope: String,
    val retention: OpsRetentionPolicy = OpsRetentionPolicy()
)

data class PackageOptions(
    val includeBodies: Boolean = true,
    /** سقف حجم المخرج بالمحارف؛ ما يتجاوزه من الأقدم يُحذف مع تسجيل ذلك في الحزمة نفسها. */
    val maxChars: Int = DEFAULT_MAX_CHARS
) {
    companion object { const val DEFAULT_MAX_CHARS = 2_000_000 }
}

data class PackageResult(val content: String, val eventsIncluded: Int, val eventsOmitted: Int)

/**
 * حزمة التشخيص (JSON/TXT). مبادئها:
 * - تنقية ثانية عند التصدير (دفاع في العمق) فوق تنقية التسجيل؛ التنقية متجانسة (idempotent) فلا تفسد نصاً منقّى.
 * - سقف حجم صريح؛ الأحدث يُحفظ والأقدم يُحذف، وعدد المحذوف مكتوب في الحزمة (لا حذف صامت).
 * - التشخيص يحمل الثقة (مؤكد/محتمل/ممكن) والأدلة كرموز ثابتة، لا نصوصاً مترجمة.
 * - لا يُصدَّر شيء إلى Firestore ولا إلى أي خدمة: الملف محلي والمشاركة بقرار المستخدم.
 */
object DiagnosticPackage {
    const val FORMAT_VERSION = 1

    private val json = Json { prettyPrint = true }

    private fun r(s: String?): String? = s?.let(OpsRedactor::redact)

    fun json(meta: PackageMeta, issues: List<IssueSummary>, events: List<OpsEvent>, opt: PackageOptions = PackageOptions()): PackageResult {
        val (kept, omitted) = select(events, opt) { eventJson(it, opt.includeBodies).toString().length + 2 }
        val ordered = kept.sortedWith(compareBy({ it.timestampMs }, { it.id }))
        val obj = buildJsonObject {
            put("formatVersion", FORMAT_VERSION)
            put("generatedAt", Instant.ofEpochMilli(meta.generatedAtMs).toString())
            put("app", buildJsonObject { put("version", r(meta.appVersion).orEmpty()); put("androidSdk", meta.androidSdk); put("device", r(meta.device).orEmpty()) })
            put("scope", r(meta.scope).orEmpty())
            put("bodiesIncluded", opt.includeBodies)
            put("retention", buildJsonObject {
                put("normalDays", meta.retention.normalMaxAgeMs / DAY); put("criticalDays", meta.retention.criticalMaxAgeMs / DAY)
                put("maxRows", meta.retention.maxRows); put("maxBytes", meta.retention.maxBytes)
            })
            put("counts", buildJsonObject { put("events", ordered.size); put("omittedOldest", omitted); put("issues", issues.size) })
            put("issues", JsonArray(issues.map(::issueJson)))
            put("events", JsonArray(ordered.map { eventJson(it, opt.includeBodies) }))
        }
        return PackageResult(json.encodeToString(JsonObject.serializer(), obj), ordered.size, omitted)
    }

    fun text(meta: PackageMeta, issues: List<IssueSummary>, events: List<OpsEvent>, opt: PackageOptions = PackageOptions()): PackageResult {
        val (kept, omitted) = select(events, opt) { eventText(it, opt.includeBodies).length + 1 }
        val ordered = kept.sortedWith(compareBy({ it.timestampMs }, { it.id }))
        val sb = StringBuilder()
        sb.append("MGTik Diagnostic Package v").append(FORMAT_VERSION).append('\n')
        sb.append("generated: ").append(Instant.ofEpochMilli(meta.generatedAtMs)).append('\n')
        sb.append("app: ").append(r(meta.appVersion)).append("  android-sdk: ").append(meta.androidSdk).append("  device: ").append(r(meta.device)).append('\n')
        sb.append("scope: ").append(r(meta.scope)).append('\n')
        sb.append("bodies: ").append(if (opt.includeBodies) "included" else "excluded").append('\n')
        sb.append("events: ").append(ordered.size)
        if (omitted > 0) sb.append("  (oldest ").append(omitted).append(" omitted: size cap)")
        sb.append("  issues: ").append(issues.size).append("\n\n")
        if (issues.isNotEmpty()) {
            sb.append("== ISSUES ==\n")
            issues.forEach { i ->
                sb.append("- [").append(i.status).append("] ").append(r(i.title)).append("  category=").append(i.category).append("  severity=").append(i.severity)
                    .append("  x").append(i.occurrences).append("  first=").append(Instant.ofEpochMilli(i.firstSeenMs)).append("  last=").append(Instant.ofEpochMilli(i.lastSeenMs))
                    .append("  fp=").append(i.fingerprint).append('\n')
                r(i.lastMessage)?.let { sb.append("    last: ").append(it).append('\n') }
                r(i.note)?.let { sb.append("    note: ").append(it).append('\n') }
            }
            sb.append('\n')
        }
        sb.append("== EVENTS (oldest first) ==\n")
        ordered.forEach { sb.append(eventText(it, opt.includeBodies)).append('\n') }
        return PackageResult(sb.toString(), ordered.size, omitted)
    }

    /** يختار الأحدث ضمن الميزانية. الحدث الأول يُدرج دائماً حتى لو تجاوزها وحده (لا حزمة فارغة بلا سبب). */
    private fun select(events: List<OpsEvent>, opt: PackageOptions, size: (OpsEvent) -> Int): Pair<List<OpsEvent>, Int> {
        val budget = (opt.maxChars - OVERHEAD).coerceAtLeast(0)
        val newestFirst = events.sortedWith(compareByDescending<OpsEvent> { it.timestampMs }.thenByDescending { it.id })
        val kept = ArrayList<OpsEvent>()
        var used = 0
        for (e in newestFirst) {
            val s = size(e)
            if (kept.isNotEmpty() && used + s > budget) break
            kept += e; used += s
        }
        return kept to (events.size - kept.size)
    }

    private fun issueJson(i: IssueSummary): JsonObject = buildJsonObject {
        put("fingerprint", i.fingerprint); put("title", r(i.title).orEmpty()); put("category", i.category.name); put("severity", i.severity.name)
        put("source", i.source.name); put("status", i.status.name); put("occurrences", i.occurrences)
        put("firstSeen", Instant.ofEpochMilli(i.firstSeenMs).toString()); put("lastSeen", Instant.ofEpochMilli(i.lastSeenMs).toString())
        r(i.lastMessage)?.let { put("lastMessage", it) }
        r(i.note)?.let { put("note", it) }
    }

    private fun eventJson(e: OpsEvent, bodies: Boolean): JsonObject = buildJsonObject {
        put("id", e.id); put("time", Instant.ofEpochMilli(e.timestampMs).toString())
        put("source", e.source.name); put("kind", e.kind.name); put("severity", e.severity.name); put("status", e.status.name)
        put("operation", r(e.operation).orEmpty())
        e.correlationId?.let { put("correlationId", it) }
        r(e.module)?.let { put("module", it) }; r(e.target)?.let { put("target", it) }; e.transport?.let { put("transport", it) }
        e.durationMs?.let { put("durationMs", it) }
        if (e.attempts != 1) put("attempts", e.attempts)
        e.errorCode?.let { put("errorCode", r(it)) }
        r(e.errorMessage)?.let { put("errorMessage", it) }
        r(e.stackTrace)?.let { put("stackTrace", it) }
        e.appVersion?.let { put("appVersion", r(it)) }
        e.fingerprint?.let { put("fingerprint", it) }
        if (bodies) { r(e.requestBody)?.let { put("requestBody", it) }; r(e.responseBody)?.let { put("responseBody", it) } }
        e.fingerprint?.let { put("diagnosis", diagnosisJson(e)) }
    }

    private fun diagnosisJson(e: OpsEvent): JsonObject {
        val d = Diagnoser.diagnose(e)
        return buildJsonObject {
            put("cause", d.causeCode); put("confidence", d.confidence.name)
            put("evidence", buildJsonArray { d.evidence.forEach { ev -> add(buildJsonObject { put("kind", ev.kind); put("value", r(ev.value).orEmpty()) }) } })
            put("steps", JsonArray(d.stepCodes.map { JsonPrimitive(it) }))
        }
    }

    private fun eventText(e: OpsEvent, bodies: Boolean): String = buildString {
        append('[').append(Instant.ofEpochMilli(e.timestampMs)).append("] ").append(e.severity).append(' ').append(e.status).append(' ').append(r(e.operation))
        e.durationMs?.let { append("  ").append(it).append("ms") }
        e.correlationId?.let { append("  corr=").append(it) }
        append("\n  src=").append(e.source).append(" kind=").append(e.kind)
        r(e.module)?.let { append(" module=").append(it) }; r(e.target)?.let { append(" target=").append(it) }; e.transport?.let { append(" transport=").append(it) }
        if (e.attempts != 1) append(" attempts=").append(e.attempts)
        e.errorCode?.let { append(" code=").append(r(it)) }
        e.fingerprint?.let { append(" fp=").append(it) }
        r(e.errorMessage)?.let { append("\n  msg: ").append(it) }
        if (bodies) {
            r(e.requestBody)?.let { append("\n  request: ").append(it) }
            r(e.responseBody)?.let { append("\n  response: ").append(it) }
        }
        r(e.stackTrace)?.let { append("\n  stack: ").append(it) }
        if (e.fingerprint != null) {
            val d = Diagnoser.diagnose(e)
            append("\n  diagnosis: ").append(d.causeCode).append(" (").append(d.confidence).append(')')
            if (d.evidence.isNotEmpty()) append(" evidence: ").append(d.evidence.joinToString("; ") { it.kind + "=" + r(it.value) })
        }
        append('\n')
    }

    private const val DAY = 24L * 3600 * 1000
    private const val OVERHEAD = 8_000
}
