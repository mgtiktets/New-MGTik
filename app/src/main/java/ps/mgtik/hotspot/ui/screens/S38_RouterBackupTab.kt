@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.cleanup.CleanupUnits
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.routerbackup.*
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.RbNotice
import ps.mgtik.hotspot.ui.viewmodel.RbNoticeKind
import ps.mgtik.hotspot.ui.viewmodel.RouterBackupUiState
import ps.mgtik.hotspot.ui.viewmodel.RouterBackupViewModel

/**
 * تبويب «Router» في وحدة Backup: نسخ إعدادات RouterOS (.backup / .rsc) على الراوتر نفسه مع تنزيلها للهاتف ورفعها واستعادتها.
 * منفصل بصرياً (لون ثالثي وشارة) وتشغيلياً عن تبويب User Manager (.umb): لا يعرض ولا يلمس ملفات .umb.
 */
@Composable
fun RouterBackupTab(viewModel: RouterBackupViewModel = hiltViewModel(key = "router_backup")) {
    val s by viewModel.ui.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var downloadName by rememberSaveable { mutableStateOf<String?>(null) }

    val downloadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val n = downloadName
        if (uri != null && n != null) viewModel.downloadTo(n, uri)
        downloadName = null
    }
    val uploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) viewModel.uploadFrom(uri) }

    LaunchedEffect(s.pendingDownload) {
        s.pendingDownload?.let {
            downloadName = it
            downloadLauncher.launch(it.substringAfterLast('/'))
            viewModel.consumePendingDownload()
        }
    }

    val noticeText = s.notice?.let { rbNoticeMessage(it) }
    LaunchedEffect(s.notice) { if (noticeText != null) { snackbar.showSnackbar(noticeText); viewModel.consumeNotice() } }

    val busy = s.active != null
    val connected = s.connection == RouterConnectionState.CONNECTED
    val selectedFiles = s.files.filter { it.name in s.selected }

    // عمود واحد بعرض أقصى مريح: على التابلت والوضع الأفقي لا تتمدد البطاقات على كامل الشاشة
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxSize(),
            contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            item(key = "badge") { TypeBadge() }
            item(key = "overview") { RbOverview(s, onRefresh = viewModel::refresh, onHistory = { showHistory = true }, canCreate = connected && !busy, onCreate = { viewModel.openCreate(RouterFileKind.BINARY) }) }
            item(key = "stats") { RbStats(s) }
            s.info?.storage?.takeIf { it.isNotEmpty() }?.let { units -> item(key = "storage") { RbStorageCard(units) } }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Button(onClick = { viewModel.openCreate(RouterFileKind.BINARY) }, enabled = connected && !busy, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Backup, null); Text(stringResource(R.string.rb_create_backup), Modifier.padding(start = Dimens.SpaceSM), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = { viewModel.openCreate(RouterFileKind.SCRIPT) }, enabled = connected && !busy, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Description, null); Text(stringResource(R.string.rb_create_export), Modifier.padding(start = Dimens.SpaceSM), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    OutlinedButton(onClick = { uploadLauncher.launch(arrayOf("*/*")) }, enabled = connected && !busy, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.UploadFile, null); Text(stringResource(R.string.rb_upload), Modifier.padding(start = Dimens.SpaceSM))
                    }
                }
            }
            s.active?.let { a -> item(key = "progress") { RbProgressCard(a) } }
            item(key = "files_header") { Text(stringResource(R.string.rb_files_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            if (s.errorCode != null) item(key = "error") {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Text(stringResource(R.string.rb_read_error), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                        Text(stringResource(rbErrorRes(s.errorCode)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        s.errorMessage?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            if (s.selected.isNotEmpty()) item(key = "bulk") {
                RbBulkBar(
                    count = s.selected.size, single = s.selected.size == 1, busy = busy, connected = connected,
                    onDownload = { selectedFiles.firstOrNull()?.let { downloadName = it.name; downloadLauncher.launch(it.name.substringAfterLast('/')) } },
                    onRestore = { selectedFiles.firstOrNull()?.let { viewModel.requestRestore(it.name) } },
                    onDelete = viewModel::requestDelete, onClear = viewModel::clearSelection
                )
            }
            if (s.files.isEmpty() && !s.loading && s.errorCode == null) item(key = "empty") {
                MgtikEmptyStateWithAction(icon = Icons.Default.Backup, title = stringResource(R.string.rb_empty), hint = stringResource(R.string.rb_empty_hint), modifier = Modifier.fillMaxWidth())
            }
            items(s.files, key = { it.name }, contentType = { "rb_file" }) { f ->
                val temporary = RouterStorageRules.unitOf(f.name, s.info?.storage.orEmpty())?.volatile == true
                RbFileRow(f, temporary, checked = f.name in s.selected, enabled = !busy) { viewModel.toggle(f.name) }
            }
            item(key = "ftp_note") { Text(stringResource(R.string.umdb_ftp_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (showHistory) RbHistorySheet(s.operations) { showHistory = false }

    s.createForm?.let { f ->
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(if (f.kind == RouterFileKind.BINARY) R.string.rb_create_backup else R.string.rb_create_export)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    OutlinedTextField(
                        value = f.name, onValueChange = { v -> viewModel.updateCreate { it.copy(name = v.take(RouterBackupRules.MAX_NAME)) } }, singleLine = true,
                        label = { Text(stringResource(R.string.rb_name_label)) }, supportingText = { Text(stringResource(R.string.rb_name_hint)) }, modifier = Modifier.fillMaxWidth()
                    )
                    val units = s.info?.storage.orEmpty()
                    if (units.isNotEmpty()) {
                        Text(stringResource(R.string.rb_storage_choose), style = MaterialTheme.typography.labelLarge)
                        units.forEach { u ->
                            Row(
                                Modifier.fillMaxWidth().toggleable(value = f.directory == u.path, role = Role.RadioButton,
                                    onValueChange = { viewModel.updateCreate { it.copy(directory = u.path) } }),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = f.directory == u.path, onClick = null)
                                Column(Modifier.padding(start = Dimens.SpaceSM)) {
                                    Text(rbStorageName(u))
                                    Text(rbStorageSpace(u), style = MaterialTheme.typography.bodySmall,
                                        color = if (u.volatile) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.rb_download_after), Modifier.weight(1f))
                        Switch(checked = f.downloadAfter, onCheckedChange = { v -> viewModel.updateCreate { it.copy(downloadAfter = v) } })
                    }
                    if (f.kind == RouterFileKind.BINARY) {
                        OutlinedTextField(
                            value = f.password, onValueChange = { v -> viewModel.updateCreate { it.copy(password = v) } }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            label = { Text(stringResource(R.string.rb_password_label)) }, supportingText = { Text(stringResource(R.string.rb_password_note)) }, modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.rb_include_sensitive), Modifier.weight(1f))
                            Switch(checked = f.includeSensitive, onCheckedChange = { v -> viewModel.updateCreate { it.copy(includeSensitive = v) } })
                        }
                        Text(stringResource(R.string.rb_sensitive_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::confirmCreate) { Text(stringResource(R.string.rb_create_confirm)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }

    s.restoreConfirm?.let { c ->
        var understood by remember(c.file.name) { mutableStateOf(false) }
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(R.string.rb_restore_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Text(c.file.name, fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(if (c.file.kind == RouterFileKind.BINARY) R.string.rb_restore_binary_effect else R.string.rb_restore_script_effect),
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(stringResource(R.string.rb_restore_safety), style = MaterialTheme.typography.bodySmall)
                    if (c.file.kind == RouterFileKind.BINARY) OutlinedTextField(
                        value = c.password, onValueChange = viewModel::setRestorePassword, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.rb_restore_password)) }, modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = understood, onCheckedChange = { understood = it })
                        Text(stringResource(R.string.rb_restore_understand))
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::confirmRestore, enabled = understood) { Text(stringResource(R.string.rb_restore_confirm), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }

    if (s.deleteConfirm) MgtikAlertDialog(
        onDismissRequest = viewModel::dismissDialogs,
        title = { Text(stringResource(R.string.rb_delete_title)) },
        text = { Text(stringResource(R.string.rb_delete_body, s.selected.size)) },
        confirmButton = { TextButton(onClick = viewModel::confirmDelete) { Text(stringResource(R.string.umdb_delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.umdb_cancel)) } }
    )

    s.overwriteName?.let { n ->
        MgtikAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text(stringResource(R.string.rb_overwrite_title)) },
            text = { Text(stringResource(R.string.rb_overwrite_body, n)) },
            confirmButton = { TextButton(onClick = viewModel::confirmOverwrite) { Text(stringResource(R.string.umdb_overwrite_confirm)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }
}

// ───────────────────────── مكوّنات ─────────────────────────

@Composable
private fun TypeBadge() {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Text(
            stringResource(R.string.rb_router_badge), Modifier.padding(Dimens.SpaceMD),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer
        )
    }
}

@Composable
private fun RbOverview(s: RouterBackupUiState, onRefresh: () -> Unit, onHistory: () -> Unit, canCreate: Boolean, onCreate: () -> Unit) {
    val ctx = LocalContext.current
    val info = s.info
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.rb_overview), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val connText = when (s.connection) { RouterConnectionState.CONNECTED -> R.string.umdb_connected; null -> R.string.umdb_unknown; else -> R.string.umdb_disconnected }
                    Text(stringResource(connText), style = MaterialTheme.typography.labelLarge,
                        color = if (s.connection == RouterConnectionState.CONNECTED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                }
                IconButton(onClick = onHistory) { Icon(Icons.Default.History, stringResource(R.string.umdb_history)) }
                IconButton(onClick = onRefresh, enabled = !s.loading) { Icon(Icons.Default.Refresh, stringResource(R.string.umdb_refresh)) }
            }
            if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (info != null) {
                RbMetric(R.string.rb_ros_version, info.rosVersion.ifBlank { "--" } + " · " + info.major.name)
                if (info.identity.isNotBlank()) RbMetric(R.string.rb_identity, info.identity)
                RbMetric(R.string.rb_free_space, info.freeBytes?.let { Formatter.formatShortFileSize(ctx, it) } ?: "--")
            }
            val last = s.lastBackupSeconds
            RbMetric(R.string.rb_last_backup, last?.let { CleanupUnits.formatRouterTime(it) } ?: stringResource(R.string.rb_never))
            Freshness(last, s.info, canCreate, onCreate)
        }
    }
}

/**
 * مؤشر حداثة آخر نسخة: ≤ 7 أيام جيد، ≤ 30 تنبيه، غير ذلك (أو لا نسخة) تحذير مع زر «أنشئ نسخة الآن».
 * العمر بساعة الراوتر نفسها إن قُرئت (الملف وساعته على المحور نفسه)، وإلا بتوقيت الجهاز المحلي تقريباً. الألوان من الثيم (تدعم الوضع الداكن).
 */
@Composable
private fun Freshness(lastSeconds: Long?, info: RouterBackupInfo?, canCreate: Boolean, onCreate: () -> Unit) {
    val nowSeconds = info?.routerNowSeconds ?: java.time.LocalDateTime.now().toEpochSecond(java.time.ZoneOffset.UTC)
    val ageDays: Long? = lastSeconds?.let { (nowSeconds - it).coerceAtLeast(0) / 86_400 }
    val (color, text) = when {
        ageDays == null -> MaterialTheme.colorScheme.error to R.string.rb_fresh_bad
        ageDays <= 7 -> MaterialTheme.colorScheme.primary to R.string.rb_fresh_ok
        ageDays <= 30 -> MaterialTheme.colorScheme.tertiary to R.string.rb_fresh_warn
        else -> MaterialTheme.colorScheme.error to R.string.rb_fresh_bad
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(stringResource(text), style = MaterialTheme.typography.labelLarge, color = color)
    }
    if (ageDays == null || ageDays > 7) {
        OutlinedButton(onClick = onCreate, enabled = canCreate, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Backup, null); Text(stringResource(R.string.rb_create_now), Modifier.padding(start = Dimens.SpaceSM))
        }
    }
}

@Composable
private fun RbMetric(@StringRes label: Int, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = Dimens.SpaceMD))
    }
}

@Composable
private fun RbStats(s: RouterBackupUiState) {
    val ctx = LocalContext.current
    val items = listOf(
        R.string.rb_stat_files to s.stats.total.toString(), R.string.rb_stat_backups to s.stats.binary.toString(),
        R.string.rb_stat_exports to s.stats.script.toString(), R.string.rb_stat_size to Formatter.formatShortFileSize(ctx, s.stats.totalBytes)
    )
    // شاشة ضيقة: شبكة 2×2 بدل أربع بطاقات مضغوطة في صف
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val rows = if (maxWidth < 380.dp) items.chunked(2) else listOf(items)
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    row.forEach { (label, value) -> StatBox(label, value, Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun StatBox(@StringRes label: Int, value: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(Dimens.SpaceSM).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun RbProgressCard(a: RbProgress) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(rbOpRes(a.op)) + " · " + stringResource(rbStageRes(a.stage)), fontWeight = FontWeight.Bold)
            a.label?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (a.total > 0) LinearProgressIndicator(progress = { (a.done.toFloat() / a.total.toFloat()).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun RbBulkBar(count: Int, single: Boolean, busy: Boolean, connected: Boolean, onDownload: () -> Unit, onRestore: () -> Unit, onDelete: () -> Unit, onClear: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.umdb_selected_count, count), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton(onClick = onClear) { Text(stringResource(R.string.umdb_clear)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = onDownload, enabled = connected && !busy && single, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Download, stringResource(R.string.rb_download)) }
                OutlinedButton(onClick = onRestore, enabled = connected && !busy && single, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Restore, stringResource(R.string.rb_restore)) }
                OutlinedButton(onClick = onDelete, enabled = connected && !busy, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Delete, stringResource(R.string.umdb_delete)) }
            }
        }
    }
}

@Composable
private fun RbFileRow(f: RouterBackupFile, temporary: Boolean, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    // الصف كله قابل للنقر (هدف لمس كبير) ويُقرأ كخانة اختيار واحدة في قارئ الشاشة
    Card(Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })) {
        Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                Text(f.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(if (f.kind == RouterFileKind.BINARY) R.string.rb_kind_backup else R.string.rb_kind_script),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary
                )
                Text(
                    listOfNotNull(
                        f.sizeBytes?.let { Formatter.formatShortFileSize(ctx, it) },
                        f.createdAtSeconds?.let { CleanupUnits.formatRouterTime(it) } ?: f.createdRaw.takeIf { it.isNotBlank() }
                    ).joinToString(" · ").ifBlank { "--" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (temporary) Text(stringResource(R.string.rb_storage_volatile), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun rbStorageName(u: RouterStorage): String = when (u.kind) {
    StorageKind.INTERNAL -> stringResource(R.string.rb_storage_internal)
    StorageKind.FLASH -> stringResource(R.string.rb_storage_flash)
    StorageKind.EXTERNAL -> stringResource(R.string.rb_storage_external, u.path)
}

@Composable
private fun rbStorageSpace(u: RouterStorage): String {
    val ctx = LocalContext.current
    if (u.volatile) return stringResource(R.string.rb_storage_volatile)
    val free = u.freeBytes?.let { Formatter.formatShortFileSize(ctx, it) } ?: "--"
    val total = u.totalBytes?.let { Formatter.formatShortFileSize(ctx, it) } ?: "--"
    return stringResource(R.string.rb_storage_space, free, total)
}

@Composable
private fun RbStorageCard(units: List<RouterStorage>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.rb_storage_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            units.forEach { u ->
                Column {
                    Text(rbStorageName(u), fontWeight = FontWeight.Medium)
                    Text(rbStorageSpace(u), style = MaterialTheme.typography.bodySmall,
                        color = if (u.volatile) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    val total = u.totalBytes
                    val free = u.freeBytes
                    if (total != null && total > 0 && free != null) {
                        LinearProgressIndicator(progress = { (1f - free.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun RbHistorySheet(ops: List<RbOperation>, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.umdb_history), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (ops.isEmpty()) Text(stringResource(R.string.umdb_history_empty))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
                items(ops, key = { "${it.startedAtMillis}-${it.op}-${it.fileName}" }) { o ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                            Row {
                                Text(stringResource(rbOpRes(o.op)), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                Text(stringResource(if (o.result == RbResult.SUCCESS) R.string.umdb_res_success else R.string.umdb_status_failed),
                                    color = if (o.result == RbResult.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            }
                            Text(rbFormatDate(o.startedAtMillis) + " · " + (if (o.durationMs < 1000) "${o.durationMs}ms" else "${o.durationMs / 1000}s"), style = MaterialTheme.typography.bodySmall)
                            o.fileName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            if (!o.error.isNullOrBlank()) Text(o.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────── مساعدات ─────────────────────────

private val rbDateFmt: java.time.format.DateTimeFormatter = java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
private fun rbFormatDate(ms: Long): String = rbDateFmt.format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()))

@Composable
private fun rbNoticeMessage(n: RbNotice): String = when (n.kind) {
    RbNoticeKind.BACKUP_DONE -> stringResource(R.string.rb_n_backup_done, n.arg.orEmpty())
    RbNoticeKind.EXPORT_DONE -> stringResource(R.string.rb_n_export_done, n.arg.orEmpty())
    RbNoticeKind.DOWNLOADED -> stringResource(R.string.rb_n_downloaded, n.arg.orEmpty())
    RbNoticeKind.UPLOADED -> stringResource(R.string.rb_n_uploaded, n.arg.orEmpty())
    RbNoticeKind.RESTORED -> stringResource(R.string.rb_n_restored, n.arg.orEmpty())
    RbNoticeKind.RESTORE_SUBMITTED -> stringResource(R.string.rb_n_restore_submitted, n.arg.orEmpty())
    RbNoticeKind.DELETED -> stringResource(R.string.rb_n_deleted, n.arg.orEmpty())
    RbNoticeKind.DELETE_PARTIAL -> stringResource(R.string.rb_n_delete_partial, n.arg.orEmpty())
    RbNoticeKind.ERROR -> stringResource(rbErrorRes(n.code)) + n.arg?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
}

@StringRes
internal fun rbErrorRes(code: String?): Int = when (code) {
    RbErr.PERMISSION -> R.string.rb_e_permission
    RbErr.BAD_NAME -> R.string.rb_e_bad_name
    RbErr.BAD_TYPE -> R.string.rb_e_bad_type
    RbErr.TOO_LARGE -> R.string.rb_e_too_large
    DbErr.BUSY -> R.string.umdb_e_busy
    DbErr.NOT_CONNECTED -> R.string.umdb_e_not_connected
    DbErr.UNSUPPORTED -> R.string.umdb_e_unsupported
    DbErr.NO_SPACE_ROUTER -> R.string.umdb_e_no_space_router
    DbErr.NAME_EXISTS -> R.string.umdb_e_name_exists
    DbErr.TRANSFER -> R.string.umdb_e_transfer
    DbErr.FTP_UNREACHABLE -> R.string.umdb_e_ftp
    DbErr.VERIFY -> R.string.umdb_e_verify
    DbErr.ROUTER -> R.string.umdb_e_router
    DbErr.NOT_FOUND -> R.string.umdb_e_not_found
    DbErr.SAFETY_FAILED -> R.string.umdb_e_safety
    DbErr.NEEDS_CONFIRM -> R.string.umdb_e_needs_confirm
    else -> R.string.umdb_e_generic
}

@StringRes
internal fun rbOpRes(op: RbOp): Int = when (op) {
    RbOp.LIST -> R.string.rb_op_list; RbOp.BACKUP -> R.string.rb_op_backup; RbOp.EXPORT -> R.string.rb_op_export
    RbOp.DOWNLOAD -> R.string.rb_op_download; RbOp.UPLOAD -> R.string.rb_op_upload; RbOp.RESTORE -> R.string.rb_op_restore; RbOp.DELETE -> R.string.rb_op_delete
    RbOp.WEBLOGIN_BACKUP -> R.string.wl_op_backup; RbOp.WEBLOGIN_RESTORE -> R.string.wl_op_restore
}

@StringRes
private fun rbStageRes(stage: String): Int = when (stage) {
    "prepare" -> R.string.rb_stage_prepare; "run" -> R.string.rb_stage_run; "verify" -> R.string.rb_stage_verify
    "download" -> R.string.rb_stage_download; "save" -> R.string.rb_stage_save; "upload" -> R.string.rb_stage_upload
    "safety" -> R.string.rb_stage_safety; "restore" -> R.string.rb_stage_restore; "delete" -> R.string.rb_stage_delete
    else -> R.string.umdb_stage_working
}
