package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikDropdownMenu
import ps.mgtik.hotspot.ui.designsystem.MgtikDropdownMenuItem

import ps.mgtik.hotspot.domain.network.SpeedTestMath
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.size
import ps.mgtik.hotspot.ui.components.center.EmptyState
import ps.mgtik.hotspot.ui.components.center.InfoRow
import ps.mgtik.hotspot.ui.components.center.Metric
import ps.mgtik.hotspot.ui.components.center.MetricRow
import ps.mgtik.hotspot.ui.components.center.SectionCard
import ps.mgtik.hotspot.ui.components.center.StatusPill
import ps.mgtik.hotspot.ui.components.center.TimelineItem
import ps.mgtik.hotspot.ui.components.center.Tone
import ps.mgtik.hotspot.ui.components.center.color
import ps.mgtik.hotspot.domain.network.IfRate
import ps.mgtik.hotspot.ui.screens.modules.CenterBanner
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterGroup
import ps.mgtik.hotspot.ui.screens.modules.CenterHomeScreen
import ps.mgtik.hotspot.ui.screens.modules.CenterTone
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.SettingsEthernet
import ps.mgtik.hotspot.domain.network.NetHistory
import ps.mgtik.hotspot.domain.network.HistoryFilter
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.ui.geometry.Offset
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.network.NetEventEntity
import ps.mgtik.hotspot.data.network.NetworkEngine
import ps.mgtik.hotspot.domain.network.Finding
import ps.mgtik.hotspot.domain.network.FindingCode
import ps.mgtik.hotspot.domain.network.Fix
import ps.mgtik.hotspot.domain.network.LanEntry
import ps.mgtik.hotspot.domain.network.LanFilter
import ps.mgtik.hotspot.domain.network.LeaseOp
import ps.mgtik.hotspot.domain.network.NetAdvisor
import ps.mgtik.hotspot.domain.network.Severity
import ps.mgtik.hotspot.domain.network.IfRole
import ps.mgtik.hotspot.domain.network.NetEventKind
import ps.mgtik.hotspot.domain.network.NetSafety
import ps.mgtik.hotspot.domain.network.NetInterface
import ps.mgtik.hotspot.domain.network.NetSnapshot
import ps.mgtik.hotspot.domain.network.WanPlanner
import ps.mgtik.hotspot.domain.network.WanState
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.NetAction
import ps.mgtik.hotspot.ui.viewmodel.NetworkCenterViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun S47_NetworkCenterScreen(
    onBack: () -> Unit, onOpenActiveUsers: () -> Unit, onOpenHotspot: () -> Unit, onOpenLogs: () -> Unit,
    onOpenHotspotUser: (String) -> Unit, onOpenDeviceLogs: (String) -> Unit,
    onOpenSwitching: () -> Unit, onOpenDiscovery: () -> Unit,
    onOpenInterfaces: () -> Unit, onOpenNetworkServices: () -> Unit, onOpenQueueCenter: () -> Unit,
    /** يفتح قسماً في خدمات الشبكة (HOTSPOT أو DHCP): تغيير الخوادم والعناوين يتم هناك فقط. */
    onOpenServices: (String) -> Unit,
    viewModel: NetworkCenterViewModel = hiltViewModel(),
    startSpeedTest: Boolean = false, initialTab: Int = -1) {
    val state by viewModel.state.collectAsState()
    val data by viewModel.data.collectAsState()
    val history by viewModel.history.collectAsState()
    // -1 = لوحة البطاقات
    // اختصار النظرة العامة يفتح قسم الفحوص مباشرة
    var tab by rememberSaveable { mutableIntStateOf(if (startSpeedTest) 6 else initialTab) }
    val devices by viewModel.devices.collectAsState()
    val checks by viewModel.checks.collectAsState()
    val providers by viewModel.providers.collectAsState()
    var lanQuery by rememberSaveable { mutableStateOf("") }
    var lanFilter by rememberSaveable { mutableStateOf(LanFilter.ALL) }
    // موضع تمرير مستقل لكل قسم
    val lists = List(8) { rememberLazyListState() }
    var historyFilter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    var renaming by remember { mutableStateOf<LanEntry?>(null) }
    val owner = LocalLifecycleOwner.current
    // اختصار النظرة العامة: يبدأ مرة واحدة لكل فتح (لا يتكرر عند التدوير أو العودة)
    var speedStarted by rememberSaveable { mutableStateOf(false) }
    var speedNotice by rememberSaveable { mutableStateOf<Int?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val runSpeed: (Boolean) -> Unit = { auto ->
        speedNotice = when {
            !hasInternet(context) -> R.string.net_speed_offline
            !viewModel.routerConfigured -> R.string.net_speed_no_router
            else -> null
        }
        if (speedNotice == null) { if (auto) viewModel.autoSpeedTest() else viewModel.speedTest() }
    }
    LaunchedEffect(Unit) { if (startSpeedTest && !speedStarted) { speedStarted = true; runSpeed(true) } }
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.monitorLoop() } }

    // من اختصار السرعة يعود الرجوع إلى النظرة العامة مباشرة
    val inSection = tab >= 0 && !startSpeedTest
    BackHandler(enabled = inSection) { tab = -1 }

    if (tab < 0) {
        val snapshot = data.monitor.last
        val online = devices.count { it.device.online }
        val findings = NetAdvisor.diagnose(data.monitor, data.lan, data.rates)
        val banner = when {
            snapshot == null -> data.error ?: stringResource(R.string.net_no_data)
            else -> stringResource(if (data.stale) R.string.net_stale else R.string.net_live, clock(snapshot.atMs))
        }
        CenterHomeScreen(
            title = R.string.net_title,
            main = netMainCards(snapshot, data.monitor.wanStates, findings, online, devices.size, data.lan != null, context),
            more = listOf(CenterGroup(R.string.ctr_more, netMoreCards(snapshot, history.size))),
            onOpen = { route ->
                when (route) {
                    NET_DISCOVERY -> onOpenDiscovery()
                    NET_SWITCHING -> onOpenSwitching()
                    ps.mgtik.hotspot.ui.navigation.NavigationCatalog.network.first { it.key == "switches" }.route -> onOpenSwitching()
                    ps.mgtik.hotspot.ui.navigation.NavigationCatalog.network.first { it.key == "interfaces" }.route -> onOpenInterfaces()
                    ps.mgtik.hotspot.ui.navigation.NavigationCatalog.network.first { it.key == "services" }.route -> onOpenNetworkServices()
                    ps.mgtik.hotspot.ui.navigation.NavigationCatalog.network.first { it.key == "queues" }.route -> onOpenQueueCenter()
                    else -> tab = route.toInt()
                }
            },
            onBack = onBack,
            banner = {
                CenterBanner(banner) {
                    if (snapshot != null) {
                        val wanUp = snapshot.wans.count { data.monitor.wanStates[it.iface] == WanState.ONLINE }
                        val criticalCount = findings.count { it.severity == Severity.CRITICAL }
                        val warningCount = findings.count { it.severity == Severity.WARNING }
                        val metrics = buildList {
                            add(Metric(context.getString(R.string.net_metric_wan), "$wanUp/" + snapshot.wans.size))
                            if (data.lan != null) add(Metric(context.getString(R.string.net_metric_devices), online.toString()))
                            add(Metric(context.getString(R.string.net_metric_alerts), (criticalCount + warningCount).toString()))
                        }
                        MetricRow(metrics)
                    }
                }
            }
        )
        return
    }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(netSectionTitle(tab))) },
            navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.umdb_back), onClick = { if (inSection) tab = -1 else onBack() }) },
            actions = {
                if (state.busy) CircularProgressIndicator()
                else MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = stringResource(R.string.net_refresh), onClick = viewModel::refresh)
            }
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (data.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            val snapshot = data.monitor.last
            snapshot?.let {
                val time = clock(it.atMs)
                Text(
                    stringResource(if (data.stale) R.string.net_stale else R.string.net_live, time),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium
                )
            }
            data.error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
            if (snapshot == null && !data.loading) MgtikButton(text = stringResource(R.string.net_retry), onClick = viewModel::refresh, style = MgtikButtonStyle.Text)
            LazyColumn(state = lists[tab], contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // فحص السرعة متاح حتى قبل وصول لقطة الراوتر (يعرض سبب التعذر)
                if (tab == 6) item(key = "checks") {
                    SpeedTestContent(
                        checks, providers, snapshot?.wans.orEmpty(), data.monitor.wanStates, history,
                        speedNotice?.let { stringResource(it) },
                        SpeedTestMath.balancing(snapshot?.raw?.mangle.orEmpty()), { runSpeed(false) }, { iface -> viewModel.speedTest(iface) }, viewModel::checkDns,
                        viewModel::refreshIdentity, viewModel::checkProvider, viewModel::checkAllProviders
                    )
                }
                if (snapshot == null) return@LazyColumn
                when (tab) {
                    5 -> {
                        val findings = NetAdvisor.diagnose(data.monitor, data.lan, data.rates).sortedByDescending { severityRank(it.severity) }
                        if (findings.isEmpty()) item { EmptyState(Icons.Default.NotificationsActive, stringResource(R.string.ctr_no_findings)) }
                        items(findings) { finding ->
                            FindingCard(finding, !state.busy && !data.stale, viewModel::request) { onOpenServices("HOTSPOT") }
                            // أخطاء المنافذ وتذبذبها تُعالج في مركز السويتشات
                            if (finding.code == FindingCode.ERRORS || finding.code == FindingCode.FLAPPING) {
                                MgtikButton(text = stringResource(R.string.ctr_open_switching), onClick = onOpenSwitching, style = MgtikButtonStyle.Text)
                            }
                        }
                    }
                    6 -> Unit
                    7 -> item {
                        NetCard(stringResource(R.string.net_smart)) {
                            SwitchLine(stringResource(R.string.net_auto_heal), state.autoHeal, true, viewModel::setAutoHeal)
                            Text(stringResource(R.string.net_auto_heal_note), style = MaterialTheme.typography.bodySmall)
                            SwitchLine(stringResource(R.string.net_background), state.background, true, viewModel::setBackground)
                            Text(stringResource(R.string.net_background_note), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    0 -> {
                        if (snapshot.wans.isEmpty()) item { Text(stringResource(R.string.net_no_wan)) }
                        items(snapshot.wans) { wan ->
                            val wanState = data.monitor.wanStates[wan.iface] ?: WanState.UNVERIFIED
                            val day = history.filter { it.subject == wan.iface && it.atMs > snapshot.atMs - 86_400_000 }
                            val recoveries = day.filter { it.kind == NetEventKind.WAN_STATE.name && it.value > 0 }
                            val connectionType = when {
                                snapshot.raw.pppoeClients.any { it["name"] == wan.iface && it["disabled"] != "true" && it["disabled"] != "yes" } ->
                                    stringResource(R.string.net_wan_type_pppoe)
                                snapshot.raw.dhcpClients.any { it["interface"] == wan.iface && it["disabled"] != "true" && it["disabled"] != "yes" } ->
                                    stringResource(R.string.net_wan_type_dhcp)
                                snapshot.raw.addresses.any { it["interface"] == wan.iface && it["disabled"] != "true" && it["disabled"] != "yes" } ->
                                    stringResource(R.string.net_wan_type_static)
                                else -> stringResource(R.string.net_wan_type_unknown)
                            }
                            val address = snapshot.raw.addresses.firstOrNull {
                                it["interface"] == wan.iface && it["disabled"] != "true" && it["disabled"] != "yes"
                            }?.get("address")
                            WanCard(wan.iface, wanState, wan.gateway, data.monitor.rates[wan.iface], data.rates[wan.iface].orEmpty(),
                                recoveries.size, recoveries.sumOf { it.value } / 60, connectionType, address, wan.routingTable ?: "main")
                        }
                        if (snapshot.raw.unavailable.isNotEmpty()) item {
                            Text(stringResource(R.string.net_unavailable, snapshot.raw.unavailable.joinToString()))
                        }
                        item(key = "wan_discovery") { WanDiscoveryCard() }
                    }
                    1 -> items(snapshot.interfaces, key = { it.name }) { iface ->
                        InterfaceCard(iface, snapshot, data.monitor.rates[iface.name]?.let { "↓ ${rate(it.rxBps)}   ↑ ${rate(it.txBps)}" },
                            !state.busy && !data.stale, viewModel::setRole, viewModel::request, onOpenSwitching) { onOpenServices("HOTSPOT") }
                    }
                    2 -> {
                        item { MgtikButton(text = stringResource(R.string.net_open_hotspot), onClick = onOpenHotspot, style = MgtikButtonStyle.Secondary) }
                        hotspotItems(snapshot, !state.busy && !data.stale, viewModel::request) { onOpenServices("HOTSPOT") }
                    }
                    3 -> {
                        item { MgtikButton(text = stringResource(R.string.net_open_active), onClick = onOpenActiveUsers, style = MgtikButtonStyle.Secondary) }
                        lanItems(data.lan, devices, data.lanStale, lanQuery, { lanQuery = it }, lanFilter, { lanFilter = it },
                        !state.busy && !data.stale, viewModel::request, { renaming = it }, viewModel::forget,
                            onOpenHotspotUser, onOpenDeviceLogs) { onOpenServices("DHCP") }
                    }
                    4 -> {
                        item { MgtikButton(text = stringResource(R.string.net_open_logs), onClick = onOpenLogs, style = MgtikButtonStyle.Secondary) }
                        item {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                HistoryFilter.entries.forEach { f ->
                                    MgtikFilterChip(selected = f == historyFilter, onClick = { historyFilter = f }, label = stringResource(historyFilterText(f)))
                                }
                            }
                        }
                        val shown = history.filter { NetHistory.matches(it.kind, historyFilter) }
                        if (shown.isEmpty()) item { EmptyState(Icons.Default.History, stringResource(R.string.net_no_events)) }
                        // عنوان لكل يوم
                        shown.groupBy { dayOf(it.atMs) }.forEach { (day, events) ->
                            item(key = "day-$day") { Text(day, style = MaterialTheme.typography.titleSmall) }
                            items(events, key = { it.id }) { EventLine(it) }
                        }
                    }
                }
            }
        }
    }

    renaming?.let { entry -> RenameDeviceDialog(entry, onDismiss = { renaming = null }) { viewModel.rename(entry.device.mac, it); renaming = null } }

    state.confirm?.let { action ->
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.net_confirm_title)) },
            text = { Text(confirmText(action, data.monitor.last, data.monitor.wanStates)) },
            confirmButton = { MgtikButton(text = stringResource(R.string.net_apply), onClick = viewModel::confirm, style = MgtikButtonStyle.Text) },
            dismissButton = { MgtikButton(text = stringResource(R.string.net_cancel), onClick = viewModel::dismiss, style = MgtikButtonStyle.Text) }
        )
    }
    state.message?.let { message ->
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismiss,
            text = { Text(stringResource(message)) },
            confirmButton = { MgtikButton(text = stringResource(R.string.net_ok), onClick = viewModel::dismiss, style = MgtikButtonStyle.Text) }
        )
    }
}

private fun dayOf(ms: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).format(Date(ms))

private fun historyFilterText(f: HistoryFilter) = when (f) {
    HistoryFilter.ALL -> R.string.net_lan_all
    HistoryFilter.WAN -> R.string.net_hist_wan
    HistoryFilter.INTERFACES -> R.string.net_tab_interfaces
    HistoryFilter.DEVICES -> R.string.net_tab_devices
    HistoryFilter.CHECKS -> R.string.net_hist_checks
}

private fun severityRank(s: Severity) = when (s) {
    Severity.CRITICAL -> 2
    Severity.WARNING -> 1
    Severity.INFO -> 0
}


/** خلاصة الحالة في سطرين: المزودون العاملون والأجهزة المتصلة. */

private fun androidx.compose.foundation.lazy.LazyListScope.hotspotItems(
    snapshot: NetSnapshot, enabled: Boolean, onAction: (NetAction) -> Unit, onManageServer: () -> Unit
) {
    val servers = snapshot.interfaces.flatMap { it.hotspots }
    if (servers.isEmpty()) item { Text(stringResource(R.string.net_no_hotspot)) }
    items(servers, key = { it.id }) { server ->
        val excluded = WanPlanner.excludedFor(snapshot.raw.mangle, server.iface)
        val wans = (WanPlanner.balancedWans(snapshot, server.iface) + excluded).distinct()
        NetCard("${server.name} · ${server.iface}") {
            Text(stringResource(if (server.disabled) R.string.net_if_disabled else R.string.net_if_up))
            MgtikButton(text = stringResource(R.string.net_manage_server), onClick = onManageServer, style = MgtikButtonStyle.Text)
            if (wans.isEmpty()) Text(stringResource(R.string.net_refuse_no_balancer))
            else Text(stringResource(R.string.net_wans_for_users), style = MaterialTheme.typography.titleSmall)
            wans.forEach { wan ->
                SwitchLine(wan, wan !in excluded, enabled) { on ->
                    onAction(NetAction.SetExcluded(server.iface, if (on) excluded - wan else excluded + wan))
                }
            }
        }
    }
}

@Composable
private fun InterfaceCard(
    iface: NetInterface, snapshot: NetSnapshot, rateText: String?, enabled: Boolean,
    onRole: (String, IfRole?) -> Unit, onAction: (NetAction) -> Unit, onOpenSwitching: () -> Unit, onManageServer: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    NetCard("${iface.name} · ${iface.type}") {
        Text(stringResource(if (iface.disabled) R.string.net_if_disabled else if (iface.running) R.string.net_if_up else R.string.net_if_down))
        MgtikButton(text = stringResource(roleText(iface.role)) + if (iface.evidence.isEmpty()) "" else " (${iface.evidence.joinToString { it.name.lowercase() }})", onClick = { menu = true }, style = MgtikButtonStyle.Text)
        MgtikDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            MgtikDropdownMenuItem(text = { Text(stringResource(R.string.net_role_auto)) }, onClick = { menu = false; onRole(iface.name, null) })
            listOf(IfRole.WAN, IfRole.LAN).forEach { role ->
                MgtikDropdownMenuItem(text = { Text(stringResource(roleText(role))) }, onClick = { menu = false; onRole(iface.name, role) })
            }
        }
        iface.address?.let { Text(it) }
        iface.bridge?.let { Text(stringResource(R.string.net_in_bridge, it)) }
        rateText?.let { Text(it) }
        if (iface.name in snapshot.managementInterfaces) Text(stringResource(R.string.net_mgmt_path), color = MaterialTheme.colorScheme.primary)
        if (iface.hotspots.isNotEmpty()) MgtikButton(text = "Hotspot ${iface.hotspots.joinToString { it.name }} · " + stringResource(R.string.net_manage_server), onClick = onManageServer, style = MgtikButtonStyle.Text)
        // منافذ Ethernet يملكها مركز السويتشات (تعطيل بتراجع تلقائي، وعدادات الأخطاء). هنا الواجهات المنطقية فقط.
        if (iface.type == "ether") {
            MgtikButton(text = stringResource(R.string.ctr_open_switching), onClick = onOpenSwitching, style = MgtikButtonStyle.Text)
        } else {
            Text(stringResource(R.string.net_counters, iface.errors, iface.drops, iface.linkDowns))
            MgtikButton(text = stringResource(if (iface.disabled) R.string.net_if_enable else R.string.net_if_disable), enabled = enabled, onClick = { onAction(NetAction.SetInterface(iface, !iface.disabled)) }, style = MgtikButtonStyle.Secondary)
        }
    }
}

@Composable
internal fun NetCard(title: String, content: @Composable () -> Unit) {
    SectionCard(title) { content() }
}

@Composable
private fun SwitchLine(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun EventLine(event: NetEventEntity) {
    val what = when (event.kind) {
        NetEventKind.LINK_DOWN.name -> stringResource(R.string.net_if_down)
        NetEventKind.LINK_UP.name -> stringResource(R.string.net_if_up)
        NetEventKind.FLAPPED.name -> stringResource(R.string.net_ev_flap, event.value)
        NetEventKind.ERRORS_RISING.name -> stringResource(R.string.net_ev_errors, event.value)
        NetEventKind.DISABLED.name -> stringResource(R.string.net_if_disabled)
        NetEventKind.ENABLED.name -> stringResource(R.string.net_ev_enabled)
        NetEventKind.WAN_STATE.name ->
            stringResource(wanStateText(WanState.entries.firstOrNull { it.name == event.state } ?: WanState.UNVERIFIED))
        NetworkEngine.DEVICE_NEW -> stringResource(R.string.net_ev_device_new, event.state.orEmpty())
        NetworkEngine.DEVICE_IP -> stringResource(R.string.net_ev_device_ip, event.state.orEmpty())
        NetworkEngine.LAN_ACTION -> stringResource(
            when (event.state) {
                LeaseOp.BLOCK.name -> R.string.net_lan_block
                LeaseOp.UNBLOCK.name -> R.string.net_lan_unblock
                "COOKIE_REMOVED" -> R.string.net_forget_login
                else -> R.string.net_lan_static
            }
        )
        NetworkEngine.EXT_IP -> stringResource(R.string.net_chk_event_ip)
        NetworkEngine.DNS_FAIL -> stringResource(R.string.net_chk_dns_fail)
        NetworkEngine.SPEED_TEST -> stringResource(R.string.net_chk_event_speed, String.format(java.util.Locale.ENGLISH, "%.1f", event.value / 1000.0))
        NetworkEngine.AUTO_HEAL -> stringResource(R.string.net_ev_auto, event.state.orEmpty().ifEmpty { "—" })
        else -> event.kind
    }
    val tone = when (event.kind) {
        NetEventKind.WAN_STATE.name -> when {
            event.state == WanState.ONLINE.name -> Tone.GOOD
            WanState.entries.any { it.name == event.state && NetAdvisor.isDown(it) } -> Tone.BAD
            else -> Tone.OFF
        }
        NetworkEngine.DNS_FAIL -> Tone.BAD
        NetEventKind.LINK_DOWN.name, NetEventKind.FLAPPED.name, NetEventKind.ERRORS_RISING.name, NetworkEngine.AUTO_HEAL -> Tone.WARN
        NetEventKind.LINK_UP.name -> Tone.GOOD
        else -> Tone.NEUTRAL
    }
    TimelineItem(
        time = SimpleDateFormat("HH:mm:ss", Locale.ENGLISH).format(Date(event.atMs)),
        title = what,
        detail = event.subject.takeIf { it != "?" }.orEmpty(),
        tone = tone
    )
}

@Composable
private fun FindingCard(finding: Finding, enabled: Boolean, onAction: (NetAction) -> Unit, onManageServer: () -> Unit) {
    val title = when (finding.severity) {
        Severity.CRITICAL -> R.string.net_sev_critical
        Severity.WARNING -> R.string.net_sev_warning
        Severity.INFO -> R.string.net_sev_info
    }
    val text = when (finding.code) {
        FindingCode.FAILOVER_STUCK -> stringResource(R.string.net_f_failover, finding.subject)
        FindingCode.DEAD_WAN_IN_BALANCE -> stringResource(R.string.net_f_dead, finding.subject)
        FindingCode.PINNED_TO_DOWN_WAN -> stringResource(R.string.net_f_pinned, finding.subject)
        FindingCode.HOTSPOT_OFF_OPEN -> stringResource(R.string.net_f_hotspot_off, finding.subject)
        FindingCode.IMBALANCE -> stringResource(R.string.net_f_imbalance, finding.subject, finding.value)
        FindingCode.WAN_NO_NAT -> stringResource(R.string.net_f_nat, finding.subject)
        FindingCode.FASTTRACK_WITH_BALANCER -> stringResource(R.string.net_warn_fasttrack)
        FindingCode.POOL_NEAR_FULL -> stringResource(R.string.net_f_pool, finding.subject, finding.value)
        FindingCode.IP_CONFLICT -> stringResource(R.string.net_f_conflict, finding.subject)
        FindingCode.FLAPPING -> stringResource(R.string.net_f_flap, finding.subject, finding.value)
        FindingCode.ERRORS -> stringResource(R.string.net_f_errors, finding.subject, finding.value)
        FindingCode.NO_DNS -> stringResource(R.string.net_f_dns)
    }
    val tone = when (finding.severity) {
        Severity.CRITICAL -> Tone.BAD
        Severity.WARNING -> Tone.WARN
        Severity.INFO -> Tone.NEUTRAL
    }
    SectionCard(text, status = stringResource(title), tone = tone, accent = true) {
        finding.fix?.let { fix ->
            when (fix) {
                is Fix.SetExcluded -> MgtikButton(text = stringResource(R.string.net_fix), enabled = enabled, onClick = { onAction(NetAction.SetExcluded(fix.hotspotIface, fix.excluded)) }, style = MgtikButtonStyle.Secondary)
                is Fix.EnableHotspot -> MgtikButton(text = stringResource(R.string.net_manage_server), onClick = onManageServer, style = MgtikButtonStyle.Secondary)
            }
        }
    }
}

@Composable
private fun Sparkline(values: List<IfRate>) {
    if (values.size < 2) return
    val down = MaterialTheme.colorScheme.primary
    val up = MaterialTheme.colorScheme.tertiary
    val max = values.maxOf { maxOf(it.rxBps, it.txBps) }.coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().height(72.dp)) {
        val step = size.width / (values.size - 1)
        fun y(v: Long) = size.height * (1f - v.toFloat() / max)
        for (i in 1 until values.size) {
            drawLine(down, Offset(step * (i - 1), y(values[i - 1].rxBps)), Offset(step * i, y(values[i].rxBps)), strokeWidth = 4f)
            drawLine(up, Offset(step * (i - 1), y(values[i - 1].txBps)), Offset(step * i, y(values[i].txBps)), strokeWidth = 3f)
        }
    }
}

@Composable
private fun WanCard(
    name: String, state: WanState, gateway: String?, now: IfRate?, samples: List<IfRate>,
    outages: Int, outageMinutes: Long, connectionType: String, address: String?, routingTable: String
) {
    val tone = when {
        NetAdvisor.isDown(state) -> Tone.BAD
        state == WanState.ONLINE -> Tone.GOOD
        else -> Tone.OFF
    }
    SectionCard(name, icon = Icons.Default.Public, status = stringResource(wanStateText(state)), tone = tone, accent = true) {
        MetricRow(listOf(
            Metric("↓ " + stringResource(R.string.ui_download), now?.let { rate(it.rxBps) } ?: "—"),
            Metric("↑ " + stringResource(R.string.ui_upload), now?.let { rate(it.txBps) } ?: "—")
        ))
        Sparkline(samples)
        samples.maxOfOrNull { it.rxBps }?.let { InfoRow(stringResource(R.string.ui_peak), rate(it)) }
        InfoRow(stringResource(R.string.net_wan_type), connectionType)
        address?.let { InfoRow(stringResource(R.string.net_wan_address), it) }
        gateway?.let { InfoRow(stringResource(R.string.ui_gateway), it) }
        InfoRow(stringResource(R.string.net_wan_route), routingTable)
        if (outages > 0) StatusPill(stringResource(R.string.net_outages, outages, outageMinutes), Tone.WARN)
    }
}

@Composable
private fun confirmText(action: NetAction, snapshot: NetSnapshot?, states: Map<String, WanState>): String = when (action) {
    is NetAction.SetInterface -> {
        val base = stringResource(if (action.disable) R.string.net_confirm_if_off else R.string.net_confirm_if_on, action.iface.name)
        val last = action.disable && snapshot != null && NetSafety.cutsLastInternet(snapshot, states, action.iface.name)
        if (last) stringResource(R.string.net_warn_last_wan) + "\n\n" + base else base
    }
    is NetAction.ForgetLogin -> stringResource(R.string.net_confirm_cookie, action.entry.title)
    is NetAction.Lease -> stringResource(
        when (action.op) {
            LeaseOp.MAKE_STATIC -> R.string.net_lan_confirm_static
            LeaseOp.BLOCK -> R.string.net_lan_confirm_block
            LeaseOp.UNBLOCK -> R.string.net_lan_confirm_unblock
        }, action.entry.title
    )
    is NetAction.SetExcluded -> {
        val base = if (action.excluded.isEmpty()) stringResource(R.string.net_confirm_wan_restore, action.hotspotIface)
        else stringResource(R.string.net_confirm_wan, action.hotspotIface, action.excluded.joinToString())
        val fasttrack = snapshot?.raw?.fasttrack?.any { it["disabled"] != "true" } == true
        if (fasttrack) base + "\n\n" + stringResource(R.string.net_warn_fasttrack) else base
    }
}

private fun roleText(role: IfRole) = when (role) {
    IfRole.WAN -> R.string.net_role_wan
    IfRole.WAN_CARRIER -> R.string.net_role_carrier
    IfRole.LAN -> R.string.net_role_lan
    IfRole.LAN_PORT -> R.string.net_role_lan_port
    IfRole.UNKNOWN -> R.string.net_role_unknown
}

internal fun wanStateText(state: WanState) = when (state) {
    WanState.DISABLED -> R.string.net_if_disabled
    WanState.LINK_DOWN -> R.string.net_if_down
    WanState.NO_ADDRESS -> R.string.net_wan_no_address
    WanState.GATEWAY_DOWN -> R.string.net_wan_gateway_down
    WanState.NO_INTERNET -> R.string.net_wan_no_internet
    WanState.ONLINE -> R.string.net_wan_online
    WanState.UNVERIFIED -> R.string.net_wan_unverified
}

private fun clock(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.ENGLISH).format(Date(ms))

private fun rate(bps: Long): String =
    if (bps >= 1_000_000) String.format(Locale.ENGLISH, "%.1f Mbps", bps / 1e6) else "${bps / 1000} kbps"

private const val NET_DISCOVERY = "discovery"
private const val NET_SWITCHING = "switching"

private fun netSectionTitle(section: Int) = when (section) {
    0 -> R.string.ctr_wan
    1 -> R.string.ctr_ifaces
    2 -> R.string.net_tab_hotspot
    3 -> R.string.ctr_devices
    4 -> R.string.ctr_history
    5 -> R.string.ctr_alerts
    6 -> R.string.spt_title
    7 -> R.string.net_smart
    else -> R.string.net_title
}

/** البطاقات اليومية. اللون التحذيري للأعطال الحرجة فقط. */
private fun netMainCards(
    snapshot: NetSnapshot?, wanStates: Map<String, WanState>, findings: List<Finding>,
    online: Int, knownDevices: Int, deviceDataAvailable: Boolean, context: android.content.Context
): List<CenterCard> {
    val wans = snapshot?.wans.orEmpty()
    val up = wans.count { wanStates[it.iface] == WanState.ONLINE }
    val down = wans.count { NetAdvisor.isDown(wanStates[it.iface]) }
    val critical = findings.count { it.severity == Severity.CRITICAL }
    val warning = findings.count { it.severity == Severity.WARNING }
    val activeHotspots = snapshot?.interfaces.orEmpty().flatMap { it.hotspots }.count { !it.disabled }
    fun tone(bad: Boolean) = if (bad) CenterTone.DANGER else CenterTone.NORMAL
    return listOf(
        CenterCard(R.string.ctr_alerts, R.string.ctr_alerts_d, Icons.Default.NotificationsActive, "5",
            metric = snapshot?.let { findings.size.toString() },
            status = snapshot?.let { context.getString(R.string.net_card_alerts_status, critical, warning) },
            tone = tone(critical > 0)),
        CenterCard(R.string.ctr_wan, R.string.ctr_wan_d, Icons.Default.Public, "0",
            metric = snapshot?.let { "$up / " + wans.size },
            status = snapshot?.let { context.getString(R.string.net_card_wan_status, down, (wans.size - up - down).coerceAtLeast(0)) },
            tone = tone(down > 0)),
        CenterCard(R.string.ctr_devices, R.string.ctr_devices_d, Icons.Default.Devices, "3",
            metric = snapshot?.takeIf { deviceDataAvailable }?.let { online.toString() },
            status = snapshot?.takeIf { deviceDataAvailable }?.let { context.getString(R.string.net_card_devices_status, online, (knownDevices - online).coerceAtLeast(0)) }),
        CenterCard(R.string.net_tab_hotspot, R.string.ctr_hotspot_d, Icons.Default.Wifi, "2",
            metric = snapshot?.let { activeHotspots.toString() },
            status = snapshot?.let { context.getString(R.string.net_card_hotspot_status) }),
        CenterCard(R.string.spt_title, R.string.spt_desc, Icons.Default.Speed, "6")
    )
}

private fun netMoreCards(snapshot: NetSnapshot?, events: Int): List<CenterCard> {
    fun entry(key: String) = ps.mgtik.hotspot.ui.navigation.NavigationCatalog.network.first { it.key == key }
    val switches = entry("switches")
    val interfaces = entry("interfaces")
    val services = entry("services")
    val queues = entry("queues")
    return listOf(
        CenterCard(switches.titleRes, R.string.ctr_switching_d, switches.icon, switches.route),
        CenterCard(interfaces.titleRes, R.string.ctr_ifaces_d, interfaces.icon, interfaces.route, metric = snapshot?.interfaces?.size?.toString()),
        CenterCard(services.titleRes, R.string.ctr_settings_d, services.icon, services.route),
        CenterCard(queues.titleRes, R.string.ctr_settings_d, queues.icon, queues.route),
        CenterCard(R.string.ctr_history, R.string.ctr_history_d, Icons.Default.History, "4", metric = events.takeIf { it > 0 }?.toString()),
        CenterCard(R.string.ctr_discovery, R.string.ctr_discovery_d, Icons.Default.Hub, NET_DISCOVERY),
        CenterCard(R.string.net_smart, R.string.ctr_settings_d, Icons.Default.Settings, "7")
    )
}

private fun hasInternet(context: android.content.Context): Boolean {
    val manager = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
    return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
}