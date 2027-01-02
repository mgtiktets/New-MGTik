package ps.mgtik.hotspot.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.hotspot.HotspotSession
import ps.mgtik.hotspot.data.hotspot.HotspotUser
import ps.mgtik.hotspot.data.hotspot.HotspotUserStats
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules
import ps.mgtik.hotspot.domain.usecase.UserStatus
import ps.mgtik.hotspot.ui.viewmodel.HotspotBulkReport

/**
 * الإجراءات الجماعية على مستخدمي Hotspot: تخطيط (مؤهَّلون/مستبعدون/معاينة) قبل التنفيذ، ثم تقرير نتيجة كل مستخدم مع إعادة محاولة الفاشل.
 * حقائق Hotspot: لا تاريخ صلاحية على المستخدم، فـ«التمديد» = زيادة حد وقت الاستخدام (limit-uptime) للمستخدمين الذين لديهم حد فقط.
 */
internal enum class UserOp { ENABLE, DISABLE, REMOVE, PROFILE, LIMITS, EXTEND, COMMENT, DISCONNECT }

/** مدخلات العمليات التي تحتاج قيماً؛ null = لا تغيير لذلك الحقل. */
internal data class OpParams(
    val profile: String? = null,
    val uptime: String? = null,          // نص مدة RouterOS كما كُتب؛ 0 = بلا حد
    val bytesTotal: Long? = null,        // 0 = بلا حد
    val extraSeconds: Long? = null,
    val comment: String? = null,
    val append: Boolean = false
)

internal class OpPlan(
    val op: UserOp,
    val title: String,
    val targeted: Int,
    val eligible: List<HotspotUser>,
    val excluded: List<Pair<HotspotUser, String>>,
    val preview: List<String>,
    val note: String?,
    val destructive: Boolean,
    /** خصائص كل مستخدم مؤهَّل (للعمليات التي تعدّل خصائص)؛ فارغة لغيرها. */
    val attrsById: Map<String, Map<String, String>> = emptyMap(),
    /** جلسات الأهداف (لقطع الاتصال). */
    val sessions: List<HotspotSession> = emptyList()
)

/** يبني خطة عملية: لا يلمس الراوتر. [sessions] = null ⇒ لم تُقرأ الجلسات (قطع الاتصال غير ممكن). */
internal fun buildOpPlan(ctx: Context, op: UserOp, chosen: List<HotspotUser>, sessions: List<HotspotSession>?, p: OpParams): OpPlan {
    val excluded = ArrayList<Pair<HotspotUser, String>>()
    val eligible = ArrayList<HotspotUser>()
    val preview = ArrayList<String>()
    val attrs = HashMap<String, Map<String, String>>()
    var planSessions: List<HotspotSession> = emptyList()
    var note: String? = null
    val title: String
    when (op) {
        UserOp.ENABLE -> {
            title = ctx.getString(R.string.hui_op_enable)
            chosen.forEach { if (it.disabled) { eligible += it; preview += "${it.name}: ${ctx.getString(R.string.hui_pv_disabled_to_enabled)}" } else excluded += it to ctx.getString(R.string.hui_ex_already_enabled) }
        }
        UserOp.DISABLE -> {
            title = ctx.getString(R.string.hui_op_disable)
            chosen.forEach { if (!it.disabled) { eligible += it; preview += "${it.name}: ${ctx.getString(R.string.hui_pv_enabled_to_disabled)}" } else excluded += it to ctx.getString(R.string.hui_ex_already_disabled) }
            note = ctx.getString(R.string.hui_note_disable_keeps_sessions)
        }
        UserOp.REMOVE -> {
            title = ctx.getString(R.string.hui_op_remove)
            chosen.forEach { eligible += it; preview += it.name }
            note = ctx.getString(R.string.hbulk_remove_body)
        }
        UserOp.PROFILE -> {
            title = ctx.getString(R.string.hui_op_profile)
            val target = p.profile.orEmpty()
            chosen.forEach { if (it.profile != target) { eligible += it; preview += "${it.name}: ${it.profile.ifBlank { "-" }} → $target" } else excluded += it to ctx.getString(R.string.hui_ex_same_profile) }
            note = ctx.getString(R.string.hbulk_confirm_profile_body)
        }
        UserOp.LIMITS -> {
            title = ctx.getString(R.string.hui_op_limits)
            chosen.forEach { u ->
                val a = LinkedHashMap<String, String>()
                val lines = ArrayList<String>()
                if (p.uptime != null) {
                    val newS = LiveSessionRules.parseUptimeSeconds(p.uptime) ?: 0L
                    val oldS = LiveSessionRules.parseUptimeSeconds(u.limitUptime) ?: 0L
                    if (newS != oldS) { a["limit-uptime"] = if (newS == 0L) "0s" else p.uptime; lines += ctx.getString(R.string.hui_pv_uptime_fmt, u.limitUptime.ifBlank { "∞" }, if (newS == 0L) "∞" else p.uptime) }
                }
                if (p.bytesTotal != null && p.bytesTotal != u.limitBytesTotal) {
                    a["limit-bytes-total"] = p.bytesTotal.toString()
                    lines += ctx.getString(R.string.hui_pv_bytes_fmt, if (u.limitBytesTotal > 0) ps.mgtik.hotspot.ui.util.formatLimitBytes(ctx, u.limitBytesTotal) else "∞", if (p.bytesTotal > 0) ps.mgtik.hotspot.ui.util.formatLimitBytes(ctx, p.bytesTotal) else "∞")
                }
                if (a.isEmpty()) excluded += u to ctx.getString(R.string.hui_ex_same_value)
                else { eligible += u; attrs[u.id] = a; preview += "${u.name}: ${lines.joinToString(" • ")}" }
            }
        }
        UserOp.EXTEND -> {
            title = ctx.getString(R.string.hui_op_extend)
            val extra = p.extraSeconds ?: 0L
            chosen.forEach { u ->
                val old = LiveSessionRules.parseUptimeSeconds(u.limitUptime)?.takeIf { it > 0 }
                if (old == null) excluded += u to ctx.getString(R.string.hui_ex_no_uptime_limit)
                else if (HotspotUserStats.extendedUptimeSeconds(old, extra) == null) {
                    excluded += u to ctx.getString(R.string.hui_ex_extend_overflow)
                } else {
                    val extended = HotspotUserStats.extendedUptimeSeconds(old, extra)!!
                    eligible += u; attrs[u.id] = mapOf("limit-uptime" to "${extended}s")
                    preview += "${u.name}: ${u.limitUptime} → +${ps.mgtik.hotspot.ui.util.formatLimitDuration(ctx, extra)}"
                }
            }
            note = ctx.getString(R.string.hui_note_extend)
        }
        UserOp.COMMENT -> {
            title = ctx.getString(R.string.hui_op_comment)
            val text = p.comment.orEmpty()
            chosen.forEach { u ->
                val new = if (p.append && u.comment.isNotBlank()) u.comment + " | " + text else text
                if (new == u.comment) excluded += u to ctx.getString(R.string.hui_ex_same_value)
                else { eligible += u; attrs[u.id] = mapOf("comment" to new); preview += "${u.name}: ${u.comment.ifBlank { "-" }} → ${new.ifBlank { "-" }}" }
            }
        }
        UserOp.DISCONNECT -> {
            title = ctx.getString(R.string.hui_op_disconnect)
            val live = sessions.orEmpty()
            val sess = ArrayList<HotspotSession>()
            chosen.forEach { u ->
                val mine = live.filter { it.user.equals(u.name, ignoreCase = true) }
                if (mine.isEmpty()) excluded += u to ctx.getString(R.string.hui_ex_offline)
                else { eligible += u; sess += mine; preview += "${u.name}: " + ctx.getString(R.string.hui_pv_sessions_fmt, mine.size) }
            }
            planSessions = sess
            note = ctx.getString(R.string.hui_note_disconnect)
        }
    }
    return OpPlan(op, title, chosen.size, eligible, excluded, preview, note, op == UserOp.REMOVE || op == UserOp.DISABLE || op == UserOp.DISCONNECT, attrs, planSessions)
}

// ───────────────────────── واجهات ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BulkPreviewSheet(plan: OpPlan, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(plan.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlanStat(stringResource(R.string.hui_plan_targeted), plan.targeted, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                PlanStat(stringResource(R.string.hui_plan_eligible), plan.eligible.size, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                PlanStat(stringResource(R.string.hui_plan_excluded), plan.excluded.size, MaterialTheme.colorScheme.outline, Modifier.weight(1f))
            }
            plan.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (plan.preview.isNotEmpty()) {
                Text(stringResource(R.string.hui_plan_preview), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        plan.preview.take(PREVIEW_MAX).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        if (plan.preview.size > PREVIEW_MAX) Text(stringResource(R.string.hui_plan_more_fmt, plan.preview.size - PREVIEW_MAX), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (plan.excluded.isNotEmpty()) {
                Text(stringResource(R.string.hui_plan_excluded_list), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        plan.excluded.take(PREVIEW_MAX).forEach { (u, why) -> Text("${u.name}: $why", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (plan.excluded.size > PREVIEW_MAX) Text(stringResource(R.string.hui_plan_more_fmt, plan.excluded.size - PREVIEW_MAX), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (plan.eligible.isEmpty()) Text(stringResource(R.string.hui_plan_nothing), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_cancel)) }
                Button(
                    onClick = onConfirm, enabled = plan.eligible.isNotEmpty(), modifier = Modifier.weight(1f),
                    colors = if (plan.destructive) androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else androidx.compose.material3.ButtonDefaults.buttonColors()
                ) { Text(stringResource(R.string.hui_plan_run_fmt, plan.eligible.size)) }
            }
        }
    }
}

private const val PREVIEW_MAX = 8

@Composable
private fun PlanStat(label: String, value: Int, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = color.copy(alpha = 0.12f)) {
        Column(Modifier.padding(10.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            Text(value.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/** مدخلات العمليات ذات القيم (حدود/تمديد/ملاحظات)، مع تحقق قبل السماح بالمتابعة إلى المعاينة. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BulkInputSheet(op: UserOp, onSubmit: (OpParams) -> Unit, onDismiss: () -> Unit) {
    var uptime by rememberSaveable { mutableStateOf("") }
    var mb by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var days by rememberSaveable { mutableStateOf(false) }
    var comment by rememberSaveable { mutableStateOf("") }
    var append by rememberSaveable { mutableStateOf(true) }

    val uptimeText = uptime.trim()
    val uptimeOk = uptimeText.isEmpty() || uptimeText == "0" || (LiveSessionRules.parseUptimeSeconds(uptimeText) ?: -1) >= 0
    val mbVal = mb.trim().toLongOrNull()
    val mbOk = mb.isBlank() || (mbVal != null && mbVal >= 0)
    val amountVal = amount.trim().toLongOrNull()
    val byteMultiplier = 1024L * 1024L
    val mbFits = mbVal == null || mbVal <= Long.MAX_VALUE / byteMultiplier
    val extendMultiplier = if (days) 86_400L else 3_600L
    val amountFits = amountVal != null && amountVal > 0 && amountVal <= Long.MAX_VALUE / extendMultiplier
    val valid = when (op) {
        UserOp.LIMITS -> uptimeOk && mbOk && mbFits && (uptimeText.isNotEmpty() || mbVal != null)
        UserOp.EXTEND -> amountFits
        UserOp.COMMENT -> comment.isNotBlank()
        else -> false
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(when (op) { UserOp.LIMITS -> R.string.hui_op_limits; UserOp.EXTEND -> R.string.hui_op_extend; else -> R.string.hui_op_comment }),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
            )
            when (op) {
                UserOp.LIMITS -> {
                    OutlinedTextField(uptime, { uptime = it }, Modifier.fillMaxWidth(), singleLine = true, isError = !uptimeOk,
                        label = { Text(stringResource(R.string.hotspot_field_limit_uptime)) }, supportingText = { Text(stringResource(R.string.hui_in_uptime_hint)) })
                    OutlinedTextField(mb, { mb = it }, Modifier.fillMaxWidth(), singleLine = true, isError = !mbOk,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text(stringResource(R.string.hui_in_mb_label)) }, supportingText = { Text(stringResource(R.string.hui_in_mb_hint)) })
                }
                UserOp.EXTEND -> {
                    OutlinedTextField(amount, { amount = it }, Modifier.fillMaxWidth(), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text(stringResource(R.string.hui_in_extend_amount)) })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!days, { days = false }, { Text(stringResource(R.string.hui_unit_hours)) })
                        FilterChip(days, { days = true }, { Text(stringResource(R.string.hui_unit_days)) })
                    }
                    Text(stringResource(R.string.hui_note_extend), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> {
                    OutlinedTextField(comment, { comment = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.hotspot_field_comment)) })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(append, { append = true }, { Text(stringResource(R.string.hui_in_comment_append)) })
                        FilterChip(!append, { append = false }, { Text(stringResource(R.string.hui_in_comment_replace)) })
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    onSubmit(when (op) {
                        UserOp.LIMITS -> OpParams(uptime = uptimeText.takeIf { it.isNotEmpty() }, bytesTotal = mbVal?.times(byteMultiplier))
                        UserOp.EXTEND -> OpParams(extraSeconds = (amountVal ?: 0L) * extendMultiplier)
                        else -> OpParams(comment = comment.trim(), append = append)
                    })
                },
                enabled = valid, modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.hui_in_preview)) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** نتيجة العملية: نجاح وفشل كل مستخدم بشكل مستقل مع إعادة محاولة الفاشل (وغير المُجرَّب) فقط. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BulkReportSheet(report: HotspotBulkReport, busy: Boolean, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val retry = report.retryTargets
    val failedNames = report.failures.map { it.username }.toSet()
    val tailIds = if (report.notAttempted > 0) report.targets.takeLast(report.notAttempted).map { it.id }.toSet() else emptySet()
    val okNames = report.targets.filter { it.name !in failedNames && it.id !in tailIds }.map { it.name }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.hui_rep_title_fmt, stringResource(report.titleRes)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlanStat(stringResource(R.string.hui_rep_ok), report.done, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                PlanStat(stringResource(R.string.hui_rep_failed), report.failures.size, MaterialTheme.colorScheme.error, Modifier.weight(1f))
                PlanStat(stringResource(R.string.hui_rep_skipped), report.notAttempted, MaterialTheme.colorScheme.outline, Modifier.weight(1f))
            }
            report.abortReason?.let { Text(stringResource(R.string.hui_rep_aborted_fmt, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (report.failures.isNotEmpty()) {
                Text(stringResource(R.string.hui_rep_failed_list), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        report.failures.take(30).forEach { Text("${it.username}: ${it.reason}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer) }
                        if (report.failures.size > 30) Text(stringResource(R.string.hui_plan_more_fmt, report.failures.size - 30), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (okNames.isNotEmpty()) {
                Text(stringResource(R.string.hui_rep_ok_list), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    okNames.take(20).joinToString("، ") + if (okNames.size > 20) " " + stringResource(R.string.hui_plan_more_fmt, okNames.size - 20) else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_close)) }
                if (retry.isNotEmpty()) Button(onClick = onRetry, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.hui_rep_retry_fmt, retry.size)) }
            }
        }
    }
}

// ───────────────────────── مؤشرات وقوالب جاهزة ─────────────────────────

internal const val T_NEW = "NEW"
internal const val T_NEAR_DATA = "NEAR_DATA"
internal const val T_NEAR_EXPIRY = "NEAR_EXPIRY"
internal const val T_IDLE = "IDLE"
internal const val T_MULTI = "MULTI"
internal const val T_PROBLEM = "PROBLEM"

/** سياق مشترك لحساب القوالب: الجلسات المقروءة (أو null) وأسماء (صغيرة) أصحاب المشاكل والجلسات المتعددة. */
internal class UserCtx(val sessions: List<HotspotSession>?, val problems: Set<String>, val multi: Set<String>)

/** «اقترب من نفاد الحجم/الوقت» = استُهلك ≥ 80% من الحد ولم يُستنفد بعد؛ بلا حد ⇒ لا يُحكم (لا تخمين). */
private fun usedShare(used: Long, limit: Long): Boolean =
    limit > 0 && used >= limit - (limit / 5) && used < limit

private fun saturatedAdd(a: Long, b: Long): Long =
    if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b

internal fun nearData(u: HotspotUser): Boolean =
    usedShare(saturatedAdd(u.bytesIn.coerceAtLeast(0L), u.bytesOut.coerceAtLeast(0L)), u.limitBytesTotal)

/** Hotspot بلا تاريخ صلاحية: «اقتراب الانتهاء» = استهلاك ≥ 80% من limit-uptime. */
internal fun nearExpiry(u: HotspotUser): Boolean {
    val limit = LiveSessionRules.parseUptimeSeconds(u.limitUptime)?.takeIf { it > 0 } ?: return false
    val used = LiveSessionRules.parseUptimeSeconds(u.uptime) ?: return false
    return usedShare(used, limit)
}

internal fun userMatchesTemplate(u: HotspotUser, key: String, c: UserCtx): Boolean? = when (key) {
    T_NEW -> HotspotUserStats.status(u) == UserStatus.NEW
    T_NEAR_DATA -> !u.disabled && nearData(u)
    T_NEAR_EXPIRY -> !u.disabled && nearExpiry(u)
    // لا «آخر استخدام» في Hotspot: خامل = استُخدم سابقاً (عدّادات > 0) وغير متصل الآن؛ يحتاج قراءة الجلسات
    T_IDLE -> c.sessions != null && !u.disabled && (saturatedAdd(u.bytesIn.coerceAtLeast(0L), u.bytesOut.coerceAtLeast(0L)) > 0 || (LiveSessionRules.parseUptimeSeconds(u.uptime) ?: 0L) > 0L) && u.name.lowercase() !in c.sessions.map { it.user.lowercase() }.toSet()
    T_MULTI -> c.sessions != null && u.name.lowercase() in c.multi
    T_PROBLEM -> u.name.lowercase() in c.problems
    else -> null
}
