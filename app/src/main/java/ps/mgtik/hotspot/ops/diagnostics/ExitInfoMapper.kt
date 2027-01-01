package ps.mgtik.hotspot.ops.diagnostics

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

/** سجل خروج عملية كما يعيده النظام (ApplicationExitInfo، API 30+)، منزوعاً من أنواع أندرويد ليبقى المحوّل قابلاً للاختبار. */
data class ExitRecord(
    val reason: Int,
    val status: Int,
    val importance: Int,
    val timestampMs: Long,
    val description: String?,
    val pssKb: Long = 0,
    val rssKb: Long = 0,
    /** أثر ANR إن توفر (يُقرأ من النظام ويُقتطع قبل الوصول إلى هنا). */
    val trace: String? = null
)

/**
 * يحوّل سبب خروج العملية إلى حدث. القيم الرقمية ثابتة في ApplicationExitInfo.REASON_*.
 * لا يخمّن: ما يُسجَّل هو ما أبلغ عنه النظام فقط، وعند غياب المعلومة يُسجَّل أن السبب غير معروف.
 */
object ExitInfoMapper {

    const val CODE_UNKNOWN_EXIT = "UNCLEAN_EXIT_UNKNOWN"
    /** رتبة الأهمية من هذا الحد فما فوق = عملية خلفية/مخبأة (IMPORTANCE_SERVICE=300, CACHED=400). */
    private const val BACKGROUND_IMPORTANCE = 300

    private val NAMES = mapOf(
        0 to "UNKNOWN", 1 to "EXIT_SELF", 2 to "SIGNALED", 3 to "LOW_MEMORY", 4 to "CRASH", 5 to "CRASH_NATIVE", 6 to "ANR",
        7 to "INITIALIZATION_FAILURE", 8 to "PERMISSION_CHANGE", 9 to "EXCESSIVE_RESOURCE_USAGE", 10 to "USER_REQUESTED",
        11 to "USER_STOPPED", 12 to "DEPENDENCY_DIED", 13 to "OTHER", 14 to "FREEZER", 15 to "PACKAGE_STATE_CHANGE", 16 to "PACKAGE_UPDATED"
    )
    private val BENIGN = setOf(1, 8, 10, 11, 15, 16)
    private val BACKGROUND_KILLABLE = setOf(2, 3, 9, 12, 14)

    /** أكواد الخروج التي هي عطل في التطبيق نفسه لا قتلٌ من النظام. */
    val APP_FAULT_CODES = setOf("EXIT_CRASH", "EXIT_CRASH_NATIVE", "EXIT_INITIALIZATION_FAILURE")

    fun reasonName(reason: Int): String = NAMES[reason] ?: "REASON_$reason"

    /** انهيار Java سجّلناه نحن؛ سجل النظام لنفس الانهيار تكرار يجب تجاوزه. */
    fun isDuplicateOfCapturedCrash(exitTimestampMs: Long, capturedCrashMs: Long, toleranceMs: Long = 15_000) =
        kotlin.math.abs(exitTimestampMs - capturedCrashMs) <= toleranceMs

    fun toEvent(r: ExitRecord, appVersion: String?): OpsEvent {
        val name = reasonName(r.reason)
        val code = "EXIT_$name"
        val background = r.importance >= BACKGROUND_IMPORTANCE
        val detail = buildString {
            append("reason=").append(name).append(" status=").append(r.status).append(" importance=").append(r.importance)
            if (r.rssKb > 0) append(" rssKb=").append(r.rssKb)
            if (r.pssKb > 0) append(" pssKb=").append(r.pssKb)
            r.description?.takeIf { it.isNotBlank() }?.let { append(" description=").append(it.take(300)) }
        }
        val (kind, severity) = when {
            r.reason == 6 -> OpsKind.ANR to OpsSeverity.CRITICAL
            r.reason in setOf(4, 5, 7) -> OpsKind.CRASH to OpsSeverity.CRITICAL
            r.reason in BENIGN -> OpsKind.EVENT to OpsSeverity.INFO
            r.reason in BACKGROUND_KILLABLE && background -> OpsKind.EVENT to OpsSeverity.INFO
            else -> OpsKind.CRASH to OpsSeverity.ERROR
        }
        return OpsEvent(
            timestampMs = r.timestampMs, source = OpsSource.ANDROID, kind = kind, severity = severity,
            status = if (kind == OpsKind.EVENT) OpsStatus.NONE else OpsStatus.FAILED,
            operation = if (kind == OpsKind.ANR) "anr" else "process-exit", module = "app-lifecycle",
            errorCode = code, errorMessage = detail, stackTrace = r.trace?.takeIf { it.isNotBlank() }, appVersion = appVersion
        )
    }

    /** إغلاق غير نظيف بلا أي سجل من النظام (API < 30 أو سجل مفقود): السبب مجهول ويُقال ذلك صراحة. */
    fun unknownUncleanExit(nowMs: Long, appVersion: String?, apiLevel: Int) = OpsEvent(
        timestampMs = nowMs, source = OpsSource.ANDROID, kind = OpsKind.CRASH, severity = OpsSeverity.ERROR, status = OpsStatus.FAILED,
        operation = "process-exit", module = "app-lifecycle", errorCode = CODE_UNKNOWN_EXIT,
        errorMessage = "previous session ended without a clean exit; no crash record and no system exit record (api=$apiLevel)",
        appVersion = appVersion
    )
}
