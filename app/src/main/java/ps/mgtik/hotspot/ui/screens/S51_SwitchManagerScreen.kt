package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.Alignment
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import ps.mgtik.hotspot.ui.components.center.EmptyState
import ps.mgtik.hotspot.ui.components.center.InfoRow
import ps.mgtik.hotspot.ui.components.center.Metric
import ps.mgtik.hotspot.ui.components.center.MetricRow
import ps.mgtik.hotspot.ui.components.center.SectionCard
import ps.mgtik.hotspot.ui.components.center.StatusPill
import ps.mgtik.hotspot.ui.components.center.TimelineItem
import ps.mgtik.hotspot.ui.components.center.Tone
import ps.mgtik.hotspot.ui.components.center.color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Spacer
import ps.mgtik.hotspot.ui.screens.modules.CenterBanner
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterGroup
import ps.mgtik.hotspot.ui.screens.modules.CenterHomeScreen
import ps.mgtik.hotspot.ui.screens.modules.CenterTone
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Troubleshoot
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Sensors
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.TextButton
import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.local.entity.SwitchEventEntity
import ps.mgtik.hotspot.data.local.entity.SwitchPortDocHistoryEntity
import ps.mgtik.hotspot.data.switching.SwitchControl
import ps.mgtik.hotspot.domain.switching.PortControl
import ps.mgtik.hotspot.domain.switching.PortDoc
import ps.mgtik.hotspot.domain.switching.Diagnosis
import ps.mgtik.hotspot.domain.switching.Signal
import ps.mgtik.hotspot.domain.switching.SwitchDiagnostics
import ps.mgtik.hotspot.domain.switching.AlertCode
import ps.mgtik.hotspot.domain.switching.Capability
import ps.mgtik.hotspot.domain.switching.CapabilityStatus
import ps.mgtik.hotspot.domain.switching.Confidence
import ps.mgtik.hotspot.domain.switching.MacEntry
import ps.mgtik.hotspot.domain.switching.SwitchAlert
import ps.mgtik.hotspot.domain.switching.SwitchAnalyzer
import ps.mgtik.hotspot.domain.switching.SwitchHealth
import ps.mgtik.hotspot.domain.switching.SwitchPort
import ps.mgtik.hotspot.domain.switching.SwitchSnapshot
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.ChangeKind
import ps.mgtik.hotspot.ui.viewmodel.ChangeResult
import ps.mgtik.hotspot.ui.viewmodel.PendingChange
import ps.mgtik.hotspot.ui.viewmodel.SwitchManagerViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun S51_SwitchManagerScreen(
    onBack: () -> Unit,
    onOpenRouting: () -> Unit = {},
    onOpenBridgeVlan: () -> Unit = {},
    viewModel: SwitchManagerViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    // -1 = لوحة البطاقات
    var tab by rememberSaveable { mutableIntStateOf(-1) }
    var search by rememberSaveable { mutableStateOf("") }
    val docs by viewModel.docs.collectAsState()
    val docHistory by viewModel.docHistory.collectAsState()
    val events by viewModel.events.collectAsState()
    var editing by remember { mutableStateOf<PortDoc?>(null) }
    var selectedPort by rememberSaveable { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.monitorLoop() } }

    BackHandler(enabled = tab >= 0) { tab = -1 }

    if (tab < 0) {
        val snapshot = state.snapshot
        val device = snapshot?.let { listOfNotNull(it.board, it.version).joinToString(" · ") }
        val time = snapshot?.let { SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(it.atMs)) }
        val banner = if (time == null) state.error ?: stringResource(R.string.net_no_data)
        else stringResource(if (state.stale) R.string.net_stale else R.string.net_live, time)
        CenterHomeScreen(
            title = R.string.more_switching,
            main = swMainCards(snapshot, state.alerts),
            more = listOf(CenterGroup(R.string.ctr_more, swMoreCards(events.size))),
            onOpen = { section ->
                when (section.toInt()) {
                    9 -> onOpenRouting()
                    10 -> onOpenBridgeVlan()
                    else -> tab = section.toInt()
                }
            },
            onBack = onBack,
            banner = {
                CenterBanner(banner) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        device?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)) }
                        TextButton(onClick = viewModel::refresh, enabled = !state.loading) {
                            if (state.loading) MgtikSpinner(Modifier.size(16.dp), strokeWidth = 2.dp)
                            else Text(stringResource(R.string.net_refresh))
                        }
                    }
                }
            }
        )
        return
    }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(swSectionTitle(tab))) },
            navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.umdb_back), onClick = { tab = -1 }) },
            actions = {
                if (state.loading) MgtikSpinner()
                else MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = stringResource(R.string.net_refresh), onClick = viewModel::refresh)
            }
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val snapshot = state.snapshot
            snapshot?.let {
                val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(it.atMs))
                Text(
                    stringResource(if (state.stale) R.string.net_stale else R.string.net_live, time),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium
                )
            }
            state.error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
            if (tab in setOf(1, 2, 3, 4, 5, 6, 7, 8)) ps.mgtik.hotspot.ui.designsystem.MgtikSearchField(
                query = search,
                onQueryChange = { search = it },
                placeholder = stringResource(R.string.sw_search),
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // التوثيق والسجل من القاعدة المحلية: متاحان دون اتصال
                if (tab == 5) documentation(snapshot, docs, docHistory, search) { editing = it }
                if (tab == 6) eventLog(events, search)
                if (tab == 7) diagnostics(diagnoses(snapshot, state.alerts, events), search) { clipboard.setText(AnnotatedString(it)) }
                if (tab == 8 && snapshot != null) discovery(snapshot, search)
                if (snapshot == null || tab >= 5) return@LazyColumn
                when (tab) {
                    0 -> overview(snapshot, state.alerts)
                    1 -> {
                        // الاختيار الافتراضي: أول منفذ فيه أخطاء، ثم أول منفذ متصل
                        val visiblePorts = snapshot.ports.filter { port ->
                            search.isBlank() || listOfNotNull(port.name, port.comment, port.bridge, port.neighbor)
                                .any { it.contains(search.trim(), ignoreCase = true) }
                        }
                        val selected = visiblePorts.firstOrNull { it.name == selectedPort }
                            ?: visiblePorts.firstOrNull { portTone(it) == Tone.WARN }
                            ?: visiblePorts.firstOrNull { it.linkUp == true } ?: visiblePorts.firstOrNull()
                        item(key = "map") { PortMap(visiblePorts, selected?.name) { selectedPort = it } }
                        selected?.let { port ->
                            // لا أزرار تعديل على قراءة قديمة
                            val canChange = !state.stale && !state.busy
                            item(key = "detail-${port.name}") {
                                PortDetail(port, snapshot.macs, docs[port.name], canChange, { viewModel.requestChange(port, it) }) {
                                    editing = docs[port.name] ?: PortDoc(port.name)
                                }
                            }
                        }
                    }
                    2 -> devices(snapshot, search)
                    3 -> vlans(snapshot, search)
                    4 -> stp(snapshot, search)
                    else -> stp(snapshot, search)
                }
            }
        }
    }
    editing?.let { doc ->
        DocDialog(
            initial = doc,
            saving = state.docSaving,
            error = state.docSaveError,
            onDismiss = { if (!state.docSaving) editing = null },
            onSave = { value -> viewModel.saveDoc(value) { saved -> if (saved) editing = null } }
        )
    }
    state.pending?.let { ChangeDialog(it, onDismiss = viewModel::cancelChange, onConfirm = viewModel::confirmChange) }
    state.result?.let { ResultDialog(it, viewModel::dismissResult) }
}

private fun LazyListScope.documentation(
    snapshot: SwitchSnapshot?, docs: Map<String, PortDoc>, history: List<SwitchPortDocHistoryEntity>,
    search: String, onEdit: (PortDoc) -> Unit
) {
    // منافذ القراءة الحالية + ما وُثّق سابقاً ولو لم يعد ظاهراً
    val query = search.trim()
    val ports = (snapshot?.ports?.map { it.name }.orEmpty() + docs.keys).distinct().filter { name ->
        val doc = docs[name]
        query.isEmpty() || listOfNotNull(name, doc?.label, doc?.location, doc?.deviceName, doc?.deviceType,
            doc?.mac, doc?.ip, doc?.vlan, doc?.cable, doc?.notes).any { it.contains(query, ignoreCase = true) }
    }
    if (ports.isEmpty()) item { Text(stringResource(R.string.sw_no_docs)) }
    items(ports, key = { it }) { name ->
        val doc = docs[name]
        SwCard(listOfNotNull(name, doc?.label?.ifEmpty { null }).joinToString(" → "), onClick = { onEdit(doc ?: PortDoc(name)) }) {
            if (doc == null) Text(stringResource(R.string.sw_not_documented))
            else {
                Text(stringResource(R.string.sw_manual_data, stamp(doc.updatedAt)), style = MaterialTheme.typography.labelMedium)
                PortDoc.Field.entries.filter { it != PortDoc.Field.LABEL && doc.value(it).isNotEmpty() }
                    .forEach { Text("${stringResource(fieldText(it))}: ${doc.value(it)}") }
            }
        }
    }
    val filteredHistory = history.filter { entry ->
        query.isEmpty() || listOf(entry.port, entry.changes).any { it.contains(query, ignoreCase = true) }
    }
    if (filteredHistory.isNotEmpty()) item { Text(stringResource(R.string.sw_doc_history), style = MaterialTheme.typography.titleMedium) }
    items(filteredHistory, key = { "h${it.id}" }) { entry ->
        SwCard("${entry.port} · ${stamp(entry.at)}") {
            entry.changes.lines().forEach { line ->
                val field = PortDoc.Field.entries.firstOrNull { line.startsWith("${it.name}:") }
                Text(if (field == null) line else "${stringResource(fieldText(field))}:${line.substringAfter(':')}")
            }
        }
    }
}

private fun LazyListScope.eventLog(events: List<SwitchEventEntity>, search: String) {
    val filtered = events.filter { event ->
        search.isBlank() || listOf(event.code, event.subject, event.detail).any { it.contains(search.trim(), ignoreCase = true) }
    }
    if (filtered.isEmpty()) item { EmptyState(Icons.Default.History, stringResource(R.string.sw_no_events)) }
    items(filtered, key = { it.id }) { event ->
        val code = AlertCode.entries.firstOrNull { it.name == event.code }
        val change = ChangeKind.entries.firstOrNull { "CHANGE_${it.name}" == event.code }
        TimelineItem(
            time = stamp(event.at).replace(" ", "\n"),
            title = code?.let { stringResource(alertText(it)) } ?: change?.let { stringResource(changeText(it)) } ?: event.code,
            detail = listOf(event.subject, event.detail).filter { it.isNotEmpty() }.joinToString(" · "),
            tone = when (event.confidence) { "CONFIRMED" -> Tone.BAD; "SUSPECTED" -> Tone.WARN; else -> Tone.NEUTRAL }
        )
    }
}

private fun diagnoses(snapshot: SwitchSnapshot?, alerts: List<SwitchAlert>, events: List<SwitchEventEntity>): List<Diagnosis> {
    val stored = events.mapNotNull { e ->
        val code = AlertCode.entries.firstOrNull { it.name == e.code } ?: return@mapNotNull null
        val confidence = Confidence.entries.firstOrNull { it.name == e.confidence } ?: return@mapNotNull null
        Signal(code, confidence, e.subject, e.detail, e.at)
    }
    // الحالات القائمة غير المحفوظة كأحداث (سرعة منخفضة، بلا تسريع)
    val current = if (snapshot == null) emptyList() else alerts
        .filter { it.code == AlertCode.LOW_SPEED || it.code == AlertCode.VLAN_NO_HW_OFFLOAD }
        .map { Signal(it.code, it.confidence, it.subject, it.detail, snapshot.atMs) }
    return SwitchDiagnostics.diagnose(stored + current, snapshot?.ports?.map { it.name }?.toSet().orEmpty(), System.currentTimeMillis())
}

private fun LazyListScope.diagnostics(list: List<Diagnosis>, search: String, onCopy: (String) -> Unit) {
    val filtered = list.filter { d ->
        search.isBlank() || listOf(d.code.name, d.subject, d.port.orEmpty(), d.evidence.joinToString(" "))
            .any { it.contains(search.trim(), ignoreCase = true) }
    }
    if (filtered.isEmpty()) item { Text(stringResource(R.string.sw_no_problems)) }
    items(filtered, key = { "${it.code}|${it.subject}" }) { d ->
        SwCard(stringResource(alertText(d.code))) {
            Text(listOfNotNull(d.subject, d.port?.takeIf { it != d.subject }).joinToString(" · "))
            Text(stringResource(confidenceText(d.confidence)), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.sw_occurrences, d.occurrences, stamp(d.lastAtMs)))
            if (d.evidence.isNotEmpty()) Text("${stringResource(R.string.sw_evidence)}: ${d.evidence.joinToString(" | ")}")
            val (cause, action) = adviceText(d.code)
            Text("${stringResource(R.string.sw_likely_cause)}: ${stringResource(cause)}")
            Text("${stringResource(R.string.sw_suggested_action)}: ${stringResource(action)}")
            d.commands.forEach { command ->
                Text(command, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { onCopy(command) }) { Text(stringResource(R.string.sw_copy_command)) }
            }
        }
    }
}

private fun LazyListScope.discovery(snapshot: SwitchSnapshot, search: String) {
    item { Text(stringResource(R.string.sw_discovery_note), style = MaterialTheme.typography.bodySmall) }
    val neighbors = snapshot.neighbors.filter { device ->
        search.isBlank() || listOfNotNull(device.title, device.platform, device.board, device.version, device.address, device.mac, device.port)
            .any { it.contains(search.trim(), ignoreCase = true) }
    }
    if (neighbors.isEmpty()) item {
        Text(stringResource(statusText(snapshot.capabilities[Capability.NEIGHBORS] ?: CapabilityStatus.UNKNOWN)))
    }
    items(neighbors, key = { "${it.mac ?: it.title}|${it.port}" }) { device ->
        SwCard(device.title) {
            Text(stringResource(if (device.isMikroTik) R.string.sw_dev_mikrotik else R.string.sw_dev_other))
            listOfNotNull(device.platform, device.board, device.version).joinToString(" · ").ifEmpty { null }?.let { Text(it) }
            device.address?.let { Text(it) }
            device.mac?.let { Text(it) }
            Text(stringResource(R.string.sw_seen_on, device.port))
            Text("${stringResource(R.string.sw_discovered_by)}: ${device.discoveredBy ?: stringResource(R.string.sw_unavailable)}")
        }
    }
}

private fun adviceText(code: AlertCode): Pair<Int, Int> = when (code) {
    AlertCode.LOOP_PROTECT_TRIGGERED -> R.string.sw_cause_loop to R.string.sw_action_loop
    AlertCode.LINK_FLAPPING -> R.string.sw_cause_flapping to R.string.sw_action_cable
    AlertCode.ERRORS_RISING -> R.string.sw_cause_errors to R.string.sw_action_cable
    AlertCode.SPEED_DROPPED, AlertCode.LOW_SPEED -> R.string.sw_cause_speed to R.string.sw_action_speed
    AlertCode.MAC_MOVED -> R.string.sw_cause_mac_moved to R.string.sw_action_mac_moved
    AlertCode.MAC_NEW -> R.string.sw_cause_mac_new to R.string.sw_action_mac_new
    AlertCode.ROOT_CHANGED -> R.string.sw_cause_root to R.string.sw_action_stp
    AlertCode.TOPOLOGY_CHANGED -> R.string.sw_cause_topology to R.string.sw_action_stp
    AlertCode.VLAN_NO_HW_OFFLOAD -> R.string.sw_cause_no_offload to R.string.sw_action_no_offload
}

@Composable
private fun ChangeDialog(pending: PendingChange, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var comment by remember(pending.port.name, pending.kind) { mutableStateOf(pending.port.comment.orEmpty()) }
    val check = pending.check
    // التعطيل لا يُعرض تأكيده إلا بعد فحص يثبت أن المنفذ خارج مسار الإدارة
    val allowed = pending.kind != ChangeKind.DISABLE || (check != null && check.pathKnown && !check.isManagement)
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${stringResource(changeText(pending.kind))} · ${pending.port.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (pending.kind) {
                    ChangeKind.COMMENT -> {
                        ps.mgtik.hotspot.ui.designsystem.MgtikTextField(value = comment, onValueChange = { comment = it }, label = stringResource(R.string.sw_comment), singleLine = false, minLines = 2)
                        Text(stringResource(R.string.sw_comment_note), style = MaterialTheme.typography.bodySmall)
                    }
                    ChangeKind.ENABLE -> Text(stringResource(R.string.sw_enable_warning))
                    ChangeKind.DISABLE -> when {
                        check == null -> MgtikSpinner()
                        !check.pathKnown -> Text(stringResource(R.string.sw_refuse_path_unknown), color = MaterialTheme.colorScheme.error)
                        check.isManagement -> Text(stringResource(R.string.sw_refuse_management), color = MaterialTheme.colorScheme.error)
                        else -> {
                            Text(stringResource(R.string.sw_disable_warning))
                            check.risks.forEach { Text("• ${stringResource(riskText(it))}", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
                if (pending.kind != ChangeKind.COMMENT && allowed) {
                    Text(stringResource(R.string.sw_guard_note), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(enabled = allowed, onClick = { onConfirm(comment) }) { Text(stringResource(R.string.sw_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.net_cancel)) } }
    )
}

@Composable
private fun ResultDialog(result: ChangeResult, onDismiss: () -> Unit) {
    val (message, detail) = when (val o = result.outcome) {
        is SwitchControl.Outcome.Done -> (if (o.guardLeft) R.string.sw_done_guard_left else R.string.sw_done) to ""
        is SwitchControl.Outcome.Refused -> reasonText(o.reason) to o.detail
        is SwitchControl.Outcome.Lost -> (if (o.guarded) R.string.sw_lost_guarded else R.string.sw_lost) to o.detail
    }
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${stringResource(changeText(result.kind))} · ${result.port}") },
        text = { Text(listOf(stringResource(message), detail).filter { it.isNotEmpty() }.joinToString("\n")) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sw_ok)) } }
    )
}

@StringRes private fun changeText(kind: ChangeKind) = when (kind) {
    ChangeKind.COMMENT -> R.string.sw_edit_comment
    ChangeKind.DISABLE -> R.string.sw_disable_port
    ChangeKind.ENABLE -> R.string.sw_enable_port
}

@StringRes private fun riskText(risk: PortControl.Risk) = when (risk) {
    PortControl.Risk.WAN -> R.string.sw_risk_wan
    PortControl.Risk.IP_SERVICE -> R.string.sw_risk_ip
    PortControl.Risk.VLAN_TRUNK -> R.string.sw_risk_trunk
    PortControl.Risk.NEIGHBOR -> R.string.sw_risk_neighbor
    PortControl.Risk.SHARED -> R.string.sw_risk_shared
    PortControl.Risk.LINK_UP -> R.string.sw_risk_link_up
}

@StringRes private fun reasonText(reason: SwitchControl.Reason) = when (reason) {
    SwitchControl.Reason.PORT_NOT_FOUND -> R.string.sw_refuse_not_found
    SwitchControl.Reason.STATE_CHANGED -> R.string.sw_refuse_state_changed
    SwitchControl.Reason.MANAGEMENT_PORT -> R.string.sw_refuse_management
    SwitchControl.Reason.PATH_UNKNOWN -> R.string.sw_refuse_path_unknown
    SwitchControl.Reason.PENDING_REVERT -> R.string.sw_refuse_pending
    SwitchControl.Reason.NAME_UNSAFE -> R.string.sw_refuse_name
    SwitchControl.Reason.GUARD_FAILED -> R.string.sw_refuse_guard
    SwitchControl.Reason.PERMISSION -> R.string.sw_refuse_permission
    SwitchControl.Reason.REJECTED -> R.string.sw_refuse_rejected
    SwitchControl.Reason.NOT_APPLIED -> R.string.sw_refuse_not_applied
}

@Composable
private fun DocDialog(
    initial: PortDoc,
    saving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (PortDoc) -> Unit
) {
    var doc by remember(initial) { mutableStateOf(initial) }
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(initial.port) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                PortDoc.Field.entries.forEach { field ->
                    ps.mgtik.hotspot.ui.designsystem.MgtikTextField(
                        value = doc.value(field),
                        onValueChange = { doc = doc.with(field, it) },
                        label = stringResource(fieldText(field)),
                        singleLine = field != PortDoc.Field.NOTES,
                        minLines = if (field == PortDoc.Field.NOTES) 3 else 1
                    )
                }
            }
        },
        confirmButton = {
            ps.mgtik.hotspot.ui.designsystem.MgtikButton(text = stringResource(R.string.sw_save), onClick = { onSave(doc) }, enabled = !saving, loading = saving)
        },
        dismissButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton(text = stringResource(R.string.net_cancel), onClick = onDismiss, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text, enabled = !saving) }
    )
}

private fun stamp(at: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(at))

@StringRes private fun fieldText(f: PortDoc.Field) = when (f) {
    PortDoc.Field.LABEL -> R.string.sw_doc_label
    PortDoc.Field.LOCATION -> R.string.sw_doc_location
    PortDoc.Field.DEVICE_NAME -> R.string.sw_doc_device_name
    PortDoc.Field.DEVICE_TYPE -> R.string.sw_doc_device_type
    PortDoc.Field.MAC -> R.string.sw_doc_mac
    PortDoc.Field.IP -> R.string.sw_doc_ip
    PortDoc.Field.VLAN -> R.string.sw_doc_vlan
    PortDoc.Field.CABLE -> R.string.sw_doc_cable
    PortDoc.Field.NOTES -> R.string.sw_doc_notes
    PortDoc.Field.LAST_MAINTENANCE -> R.string.sw_doc_maintenance
}

private fun LazyListScope.overview(snapshot: SwitchSnapshot, alerts: List<SwitchAlert>) {
    item {
        val health = SwitchAnalyzer.health(snapshot, alerts)
        val tone = when (health) {
            SwitchHealth.HEALTHY -> Tone.GOOD
            SwitchHealth.WARNING -> Tone.WARN
            SwitchHealth.CRITICAL -> Tone.BAD
            SwitchHealth.UNKNOWN -> Tone.OFF
        }
        SectionCard(snapshot.board ?: "—", icon = Icons.Default.MonitorHeart, subtitle = snapshot.version,
            status = stringResource(healthText(health)), tone = tone, accent = true) {
            MetricRow(listOf(
                Metric(stringResource(R.string.sw_tab_ports), "${snapshot.ports.count { it.linkUp == true }} / ${snapshot.ports.size}"),
                Metric("VLAN", snapshot.vlans.size.toString()),
                Metric("MAC", snapshot.macs.map { it.mac }.distinct().size.toString())
            ))
            if (snapshot.switchChips.isNotEmpty()) InfoRow(stringResource(R.string.ui_chip), snapshot.switchChips.joinToString())
        }
    }
    item { Text(stringResource(R.string.sw_alerts), style = MaterialTheme.typography.titleMedium) }
    if (alerts.isEmpty()) item { EmptyState(Icons.Default.MonitorHeart, stringResource(R.string.sw_no_alerts)) }
    // المؤكد من الراوتر أولاً
    items(alerts.sortedByDescending { it.confidence.ordinal }) { alert ->
        SectionCard(stringResource(alertText(alert.code)),
            subtitle = listOf(alert.subject, alert.detail).filter { it.isNotEmpty() }.joinToString(" · "),
            status = stringResource(confidenceText(alert.confidence)),
            tone = when (alert.confidence) { Confidence.CONFIRMED -> Tone.BAD; Confidence.SUSPECTED -> Tone.WARN; Confidence.INFO -> Tone.NEUTRAL },
            accent = true) {}
    }
    item {
        SectionCard(stringResource(R.string.sw_capabilities)) {
            snapshot.capabilities.forEach { (capability, status) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(capabilityText(capability)), Modifier.weight(1f))
                    StatusPill(stringResource(statusText(status)), when (status) {
                        CapabilityStatus.SUPPORTED -> Tone.GOOD
                        CapabilityStatus.PARTIAL, CapabilityStatus.PERMISSION_REQUIRED -> Tone.WARN
                        else -> Tone.OFF
                    })
                }
            }
        }
    }
}

private fun portTone(port: SwitchPort): Tone = when {
    port.disabled -> Tone.OFF
    (port.rxErrors ?: 0) + (port.txErrors ?: 0) > 0 -> Tone.WARN
    port.linkUp == true -> Tone.GOOD
    else -> Tone.OFF
}

@Composable
private fun linkText(port: SwitchPort): String = stringResource(
    when {
        port.disabled -> R.string.net_if_disabled
        port.linkUp == true -> R.string.net_if_up
        port.linkUp == false -> R.string.net_if_down
        else -> R.string.sw_unavailable
    }
)

/** خريطة المنافذ كما على واجهة الجهاز: اللون = الحالة، والضغط يعرض التفاصيل تحتها. */
@Composable
private fun PortMap(ports: List<SwitchPort>, selected: String?, onSelect: (String) -> Unit) {
    SectionCard(stringResource(R.string.sw_tab_ports), icon = Icons.Default.SettingsEthernet,
        subtitle = stringResource(R.string.ui_tap_port)) {
        ports.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { port ->
                    val color = portTone(port).color()
                    Surface(
                        onClick = { onSelect(port.name) },
                        modifier = Modifier.weight(1f).height(72.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = color.copy(alpha = if (port.name == selected) 0.32f else 0.12f),
                        border = BorderStroke(if (port.name == selected) 2.dp else 1.dp, color)
                    ) {
                        Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(Icons.Default.SettingsEthernet, null, tint = color, modifier = Modifier.size(22.dp))
                            Text(port.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            Text(port.speedMbps?.takeIf { port.linkUp == true }?.let { if (it >= 1000) "${it / 1000}G" else "${it}M" } ?: "—",
                                style = MaterialTheme.typography.labelSmall, color = color)
                        }
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill(stringResource(R.string.net_if_up), Tone.GOOD)
            StatusPill(stringResource(R.string.ui_has_errors), Tone.WARN)
            StatusPill(stringResource(R.string.ui_idle), Tone.OFF)
        }
    }
}

@Composable
private fun PortDetail(
    port: SwitchPort, macs: List<MacEntry>, doc: PortDoc?, canChange: Boolean,
    onChange: (ChangeKind) -> Unit, onDocument: () -> Unit
) {
    val na = stringResource(R.string.sw_unavailable)
    val tone = portTone(port)
    val duplex = port.fullDuplex?.let { stringResource(if (it) R.string.sw_full_duplex else R.string.sw_half_duplex) }
    SectionCard(port.name, subtitle = doc?.label?.ifEmpty { null } ?: port.comment, status = linkText(port), tone = tone, accent = true) {
        MetricRow(listOf(
            Metric(stringResource(R.string.ui_speed), port.speedMbps?.let { "$it M" } ?: "—"),
            Metric("↓", bits(port.rxBps)), Metric("↑", bits(port.txBps))
        ))
        fun count(value: Long?) = if ((value ?: 0) > 0) Tone.WARN else null
        MetricRow(listOf(
            Metric(stringResource(R.string.sw_rx_errors), port.rxErrors?.toString() ?: "—", count(port.rxErrors)),
            Metric(stringResource(R.string.sw_tx_errors), port.txErrors?.toString() ?: "—", count(port.txErrors)),
            Metric(stringResource(R.string.sw_link_downs), port.linkDowns?.toString() ?: "—", count(port.linkDowns))
        ))
        duplex?.let { InfoRow(stringResource(R.string.ui_duplex), it) }
        InfoRow(stringResource(R.string.sw_auto_negotiation), port.autoNegotiation ?: na)
        InfoRow(stringResource(R.string.sw_drops), port.drops?.toString() ?: na)
        InfoRow(stringResource(R.string.sw_bridge), port.bridge ?: "—")
        InfoRow(stringResource(R.string.sw_pvid), port.pvid?.toString() ?: "—")
        InfoRow(stringResource(R.string.sw_tagged), port.taggedVlans.joinToString().ifEmpty { "—" })
        InfoRow(stringResource(R.string.sw_untagged), port.untaggedVlans.joinToString().ifEmpty { "—" })
        InfoRow(stringResource(R.string.sw_hw_offload), port.hwOffload?.let { stringResource(if (it) R.string.sw_yes else R.string.sw_no) } ?: na)
        port.poe?.let { InfoRow(stringResource(R.string.sw_poe), it) }
        port.stpRole?.let { InfoRow(stringResource(R.string.sw_stp_role), it) }
        port.neighbor?.let { InfoRow(stringResource(R.string.sw_neighbor), it) }
        if (port.likelyShared) StatusPill(stringResource(R.string.sw_shared_port), Tone.NEUTRAL)
        val behind = macs.filter { it.port == port.name }
        if (behind.isNotEmpty()) {
            Text(stringResource(R.string.sw_port_macs, behind.size), style = MaterialTheme.typography.titleSmall)
            behind.take(8).forEach { InfoRow(it.name ?: it.mac, it.ip ?: "—") }
            if (behind.size > 8) Text("+${behind.size - 8}", style = MaterialTheme.typography.labelMedium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onDocument, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.sw_document_port)) }
            OutlinedButton(enabled = canChange, onClick = { onChange(ChangeKind.COMMENT) }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.sw_edit_comment))
            }
        }
        OutlinedButton(enabled = canChange, onClick = { onChange(if (port.disabled) ChangeKind.ENABLE else ChangeKind.DISABLE) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (port.disabled) R.string.sw_enable_port else R.string.sw_disable_port),
                color = if (port.disabled || !canChange) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        }
    }
}

private fun LazyListScope.devices(snapshot: SwitchSnapshot, search: String) {
    val query = search.trim()
    val macs = snapshot.macs.filter { m ->
        query.isEmpty() || listOfNotNull(m.mac, m.ip, m.name, m.port, m.vid?.toString()).any { it.contains(query, ignoreCase = true) }
    }
    if (macs.isEmpty()) item { EmptyState(Icons.Default.TableChart, stringResource(R.string.sw_no_devices)) }
    // مجمعة حسب المنفذ: السؤال المعتاد «ماذا يوجد خلف هذا المنفذ؟»
    macs.groupBy { it.port }.toSortedMap().forEach { (port, members) ->
        item(key = "mac-$port") {
            SectionCard(port, icon = Icons.Default.SettingsEthernet, status = members.size.toString()) {
                members.forEach { m ->
                    Column(Modifier.fillMaxWidth()) {
                        Text(m.name ?: m.mac, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            listOfNotNull(m.mac.takeIf { m.name != null }, m.ip, m.vid?.let { "VLAN $it" },
                                stringResource(if (m.dynamic) R.string.sw_dynamic else R.string.sw_static)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

private fun LazyListScope.vlans(snapshot: SwitchSnapshot, search: String) {
    val vlans = snapshot.vlans.filter { vlan ->
        search.isBlank() || listOf(vlan.id.toString(), vlan.bridge, vlan.tagged.joinToString(), vlan.untagged.joinToString())
            .any { it.contains(search.trim(), ignoreCase = true) }
    }
    if (vlans.isEmpty()) item {
        EmptyState(Icons.Default.Layers, stringResource(statusText(snapshot.capabilities[Capability.BRIDGE_VLAN] ?: CapabilityStatus.UNKNOWN)))
    }
    items(vlans, key = { "${it.bridge}|${it.id}" }) { vlan ->
        val off = vlan.filtering == false
        SectionCard("VLAN ${vlan.id}", icon = Icons.Default.Layers, subtitle = vlan.bridge,
            status = if (off) stringResource(R.string.sw_filtering_off) else null,
            tone = if (off) Tone.WARN else Tone.NEUTRAL, accent = off) {
            InfoRow(stringResource(R.string.sw_tagged), vlan.tagged.joinToString().ifEmpty { "—" })
            InfoRow(stringResource(R.string.sw_untagged), vlan.untagged.joinToString().ifEmpty { "—" })
        }
    }
}

private fun LazyListScope.stp(snapshot: SwitchSnapshot, search: String) {
    val bridges = snapshot.bridges.filter { bridge ->
        search.isBlank() || listOfNotNull(bridge.name, bridge.protocol, bridge.rootBridgeId, bridge.rootPort)
            .any { it.contains(search.trim(), ignoreCase = true) }
    }
    if (bridges.isEmpty()) item { Text(stringResource(R.string.sw_no_bridge)) }
    items(bridges, key = { it.name }) { bridge ->
        SwCard(bridge.name) {
            val na = stringResource(R.string.sw_unavailable)
            Text("${stringResource(R.string.sw_protocol)}: ${bridge.protocol ?: na}")
            Text("${stringResource(R.string.sw_is_root)}: ${bridge.isRoot?.let { stringResource(if (it) R.string.sw_yes else R.string.sw_no) } ?: na}")
            Text("${stringResource(R.string.sw_root_id)}: ${bridge.rootBridgeId ?: na}")
            Text("${stringResource(R.string.sw_root_port)}: ${bridge.rootPort ?: na}")
            Text("${stringResource(R.string.sw_topology_changes)}: ${bridge.topologyChanges ?: na}")
            snapshot.ports.filter { it.bridge == bridge.name }.forEach { Text("• ${it.name}: ${it.stpRole ?: na}") }
        }
    }
}

@Composable
private fun SwCard(title: String, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    SectionCard(title, if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)) { content() }
}

private fun bits(value: Long?): String = when {
    value == null -> "—"
    value >= 1_000_000 -> String.format(Locale.US, "%.1f Mbps", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1f Kbps", value / 1_000.0)
    else -> "$value bps"
}

@StringRes private fun healthText(h: SwitchHealth) = when (h) {
    SwitchHealth.HEALTHY -> R.string.sw_health_healthy
    SwitchHealth.WARNING -> R.string.sw_health_warning
    SwitchHealth.CRITICAL -> R.string.sw_health_critical
    SwitchHealth.UNKNOWN -> R.string.sw_health_unknown
}

@StringRes private fun confidenceText(c: Confidence) = when (c) {
    Confidence.INFO -> R.string.sw_conf_info
    Confidence.SUSPECTED -> R.string.sw_conf_suspected
    Confidence.CONFIRMED -> R.string.sw_conf_confirmed
}

@StringRes private fun alertText(c: AlertCode) = when (c) {
    AlertCode.LOOP_PROTECT_TRIGGERED -> R.string.sw_alert_loop
    AlertCode.LINK_FLAPPING -> R.string.sw_alert_flapping
    AlertCode.ERRORS_RISING -> R.string.sw_alert_errors
    AlertCode.SPEED_DROPPED -> R.string.sw_alert_speed_dropped
    AlertCode.LOW_SPEED -> R.string.sw_alert_low_speed
    AlertCode.MAC_MOVED -> R.string.sw_alert_mac_moved
    AlertCode.MAC_NEW -> R.string.sw_alert_mac_new
    AlertCode.ROOT_CHANGED -> R.string.sw_alert_root
    AlertCode.TOPOLOGY_CHANGED -> R.string.sw_alert_topology
    AlertCode.VLAN_NO_HW_OFFLOAD -> R.string.sw_alert_no_offload
}

@StringRes private fun capabilityText(c: Capability) = when (c) {
    Capability.PORTS -> R.string.sw_cap_ports
    Capability.LINK_MONITOR -> R.string.sw_cap_link
    Capability.TRAFFIC -> R.string.sw_cap_traffic
    Capability.MAC_TABLE -> R.string.sw_cap_mac
    Capability.BRIDGE_VLAN -> R.string.sw_cap_vlan
    Capability.STP -> R.string.sw_cap_stp
    Capability.NEIGHBORS -> R.string.sw_cap_neighbors
    Capability.SWITCH_CHIP -> R.string.sw_cap_chip
    Capability.LOOP_PROTECT -> R.string.sw_cap_loop
    Capability.VLAN_CONFIG -> R.string.sw_cap_vlan_config
    Capability.SNMP -> R.string.sw_cap_snmp
}

@StringRes private fun statusText(s: CapabilityStatus) = when (s) {
    CapabilityStatus.SUPPORTED -> R.string.sw_st_supported
    CapabilityStatus.UNSUPPORTED -> R.string.sw_st_unsupported
    CapabilityStatus.PARTIAL -> R.string.sw_st_partial
    CapabilityStatus.PERMISSION_REQUIRED -> R.string.sw_st_permission
    CapabilityStatus.NOT_CONFIGURED -> R.string.sw_st_not_configured
    CapabilityStatus.UNKNOWN -> R.string.sw_st_unknown
    CapabilityStatus.NOT_TESTED -> R.string.sw_st_not_tested
}

private fun swSectionTitle(section: Int) = when (section) {
    0 -> R.string.ctr_sw_health
    1 -> R.string.sw_tab_ports
    2 -> R.string.ctr_sw_mac
    3 -> R.string.sw_tab_vlans
    4 -> R.string.sw_tab_stp
    5 -> R.string.sw_tab_docs
    6 -> R.string.sw_tab_events
    7 -> R.string.sw_tab_diagnostics
    8 -> R.string.sw_tab_discovery
    else -> R.string.sw_title
}

@Composable
private fun swMainCards(snapshot: SwitchSnapshot?, alerts: List<SwitchAlert>): List<CenterCard> {
    val health = snapshot?.let { SwitchAnalyzer.health(it, alerts) }
    return listOf(
        CenterCard(R.string.ctr_sw_health, R.string.ctr_sw_health_d, Icons.Default.MonitorHeart, "0",
            status = health?.let { stringResource(healthText(it)) },
            tone = if (health == SwitchHealth.CRITICAL) CenterTone.DANGER else CenterTone.NORMAL),
        CenterCard(R.string.sw_tab_ports, R.string.ctr_sw_ports_d, Icons.Default.SettingsEthernet, "1",
            metric = snapshot?.let { s -> "${s.ports.count { it.linkUp == true }} / ${s.ports.size}" }),
        CenterCard(R.string.ctr_sw_mac, R.string.ctr_sw_mac_d, Icons.Default.TableChart, "2",
            metric = snapshot?.macs?.map { it.mac }?.distinct()?.size?.toString()),
        CenterCard(R.string.sw_tab_vlans, R.string.ctr_sw_vlan_d, Icons.Default.Layers, "3",
            metric = snapshot?.vlans?.size?.toString()),
        CenterCard(R.string.sw_routing_title, R.string.sw_routing_desc, Icons.Default.AccountTree, "9"),
        CenterCard(R.string.sw_bridge_vlan_title, R.string.sw_bridge_vlan_desc, Icons.Default.Layers, "10")
    )
}

private fun swMoreCards(events: Int): List<CenterCard> = listOf(
    CenterCard(R.string.sw_tab_stp, R.string.ctr_sw_stp_d, Icons.Default.AccountTree, "4"),
    CenterCard(R.string.sw_tab_diagnostics, R.string.ctr_sw_diag_d, Icons.Default.Troubleshoot, "7"),
    CenterCard(R.string.sw_tab_events, R.string.ctr_history_d, Icons.Default.History, "6", metric = events.takeIf { it > 0 }?.toString()),
    CenterCard(R.string.sw_tab_docs, R.string.ctr_sw_docs_d, Icons.Default.Description, "5"),
    CenterCard(R.string.sw_tab_discovery, R.string.ctr_sw_neighbors_d, Icons.Default.Sensors, "8")
)