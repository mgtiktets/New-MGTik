package ps.mgtik.hotspot.domain.backuppolicy

/** ماذا ستفعل الاستعادة بالبيانات الحالية. */
enum class RestoreEffect {
    /** تستبدل قاعدة User Manager كلها (مستخدمون/جلسات/عدادات) بما في النسخة. */
    REPLACE_UM_DATABASE,
    /** تستبدل إعدادات الراوتر كلها وتعيد تشغيله. */
    REPLACE_ROUTER_CONFIG,
    /** تنفّذ أوامر الملف فوق الإعدادات الحالية (دمج لا استبدال). */
    MERGE_ROUTER_SCRIPT
}

enum class RestoreWarning {
    /** النسخة أقدم من [RestoreAdvisor.OLD_DAYS] يوماً: ستفقد تغييرات أحدث منها. */
    OLD_BACKUP,
    /** النسخة على الهاتف فقط: ستُرفع إلى الراوتر أولاً. */
    UPLOAD_REQUIRED,
    VERSION_DIFFERS,
    /** سلامة النسخة لم تُفحص بعد. */
    UNVERIFIED,
    /** .rsc: قد يكرّر عناصر موجودة أو يتعارض معها. */
    MAY_DUPLICATE,
    /** الراوتر سيُعاد تشغيله وينقطع الاتصال مؤقتاً. */
    REBOOT,
    /** النسخة الوحيدة على ذاكرة RAM للراوتر (قد تضيع عند التشغيل). */
    ON_RAM
}

enum class RestoreBlock { CORRUPT, NO_USABLE_COPY, NOT_READY }

data class RestoreAdvice(
    val effect: RestoreEffect,
    val source: CopyLocation?,
    val needsUpload: Boolean,
    val willReboot: Boolean,
    val warnings: List<RestoreWarning>,
    val blocked: RestoreBlock?
)

object RestoreAdvisor {
    const val OLD_DAYS = 30L
    private const val DAY_MS = 86_400_000L

    /**
     * يلخّص قبل التنفيذ: المصدر المستعمل، الأثر، التحذيرات، وهل الاستعادة ممنوعة. [currentRos] إصدار الراوتر الحالي إن عُرف.
     * UM: يلزم نسخة المخزن المشفّر (نسخة المجلد المحلي .umb تُستورد أولاً من الأدوات المتقدمة). الراوتر: نسخة الراوتر أولاً ثم المحلية.
     */
    fun advise(item: CatalogItem, currentRos: String?, nowMillis: Long, routerCopyOnRam: Boolean = false): RestoreAdvice {
        val effect = when (item.kind) {
            BackupKind.UM_DATABASE -> RestoreEffect.REPLACE_UM_DATABASE
            BackupKind.ROUTER_BINARY -> RestoreEffect.REPLACE_ROUTER_CONFIG
            BackupKind.ROUTER_SCRIPT -> RestoreEffect.MERGE_ROUTER_SCRIPT
        }
        if (item.status != ItemStatus.OK) return RestoreAdvice(effect, null, false, false, emptyList(), RestoreBlock.NOT_READY)
        val usable = item.copies.filter { !it.corrupt }
        if (item.copies.isNotEmpty() && usable.isEmpty()) return RestoreAdvice(effect, null, false, false, emptyList(), RestoreBlock.CORRUPT)

        val source: CatalogCopy? = if (item.kind == BackupKind.UM_DATABASE) usable.firstOrNull { it.location == CopyLocation.DEVICE_VAULT }
        else usable.firstOrNull { it.location == CopyLocation.ROUTER } ?: usable.firstOrNull { it.location == CopyLocation.LOCAL_FOLDER }
        if (source == null) return RestoreAdvice(effect, null, false, false, emptyList(), RestoreBlock.NO_USABLE_COPY)

        val needsUpload = item.kind.isRouterFile && source.location == CopyLocation.LOCAL_FOLDER
        val reboot = effect == RestoreEffect.REPLACE_ROUTER_CONFIG
        val warnings = mutableListOf<RestoreWarning>()
        if (reboot) warnings += RestoreWarning.REBOOT
        if (effect == RestoreEffect.MERGE_ROUTER_SCRIPT) warnings += RestoreWarning.MAY_DUPLICATE
        if (needsUpload) warnings += RestoreWarning.UPLOAD_REQUIRED
        if (item.createdAtMillis > 0 && nowMillis - item.createdAtMillis > OLD_DAYS * DAY_MS) warnings += RestoreWarning.OLD_BACKUP
        if (item.rosVersion.isNotBlank() && !currentRos.isNullOrBlank() && majorMinor(item.rosVersion) != majorMinor(currentRos)) warnings += RestoreWarning.VERSION_DIFFERS
        if (item.kind == BackupKind.UM_DATABASE && !source.verified) warnings += RestoreWarning.UNVERIFIED
        if (routerCopyOnRam && source.location == CopyLocation.ROUTER && item.copies.size == 1) warnings += RestoreWarning.ON_RAM
        return RestoreAdvice(effect, source.location, needsUpload, reboot, warnings, null)
    }

    /** «6.49.10 (long-term)» → «6.49». */
    fun majorMinor(v: String): String = v.trim().substringBefore(' ').split('.').take(2).joinToString(".")
}
