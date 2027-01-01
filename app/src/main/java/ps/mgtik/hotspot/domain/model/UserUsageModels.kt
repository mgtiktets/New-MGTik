package ps.mgtik.hotspot.domain.model

/**
 * حالة استهلاك الباقة لمستخدم موجود على User Manager (منفصلة تماماً عن حالة الاتصال الحالية):
 *  - UNUSED: لم يبدأ استخدام باقته بعد.
 *  - ACTIVE: بدأ الاستخدام ولم تنتهِ صلاحيته ولم يستنفد حدوده.
 *  - EXPIRED: بدأ الاستخدام وانتهت صلاحية باقته أو استنفد حدّ الوقت/الحجم.
 *  - DISABLED: الحساب معطَّل على الراوتر (لا يدخل في الفئات الثلاث).
 * المستخدم غير الموجود على الراوتر (محذوف) لا حالة له هنا: يغيب عن [UserUsageSnapshot.states].
 */
enum class UserUsageState { UNUSED, ACTIVE, EXPIRED, DISABLED }

/**
 * لقطة قُرئت من User Manager دفعة واحدة. المفاتيح بأحرف صغيرة (اسم الدخول غير حساس لحالة الأحرف).
 * [activeToday] = أسماء المستخدمين الفريدين الذين لهم نشاط مسجَّل اليوم (بتوقيت التطبيق)؛ null = تعذّر تحديده
 * (ساعة الراوتر غير مقروءة) فلا يُعرض رقم مضلل.
 */
data class UserUsageSnapshot(
    val states: Map<String, UserUsageState>,
    val activeToday: Set<String>?,
    val readAtMillis: Long,
    /** أسماء (بأحرف صغيرة) المستخدمين الذين لهم جلسة حيّة الآن على الراوتر. */
    val liveNow: Set<String> = emptySet()
)

/**
 * وسم المستخدم في قائمة المستخدمين:
 *  - LIVE: له جلسة حيّة الآن (أخضر «نشط»).
 *  - NEW: لم يُستخدم بعد (أزرق «جديد»).
 *  - USED: استُخدم سابقاً ولا جلسة حيّة الآن وما زال صالحاً (برتقالي «مستخدم»).
 *  - EXPIRED: استُخدم وانتهت صلاحيته/حدوده أو لا باقة جارية (أحمر «منتهي»).
 *  - DISABLED: معطَّل (خارج الفئات الأربع).
 */
enum class UserListLabel { LIVE, NEW, USED, EXPIRED, DISABLED }

object UserListLabels {
    /** null = الحالة غير معروفة (اللقطة لم تصل أو المستخدم غير موجود على الراوتر) فلا يُعرض وسم مضلل. */
    fun of(username: String, recordStatus: UserRecordStatus, snapshot: UserUsageSnapshot?): UserListLabel? {
        if (recordStatus == UserRecordStatus.DISABLED) return UserListLabel.DISABLED
        val key = username.trim().lowercase()
        val st = snapshot?.states?.get(key)
            ?: return if (recordStatus == UserRecordStatus.EXPIRED) UserListLabel.EXPIRED else null
        return when {
            st == UserUsageState.DISABLED -> UserListLabel.DISABLED
            key in snapshot.liveNow -> UserListLabel.LIVE
            st == UserUsageState.UNUSED -> UserListLabel.NEW
            st == UserUsageState.ACTIVE -> UserListLabel.USED
            else -> UserListLabel.EXPIRED
        }
    }
}

/** أرقام المؤشرات الخمسة لمجموعة مستخدمين محددة. */
data class UserUsageStats(
    val total: Int,
    val expired: Int,
    val active: Int,
    val unused: Int,
    /** معطَّلون أو غير موجودين على الراوتر: خارج الفئات الثلاث وتُعرض صراحةً كي يتطابق المجموع. */
    val unclassified: Int,
    /** null = غير متاح. */
    val activeToday: Int?
) {
    /** نسبة من الإجمالي (0..100)؛ 0 إن كان الإجمالي صفراً. */
    fun percentOf(count: Int): Int = if (total <= 0) 0 else Math.round(count * 100f / total)
}

object UserUsageStatsCalculator {
    /**
     * يحسب المؤشرات لـ [usernames] (المجموعة المعروضة بعد البحث والتصفية). المستخدم يُحتسب مرة واحدة مهما تكرر اسمه،
     * ومن لا حالة له في [snapshot] (غير موجود على الراوتر) يُحتسب في «غير مصنَّف».
     */
    fun compute(usernames: Collection<String>, snapshot: UserUsageSnapshot): UserUsageStats {
        val keys = usernames.mapTo(LinkedHashSet()) { it.trim().lowercase() }.apply { remove("") }
        var expired = 0; var active = 0; var unused = 0; var other = 0
        for (k in keys) when (snapshot.states[k]) {
            UserUsageState.EXPIRED -> expired++
            UserUsageState.ACTIVE -> active++
            UserUsageState.UNUSED -> unused++
            UserUsageState.DISABLED, null -> other++
        }
        val today = snapshot.activeToday?.let { set -> keys.count { it in set } }
        return UserUsageStats(keys.size, expired, active, unused, other, today)
    }
}
