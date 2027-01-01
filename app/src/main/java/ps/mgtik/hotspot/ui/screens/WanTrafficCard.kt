package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.domain.network.BalanceKind
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.center.InfoRow
import ps.mgtik.hotspot.ui.components.center.SectionCard
import ps.mgtik.hotspot.ui.viewmodel.WanTrafficViewModel
import java.util.Locale

private fun amount(value: Long?, units: List<String>, base: Double): String {
    if (value == null) return "—"
    var v = value.toDouble()
    var i = 0
    while (v >= base && i < units.lastIndex) { v /= base; i++ }
    return String.format(Locale.ENGLISH, if (i == 0) "%.0f %s" else "%.1f %s", v, units[i])
}

private fun volume(bytes: Long?) = amount(bytes, listOf("B", "KB", "MB", "GB", "TB"), 1024.0)
private fun flow(bps: Long?) = amount(bps, listOf("bps", "Kbps", "Mbps", "Gbps"), 1000.0)

/** حجم ترافيك منافذ المزودين في النظرة العامة. rx = تنزيل وtx = رفع من منظور الراوتر على منفذ WAN. */
@Composable
internal fun WanTrafficCard(viewModel: WanTrafficViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.poll() } }

    SectionCard(stringResource(R.string.wt_title), icon = Icons.Default.SwapVert) {
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.failed) Text(stringResource(R.string.wt_failed), color = MaterialTheme.colorScheme.error)
        val method = when (state.balancing.kind) {
            BalanceKind.PCC -> "PCC"
            BalanceKind.NTH -> "NTH"
            BalanceKind.MIXED -> "PCC + NTH"
            BalanceKind.NONE -> null
        }
        method?.let { InfoRow(stringResource(R.string.spt_balancing), it) }
        if (!state.loading && !state.failed && state.rows.isEmpty()) Text(stringResource(R.string.net_no_wan))
        state.rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            Text(row.iface, style = MaterialTheme.typography.titleSmall)
            if (!row.running) Text(stringResource(R.string.wt_down), color = MaterialTheme.colorScheme.error)
            InfoRow(stringResource(R.string.wt_total), "↓ ${volume(row.rxBytes)}   ↑ ${volume(row.txBytes)}")
            InfoRow(stringResource(R.string.wt_now), "↓ ${flow(row.rxBps)}   ↑ ${flow(row.txBps)}")
            row.sharePercent?.let { InfoRow(stringResource(R.string.wt_share), "$it%") }
        }
        if (state.rows.isNotEmpty()) Text(stringResource(R.string.wt_note), style = MaterialTheme.typography.bodySmall)
    }
}
