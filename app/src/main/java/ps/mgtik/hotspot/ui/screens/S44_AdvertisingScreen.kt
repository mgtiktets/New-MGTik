package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.advertising.*
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.AdDraft
import ps.mgtik.hotspot.ui.viewmodel.AdvertisingViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** وجهات الشاشة الداخلية. المحرر يحمل المسودة؛ المعرض يطبّق القالب على [base] إن وُجدت أو يُنشئ إعلاناً جديداً. */
private sealed interface Route {
    object Ads : Route
    data class Gallery(val base: AdDraft?, val editingId: String?) : Route
    data class Editor(val id: String?, val draft: AdDraft) : Route
}

/**
 * S44 - إدارة الإعلانات الديناميكية: قائمة الإعلانات المنشورة، معرض القوالب، والمحرر.
 * الحالة المعروضة هي الحالة الفعلية المكتشفة من الراوتر، لا السجل المحلي وحده.
 */
@Composable
fun S44_AdvertisingScreen(onBack: () -> Unit, viewModel: AdvertisingViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    var route by remember { mutableStateOf<Route>(Route.Ads) }
    var templateToSave by remember { mutableStateOf<AdDraft?>(null) }
    val current = route
    BackHandler(enabled = current !is Route.Ads) {
        route = when (current) {
            is Route.Gallery -> if (current.base != null) Route.Editor(current.editingId, current.base) else Route.Ads
            else -> Route.Ads
        }
    }

    val titleRes = when (current) {
        Route.Ads -> R.string.ads_title
        is Route.Gallery -> R.string.ads_gallery_title
        is Route.Editor -> if (current.id == null) R.string.ads_editor_new else R.string.ads_editor_edit
    }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(titleRes)) },
                navigationIcon = {
                    IconButton(onClick = {
                        when (current) {
                            Route.Ads -> onBack()
                            is Route.Gallery -> route = if (current.base != null) Route.Editor(current.editingId, current.base) else Route.Ads
                            is Route.Editor -> route = Route.Ads
                        }
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.umdb_back)) }
                },
                actions = {
                    if (state.busy) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    else if (current is Route.Ads) IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.ads_refresh))
                    }
                }
            )
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (current) {
                Route.Ads -> AdList(
                    state, viewModel,
                    onNew = { route = Route.Gallery(null, null) },
                    onEdit = { ad -> route = Route.Editor(ad.record.id, AdDraft.from(ad.record)) }
                )
                is Route.Gallery -> TemplateGallery(
                    viewModel, state.userTemplates,
                    onPick = { t ->
                        route = if (current.base == null) Route.Editor(null, AdDraft.from(t))
                        else Route.Editor(current.editingId, current.base.applyTemplate(t))
                    }
                )
                is Route.Editor -> {
                    val defaultName = stringResource(kindRes(current.draft.spec.kind))
                    key(current) {
                        AdEditor(
                            initial = current.draft,
                            isNew = current.id == null,
                            installed = state.ads.firstOrNull { it.record.id == current.id }?.record?.installedAt != null,
                            busy = state.busy,
                            onSave = { d, install ->
                                val name = d.name.trim().ifBlank { defaultName }
                                if (current.id == null) viewModel.create(name, d.spec, install) { route = Route.Ads }
                                else viewModel.save(current.id, name, d.spec, install) { route = Route.Ads }
                            },
                            onSaveTemplate = { templateToSave = it },
                            onChangeTemplate = { d -> route = Route.Gallery(d, current.id) }
                        )
                    }
                }
            }
        }
    }

    templateToSave?.let { d ->
        var name by remember(d) { mutableStateOf(d.name) }
        AlertDialog(
            onDismissRequest = { templateToSave = null },
            title = { Text(stringResource(R.string.ads_template_save_title)) },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(AdLimits.MAX_NAME) }, singleLine = true,
                    label = { Text(stringResource(R.string.ads_f_template_name)) }
                )
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    viewModel.saveTemplate(name.trim(), d.spec)
                    templateToSave = null
                }) { Text(stringResource(R.string.ads_save_local)) }
            },
            dismissButton = { TextButton(onClick = { templateToSave = null }) { Text(stringResource(R.string.ads_cancel)) } }
        )
    }

    state.confirm?.let { c ->
        val (title, body, ok) = when (c) {
            AdvertisingViewModel.Confirm.Overwrite -> Triple(R.string.ads_overwrite_title, R.string.ads_overwrite_body, R.string.ads_overwrite_confirm)
            AdvertisingViewModel.Confirm.RestorePage -> Triple(R.string.ads_restore_title, R.string.ads_restore_body, R.string.ads_restore_confirm)
            is AdvertisingViewModel.Confirm.RemoveUnknown -> Triple(R.string.ads_unknown_title, R.string.ads_unknown_body, R.string.ads_remove)
            is AdvertisingViewModel.Confirm.RemoveFromRouter -> Triple(R.string.ads_unpublish_title, R.string.ads_unpublish_body, R.string.ads_unpublish)
            is AdvertisingViewModel.Confirm.DeleteLocal -> Triple(R.string.ads_delete_title, R.string.ads_delete_body, R.string.ads_delete)
            is AdvertisingViewModel.Confirm.DeleteTemplate -> Triple(R.string.ads_template_delete_title, R.string.ads_template_delete_body, R.string.ads_delete)
        }
        AlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = { TextButton(onClick = viewModel::confirmAction) { Text(stringResource(ok)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.ads_cancel)) } }
        )
    }
    state.pickPage?.let { candidates ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(R.string.ads_pick_page_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.ads_pick_page_body))
                    candidates.forEach { c ->
                        TextButton(onClick = { viewModel.pickPage(c.path) }) { Text(c.path + "  (" + c.servers.joinToString() + ")") }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.ads_cancel)) } }
        )
    }
}

// ───────────────────────── قائمة الإعلانات ─────────────────────────

@Composable
private fun AdList(state: AdvertisingViewModel.UiState, vm: AdvertisingViewModel, onNew: () -> Unit, onEdit: (StoredAd) -> Unit) {
    LaunchedEffect(Unit) { vm.refresh() }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        item { Spacer(Modifier.height(Dimens.SpaceSM)) }
        state.msg?.let { m -> item { MessageCard(m, vm::clearMessage) } }
        item {
            Button(onClick = onNew, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ads_new_ad)) }
        }
        if (state.unknownIds.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Text(stringResource(R.string.ads_unknown_banner, state.unknownIds.size), style = MaterialTheme.typography.bodyMedium)
                        state.unknownIds.forEach { id ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(id, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { vm.ask(AdvertisingViewModel.Confirm.RemoveUnknown(id)) }) { Text(stringResource(R.string.ads_remove)) }
                            }
                        }
                    }
                }
            }
        }
        if (state.loaded && state.ads.isEmpty()) {
            item { Text(stringResource(R.string.ads_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(state.ads, key = { it.record.id }) { ad ->
            AdCard(ad, state.detections[ad.record.id], state.busy, vm, onEdit = { onEdit(ad) })
        }
        item {
            OutlinedButton(onClick = { vm.ask(AdvertisingViewModel.Confirm.RestorePage) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ads_restore_btn))
            }
        }
        item { Spacer(Modifier.height(Dimens.SpaceMD)) }
    }
}

@Composable
private fun AdCard(ad: StoredAd, detection: AdDetection?, busy: Boolean, vm: AdvertisingViewModel, onEdit: () -> Unit) {
    val r = ad.record
    val status = detection?.status ?: ad.installStatus
    val installed = r.installedAt != null
    val title = r.name.ifBlank { stringResource(kindRes(r.spec.kind)) }
    val copyName = stringResource(R.string.ads_copy_name, title)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(stringResource(kindRes(r.spec.kind)) + " \u2022 " + stringResource(placementRes(r.spec.placement)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusChip(status)
            }
            if (detection?.hostChanged == true) Text("\u26A0 " + stringResource(R.string.ads_host_changed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            ad.lastCheckedAt?.let {
                Text(stringResource(R.string.ads_last_checked, SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(it))), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (installed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.ads_active_switch), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = r.enabled, onCheckedChange = { vm.setEnabled(r.id, it) }, enabled = !busy)
                }
            }
            Row(Modifier.horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = onEdit, enabled = !busy) { Text(stringResource(R.string.ads_edit)) }
                if (!installed) Button(onClick = { vm.install(r.id) }, enabled = !busy) { Text(stringResource(R.string.ads_save_install)) }
                else OutlinedButton(onClick = { vm.resetViews(r.id) }, enabled = !busy) { Text(stringResource(R.string.ads_rules_reset_btn)) }
                OutlinedButton(onClick = { vm.duplicate(r.id, copyName) }, enabled = !busy) { Text(stringResource(R.string.ads_duplicate)) }
                if (installed) TextButton(onClick = { vm.ask(AdvertisingViewModel.Confirm.RemoveFromRouter(r.id)) }, enabled = !busy) { Text(stringResource(R.string.ads_unpublish)) }
                else TextButton(onClick = { vm.ask(AdvertisingViewModel.Confirm.DeleteLocal(r.id)) }, enabled = !busy) { Text(stringResource(R.string.ads_delete)) }
            }
        }
    }
}

@Composable
private fun Modifier.horizontalScrollRow(): Modifier = this.horizontalScroll(rememberScrollState())

@Composable
private fun StatusChip(status: AdInstallStatus) {
    val (bg, fg) = when (status) {
        AdInstallStatus.INSTALLED, AdInstallStatus.UPDATED -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        AdInstallStatus.MODIFIED_EXTERNALLY, AdInstallStatus.ERROR, AdInstallStatus.MISSING -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(color = bg, contentColor = fg, shape = MaterialTheme.shapes.small) {
        Text(stringResource(statusRes(status)), Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun MessageCard(msg: AdvertisingViewModel.Msg, onDismiss: () -> Unit) {
    val isError = msg is AdvertisingViewModel.Msg.Err
    val text = when (msg) {
        is AdvertisingViewModel.Msg.Ok -> stringResource(msg.res)
        is AdvertisingViewModel.Msg.Err -> {
            val res = errorRes(msg.code)
            if (res != null) stringResource(res) else stringResource(R.string.ads_err_generic, msg.detail ?: msg.code)
        }
    }
    Card(colors = CardDefaults.cardColors(containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ads_dismiss)) }
        }
    }
}

// ───────────────────────── معرض القوالب ─────────────────────────

@Composable
private fun TemplateGallery(vm: AdvertisingViewModel, userTemplates: List<AdTemplate>, onPick: (AdTemplate) -> Unit) {
    var kind by remember { mutableStateOf<AdKind?>(null) }
    var preview by remember { mutableStateOf<AdTemplate?>(null) }
    val builtIn = remember { vm.builtInTemplates() }
    val all = (builtIn + userTemplates).filter { kind == null || it.spec.kind == kind }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(Dimens.SpaceMD).horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            FilterChip(selected = kind == null, onClick = { kind = null }, label = { Text(stringResource(R.string.ads_filter_all)) })
            AdKind.values().forEach { k -> FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(stringResource(kindRes(k))) }) }
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            items(all, key = { it.id }) { t ->
                val name = templateNameRes(t.nameKey)?.let { stringResource(it) } ?: t.name
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(stringResource(kindHintRes(t.spec.kind)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(kindRes(t.spec.kind)) + " \u2022 " + stringResource(placementRes(t.spec.placement)) +
                            if (t.builtIn) "" else " \u2022 " + stringResource(R.string.ads_my_template), style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { onPick(t) }) { Text(stringResource(R.string.ads_use_template)) }
                            OutlinedButton(onClick = { preview = t }) { Text(stringResource(R.string.ads_preview_btn)) }
                            if (!t.builtIn) TextButton(onClick = { vm.ask(AdvertisingViewModel.Confirm.DeleteTemplate(t.id)) }) { Text(stringResource(R.string.ads_delete)) }
                        }
                    }
                }
            }
        }
    }

    preview?.let { t ->
        val html = remember(t) { AdPreview.page(t) }
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(templateNameRes(t.nameKey)?.let { stringResource(it) } ?: t.name) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { if (html != null) AdPreviewPanel(html) } },
            confirmButton = { TextButton(onClick = { preview = null; onPick(t) }) { Text(stringResource(R.string.ads_use_template)) } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text(stringResource(R.string.ads_cancel)) } }
        )
    }
}
