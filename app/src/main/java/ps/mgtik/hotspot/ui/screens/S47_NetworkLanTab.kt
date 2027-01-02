package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import ps.mgtik.hotspot.ui.components.center.EmptyState
import ps.mgtik.hotspot.ui.components.center.InfoRow
import ps.mgtik.hotspot.ui.components.center.SectionCard
import ps.mgtik.hotspot.ui.components.center.Tone
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.network.LanDirectory
import ps.mgtik.hotspot.domain.network.LanEntry
import ps.mgtik.hotspot.domain.network.LanFilter
import ps.mgtik.hotspot.domain.network.LanSnapshot
import ps.mgtik.hotspot.domain.network.LeaseOp
import ps.mgtik.hotspot.ui.viewmodel.NetAction
import ps.mgtik.hotspot.ui.designsystem.MgtikSearchField
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun LazyListScope.lanItems(
    lan: LanSnapshot?, devices: List<LanEntry>, lanStale: Boolean,
    query: String, onQuery: (String) -> Unit, filter: LanFilter, onFilter: (LanFilter) -> Unit,
    enabled: Boolean, onAction: (NetAction) -> Unit, onRename: (LanEntry) -> Unit, onForget: (String) -> Unit,
    onOpenHotspotUser: (String) -> Unit, onOpenDeviceLogs: (String) -> Unit, onReserveAddress: () -> Unit
) {
    if (lanStale && (lan == null || lan.unavailableSources.isEmpty())) item {
        Text(stringResource(R.string.net_lan_read_stale))
    }
    if (lan != null && lan.unavailableSources.isNotEmpty()) item {
        Text(stringResource(R.string.net_lan_partial_sources, lan.unavailableSources.sorted().joinToString()))
    }
    if (lan != null) item {
        NetCard(stringResource(R.string.net_pools)) {
            lan.pools.forEach {
                Text("${it.name}: ${it.used}/${it.size} (${it.percent}%)")
                LinearProgressIndicator(progress = { it.percent.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth())
            }
            Text("DNS: ${lan.dnsServers.joinToString().ifEmpty { "—" }}")
            Text(stringResource(R.string.net_devices_count, devices.count { it.device.online }, devices.count { !it.device.online }))
        }
    }
    item {
        MgtikSearchField(query, onQuery, stringResource(R.string.net_lan_search))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LanFilter.entries.forEach { f ->
                MgtikFilterChip(selected = f == filter, onClick = { onFilter(f) }, label = stringResource(filterText(f)))
            }
        }
    }
    val shown = LanDirectory.filter(devices, query, filter)
    if (shown.isEmpty()) item { EmptyState(Icons.Default.Devices, stringResource(R.string.net_no_data)) }
    // تجميع حسب المنفذ؛ من لا يُعرف منفذه في آخر القائمة
    val groups = shown.groupBy { it.device.port }.toList().sortedBy { it.first ?: "\uFFFF" }
    groups.forEach { (port, members) ->
    item(key = "port-$port") { Text("${port ?: "—"} (${members.size})", style = MaterialTheme.typography.titleSmall) }
    items(members, key = { it.device.mac }) { entry ->
        val device = entry.device
        var open by rememberSaveable(device.mac) { mutableStateOf(false) }
        val blocked = device.lease?.blocked == true
        SectionCard(
            entry.title, Modifier.clickable { open = !open }, icon = Icons.Default.Devices,
            subtitle = listOfNotNull(device.ip, device.port).joinToString(" · ").ifEmpty { device.mac },
            status = stringResource(if (blocked) R.string.net_lan_blocked else if (device.online) R.string.net_online else R.string.net_offline),
            tone = if (blocked) Tone.BAD else if (device.online) Tone.GOOD else Tone.OFF
        ) {
            if (!open) return@SectionCard
            InfoRow("MAC", device.mac)
            device.lease?.let { lease ->
                Text(stringResource(if (lease.dynamic) R.string.net_lan_dynamic else R.string.net_lan_is_static))
            }
            entry.lastSeenMs?.takeIf { !device.online }?.let { Text(stringResource(R.string.net_lan_last_seen, date(it))) }
            entry.firstSeenMs?.let { Text(stringResource(R.string.net_lan_first_seen, date(it)), style = MaterialTheme.typography.bodySmall) }
            if (device.randomMac) Text(stringResource(R.string.net_random_mac), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                device.hotspotUser?.let { user -> MgtikButton(text = stringResource(R.string.net_open_user, user), onClick = { onOpenHotspotUser(user) }, style = MgtikButtonStyle.Text) }
                device.ip?.let { ip -> MgtikButton(text = stringResource(R.string.net_device_logs), onClick = { onOpenDeviceLogs(ip) }, style = MgtikButtonStyle.Text) }
                if (device.hasCookie) MgtikButton(text = stringResource(R.string.net_forget_login), enabled = enabled, onClick = { onAction(NetAction.ForgetLogin(entry)) }, style = MgtikButtonStyle.Text)
                MgtikButton(text = stringResource(R.string.net_lan_rename), onClick = { onRename(entry) }, style = MgtikButtonStyle.Text)
                device.lease?.let { lease ->
                    if (lease.dynamic) MgtikButton(text = stringResource(R.string.net_lan_static_services), onClick = onReserveAddress, style = MgtikButtonStyle.Text)
                    val op = if (lease.blocked) LeaseOp.UNBLOCK else LeaseOp.BLOCK
                    MgtikButton(text = stringResource(if (lease.blocked) R.string.net_lan_unblock else R.string.net_lan_block), enabled = enabled, onClick = { onAction(NetAction.Lease(entry, op)) }, style = MgtikButtonStyle.Text)
                }
                if (!entry.onRouter) MgtikButton(text = stringResource(R.string.net_lan_forget), onClick = { onForget(device.mac) }, style = MgtikButtonStyle.Text)
            }
        }
    }
    }
}

@Composable
internal fun RenameDeviceDialog(entry: LanEntry, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(entry.alias.orEmpty()) }
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.net_lan_rename)) },
        text = { MgtikTextField(value = name, onValueChange = { name = it.take(40) }, label = stringResource(R.string.net_lan_rename), hint = stringResource(R.string.net_lan_rename_note)) },
        confirmButton = { MgtikButton(stringResource(R.string.net_apply), onClick = { onSave(name) }, style = MgtikButtonStyle.Text) },
        dismissButton = { MgtikButton(stringResource(R.string.net_cancel), onClick = onDismiss, style = MgtikButtonStyle.Text) }
    )
}

private fun filterText(f: LanFilter) = when (f) {
    LanFilter.ALL -> R.string.net_lan_all
    LanFilter.ONLINE -> R.string.net_online
    LanFilter.OFFLINE -> R.string.net_offline
    LanFilter.BLOCKED -> R.string.net_lan_blocked
}

private fun date(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH).format(Date(ms))
