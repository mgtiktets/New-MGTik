package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.UserRecordStatus

/**
 * قواعد تجديد مستخدم NORMAL (نقية، تُختبر مباشرة). التنفيذ على الراوتر والسحابة في UserRepositoryImpl.
 * المشترك الشهري (SUBSCRIPTION) خارج هذه القواعد تماماً: تجديده من دورة حياة الاشتراك (SubscriptionEngine).
 */
object UserRenewRules {
    /** لا باقة حالية معروفة (لا إسناد جارٍ ولا تجديد مسجّل ولا مصدر إنشاء): يُطلب اختيار باقة أخرى صراحةً. */
    const val ERR_NO_CURRENT_PACKAGE = "ERR_USER_RENEW_NO_CURRENT_PACKAGE"

    /** انقطع الرد بعد وصول أمر الإسناد ولا وسيلة للتحقق منه (v6): لا إعادة تلقائية كي لا يتكرر الإسناد. */
    const val ERR_UNVERIFIED = "ERR_USER_RENEW_UNVERIFIED"

    /**
     * الباقة الحالية بالأولوية: ما يعمل على الراوتر الآن، ثم آخر باقة جُدِّد بها (v6 لا يعرض إسناداً منتظراً/منتهياً)،
     * ثم باقة الإنشاء. null = غير معروفة.
     */
    fun currentPackage(routerCurrent: String?, lastRenewed: String?, creation: String?): String? =
        listOf(routerCurrent, lastRenewed, creation).firstOrNull { !it.isNullOrBlank() }?.trim()

    /** المنتهي يعود فعالاً بعد تجديد متحقَّق منه؛ المعطَّل يبقى معطَّلاً (التفعيل قرار منفصل)، والفعال يبقى فعالاً. */
    fun statusAfterRenew(status: UserRecordStatus): UserRecordStatus =
        if (status == UserRecordStatus.EXPIRED) UserRecordStatus.ACTIVE else status
}
