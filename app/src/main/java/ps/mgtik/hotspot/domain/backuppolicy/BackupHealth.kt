package ps.mgtik.hotspot.domain.backuppolicy

import java.time.ZoneId

enum class AlertSeverity { INFO, WARNING, ERROR }

enum class AlertCode {
    /** لا سياسة مجدولة مفعّلة. */
    NO_POLICY,
    /** لم تُنشأ أي نسخة ناجحة للمجال بعد. */
    NO_BACKUP,
    /** آخر نسخة ناجحة أقدم بكثير من الفاصل المتوقع. */
    STALE_BACKUP,
    POLICY_FAILED,
    POLICY_PARTIAL,
    /** موعد مستحق لم يُنفَّذ منذ مدة (الراوتر غير متاح أو الجهاز مقيّد). */
    POLICY_OVERDUE,
    ROUTER_LOW_SPACE,
    /** كل نسخ إعدادات الراوتر على ذاكرة RAM (تضيع عند إعادة التشغيل). */
    ROUTER_RAM_ONLY,
    LOCAL_FOLDER_LOST,
    DEVICE_LOW_SPACE
}

/** [subject] = معرّف السياسة أو المجال؛ [arg] = رقم مساند (مدة بالميلي ثانية / بايتات). */
data class BackupAlert(val code: AlertCode, val severity: AlertSeverity, val subject: String = "", val arg: Long = 0L, val detail: String = "")

data class HealthInput(
    val now: Long,
    val zone: ZoneId,
    val policies: List<BackupPolicy>,
    /** آخر نسخة ناجحة لكل مجال (ميلي ثانية)، أو غائب = لا نسخة. */
    val lastSuccess: Map<BackupDomain, Long>,
    val routerFreeBytes: Long?,
    val largestRouterBackupBytes: Long,
    /** كل نسخ إعدادات الراوتر الموجودة على وحدة RAM (جذر راوتر فيه flash). false إن لم توجد نسخ أو كانت على وحدة دائمة. */
    val routerConfigOnlyOnRam: Boolean,
    val deviceFreeBytes: Long?,
    /** treeUri → هل ما زال المجلد قابلاً للوصول والكتابة. */
    val localFolderOk: Map<String, Boolean>
)

object BackupHealth {
    const val OVERDUE_MS = 2L * 3_600_000
    const val STALE_FACTOR = 2.5
    const val STALE_GRACE_MS = 6L * 3_600_000
    const val ROUTER_MIN_FREE = 8L * 1024 * 1024
    const val DEVICE_MIN_FREE = 100L * 1024 * 1024

    fun evaluate(i: HealthInput): List<BackupAlert> {
        val out = mutableListOf<BackupAlert>()
        val active = i.policies.filter { it.enabled }
        val scheduled = active.filter { it.isScheduled }
        if (scheduled.isEmpty()) out += BackupAlert(AlertCode.NO_POLICY, AlertSeverity.INFO)

        // 1) كل مجال محميّ بنسخة؟ وهل هي حديثة بالنسبة لجدولته؟
        for (d in BackupDomain.entries) {
            val last = i.lastSuccess[d]
            if (last == null) { out += BackupAlert(AlertCode.NO_BACKUP, AlertSeverity.WARNING, d.name); continue }
            val interval = scheduled.filter { p -> p.kinds.any { it.domain == d } }.mapNotNull { PolicyMath.expectedIntervalMs(it) }.minOrNull()
            if (interval != null) {
                val limit = (interval * STALE_FACTOR).toLong() + STALE_GRACE_MS
                if (i.now - last > limit) out += BackupAlert(AlertCode.STALE_BACKUP, AlertSeverity.WARNING, d.name, i.now - last)
            }
        }

        // 2) حالة كل سياسة
        for (p in active) {
            when (p.lastStatus) {
                PolicyRunStatus.FAILED -> out += BackupAlert(AlertCode.POLICY_FAILED, AlertSeverity.ERROR, p.id, detail = p.lastMessage)
                PolicyRunStatus.PARTIAL -> out += BackupAlert(AlertCode.POLICY_PARTIAL, AlertSeverity.WARNING, p.id, detail = p.lastMessage)
                else -> Unit
            }
            val pending = PolicyMath.pendingSlot(p, i.now, i.zone)
            if (pending != null && i.now - pending > OVERDUE_MS) out += BackupAlert(AlertCode.POLICY_OVERDUE, AlertSeverity.WARNING, p.id, i.now - pending)
            val local = p.destinations.local
            if (local.enabled && local.treeUri.isNotBlank() && i.localFolderOk[local.treeUri] == false) out += BackupAlert(AlertCode.LOCAL_FOLDER_LOST, AlertSeverity.ERROR, p.id)
        }

        // 3) المساحة
        i.routerFreeBytes?.let { free ->
            val need = maxOf(ROUTER_MIN_FREE, i.largestRouterBackupBytes * 2)
            if (free < need) out += BackupAlert(AlertCode.ROUTER_LOW_SPACE, if (free < ROUTER_MIN_FREE) AlertSeverity.ERROR else AlertSeverity.WARNING, arg = free)
        }
        i.deviceFreeBytes?.let { if (it < DEVICE_MIN_FREE) out += BackupAlert(AlertCode.DEVICE_LOW_SPACE, AlertSeverity.WARNING, arg = it) }
        if (i.routerConfigOnlyOnRam) out += BackupAlert(AlertCode.ROUTER_RAM_ONLY, AlertSeverity.WARNING)

        return out.distinct().sortedWith(compareByDescending<BackupAlert> { it.severity.ordinal }.thenBy { it.code.ordinal })
    }
}
