package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterPanel
import ps.mgtik.hotspot.ui.screens.modules.CenterStat
import ps.mgtik.hotspot.domain.access.*
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.navigation.AccessHandoff
import ps.mgtik.hotspot.ui.viewmodel.BlockForm
import ps.mgtik.hotspot.ui.viewmodel.DeviceAccessViewModel

private enum class DeviceFilter(val label: Int) {
    ONLINE(R.string.dac_f_online), ALL(R.string.dac_f_all), BLOCKED(R.string.dac_f_blocked),
    UNKNOWN(R.string.dac_f_unknown), HOTSPOT(R.string.dac_f_hotspot), USERMAN(R.string.dac_f_userman), LOG(R.string.dac_f_log)
}

private data class Item(
    val key: String, val mac: String?, val ip: String?, val title: String, val alias: String?,
    val online: Boolean, val sources: String, val username: String?, val userManager: Boolean,
    val type: BlockType?, val expires: Long, val applied: Boolean, val reason: String, val note: String, val origin: String
)

/** S55 - حظر الأجهزة: مستقل عن سياسات مشاركة الإنترنت. الحظر قواعد على الراوتر. */
@Composable
fun S55_DeviceAccessScreen(onBack: () -> Unit, onOpenUser: () -> Unit, viewModel: DeviceAccessViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val saved by viewModel.devices.collectAsState()
    val wanted by viewModel.blocks.collectAsState()
    val log by viewModel.log.collectAsState()
    val handoff = remember { AccessHandoff.takeDevice() }
    var query by rememberSaveable { mutableStateOf(handoff?.query.orEmpty()) }
    var filter by rememberSaveable { mutableStateOf(if (handoff == null) DeviceFilter.ONLINE else DeviceFilter.ALL) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var blocking by remember { mutableStateOf<List<BlockTarget>?>(null) }
    var unblocking by remember { mutableStateOf<List<String>?>(null) }
    var details by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }

    val live = state.scan?.devices.orEmpty().associateBy { it.mac }
    val rules = state.scan?.blocks.orEmpty().associateBy { it.key }
    val stored = saved.associateBy { it.mac }
    val asked = wanted.associateBy { it.deviceKey }
    val rows = (live.keys + stored.keys + rules.keys + asked.keys).map { key ->
        val d = live[key]
        val s = stored[key]
        val r = rules[key]
        val w = asked[key]
        val mac = AccessRules.mac(key)
        val ip = d?.ip ?: s?.ip ?: w?.ip ?: AccessRules.ip(key)
        Item(
            key, mac, ip, s?.alias ?: d?.name ?: s?.name ?: ip ?: key, s?.alias, d?.online == true,
            d?.sources?.joinToString("، ").orEmpty(), d?.username ?: s?.username,
            if (d?.username != null) d.userManager else s?.userSource == "USER_MANAGER",
            r?.type ?: BlockType.entries.firstOrNull { it.name == w?.type }, r?.expires ?: w?.expires ?: 0,
            r != null, w?.reason.orEmpty(), w?.note.orEmpty(), w?.origin.orEmpty()
        )
    }.filter { i ->
        val match = when (filter) {
            DeviceFilter.ONLINE -> i.online
            DeviceFilter.ALL -> true
            DeviceFilter.BLOCKED -> i.type != null
            DeviceFilter.UNKNOWN -> i.alias == null && i.username == null
            DeviceFilter.HOTSPOT -> i.username != null && !i.userManager
            DeviceFilter.USERMAN -> i.username != null && i.userManager
            DeviceFilter.LOG -> false
        }
        match && (query.isBlank() || listOfNotNull(i.title, i.mac, i.ip, i.username).any { it.contains(query.trim(), ignoreCase = true) })
    }.sortedWith(compareByDescending<Item> { it.online }.thenBy { it.title.lowercase() })
    val chosen = rows.filter { it.key in selected }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(R.string.dac_title)) },
            navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.teth_back), onClick = onBack) }
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.busy) item { MgtikLinearProgress(Modifier.fillMaxWidth()) }
            state.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            items(state.refused) { o ->
                Text(o.target.key + ": " + refusalLabel(o.refusal!!), color = MaterialTheme.colorScheme.error)
            }
            item {
                CenterPanel {
                    val scan = state.scan
                    Row {
                        CenterStat(scan?.devices?.count { it.online }?.toString(), stringResource(R.string.dac_f_online), Modifier.weight(1f))
                        CenterStat(scan?.blocks?.map { it.key }?.distinct()?.size?.toString(), stringResource(R.string.dac_f_blocked), Modifier.weight(1f))
                        CenterStat(scan?.let { s -> (asked.keys - s.blocks.map { it.key }.toSet()).size.toString() },
                            stringResource(R.string.shc_not_applied), Modifier.weight(1f))
                    }
                    Text(stringResource(R.string.dac_limits), style = MaterialTheme.typography.bodySmall)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { manual = true }, enabled = !state.busy) { Text(stringResource(R.string.dac_manual)) }
                    TextButton(onClick = { viewModel.scan() }, enabled = !state.busy) { Text(stringResource(R.string.dac_scan)) }
                }
                ps.mgtik.hotspot.ui.designsystem.MgtikSearchField(query = query, onQueryChange = { query = it }, placeholder = stringResource(R.string.dac_search))
                Picker(DeviceFilter.entries, filter, { stringResource(it.label) }) { filter = it; selected = emptySet() }
            }
            if (chosen.isNotEmpty()) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.teth_selected, chosen.size), Modifier.weight(1f))
                    TextButton(onClick = { blocking = chosen.map { BlockTarget(it.mac, it.ip) } }) { Text(stringResource(R.string.dac_block)) }
                    TextButton(onClick = { unblocking = chosen.filter { it.type != null }.map { it.key } }) { Text(stringResource(R.string.dac_unblock)) }
                }
            }
            if (filter == DeviceFilter.LOG) {
                items(log, key = { it.id }) { e ->
                    val kind = stringResource(when (e.kind) {
                        "BLOCK" -> R.string.dac_block
                        "EXPIRE" -> R.string.teth_expired
                        else -> R.string.dac_unblock
                    })
                    val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(e.atMs))
                    Text(listOf(time, kind, e.deviceKey, e.reason).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
            }
            items(rows, key = { it.key }) { i ->
                CenterCard(Modifier.fillMaxWidth(), onClick = { details = i.key }) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(i.key in selected, { on -> selected = if (on) selected + i.key else selected - i.key })
                            Text(i.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(enabled = !state.busy, onClick = {
                                if (i.type == null) blocking = listOf(BlockTarget(i.mac, i.ip)) else unblocking = listOf(i.key)
                            }) { Text(stringResource(if (i.type == null) R.string.dac_block else R.string.dac_unblock)) }
                        }
                        Text(listOfNotNull(i.mac, i.ip, i.username).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(if (i.online) R.string.dac_online else R.string.dac_offline) + " · " + i.sources, style = MaterialTheme.typography.bodySmall)
                        i.type?.let { type ->
                            Text(typeLabel(type) + " · " + expiryLabel(i.expires), color = MaterialTheme.colorScheme.error)
                            if (!i.applied && state.scan != null) Text(stringResource(R.string.dac_not_applied), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    blocking?.let { targets ->
        BlockDialog(targets, handoff?.reason.orEmpty(), if (handoff?.reason == null) "MANUAL" else "TETHERING", { blocking = null }) {
            viewModel.block(targets, it)
            blocking = null
            selected = emptySet()
        }
    }
    if (manual) ManualDialog({ manual = false }) { manual = false; blocking = listOf(it) }
    unblocking?.takeIf { it.isNotEmpty() }?.let { keys ->
        MgtikAlertDialog(
            onDismissRequest = { unblocking = null },
            title = { Text(stringResource(R.string.dac_unblock)) },
            text = { Text(keys.joinToString("\n")) },
            confirmButton = { TextButton(onClick = { viewModel.unblock(keys); unblocking = null; selected = emptySet() }) { Text(stringResource(R.string.dac_unblock)) } },
            dismissButton = { TextButton(onClick = { unblocking = null }) { Text(stringResource(R.string.teth_cancel)) } }
        )
    }
    rows.firstOrNull { it.key == details }?.let { i ->
        var alias by remember(i.key) { mutableStateOf(i.alias.orEmpty()) }
        MgtikAlertDialog(
            onDismissRequest = { details = null },
            title = { Text(i.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(listOfNotNull(i.mac, i.ip, i.sources.ifEmpty { null }).joinToString("\n"))
                    if (i.mac != null && AccessRules.isRandomMac(i.mac)) Text(stringResource(R.string.dac_random), color = MaterialTheme.colorScheme.error)
                    if (i.reason.isNotBlank()) Text(stringResource(R.string.dac_reason_is, i.reason))
                    if (i.note.isNotBlank()) Text(i.note)
                    if (i.origin == "TETHERING") Text(stringResource(R.string.dac_from_tethering))
                    i.username?.let { user ->
                        TextButton(onClick = { AccessHandoff.openUser(user); details = null; onOpenUser() }) {
                            Text(stringResource(R.string.dac_open_user, user))
                        }
                    }
                    if (i.mac != null) OutlinedTextField(alias, { alias = it }, label = { Text(stringResource(R.string.dac_alias)) }, singleLine = true)
                    log.filter { it.deviceKey == i.key }.take(10).forEach { e ->
                        Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(e.atMs)) + " · " + e.kind, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { i.mac?.let { viewModel.rename(it, alias) }; details = null }) { Text(stringResource(R.string.teth_save)) }
            },
            dismissButton = { TextButton(onClick = { details = null }) { Text(stringResource(R.string.teth_cancel)) } }
        )
    }
}

@Composable
private fun BlockDialog(targets: List<BlockTarget>, initialReason: String, origin: String, onDismiss: () -> Unit, onConfirm: (BlockForm) -> Unit) {
    var type by remember { mutableStateOf(BlockType.INTERNET) }
    var services by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf(0L) }
    var until by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf(initialReason) }
    var note by remember { mutableStateOf("") }
    val list = services.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val untilStamp = AccessRules.endOfDay(until)
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(targets.singleOrNull()?.key ?: stringResource(R.string.teth_selected, targets.size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Picker(BlockType.entries, type, { typeLabel(it) }) { type = it }
                Text(stringResource(when (type) {
                    BlockType.INTERNET -> R.string.dac_e_internet
                    BlockType.NETWORK -> R.string.dac_e_network
                    BlockType.SERVICES -> R.string.dac_e_services
                    BlockType.FULL -> R.string.dac_e_full
                }))
                if (type == BlockType.SERVICES) OutlinedTextField(services, { services = it }, label = { Text(stringResource(R.string.dac_services_hint)) })
                Picker(listOf(0L, 60L, 1440L, 10080L), minutes, {
                    stringResource(when (it) { 60L -> R.string.dac_hour; 1440L -> R.string.dac_day; 10080L -> R.string.dac_week; else -> R.string.teth_permanent })
                }) { minutes = it }
                OutlinedTextField(until, { until = it }, label = { Text(stringResource(R.string.teth_until)) }, singleLine = true)
                OutlinedTextField(reason, { reason = it }, label = { Text(stringResource(R.string.dac_reason)) })
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.teth_note)) })
                if (targets.any { t -> t.mac != null && AccessRules.isRandomMac(t.mac) }) {
                    Text(stringResource(R.string.dac_random), color = MaterialTheme.colorScheme.error)
                }
                if (type == BlockType.FULL || type == BlockType.NETWORK) Text(stringResource(R.string.dac_confirm_full), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = (until.isBlank() || untilStamp != null) && (type != BlockType.SERVICES || list.isNotEmpty()),
                onClick = { onConfirm(BlockForm(type, if (type == BlockType.SERVICES) list else emptyList(), minutes, untilStamp, reason.trim(), note.trim(), origin)) }
            ) { Text(stringResource(R.string.dac_block)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.teth_cancel)) } }
    )
}

@Composable
private fun ManualDialog(onDismiss: () -> Unit, onTarget: (BlockTarget) -> Unit) {
    var text by remember { mutableStateOf("") }
    val target = AccessRules.mac(text)?.let { BlockTarget(it, null) } ?: AccessRules.ip(text)?.let { BlockTarget(null, it) }
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dac_manual)) },
        text = { OutlinedTextField(text, { text = it }, label = { Text("MAC / IP") }, singleLine = true) },
        confirmButton = { TextButton(enabled = target != null, onClick = { onTarget(target!!) }) { Text(stringResource(R.string.dac_block)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.teth_cancel)) } }
    )
}

@Composable
private fun <T> Picker(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}

@Composable
private fun typeLabel(type: BlockType) = stringResource(when (type) {
    BlockType.INTERNET -> R.string.dac_t_internet
    BlockType.NETWORK -> R.string.dac_t_network
    BlockType.SERVICES -> R.string.dac_t_services
    BlockType.FULL -> R.string.dac_t_full
})

@Composable
private fun expiryLabel(stamp: Long): String {
    if (stamp == 0L) return stringResource(R.string.teth_permanent)
    val s = stamp.toString()
    return stringResource(R.string.dac_until_is, "${s.substring(0, 4)}-${s.substring(4, 6)}-${s.substring(6, 8)} ${s.substring(8, 10)}:${s.substring(10)}")
}

@Composable
private fun refusalLabel(r: BlockRefusal) = stringResource(when (r) {
    BlockRefusal.BAD_ADDRESS -> R.string.dac_x_address
    BlockRefusal.MAC_REQUIRED -> R.string.dac_x_mac
    BlockRefusal.ROUTER_ITSELF -> R.string.dac_x_router
    BlockRefusal.OPERATOR -> R.string.dac_x_operator
    BlockRefusal.OPERATOR_UNKNOWN -> R.string.dac_x_unknown
    BlockRefusal.INFRASTRUCTURE -> R.string.dac_x_infra
    BlockRefusal.BAD_SERVICE, BlockRefusal.NO_SERVICE -> R.string.dac_x_service
})
