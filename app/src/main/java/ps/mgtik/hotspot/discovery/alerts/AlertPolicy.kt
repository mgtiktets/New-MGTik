package ps.mgtik.hotspot.discovery.alerts

import ps.mgtik.hotspot.discovery.settings.DiscoverySettings

enum class DeviceAlertType { NEW_DEVICE, UNKNOWN_DEVICE, IDENTITY_CHANGED, CONFLICT }

/**
 * قرار إرسال تنبيه اكتشاف اختياري. القواعد:
 *  - جهاز مستثنى ⇒ لا تنبيه أبداً.
 *  - الجولة الأولى (baseline: لا أجهزة محفوظة قبلها) ⇒ لا «جهاز جديد/غير معروف» (وإلا أُغرق المستخدم بكل ما في الشبكة).
 *  - غير ذلك حسب إعدادات المستخدم لكل نوع.
 * (انقطاع/عودة الأجهزة المسجَّلة له مساره الخاص في PresenceTracker.)
 */
object AlertPolicy {
    fun allowed(type: DeviceAlertType, mac: String?, s: DiscoverySettings, baseline: Boolean): Boolean {
        if (s.isExcluded(mac)) return false
        if (baseline && (type == DeviceAlertType.NEW_DEVICE || type == DeviceAlertType.UNKNOWN_DEVICE)) return false
        return when (type) {
            DeviceAlertType.NEW_DEVICE -> s.alertNewDevice
            DeviceAlertType.UNKNOWN_DEVICE -> s.alertUnknownDevice
            DeviceAlertType.IDENTITY_CHANGED -> s.alertIdentityChange
            DeviceAlertType.CONFLICT -> s.alertConflict
        }
    }
}
