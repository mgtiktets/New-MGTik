package ps.mgtik.hotspot.domain.usage

/**
 * قراءة جلسة واحدة من الراوتر بالحد الأدنى اللازم للقياس. [key] = هوية الجلسة الثابتة (UmSessionHistory.identity).
 * العدّادان تراكميان منذ بداية الجلسة: upload = ما أرسله العميل، download = ما استقبله (اتجاه المستخدم).
 * [startedEpochSec] لحظة البدء الحقيقية (UTC) إن أمكن اشتقاقها من ساعة الراوتر، وإلا null (لا تقدير).
 */
data class SessionReading(
    val key: String,
    val username: String,
    val uploadBytes: Long,
    val downloadBytes: Long,
    val live: Boolean,
    val startedEpochSec: Long?
)

/** آخر قراءة معروفة لجلسة (نقطة أساس للفرق التالي). [settled] = انتهت الجلسة وسُوِّي استهلاكها فلا تُحتسب ثانية. */
data class Checkpoint(
    val key: String,
    val username: String,
    val uploadBytes: Long,
    val downloadBytes: Long,
    val lastSeenMs: Long,
    val settled: Boolean
)

data class UsageDelta(val uploadBytes: Long, val downloadBytes: Long) {
    val isZero: Boolean get() = uploadBytes == 0L && downloadBytes == 0L
    operator fun plus(o: UsageDelta) = UsageDelta(uploadBytes + o.uploadBytes, downloadBytes + o.downloadBytes)
    companion object { val ZERO = UsageDelta(0L, 0L) }
}

enum class BucketKind { HOUR, DAY }

/**
 * زيادة على خانة زمنية. HOUR: [bucket] = بداية الساعة المحلية للراوتر كثواني epoch UTC. DAY: [bucket] = رقم اليوم المحلي (epoch-day).
 * [observedMs] = زمن رُصد فعلاً داخل الخانة (فترات جمع سليمة)، [unobservedMs] = زمن داخل الخانة تخلّل فجوة جمع (بيانات ناقصة).
 */
data class BucketIncrement(
    val kind: BucketKind,
    val bucket: Long,
    val downloadBytes: Long,
    val uploadBytes: Long,
    val observedMs: Long,
    val unobservedMs: Long
)

/** صف خانة مخزَّنة (نفس شكل [BucketIncrement] لكن بالقيم التراكمية الحالية). */
data class UsageBucketRow(
    val kind: BucketKind,
    val bucket: Long,
    val downloadBytes: Long,
    val uploadBytes: Long,
    val observedMs: Long,
    val unobservedMs: Long
)
