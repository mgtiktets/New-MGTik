package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterPanel
import ps.mgtik.hotspot.ui.screens.modules.CenterStat
import ps.mgtik.hotspot.ui.screens.modules.CenterBadge
import ps.mgtik.hotspot.data.walled.AppRules
import ps.mgtik.hotspot.domain.walled.AllowedApp
import ps.mgtik.hotspot.domain.walled.AppAccess
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.AppAccessViewModel
import java.util.UUID

/** S56 - تطبيقات مسموحة قبل تسجيل الدخول إلى Hotspot. */
@Composable
fun S56_AppAccessScreen(onBack: () -> Unit, viewModel: AppAccessViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    var editing by remember { mutableStateOf<AllowedApp?>(null) }
    var confirm by remember { mutableStateOf<Int?>(null) }
    val status = state.status
    val enabled = state.apps.count { it.enabled }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(R.string.wall_title)) },
            navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.teth_back), onClick = onBack) }
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.busy) item { MgtikLinearProgress(Modifier.fillMaxWidth()) }
            state.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            item {
                CenterPanel {
                        val active = status?.rules == AppRules.IN_SYNC
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CenterStat(enabled.toString(), stringResource(R.string.shc_apps_enabled), Modifier.weight(1f))
                            CenterStat(status?.learned?.values?.sum()?.toString(), stringResource(R.string.shc_learned), Modifier.weight(1f))
                            if (status != null) CenterBadge(stringResource(if (active) R.string.shc_running else R.string.shc_idle), active)
                        }
                        Text(
                            stringResource(when (status?.rules) {
                                AppRules.IN_SYNC -> R.string.wall_st_on
                                AppRules.OUT_OF_SYNC -> R.string.wall_st_stale
                                AppRules.ABSENT -> R.string.wall_st_absent
                                null -> R.string.teth_r_unknown
                            }), style = MaterialTheme.typography.titleMedium
                        )
                        if (status != null && !status.hasHotspot) Text(stringResource(R.string.wall_no_hotspot), color = MaterialTheme.colorScheme.error)
                        if (status != null && !status.dnsForClients) Text(stringResource(R.string.wall_no_dns), color = MaterialTheme.colorScheme.error)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { confirm = R.string.teth_publish }, enabled = !state.busy && enabled > 0 && status?.hasHotspot == true) {
                                Text(stringResource(R.string.teth_publish))
                            }
                            TextButton(onClick = { confirm = R.string.teth_unpublish }, enabled = !state.busy) { Text(stringResource(R.string.teth_unpublish)) }
                        }
                        TextButton(onClick = { viewModel.refresh() }, enabled = !state.busy) { Text(stringResource(R.string.wall_refresh)) }
                }
            }
            item { Text(stringResource(R.string.wall_how), style = MaterialTheme.typography.bodySmall) }
            item { Button(onClick = { editing = AllowedApp("custom-" + UUID.randomUUID().toString().take(8), "", true, emptyList(), emptyList(), AppAccess.DEFAULT_PORTS) }) { Text(stringResource(R.string.wall_add)) } }
            items(state.apps, key = { it.id }) { app ->
                CenterCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(app.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Switch(app.enabled, { viewModel.save(app.copy(enabled = it)) }, enabled = !state.busy)
                        }
                        Text((app.domains + app.cidrs).take(4).joinToString("، "), style = MaterialTheme.typography.bodySmall)
                        if (app.enabled && status?.rules == AppRules.IN_SYNC) {
                            Text(stringResource(R.string.wall_learned, status.learned[app.id] ?: 0), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { editing = app }) { Text(stringResource(R.string.teth_edit)) }
                    }
                }
            }
        }
    }

    editing?.let { app ->
        EditDialog(app, isCustom = AppAccess.presets.none { it.id == app.id }, onDismiss = { editing = null },
            onDelete = { viewModel.delete(app); editing = null }) { viewModel.save(it); editing = null }
    }
    confirm?.let { action ->
        MgtikAlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(action)) },
            text = { Text(stringResource(R.string.wall_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    if (action == R.string.teth_publish) viewModel.publish() else viewModel.unpublish()
                    confirm = null
                }) { Text(stringResource(action)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.teth_cancel)) } }
        )
    }
}

@Composable
private fun EditDialog(app: AllowedApp, isCustom: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (AllowedApp) -> Unit) {
    var name by remember { mutableStateOf(app.name) }
    var targets by remember { mutableStateOf((app.domains + app.cidrs).joinToString("\n")) }
    var ports by remember { mutableStateOf(app.ports.joinToString("\n")) }
    val lines = targets.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val cidrs = lines.mapNotNull { AppAccess.cidr(it) }
    val domains = lines.filter { AppAccess.cidr(it) == null }.mapNotNull { AppAccess.domain(it) }
    val bad = lines.filter { AppAccess.cidr(it) == null && AppAccess.domain(it) == null }
    val portLines = ports.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val result = app.copy(name = name.trim(), domains = domains.distinct(), cidrs = cidrs.distinct(), ports = portLines.mapNotNull { AppAccess.port(it) }.distinct())
    val valid = bad.isEmpty() && portLines.all { AppAccess.port(it) != null } && AppAccess.isValid(result)
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (app.name.isEmpty()) R.string.wall_add else R.string.teth_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.wall_name)) }, singleLine = true)
                OutlinedTextField(targets, { targets = it }, label = { Text(stringResource(R.string.wall_targets)) })
                OutlinedTextField(ports, { ports = it }, label = { Text(stringResource(R.string.wall_ports)) })
                if (bad.isNotEmpty()) Text(stringResource(R.string.wall_bad, bad.joinToString("، ")), color = MaterialTheme.colorScheme.error)
                if (domains.any { AppAccess.isBroad(it) }) Text(stringResource(R.string.wall_broad), color = MaterialTheme.colorScheme.error)
                if (isCustom && app.name.isNotEmpty()) TextButton(onClick = onDelete) { Text(stringResource(R.string.teth_delete)) }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onSave(result) }) { Text(stringResource(R.string.teth_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.teth_cancel)) } }
    )
}
