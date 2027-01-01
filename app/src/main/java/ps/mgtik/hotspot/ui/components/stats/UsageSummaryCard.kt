package ps.mgtik.hotspot.ui.components.stats

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import androidx.compose.ui.graphics.Color
import ps.mgtik.hotspot.domain.usecase.UsageLevel
import ps.mgtik.hotspot.domain.usecase.UsageMeter
import ps.mgtik.hotspot.domain.usecase.UsageSummaryRules
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.formatLimitDuration

private const val NA = "—"

/** لون موحّد لمستوى (أخضر/برتقالي/أحمر)؛ [neutral] حين لا مستوى (لا حد أو لا قراءة). */
@Composable
fun levelColor(level: UsageLevel?, neutral: Color): Color {
    val ext = LocalMgtikExtendedColors.current
    return when (level) {
        UsageLevel.NORMAL -> ext.success
        UsageLevel.WARNING -> ext.warning
        UsageLevel.CRITICAL -> MaterialTheme.colorScheme.error
        null -> neutral
    }
}

/** شارة ملونة موحّدة (نص بلون على خلفية خفيفة منه). */
@Composable
fun StatusBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.14f), modifier = modifier) {
        Text(text, modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
    }
}

/** شارة الحالة العامة للباقة: أخضر سليمة، برتقالي تحذير، أحمر حرجة/مستنفدة/منتهية، رمادي لم تبدأ/غير معروفة. */
@Composable
fun PackageHealthBadge(h: UsageSummaryRules.PackageHealth) {
    val ext = LocalMgtikExtendedColors.current
    val cs = MaterialTheme.colorScheme
    val (res, color) = when (h) {
        UsageSummaryRules.PackageHealth.HEALTHY -> R.string.ua_health_healthy to ext.success
        UsageSummaryRules.PackageHealth.WARNING -> R.string.ua_health_warning to ext.warning
        UsageSummaryRules.PackageHealth.CRITICAL -> R.string.ua_health_critical to cs.error
        UsageSummaryRules.PackageHealth.EXHAUSTED -> R.string.ua_health_exhausted to cs.error
        UsageSummaryRules.PackageHealth.EXPIRED -> R.string.ua_health_expired to cs.error
        UsageSummaryRules.PackageHealth.NOT_STARTED -> R.string.ua_health_not_started to cs.outline
        UsageSummaryRules.PackageHealth.UNKNOWN -> R.string.ua_health_unknown to cs.outline
    }
    StatusBadge(stringResource(res), color)
}

@Composable
fun usageLevelColor(m: UsageMeter, neutral: Color): Color = levelColor(UsageSummaryRules.level(m), neutral)

/**
 * بطاقة «الاستهلاك والمتبقي»: لكل حد في الباقة ثلاثة أرقام واضحة (المستهلك، المتبقي، الحد) وشريط نسبة.
 * الأرقام لفترة الباقة الحالية، والإجمالي التاريخي يُعرض في سطر مستقل كي لا يختلط بالمتبقي.
 * عرض فقط: الحساب كله في [UsageSummaryRules]. غير المقروء «—»، وبلا حد «غير محدد».
 */
@Composable
fun UsageSummaryCard(snap: RouterUserSnapshot?, modifier: Modifier = Modifier, workspaceStyle: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    PanelCard(workspaceStyle, modifier) {
        Row(
            Modifier.fillMaxWidth().then(if (workspaceStyle) Modifier.heightIn(min = PanelHeaderMinHeight) else Modifier),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.ua_usage_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        if (snap == null) {
            Text(stringResource(R.string.ua_hint_no_counters), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            return@PanelCard
        }
        val dataMeter = UsageSummaryRules.data(snap)
        MeterBlock(R.string.ua_usage_data, dataMeter, workspaceStyle) { formatLimitBytes(it) }
        MeterSeparator(workspaceStyle)
        MeterBlock(R.string.ua_usage_time, UsageSummaryRules.time(snap), workspaceStyle) { formatLimitDuration(it) }
        if (snap.limitDownloadBytes != null) {
            MeterSeparator(workspaceStyle)
            MeterBlock(R.string.ua_usage_download, UsageSummaryRules.download(snap), workspaceStyle) { formatLimitBytes(it) }
        }
        if (snap.limitUploadBytes != null) {
            MeterSeparator(workspaceStyle)
            MeterBlock(R.string.ua_usage_upload, UsageSummaryRules.upload(snap), workspaceStyle) { formatLimitBytes(it) }
        }
        // الملاحظات الختامية متقاربة في مجموعة واحدة بدل فراغ البطاقة بين كل سطر وآخر
        Column(verticalArrangement = Arrangement.spacedBy(if (workspaceStyle) Dimens.SpaceXS else Dimens.SpaceMD)) {
            Text(stringResource(if (snap.usageIsAllTime) R.string.ua_usage_all_sessions_hint else R.string.ua_usage_period_hint), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            if (!snap.usageIsAllTime && (snap.totalBytes != null || snap.totalUptimeSeconds != null)) {
                Text(
                    stringResource(
                        R.string.ua_usage_alltime_fmt,
                        snap.totalBytes?.let { formatLimitBytes(it) } ?: NA,
                        snap.totalUptimeSeconds?.let { formatLimitDuration(it) } ?: NA
                    ),
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant
                )
            }
        }
    }
}

/** فاصل خفيف بين حدود الباقة في نمط مساحة المستخدم فتُقرأ كل كتلة وحدةً مستقلة. */
@Composable
private fun MeterSeparator(workspaceStyle: Boolean) {
    if (workspaceStyle) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

@Composable
private fun MeterBlock(titleRes: Int, m: UsageMeter, workspaceStyle: Boolean, format: @Composable (Long) -> String) {
    val cs = MaterialTheme.colorScheme
    val unlimited = stringResource(R.string.limit_unlimited)
    val tint = usageLevelColor(m, cs.primary)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(titleRes), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (m.percent != null) Text("${m.percent}%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tint)
                // شارة المستوى: بلا حد/مقروء ⇒ محايدة، وإلا طبيعي/تحذير/حرج/مستنفد بنفس عتبات الدوائر
                val (levelRes, badgeColor) = when {
                    m.limit == null -> R.string.ua_level_unlimited to cs.outline
                    m.exhausted -> R.string.ua_level_exhausted to tint
                    m.percent == null -> R.string.ua_level_unknown to cs.outline
                    else -> when (UsageSummaryRules.level(m)) {
                        UsageLevel.CRITICAL -> R.string.ua_level_critical
                        UsageLevel.WARNING -> R.string.ua_level_warning
                        else -> R.string.ua_level_normal
                    } to tint
                }
                StatusBadge(stringResource(levelRes), badgeColor)
            }
        }
        if (m.percent != null) {
            LinearProgressIndicator(
                progress = { m.percent / 100f },
                modifier = if (workspaceStyle) Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)) else Modifier.fillMaxWidth(),
                color = tint,
                trackColor = cs.outlineVariant
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Figure(stringResource(R.string.ua_usage_used), m.used?.let { format(it) } ?: NA, Modifier.weight(1f))
            Figure(
                stringResource(R.string.ua_usage_remaining),
                if (m.limit == null) unlimited else (m.remaining?.let { format(it) } ?: NA),
                Modifier.weight(1f), emphasize = true, isError = m.exhausted
            )
            Figure(stringResource(R.string.ua_usage_limit), m.limit?.let { format(it) } ?: unlimited, Modifier.weight(1f))
        }
        if (m.exhausted) {
            Text(stringResource(R.string.ua_usage_exhausted), style = MaterialTheme.typography.labelSmall, color = cs.error)
        }
    }
}

@Composable
private fun Figure(label: String, value: String, modifier: Modifier = Modifier, emphasize: Boolean = false, isError: Boolean = false) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value, style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasize) FontWeight.Bold else FontWeight.Medium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
}
