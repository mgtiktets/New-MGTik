package ps.mgtik.hotspot.ops.diagnostics

import ps.mgtik.hotspot.ops.core.OpsEvent

/**
 * يقرّر أي أحداث تُسجَّل عند الإقلاع من سجلات خروج العملية (النظام) ومن ملفات الانهيار التي التقطناها.
 * منطق نقي: القراءة من أندرويد في [ps.mgtik.hotspot.ops.android.OpsCrashImporter].
 */
object ExitImportPlanner {

    data class Plan(val events: List<OpsEvent>, val newLastProcessedMs: Long)

    fun plan(
        records: List<ExitRecord>,
        lastProcessedMs: Long,
        capturedCrashMs: Long?,
        previousWasUnclean: Boolean,
        apiLevel: Int,
        nowMs: Long,
        appVersion: String?
    ): Plan {
        val fresh = records.filter { it.timestampMs > lastProcessedMs }.sortedBy { it.timestampMs }
        val events = ArrayList<OpsEvent>()
        for (r in fresh) {
            // انهيار Java التقطناه نحن بتفاصيل أكثر؛ سجل النظام لنفس الانهيار تكرار
            if (r.reason == REASON_CRASH && capturedCrashMs != null && ExitInfoMapper.isDuplicateOfCapturedCrash(r.timestampMs, capturedCrashMs)) continue
            events += ExitInfoMapper.toEvent(r, appVersion)
        }
        // إغلاق غير نظيف بلا أي تفسير (لا ملف انهيار ولا سجل نظام جديد): نسجّل أن السبب مجهول بدل التخمين
        if (previousWasUnclean && capturedCrashMs == null && fresh.isEmpty()) events += ExitInfoMapper.unknownUncleanExit(nowMs, appVersion, apiLevel)
        return Plan(events, maxOf(lastProcessedMs, fresh.maxOfOrNull { it.timestampMs } ?: 0L))
    }

    private const val REASON_CRASH = 4
}
