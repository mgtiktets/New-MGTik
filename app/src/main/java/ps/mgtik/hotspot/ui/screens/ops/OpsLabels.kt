package ps.mgtik.hotspot.ui.screens.ops

import androidx.annotation.StringRes
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsStatus

/** تسميات معروضة لقيم OPS؛ لا يُعرض اسم الثابت الإنجليزي للمستخدم (التقارير المنسوخة تبقى بالأسماء الأصلية). */
@StringRes
internal fun opsStatusRes(s: OpsStatus): Int = when (s) {
    OpsStatus.NONE -> R.string.ops_st_none
    OpsStatus.SUCCESS -> R.string.ops_st_success
    OpsStatus.FAILED -> R.string.ops_st_failed
    OpsStatus.TIMEOUT -> R.string.ops_st_timeout
    OpsStatus.CANCELLED -> R.string.ops_st_cancelled
}

@StringRes
internal fun opsSeverityRes(s: OpsSeverity): Int = when (s) {
    OpsSeverity.DEBUG -> R.string.ops_sv_debug
    OpsSeverity.INFO -> R.string.ops_sv_info
    OpsSeverity.WARN -> R.string.ops_sv_warn
    OpsSeverity.ERROR -> R.string.ops_sv_error
    OpsSeverity.CRITICAL -> R.string.ops_sv_critical
}

/** آخر حالة لأمر مجدول (اسم [ps.mgtik.hotspot.ops.terminal.ScheduleStatus] كما يُحفظ). */
@StringRes
internal fun scheduleStatusRes(status: String): Int = when (status) {
    "SUCCESS" -> R.string.ops_st_success
    "CHECK_FAILED" -> R.string.ops_st_check_failed
    "UNREACHABLE" -> R.string.ops_st_unreachable
    "INVALID" -> R.string.ops_st_invalid
    else -> R.string.ops_st_failed
}

/** حالة نتيجة الطرفية المحفوظة كاسم ثابت (TerminalStatus أو EntryPhase أو حالة جدولة)؛ null = يُعرض كما هو. */
@StringRes
internal fun terminalStatusRes(status: String): Int? = when (status) {
    "SUCCESS" -> R.string.ops_term_status_success
    "COMMAND_REJECTED" -> R.string.ops_term_status_rejected
    "CONNECTION_FAILED" -> R.string.ops_term_status_connection
    "TIMEOUT" -> R.string.ops_term_status_timeout
    "OPERATION_TIMEOUT" -> R.string.ops_term_status_op_timeout
    "NOT_SENT" -> R.string.ops_term_status_not_sent
    "UNSUPPORTED" -> R.string.ops_term_status_unsupported
    "PARTIAL" -> R.string.ops_term_status_partial
    "ERROR" -> R.string.ops_term_status_error
    "RUNNING" -> R.string.ops_term_status_running
    "PARSE_ERROR" -> R.string.ops_term_status_parse_error
    "CANCELLED" -> R.string.ops_term_status_cancelled
    "SKIPPED" -> R.string.ops_term_status_skipped
    "CHECK_FAILED" -> R.string.ops_term_status_check_failed
    "UNREACHABLE" -> R.string.ops_st_unreachable
    "INVALID" -> R.string.ops_st_invalid
    else -> null
}
