package ps.mgtik.hotspot.ops.monitor

/**
 * يحدّ حجم تسجيل الطلبات دون إخفاء المشاكل. قواعده:
 *  - فحوص الاتصال الدورية (quiet): النجاح لا يُسجَّل إلا عند التعافي بعد فشل؛ الفشل بقاعدة التكرار أدناه.
 *  - النجاح العادي: حتى [successPerWindow] في النافذة؛ الزائد يُعدّ ويُسجَّل ملخصاً واحداً عند تدوير النافذة.
 *  - الفشل المتكرر بنفس المفتاح: الأول يُسجَّل فوراً، والتكرارات خلال [repeatWindowMs] تُعدّ وتُدمج في الحدث التالي (attempts).
 * لا حالة تتجاوز عدد المفاتيح [MAX_KEYS] (يُمسح الأقدم) حتى لا تنمو الذاكرة.
 */
class RequestSampler(
    private val successPerWindow: Int = 200,
    private val windowMs: Long = 60_000,
    private val repeatWindowMs: Long = 10_000,
    /** فحوص الاتصال الدورية تفشل كل بضع ثوانٍ أثناء الانقطاع: نافذة أطول حتى لا تغرق السجل. */
    private val quietRepeatWindowMs: Long = 5 * 60_000
) {
    data class Decision(val record: Boolean, val repeats: Int = 1, val suppressedSummary: Int = 0)

    private var windowStart = 0L
    private var successInWindow = 0
    private var suppressedSuccess = 0
    private class Rep(var lastRecordedMs: Long, var suppressed: Int)
    private val reps = LinkedHashMap<String, Rep>()
    private val quietFailing = HashMap<String, Boolean>()

    /** @param summary عدد النجاحات المحجوبة في النافذة السابقة (>0 ⇒ يُسجَّل ملخص). */
    @Synchronized
    fun successDecision(key: String, quiet: Boolean, nowMs: Long): Decision {
        val summary = roll(nowMs)
        if (quiet) {
            val wasFailing = quietFailing.put(key, false) == true
            return Decision(record = wasFailing, suppressedSummary = summary)
        }
        if (successInWindow < successPerWindow) { successInWindow++; return Decision(true, suppressedSummary = summary) }
        suppressedSuccess++
        return Decision(false, suppressedSummary = summary)
    }

    @Synchronized
    fun failureDecision(key: String, quiet: Boolean, nowMs: Long): Decision {
        val summary = roll(nowMs)
        // مفتاح التعافي بلا رمز الخطأ (ما بعد |): النجاح لا يعرف رمز الفشل السابق
        if (quiet) quietFailing[key.substringBefore('|')] = true
        val r = reps[key]
        if (r != null && nowMs - r.lastRecordedMs < (if (quiet) quietRepeatWindowMs else repeatWindowMs)) { r.suppressed++; return Decision(false, suppressedSummary = summary) }
        val repeats = 1 + (r?.suppressed ?: 0)
        reps.remove(key)
        reps[key] = Rep(nowMs, 0)
        if (reps.size > MAX_KEYS) reps.remove(reps.keys.first())
        return Decision(true, repeats, summary)
    }

    /** يدوّر نافذة النجاح ويرجع عدد المحجوب فيها لتسجيل ملخص. */
    private fun roll(nowMs: Long): Int {
        if (nowMs - windowStart < windowMs) return 0
        val s = suppressedSuccess
        windowStart = nowMs; successInWindow = 0; suppressedSuccess = 0
        return s
    }

    private companion object { const val MAX_KEYS = 200 }
}
