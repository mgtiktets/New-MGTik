package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApps
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.HotspotAllowedAppsViewModel
import java.util.UUID

@Composable
fun S58_HotspotAllowedAppsScreen(
    onBack: () -> Unit,
    viewModel: HotspotAllowedAppsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var profileMenu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<HotspotAllowedApp?>(null) }
    var confirmApply by remember { mutableStateOf(false) }
    var confirmRollback by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.hsapps_title)) },
                navigationIcon = {
                    MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.hsapps_back), onClick = onBack)
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.loading || state.busy) item { MgtikLinearProgress(Modifier.fillMaxWidth()) }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.hsapps_choose_profile), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BoxProfileMenu(
                                selected = state.selectedProfile,
                                expanded = profileMenu,
                                onExpanded = { profileMenu = it },
                                profiles = state.profiles.map { it.name },
                                onSelect = viewModel::selectProfile,
                                modifier = Modifier.weight(1f)
                            )
                            MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = stringResource(R.string.hsapps_refresh), onClick = viewModel::refresh, enabled = !state.busy)
                        }
                        Text(
                            stringResource(R.string.hsapps_explainer),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (state.activeOnRouter) {
                            Text(
                                if (state.rollbackAvailable) stringResource(R.string.hsapps_active_rollback)
                                else stringResource(R.string.hsapps_active_no_rollback),
                                color = if (state.rollbackAvailable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
            if (state.profiles.isEmpty() && !state.loading) {
                item { Text(stringResource(R.string.hsapps_no_profiles)) }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.hsapps_apps), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.hsapps_apps_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(onClick = {
                        editing = HotspotAllowedApp("custom-" + UUID.randomUUID().toString().take(8), "", false, emptyList())
                    }, enabled = !state.busy && !state.activeOnRouter) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Text(stringResource(R.string.hsapps_add))
                    }
                }
            }
            items(state.apps, key = { it.id }) { app ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(app.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(stringResource(R.string.hsapps_domain_count, app.domains.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = app.enabled,
                                onCheckedChange = { viewModel.setEnabled(app.id, it) },
                                enabled = !state.busy && !state.activeOnRouter
                            )
                        }
                        Text(
                            app.domains.joinToString("، ").ifBlank { stringResource(R.string.hsapps_no_domains) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { editing = app }, enabled = !state.busy && !state.activeOnRouter) { Text(stringResource(R.string.hsapps_edit_domains)) }
                            if (app.id.startsWith("custom-")) {
                                TextButton(onClick = { viewModel.deleteCustomApp(app.id) }, enabled = !state.busy && !state.activeOnRouter) { Text(stringResource(R.string.hsapps_delete)) }
                            }
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.hsapps_review_execute), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(R.string.hsapps_local_only),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = viewModel::preview,
                            enabled = state.selectedProfile != null && !state.busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.hsapps_preview)) }
                        if (state.activeOnRouter && state.rollbackAvailable) {
                            OutlinedButton(
                                onClick = { confirmRollback = true },
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.hsapps_rollback)) }
                        }
                    }
                }
            }
            state.error?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
            state.message?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            }
            state.preview?.let { plan ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.hsapps_preview_version, plan.routerVersion), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.hsapps_profile_fmt, plan.profileName))
                            Text(stringResource(R.string.hsapps_user_list_fmt, plan.sourceList))
                            plan.blockingReason?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                            }
                            plan.warnings.forEach { Text(stringResource(R.string.hsapps_warning_fmt, it), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall) }
                            if (plan.commands.isEmpty() && plan.isValid) {
                                Text(stringResource(R.string.hsapps_no_changes))
                            }
                            Text(stringResource(R.string.hsapps_commands_after_approval), fontWeight = FontWeight.SemiBold)
                            if (plan.commands.isEmpty()) {
                                Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                Column(
                                    Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    plan.commands.forEach { command ->
                                        Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            if (plan.isValid && plan.hasChanges) {
                                Button(onClick = { confirmApply = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.hsapps_apply))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { app ->
        AllowedAppEditor(
            initial = app,
            onDismiss = { editing = null },
            onSave = { saved -> viewModel.saveApp(saved); editing = null }
        )
    }
    if (confirmApply) {
        MgtikAlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text(stringResource(R.string.hsapps_confirm_apply)) },
            text = { Text(stringResource(R.string.hsapps_apply_body)) },
            confirmButton = {
                TextButton(onClick = { confirmApply = false; viewModel.applyPreview() }) { Text(stringResource(R.string.hsapps_yes_apply)) }
            },
            dismissButton = { TextButton(onClick = { confirmApply = false }) { Text(stringResource(R.string.hsapps_cancel)) } }
        )
    }
    if (confirmRollback) {
        MgtikAlertDialog(
            onDismissRequest = { confirmRollback = false },
            title = { Text(stringResource(R.string.hsapps_confirm_rollback)) },
            text = { Text(stringResource(R.string.hsapps_rollback_body)) },
            confirmButton = {
                TextButton(onClick = { confirmRollback = false; viewModel.rollback() }) { Text(stringResource(R.string.hsapps_rollback_action)) }
            },
            dismissButton = { TextButton(onClick = { confirmRollback = false }) { Text(stringResource(R.string.hsapps_cancel)) } }
        )
    }
}

@Composable
private fun BoxProfileMenu(
    selected: String?,
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit,
    profiles: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    androidx.compose.foundation.layout.Box(modifier) {
        OutlinedButton(onClick = { onExpanded(true) }, enabled = profiles.isNotEmpty()) {
            Text(selected ?: stringResource(R.string.hsapps_choose_profile_hint))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpanded(false) }) {
            profiles.forEach { profile ->
                DropdownMenuItem(
                    text = { Text(profile) },
                    onClick = { onSelect(profile); onExpanded(false) }
                )
            }
        }
    }
}

@Composable
private fun AllowedAppEditor(
    initial: HotspotAllowedApp,
    onDismiss: () -> Unit,
    onSave: (HotspotAllowedApp) -> Unit
) {
    var name by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    var domainsText by rememberSaveable(initial.id) { mutableStateOf(initial.domains.joinToString("\n")) }
    val normalized = domainsText.lineSequence().mapNotNull(HotspotAllowedApps::domain).distinct().toList()
    val invalid = domainsText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
        .filter { HotspotAllowedApps.domain(it) == null }.toList()
    val candidate = initial.copy(name = name.trim(), domains = normalized)
    val valid = HotspotAllowedApps.isValid(candidate) && invalid.isEmpty()

    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.name.isBlank()) stringResource(R.string.hsapps_add_app) else stringResource(R.string.hsapps_edit_app_fmt, initial.name)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ps.mgtik.hotspot.ui.designsystem.MgtikTextField(value = name, onValueChange = { name = it }, label = stringResource(R.string.hsapps_app_name))
                OutlinedTextField(
                    domainsText, { domainsText = it },
                    label = { Text(stringResource(R.string.hsapps_domains_label)) },
                    supportingText = { Text(stringResource(R.string.hsapps_domains_help)) },
                    minLines = 4, modifier = Modifier.fillMaxWidth()
                )
                if (invalid.isNotEmpty()) {
                    Text(stringResource(R.string.hsapps_invalid_domains_fmt, invalid.joinToString("، ")), color = MaterialTheme.colorScheme.error)
                }
                if (normalized.any { it in setOf("google.com", "googleapis.com", "gstatic.com", "facebook.com", "fbcdn.net", "cloudflare.com", "amazonaws.com") }) {
                    Text(stringResource(R.string.hsapps_shared_domain_warning), color = MaterialTheme.colorScheme.tertiary)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(candidate) }, enabled = valid) { Text(stringResource(R.string.hsapps_save_local)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.hsapps_cancel)) } }
    )
}
