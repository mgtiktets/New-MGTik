package ps.mgtik.hotspot.domain.subscription

import ps.mgtik.hotspot.domain.broadband.SubscriptionTag
import ps.mgtik.hotspot.domain.model.Subscription
import java.security.MessageDigest
import java.time.LocalTime
import java.time.ZoneId

/** قواعد نقية لربط الاشتراك بحساب PPP / Hotspot على الراوتر. */
object AccountRules {
    /** معرّف الوسم (8 خانات) ثابت لكل اشتراك: يُعرف به حسابه بعد انقطاع أو إعادة تسمية. */
    fun tagId(subscriptionId: String): String =
        MessageDigest.getInstance("SHA-256").digest(subscriptionId.toByteArray()).take(4)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /**
     * يوم التعطيل المكتوب في وسم PPP. مهمة الراوتر تعطّل عند بداية ذلك اليوم، فيُقرَّب للأعلى حتى لا يُقطع المشترك
     * قبل وقت انتهائه (التطبيق يعطّل في الوقت الدقيق إن كان متصلاً).
     */
    fun tagEndDay(expiresAt: String, zone: ZoneId): Long? {
        val at = SubscriptionRules.parse(expiresAt)?.atZone(zone) ?: return null
        val day = at.toLocalDate().toEpochDay()
        return if (at.toLocalTime() == LocalTime.MIDNIGHT) day else day + 1
    }

    /** وسم PPP الجديد: يحتفظ بمعرّف الموجود، ورقم المراجعة يزيد دائماً حتى يعتمده مركز البرودباند. */
    fun tagFor(sub: Subscription, comment: String, hold: Boolean, nowSeconds: Long, zone: ZoneId): SubscriptionTag {
        val old = SubscriptionTag.parse(comment)
        // مع التجديد التلقائي لا يُكتب تاريخ قطع: مهمة الراوتر قد تقطع المشترك قبل أن يصل الهاتف ليجدد
        val end = if (sub.autoRenewal) null else tagEndDay(sub.expiresAt, zone)
        return SubscriptionTag(old?.id ?: tagId(sub.id), end, hold,
            maxOf(nowSeconds, (old?.rev ?: 0) + 1))
    }

    /**
     * هل الحساب الموجود بالاسم نفسه حساب هذا الاشتراك؟ لا يُستولى على حساب شخص آخر: إما وسمه ([marked])، أو ربط
     * صريح طلبه المشغل، أو الحساب نفسه الذي سُجّل من مزامنة ناجحة سابقة ([sameAccount]).
     */
    fun owns(sub: Subscription, marked: Boolean, sameAccount: Boolean): Boolean = marked || sub.linkedExisting || sameAccount
}
