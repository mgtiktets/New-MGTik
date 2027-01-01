@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.weblogin.WlErr
import ps.mgtik.hotspot.domain.weblogin.WlKind
import ps.mgtik.hotspot.domain.weblogin.WlStatus
import ps.mgtik.hotspot.domain.weblogin.WlTimelineEntry
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.WebLoginBackupViewModel
import ps.mgtik.hotspot.ui.viewmodel.WlOk
import ps.mgtik.hotspot.ui.viewmodel.WlRestorePlan
import ps.mgtik.hotspot.ui.viewmodel.WlResult
import ps.mgtik.hotspot.ui.viewmodel.WlUiState

private val MaxWidth = 640.dp

/**
 * تبويب «صفحات الدخول» في مركز النسخ الاحتياطي: مسار مجلد Hotspot Web Login على الراوتر، إنشاء نسخة ZIP محلية، وسجل زمني لكل عملية مع الاستعادة
 * والحفظ خارج التطبيق والحذف. الفشل يظهر بسببه مع «إعادة المحاولة»؛ لا نسخة ناجحة تُسجَّل دون ملف سليم.
 */
@Composable
fun WebLoginBackupTab(viewModel: WebLoginBackupViewModel = hiltViewModel(key = "weblogin_backup")) {
    val s by viewModel.ui.collectAsState()
    var exportTarget by remember { mutableStateOf<WlTimelineEntry?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val e = exportTarget
        if (uri != null && e != null) viewModel.exportTo(e, uri)
        exportTarget = null
    }
    val canRun = s.connected && !s.busy

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = MaxWidth).fillMaxSize(), contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            item(key = "desc") { Text(stringResource(R.string.wl_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (!s.connected) item(key = "offline") { Banner(stringResource(R.string.wl_offline), error = false) }
            item(key = "dir") { DirCard(s, canRun, viewModel) }
            if (s.busy) item(key = "progress") { ProgressCard(s) }
            s.result?.let { r -> item(key = "result") { ResultCard(r, onRetry = viewModel::retry, onDismiss = viewModel::dismissResult) } }
            item(key = "timeline_t") { Text(stringResource(R.string.wl_timeline), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            if (s.timeline.isEmpty()) item(key = "empty") {
                Column(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wl_timeline_empty), fontWeight = FontWeight.Medium)
                    Text(stringResource(R.string.wl_timeline_empty_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else items(s.timeline, key = { it.id }) { e ->
                TimelineRow(e, present = e.fileName in s.present, canRun = canRun, onRestore = { viewModel.requestRestore(e) }, onExport = { exportTarget = e; exportLauncher.launch(e.fileName) }, onDelete = { viewModel.requestDelete(e) })
            }
        }
    }

    s.restorePlan?.let { RestorePlanDialog(it, onConfirm = viewModel::confirmRestore, onDismiss = viewModel::dismissRestore) }
    s.deleteTarget?.let { t ->
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text(stringResource(R.string.wl_delete_title)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) { Text(t.fileName, fontWeight = FontWeight.Bold); Text(stringResource(R.string.wl_delete_body)) } },
            confirmButton = { TextButton(onClick = viewModel::confirmDelete) { Text(stringResource(R.string.wl_action_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = viewModel::dismissDelete) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }
}

@Composable
private fun Banner(text: String, error: Boolean) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer)) {
        Text(text, Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DirCard(s: WlUiState, canRun: Boolean, vm: WebLoginBackupViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            OutlinedTextField(
                value = s.dirText, onValueChange = vm::onDirChange, singleLine = true, enabled = !s.busy, isError = !s.dirValid,
                label = { Text(stringResource(R.string.wl_dir_label)) },
                supportingText = { Text(stringResource(if (s.dirValid) R.string.wl_dir_hint else R.string.wl_dir_invalid)) },
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
                modifier = Modifier.fillMaxWidth()
            )
            if (s.suggestions.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    s.suggestions.forEach { d -> AssistChip(onClick = { vm.onDirChange(d) }, enabled = !s.busy, label = { Text(d) }) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = vm::detect, enabled = s.connected && !s.busy && !s.detecting) {
                    if (s.detecting) CircularProgressIndicator(Modifier.padding(end = Dimens.SpaceSM).then(Modifier), strokeWidth = 2.dp)
                    Text(stringResource(R.string.wl_detect))
                }
                Button(onClick = vm::backup, enabled = canRun && s.dirValid, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.wl_backup_now)) }
            }
        }
    }
}

@Composable
private fun ProgressCard(s: WlUiState) {
    val p = s.progress
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            if (p == null) {
                Text(stringResource(R.string.wl_busy), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                Text(stringResource(if (p.op == ps.mgtik.hotspot.domain.routerbackup.RbOp.WEBLOGIN_RESTORE) R.string.wl_op_restore else R.string.wl_op_backup) + " · " + stringResource(wlStageRes(p.stage)), fontWeight = FontWeight.Bold)
                p.label?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (p.total > 0) LinearProgressIndicator(progress = { (p.done.toFloat() / p.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ResultCard(r: WlResult, onRetry: () -> Unit, onDismiss: () -> Unit) {
    when (r) {
        is WlResult.Ok -> Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (r.kind) {
                        WlOk.BACKUP -> stringResource(R.string.wl_n_backup_ok, r.arg)
                        WlOk.RESTORE -> stringResource(R.string.wl_n_restore_ok, r.arg)
                        WlOk.DELETED -> stringResource(R.string.wl_n_deleted, r.arg)
                        WlOk.EXPORTED -> stringResource(R.string.wl_n_exported)
                    }, Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.wl_dismiss)) }
            }
        }
        is WlResult.Failed -> Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Text(stringResource(R.string.wl_failed_title), fontWeight = FontWeight.Bold)
                Text(stringResource(wlErrorRes(r.code)))
                r.detail?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    if (r.retry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.wl_retry)) }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.wl_dismiss)) }
                }
            }
        }
    }
}

@Composable
private fun TimelineRow(e: WlTimelineEntry, present: Boolean, canRun: Boolean, onRestore: () -> Unit, onExport: () -> Unit, onDelete: () -> Unit) {
    val isCopy = e.kind != WlKind.RESTORE
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(stringResource(kindRes(e.kind)), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                val (statusRes, tone) = when (e.status) {
                    WlStatus.SUCCESS -> R.string.wl_status_success to StatusTone.SUCCESS
                    WlStatus.FAILED -> R.string.wl_status_failed to StatusTone.ERROR
                    WlStatus.ROLLED_BACK -> R.string.wl_status_rolled_back to StatusTone.WARNING
                }
                MgtikStatusChip(stringResource(statusRes), tone)
            }
            Text(bkcFormatDate(e.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(e.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.wl_row_meta, e.routerDir, e.fileCount, bkcSize(e.sizeBytes)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            e.detail?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            if (isCopy) {
                if (!present) Text(stringResource(R.string.wl_file_missing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    IconButton(onClick = onRestore, enabled = present && canRun) { Icon(Icons.Default.Restore, stringResource(R.string.wl_action_restore)) }
                    IconButton(onClick = onExport, enabled = present) { Icon(Icons.Default.FileDownload, stringResource(R.string.wl_action_export)) }
                    IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.wl_action_delete), tint = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

@Composable
private fun RestorePlanDialog(plan: WlRestorePlan, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var understood by remember(plan.entry.id) { mutableStateOf(false) }
    val m = plan.manifest
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wl_restore_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(plan.entry.fileName, fontWeight = FontWeight.Bold)
                when {
                    plan.errorCode != null -> {
                        Text(stringResource(R.string.wl_restore_invalid), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                        Text(stringResource(wlErrorRes(plan.errorCode)), color = MaterialTheme.colorScheme.error)
                        plan.errorDetail?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    m == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        CircularProgressIndicator(Modifier.padding(end = 0.dp), strokeWidth = 2.dp); Text(stringResource(R.string.wl_restore_checking))
                    }
                    else -> {
                        BkcMetric(stringResource(R.string.wl_restore_dir), m.routerDir)
                        BkcMetric(stringResource(R.string.wl_restore_date), bkcFormatDate(m.createdAt))
                        BkcMetric(stringResource(R.string.wl_restore_files), m.files.size.toString())
                        BkcMetric(stringResource(R.string.wl_restore_size), bkcSize(m.totalBytes))
                        Text(stringResource(R.string.wl_restore_effect), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.wl_restore_safety), style = MaterialTheme.typography.bodySmall)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.toggleable(value = understood, role = Role.Checkbox, onValueChange = { understood = it })) {
                            Checkbox(checked = understood, onCheckedChange = null); Text(stringResource(R.string.wl_restore_understand), Modifier.padding(start = Dimens.SpaceSM))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = m != null && understood) { Text(stringResource(R.string.wl_restore_confirm), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.umdb_cancel)) } }
    )
}

@StringRes
private fun kindRes(k: WlKind): Int = when (k) { WlKind.BACKUP -> R.string.wl_kind_backup; WlKind.SAFETY -> R.string.wl_kind_safety; WlKind.RESTORE -> R.string.wl_kind_restore }

@StringRes
private fun wlStageRes(stage: String): Int = when (stage) {
    "prepare" -> R.string.rb_stage_prepare; "download" -> R.string.rb_stage_download; "verify" -> R.string.rb_stage_verify
    "zip" -> R.string.wl_stage_zip; "save" -> R.string.rb_stage_save; "safety" -> R.string.rb_stage_safety
    "upload" -> R.string.rb_stage_upload; "restore" -> R.string.rb_stage_restore
    else -> R.string.umdb_stage_working
}

@StringRes
private fun wlErrorRes(code: String?): Int = when (code) {
    WlErr.BAD_PATH -> R.string.wl_e_bad_path
    WlErr.EMPTY -> R.string.wl_e_empty
    WlErr.TOO_LARGE -> R.string.wl_e_too_large
    WlErr.NO_LOGIN_PAGE -> R.string.wl_e_no_login
    WlErr.ROLLED_BACK -> R.string.wl_e_rolled_back
    WlErr.ROLLBACK_FAILED -> R.string.wl_e_rollback_failed
    DbErr.CORRUPT -> R.string.umdb_e_corrupt
    DbErr.NO_SPACE_LOCAL -> R.string.umdb_e_no_space_local
    else -> rbErrorRes(code)
}
