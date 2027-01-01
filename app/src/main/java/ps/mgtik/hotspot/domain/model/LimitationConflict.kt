package ps.mgtik.hotspot.domain.model

/** حقل واحد متضارب بين قيمة التطبيق (السحابة) وقيمة Limitation على الراوتر. القيم نصوص جاهزة للعرض. */
data class LimitationFieldDiff(val field: String, val app: String, val router: String)

/** مصدر الاختلاف المكتشف: ما نعرفه عن آخر مرة كتبه التطبيق على الـ Limitation. */
enum class LimitationConflictSource {
    /** تغيّر الـ Limitation على الراوتر (يدوياً من User Manager) منذ آخر كتابة من التطبيق، وقيمه تخالف قيم التطبيق. */
    ROUTER_CHANGED,
    /** لا بصمة مسجّلة للـ Limitation (باقة قديمة/مستوردة): لا نعرف من غيّر، فيُترك القرار للمستخدم. */
    NOT_TRACKED
}

/** تعارض بين باقة في التطبيق والـ Limitation الأساسي المربوط بها على الراوتر. */
data class LimitationConflict(
    val profileId: String,
    val profileName: String,
    val routerProfile: String,
    val limitationName: String,
    val diffs: List<LimitationFieldDiff>,
    val source: LimitationConflictSource
)

/** حل التعارض: اعتماد ما على الراوتر في التطبيق، أو فرض قيم التطبيق على الراوتر. */
enum class ConflictResolution { KEEP_ROUTER, KEEP_APP }
