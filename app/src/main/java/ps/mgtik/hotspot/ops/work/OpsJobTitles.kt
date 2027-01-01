package ps.mgtik.hotspot.ops.work

import androidx.annotation.StringRes
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.core.OpsJob

/** عنوان المهمة المعروض (للوحة المهام والتنبيهات). */
@StringRes
fun jobTitleRes(j: OpsJob): Int = when (j) {
    OpsJob.DB_BACKUP -> R.string.ops_job_db_backup
    OpsJob.BACKUP_POLICY -> R.string.ops_job_backup_policy
    OpsJob.LOCAL_DB_BACKUP -> R.string.ops_job_local_db_backup
    OpsJob.CLEANUP -> R.string.ops_job_cleanup
    OpsJob.FILE_STORAGE -> R.string.fm_job_title
    OpsJob.OFFLINE_SYNC -> R.string.ops_job_offline_sync
    OpsJob.USAGE_COLLECT -> R.string.ops_job_usage_collect
    OpsJob.GENERATION -> R.string.ops_job_generation
    OpsJob.TERMINAL_SCHEDULE -> R.string.ops_job_terminal_schedule
}
