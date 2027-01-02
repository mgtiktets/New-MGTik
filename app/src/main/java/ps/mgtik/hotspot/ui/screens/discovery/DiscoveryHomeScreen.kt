package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikErrorState
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.MgtikSkeletonList
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.discovery.core.SourceHealth
import ps.mgtik.hotspot.discovery.core.SourceKind
import ps.mgtik.hotspot.discovery.core.SourceHealthState
import ps.mgtik.hotspot.discovery.core.ProtocolHealth
import ps.mgtik.hotspot.discovery.core.ProtocolHealthState

/** الشاشة الرئيسية: ملخص الشبكة، مركز الاكتشاف، وتقدّم الجولة **الحقيقية** (من الراوتر). */
@Composable
fun DiscoveryHomeScreen(
    state: ScreenState,
    devices: List<DeviceUi>,
    interfaces: List<String>,
    run: LiveRunUi,
    activeScan: ActiveScanUi,
    onStart: (DiscoveryMode, String, String, ps.mgtik.hotspot.discovery.id.SnmpV3Credentials?) -> Unit,
    onCancel: () -> Unit,
    onStartActiveScan: (String) -> Unit,
    onCancelActiveScan: () -> Unit,
    onOpenExplorer: (QuickFilter) -> Unit,
    onOpenDevice: (String) -> Unit = {},
    sourceHealth: Map<SourceKind, SourceHealth> = emptyMap(),
    protocolHealth: Map<String, ProtocolHealth> = emptyMap(),
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (state) {
        ScreenState.LOADING -> Column(modifier.padding(Dimens.ScreenHorizontalPadding)) { MgtikSkeletonList(count = 6) }
        ScreenState.ERROR -> MgtikErrorState(
            title = stringResource(R.string.nd_err_title), message = stringResource(R.string.nd_err_msg),
            onRetry = onRetry, modifier = modifier.fillMaxSize()
        )
        else -> HomeContent(state, devices, interfaces, run, activeScan, onStart, onCancel, onStartActiveScan, onCancelActiveScan, onOpenExplorer, onOpenDevice, sourceHealth, protocolHealth, modifier)
    }
}

@Composable
private fun HomeContent(
    state: ScreenState, devices: List<DeviceUi>, interfaces: List<String>, run: LiveRunUi, activeScan: ActiveScanUi,
    onStart: (DiscoveryMode, String, String, ps.mgtik.hotspot.discovery.id.SnmpV3Credentials?) -> Unit, onCancel: () -> Unit, onStartActiveScan: (String) -> Unit, onCancelActiveScan: () -> Unit, onOpenExplorer: (QuickFilter) -> Unit, onOpenDevice: (String) -> Unit, sourceHealth: Map<SourceKind, SourceHealth>, protocolHealth: Map<String, ProtocolHealth>, modifier: Modifier
) {
    var mode by rememberSaveable { mutableStateOf(DiscoveryMode.FULL) }
    var range by rememberSaveable { mutableStateOf("") }
    var iface by rememberSaveable { mutableStateOf("") }
    var snmpV3Expanded by remember { mutableStateOf(false) }
    var snmpV3User by remember { mutableStateOf("") }
    var snmpV3Auth by remember { mutableStateOf("") }
    var snmpV3Privacy by remember { mutableStateOf("") }
    val v3Any = snmpV3User.isNotBlank() || snmpV3Auth.isNotBlank() || snmpV3Privacy.isNotBlank()
    val v3Credentials = if (v3Any) ps.mgtik.hotspot.discovery.id.SnmpV3Credentials(snmpV3User.trim(), snmpV3Auth, snmpV3Privacy) else null
    val v3Valid = !v3Any || v3Credentials?.valid == true
    // Router interfaces may arrive after the screen is first composed.
    LaunchedEffect(interfaces) {
        if (iface !in interfaces) iface = interfaces.firstOrNull().orEmpty()
    }
    val offline = state == ScreenState.OFFLINE
    val rangeOk = mode != DiscoveryMode.RANGE || ps.mgtik.hotspot.discovery.run.ScopeFilter.validCidr(range)
    val ifaceOk = mode != DiscoveryMode.INTERFACE || iface.isNotBlank()
    val operationRunning = run.running || activeScan.status == ActiveScanStatus.RUNNING

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)) {
        if (offline) {
            MgtikOfflineBanner()
            Text(stringResource(R.string.nd_stale_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state == ScreenState.PARTIAL) {
            SectionCard(stringResource(R.string.nd_partial_title)) {
                Text(stringResource(R.string.nd_partial_msg), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // لا تُحسب عقدة الراوتر الاصطناعية ضمن إحصاءات الأجهزة المكتشفة.
        val observedDevices = devices.filterNot { it.id == DiscoveryLiveMapper.ROUTER_ID }
        // ملخص الشبكة (كل بطاقة تفتح المستكشف بتصفية جاهزة)
        val tiles = listOf(
            Triple(R.string.nd_stat_total, observedDevices.size, QuickFilter.ALL),
            Triple(R.string.nd_stat_online, observedDevices.count { it.conn == ConnState.ONLINE }, QuickFilter.ALL),
            Triple(R.string.nd_stat_ap, applyQuickFilter(observedDevices, QuickFilter.ACCESS_POINTS).size, QuickFilter.ACCESS_POINTS),
            Triple(R.string.nd_stat_unknown, applyQuickFilter(observedDevices, QuickFilter.UNKNOWN).size, QuickFilter.UNKNOWN),
            Triple(R.string.nd_stat_vendor, applyQuickFilter(observedDevices, QuickFilter.VENDOR_NO_MODEL).size, QuickFilter.VENDOR_NO_MODEL),
            Triple(R.string.nd_stat_new, observedDevices.count { it.isNew }, QuickFilter.NEW),
            Triple(R.string.nd_stat_gone, observedDevices.count { it.conn == ConnState.DISAPPEARED }, QuickFilter.DISAPPEARED),
            Triple(R.string.nd_stat_review, observedDevices.count { it.ident == IdentState.NEEDS_REVIEW }, QuickFilter.REVIEW)
        )
        SectionCard(stringResource(R.string.nd_summary_title)) {
            tiles.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    row.forEach { (label, n, f) -> StatTile(stringResource(label), n, Modifier.weight(1f)) { onOpenExplorer(f) } }
                    if (row.size == 1) Column(Modifier.weight(1f)) {}
                }
            }
        }

        // مركز الاكتشاف
        SectionCard(stringResource(R.string.nd_center_title)) {
            DiscoveryMode.entries.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !operationRunning) { mode = m },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = mode == m, onClick = { mode = m }, enabled = !operationRunning)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(m.label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(m.hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (mode == DiscoveryMode.RANGE) {
                MgtikTextField(range, { range = it }, stringResource(R.string.nd_range_label), error = if (!rangeOk) stringResource(R.string.nd_range_invalid) else null, hint = if (rangeOk) stringResource(R.string.nd_range_help) else null)
            }
            MgtikButton(
                text = stringResource(if (snmpV3Expanded) R.string.nd_snmpv3_hide else R.string.nd_snmpv3_show),
                onClick = { snmpV3Expanded = !snmpV3Expanded },
                modifier = Modifier.fillMaxWidth(),
                style = MgtikButtonStyle.Secondary
            )
            if (snmpV3Expanded) {
                Text(stringResource(R.string.nd_snmpv3_note),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(snmpV3User, { snmpV3User = it }, label = { Text(stringResource(R.string.nd_snmpv3_user)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(snmpV3Auth, { snmpV3Auth = it }, label = { Text(stringResource(R.string.nd_snmpv3_auth)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(snmpV3Privacy, { snmpV3Privacy = it }, label = { Text(stringResource(R.string.nd_snmpv3_privacy)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if (v3Any && !v3Valid) Text(stringResource(R.string.nd_snmpv3_invalid),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (mode == DiscoveryMode.INTERFACE) {
                if (interfaces.isEmpty()) {
                    Text(stringResource(R.string.nd_mode_iface_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        interfaces.forEach { i -> MgtikFilterChip(selected = iface == i, onClick = { iface = i }, label = i) }
                    }
                }
            }
            if (run.running) {
                MgtikButton(text = stringResource(R.string.nd_cancel), onClick = onCancel, modifier = Modifier.fillMaxWidth(), style = MgtikButtonStyle.Secondary)
            } else if (activeScan.status == ActiveScanStatus.RUNNING) {
                Text(stringResource(R.string.nd_active_scan_running), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                MgtikButton(text = stringResource(R.string.nd_start), icon = Icons.Default.Search, onClick = { onStart(mode, range.trim(), iface, v3Credentials); snmpV3User = ""; snmpV3Auth = ""; snmpV3Privacy = ""; snmpV3Expanded = false }, enabled = !offline && rangeOk && ifaceOk && v3Valid, modifier = Modifier.fillMaxWidth())
                if (offline) Text(stringResource(R.string.nd_start_disabled_offline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }


        ActiveScanPanel(
            scan = activeScan,
            offline = offline,
            busy = run.running,
            onStart = onStartActiveScan,
            onCancel = onCancelActiveScan
        )

        if (run.status != LiveRunStatus.IDLE) RunProgress(run)

        if (sourceHealth.isNotEmpty()) {
            SectionCard(stringResource(R.string.nd_source_health_title)) {
                sourceHealth.toSortedMap(compareBy { it.name }).forEach { (source, health) ->
                    val label = when (source) {
                        SourceKind.ARP -> "ARP"
                        SourceKind.DHCP_LEASE -> "DHCP Lease"
                        SourceKind.BRIDGE_HOST -> "Bridge Host"
                        SourceKind.NEIGHBOR -> "Neighbor Discovery"
                    }
                    val state = when (health.state) {
                        SourceHealthState.HEALTHY -> stringResource(R.string.nd_health_ok)
                        SourceHealthState.DEGRADED -> stringResource(R.string.nd_health_degraded)
                        SourceHealthState.UNAVAILABLE -> stringResource(R.string.nd_health_unavailable)
                        SourceHealthState.UNKNOWN -> stringResource(R.string.nd_health_unknown)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        Text(state, style = MaterialTheme.typography.labelMedium,
                            color = if (health.state == SourceHealthState.UNAVAILABLE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(stringResource(R.string.nd_health_failures, health.consecutiveFailures) + " · " + stringResource(R.string.nd_health_latency, health.lastLatencyMillis?.let { "${it} ms" } ?: "—") + " · " + stringResource(R.string.nd_health_last_live, health.lastLiveSuccessAtMillis?.let { java.text.DateFormat.getTimeInstance().format(java.util.Date(it)) } ?: "—"),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (protocolHealth.isNotEmpty()) {
            SectionCard(stringResource(R.string.nd_protocol_health_title)) {
                protocolHealth.toSortedMap().forEach { (protocol, health) ->
                    val stateLabel = when (health.state) {
                        ProtocolHealthState.HEALTHY -> stringResource(R.string.nd_health_ok)
                        ProtocolHealthState.DEGRADED -> stringResource(R.string.nd_health_degraded)
                        ProtocolHealthState.UNAVAILABLE -> stringResource(R.string.nd_health_unavailable)
                        ProtocolHealthState.NOT_SUPPORTED -> stringResource(R.string.nd_health_not_supported)
                        ProtocolHealthState.UNKNOWN -> stringResource(R.string.nd_health_unknown)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(protocol, style = MaterialTheme.typography.bodyMedium)
                        Text(stateLabel, style = MaterialTheme.typography.labelMedium,
                            color = if (health.state == ProtocolHealthState.UNAVAILABLE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(stringResource(R.string.nd_health_attempts, health.attempts.toInt()) + " · " + stringResource(R.string.nd_health_successes, health.successes.toInt()) + " · " + stringResource(R.string.nd_health_consecutive, health.consecutiveFailures) + " · " + stringResource(R.string.nd_health_last_latency, health.lastLatencyMillis?.let { "${it} ms" } ?: "—"),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (observedDevices.isNotEmpty()) {
            SectionCard("الأجهزة المكتشفة") {
                Text("تم رصد ${observedDevices.size} جهازاً. افتح أي جهاز لعرض هويته وأدلة اتصاله وتسجيله للمراقبة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                observedDevices.take(6).forEach { found ->
                    DeviceRow(found, { onOpenDevice(found.id) })
                }
                if (observedDevices.size > 6) {
                    MgtikButton(text = "عرض جميع الأجهزة (${observedDevices.size})", onClick = { onOpenExplorer(QuickFilter.ALL) }, modifier = Modifier.fillMaxWidth(), style = MgtikButtonStyle.Secondary)
                }
            }
        }

        if (devices.isEmpty() && run.status == LiveRunStatus.IDLE) {
            MgtikEmptyStateWithAction(
                icon = Icons.Default.DeviceUnknown, title = stringResource(R.string.nd_empty_title),
                hint = stringResource(R.string.nd_empty_hint), modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ActiveScanPanel(
    scan: ActiveScanUi,
    offline: Boolean,
    busy: Boolean,
    onStart: (String) -> Unit,
    onCancel: () -> Unit
) {
    var cidr by rememberSaveable { mutableStateOf("") }
    var acknowledged by rememberSaveable { mutableStateOf(false) }
    val valid = ps.mgtik.hotspot.data.discovery.ActiveNetworkScanPolicy.isAllowedCidr(cidr.trim())
    SectionCard(stringResource(R.string.nd_active_scan_title)) {
        Text(stringResource(R.string.nd_active_scan_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MgtikTextField(cidr, { if (it != cidr) acknowledged = false; cidr = it }, stringResource(R.string.nd_active_scan_range), error = if (cidr.isNotBlank() && !valid) stringResource(R.string.nd_active_scan_scope_invalid) else null, hint = if (valid) stringResource(R.string.nd_active_scan_scope_help) else null)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it }, enabled = scan.status != ActiveScanStatus.RUNNING)
            Text(stringResource(R.string.nd_active_scan_ack), style = MaterialTheme.typography.bodySmall)
        }
        if (scan.status == ActiveScanStatus.RUNNING) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                MgtikSpinner(Modifier.size(18.dp))
                Text(stringResource(R.string.nd_active_scan_running), style = MaterialTheme.typography.bodySmall)
            }
            MgtikButton(text = stringResource(R.string.nd_cancel), onClick = onCancel, modifier = Modifier.fillMaxWidth(), style = MgtikButtonStyle.Secondary)
        } else {
            MgtikButton(text = stringResource(R.string.nd_active_scan_start), icon = Icons.Default.Search, onClick = { onStart(cidr.trim()) }, enabled = !offline && !busy && valid && acknowledged, modifier = Modifier.fillMaxWidth())
        }
        when (scan.status) {
            ActiveScanStatus.COMPLETED -> if (scan.cidr == cidr.trim()) {
                Text(stringResource(R.string.nd_active_scan_result_count, scan.hosts.size), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.nd_active_scan_identity_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (scan.hosts.isEmpty()) Text(stringResource(R.string.nd_active_scan_empty), style = MaterialTheme.typography.bodySmall)
                scan.hosts.forEach { host ->
                    Column(Modifier.fillMaxWidth().padding(vertical = Dimens.SpaceXS)) {
                        Text(host.address, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        val details = listOfNotNull(host.macAddress, host.responseTime, host.dnsName, host.snmpName, host.netbiosName).joinToString(" · ")
                        if (details.isNotBlank()) Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            ActiveScanStatus.FAILED -> Text(stringResource(R.string.nd_active_scan_failed, scan.message.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            ActiveScanStatus.CANCELLED -> Text(stringResource(R.string.nd_active_scan_cancelled), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Unit
        }
    }
}

@Composable
private fun StatTile(label: String, n: Int, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.clickable(onClick = onClick), shape = RoundedCornerShape(Dimens.RadiusMD),
        color = MaterialTheme.colorScheme.surfaceContainer, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Text(n.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** تقدّم الجولة الحقيقية: قراءة الراوتر ثم التعرف (n من m) ثم النتيجة. الفشل الجزئي يُعرض كما هو. */
@Composable
private fun RunProgress(run: LiveRunUi) {
    val phases = DiscoveryPhase.entries
    val finished = run.status == LiveRunStatus.DONE || run.status == LiveRunStatus.PARTIAL
    SectionCard(stringResource(R.string.nd_progress_title)) {
        if (run.running) {
            androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(if (run.status == LiveRunStatus.IDENTIFYING && run.total > 0) "${run.done.coerceIn(0, run.total)} / ${run.total}" else stringResource(R.string.nd_run_collecting), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (finished) {
            androidx.compose.material3.LinearProgressIndicator(progress = { 1f }, modifier = Modifier.fillMaxWidth())
        }
        phases.forEach { p ->
            val st = when {
                run.status == LiveRunStatus.COLLECTING -> if (p == DiscoveryPhase.COLLECT) PhaseState.RUNNING else PhaseState.PENDING
                run.status == LiveRunStatus.IDENTIFYING -> when (p) { DiscoveryPhase.COLLECT -> PhaseState.DONE; DiscoveryPhase.DIRECT -> PhaseState.RUNNING; else -> PhaseState.PENDING }
                finished -> if (p == DiscoveryPhase.COLLECT && run.failedSources.isNotEmpty()) PhaseState.WARNING else PhaseState.DONE
                else -> PhaseState.PENDING
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                when (st) {
                    PhaseState.RUNNING -> MgtikSpinner(Modifier.size(18.dp))
                    PhaseState.DONE -> Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    PhaseState.WARNING -> Icon(Icons.Default.Warning, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
                    PhaseState.PENDING -> Icon(Icons.Default.RadioButtonUnchecked, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(p.label), style = MaterialTheme.typography.bodyMedium, fontWeight = if (st == PhaseState.RUNNING) FontWeight.Bold else FontWeight.Normal)
                    if (p == DiscoveryPhase.DIRECT && run.status == LiveRunStatus.IDENTIFYING) Text(stringResource(R.string.nd_run_identifying, run.done, run.total), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val summary = when (run.status) {
            LiveRunStatus.COLLECTING -> stringResource(R.string.nd_run_collecting)
            LiveRunStatus.IDENTIFYING -> stringResource(R.string.nd_run_identifying, run.done, run.total)
            LiveRunStatus.DONE -> stringResource(R.string.nd_run_finished, run.devices)
            LiveRunStatus.PARTIAL -> stringResource(R.string.nd_run_finished_partial, run.failedSources.joinToString())
            LiveRunStatus.CANCELLED -> stringResource(R.string.nd_run_cancelled_live)
            LiveRunStatus.FAILED -> stringResource(R.string.nd_run_failed, run.reason.orEmpty())
            LiveRunStatus.NOT_CONNECTED -> stringResource(R.string.nd_run_not_connected)
            LiveRunStatus.ALREADY_RUNNING -> stringResource(R.string.nd_run_already)
            LiveRunStatus.IDLE -> ""
        }
        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
