package ps.mgtik.hotspot.ui.screens.dbcenter

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.dbcenter.*
import ps.mgtik.hotspot.dbcenter.portable.*
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikConfirmSheet
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.ShareFiles
import ps.mgtik.hotspot.ui.viewmodel.DbcUi
import ps.mgtik.hotspot.ui.viewmodel.LocalDatabaseCenterViewModel

private enum class PwAction { VERIFY, OPEN }

/** النسخ المحمول: شامل، بكلمة مرور، قابل للنقل إلى جهاز آخر. يظهر أول تبويب «النسخ والاستعادة». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortableSection(s: DbcUi, busy: Boolean, vm: LocalDatabaseCenterViewModel) {
    val ctx = LocalContext.current
    var groups by remember { mutableStateOf(DataGroup.entries.toSet()) }
    var label by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var showPw by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<Pair<PortableBackupInfo, PwAction>?>(null) }
    var deleteTarget by remember { mutableStateOf<PortableBackupInfo?>(null) }
    var saveTarget by remember { mutableStateOf<PortableBackupInfo?>(null) }
    val ar = isArabicUi()

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importPortable(uri, ctx) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val t = saveTarget; if (uri != null && t != null) ShareFiles.copyTo(ctx, t.file, uri); saveTarget = null
    }
    s.shareFile?.let { f -> LaunchedEffect(f) { ShareFiles.share(ctx, f, "application/octet-stream"); vm.consumeShare() } }

    Text(stringResource(R.string.dbc_pt_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    SectionCard {
        Text(stringResource(R.string.dbc_pt_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.dbc_pt_password_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    }

    // إنشاء
    SectionCard {
        Text(stringResource(R.string.dbc_pt_create), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            AssistChip(onClick = { groups = DataGroup.entries.toSet() }, label = { Text(stringResource(R.string.dbc_pt_all_data)) })
            AssistChip(onClick = { groups = emptySet() }, label = { Text(stringResource(R.string.dbc_pt_none)) })
        }
        DataGroup.entries.forEach { g ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(g in groups, onCheckedChange = { groups = if (it) groups + g else groups - g })
                Text(g.title.pick(ar), style = MaterialTheme.typography.bodyMedium)
            }
        }
        OutlinedTextField(label, { label = it }, label = { Text(stringResource(R.string.dbc_pt_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pw, { pw = it }, label = { Text(stringResource(R.string.dbc_pt_password)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (showPw) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = { IconButton(onClick = { showPw = !showPw }) { Icon(if (showPw) Icons.Default.VisibilityOff else Icons.Default.Visibility, null) } })
        OutlinedTextField(pw2, { pw2 = it }, label = { Text(stringResource(R.string.dbc_pt_password_confirm)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (showPw) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), isError = pw2.isNotEmpty() && pw != pw2)
        val strength = PortableCrypto.passwordStrength(pw.toCharArray())
        if (pw.isNotEmpty()) {
            RatioBar((strength + 1) / 5f, if (strength >= 3) MaterialTheme.colorScheme.primary else if (strength >= 1) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error)
            Text(stringResource(when { pw.length < PortableCrypto.MIN_PASSWORD_LENGTH -> R.string.dbc_pt_pw_short; strength >= 3 -> R.string.dbc_pt_pw_strong; else -> R.string.dbc_pt_pw_ok }, PortableCrypto.MIN_PASSWORD_LENGTH), style = MaterialTheme.typography.labelSmall)
        }
        MgtikCollapsibleSectionSafe(stringResource(R.string.dbc_pt_transfer_report)) { TransferReport(vm.transferPreview(groups)) }
        Button(
            enabled = !busy && groups.isNotEmpty() && pw.length >= PortableCrypto.MIN_PASSWORD_LENGTH && pw == pw2,
            onClick = { vm.createPortable(groups, pw.toCharArray(), label.ifBlank { null }); pw = ""; pw2 = "" }
        ) { Icon(Icons.Default.Lock, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.dbc_pt_create_btn)) }
        Text(stringResource(R.string.dbc_pt_slow_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }

    // استيراد
    SectionCard {
        Text(stringResource(R.string.dbc_pt_import_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.dbc_pt_import_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }, enabled = !busy) { Icon(Icons.Default.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.dbc_pt_import_btn)) }
    }

    // القائمة
    Text(stringResource(R.string.dbc_pt_list, s.portable.size), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    if (s.portable.isEmpty()) Text(stringResource(R.string.dbc_pt_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    s.portable.forEach { info ->
        SectionCard {
            Text(info.header.label ?: info.file.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(formatTime(info.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            KeyValue(stringResource(R.string.dbc_bk_size), formatBytes(info.sizeBytes))
            KeyValue(stringResource(R.string.dbc_pt_app_version), info.header.appVersion)
            info.header.schemas.forEach { (db, st) -> KeyValue(db, "v${st.userVersion}") }
            Text(info.header.groups.joinToString(" · ") { n -> DataGroup.entries.firstOrNull { it.name == n }?.title?.pick(ar) ?: n }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Button(onClick = { prompt = info to PwAction.OPEN }, enabled = !busy) { Icon(Icons.Default.Restore, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.dbc_pt_open_restore)) }
                OutlinedButton(onClick = { prompt = info to PwAction.VERIFY }, enabled = !busy) { Text(stringResource(R.string.dbc_act_verify)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                OutlinedButton(onClick = { vm.sharePortable(info) }, enabled = !busy) { Icon(Icons.Default.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.dbc_act_share)) }
                OutlinedButton(onClick = { saveTarget = info; saver.launch(info.file.name) }, enabled = !busy) { Icon(Icons.Default.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.dbc_act_save_copy)) }
                IconButton(onClick = { deleteTarget = info }, enabled = !busy) { Icon(Icons.Default.Delete, stringResource(R.string.dbc_act_delete), tint = MaterialTheme.colorScheme.error) }
            }
        }
    }

    prompt?.let { (info, action) ->
        PasswordPrompt(stringResource(if (action == PwAction.OPEN) R.string.dbc_pt_enter_pw_open else R.string.dbc_pt_enter_pw_verify), onDismiss = { prompt = null }) { p ->
            prompt = null
            if (action == PwAction.OPEN) vm.openPortable(info, p) else vm.verifyPortable(info, p)
        }
    }
    deleteTarget?.let { info ->
        MgtikConfirmSheet(title = stringResource(R.string.dbc_delete_backup_title), confirmLabel = stringResource(R.string.dbc_act_delete), onConfirm = { vm.deletePortable(info); deleteTarget = null }, onDismiss = { deleteTarget = null },
            body = stringResource(R.string.dbc_pt_delete_body), destructive = true, summary = listOf(stringResource(R.string.dbc_bk_created) to formatTime(info.createdAt), stringResource(R.string.dbc_bk_size) to formatBytes(info.sizeBytes)))
    }

    s.portableOpen?.let { st -> PortableRestoreSheet(st, busy, vm) }
    s.portableResult?.let { r -> PortableResultDialog(r, onDone = { vm.dismissPortableResult() }) }
}

@Composable
private fun MgtikCollapsibleSectionSafe(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(title) }
    if (open) Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS), content = content)
}

@Composable
private fun TransferReport(lines: List<TransferLine>) {
    val ar = isArabicUi()
    lines.forEach { l ->
        val color = when (l.cls) {
            TransferClass.TRANSFERRED -> MaterialTheme.colorScheme.primary
            TransferClass.RESEALED_ON_RESTORE -> MaterialTheme.colorScheme.secondary
            TransferClass.REDISCOVERED_AFTER_LOGIN -> MaterialTheme.colorScheme.tertiary
            TransferClass.DEVICE_BOUND_EXCLUDED -> MaterialTheme.colorScheme.outline
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(l.title(ar), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Chip(stringResource(when (l.cls) {
                    TransferClass.TRANSFERRED -> R.string.dbc_tc_transferred; TransferClass.RESEALED_ON_RESTORE -> R.string.dbc_tc_resealed
                    TransferClass.REDISCOVERED_AFTER_LOGIN -> R.string.dbc_tc_rediscovered; TransferClass.DEVICE_BOUND_EXCLUDED -> R.string.dbc_tc_device }), color)
            }
            Text(l.note(ar), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (l.containsSecrets) Text(stringResource(R.string.dbc_pt_has_secrets), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun PasswordPrompt(title: String, onDismiss: () -> Unit, onSubmit: (CharArray) -> Unit) {
    var pw by remember { mutableStateOf("") }
    MgtikAlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(pw, { pw = it }, singleLine = true, label = { Text(stringResource(R.string.dbc_pt_password)) }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) },
        confirmButton = { TextButton(onClick = { val c = pw.toCharArray(); pw = ""; onSubmit(c) }, enabled = pw.isNotEmpty()) { Text(stringResource(R.string.dbc_act_continue)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dbc_cancel)) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PortableRestoreSheet(st: ps.mgtik.hotspot.ui.viewmodel.PortableOpenState, busy: Boolean, vm: LocalDatabaseCenterViewModel) {
    val ar = isArabicUi(); val m = st.manifest; val plan = st.plan
    val needQueue = plan != null && plan.queueRows > 0 && DataGroup.CORE_QUEUE in plan.groups
    MgtikConfirmSheet(
        title = stringResource(R.string.dbc_pt_restore_title), confirmLabel = stringResource(R.string.dbc_act_restore_now),
        onConfirm = { vm.restorePortable() }, onDismiss = { vm.closePortable() }, destructive = true,
        confirmEnabled = !busy && plan?.canRestore == true && (!needQueue || st.confirmQueue),
        body = stringResource(R.string.dbc_pt_restore_body),
        summary = listOf(
            stringResource(R.string.dbc_bk_created) to formatTime(m.createdAt), stringResource(R.string.dbc_pt_app_version) to m.appVersion,
            stringResource(R.string.dbc_pv_rows) to formatCount(m.totalRows), stringResource(R.string.dbc_pt_files_n) to m.totalFiles.toString(), stringResource(R.string.dbc_pt_um_n) to m.um.size.toString()
        )
    ) {
        Text(stringResource(R.string.dbc_pt_scope), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            AssistChip(onClick = { vm.selectAllPortableGroups() }, label = { Text(stringResource(R.string.dbc_pt_restore_all_new_device)) })
        }
        m.groups.mapNotNull { n -> DataGroup.entries.firstOrNull { it.name == n } }.forEach { g ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(g in st.selected, onCheckedChange = { vm.togglePortableGroup(g) })
                Text(g.title.pick(ar), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (plan == null) { LinearProgressIndicator(Modifier.fillMaxWidth()) } else {
            plan.blockers.forEach { Text("⛔ " + it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            plan.warnings.forEach { Text("⚠ " + it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
            if (plan.needsAccountConfirm) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Switch(st.allowOtherAccount, onCheckedChange = { vm.setPortableAllowOtherAccount(it) }); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.dbc_pt_confirm_account), style = MaterialTheme.typography.bodySmall)
            }
            if (needQueue) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Switch(st.confirmQueue, onCheckedChange = { vm.setPortableConfirmQueue(it) }); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.dbc_pt_confirm_queue), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.dbc_restore_impact), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            plan.dbPlans.forEach { p -> p.tables.forEach { t -> KeyValue("${p.db.name.lowercase()}.${t.table}", stringResource(R.string.dbc_restore_row_fmt, formatCount(t.currentRows), formatCount(t.backupRows)) + if (!t.schemaCompatible) " ⛔" else "") } }
            if (plan.trees.isNotEmpty()) plan.trees.forEach { KeyValue(it.root, stringResource(R.string.dbc_restore_row_fmt, it.existingFiles.toString(), it.incomingFiles.toString())) }
            if (plan.prefs.isNotEmpty()) KeyValue(stringResource(R.string.dbc_pt_prefs_files), plan.prefs.size.toString())
            if (plan.umIncoming + plan.umAlreadyPresent > 0) KeyValue(stringResource(R.string.dbc_pt_um_n), "+${plan.umIncoming} / =${plan.umAlreadyPresent}")
            TransferReport(plan.transfer.filter { it.cls != TransferClass.TRANSFERRED })
        }
        Text(stringResource(R.string.dbc_pt_restore_steps), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun PortableResultDialog(r: PortableRestoreResult, onDone: () -> Unit) {
    val ctx = LocalContext.current
    MgtikAlertDialog(
        onDismissRequest = onDone, title = { Text(stringResource(R.string.dbc_pt_done_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                KeyValue(stringResource(R.string.dbc_pv_rows), formatCount(r.rows)); KeyValue(stringResource(R.string.dbc_pt_files_n), r.files.toString())
                KeyValue(stringResource(R.string.dbc_pt_prefs_files), r.prefsFiles.toString()); KeyValue(stringResource(R.string.dbc_pt_um_n), "+${r.umAdded} / =${r.umSkipped}")
                KeyValue(stringResource(R.string.dbc_m_duration), formatDuration(r.durationMs))
                Text(stringResource(R.string.dbc_pt_restart_hint), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onDone(); restartApp(ctx) }) { Text(stringResource(R.string.dbc_pt_restart_now)) } },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.dbc_pt_restart_later)) } }
    )
}

/** إعادة تشغيل التطبيق بعد الاستعادة كي تُقرأ التفضيلات والجداول الزمنية من جديد (singletons تحتفظ بقيمها في الذاكرة). */
private fun restartApp(ctx: android.content.Context) {
    val intent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK) } ?: return
    ctx.startActivity(intent)
    android.os.Process.killProcess(android.os.Process.myPid())
}
