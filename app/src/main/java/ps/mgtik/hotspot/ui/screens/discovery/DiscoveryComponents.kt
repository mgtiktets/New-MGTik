package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.MgtikTheme

/** مكوّنات موحّدة لوحدة Smart Network Discovery: تعيد استعمال MgtikStatusChip/Dimens ولا تضيف نظام تصميم جديداً. */

fun Kind.icon(): ImageVector = when (this) {
    Kind.ROUTER -> Icons.Default.Router
    Kind.ACCESS_POINT -> Icons.Default.Wifi
    Kind.SWITCH -> Icons.Default.Lan
    Kind.REPEATER -> Icons.Default.WifiTethering
    Kind.CAMERA -> Icons.Default.Videocam
    Kind.SMARTPHONE -> Icons.Default.PhoneAndroid
    Kind.COMPUTER -> Icons.Default.Computer
    Kind.PRINTER -> Icons.Default.Print
    Kind.IOT -> Icons.Default.Memory
    Kind.UNKNOWN -> Icons.Default.DeviceUnknown
}

fun IdentState.tone(): StatusTone = when (this) {
    IdentState.IDENTIFIED -> StatusTone.SUCCESS
    IdentState.PARTIAL -> StatusTone.INFO
    IdentState.PROBABLE -> StatusTone.WARNING
    IdentState.UNKNOWN -> StatusTone.NEUTRAL
    IdentState.FAILED -> StatusTone.ERROR
    IdentState.NEEDS_REVIEW -> StatusTone.WARNING
}

fun EvStatus.tone(): StatusTone = when (this) {
    EvStatus.CONFIRMED -> StatusTone.SUCCESS
    EvStatus.INFERRED -> StatusTone.WARNING
    EvStatus.UNAVAILABLE -> StatusTone.NEUTRAL
    EvStatus.CONFLICT -> StatusTone.ERROR
}

fun Outcome.tone(): StatusTone = when (this) {
    Outcome.SUCCESS -> StatusTone.SUCCESS
    Outcome.ERROR -> StatusTone.ERROR
    Outcome.TIMEOUT -> StatusTone.WARNING
    Outcome.NOT_SUPPORTED -> StatusTone.NEUTRAL
    Outcome.BLOCKED -> StatusTone.ERROR
    Outcome.AUTH_REJECTED -> StatusTone.ERROR
    Outcome.SKIPPED -> StatusTone.NEUTRAL
}

@Composable
fun ageLabel(min: Int?): String = when {
    min == null -> "—"
    min <= 0 -> stringResource(R.string.nd_age_now)
    min < 60 -> stringResource(R.string.nd_age_min, min)
    min < 1440 -> stringResource(R.string.nd_age_hour, min / 60)
    else -> stringResource(R.string.nd_age_day, min / 1440)
}

/** نقطة حالة الاتصال: محور منفصل عن شارة الهوية (ممتلئة=متصل، مفرّغة=غير متصل، حلقة مشطوبة بلون الخطأ=اختفى). */
@Composable
fun ConnDot(conn: ConnState, modifier: Modifier = Modifier) {
    val ext = MgtikTheme.extendedColors
    val cs = MaterialTheme.colorScheme
    val color = when (conn) {
        ConnState.ONLINE -> ext.onSuccessContainer
        ConnState.OFFLINE -> cs.outline
        ConnState.DISAPPEARED -> cs.error
    }
    val m = modifier.size(10.dp)
    when (conn) {
        ConnState.ONLINE -> Box(m.background(color, CircleShape))
        ConnState.OFFLINE -> Box(m.border(1.5.dp, color, CircleShape))
        ConnState.DISAPPEARED -> Box(m.border(1.5.dp, color, CircleShape).background(color.copy(alpha = 0.25f), CircleShape))
    }
}

@Composable
fun ConnLabel(conn: ConnState) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        ConnDot(conn)
        Text(stringResource(conn.label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun IdentChip(ident: IdentState) = MgtikStatusChip(stringResource(ident.label), ident.tone())

/** مقياس ثقة من 4 مقاطع + تسمية؛ يُعرض لكل حقل على حدة. */
@Composable
fun ConfidenceMeter(conf: Conf, modifier: Modifier = Modifier, showLabel: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    val on = when (conf) {
        Conf.CONFIRMED, Conf.HIGH -> MgtikTheme.extendedColors.onSuccessContainer
        Conf.MEDIUM -> MgtikTheme.extendedColors.onWarningContainer
        Conf.LOW -> cs.tertiary
        Conf.NONE -> cs.outline
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        repeat(4) { i ->
            Box(
                Modifier.width(14.dp).height(5.dp)
                    .background(if (i < conf.level) on else cs.surfaceContainerHighest, RoundedCornerShape(2.dp))
            )
        }
        if (showLabel) Text(stringResource(conf.label), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.RadiusLG),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                trailing?.invoke()
            }
            content()
        }
    }
}

/** سطر جهاز مضغوط: أيقونة النوع + الاسم + نقطة الاتصال، ثم IP/MAC، ثم شارة الهوية والثقة والشركة. */
@Composable
fun DeviceRow(d: DeviceUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(Dimens.RadiusMD),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.padding(Dimens.SpaceMD), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD), verticalAlignment = Alignment.Top) {
            Surface(shape = RoundedCornerShape(Dimens.RadiusSM), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Icon(d.kind.icon(), null, Modifier.padding(Dimens.SpaceSM).size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    ConnDot(d.conn)
                    Text(d.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (d.isNew) MgtikStatusChip(stringResource(R.string.nd_badge_new), StatusTone.INFO)
                }
                Text("${d.ip ?: "—"} · ${d.mac ?: "—"}", style = MaterialTheme.typography.bodySmall, fontFamily = MgtikMono, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(d.vendorActual ?: d.vendorRegistered, d.model).joinToString(" · ").ifEmpty { stringResource(R.string.nd_vendor_unknown) },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    IdentChip(d.ident)
                    ConfidenceMeter(d.overallConf, showLabel = false)
                    Text(ageLabel(d.lastSeenMin), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** بطاقة جهاز (شبكة من عمودين): أصغر من السطر وتركّز على الاسم والهوية. */
@Composable
fun DeviceCard(d: DeviceUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(Dimens.RadiusMD),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Icon(d.kind.icon(), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer8()
                ConnDot(d.conn)
            }
            Text(d.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(d.ip ?: "—", style = MaterialTheme.typography.bodySmall, fontFamily = MgtikMono, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(d.vendorActual ?: d.vendorRegistered ?: stringResource(R.string.nd_vendor_unknown), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IdentChip(d.ident)
            ConfidenceMeter(d.overallConf, showLabel = false)
        }
    }
}

@Composable
private fun Spacer8() = Box(Modifier.width(Dimens.SpaceXS))

/** سطر «اسم : قيمة» للمعلومات التفصيلية. */
@Composable
fun KeyValue(label: String, value: String?, mono: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Text(
            value ?: stringResource(R.string.nd_not_available),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (mono && value != null) MgtikMono else null,
            color = if (value == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}
