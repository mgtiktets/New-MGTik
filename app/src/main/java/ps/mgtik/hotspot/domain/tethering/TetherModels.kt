package ps.mgtik.hotspot.domain.tethering

/** مصدر الحساب. أسماء المستخدمين والباقات قد تتكرر بين المصدرين فلا تُطابَق دونه. */
enum class AccountSource { HOTSPOT, USER_MANAGER }

/** ALLOW: المشاركة مسموحة (يستمر الرصد). EXCLUDE: خارج الكشف والحماية كلياً. «العودة للعامة» = حذف السياسة. */
enum class TetherAction { BLOCK, ALLOW, EXCLUDE, MONITOR }

data class UserRef(val source: AccountSource, val name: String) {
    fun matches(other: UserRef) = source == other.source && name == other.name
}

data class ProfileRef(val source: AccountSource, val name: String) {
    fun matches(other: ProfileRef) = source == other.source && name == other.name
}

/** مستوى التطبيق؛ الأعلى [rank] يغلب. */
enum class ScopeLevel(val rank: Int) { GLOBAL(1), SOURCE(2), PROFILE_GROUP(3), PROFILE(4), USER_GROUP(5), USER(6) }

sealed interface PolicyTarget {
    val level: ScopeLevel

    data object Everyone : PolicyTarget { override val level = ScopeLevel.GLOBAL }
    data class Source(val source: AccountSource) : PolicyTarget { override val level = ScopeLevel.SOURCE }
    data class ProfileGroup(val profiles: List<ProfileRef>) : PolicyTarget { override val level = ScopeLevel.PROFILE_GROUP }
    data class Profile(val profile: ProfileRef) : PolicyTarget { override val level = ScopeLevel.PROFILE }
    data class UserGroup(val users: List<UserRef>) : PolicyTarget { override val level = ScopeLevel.USER_GROUP }
    data class User(val user: UserRef) : PolicyTarget { override val level = ScopeLevel.USER }
}

/**
 * سياسة واحدة. الاستثناء سياسة بإجراء [TetherAction.EXCLUDE]، فلا يوجد محرك ثانٍ للاستثناءات.
 * [order]: عند تساوي المستوى يغلب الأصغر. [expiresAtMs] = null تعني دائمة.
 */
data class TetherPolicy(
    val id: String,
    val name: String,
    val target: PolicyTarget,
    val action: TetherAction,
    val order: Int = 0,
    val enabled: Boolean = true,
    val createdAtMs: Long = 0,
    val expiresAtMs: Long? = null,
    val note: String = ""
) {
    fun isExpired(nowMs: Long) = expiresAtMs != null && nowMs >= expiresAtMs
}

/** هوية المشترك كما تصل من خدمات الجلسات الحالية. [profile] = null: غير معروفة. */
data class TetherSubject(val user: UserRef, val profile: String?)

data class TetherSettings(
    val enabled: Boolean = true,
    /** عند غياب أي سياسة: مراقبة وتنبيه، بلا منع تلقائي. */
    val defaultAction: TetherAction = TetherAction.MONITOR,
    /** منع تلقائي على الراوتر لمن حالته «مراقبة» بعد رصد مستمر للمشاركة. */
    val autoBlock: Boolean = false,
    /** عدد راوترات المشغل (الموجِّهة) بين هذا الراوتر والمشتركين؛ كل منها ينقص TTL بواحد. */
    val hops: Int = 0
)

/** السياسة الفعلية وسبب اختيارها. [winner] = null: الإعداد الافتراضي أو الميزة معطلة. */
data class EffectiveDecision(
    val action: TetherAction,
    val winner: TetherPolicy?,
    /** سياسات منطبقة خسرت، مرتبة بالأولوية (لعرض «لماذا»). */
    val overridden: List<TetherPolicy>,
    val featureDisabled: Boolean = false,
    /** توجد سياسة باقة مفعّلة لهذا المصدر لكن باقة المشترك غير معروفة، فقد يكون القرار ناقصاً. */
    val profileUnknown: Boolean = false
) {
    val detects get() = !featureDisabled && action != TetherAction.EXCLUDE
    val enforces get() = !featureDisabled && action == TetherAction.BLOCK
    val alerts get() = !featureDisabled && (action == TetherAction.MONITOR || action == TetherAction.BLOCK)
}
