package ps.mgtik.hotspot.ui.components.stats

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.UserUsageStats
import ps.mgtik.hotspot.domain.model.UserUsageStatsCalculator
import ps.mgtik.hotspot.ui.designsystem.MgtikStatTile
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.viewmodel.UsageStatsState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** البطاقات الأربع القابلة للتصفية (الإجمالي يمسح الفلتر). */
enum class UsageStat { EXPIRED, ACTIVE, UNUSED, ACTIVE_TODAY }

private val READ_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

/**
 * UsersUsageStrip - خمسة مؤشرات دائرية أعلى صفحة المستخدمين: الإجمالي، المنتهون، المستخدمون الفعالون، غير المستخدمين، نشطو اليوم.
 *
 * [names] = المستخدمون المعروضون بعد البحث والتصفية، و[allNames] = كل المستخدمين بلا تصفية. الأرقام تخص [names] دائماً،
 * فلا يظهر رقم يخالف القائمة؛ وعند التصفية يُكتب صراحةً «x من y». الفشل أو عدم القراءة بعد يُعرض كما هو بلا أرقام.
 */
@Composable
fun UsersUsageStrip(
    usage: UsageStatsState,
    names: Collection<String>,
    allNames: Collection<String>,
    isFiltered: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** البطاقة المختارة كفلتر نشط (null = لا فلتر)؛ النقر على بطاقة يطبّق فلتراً داخل الشاشة نفسها. */
    selectedStat: UsageStat? = null,
    /** null = البطاقات للعرض فقط. يُستدعى بـ null عند النقر على «الإجمالي» لمسح فلتر البطاقة. */
    onStatClick: ((UsageStat?) -> Unit)? = null
) {
    val ext = LocalMgtikExtendedColors.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            when (usage) {
                is UsageStatsState.Idle, is UsageStatsState.Loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.users_stats_loading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                is UsageStatsState.Failed -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.users_stats_failed), style = MaterialTheme.typography.bodySmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        Text(stringResource(usage.errorResId), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                }

                is UsageStatsState.Loaded -> {
                    val snapshot = usage.snapshot
                    val stats: UserUsageStats = remember(names, snapshot) { UserUsageStatsCalculator.compute(names, snapshot) }
                    val all: UserUsageStats = remember(allNames, snapshot) { UserUsageStatsCalculator.compute(allNames, snapshot) }
                    val totalPercent = if (all.total <= 0) 0 else Math.round(stats.total * 100f / all.total)
                    val dash = stringResource(R.string.users_stats_unavailable)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                    ) {
                        MgtikStatTile(selected = false, onClick = onStatClick?.let { cb -> { cb(null) } }) {
                        MgtikDonutStat(
                            label = stringResource(R.string.users_stat_total),
                            valueText = stats.total.toString(),
                            percentText = "$totalPercent%",
                            fraction = if (all.total <= 0) 0f else stats.total.toFloat() / all.total,
                            color = MaterialTheme.colorScheme.primary
                        )
                        }
                        MgtikStatTile(selected = selectedStat == UsageStat.EXPIRED, onClick = onStatClick?.let { cb -> { cb(if (selectedStat == UsageStat.EXPIRED) null else UsageStat.EXPIRED) } }) {
                        MgtikDonutStat(
                            label = stringResource(R.string.users_stat_expired),
                            valueText = stats.expired.toString(),
                            percentText = "${stats.percentOf(stats.expired)}%",
                            fraction = if (stats.total <= 0) 0f else stats.expired.toFloat() / stats.total,
                            color = MaterialTheme.colorScheme.error
                        )
                        }
                        MgtikStatTile(selected = selectedStat == UsageStat.ACTIVE, onClick = onStatClick?.let { cb -> { cb(if (selectedStat == UsageStat.ACTIVE) null else UsageStat.ACTIVE) } }) {
                        MgtikDonutStat(
                            label = stringResource(R.string.users_stat_active),
                            valueText = stats.active.toString(),
                            percentText = "${stats.percentOf(stats.active)}%",
                            fraction = if (stats.total <= 0) 0f else stats.active.toFloat() / stats.total,
                            color = ext.success
                        )
                        }
                        MgtikStatTile(selected = selectedStat == UsageStat.UNUSED, onClick = onStatClick?.let { cb -> { cb(if (selectedStat == UsageStat.UNUSED) null else UsageStat.UNUSED) } }) {
                        MgtikDonutStat(
                            label = stringResource(R.string.users_stat_unused),
                            valueText = stats.unused.toString(),
                            percentText = "${stats.percentOf(stats.unused)}%",
                            fraction = if (stats.total <= 0) 0f else stats.unused.toFloat() / stats.total,
                            color = ext.warning
                        )
                        }
                        val today = stats.activeToday
                        MgtikStatTile(selected = selectedStat == UsageStat.ACTIVE_TODAY, onClick = onStatClick?.let { cb -> { cb(if (selectedStat == UsageStat.ACTIVE_TODAY) null else UsageStat.ACTIVE_TODAY) } }) {
                        MgtikDonutStat(
                            label = stringResource(R.string.users_stat_active_today),
                            valueText = today?.toString() ?: dash,
                            percentText = if (today == null) dash else "${stats.percentOf(today)}%",
                            fraction = if (today == null || stats.total <= 0) 0f else today.toFloat() / stats.total,
                            color = ext.info
                        )
                        }
                    }
                    if (isFiltered) {
                        Text(
                            stringResource(R.string.users_stats_filtered_fmt, stats.total, all.total),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (stats.unclassified > 0) {
                        Text(
                            stringResource(R.string.users_stats_unclassified_fmt, stats.unclassified),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        stringResource(
                            if (usage.refreshing) R.string.users_stats_refreshing_fmt else R.string.users_stats_read_at_fmt,
                            READ_TIME_FMT.format(Instant.ofEpochMilli(snapshot.readAtMillis))
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
    }
}
