package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeviceUnknown
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikErrorState
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.MgtikSkeletonList
import ps.mgtik.hotspot.ui.theme.Dimens

/**
 * Evidence-led topology. Neighbor Discovery is an observed adjacency announcement, not proof of a
 * physical cable. Bridge Host is presented as a learned MAC location, never as a device-to-device
 * edge. Devices without a usable relation remain in inventory.
 */
@Composable
fun TopologyScreen(
    state: ScreenState,
    devices: List<DeviceUi>,
    onOpenDevice: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (state) {
        ScreenState.LOADING -> {
            Column(modifier.padding(Dimens.ScreenHorizontalPadding)) { MgtikSkeletonList(count = 4) }
            return
        }
        ScreenState.ERROR -> {
            MgtikErrorState(stringResource(R.string.nd_err_title), modifier.fillMaxSize(), stringResource(R.string.nd_err_msg), onRetry)
            return
        }
        else -> Unit
    }

    val router = devices.firstOrNull { it.kind == Kind.ROUTER }
    if (router == null) {
        MgtikEmptyStateWithAction(
            Icons.Default.DeviceUnknown,
            stringResource(R.string.nd_topo_empty),
            hint = stringResource(R.string.nd_topo_empty_hint),
            modifier = modifier.fillMaxSize()
        )
        return
    }

    val observed = devices.filterNot { it.id == router.id }
    val neighbors = observed.filter { it.parentId == router.id && it.linkSource == Proto.NEIGHBOR }
    val neighborIds = neighbors.mapTo(mutableSetOf()) { it.id }
    val learned = observed.filter { it.attachmentPort != null }
    val unlinked = observed.filter { it.id !in neighborIds && it.attachmentPort == null }
    val infrastructure = observed.filter { it.kind in setOf(Kind.ACCESS_POINT, Kind.SWITCH, Kind.REPEATER, Kind.ROUTER) }
    val freshNeighbors = neighbors.count { it.linkAgeMin != null && it.linkAgeMin <= 5 }
    val staleNeighbors = neighbors.size - freshNeighbors
    val unknownInterface = stringResource(R.string.nd_topo_interface_unknown)
    val unknownPort = stringResource(R.string.nd_topo_port_unknown)
    val notAvailable = stringResource(R.string.nd_not_available)

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)
    ) {
        if (state == ScreenState.OFFLINE) MgtikOfflineBanner()

        SectionCard(stringResource(R.string.nd_topo_overview_title)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                SummaryMetric(stringResource(R.string.nd_topo_devices), observed.size.toString(), Modifier.weight(1f))
                SummaryMetric(stringResource(R.string.nd_topo_infrastructure), infrastructure.size.toString(), Modifier.weight(1f))
                SummaryMetric(stringResource(R.string.nd_topo_neighbors), neighbors.size.toString(), Modifier.weight(1f))
            }
            Text(
                stringResource(R.string.nd_topo_evidence_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard(stringResource(R.string.nd_topo_router_sources)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Icon(Icons.Default.Router, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                Column(Modifier.weight(1f)) {
                    Text(router.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(router.ip ?: router.mac ?: stringResource(R.string.nd_topo_management_address_unknown), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ConnDot(router.conn)
            }
            Text(
                stringResource(R.string.nd_topo_sources_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard(stringResource(R.string.nd_topo_infrastructure_devices)) {
            Text(
                stringResource(R.string.nd_topo_infrastructure_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (infrastructure.isEmpty()) {
                EvidenceEmpty(stringResource(R.string.nd_topo_infrastructure_empty), stringResource(R.string.nd_topo_infrastructure_empty_hint))
            } else {
                infrastructure.groupBy { it.kind }.forEach { (kind, rows) ->
                    Text(stringResource(R.string.nd_topo_kind_count, stringResource(kind.label), rows.size), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    rows.forEach { DeviceEvidenceCard(it, stringResource(R.string.nd_topo_kind_evidence, stringResource(kind.label))) { onOpenDevice(it.id) } }
                }
            }
        }
        SectionCard(stringResource(R.string.nd_topo_neighbors_title)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                SummaryMetric(stringResource(R.string.nd_topo_fresh_neighbors), freshNeighbors.toString(), Modifier.weight(1f))
                SummaryMetric(stringResource(R.string.nd_topo_stale_neighbors), staleNeighbors.toString(), Modifier.weight(1f))
            }
            Text(
                stringResource(R.string.nd_topo_neighbor_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (neighbors.isEmpty()) {
                EvidenceEmpty(stringResource(R.string.nd_topo_neighbor_empty), stringResource(R.string.nd_topo_neighbor_empty_hint))
            } else {
                neighbors.groupBy { it.iface.ifBlank { unknownInterface } }.toSortedMap().forEach { (iface, rows) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Icon(Icons.Default.Lan, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text(iface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("· ${rows.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    rows.forEach { DeviceEvidenceCard(it, stringResource(R.string.nd_topo_neighbor_evidence, it.linkAgeMin?.let { age -> stringResource(R.string.nd_age_min, age) } ?: notAvailable)) { onOpenDevice(it.id) } }
                }
            }
        }

        SectionCard(stringResource(R.string.nd_topo_bridge_title)) {
            Text(
                stringResource(R.string.nd_topo_bridge_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (learned.isEmpty()) {
                EvidenceEmpty(stringResource(R.string.nd_topo_bridge_empty), stringResource(R.string.nd_topo_bridge_empty_hint))
            } else {
                learned.groupBy { it.attachmentPort ?: unknownPort }.toSortedMap().forEach { (port, rows) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Icon(Icons.Default.Lan, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                        Text(port, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.nd_topo_mac_count, rows.size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    rows.forEach { DeviceEvidenceCard(it, stringResource(R.string.nd_topo_bridge_evidence)) { onOpenDevice(it.id) } }
                }
            }
        }

        SectionCard(stringResource(R.string.nd_topo_unlinked_section)) {
            Text(
                stringResource(R.string.nd_topo_unlinked_note_ar),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (unlinked.isEmpty()) {
                Text(stringResource(R.string.nd_topo_unlinked_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                unlinked.forEach { DeviceRow(it, { onOpenDevice(it.id) }) }
            }
        }
    }
}

@Composable
private fun SummaryMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(Dimens.RadiusMD),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EvidenceEmpty(title: String, hint: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceEvidenceCard(device: DeviceUi, evidence: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(Dimens.RadiusMD),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            Modifier.padding(Dimens.SpaceMD),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Icon(device.kind.icon(), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(device.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(device.ip, device.mac).joinToString(" · ").ifBlank { stringResource(R.string.nd_topo_addresses_unknown) }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(evidence, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                device.topologyEvidence.forEach { relation ->
                    Text("${relation.layer} · ${(relation.confidence * 100).toInt()}% · ${relation.source.code}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    Text(relation.explanation, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                device.remoteInterface?.takeIf { it.isNotBlank() }?.let {
                    Text(stringResource(R.string.nd_topo_remote_interface, it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            ConnDot(device.conn)
        }
    }
}
