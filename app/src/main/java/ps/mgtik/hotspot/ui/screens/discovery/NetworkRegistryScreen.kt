package ps.mgtik.hotspot.ui.screens.discovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.discovery.DiscoveryOutcome
import ps.mgtik.hotspot.discovery.access.Endpoint
import ps.mgtik.hotspot.discovery.access.EndpointKind
import ps.mgtik.hotspot.discovery.monitor.PresenceState
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.NetworkRegistryViewModel
import ps.mgtik.hotspot.ui.viewmodel.RegisteredItem
import java.text.DateFormat
import java.util.Date

private fun fmt(t: Long): String = if (t <= 0) "—" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t))

/** سجل الأجهزة المسجَّلة وحالتها الحيّة (من Room). نتائج حقيقية فقط. */
@Composable
fun NetworkRegistryScreen(modifier: Modifier = Modifier, vm: NetworkRegistryViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val ctx = LocalContext.current
    LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        item {
            if (!ui.connected) Text(stringResource(R.string.nd_reg_not_connected), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.nd_reg_monitor_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Button(onClick = vm::runDiscovery, enabled = ui.connected && !ui.running, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (ui.running) R.string.nd_reg_running else R.string.nd_reg_run))
            }
            when (val r = ui.lastRun) {
                is DiscoveryOutcome.Finished -> Text(stringResource(R.string.nd_reg_result, r.devices, r.identifiedFully, r.partial, r.unknown), style = MaterialTheme.typography.bodySmall)
                is DiscoveryOutcome.Failed -> Text(stringResource(R.string.nd_reg_failed, r.reason), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                is DiscoveryOutcome.NotConnected -> Text(stringResource(R.string.nd_reg_not_connected), style = MaterialTheme.typography.bodySmall)
                else -> Unit
            }
        }
        if (ui.actionMessage != null) item {
            Text(
                ui.actionMessage!!,
                style = MaterialTheme.typography.bodySmall,
                color = if (ui.actionFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.nd_reg_auto), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.nd_reg_auto_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(ui.autoRegister, vm::setAuto)
            }
        }
        if (ui.pending.isNotEmpty()) {
            item { Text(stringResource(R.string.nd_reg_pending), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold); Text(stringResource(R.string.nd_reg_pending_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(ui.pending, key = { "p_" + it.device.deviceKey }) { c ->
                Surface(shape = RoundedCornerShape(Dimens.RadiusMD), color = MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Row(Modifier.fillMaxWidth().padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                        Column(Modifier.weight(1f)) {
                            Text(c.device.neighborIdentity ?: c.device.dhcpHostname ?: c.device.model ?: c.device.primaryIp ?: c.device.mac, fontWeight = FontWeight.SemiBold)
                            Text(listOfNotNull(c.kind.name, c.device.vendor, c.device.model, c.device.primaryIp).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { vm.adopt(c.device.deviceKey, c.kind) }, enabled = !ui.actionRunning) { Text(stringResource(R.string.nd_reg_adopt)) }
                    }
                }
            }
        }
        if (ui.items.isEmpty()) item {
            Text(stringResource(R.string.nd_reg_empty), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.nd_reg_empty_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(ui.items, key = { it.key }) { it0 ->
            RegisteredCard(it0, expanded = ui.expanded == it0.key, ui.endpoints, ui.outages, vm, ctx, actionRunning = ui.actionRunning)
        }
    }
}

@Composable
private fun RegisteredCard(d: RegisteredItem, expanded: Boolean, endpoints: List<Endpoint>, outages: List<ps.mgtik.hotspot.data.local.entity.NetOutageEntity>, vm: NetworkRegistryViewModel, ctx: Context, actionRunning: Boolean) {
    val tone = when (d.state) { PresenceState.ONLINE -> StatusTone.SUCCESS; PresenceState.SUSPECT -> StatusTone.WARNING; PresenceState.OFFLINE -> StatusTone.ERROR; PresenceState.UNKNOWN -> StatusTone.NEUTRAL }
    val label = when (d.state) { PresenceState.ONLINE -> R.string.nd_reg_state_online; PresenceState.SUSPECT -> R.string.nd_reg_state_suspect; PresenceState.OFFLINE -> R.string.nd_reg_state_offline; PresenceState.UNKNOWN -> R.string.nd_reg_state_unknown }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD), color = MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(Modifier.fillMaxWidth().clickable { vm.toggleExpand(d.key) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(d.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                MgtikStatusChip(stringResource(label), tone)
            }
            Text(listOfNotNull(d.ip, d.mac, d.vendor, d.model).joinToString(" · "), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.nd_reg_last_seen, fmt(d.lastSeen)) + (d.lastIp?.let { " · " + stringResource(R.string.nd_reg_last_ip, it) } ?: ""), style = MaterialTheme.typography.bodySmall)
            if (d.state == PresenceState.OFFLINE && d.offlineSince != null) Text(stringResource(R.string.nd_reg_offline_since, fmt(d.offlineSince)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (expanded) ExpandedPart(d, endpoints, outages, vm, ctx, actionRunning)
        }
    }
}

@Composable
private fun ExpandedPart(d: RegisteredItem, endpoints: List<Endpoint>, outages: List<ps.mgtik.hotspot.data.local.entity.NetOutageEntity>, vm: NetworkRegistryViewModel, ctx: Context, actionRunning: Boolean) {
    var name by remember(d.key) { mutableStateOf(d.displayName.orEmpty()) }
    var url by remember(d.key) { mutableStateOf(d.userUrl.orEmpty()) }
    var notes by remember(d.key) { mutableStateOf(d.notes.orEmpty()) }
    var monitored by remember(d.key) { mutableStateOf(d.monitored) }
    var critical by remember(d.key) { mutableStateOf(d.critical) }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        // وسائل الوصول: المتحقَّق منها فقط (+ رابط المستخدم)
        if (endpoints.isEmpty()) Text(stringResource(R.string.nd_reg_no_access), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        endpoints.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(e.label + (e.port?.let { " :$it" } ?: "") + if (!e.verified) " *" else "", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (e.kind == EndpointKind.WINBOX) MgtikButton(text = stringResource(R.string.nd_reg_open), style = MgtikButtonStyle.Secondary, onClick = {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("winbox", "${e.host}:${e.port}"))
                }) { Text(stringResource(R.string.nd_reg_copy)) }
                else if (e.url != null) MgtikButton(text = stringResource(R.string.nd_reg_open), style = MgtikButtonStyle.Secondary, onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
            }
        }
        MgtikButton(text = stringResource(R.string.nd_reg_refresh_access), onClick = { vm.refreshAccess(d.key) }, enabled = !actionRunning, style = MgtikButtonStyle.Text)
        MgtikTextField(name, { name = it }, stringResource(R.string.nd_reg_name))
        MgtikTextField(url, { url = it }, stringResource(R.string.nd_reg_url), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri))
        MgtikTextField(notes, { notes = it }, stringResource(R.string.nd_reg_notes), singleLine = false, minLines = 2)
        Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.nd_reg_monitor), Modifier.weight(1f)); Switch(monitored, { monitored = it }) }
        Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.nd_reg_critical), Modifier.weight(1f)); Switch(critical, { critical = it }) }
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            MgtikButton(text = stringResource(R.string.nd_reg_save), onClick = { vm.save(d.key, name, null, critical, monitored, url, notes) }, enabled = !actionRunning)
            MgtikButton(text = stringResource(R.string.nd_reg_unregister), onClick = { vm.unregister(d.key) }, enabled = !actionRunning, style = MgtikButtonStyle.Danger)
        }
        Text(stringResource(R.string.nd_reg_history), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        if (outages.isEmpty()) Text(stringResource(R.string.nd_reg_no_history), style = MaterialTheme.typography.bodySmall)
        outages.forEach { o ->
            Text(fmt(o.startedAt) + " → " + (o.endedAt?.let { fmt(it) } ?: stringResource(R.string.nd_reg_outage_open)) + (o.lastIp?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}