package ps.mgtik.hotspot.domain.cleanup

/** درجة الدليل على دعم قدرة معينة في User Manager v6. */
enum class Evidence {
    /** تُقرأ/تُنفَّذ فعلاً في كود المشروع الحالي (مسارات v6 الموجودة). */
    IN_EXISTING_CODE,

    /** الاسم/الأمر مبني على التوثيق وغير مجرَّب على راوتر حقيقي: يُنفَّذ بتحقق إلزامي من النتيجة ويحتاج فحصاً ميدانياً. */
    NEEDS_ROUTER_VERIFICATION,

    /** لا يوجد حقل/أمر مثبت في v6 ضمن هذا المشروع: غير مُنفَّذ ولا يُعرض في الفلتر. */
    UNSUPPORTED
}

data class Capability(val key: String, val evidence: Evidence, val source: String, val note: String)

/**
 * مصفوفة توافق الفلاتر والحذف مع User Manager v6 (الإصدار المستهدف حالياً). مصدر واحد تستعمله الواجهة والتوثيق.
 * الإضافة المستقبلية لـ v7 = مصفوفة موازية، دون تغيير المحرك (المحرك لا يعرف الإصدار؛ طبقة البيانات تفعل).
 */
object CleanupCompatibility {

    val v6: List<Capability> = listOf(
        Capability("users.read", Evidence.IN_EXISTING_CODE, "/tool/user-manager/user", "username, actual-profile, disabled, comment (UserManV6Dialect.toUser)"),
        Capability("users.state", Evidence.IN_EXISTING_CODE, "UmUserStatus.classify", "UNUSED/ACTIVE/EXPIRED/DISABLED من الجلسات والباقة الجارية؛ الباقة الجارية في v6 = actual-profile"),
        Capability("users.usage", Evidence.IN_EXISTING_CODE, "/tool/user-manager/session", "الاستهلاك والمدة مجموع جلسات المستخدم بعد إزالة التكرار (UmSessionHistory.dedupe)"),
        Capability("users.lastSeen", Evidence.NEEDS_ROUTER_VERIFICATION, "/tool/user-manager/session", "مشتق من from-time/till-time؛ أسماء حقول وقت الجلسة في v6 لم تُجرَّب على راوتر حقيقي"),
        Capability("users.delete", Evidence.IN_EXISTING_CODE, "/tool/user-manager/user remove", "deleteUser + تحقق بقراءة ثانية (مستخدَم في الحذف الحالي)"),
        Capability("users.delete.sideEffects", Evidence.NEEDS_ROUTER_VERIFICATION, "-", "هل يبقي v6 جلسات/سجلات المستخدم المحذوف؟ لا يُفترض؛ يتحقق منه الفحص الميداني (§الفحص الميداني)"),
        Capability("users.expiryDate", Evidence.UNSUPPORTED, "-", "لا يُقرأ تاريخ انتهاء صلاحية في v6 ضمن الكود (end-time خاص بـ v7)؛ لا فلتر عليه"),
        Capability("users.createdAt", Evidence.UNSUPPORTED, "-", "لا حقل تاريخ إنشاء مثبت للمستخدم في v6؛ لا فلتر عليه"),
        Capability("users.owner", Evidence.UNSUPPORTED, "-", "علاقة المالك غير موثوقة (customer/owner لم تُقرأ على المستخدم)؛ لا فلتر عليه"),
        Capability("sessions.read", Evidence.NEEDS_ROUTER_VERIFICATION, "/tool/user-manager/session", "user, active, status, uptime, upload, download, from-time|started, till-time|ended, terminate-cause"),
        Capability("sessions.delete", Evidence.NEEDS_ROUTER_VERIFICATION, "/tool/user-manager/session remove", "remove بالـ .id؛ لا يُعدّ ناجحاً إلا بعد قراءة ثانية تثبت غياب الصف"),
        Capability("sessions.profile", Evidence.UNSUPPORTED, "-", "صف الجلسة في v6 لا يحمل الباقة؛ ربطه بالباقة الجارية للمستخدم يضلّل فلا يُستعمل"),
        Capability("logs.read", Evidence.IN_EXISTING_CODE, "/tool/user-manager/log", "قراءة فقط (UmLogRepository)"),
        Capability("logs.delete", Evidence.UNSUPPORTED, "-", "غير مُنفَّذ: لم يثبت أن v6 يحذف سجلات يوزر مانجر وحدها دون سجلات النظام")
    )

    /** قدرات الراوتر نفسه (RouterOS v6/v7 معاً: المسارات نفسها، والنقل REST/API يخفيه RouterApi). */
    val router: List<Capability> = listOf(
        Capability("hotspotUsers.read", Evidence.IN_EXISTING_CODE, "/ip/hotspot/user", "name, profile, disabled, comment, uptime, bytes-in/out, limit-uptime, limit-bytes-total (HotspotSource.listUsers)"),
        Capability("hotspotUsers.state", Evidence.IN_EXISTING_CODE, "HotspotUserStats", "المنتهي = استُنفد limit-uptime أو limit-bytes؛ لا تاريخ انتهاء على مستخدم الهوتسبوت"),
        Capability("hotspotUsers.delete", Evidence.IN_EXISTING_CODE, "/ip/hotspot/user remove", "HotspotSource.removeUser + تحقق بقراءة ثانية؛ المتصلون الآن محميون"),
        Capability("hotspotUsers.inactiveSince", Evidence.UNSUPPORTED, "-", "لا حقل «آخر دخول» على /ip/hotspot/user؛ لا فلتر عدم النشاط ولا يُخترع من العدّادات"),
        Capability("logs.read", Evidence.NEEDS_ROUTER_VERIFICATION, "/log", "time, topics, message؛ صيغة time تختلف (بلا سنة أو بتاريخ كامل) فتُحَل على ساعة الراوتر وغير القابل للحل يُترك بلا وقت"),
        Capability("logs.deleteSelected", Evidence.UNSUPPORTED, "-", "نظام مايكروتك لا يحذف سطور سجل مفردة ولا حسب Topic أو الوقت"),
        Capability("logs.clearBuffer", Evidence.NEEDS_ROUTER_VERIFICATION, "/system/logging/action memory-lines", "الطريقة الوحيدة: تقليص memory-lines إلى 1 ثم إعادتها لقيمتها؛ يمسح كل سجل الذاكرة لا المطابق فقط، ويُتحقق بقراءة ثانية")
    )

    data class DeleteSupport(val enabled: Boolean, val evidence: Evidence, val reasonKey: String?)

    fun deleteSupport(target: CleanupTarget): DeleteSupport = when (target) {
        CleanupTarget.USERS -> DeleteSupport(true, Evidence.IN_EXISTING_CODE, null)
        CleanupTarget.SESSIONS -> DeleteSupport(true, Evidence.NEEDS_ROUTER_VERIFICATION, null)
        CleanupTarget.LOGS -> DeleteSupport(false, Evidence.UNSUPPORTED, "logs.delete")
        CleanupTarget.HOTSPOT_USERS -> DeleteSupport(true, Evidence.IN_EXISTING_CODE, null)
        // «الحذف» = مسح كل سجل الذاكرة (لا حذف انتقائي): [clearsWholeBuffer] يميّزه عن الحذف عنصراً عنصراً
        CleanupTarget.ROUTER_LOGS -> DeleteSupport(true, Evidence.NEEDS_ROUTER_VERIFICATION, null)
    }

    /** true = لا يمكن حذف عناصر محددة؛ التنفيذ يمسح المخزن كله ويجب أن تقول الواجهة ذلك صراحة. */
    /**
     * المسح المجدول لسجل الراوتر موقوف: يفرغ المخزن كله دون حضور المستخدم. يُعاد تفعيله فقط بعد التحقق من الأرشيف الدائم
     * على راوتر حقيقي. المسح اليدوي (معاينة + تأكيد) غير متأثر.
     */
    const val SCHEDULED_LOG_CLEAR_ENABLED = false

    fun clearsWholeBuffer(target: CleanupTarget): Boolean = target == CleanupTarget.ROUTER_LOGS

    /** الحقول المعروضة في المنشئ لهذا النوع (كلها مبنية على قدرات غير UNSUPPORTED). */
    fun fieldsFor(target: CleanupTarget): List<CleanupField> = CleanupField.entries.filter { it.target == target }
}
