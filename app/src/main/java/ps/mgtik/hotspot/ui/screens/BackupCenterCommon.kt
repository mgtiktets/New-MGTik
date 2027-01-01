package ps.mgtik.hotspot.ui.screens

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.CenterNotice
import ps.mgtik.hotspot.ui.viewmodel.CenterNoticeKind
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

private val dateTimeFmt: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

internal fun bkcFormatDate(ms: Long): String = dateTimeFmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
internal fun bkcTime(h: Int, m: Int): String = "%02d:%02d".format(h, m)

@Composable internal fun bkcSize(bytes: Long?): String = bytes?.let { Formatter.formatShortFileSize(LocalContext.current, it) } ?: "--"

/** عمر نسخة مقروء: «منذ 3 ساعات». */
@Composable
internal fun bkcAge(now: Long, then: Long): String {
    val min = ((now - then).coerceAtLeast(0)) / 60_000
    return when {
        min < 1 -> stringResource(R.string.bkc_age_now)
        min < 60 -> stringResource(R.string.bkc_age_min, min.toInt())
        min < 24 * 60 -> stringResource(R.string.bkc_age_hours, (min / 60).toInt())
        else -> stringResource(R.string.bkc_age_days, (min / (24 * 60)).toInt())
    }
}

@StringRes internal fun bkcKindRes(k: BackupKind): Int = when (k) {
    BackupKind.UM_DATABASE -> R.string.bkc_kind_um
    BackupKind.ROUTER_BINARY -> R.string.bkc_kind_cfg
    BackupKind.ROUTER_SCRIPT -> R.string.bkc_kind_rsc
}

@StringRes internal fun bkcKindDescRes(k: BackupKind): Int = when (k) {
    BackupKind.UM_DATABASE -> R.string.bkc_kind_um_d
    BackupKind.ROUTER_BINARY -> R.string.bkc_kind_cfg_d
    BackupKind.ROUTER_SCRIPT -> R.string.bkc_kind_rsc_d
}

@StringRes internal fun bkcLocRes(l: CopyLocation): Int = when (l) {
    CopyLocation.ROUTER -> R.string.bkc_loc_router
    CopyLocation.LOCAL_FOLDER -> R.string.bkc_loc_phone
    CopyLocation.DEVICE_VAULT -> R.string.bkc_loc_vault
}

@StringRes internal fun bkcOriginRes(o: ItemOrigin): Int = when (o) {
    ItemOrigin.POLICY -> R.string.bkc_origin_policy
    ItemOrigin.MANUAL -> R.string.bkc_origin_manual
    ItemOrigin.SAFETY -> R.string.bkc_origin_safety
    ItemOrigin.UPLOADED -> R.string.bkc_origin_uploaded
    ItemOrigin.UNKNOWN -> R.string.bkc_origin_unknown
}

@StringRes internal fun bkcRunStatusRes(s: PolicyRunStatus): Int = when (s) {
    PolicyRunStatus.SUCCESS -> R.string.bkc_run_success
    PolicyRunStatus.PARTIAL -> R.string.bkc_run_partial
    PolicyRunStatus.FAILED -> R.string.bkc_run_failed
    PolicyRunStatus.SKIPPED_OFFLINE -> R.string.bkc_run_offline
    PolicyRunStatus.SKIPPED_BUSY -> R.string.bkc_run_busy
    PolicyRunStatus.MISSED -> R.string.bkc_run_missed
}

internal fun bkcRunTone(s: PolicyRunStatus): StatusTone = when (s) {
    PolicyRunStatus.SUCCESS -> StatusTone.SUCCESS
    PolicyRunStatus.PARTIAL, PolicyRunStatus.MISSED -> StatusTone.WARNING
    PolicyRunStatus.FAILED -> StatusTone.ERROR
    PolicyRunStatus.SKIPPED_OFFLINE, PolicyRunStatus.SKIPPED_BUSY -> StatusTone.NEUTRAL
}

@StringRes internal fun bkcIssueRes(i: PolicyIssue): Int = when (i) {
    PolicyIssue.NAME_EMPTY -> R.string.bkc_i_name
    PolicyIssue.NO_KIND -> R.string.bkc_i_kind
    PolicyIssue.NO_DESTINATION -> R.string.bkc_i_dest
    PolicyIssue.LOCAL_FOLDER_MISSING -> R.string.bkc_i_folder
    PolicyIssue.SUBFOLDER_INVALID -> R.string.bkc_i_subfolder
    PolicyIssue.TIME_INVALID -> R.string.bkc_i_time
    PolicyIssue.START_DATE_INVALID -> R.string.bkc_i_date
    PolicyIssue.WEEKDAYS_EMPTY -> R.string.bkc_i_weekdays
    PolicyIssue.DAY_OF_MONTH_INVALID -> R.string.bkc_i_dom
    PolicyIssue.INTERVAL_INVALID -> R.string.bkc_i_interval
    PolicyIssue.ONCE_IN_PAST -> R.string.bkc_i_past
    PolicyIssue.RETENTION_INVALID -> R.string.bkc_i_retention
}

@StringRes internal fun bkcWarningRes(w: RestoreWarning): Int = when (w) {
    RestoreWarning.OLD_BACKUP -> R.string.bkc_w_old
    RestoreWarning.UPLOAD_REQUIRED -> R.string.bkc_w_upload
    RestoreWarning.VERSION_DIFFERS -> R.string.bkc_w_version
    RestoreWarning.UNVERIFIED -> R.string.bkc_w_unverified
    RestoreWarning.MAY_DUPLICATE -> R.string.bkc_w_duplicate
    RestoreWarning.REBOOT -> R.string.bkc_w_reboot
    RestoreWarning.ON_RAM -> R.string.bkc_w_ram
}

@StringRes internal fun bkcEffectRes(e: RestoreEffect): Int = when (e) {
    RestoreEffect.REPLACE_UM_DATABASE -> R.string.bkc_effect_um
    RestoreEffect.REPLACE_ROUTER_CONFIG -> R.string.bkc_effect_cfg
    RestoreEffect.MERGE_ROUTER_SCRIPT -> R.string.bkc_effect_rsc
}

@StringRes internal fun bkcBlockRes(b: RestoreBlock): Int = when (b) {
    RestoreBlock.CORRUPT -> R.string.bkc_block_corrupt
    RestoreBlock.NO_USABLE_COPY -> R.string.bkc_block_nocopy
    RestoreBlock.NOT_READY -> R.string.bkc_block_notready
}

@Composable
internal fun bkcInterval(minutes: Long): String =
    if (minutes % 60 == 0L) stringResource(R.string.bkc_every_hours, (minutes / 60).toInt()) else stringResource(R.string.bkc_every_minutes, minutes.toInt())

@Composable
internal fun bkcWeekdays(days: Set<Int>): String =
    days.sorted().filter { it in 1..7 }.joinToString("، ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }

/** وصف التوقيت بجملة واحدة. */
@Composable
internal fun bkcScheduleText(s: PolicySchedule): String = when (s.frequency) {
    PolicyFrequency.MANUAL -> stringResource(R.string.bkc_sch_manual)
    PolicyFrequency.DAILY -> stringResource(R.string.bkc_sch_daily, bkcTime(s.hour, s.minute))
    PolicyFrequency.WEEKLY -> stringResource(R.string.bkc_sch_weekly, bkcWeekdays(s.weekdays), bkcTime(s.hour, s.minute))
    PolicyFrequency.MONTHLY -> stringResource(R.string.bkc_sch_monthly, s.dayOfMonth, bkcTime(s.hour, s.minute))
    PolicyFrequency.INTERVAL -> bkcInterval(s.intervalMinutes)
    PolicyFrequency.ONCE -> stringResource(R.string.bkc_sch_once, s.startDate, bkcTime(s.hour, s.minute))
}

/** ملخص «أين تُحفظ» للسياسة: كل وجهة مع نوع النسخ الذي يصلها. */
@Composable
internal fun bkcDestinationText(p: BackupPolicy): String {
    val parts = mutableListOf<String>()
    if (BackupKind.UM_DATABASE in p.kinds) parts += stringResource(R.string.bkc_dest_vault)
    if (p.kinds.any { it.isRouterFile } && p.destinations.router.enabled)
        parts += stringResource(R.string.bkc_dest_router, p.destinations.router.directory.ifBlank { stringResource(R.string.rb_storage_internal) })
    if (p.destinations.local.enabled) parts += stringResource(R.string.bkc_dest_phone, p.destinations.local.label.ifBlank { "…" })
    return parts.joinToString(" · ")
}

@Composable
internal fun bkcNoticeText(n: CenterNotice): String = when (n.kind) {
    CenterNoticeKind.RUN_OK -> stringResource(R.string.bkc_n_run_ok, n.arg.orEmpty())
    CenterNoticeKind.RUN_PARTIAL -> stringResource(R.string.bkc_n_run_partial) + n.arg?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
    CenterNoticeKind.RUN_FAILED -> stringResource(R.string.bkc_n_run_failed) + n.arg?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
    CenterNoticeKind.RUN_OFFLINE -> stringResource(R.string.bkc_n_run_offline)
    CenterNoticeKind.RUN_BUSY -> stringResource(R.string.bkc_n_run_busy)
    CenterNoticeKind.POLICY_SAVED -> stringResource(R.string.bkc_n_saved, n.arg.orEmpty())
    CenterNoticeKind.POLICY_DELETED -> stringResource(R.string.bkc_n_policy_deleted)
    CenterNoticeKind.TEMPLATE_SAVED -> stringResource(R.string.bkc_n_template_saved)
    CenterNoticeKind.FOLDER_SET -> stringResource(R.string.bkc_n_folder, n.arg.orEmpty())
    CenterNoticeKind.COPIED -> stringResource(R.string.bkc_n_copied, n.arg.orEmpty())
    CenterNoticeKind.DELETED -> stringResource(R.string.rb_n_deleted, n.arg.orEmpty())
    CenterNoticeKind.DELETE_PARTIAL -> stringResource(R.string.rb_n_delete_partial, n.arg.orEmpty())
    CenterNoticeKind.RESTORED -> stringResource(R.string.rb_n_restored, n.arg.orEmpty())
    CenterNoticeKind.RESTORE_SUBMITTED -> stringResource(R.string.rb_n_restore_submitted, n.arg.orEmpty())
    CenterNoticeKind.EXPORTED -> stringResource(R.string.bkc_n_exported)
    CenterNoticeKind.ERROR -> stringResource(rbErrorRes(n.code ?: DbErr.ROUTER)) + n.arg?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
}

@Composable
internal fun BkcMetric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = Dimens.SpaceMD))
    }
}

@Composable
internal fun BkcSectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun BkcColumn(content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) { content() }
}
