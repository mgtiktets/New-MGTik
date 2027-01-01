package ps.mgtik.hotspot.ui.screens

import androidx.annotation.StringRes
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.cleanup.CleanupField
import ps.mgtik.hotspot.domain.cleanup.CleanupOp
import ps.mgtik.hotspot.domain.cleanup.DataUnit
import ps.mgtik.hotspot.domain.cleanup.FilterIssue
import ps.mgtik.hotspot.domain.cleanup.OutcomeKind
import ps.mgtik.hotspot.domain.cleanup.PresetId
import ps.mgtik.hotspot.domain.cleanup.ProtectReason
import ps.mgtik.hotspot.domain.cleanup.SpanUnit

// مولَّد من قوائم الموارد: يطابق strings_um_cleanup.xml (عربي وإنجليزي). لا نصوص ثابتة في الشاشة.
@StringRes
fun cleanupFieldRes(v: CleanupField): Int = when (v) {
    CleanupField.USER_USERNAME -> R.string.umc_f_user_username
    CleanupField.USER_PROFILE -> R.string.umc_f_user_profile
    CleanupField.USER_COMMENT -> R.string.umc_f_user_comment
    CleanupField.USER_STATE -> R.string.umc_f_user_state
    CleanupField.USER_TOTAL_BYTES -> R.string.umc_f_user_total_bytes
    CleanupField.USER_TOTAL_UPTIME -> R.string.umc_f_user_total_uptime
    CleanupField.USER_SESSION_COUNT -> R.string.umc_f_user_session_count
    CleanupField.USER_LAST_SEEN -> R.string.umc_f_user_last_seen
    CleanupField.USER_LAST_SEEN_AGE -> R.string.umc_f_user_last_seen_age
    CleanupField.SESSION_USERNAME -> R.string.umc_f_session_username
    CleanupField.SESSION_STATE -> R.string.umc_f_session_state
    CleanupField.SESSION_STARTED -> R.string.umc_f_session_started
    CleanupField.SESSION_ENDED -> R.string.umc_f_session_ended
    CleanupField.SESSION_AGE -> R.string.umc_f_session_age
    CleanupField.SESSION_ENDED_AGE -> R.string.umc_f_session_ended_age
    CleanupField.SESSION_UPTIME -> R.string.umc_f_session_uptime
    CleanupField.SESSION_BYTES -> R.string.umc_f_session_bytes
    CleanupField.SESSION_TERMINATE_CAUSE -> R.string.umc_f_session_terminate_cause
    CleanupField.SESSION_DUPLICATE -> R.string.umc_f_session_duplicate
    CleanupField.HS_USER_NAME -> R.string.cl_f_hs_name
    CleanupField.HS_USER_PROFILE -> R.string.cl_f_hs_profile
    CleanupField.HS_USER_COMMENT -> R.string.cl_f_hs_comment
    CleanupField.HS_USER_STATE -> R.string.cl_f_hs_state
    CleanupField.HS_USER_DISABLED -> R.string.cl_f_hs_disabled
    CleanupField.HS_USER_TOTAL_BYTES -> R.string.cl_f_hs_bytes
    CleanupField.HS_USER_UPTIME -> R.string.cl_f_hs_uptime
    CleanupField.LOG_MESSAGE -> R.string.cl_f_log_message
    CleanupField.LOG_TOPICS -> R.string.cl_f_log_topics
    CleanupField.LOG_LEVEL -> R.string.cl_f_log_level
    CleanupField.LOG_TIME -> R.string.cl_f_log_time
    CleanupField.LOG_AGE -> R.string.cl_f_log_age
}

@StringRes
fun cleanupOpRes(v: CleanupOp): Int = when (v) {
    CleanupOp.EQ -> R.string.umc_op_eq
    CleanupOp.NEQ -> R.string.umc_op_neq
    CleanupOp.GT -> R.string.umc_op_gt
    CleanupOp.GTE -> R.string.umc_op_gte
    CleanupOp.LT -> R.string.umc_op_lt
    CleanupOp.LTE -> R.string.umc_op_lte
    CleanupOp.CONTAINS -> R.string.umc_op_contains
    CleanupOp.NOT_CONTAINS -> R.string.umc_op_not_contains
    CleanupOp.BEFORE -> R.string.umc_op_before
    CleanupOp.AFTER -> R.string.umc_op_after
    CleanupOp.STARTS_WITH -> R.string.umc_op_starts_with
    CleanupOp.IN -> R.string.umc_op_in
    CleanupOp.IS_EMPTY -> R.string.umc_op_is_empty
    CleanupOp.NOT_EMPTY -> R.string.umc_op_not_empty
}

@StringRes
fun cleanupOutcomeRes(v: OutcomeKind): Int = when (v) {
    OutcomeKind.DELETED -> R.string.umc_o_deleted
    OutcomeKind.ALREADY_GONE -> R.string.umc_o_already_gone
    OutcomeKind.SKIPPED_CHANGED -> R.string.umc_o_skipped_changed
    OutcomeKind.SKIPPED_LIVE -> R.string.umc_o_skipped_live
    OutcomeKind.SKIPPED_PROTECTED -> R.string.umc_o_skipped_protected
    OutcomeKind.FAILED -> R.string.umc_o_failed
    OutcomeKind.UNVERIFIED -> R.string.umc_o_unverified
    OutcomeKind.NOT_ATTEMPTED -> R.string.umc_o_not_attempted
}

@StringRes
fun cleanupProtectRes(v: ProtectReason): Int = when (v) {
    ProtectReason.LIVE_SESSION -> R.string.umc_p_live_session
    ProtectReason.PROTECTED_USERNAME -> R.string.umc_p_protected_username
    ProtectReason.PROTECTED_PROFILE -> R.string.umc_p_protected_profile
    ProtectReason.VALID_SUBSCRIPTION -> R.string.umc_p_valid_subscription
    ProtectReason.NEEDS_REVIEW -> R.string.umc_p_needs_review
    ProtectReason.CURRENT_PERIOD -> R.string.umc_p_current_period
    ProtectReason.EXCLUDED -> R.string.umc_p_excluded
}

@StringRes
fun cleanupIssueRes(v: FilterIssue.Code): Int = when (v) {
    FilterIssue.Code.EMPTY_FILTER -> R.string.umc_i_empty_filter
    FilterIssue.Code.EMPTY_GROUP -> R.string.umc_i_empty_group
    FilterIssue.Code.FIELD_NOT_FOR_TARGET -> R.string.umc_i_field_not_for_target
    FilterIssue.Code.OP_NOT_ALLOWED -> R.string.umc_i_op_not_allowed
    FilterIssue.Code.INVALID_VALUE -> R.string.umc_i_invalid_value
}

@StringRes
fun cleanupDataUnitRes(v: DataUnit): Int = when (v) {
    DataUnit.MIB -> R.string.umc_u_mib
    DataUnit.GIB -> R.string.umc_u_gib
    DataUnit.TIB -> R.string.umc_u_tib
}

@StringRes
fun cleanupSpanUnitRes(v: SpanUnit): Int = when (v) {
    SpanUnit.MINUTE -> R.string.umc_u_minute
    SpanUnit.HOUR -> R.string.umc_u_hour
    SpanUnit.DAY -> R.string.umc_u_day
    SpanUnit.WEEK -> R.string.umc_u_week
}

@StringRes
fun cleanupStateRes(v: String): Int? = when (v) {
    "UNUSED" -> R.string.umc_s_unused
    "ACTIVE" -> R.string.umc_s_active
    "EXPIRED" -> R.string.umc_s_expired
    "DISABLED" -> R.string.umc_s_disabled
    "LIVE" -> R.string.umc_s_live
    "ENDED" -> R.string.umc_s_ended
    "USED" -> R.string.cl_s_used
    "YES" -> R.string.cl_s_yes
    "NO" -> R.string.cl_s_no
    "DEBUG" -> R.string.cl_lv_debug
    "INFO" -> R.string.cl_lv_info
    "WARNING" -> R.string.cl_lv_warning
    "ERROR" -> R.string.cl_lv_error
    "CRITICAL" -> R.string.cl_lv_critical
    else -> null
}

@StringRes
fun cleanupPresetNameRes(v: PresetId): Int = when (v) {
    PresetId.USERS_EXPIRED_30D -> R.string.clw_p_users_expired_30d_name
    PresetId.USERS_EXPIRED -> R.string.clw_p_users_expired_name
    PresetId.USERS_INACTIVE_90D -> R.string.clw_p_users_inactive_90d_name
    PresetId.USERS_UNUSED -> R.string.clw_p_users_unused_name
    PresetId.USERS_DISABLED -> R.string.clw_p_users_disabled_name
    PresetId.SESSIONS_OLD_90D -> R.string.clw_p_sessions_old_90d_name
    PresetId.SESSIONS_OLD_30D -> R.string.clw_p_sessions_old_30d_name
    PresetId.SESSIONS_NO_TRAFFIC -> R.string.clw_p_sessions_no_traffic_name
    PresetId.SESSIONS_SHORT -> R.string.clw_p_sessions_short_name
    PresetId.SESSIONS_DUPLICATE -> R.string.clw_p_sessions_duplicate_name
    PresetId.HS_EXPIRED -> R.string.clw_p_hs_expired_name
    PresetId.HS_UNUSED -> R.string.clw_p_hs_unused_name
    PresetId.HS_DISABLED -> R.string.clw_p_hs_disabled_name
    PresetId.LOGS_FULL -> R.string.clw_p_logs_full_name
}

@StringRes
fun cleanupPresetDescRes(v: PresetId): Int = when (v) {
    PresetId.USERS_EXPIRED_30D -> R.string.clw_p_users_expired_30d_desc
    PresetId.USERS_EXPIRED -> R.string.clw_p_users_expired_desc
    PresetId.USERS_INACTIVE_90D -> R.string.clw_p_users_inactive_90d_desc
    PresetId.USERS_UNUSED -> R.string.clw_p_users_unused_desc
    PresetId.USERS_DISABLED -> R.string.clw_p_users_disabled_desc
    PresetId.SESSIONS_OLD_90D -> R.string.clw_p_sessions_old_90d_desc
    PresetId.SESSIONS_OLD_30D -> R.string.clw_p_sessions_old_30d_desc
    PresetId.SESSIONS_NO_TRAFFIC -> R.string.clw_p_sessions_no_traffic_desc
    PresetId.SESSIONS_SHORT -> R.string.clw_p_sessions_short_desc
    PresetId.SESSIONS_DUPLICATE -> R.string.clw_p_sessions_duplicate_desc
    PresetId.HS_EXPIRED -> R.string.clw_p_hs_expired_desc
    PresetId.HS_UNUSED -> R.string.clw_p_hs_unused_desc
    PresetId.HS_DISABLED -> R.string.clw_p_hs_disabled_desc
    PresetId.LOGS_FULL -> R.string.clw_p_logs_full_desc
}
