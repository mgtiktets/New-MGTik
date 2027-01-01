package ps.mgtik.hotspot.domain.logs

enum class Tri { YES, NO, UNVERIFIED }

enum class UmEventKey { AUTH_OK, AUTH_FAIL, ACCOUNTING, SESSIONS, EXPIRY, USER_ADMIN, PAYMENTS, APP_OPERATIONS }

/** صف في جدول قدرات أحداث User Manager. UNVERIFIED = لا دليل على هذا الراوتر بعد؛ لا يُعرض أي خيار تحكم بناءً عليه. */
data class UmEventCapability(
    val key: UmEventKey,
    val readableInUmLog: Tri,
    val readableInSystemLog: Tri,
    val controllable: Tri,
    val historical: Tri,
    val needsFutureLogging: Tri
)

object UmEventCapabilities {
    /**
     * الأدلة المستعملة فقط:
     *  - قراءة UM Log لأنواع auth/acct والجلسات وانتهاء الباقة: المحلل الحالي يقرؤها فعلاً (كود موجود).
     *  - ظهور أحداث UM في System Log: YES فقط إن رُصد موضوع user-manager في `/log` ([umTopicObserved])؛ وإلا غير مثبت (v6 يقرأ UM Log من قائمة منفصلة).
     *  - إمكانية التحكم بالتسجيل والعمق التاريخي: غير مثبتة حتى يحسمها مجس التدقيق (`/console/inspect` على tool/user-manager) وحجم المخزن.
     *  - عمليات المصادر الإدارية: سجل التدقيق الداخلي للتطبيق (audit_log) هو المصدر الوحيد، فيحتاج تسجيلاً مستقبلياً من التطبيق.
     */
    fun matrix(umTopicObserved: Boolean): List<UmEventCapability> {
        val sys = if (umTopicObserved) Tri.YES else Tri.UNVERIFIED
        fun logRow(k: UmEventKey) = UmEventCapability(k, Tri.YES, sys, Tri.UNVERIFIED, Tri.UNVERIFIED, Tri.NO)
        return listOf(
            logRow(UmEventKey.AUTH_OK), logRow(UmEventKey.AUTH_FAIL), logRow(UmEventKey.ACCOUNTING), logRow(UmEventKey.SESSIONS), logRow(UmEventKey.EXPIRY),
            UmEventCapability(UmEventKey.USER_ADMIN, Tri.UNVERIFIED, Tri.UNVERIFIED, Tri.UNVERIFIED, Tri.UNVERIFIED, Tri.YES),
            UmEventCapability(UmEventKey.PAYMENTS, Tri.NO, Tri.UNVERIFIED, Tri.UNVERIFIED, Tri.UNVERIFIED, Tri.UNVERIFIED),
            UmEventCapability(UmEventKey.APP_OPERATIONS, Tri.NO, Tri.NO, Tri.NO, Tri.YES, Tri.YES)
        )
    }
}
