package ps.mgtik.hotspot.ui.screens.discovery

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.DiscoveryLiveViewModel

private enum class DiscoveryTab(val label: Int) {
    REGISTRY(R.string.nd_tab_registry), HOME(R.string.nd_tab_home), DEVICES(R.string.nd_tab_devices), VENDORS(R.string.nd_tab_vendors), MAP(R.string.nd_tab_map)
}

/**
 * Smart Network Discovery — وجهة تنقل واحدة بخمسة تبويبات + ملف الجهاز + الإعدادات + المختبر كطبقات داخلية.
 * **كل ما يُعرض حقيقي**: من Room (نتائج الاكتشاف والمراقبة المحفوظة) ومن جولات الاكتشاف الفعلية؛ لا بيانات تجريبية.
 * حالات الشاشة (تحميل/فارغ/عدم اتصال/جزئي/خطأ) تُشتق من الواقع في [DiscoveryLiveViewModel].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartDiscoveryScreen(onBack: () -> Unit, initialDeviceKey: String? = null, onOpenDiagnostics: () -> Unit = {}, vm: DiscoveryLiveViewModel = hiltViewModel()) {
    val live by vm.ui.collectAsState()
    val activeScan by vm.activeScan.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openDeviceId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showLab by rememberSaveable { mutableStateOf(false) }
    var explorerFilter by rememberSaveable { mutableStateOf(QuickFilter.ALL) }
    var menu by rememberSaveable { mutableStateOf(false) }
    val all = live.devices
    val devices = all.filter { it.id != DiscoveryLiveMapper.ROUTER_ID }
    val device = devices.firstOrNull { it.id == openDeviceId }
    // فتح بطاقة جهاز من إشعار: مرة واحدة حين يظهر الجهاز في القائمة الحيّة
    var deepLinkHandled by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(initialDeviceKey, devices.map { it.id }) {
        if (!deepLinkHandled && initialDeviceKey != null && devices.any { it.id == initialDeviceKey }) { openDeviceId = initialDeviceKey; deepLinkHandled = true }
    }

    // الرجوع: ملف الجهاز ← المختبر ← الإعدادات ← الخروج
    BackHandler(enabled = openDeviceId != null || showSettings || showLab) { if (openDeviceId != null) openDeviceId = null else if (showLab) showLab = false else showSettings = false }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = {
                    Column {
                        Text(if (showLab) stringResource(R.string.nd_lab_title) else if (showSettings) stringResource(R.string.nd_settings_title) else device?.displayName ?: stringResource(R.string.nd_title))
                        if (device == null && !showSettings && !showLab) Text(stringResource(R.string.nd_subtitle), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (openDeviceId != null) openDeviceId = null else if (showLab) showLab = false else if (showSettings) showSettings = false else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back))
                    }
                },
                actions = {
                    if (!showSettings && !showLab && device == null) IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, stringResource(R.string.nd_settings_title)) }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.nd_more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.nd_lab_title)) }, onClick = { showLab = true; menu = false })
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            when {
                showLab -> DiscoveryLabScreen()
                showSettings -> DiscoverySettingsScreen()
                device != null -> DeviceProfileScreen(
                    device, offline = live.state == ScreenState.OFFLINE,
                    onRetryIdentify = { vm.retryDevice(device.id) },
                    onOpenAdmin = { vm.adminUrl(device.id) { url -> runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } },
                    onSaveLocal = { n, k, note, done -> vm.saveLocal(device.id, n, k, note, done) },
                    onConfirmSuggestion = { suggestion, name, note, done -> vm.adoptSuggestion(device.id, suggestion, name, note, done) },
                    onRegisterAndMonitor = { name, kind, note, done -> vm.registerAndMonitor(device.id, name, kind, note, done) },
                    excluded = device.mac != null && device.mac in live.excluded, onToggleExclude = { device.mac?.let(vm::toggleExclude) }, onOpenDiagnostics = onOpenDiagnostics
                )
                else -> {
                    TabRow(selectedTabIndex = tab) {
                        DiscoveryTab.entries.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(t.label)) }) }
                    }
                    when (DiscoveryTab.entries[tab.coerceIn(0, DiscoveryTab.entries.lastIndex)]) {
                        DiscoveryTab.REGISTRY -> NetworkRegistryScreen()
                        DiscoveryTab.HOME -> DiscoveryHomeScreen(
                            live.state, devices, live.interfaces, live.run, activeScan = activeScan, onStart = vm::start, onCancel = vm::cancel,
                            onStartActiveScan = vm::startActiveScan, onCancelActiveScan = vm::cancel,
                            onOpenExplorer = { explorerFilter = it; tab = 2 }, onOpenDevice = { openDeviceId = it }, sourceHealth = live.sourceHealth, protocolHealth = live.protocolHealth, onRetry = vm::retryLoad
                        )
                        DiscoveryTab.DEVICES -> DeviceExplorerScreen(live.state, devices, explorerFilter, onOpenDevice = { openDeviceId = it }, onRetry = vm::retryLoad)
                        DiscoveryTab.VENDORS -> MacVendorScreen(
                            state = live.state, records = live.vendors, ouiSource = live.ouiSource,
                            ouiUpdatedAt = live.ouiUpdatedAt, updating = live.ouiUpdating, updateMessage = live.ouiUpdateMessage,
                            onUpdate = vm::updateOui, onRetry = vm::retryLoad
                        )
                        DiscoveryTab.MAP -> TopologyScreen(live.state, all, onOpenDevice = { if (it != DiscoveryLiveMapper.ROUTER_ID) openDeviceId = it }, onRetry = vm::retryLoad)
                    }
                }
            }
        }
    }
}