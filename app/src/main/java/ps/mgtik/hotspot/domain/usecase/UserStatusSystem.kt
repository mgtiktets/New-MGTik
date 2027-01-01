package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.RouterUserSnapshot

/**
 * حالة الحساب/الباقة (محور واحد). منفصلة تماماً عن حالة الاتصال [ConnectionStatus] وعن علم الحساب نفسه:
 *  - SUSPENDED: الحساب معطَّل/موقوف.   - PENDING: إجراء معلّق غير مكتمل (لا يملكه إلا مصدر يعرف الأوامر المعلّقة).
 *  - EXPIRED: انتهت الصلاحية أو استُنفد حدّ وقت/حجم.   - NEW: لم يبدأ الاستخدام.
 *  - EXPIRING_SOON: بلغ عتبة التحذير (≥75% من أي حد أو صلاحية).   - ACTIVE: صالح للاستخدام.
 */
enum class UserStatus { NEW, ACTIVE, EXPIRING_SOON, EXPIRED, SUSPENDED, PENDING }

/** حالة الجلسة الآن. UNKNOWN = تعذّرت/لم تُقرأ الجلسات (لا نقول «غير متصل» دون قراءة فعلية). */
enum class ConnectionStatus { ONLINE, OFFLINE, UNKNOWN;
    companion object {
        fun of(sessionsKnown: Boolean, online: Boolean): ConnectionStatus =
            if (!sessionsKnown) UNKNOWN else if (online) ONLINE else OFFLINE
    }
}

/**
 * قرار الحالة من البيانات الفعلية وحدها، بنفس عتبات بقية التطبيق ([UsageSummaryRules.health]) فلا تختلف شارة هنا عن دوائر الباقة.
 * الترتيب: موقوف ← معلّق ← منتهٍ/مستنفَد ← جديد ← على وشك الانتهاء ← نشط.
 * null = لا لقطة ولا صلاحية (لا حالة مختلقة). لا يعتمد على الاتصال أبداً.
 */
object UserStatusResolver {
    fun resolve(disabled: Boolean, pending: Boolean, snapshot: RouterUserSnapshot?, validity: ValidityMeter? = null): UserStatus? {
        if (disabled) return UserStatus.SUSPENDED
        if (pending) return UserStatus.PENDING
        val health = UsageSummaryRules.health(snapshot, validity)
        return when (health) {
            UsageSummaryRules.PackageHealth.UNKNOWN -> null
            UsageSummaryRules.PackageHealth.EXPIRED, UsageSummaryRules.PackageHealth.EXHAUSTED -> UserStatus.EXPIRED
            UsageSummaryRules.PackageHealth.NOT_STARTED -> UserStatus.NEW
            UsageSummaryRules.PackageHealth.WARNING, UsageSummaryRules.PackageHealth.CRITICAL ->
                if (neverUsed(snapshot, validity)) UserStatus.NEW else UserStatus.EXPIRING_SOON
            UsageSummaryRules.PackageHealth.HEALTHY -> if (neverUsed(snapshot, validity)) UserStatus.NEW else UserStatus.ACTIVE
        }
    }

    /** لا استخدام مسجَّل (عدّادات مقروءة وصفرية) ولا صلاحية بدأت. عدّاد غير مقروء ≠ صفر. */
    private fun neverUsed(s: RouterUserSnapshot?, v: ValidityMeter?): Boolean {
        if (s == null) return false
        if (v != null && v.started) return false
        val time = s.usedUptimeSeconds
        val bytes = s.usedBytes
        if (time == null && bytes == null) return false
        return (time ?: 0L) == 0L && (bytes ?: 0L) == 0L
    }
}
