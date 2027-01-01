package ps.mgtik.hotspot.ui.components.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.usecase.ConnectionStatus
import ps.mgtik.hotspot.domain.usecase.UsageSummaryRules
import ps.mgtik.hotspot.domain.usecase.UserStatus
import ps.mgtik.hotspot.ui.components.live.formatSessionDuration
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.util.formatDateTime12FromSeconds
import ps.mgtik.hotspot.ui.util.formatLimitBytes

/** لون كل حالة حساب (من ألوان نظام التصميم الدلالية، فيدعم الفاتح والداكن). */
@Composable
fun userStatusColor(s: UserStatus): Color {
    val ext = LocalMgtikExtendedColors.current
    return when (s) {
        UserStatus.NEW -> ext.info
        UserStatus.ACTIVE -> ext.success
        UserStatus.EXPIRING_SOON -> ext.warning
        UserStatus.EXPIRED -> MaterialTheme.colorScheme.error
        UserStatus.SUSPENDED -> ext.orange
        UserStatus.PENDING -> ext.warning
    }
}

@StringRes
fun userStatusLabelRes(s: UserStatus): Int = when (s) {
    UserStatus.NEW -> R.string.us_status_new
    UserStatus.ACTIVE -> R.string.us_status_active
    UserStatus.EXPIRING_SOON -> R.string.us_status_expiring
    UserStatus.EXPIRED -> R.string.us_status_expired
    UserStatus.SUSPENDED -> R.string.us_status_suspended
    UserStatus.PENDING -> R.string.us_status_pending
}

/** شارة حالة الحساب/الباقة (محور مستقل عن الاتصال). */
@Composable
fun UserStatusBadge(status: UserStatus, modifier: Modifier = Modifier) =
    StatusBadge(stringResource(userStatusLabelRes(status)), userStatusColor(status), modifier)

/** شارة الاتصال بنقطة: «متصل الآن» أخضر مميَّز (نقطة مملوءة وخط أثقل)، وغير المتصل رمادي، وغير المعروف محايد. */
@Composable
fun ConnectionBadge(connection: ConnectionStatus, modifier: Modifier = Modifier) {
    val ext = LocalMgtikExtendedColors.current
    val (res, color) = when (connection) {
        ConnectionStatus.ONLINE -> R.string.us_conn_online to ext.success
        ConnectionStatus.OFFLINE -> R.string.us_conn_offline to ext.offline
        ConnectionStatus.UNKNOWN -> R.string.us_conn_unknown to MaterialTheme.colorScheme.outline
    }
    val online = connection == ConnectionStatus.ONLINE
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = if (online) 0.22f else 0.12f), modifier = modifier) {
        Row(Modifier.padding(horizontal = Dimens.SpaceSM, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).background(color, CircleShape))
            Text(stringResource(res), style = MaterialTheme.typography.labelSmall, fontWeight = if (online) FontWeight.Bold else FontWeight.Bold, color = color, maxLines = 1)
        }
    }
}

/**
 * لوحة حالة وإحصائيات المستخدم الموحّدة (Hotspot وUser Manager): عرض فقط، كل الأرقام من [snapshot] عبر [UsageSummaryRules].
 * لا تعرض إلا ما تدعمه البيانات: دائرة الوقت إن وُجد حدّ وقت، ودائرة البيانات إن وُجد أي حدّ حجم، وبدونهما يُعرض المستهلك سطراً
 * بلا نسبة ولا «متبقٍّ» مقدَّر. وقت البدء يظهر فقط إن وفّره المصدر ([startEpochSeconds]).
 * [status] = null (لا بيانات كافية) لا تُعرض شارته.
 */
@Composable
fun UserStatusPanel(
    status: UserStatus?,
    connection: ConnectionStatus,
    snapshot: RouterUserSnapshot?,
    modifier: Modifier = Modifier,
    startEpochSeconds: Long? = null,
    footnote: String? = null
) {
    val cs = MaterialTheme.colorScheme
    val accent = status?.let { userStatusColor(it) } ?: cs.outlineVariant
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.RadiusMD),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                if (status != null) UserStatusBadge(status)
                ConnectionBadge(connection)
            }
            if (snapshot == null) {
                Text(stringResource(R.string.us_no_counters), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                return@Column
            }
            val timeLimited = snapshot.limitUptimeSeconds != null
            val dataBinding = UsageSummaryRules.bindingData(snapshot)
            val dataLimited = dataBinding.meter.limit != null
            if (timeLimited || dataLimited) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
                    if (timeLimited) TimeDonut(snapshot)
                    if (dataLimited) UsageDonut(snapshot)
                }
            }
            if (!timeLimited) snapshot.usedUptimeSeconds?.let { Tile(R.string.us_time_used, formatSessionDuration(it)) }
            // الإجمالي (رفع + تنزيل) يظهر حين لا تحكم الدائرة الإجمالي نفسه، فلا يتكرر الرقم
            if (!dataLimited || dataBinding.direction != UsageSummaryRules.DataDirection.TOTAL) {
                snapshot.usedBytes?.let { Tile(R.string.us_total_usage, formatLimitBytes(it)) }
            }
            startEpochSeconds?.let { Tile(R.string.ud_first_use, formatDateTime12FromSeconds(it)) }
            if (footnote != null) Text(footnote, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun Tile(@StringRes label: Int, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(max = 220.dp))
    }
}
