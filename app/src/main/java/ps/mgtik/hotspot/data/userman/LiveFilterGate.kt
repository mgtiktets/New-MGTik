package ps.mgtik.hotspot.data.userman

/**
 * بوابة الوثوق بتصفية الجلسات الحيّة على الراوتر نفسه (بدل تنزيل جدول الجلسات كاملاً).
 * صيغة استعلام الأعلام لم تُثبَّت على كل راوتر وخطؤها يُخفي جلسات حية بصمت، فلا يُوثَق بها قبل إثباتها:
 * - [Mode.VERIFY]: كل قراءة تُجرى مصفّاة ثم تُقارَن بقراءة خفيفة كاملة (id/user/active/status)، وتُستعمل النتيجة المصفّاة
 *   فقط إذا طابقت. المطابقة لا تُعدّ إثباتاً ما دامت الجلسات الحيّة الفعلية صفراً (تصفية خاطئة تعيد فارغاً أيضاً).
 * - [Mode.TRUSTED]: طابقت مرة وفيها جلسات؛ قراءة مصفّاة فقط. أي خطأ ← [Mode.OFF].
 * - [Mode.OFF]: قراءة كاملة دائماً (فشل الاستعلام، أو عدم تطابق [maxMismatches] مرات).
 * عدم التطابق المفرد قد يكون تغيّراً حقيقياً بين القراءتين، لذلك يُسمح بأكثر من محاولة قبل الإغلاق النهائي.
 */
internal class LiveFilterGate(private val maxMismatches: Int = 3) {
    enum class Mode { VERIFY, TRUSTED, OFF }

    @Volatile var mode: Mode = Mode.VERIFY
        private set
    private var mismatches = 0

    /** يحكم على نتيجة مصفّاة مقابل الحقيقة (معرّفات الحيّة من القراءة الكاملة)؛ true = تُستعمل النتيجة المصفّاة. */
    @Synchronized fun judge(expectedLive: Set<String>, filteredLive: Set<String>): Boolean {
        if (expectedLive.isEmpty()) return filteredLive.isEmpty()
        if (expectedLive == filteredLive) { mode = Mode.TRUSTED; return true }
        if (++mismatches >= maxMismatches) mode = Mode.OFF
        return false
    }

    /** فشل استعلام التصفية (رفض الراوتر أو خطأ): لا إعادة محاولة له. */
    @Synchronized fun failed() { mode = Mode.OFF }
}
