package ps.mgtik.hotspot.ops.diagnostics

enum class IssueStatus { NEW, INVESTIGATING, IDENTIFIED, RESOLVED, RECURRING }

/**
 * دورة حياة المشكلة. لا حلّ تلقائياً أبداً: الحالة RESOLVED يضعها المطوّر يدوياً فقط،
 * وإذا ظهر حدث جديد بنفس البصمة بعد ذلك تصبح RECURRING (انحدار) وتُسجَّل في خط زمن المشكلة.
 */
object IssueLifecycle {

    /** الانتقالات اليدوية المسموحة. */
    fun allowedTransitions(from: IssueStatus): Set<IssueStatus> = when (from) {
        IssueStatus.NEW -> setOf(IssueStatus.INVESTIGATING, IssueStatus.IDENTIFIED, IssueStatus.RESOLVED)
        IssueStatus.INVESTIGATING -> setOf(IssueStatus.IDENTIFIED, IssueStatus.RESOLVED, IssueStatus.NEW)
        IssueStatus.IDENTIFIED -> setOf(IssueStatus.INVESTIGATING, IssueStatus.RESOLVED)
        IssueStatus.RESOLVED -> setOf(IssueStatus.INVESTIGATING)
        IssueStatus.RECURRING -> setOf(IssueStatus.INVESTIGATING, IssueStatus.IDENTIFIED, IssueStatus.RESOLVED)
    }

    fun canTransition(from: IssueStatus, to: IssueStatus) = to in allowedTransitions(from)

    /** الحالة بعد ظهور حدث جديد بنفس البصمة (انتقال آلي وحيد: RESOLVED → RECURRING). */
    fun onOccurrence(current: IssueStatus): IssueStatus = if (current == IssueStatus.RESOLVED) IssueStatus.RECURRING else current

    /** حالات "مفتوحة" تُعرض في القائمة الافتراضية. */
    val OPEN = setOf(IssueStatus.NEW, IssueStatus.INVESTIGATING, IssueStatus.IDENTIFIED, IssueStatus.RECURRING)
}

enum class Trend { RISING, STABLE, FALLING, NEW }

object IssueTrend {
    /**
     * يقارن عدد الحدوث في النافذة الأخيرة بالتي قبلها. تغيّر أقل من الضعف/النصف يعدّ مستقراً حتى لا تتأرجح الإشارة مع أعداد صغيرة.
     * لا بيانات سابقة وحدث حديث ⇒ NEW.
     */
    fun of(recent: Int, previous: Int): Trend = when {
        recent == 0 && previous == 0 -> Trend.STABLE
        previous == 0 -> Trend.NEW
        recent >= previous * 2 -> Trend.RISING
        recent * 2 <= previous -> Trend.FALLING
        else -> Trend.STABLE
    }
}
