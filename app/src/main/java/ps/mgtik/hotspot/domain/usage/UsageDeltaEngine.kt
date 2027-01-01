package ps.mgtik.hotspot.domain.usage

/**
 * UsageDeltaEngine - قلب القياس: يحوّل عدّادات الجلسات التراكمية إلى استهلاك فعلي بالفروق بين قراءتين (دالة نقية).
 *
 * القواعد (لكل اتجاه upload/download على حدة):
 *  - جلسة معروفة: زاد العدّاد ⇒ الفرق يُسجَّل؛ تساوى ⇒ لا شيء؛ **انخفض ⇒ إعادة ضبط**: نقطة أساس جديدة بلا فرق سالب ولا احتساب للقيمة الجديدة
 *    (قد نُقِصّ قليلاً بدل أن نخطئ في تقدير جلسة مختلفة الهوية).
 *  - جلسة غير معروفة: تُحتسب كاملة **فقط إن بدأت بعد آخر جمع** (استهلاكها كله ضمن الفترة)؛ وإلا تُسجَّل نقطة أساس بلا احتساب،
 *    لأن استهلاكها السابق وقع في زمن لا يمكن تحديده (لا نخمّن). أول جمع على الإطلاق = نقاط أساس فقط.
 *  - بدء الجلسة المجهول (null) = لا احتساب (المسار الآمن).
 *  - جلسة انتهت وكانت معروفة: يُسجَّل آخر فرق وتُعلَّم settled فلا تُحتسب مجدداً مهما ظهرت.
 *  - جلسة اختفت من الراوتر قبل قراءتها نهائياً: لا استرجاع (لا بيانات)؛ تبقى نقطتها حتى يطويها الاحتفاظ.
 *
 * لا نخزّن نقطة لجلسة منتهية غير معروفة وغير محتسبة (لا فائدة منها وتضخّم الجدول)؛ ونخزّن دائماً ما احتُسب منه شيء لمنع الاحتساب المزدوج.
 */
object UsageDeltaEngine {

    data class Result(
        val checkpoints: List<Checkpoint>,
        val delta: UsageDelta,
        val baselines: Int,
        val resets: Int,
        val settledNow: Int
    )

    /** هامش لقبول بدء جلسة قبيل آخر جمع بقليل (فروق الساعات/التأخر في كتابة بداية الجلسة). */
    const val NEW_SESSION_SLACK_MS = 60_000L

    fun process(
        previous: Map<String, Checkpoint>,
        readings: List<SessionReading>,
        nowMs: Long,
        previousCollectionMs: Long?
    ): Result {
        val out = ArrayList<Checkpoint>(readings.size)
        var up = 0L
        var down = 0L
        var baselines = 0
        var resets = 0
        var settledNow = 0

        for (r in readings) {
            val cp = previous[r.key]
            when {
                cp != null && cp.settled -> {
                    // مسوّاة سابقاً: لا احتساب؛ نحدّث lastSeen كي لا يطويها الاحتفاظ ما دام الراوتر يسردها
                    out += cp.copy(lastSeenMs = nowMs)
                }
                cp != null -> {
                    var resetHere = false
                    val dU = r.uploadBytes - cp.uploadBytes
                    val dD = r.downloadBytes - cp.downloadBytes
                    if (dU >= 0) up += dU else resetHere = true
                    if (dD >= 0) down += dD else resetHere = true
                    if (resetHere) resets++
                    val settled = !r.live
                    if (settled) settledNow++
                    out += Checkpoint(r.key, r.username, r.uploadBytes, r.downloadBytes, nowMs, settled)
                }
                else -> {
                    val startedAfterLast = previousCollectionMs != null && r.startedEpochSec != null &&
                        r.startedEpochSec * 1000L >= previousCollectionMs - NEW_SESSION_SLACK_MS
                    if (startedAfterLast) {
                        up += r.uploadBytes
                        down += r.downloadBytes
                    } else {
                        baselines++
                    }
                    // منتهية + غير محتسبة = لا نقطة (لا فائدة)؛ وغير ذلك نقطة أساس
                    if (r.live || startedAfterLast) {
                        out += Checkpoint(r.key, r.username, r.uploadBytes, r.downloadBytes, nowMs, settled = !r.live)
                        if (!r.live) settledNow++
                    }
                }
            }
        }
        return Result(out, UsageDelta(up, down), baselines, resets, settledNow)
    }
}
