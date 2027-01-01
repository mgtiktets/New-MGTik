package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.DiscoverySettingsViewModel

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/**
 * إعدادات الاكتشاف والمراقبة — **حقيقية**: تُحفظ فوراً وتسري في الدورة التالية للمراقبة/التعرف (الحدود الدنيا مفروضة لحماية الراوتر
 * ومنع الإنذارات الكاذبة). لا تُخزَّن بيانات اعتماد أجهزة.
 */
@Composable
fun DiscoverySettingsScreen(modifier: Modifier = Modifier, vm: DiscoverySettingsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val s = ui.settings
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)) {
        Text(stringResource(R.string.nd_set_saved), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionCard(stringResource(R.string.nd_set_sources)) {
            Text(stringResource(R.string.nd_set_sources_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard(stringResource(R.string.nd_set_protocols)) {
            Text(stringResource(R.string.nd_set_protocols_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRow("SNMP", stringResource(R.string.nd_set_snmp_note), s.snmp) { v -> vm.change { it.copy(snmp = v) } }
            SwitchRow("SSDP / UPnP", null, s.ssdp) { v -> vm.change { it.copy(ssdp = v) } }
            SwitchRow("mDNS", null, s.mdns) { v -> vm.change { it.copy(mdns = v) } }
            SwitchRow("HTTP", stringResource(R.string.nd_set_http_hint), s.http) { v -> vm.change { it.copy(http = v) } }
            SwitchRow(stringResource(R.string.nd_set_proto_ports), null, s.ports) { v -> vm.change { it.copy(ports = v) } }
            Text(stringResource(R.string.nd_set_timeout_value, s.timeoutSec), style = MaterialTheme.typography.bodyMedium)
            Slider(value = s.timeoutSec.toFloat(), onValueChange = { v -> vm.change { it.copy(timeoutSec = v.toInt()) } }, valueRange = 1f..10f, steps = 8)
        }

        SectionCard(stringResource(R.string.nd_set_monitor)) {
            Text(stringResource(R.string.nd_set_mon_interval_value, s.monitorIntervalSec), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                listOf(30, 60, 120, 300).forEach { sec -> MgtikFilterChip(selected = s.monitorIntervalSec == sec, onClick = { vm.change { it.copy(monitorIntervalSec = sec) } }, label = "$sec s") }
            }
            Text(stringResource(R.string.nd_set_misses_value, s.missesToOffline), style = MaterialTheme.typography.bodyMedium)
            Slider(value = s.missesToOffline.toFloat(), onValueChange = { v -> vm.change { it.copy(missesToOffline = v.toInt()) } }, valueRange = 2f..10f, steps = 7)
            Text(stringResource(R.string.nd_set_grace_value, s.graceMinutes), style = MaterialTheme.typography.bodyMedium)
            Slider(value = s.graceMinutes.toFloat(), onValueChange = { v -> vm.change { it.copy(graceMinutes = v.toInt()) } }, valueRange = 1f..30f)
            Text(stringResource(R.string.nd_set_cooldown, s.alertCooldownMin), style = MaterialTheme.typography.bodyMedium)
            Slider(value = s.alertCooldownMin.toFloat(), onValueChange = { v -> vm.change { it.copy(alertCooldownMin = v.toInt()) } }, valueRange = 1f..120f)
            Text(stringResource(R.string.nd_set_mon_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRow(stringResource(R.string.nd_reg_auto), stringResource(R.string.nd_reg_auto_note), ui.autoRegister) { vm.setAuto(it) }
        }

        SectionCard(stringResource(R.string.nd_set_alerts)) {
            Text(stringResource(R.string.nd_set_alerts_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRow(stringResource(R.string.nd_alert_new), null, s.alertNewDevice) { v -> vm.change { it.copy(alertNewDevice = v) } }
            SwitchRow(stringResource(R.string.nd_alert_unknown), null, s.alertUnknownDevice) { v -> vm.change { it.copy(alertUnknownDevice = v) } }
            SwitchRow(stringResource(R.string.nd_alert_ident), null, s.alertIdentityChange) { v -> vm.change { it.copy(alertIdentityChange = v) } }
            SwitchRow(stringResource(R.string.nd_alert_conflict), null, s.alertConflict) { v -> vm.change { it.copy(alertConflict = v) } }
        }

        SectionCard(stringResource(R.string.nd_set_interval)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                listOf(0 to R.string.nd_int_manual, 15 to R.string.nd_int_15m, 60 to R.string.nd_int_1h, 360 to R.string.nd_int_6h).forEach { (min, label) ->
                    MgtikFilterChip(selected = s.discoveryEveryMin == min, onClick = { vm.change { it.copy(discoveryEveryMin = min) } }, label = stringResource(label))
                }
            }
            Text(stringResource(R.string.nd_set_interval_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard(stringResource(R.string.nd_set_known)) {
            if (s.excludedMacs.isEmpty()) Text(stringResource(R.string.nd_set_known_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.excludedMacs.sorted().forEach { mac ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    Text(mac, style = MaterialTheme.typography.bodyMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.weight(1f))
                    MgtikButton(text = stringResource(R.string.nd_set_excluded_remove), onClick = { vm.change { it.copy(excludedMacs = it.excludedMacs - mac) } }, style = MgtikButtonStyle.Text)
                }
            }
        }

        SectionCard(stringResource(R.string.nd_set_db_title)) {
            ui.dbLine?.let { (n, src) -> Text(stringResource(R.string.nd_set_db_status, n, src), style = MaterialTheme.typography.bodyMedium) }
            ui.dbBuilt?.let { Text(stringResource(R.string.nd_set_db_built, it), style = MaterialTheme.typography.bodySmall) }
            MgtikButton(text = stringResource(if (ui.updating) R.string.nd_set_db_updating else R.string.nd_set_db_update), onClick = vm::updateDb, enabled = !ui.updating, modifier = Modifier.fillMaxWidth(), loading = ui.updating)
            ui.updateResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }

        SectionCard(stringResource(R.string.nd_set_external)) {
            SwitchRow(stringResource(R.string.nd_set_external_switch), stringResource(R.string.nd_set_external_privacy), s.externalLookup) { v -> vm.change { it.copy(externalLookup = v) } }
            Text(stringResource(R.string.nd_set_external_sends), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard(stringResource(R.string.nd_set_retention)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                listOf(30 to R.string.nd_ret_30, 90 to R.string.nd_ret_90, 365 to R.string.nd_ret_365).forEach { (days, label) ->
                    MgtikFilterChip(selected = s.retentionDays == days, onClick = { vm.change { it.copy(retentionDays = days) } }, label = stringResource(label))
                }
            }
            Text(stringResource(R.string.nd_set_retention_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        MgtikButton(text = stringResource(R.string.nd_set_reset), onClick = vm::reset, modifier = Modifier.fillMaxWidth(), style = MgtikButtonStyle.Secondary)
    }
}
