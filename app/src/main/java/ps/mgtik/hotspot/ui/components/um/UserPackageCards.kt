package ps.mgtik.hotspot.ui.components.um

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import ps.mgtik.hotspot.ui.designsystem.MgtikStatusBadge
import ps.mgtik.hotspot.ui.designsystem.MgtikStatus
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserProfileState
import ps.mgtik.hotspot.domain.usecase.UserPackageCardRules
import ps.mgtik.hotspot.domain.usecase.UserPackageCardRules.Level
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.util.formatDateTime12
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.formatLimitDuration

/** دلالات الألوان الموحّدة لشاشة S16D: كل لون يرافقه نص وأيقونة (اللون وحده لا يعبّر عن الحالة). */
private enum class Semantic { POSITIVE, INFO, WARNING, NEGATIVE, NEUTRAL }

@Composable
private fun Semantic.color(): Color = when (this) {
    Semantic.POSITIVE -> LocalMgtikExtendedColors.current.success
    Semantic.INFO -> LocalMgtikExtendedColors.current.info
    Semantic.WARNING -> LocalMgtikExtendedColors.current.warning
    Semantic.NEGATIVE -> MaterialTheme.colorScheme.error
    Semantic.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun SemanticBadge(text: String, icon: ImageVector, semantic: Semantic) {
    val c = semantic.color()
    Surface(shape = RoundedCornerShape(50), color = c.copy(alpha = 0.12f)) {
        Row(Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceXS), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(14.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, color = c, fontWeight = FontWeight.Bold)
        }
    }
}

private fun stateSemantic(s: UserProfileState) = when (s) {
    UserProfileState.ACTIVE -> Triple(R.string.ud_um_profile_state_active, Icons.Default.CheckCircle, Semantic.POSITIVE)
    UserProfileState.WAITING -> Triple(R.string.ud_um_profile_state_waiting, Icons.Default.Schedule, Semantic.INFO)
    UserProfileState.USED -> Triple(R.string.ud_um_profile_state_used, Icons.Default.Block, Semantic.WARNING)
    UserProfileState.ENDED -> Triple(R.string.ud_um_profile_state_ended, Icons.Default.ErrorOutline, Semantic.NEGATIVE)
    UserProfileState.UNKNOWN -> Triple(R.string.ud_um_profile_state_unknown, Icons.Default.HelpOutline, Semantic.NEUTRAL)
}

private fun levelSemantic(l: Level) = when (l) {
    Level.NORMAL -> Triple(R.string.upk_level_normal, Icons.Default.CheckCircle, Semantic.POSITIVE)
    Level.WARNING -> Triple(R.string.upk_level_warning, Icons.Default.Warning, Semantic.WARNING)
    Level.CRITICAL -> Triple(R.string.upk_level_critical, Icons.Default.Warning, Semantic.NEGATIVE)
    Level.EXHAUSTED -> Triple(R.string.upk_level_exhausted, Icons.Default.Block, Semantic.NEGATIVE)
}

/**
 * قسم «الباقات» في S16D: بطاقة مستقلة لكل باقة مسندة للمستخدم بحالتها وقيودها ومؤشراتها. [router] = null ⇒ تُعرض [gapResId].
 * لا دمج لباقات في مؤشر إجمالي، ولا مؤشر لما لا تتوفر بياناته.
 */
@Composable
fun UserPackagesSection(router: RouterUserSnapshot?, gapResId: Int, fallbackProfile: String?) {
    val cards = router?.let { UserPackageCardRules.build(it) }.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        Text(stringResource(R.string.upk_title, cards.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (router == null) {
            Text(stringResource(gapResId), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (cards.isEmpty()) {
            Text(stringResource(R.string.upk_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // آخر باقة معروفة من سجل الإنشاء: معلومة لا حالة (لا نفترض انتهاءها)
            fallbackProfile?.let { Text(stringResource(R.string.upk_last_known_fmt, it), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace) }
        }
        cards.forEach { PackageCardView(it) }
        if (router?.profilesCurrentOnly == true && router.assignmentsRead.not()) {
            Text(stringResource(R.string.upk_v6_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PackageCardView(c: UserPackageCardRules.Card) {
    val (stateRes, stateIcon, stateSem) = stateSemantic(c.state)
    MgtikCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(c.profile, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                MgtikStatusBadge(
                    status = when (c.state) {
                        UserProfileState.ACTIVE -> MgtikStatus.ACTIVE
                        UserProfileState.WAITING -> MgtikStatus.PENDING
                        UserProfileState.USED -> MgtikStatus.SUSPENDED
                        UserProfileState.ENDED -> MgtikStatus.EXPIRED
                        UserProfileState.UNKNOWN -> MgtikStatus.UNKNOWN
                    },
                    label = stringResource(stateRes)
                )
            }
            if (c.stateDerived) Text(stringResource(R.string.upk_state_derived), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            c.endEpochSeconds?.takeIf { c.state != UserProfileState.WAITING }?.let { end ->
                Text(
                    stringResource(if (c.state == UserProfileState.ACTIVE) R.string.ud_um_profile_ends_at else R.string.ud_um_profile_ended_at, formatDateTime12(end * 1000)),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // القيود المرتبطة بهذه الباقة وحدها
            LabeledText(
                stringResource(R.string.upk_limitations),
                when {
                    c.limitations.isNotEmpty() -> c.limitations.joinToString("، ")
                    c.limitationsResolved -> stringResource(R.string.upk_no_limitations)
                    else -> null
                }
            )
            c.time?.let { MeterRow(stringResource(R.string.upk_uptime), it, true) }
            c.transfer?.let { MeterRow(stringResource(R.string.upk_transfer), it, false) }
            c.download?.let { MeterRow(stringResource(R.string.upk_download), it, false) }
            c.upload?.let { MeterRow(stringResource(R.string.upk_upload), it, false) }
            if (!c.usageAttributed && c.limitationsResolved) {
                Text(stringResource(R.string.upk_usage_hidden), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
    }
}

@Composable
private fun LabeledText(label: String, value: String?) {
    if (value == null) return
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun MeterRow(label: String, m: UserPackageCardRules.Meter, isTime: Boolean) {
    // النسخة بلا Compose (تأخذ Context): الدالة المحلية العادية لا تستطيع استدعاء النسخة الـ Composable
    val ctx = LocalContext.current
    fun fmt(v: Long) = if (isTime) formatLimitDuration(ctx, v) else formatLimitBytes(ctx, v)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (m.unlimited) stringResource(R.string.limit_unlimited) else fmt(m.limit!!), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        val level = UserPackageCardRules.level(m)
        if (level != null && m.used != null && m.remaining != null && m.percent != null) {
            val (lRes, lIcon, lSem) = levelSemantic(level)
            val c = lSem.color()
            LinearProgressIndicator(progress = { m.percent / 100f }, color = c, trackColor = c.copy(alpha = 0.15f), modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.upk_used_left_fmt, fmt(m.used), fmt(m.remaining), m.percent), style = MaterialTheme.typography.labelSmall)
                SemanticBadge(stringResource(lRes), lIcon, lSem)
            }
        }
    }
}
