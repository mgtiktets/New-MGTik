package ps.mgtik.hotspot.data.userman

/**
 * وسوم تبعية القراءات المشتركة. كل قراءة تعلن الوسوم التي تعتمد عليها ([RouterReadCoordinator.read])، وكل لهجة
 * تعلن الوسوم التي تغيّرها كتابة على مسار ([UserManDialect.writeTags]). الكتابة تُبطل القراءات التي تتقاطع وسومها معها.
 *
 * مبدأ الأمان: ما لم يُعلَن يُبطَل (قراءة بلا وسوم تُبطلها أي كتابة، وكتابة على مسار غير معروف تُبطل كل شيء).
 * لا يُستثنى شيء إلا بإعلان صريح، فنسيان إعلان يكلّف طلباً زائداً لا بياناً قديماً.
 */
enum class ReadTag {
    /** حسابات المستخدمين وإسناد الباقة لهم. */
    USERS,
    /** جلسات User Manager (الحية والمنتهية). */
    SESSIONS,
    /** الباقات (Profile) وLimitations وروابطها. */
    PROFILES,
    /** طوبولوجيا الشبكة وجداول ARP/DHCP/Bridge/Neighbor (مركز الشبكة واكتشاف الشبكة): لا تُبطلها كتابات User Manager. */
    NETWORK
}

/** وسوم القراءات المشتركة المسجّلة اليوم (مكان واحد للإعلان). */
object ReadTags {
    /** نظرة الاستهلاك: مستخدمون + باقات + جلسات. */
    val OVERVIEW: Set<ReadTag> = setOf(ReadTag.USERS, ReadTag.SESSIONS, ReadTag.PROFILES)
    /** الجزء الخفيف من النظرة العامة (مستخدمون + باقات + فترات + ساعة): لا تُبطله كتابة جلسات وحدها. */
    val OVERVIEW_USERS: Set<ReadTag> = setOf(ReadTag.USERS, ReadTag.PROFILES)
    /** الجزء الثقيل (سجل الجلسات بحقول التصنيف فقط): تُبطله كتابة الجلسات والمستخدمين (حذف مستخدم يحذف جلساته). */
    val OVERVIEW_SESSIONS: Set<ReadTag> = setOf(ReadTag.SESSIONS, ReadTag.USERS)
    /** الجلسات الحية: الجلسات + باقة كل مستخدم (اسمها فقط لا تعريف حدودها). */
    val LIVE: Set<ReadTag> = setOf(ReadTag.SESSIONS, ReadTag.USERS)
    /** لقطة مستخدم واحد: حسابه واستهلاكه وجلساته وباقته. */
    val USER: Set<ReadTag> = setOf(ReadTag.USERS, ReadTag.SESSIONS, ReadTag.PROFILES)
    /** جلسات مستخدم واحد (حية ومنتهية) وساعة الراوتر: تحليل النشاط وإحصائيات الحساب وسجل الجلسات تقرأها معاً. */
    val USER_SESSIONS: Set<ReadTag> = setOf(ReadTag.SESSIONS, ReadTag.USERS)
}
