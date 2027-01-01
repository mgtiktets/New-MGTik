package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.routerhealth.Level
import ps.mgtik.hotspot.domain.routerhealth.ReadState
import ps.mgtik.hotspot.domain.routerhealth.Reading
import ps.mgtik.hotspot.domain.routerhealth.RouterHealthRules
import ps.mgtik.hotspot.domain.routerhealth.RouterHealthSnapshot
import ps.mgtik.hotspot.domain.routerhealth.ServiceKey
import ps.mgtik.hotspot.domain.routerhealth.ServiceState
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.viewmodel.RouterHealthViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Router Health & System Information: مؤشرات مختصرة دائماً + أربع مجموعات قابلة للفتح (النظام، الموارد، الشبكة والخدمات، العتاد).
 * كل قيمة غير متاحة تُعرض بسببها الصادق (غير مدعوم من الجهاز / غير متاح في الإصدار / فشلت القراءة / لم يُختبر)، لا فراغ ولا صفر.
 * القراءة عند فتح القسم أو يدوياً أو تلقائياً (اختياري، كل 30 ثانية، يتوقف مع الخلفية).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RouterHealthSection(vm: RouterHealthViewModel = hiltViewModel()) {
    val st by vm.state.collectAsState()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { vm.refreshIfStale() }
    LaunchedEffect(st.autoRefresh, owner) {
        if (!st.autoRefresh) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { delay(RouterHealthViewModel.AUTO_MS); vm.refresh() }
        }
    }
    val snap = st.snapshot
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.rh_title), fontWeight = FontWeight.Bold)
                    Text(
                        if (snap != null) stringResource(R.string.rh_updated_fmt, SimpleDateFormat("HH:mm:ss", Locale.ENGLISH).format(Date(snap.readAtMs))) else stringResource(R.string.rh_reading),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (st.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, stringResource(R.string.rh_refresh)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.rh_auto), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.rh_auto_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = st.autoRefresh, onCheckedChange = vm::setAutoRefresh)
            }
            st.errorResId?.let {
                Text(
                    stringResource(it) + if (snap != null) "\n" + stringResource(R.string.rh_error_kept) else "",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
                )
            }
            if (snap != null) {
                Indicators(snap)
                HealthGroup(stringResource(R.string.rh_g_system), "system") { SystemGroup(snap) }
                HealthGroup(stringResource(R.string.rh_g_resources), "resources", startOpen = true) { ResourcesGroup(snap) }
                HealthGroup(stringResource(R.string.rh_g_network), "network") { NetworkGroup(snap) }
                HealthGroup(stringResource(R.string.rh_g_hardware), "hardware") { HardwareGroup(snap) }
            }
        }
    }
}

@Composable
private fun levelColor(l: Level): Color {
    val ext = LocalMgtikExtendedColors.current
    return when (l) {
        Level.OK -> ext.success; Level.WARN -> ext.warning; Level.CRIT -> MaterialTheme.colorScheme.error; Level.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

/** مؤشرات مختصرة: تُعرض فقط ما قُرئ فعلاً؛ غير المتاح يظهر تفصيله داخل المجموعات. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Indicators(s: RouterHealthSnapshot) {
    val res = s.resources.value
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        res?.cpuLoadPercent?.let { Chip(stringResource(R.string.rh_cpu), "$it%", RouterHealthRules.cpu(it)) }
        res?.memory?.usedPercent?.let { Chip(stringResource(R.string.rh_ram), "$it%", RouterHealthRules.memory(it)) }
        res?.storage?.usedPercent?.let { Chip(stringResource(R.string.rh_storage), "$it%", RouterHealthRules.storage(it)) }
        s.temperatureC.value?.let { Chip(stringResource(R.string.rh_temp), "${trim(it)}°C", RouterHealthRules.temperature(it)) }
        s.voltageV.value?.let { Chip(stringResource(R.string.rh_volt), "${trim(it)}V", Level.NEUTRAL) }
        s.interfaces.value?.let { Chip(stringResource(R.string.rh_ifaces), "${it.running}/${it.total}", RouterHealthRules.interfaces(it)) }
    }
}

@Composable
private fun Chip(label: String, value: String, level: Level) {
    val c = levelColor(level)
    Surface(shape = RoundedCornerShape(50), color = c.copy(alpha = 0.12f)) {
        Row(Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceXS), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = c)
        }
    }
}

@Composable
private fun HealthGroup(title: String, key: String, startOpen: Boolean = false, content: @Composable () -> Unit) {
    var open by rememberSaveable(key) { mutableStateOf(startOpen) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
    }
    if (open) Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) { content() }
}

@Composable
private fun Line(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface, ltr: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        Text(label, Modifier.weight(0.45f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value, Modifier.weight(0.55f), color = color,
            style = if (ltr) MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.End) else MaterialTheme.typography.bodyMedium
        )
    }
}

/** سطر لقراءة: القيمة إن توفرت، وإلا السبب الصادق لعدم توفرها. */
@Composable
private fun <T> ReadingLine(label: String, r: Reading<T>, level: (T) -> Level = { Level.NEUTRAL }, format: @Composable (T) -> String) {
    val v = r.value
    if (r.state == ReadState.AVAILABLE && v != null) Line(label, format(v), levelColor(level(v)))
    else Line(label, stateText(r.state), MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun stateText(s: ReadState): String = stringResource(
    when (s) {
        ReadState.AVAILABLE -> R.string.dashboard_value_unavailable
        ReadState.UNSUPPORTED_BY_DEVICE -> R.string.rh_st_unsupported
        ReadState.UNAVAILABLE_IN_VERSION -> R.string.rh_st_version
        ReadState.FAILED -> R.string.rh_st_failed
        ReadState.NOT_TESTED -> R.string.rh_st_not_tested
    }
)

private fun trim(d: Double): String = if (d % 1.0 == 0.0) d.toInt().toString() else String.format(Locale.ROOT, "%.1f", d)

@Composable
private fun SystemGroup(s: RouterHealthSnapshot) {
    val sys = s.system.value
    if (sys == null) { Line(stringResource(R.string.rh_g_system), stateText(s.system.state)); return }
    val unavailable = stringResource(R.string.dashboard_value_unavailable)
    Line(stringResource(R.string.rh_version), sys.version ?: unavailable, ltr = true)
    Line(stringResource(R.string.rh_arch), sys.architecture ?: unavailable, ltr = true)
    Line(stringResource(R.string.rh_board), sys.boardName ?: unavailable, ltr = true)
    Line(stringResource(R.string.rh_uptime), sys.uptimeSeconds?.let { ps.mgtik.hotspot.ui.components.live.formatSessionDuration(it) } ?: sys.uptime ?: unavailable)
    val boot = RouterHealthRules.bootTimeMs(s.readAtMs, sys.uptimeSeconds)
    Line(stringResource(R.string.rh_boot), boot?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH).format(Date(it)) } ?: unavailable)
}

@Composable
private fun ResourcesGroup(s: RouterHealthSnapshot) {
    val res = s.resources.value
    if (res == null) Line(stringResource(R.string.rh_g_resources), stateText(s.resources.state))
    else {
        val unavailable = stringResource(R.string.dashboard_value_unavailable)
        Line(stringResource(R.string.rh_cpu), res.cpuLoadPercent?.let { "$it%" } ?: unavailable, levelColor(RouterHealthRules.cpu(res.cpuLoadPercent)))
        res.cpuCount?.let { Line(stringResource(R.string.rh_cpu_cores), it.toString()) }
        Line(
            stringResource(R.string.rh_ram),
            res.memory?.let { stringResource(R.string.rh_used_free_fmt, it.usedPercent ?: 0, formatBytes(it.freeBytes), formatBytes(it.totalBytes)) } ?: unavailable,
            levelColor(RouterHealthRules.memory(res.memory?.usedPercent))
        )
        Line(
            stringResource(R.string.rh_storage),
            res.storage?.let { stringResource(R.string.rh_used_free_fmt, it.usedPercent ?: 0, formatBytes(it.freeBytes), formatBytes(it.totalBytes)) } ?: unavailable,
            levelColor(RouterHealthRules.storage(res.storage?.usedPercent))
        )
    }
    ReadingLine(stringResource(R.string.rh_temp), s.temperatureC, RouterHealthRules::temperature) { "${trim(it)}°C" }
    ReadingLine(stringResource(R.string.rh_volt), s.voltageV) { "${trim(it)} V" }
}

@Composable
private fun NetworkGroup(s: RouterHealthSnapshot) {
    ReadingLine(stringResource(R.string.rh_ifaces), s.interfaces, RouterHealthRules::interfaces) {
        stringResource(R.string.rh_ifaces_fmt, it.running, it.total, it.disabled)
    }
    s.interfaces.value?.takeIf { it.downEnabled > 0 }?.let {
        Line(stringResource(R.string.rh_down_title), it.downEnabledNames.joinToString(", "), levelColor(Level.WARN))
    }
    // لا آلية تحقق موثوقة بعد: تُعرض كما هي «لم يُختبر» بدل تخمين اتصال أو إنترنت
    if (s.wan.state == ReadState.AVAILABLE && s.internet.state == ReadState.AVAILABLE) {
        ReadingLine(stringResource(R.string.rh_wan), s.wan) { if (it) "OK" else "—" }
        ReadingLine(stringResource(R.string.rh_internet), s.internet) { if (it) "OK" else "—" }
    } else {
        Line(stringResource(R.string.rh_wan_internet), stateText(s.wan.state), MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val names = mapOf(
        ServiceKey.BRIDGE to R.string.rh_svc_bridge, ServiceKey.DHCP_SERVER to R.string.rh_svc_dhcp, ServiceKey.DNS to R.string.rh_svc_dns,
        ServiceKey.HOTSPOT to R.string.rh_svc_hotspot, ServiceKey.RADIUS to R.string.rh_svc_radius
    )
    ServiceKey.values().forEach { k ->
        val r: Reading<ServiceState> = s.services[k] ?: Reading.notTested()
        ReadingLine(stringResource(names.getValue(k)), r, { if (it.isOn) Level.OK else Level.NEUTRAL }) { st ->
            when {
                st.configured == 0 -> stringResource(R.string.rh_svc_none)
                st.isOn -> stringResource(R.string.rh_svc_on_fmt, st.active, st.configured) + (st.detail?.let { " · $it" } ?: "")
                else -> stringResource(R.string.rh_svc_off) + (st.detail?.let { " · $it" } ?: "")
            }
        }
    }
}

@Composable
private fun HardwareGroup(s: RouterHealthSnapshot) {
    val hw = s.hardware.value
    if (hw == null) { Line(stringResource(R.string.rh_g_hardware), stateText(s.hardware.state)); return }
    val unavailable = stringResource(R.string.dashboard_value_unavailable)
    Line(stringResource(R.string.rh_hw_model), hw.model ?: unavailable, ltr = true)
    Line(stringResource(R.string.rh_hw_serial), hw.serial ?: unavailable, ltr = true)
    Line(stringResource(R.string.rh_hw_fw), listOfNotNull(hw.currentFirmware, hw.firmware?.takeIf { it != hw.currentFirmware }?.let { "→ $it" }).joinToString(" ").ifBlank { unavailable }, ltr = true)
}
