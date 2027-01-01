package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.ProfileCategory
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SystemClass
import ps.mgtik.hotspot.domain.model.UserAdminDetails
import ps.mgtik.hotspot.domain.model.UserOrigin
import ps.mgtik.hotspot.domain.model.UserProfileAssignment
import ps.mgtik.hotspot.domain.model.UserProfileState
import java.time.Duration
import java.time.Instant

/**
 * UserDetailRules - قواعد نقية لشاشة تفاصيل المستخدم (بلا Android/Firebase) كي تُختبر وتبقى الواجهة عرضاً فقط.
 * كل قيمة غائبة تأتي مع سبب صريح ([Gap]) بدل أن تُترك فارغة دون تفسير.
 */
object UserDetailRules {

    /** سبب غياب قيمة مالية. */
    enum class Gap {
        /** لم تُحمَّل بعد. */ NOT_LOADED,
        /** فشلت القراءة. */ FAILED,
        /** مستخدم متبنّى: لا طلب ولا دفعة. */ ADOPTED,
        /** مستخدم فردي: أُنشئ بلا طلب فلا سعر بيع مثبَّت. */ SINGLE_NO_ORDER,
        /** الدفعة/الاشتراك بلا لقطة سعر (سابق للتسعير المركزي). */ NO_SNAPSHOT,
        /** لا يوجد حقل تكلفة معتمد في النظام. */ NO_COST_SOURCE,
        /** الباقة غير مربوطة بفئة ذات سعر. */ NO_CATEGORY_PRICE
    }

    /** قيمة مالية أو سبب غيابها (أحدهما دائماً). */
    data class Money(val minor: Long? = null, val gap: Gap? = null) {
        init { require((minor == null) != (gap == null)) { "Money needs exactly one of minor/gap" } }
        companion object {
            fun of(v: Long) = Money(minor = v)
            fun missing(g: Gap) = Money(gap = g)
        }
    }

    data class Financials(
        val packagePrice: Money,
        val sellPrice: Money,
        val cost: Money,
        /** wire مصدر التسعير بحروف صغيرة؛ null = غير معروف. */
        val sourceWire: String?,
        val currency: String?
    )

    /**
     * المالية:
     *  - سعر الباقة: المشترك ← سعر الاشتراك قبل الخصم؛ غيره ← سعر التجزئة لفئة الباقة (مصدر السعر الوحيد في PricingPolicy).
     *  - سعر البيع: المشترك ← السعر الفعلي بعد الخصم؛ مولَّد بدفعة ← لقطة سعر الوحدة وقت التوليد؛ فردي/متبنّى ← لا سعر (بلا طلب).
     *  - التكلفة: لا مصدر معتمداً (PricingRule.costPriceMinor قديم ولا يُكتب)، فتُعرض بسبب لا بصفر.
     */
    fun financials(
        origin: UserOrigin,
        systemClass: SystemClass,
        batchId: String?,
        sub: Subscription?,
        admin: UserAdminDetails?,
        adminLoaded: Boolean,
        adminFailed: Boolean,
        category: ProfileCategory?
    ): Financials {
        val cost = Money.missing(Gap.NO_COST_SOURCE)
        if (systemClass == SystemClass.SUBSCRIPTION) {
            val s = sub ?: return Financials(Money.missing(Gap.NOT_LOADED), Money.missing(Gap.NOT_LOADED), cost, null, null)
            val listed = if (s.priceMinor > 0L) Money.of(s.priceMinor) else Money.missing(Gap.NO_SNAPSHOT)
            val sell = if (s.effectivePriceMinor > 0L) Money.of(s.effectivePriceMinor) else Money.missing(Gap.NO_SNAPSHOT)
            return Financials(listed, sell, cost, s.priceSource.lowercase().takeIf { it.isNotBlank() }, s.priceCurrency.takeIf { it.isNotBlank() })
        }
        val catPrice = category?.retailPriceMinor?.takeIf { PricingPolicy.isPriceValid(it) }
        val packagePrice = if (catPrice != null) Money.of(catPrice) else Money.missing(Gap.NO_CATEGORY_PRICE)
        val currency = category?.currency?.takeIf { it.isNotBlank() }
        val sell: Money
        var source: String? = null
        var cur = currency
        when {
            origin == UserOrigin.ADOPTED -> sell = Money.missing(Gap.ADOPTED)
            batchId.isNullOrBlank() -> sell = Money.missing(Gap.SINGLE_NO_ORDER)
            adminFailed -> sell = Money.missing(Gap.FAILED)
            !adminLoaded -> sell = Money.missing(Gap.NOT_LOADED)
            admin?.unitPriceMinor != null -> {
                sell = Money.of(admin.unitPriceMinor)
                source = admin.priceSource?.lowercase()
                cur = admin.priceCurrency ?: currency
            }
            else -> sell = Money.missing(Gap.NO_SNAPSHOT)
        }
        return Financials(packagePrice, sell, cost, source, cur)
    }

    /** المدة المتبقية من الصلاحية بالثواني؛ null = لا تاريخ انتهاء معروف. لا تقل عن 0 (المنتهي = 0 لا سالب). */
    fun remainingValiditySeconds(expiresAt: Instant?, now: Instant): Long? =
        expiresAt?.let { Duration.between(now, it).seconds.coerceAtLeast(0L) }

    /**
     * استهلاك الفترة الحالية كما يراه كل أقسام الشاشة: المصدر الوحيد [UsageSummaryRules] (الذي يستعمله مخطط النشاط أيضاً،
     * والمتبقي فيه من [UserAccessRules] نفسها التي تقرر المنع). null = لم تُقرأ لقطة الراوتر (غير متاح، لا أصفار).
     */
    data class Usage(val time: UsageMeter, val data: UsageMeter)

    fun usage(snapshot: RouterUserSnapshot?): Usage? =
        snapshot?.let { Usage(UsageSummaryRules.time(it), UsageSummaryRules.data(it)) }

    /**
     * ترتيب عرض إسنادات البروفايل: النشط أولاً، ثم المنتظِر، ثم المستخدَم/المنتهي/غير المعروف؛ وداخل كل مجموعة الأحدث أولاً
     * (الراوتر يعيد الصفوف الأقدم أولاً فيُعكس الترتيب الأصلي). الترتيب ثابت ولا يحذف أو يدمج أي صف (البروفايل المكرر يظهر بعدد مرات إسناده).
     */
    fun orderedAssignments(list: List<UserProfileAssignment>): List<UserProfileAssignment> {
        fun rank(s: UserProfileState) = when (s) {
            UserProfileState.ACTIVE -> 0
            UserProfileState.WAITING -> 1
            else -> 2
        }
        return list.asReversed().sortedBy { rank(it.state) }
    }

    /**
     * حالة البروفايل الجاري حين لا يعرض الراوتر حقل حالة (v6، actual-profile فقط): وجوده في actual-profile ⇒ جارٍ،
     * وحد وقت/حجم مستنفد ⇒ مستخدَم. لا تخمين «بانتظار البدء» من غياب الاستهلاك (المنتظِرة لا تظهر في actual-profile أصلاً). مشتقة من لقطة الراوتر، لا قراءة مباشرة للحالة.
     */
    fun currentProfileState(snapshot: RouterUserSnapshot): UserProfileState = when {
        UserAccessRules.blocks(snapshot, null, Instant.EPOCH).any { it != AccessBlock.DISABLED } -> UserProfileState.USED
        else -> UserProfileState.ACTIVE
    }
}
