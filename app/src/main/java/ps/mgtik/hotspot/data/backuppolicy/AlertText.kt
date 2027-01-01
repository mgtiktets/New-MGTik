package ps.mgtik.hotspot.data.backuppolicy

import androidx.annotation.StringRes
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.backuppolicy.AlertCode

/** نصوص التنبيهات (الشاشة والإشعارات) من مصدر واحد. */
object AlertText {
    @StringRes fun title(c: AlertCode): Int = when (c) {
        AlertCode.NO_POLICY -> R.string.bkal_no_policy_t
        AlertCode.NO_BACKUP -> R.string.bkal_no_backup_t
        AlertCode.STALE_BACKUP -> R.string.bkal_stale_t
        AlertCode.POLICY_FAILED -> R.string.bkal_failed_t
        AlertCode.POLICY_PARTIAL -> R.string.bkal_partial_t
        AlertCode.POLICY_OVERDUE -> R.string.bkal_overdue_t
        AlertCode.ROUTER_LOW_SPACE -> R.string.bkal_router_space_t
        AlertCode.ROUTER_RAM_ONLY -> R.string.bkal_ram_t
        AlertCode.LOCAL_FOLDER_LOST -> R.string.bkal_folder_t
        AlertCode.DEVICE_LOW_SPACE -> R.string.bkal_device_space_t
    }

    @StringRes fun body(c: AlertCode): Int = when (c) {
        AlertCode.NO_POLICY -> R.string.bkal_no_policy_b
        AlertCode.NO_BACKUP -> R.string.bkal_no_backup_b
        AlertCode.STALE_BACKUP -> R.string.bkal_stale_b
        AlertCode.POLICY_FAILED -> R.string.bkal_failed_b
        AlertCode.POLICY_PARTIAL -> R.string.bkal_partial_b
        AlertCode.POLICY_OVERDUE -> R.string.bkal_overdue_b
        AlertCode.ROUTER_LOW_SPACE -> R.string.bkal_router_space_b
        AlertCode.ROUTER_RAM_ONLY -> R.string.bkal_ram_b
        AlertCode.LOCAL_FOLDER_LOST -> R.string.bkal_folder_b
        AlertCode.DEVICE_LOW_SPACE -> R.string.bkal_device_space_b
    }
}

/** أسماء القوالب الجاهزة وأوصافها (القوالب المحفوظة لها اسم صريح). */
object TemplateText {
    @StringRes fun name(id: String): Int? = when (id) {
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.DAILY -> R.string.bkt_daily_n
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.WEEKLY -> R.string.bkt_weekly_n
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.MONTHLY -> R.string.bkt_monthly_n
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.PRE_CHANGE -> R.string.bkt_pre_n
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.UM_FREQUENT -> R.string.bkt_um_n
        else -> null
    }

    @StringRes fun desc(id: String): Int? = when (id) {
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.DAILY -> R.string.bkt_daily_d
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.WEEKLY -> R.string.bkt_weekly_d
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.MONTHLY -> R.string.bkt_monthly_d
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.PRE_CHANGE -> R.string.bkt_pre_d
        ps.mgtik.hotspot.domain.backuppolicy.BackupTemplates.UM_FREQUENT -> R.string.bkt_um_d
        else -> null
    }
}
