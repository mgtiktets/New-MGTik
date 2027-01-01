package ps.mgtik.hotspot.ui.components.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UmLogEntry
import ps.mgtik.hotspot.domain.model.UserActivityAnalysis
import ps.mgtik.hotspot.domain.model.UserEventGroup
import ps.mgtik.hotspot.ui.components.live.formatSessionDuration
import ps.mgtik.hotspot.ui.screens.kindRes
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.domain.usecase.UsageSummaryRules
import ps.mgtik.hotspot.domain.usecase.ValidityDisplayUnit
import ps.mgtik.hotspot.domain.usecase.ValidityMeter
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.Subscription
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import ps.mgtik.hotspot.domain.usecase.ValidityRules
import ps.mgtik.hotspot.ui.util.formatLimitDuration
import ps.mgtik.hotspot.ui.util.formatDateTime12FromSeconds
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.viewmodel.UserActivityState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.ui.Alignment

private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())
private const val NA = "—"
private const val GROUP_PREVIEW = 5

/** لون موحّد لكل مجموعة (من ألوان نظام التصميم الحالي، فيدعم الفاتح والداكن). */
@Composable
private fun groupColor(g: UserEventGroup) = when (g) {
    UserEventGroup.LOGIN_AUTH -> MaterialTheme.colorScheme.primary
    UserEventGroup.SESSIONS -> MaterialTheme.colorScheme.secondary
    UserEventGroup.PACKAGE_USAGE -> MaterialTheme.colorScheme.tertiary
    UserEventGroup.LIFECYCLE -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
    UserEventGroup.DISCONNECTS -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
    UserEventGroup.ERRORS -> MaterialTheme.colorScheme.error
}

@StringRes
private fun groupTitle(g: UserEventGroup) = when (g) {
    UserEventGroup.LOGIN_AUTH -> R.string.ua_group_auth
    UserEventGroup.SESSIONS -> R.string.ua_group_sessions
    UserEventGroup.PACKAGE_USAGE -> R.string.ua_group_package
    UserEventGroup.LIFECYCLE -> R.string.ua_group_lifecycle
    UserEventGroup.DISCONNECTS -> R.string.ua_group_disconnects
    UserEventGroup.ERRORS -> R.string.ua_group_errors
}

/**
 * لوحة تحليل نشاط المستخدم (مشتركة بين شاشتي مساحة المستخدم). عرض فقط: كل الأرقام جاهزة من [UserActivityAnalysis].
 * غير المتاح يُعرض «—» أو ملاحظة، ولا تُعرض أصفار مختلقة.
 */
/** أجزاء [UserActivityPanel]. */
enum class ActivityPanelPart { ALL, PACKAGE, STATS }

@Composable
fun UserActivityPanel(
    state: UserActivityState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** باقة المستخدم: صلاحيتها وسياسة بدايتها تحدّدان دائرة الصلاحية (مع أول استخدام والوقت الحالي). */
    profile: Profile? = null,
    /** وقت إسناد الحساب (ISO) لسياسة «assigned». */
    assignedAt: String? = null,
    /** احتياط حين لا تُحسب الصلاحية من الباقة: انتهاء الاشتراك المسجَّل. */
    subscription: Subscription? = null,
    /** أي جزء يُعرض: الكل (مساحة المستخدم)، أو حالة الباقة وحدها، أو الإحصائيات والأحداث وحدها (شاشة التفاصيل تفصلهما). */
    part: ActivityPanelPart = ActivityPanelPart.ALL,
    /** true = بطاقات اللوحة بنمط أقسام مساحة المستخدم نفسه (نصف قطر وحشوة وخلفية) لتنسجم معها؛ الافتراضي كما كان لشاشة التفاصيل. */
    workspaceStyle: Boolean = false
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
        if (part != ActivityPanelPart.PACKAGE) Text(stringResource(R.string.ua_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        when (state) {
            UserActivityState.Idle, UserActivityState.Loading -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.ua_loading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is UserActivityState.Failed -> if (part != ActivityPanelPart.PACKAGE) {
                Text(stringResource(state.errorResId), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onRetry) { Text(stringResource(R.string.ua_retry)) }
            }
            is UserActivityState.Loaded -> {
                if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                Loaded(state.analysis, state.snapshot, state.snapshotErrorResId, onRetry, profile, assignedAt, subscription, part, workspaceStyle)
            }
        }
    }
}

@Composable
private fun Loaded(a: UserActivityAnalysis, snap: RouterUserSnapshot?, snapErrorResId: Int?, onRetry: () -> Unit, profile: Profile?, assignedAt: String?, subscription: Subscription?, part: ActivityPanelPart, workspaceStyle: Boolean) {
    val cs = MaterialTheme.colorScheme
    // «الآن» يتحدّث كل دقيقة فيبقى المتبقي صحيحاً دون إعادة فتح الشاشة
    val now by produceState(Instant.now()) { while (true) { delay(60_000L); value = Instant.now() } }
    val validityUnlimited = ValidityRules.isUnlimited(profile)
    // شاشة التفاصيل (STATS) لا تعرض الصلاحية ولا تحسبها
    val validity: ValidityMeter? = remember(snap, profile, a.firstUseEpoch, assignedAt, subscription, now, part) {
        if (part == ActivityPanelPart.STATS) null else ValidityRules.resolve(
            snap, profile,
            a.firstUseEpoch?.let { Instant.ofEpochSecond(it) },
            assignedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
            subscription, now, java.time.ZoneId.systemDefault()
        )
    }
    if (part != ActivityPanelPart.STATS) {
        // ───────── 0) الاستهلاك والمتبقي (فترة الباقة الحالية) ─────────
        if (snapErrorResId != null) {
            Card(colors = CardDefaults.cardColors(containerColor = cs.errorContainer), shape = RoundedCornerShape(Dimens.RadiusMD)) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Text(stringResource(R.string.ua_snapshot_failed_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = cs.onErrorContainer)
                    Text(stringResource(snapErrorResId), style = MaterialTheme.typography.bodySmall, color = cs.onErrorContainer)
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.ua_retry)) }
                }
            }
        }
        // ───────── 0) حالة الباقة: ثلاث دوائر ثابتة (الاستهلاك، الوقت، الصلاحية) فلا تختفي بالتمرير ─────────
        val hasLimits = snap != null && (snap.limitTransferBytes != null || snap.limitUptimeSeconds != null)
        val allTime = snap?.usageIsAllTime == true
        PanelCard(workspaceStyle) {
            Row(
                Modifier.fillMaxWidth().then(if (workspaceStyle) Modifier.heightIn(min = PanelHeaderMinHeight) else Modifier),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.ua_section_package), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                PackageHealthBadge(UsageSummaryRules.health(snap, validity))
            }
            if (workspaceStyle) {
                // أعمدة متساوية العرض: كل دائرة في منتصف حصتها فلا تتزاحم ولا تتفاوت المسافات حين تغيب الثالثة
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { UsageDonut(snap) }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { TimeDonut(snap) }
                    if (validity != null) Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { ValidityDonut(validity) }
                    else if (validityUnlimited) Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { ValidityUnlimitedDonut() }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
                    UsageDonut(snap)
                    TimeDonut(snap)
                    if (validity != null) ValidityDonut(validity)
                    else if (validityUnlimited) ValidityUnlimitedDonut()
                }
            }
            // شاشة التفاصيل: تواريخ الصلاحية تحت دائرتها (بدل صفّين منفصلين في البيانات الأساسية)
            if (part == ActivityPanelPart.PACKAGE) {
                Tile(R.string.ud_first_use, a.firstUseEpoch?.let { formatDateTime12FromSeconds(it) } ?: stringResource(R.string.ua_validity_not_started))
                val expiry = validity?.expiresAt?.let { formatDateTime12FromSeconds(it.epochSecond) }
                    ?: if (validity != null && !validity.started) stringResource(R.string.ua_validity_not_started)
                    else if (validityUnlimited) stringResource(R.string.profile_validity_unlimited)
                    else NA
                Tile(R.string.ud_expiry, expiry)
            }
            // التلميحات القصيرة في مجموعة واحدة متقاربة بدل أن يفصل بينها فراغ البطاقة كله
            if ((snap == null && snapErrorResId == null) || hasLimits || validity != null || validityUnlimited) {
                Column(verticalArrangement = Arrangement.spacedBy(if (workspaceStyle) Dimens.SpaceXS else Dimens.SpaceMD)) {
                    if (snap == null && snapErrorResId == null) Hint(stringResource(R.string.ua_hint_no_counters))
                    if (hasLimits) Hint(stringResource(if (allTime) R.string.ua_hint_usage_all_time else R.string.ua_hint_donut_period))
                    if (validity != null || validityUnlimited) Hint(stringResource(R.string.ua_hint_validity))
                }
            }
        }
        UsageSummaryCard(snap, workspaceStyle = workspaceStyle)
    }
    if (part == ActivityPanelPart.PACKAGE) return
    // ───────── 1) المؤشرات الشخصية ─────────
    PanelCard(workspaceStyle) {
        Text(stringResource(R.string.ua_section_stats), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            val total = a.totalEvents
            MgtikDonutStat(stringResource(R.string.ua_stat_events), total.toString(), "", if (total > 0) 1f else 0f, cs.primary)
            val attempts = a.authSuccess + a.authFailure
            MgtikDonutStat(
                stringResource(R.string.ua_stat_login_ok), a.authSuccess.toString(), pct(a.authSuccess, attempts),
                if (attempts > 0) a.authSuccess.toFloat() / attempts else 0f, cs.tertiary
            )
            MgtikDonutStat(
                stringResource(R.string.ua_stat_login_fail), a.authFailure.toString(), pct(a.authFailure, attempts),
                if (attempts > 0) a.authFailure.toFloat() / attempts else 0f, cs.error
            )
        }
        if (attempts(a) > 0) Hint(stringResource(R.string.ua_hint_login_share))

        Tile(R.string.ua_stat_sessions, a.sessionCount?.toString() ?: NA)
        Tile(R.string.ua_stat_disconnects, a.disconnects.toString())
        Tile(R.string.ua_stat_last_login, a.lastLoginEpoch?.let { formatDateTime12FromSeconds(it) } ?: NA)
        // شاشة التفاصيل تعرض «أول استخدام» في بياناتها الأساسية فلا يتكرر هنا؛ مساحة المستخدم (ALL) تبقيه
        if (part == ActivityPanelPart.ALL) Tile(R.string.ua_stat_first_use, a.firstUseEpoch?.let { DAY.format(Instant.ofEpochSecond(it)) } ?: NA)
        Tile(R.string.ua_stat_active_days, a.activeDays?.toString() ?: NA)
        Tile(R.string.ua_stat_connection_time, a.totalConnectionSeconds?.let { formatSessionDuration(it) } ?: NA)
        if (a.connectionTimeIncomplete) Hint(stringResource(R.string.ua_hint_time_incomplete))
    }

    if (!a.timesResolved) Hint(stringResource(R.string.ua_times_unresolved), error = true)
    if (a.logTruncated) Hint(stringResource(R.string.ua_truncated_fmt, a.logTotalRead), error = false)
    if (a.eventsWithoutTime > 0) Hint(stringResource(R.string.ua_no_time_fmt, a.eventsWithoutTime))

    if (a.totalEvents == 0) {
        Text(stringResource(R.string.ua_no_events), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    }

    // ───────── 2) تصنيف الأحداث ─────────
    Text(stringResource(R.string.ua_section_groups), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    UserEventGroup.entries.forEach { g -> GroupCard(g, a.byGroup[g] ?: 0, a.events.filter { UserEventGroup.of(it.kind) == g }) }
    if (a.otherEvents > 0) Hint(stringResource(R.string.ua_other_fmt, a.otherEvents))
}

/** أقل ارتفاع لرأس بطاقة في نمط مساحة المستخدم: يساوي رأس الأقسام القابلة للطي (أيقونة 24dp) فتتطابق العناوين. */
internal val PanelHeaderMinHeight = 24.dp

/**
 * غلاف موحّد لبطاقات اللوحة. نمط مساحة المستخدم ([workspaceStyle]) يطابق أقسامها: خلفية سطح منخفض ونصف قطر كبير وحشوة 16dp
 * وتباعد داخلي 12dp؛ والنمط الافتراضي كما كان لشاشة التفاصيل.
 */
@Composable
internal fun PanelCard(workspaceStyle: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (workspaceStyle) cs.surfaceContainerLow else cs.surface),
        border = BorderStroke(1.dp, cs.outlineVariant),
        shape = RoundedCornerShape(if (workspaceStyle) Dimens.RadiusLG else Dimens.RadiusMD)
    ) {
        Column(
            Modifier.padding(if (workspaceStyle) Dimens.SpaceLG else Dimens.SpaceMD),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD), content = content
        )
    }
}

private fun attempts(a: UserActivityAnalysis) = a.authSuccess + a.authFailure

private fun pct(part: Int, whole: Int): String = if (whole <= 0) "" else "${Math.round(part * 100f / whole)}%"

/**
 * المركز = إجمالي المستهلك في الفترة (تحميل + رفع). القوس والنسبة واللون والمتبقي = الحد الأضيق بين حدود الباقة (إجمالي/تحميل/رفع)،
 * فلا تقول الدائرة «غير محدد» لباقة حدّها التحميل وحده؛ واتجاه الحد يُكتب بين قوسين حين لا يكون الإجمالي.
 */
@Composable
internal fun UsageDonut(snap: RouterUserSnapshot?) {
    val cs = MaterialTheme.colorScheme
    val total = snap?.let { UsageSummaryRules.data(it) }
    val binding = snap?.let { UsageSummaryRules.bindingData(it) }
    val m = binding?.meter
    val remainingText = when {
        m == null -> NA
        m.limit == null -> stringResource(R.string.limit_unlimited)
        m.remaining != null -> formatLimitBytes(m.remaining)
        else -> NA
    }
    val dirRes = when (binding?.direction) {
        UsageSummaryRules.DataDirection.DOWNLOAD -> R.string.ua_usage_download
        UsageSummaryRules.DataDirection.UPLOAD -> R.string.ua_usage_upload
        else -> null
    }
    MgtikDonutStat(
        stringResource(if (snap?.usageIsAllTime == true) R.string.ua_stat_consumption_all else R.string.ua_stat_consumption),
        total?.used?.let { formatLimitBytes(it) } ?: NA,
        m?.percent?.let { "$it%" } ?: "",
        (m?.percent ?: 0) / 100f, if (m != null) usageLevelColor(m, cs.primary) else cs.primary,
        caption = if (dirRes != null) stringResource(R.string.ua_caption_remaining_dir_fmt, remainingText, stringResource(dirRes))
            else stringResource(R.string.ua_caption_remaining_fmt, remainingText),
        captionBadge = true
    )
}

@Composable
internal fun TimeDonut(snap: RouterUserSnapshot?) {
    val cs = MaterialTheme.colorScheme
    val m = snap?.let { UsageSummaryRules.time(it) }
    val used = m?.used
    MgtikDonutStat(
        stringResource(if (snap?.usageIsAllTime == true) R.string.ua_stat_time_all else R.string.ua_stat_time),
        if (used != null) formatSessionDuration(used) else NA,
        m?.percent?.let { "$it%" } ?: "",
        (m?.percent ?: 0) / 100f, if (m != null) usageLevelColor(m, cs.secondary) else cs.secondary,
        caption = stringResource(
            R.string.ua_caption_remaining_fmt,
            when {
                m == null -> NA
                m.limit == null -> stringResource(R.string.limit_unlimited)
                m.remaining != null -> formatLimitDuration(m.remaining)
                else -> NA
            }
        ),
        captionBadge = true
    )
}

/** المركز = مدة صلاحية الفترة، والقوس واللون = الوقت المتبقي منها، وتحتها نص المتبقي (أو «انتهت الصلاحية» / «لم تبدأ بعد»). */
@Composable
private fun ValidityDonut(v: ValidityMeter) {
    // لم تبدأ: قوس كامل بلون محايد (الأخضر يوحي بأن الباقة جارية وهي لم تبدأ)
    val color = if (!v.started) MaterialTheme.colorScheme.outline else levelColor(ValidityRules.level(v), MaterialTheme.colorScheme.primary)
    val total = when (v.displayUnit) {
        ValidityDisplayUnit.HOURS -> stringResource(R.string.ua_validity_hours_fmt, v.periodCount)
        ValidityDisplayUnit.DAYS -> stringResource(R.string.ua_validity_days_fmt, v.periodCount)
        ValidityDisplayUnit.MONTHS -> stringResource(R.string.ua_validity_months_fmt, v.periodCount)
    }
    MgtikDonutStat(
        stringResource(R.string.ua_stat_validity),
        total,
        if (v.expired || !v.started) "" else "${v.percentRemaining}%",
        v.percentRemaining / 100f, color,
        caption = when {
            v.expired -> stringResource(R.string.ua_validity_expired)
            !v.started -> stringResource(R.string.ua_validity_not_started)
            else -> stringResource(R.string.ua_caption_remaining_fmt, formatLimitDuration(v.remainingSeconds))
        },
        captionColor = if (v.expired) color else androidx.compose.ui.graphics.Color.Unspecified,
        captionBadge = true
    )
}

/** صلاحية الباقة غير محدودة: قوس فارغ بلون محايد (لا لون إنذار مختلق) والمتبقي «غير محدد». */
@Composable
private fun ValidityUnlimitedDonut() {
    MgtikDonutStat(
        stringResource(R.string.ua_stat_validity),
        stringResource(R.string.limit_unlimited), "", 0f, MaterialTheme.colorScheme.outline,
        caption = stringResource(R.string.ua_caption_remaining_fmt, stringResource(R.string.limit_unlimited)),
        captionBadge = true
    )
}

@Composable
private fun Tile(@StringRes label: Int, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(max = 220.dp))
    }
}

@Composable
private fun Hint(text: String, error: Boolean = false) {
    Text(
        text, style = MaterialTheme.typography.labelSmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun GroupCard(group: UserEventGroup, count: Int, events: List<UmLogEntry>) {
    val cs = MaterialTheme.colorScheme
    var expanded by rememberSaveable(group.name) { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = cs.surface), border = BorderStroke(1.dp, cs.outlineVariant), shape = RoundedCornerShape(Dimens.RadiusMD)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(groupTitle(group)), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = groupColor(group))
                Text(count.toString(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = groupColor(group))
            }
            if (events.isEmpty()) {
                Hint(stringResource(R.string.ua_group_empty))
            } else {
                val shown = if (expanded) events else events.take(GROUP_PREVIEW)
                shown.forEach { EventLine(it) }
                if (events.size > GROUP_PREVIEW) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(stringResource(if (expanded) R.string.ua_show_less else R.string.ua_show_all_fmt, events.size))
                    }
                }
            }
        }
    }
}

@Composable
private fun EventLine(e: UmLogEntry) {
    val time = e.epochSeconds?.let { formatDateTime12FromSeconds(it) } ?: e.timeRaw ?: NA
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(kindRes(e.kind)), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                color = if (e.kind.isError || e.kind == LogEventKind.AUTH_FAILURE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            Text(time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (e.message.isNotBlank()) Text(e.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}
