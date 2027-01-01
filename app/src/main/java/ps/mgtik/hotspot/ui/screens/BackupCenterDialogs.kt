@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.backuppolicy.TemplateText
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.routerbackup.RouterStorage
import ps.mgtik.hotspot.domain.routerbackup.StorageKind
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.PolicyDraft
import ps.mgtik.hotspot.ui.viewmodel.QuickDraft
import ps.mgtik.hotspot.ui.viewmodel.RestorePlan
import java.time.ZoneId

// ───────────────────────── مساعدات الحقول ─────────────────────────

@Composable
private fun NumField(label: String, value: Int, modifier: Modifier = Modifier, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text, onValueChange = { v -> val d = v.filter { it.isDigit() }.take(6); text = d; d.toIntOrNull()?.let(onChange) },
        label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = modifier
    )
}

@Composable
private fun SwitchLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun storageName(u: RouterStorage): String = when (u.kind) {
    StorageKind.INTERNAL -> stringResource(R.string.rb_storage_internal)
    StorageKind.FLASH -> stringResource(R.string.rb_storage_flash)
    StorageKind.EXTERNAL -> stringResource(R.string.rb_storage_external, u.path)
}

/** اختيار وحدة تخزين الراوتر + مجلد فرعي اختياري. الوحدة الحالية تبقى معروضة حتى لو لم تُقرأ الوحدات (راوتر غير متصل). */
@Composable
private fun RouterDestinationEditor(dest: RouterDestination, units: List<RouterStorage>, onChange: (RouterDestination) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        if (units.isEmpty()) Text(stringResource(R.string.bkc_units_unknown), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val shown = if (units.any { it.path == dest.storage } || units.isEmpty()) units else units + RouterStorage(dest.storage, StorageKind.EXTERNAL, null, null)
        shown.forEach { u ->
            Row(Modifier.fillMaxWidth().toggleable(value = dest.storage == u.path, role = Role.RadioButton, onValueChange = { onChange(dest.copy(storage = u.path)) }), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = dest.storage == u.path, onClick = null)
                Column(Modifier.padding(start = Dimens.SpaceSM)) {
                    Text(storageName(u))
                    if (u.volatile) Text(stringResource(R.string.rb_storage_volatile), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    else u.freeBytes?.let { Text(stringResource(R.string.bkc_free_fmt, bkcSize(it)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        OutlinedTextField(
            value = dest.subfolder, onValueChange = { onChange(dest.copy(subfolder = it.take(100))) }, singleLine = true,
            label = { Text(stringResource(R.string.bkc_subfolder)) }, supportingText = { Text(stringResource(R.string.bkc_subfolder_hint)) },
            isError = !PolicyValidation.isValidSubfolder(dest.subfolder), modifier = Modifier.fillMaxWidth()
        )
        Text(stringResource(R.string.bkc_path_preview, dest.directory.ifBlank { "/" }), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun LocalDestinationEditor(local: LocalDestination, folderOk: Boolean?, onChange: (LocalDestination) -> Unit, defaultFolder: LocalDestination, onPick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        SwitchLine(stringResource(R.string.bkc_save_phone), local.enabled) { on ->
            // أول تفعيل: يُستعمل المجلد الافتراضي إن وُجد، وإلا يُطلب اختيار مجلد
            if (on && local.treeUri.isBlank() && defaultFolder.treeUri.isNotBlank()) onChange(defaultFolder.copy(enabled = true))
            else { onChange(local.copy(enabled = on)); if (on && local.treeUri.isBlank()) onPick() }
        }
        if (local.enabled) {
            Text(
                if (local.treeUri.isBlank()) stringResource(R.string.bkc_folder_none) else stringResource(R.string.bkc_folder_is, local.label.ifBlank { "…" }) + if (folderOk == false) " ✗" else if (folderOk == true) " ✓" else "",
                color = if (folderOk == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
            OutlinedButton(onClick = onPick, Modifier.fillMaxWidth()) { Icon(Icons.Default.FolderOpen, null); Text(stringResource(if (local.treeUri.isBlank()) R.string.bkc_choose_folder else R.string.bkc_change_folder), Modifier.padding(start = Dimens.SpaceSM)) }
        }
    }
}

@Composable
private fun KindPicker(kinds: Set<BackupKind>, onChange: (Set<BackupKind>) -> Unit) {
    BackupKind.entries.forEach { k ->
        val on = k in kinds
        Row(Modifier.fillMaxWidth().toggleable(value = on, role = Role.Checkbox, onValueChange = { onChange(if (on) kinds - k else kinds + k) }), verticalAlignment = Alignment.Top) {
            Checkbox(checked = on, onCheckedChange = null)
            Column(Modifier.padding(start = Dimens.SpaceSM, top = Dimens.SpaceXS)) {
                Text(stringResource(bkcKindRes(k)), fontWeight = FontWeight.Medium)
                Text(stringResource(bkcKindDescRes(k)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ───────────────────────── محرر السياسة ─────────────────────────

@Composable
internal fun PolicyEditorSheet(
    d: PolicyDraft, units: List<RouterStorage>, folderOk: Map<String, Boolean>, defaultFolder: LocalDestination,
    onChange: ((BackupPolicy) -> BackupPolicy) -> Unit, onTemplateName: (String) -> Unit, onPickFolder: () -> Unit,
    onSave: () -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit
) {
    val p = d.policy
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Text(stringResource(if (d.isNew) R.string.bkc_new_policy else R.string.bkc_edit_policy), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (p.templateId.isNotBlank()) TemplateText.name(p.templateId)?.let { Text(stringResource(R.string.bkc_from_template, stringResource(it)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            OutlinedTextField(value = p.name, onValueChange = { v -> onChange { it.copy(name = v.take(40)) } }, singleLine = true, label = { Text(stringResource(R.string.bkc_policy_name)) }, modifier = Modifier.fillMaxWidth())

            Text(stringResource(R.string.bkc_step_what), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            KindPicker(p.kinds) { k -> onChange { it.copy(kinds = k) } }
            if (BackupKind.ROUTER_SCRIPT in p.kinds) {
                SwitchLine(stringResource(R.string.rb_include_sensitive), p.options.includeSensitive) { v -> onChange { it.copy(options = it.options.copy(includeSensitive = v)) } }
                if (p.options.includeSensitive) Text(stringResource(R.string.bkc_sensitive_warn), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Text(stringResource(R.string.bkc_step_where), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (BackupKind.UM_DATABASE in p.kinds) Text(stringResource(R.string.bkc_um_where_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (p.kinds.any { it.isRouterFile }) {
                SwitchLine(stringResource(R.string.bkc_keep_on_router), p.destinations.router.enabled) { v -> onChange { it.copy(destinations = it.destinations.copy(router = it.destinations.router.copy(enabled = v))) } }
                if (p.destinations.router.enabled) RouterDestinationEditor(p.destinations.router, units) { r -> onChange { it.copy(destinations = it.destinations.copy(router = r)) } }
                else Text(stringResource(R.string.bkc_phone_only_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LocalDestinationEditor(p.destinations.local, folderOk[p.destinations.local.treeUri], { l -> onChange { it.copy(destinations = it.destinations.copy(local = l)) } }, defaultFolder, onPickFolder)
            if (BackupKind.UM_DATABASE in p.kinds && p.destinations.local.enabled) Text(stringResource(R.string.bkc_um_plain_warn), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

            Text(stringResource(R.string.bkc_step_when), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            ScheduleEditor(p.schedule) { s -> onChange { it.copy(schedule = s) } }
            val next = PolicyMath.nextRun(p.copy(enabled = true, anchorMillis = System.currentTimeMillis()), System.currentTimeMillis(), ZoneId.systemDefault())
            Text(if (p.isScheduled) stringResource(R.string.bkc_next_preview, next?.let { bkcFormatDate(it) } ?: "—") else stringResource(R.string.bkc_manual_note), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)

            Text(stringResource(R.string.bkc_step_keep), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                NumField(stringResource(R.string.bkc_keep_last), p.retention.keepLast, Modifier.weight(1f)) { v -> onChange { it.copy(retention = it.retention.copy(keepLast = v)) } }
                NumField(stringResource(R.string.bkc_keep_days), p.retention.keepDays, Modifier.weight(1f)) { v -> onChange { it.copy(retention = it.retention.copy(keepDays = v)) } }
            }
            Text(stringResource(R.string.bkc_keep_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(value = d.templateName, onValueChange = { onTemplateName(it.take(30)) }, singleLine = true, label = { Text(stringResource(R.string.bkc_save_template)) }, supportingText = { Text(stringResource(R.string.bkc_save_template_hint)) }, modifier = Modifier.fillMaxWidth())

            d.issues.forEach { Text("• " + stringResource(bkcIssueRes(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = onDismiss, Modifier.weight(1f)) { Text(stringResource(R.string.umdb_cancel)) }
                Button(onClick = onSave, Modifier.weight(1f)) { Text(stringResource(R.string.bkc_save)) }
            }
            if (!d.isNew) TextButton(onClick = { confirmDelete = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bkc_delete_policy), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmDelete) MgtikAlertDialog(
        onDismissRequest = { confirmDelete = false }, title = { Text(stringResource(R.string.bkc_delete_policy)) }, text = { Text(stringResource(R.string.bkc_delete_policy_body, p.name)) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(stringResource(R.string.umdb_delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.umdb_cancel)) } }
    )
}

@Composable
private fun ScheduleEditor(s: PolicySchedule, onChange: (PolicySchedule) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            PolicyFrequency.entries.forEach { f ->
                FilterChip(selected = s.frequency == f, onClick = { onChange(defaultsFor(s, f)) }, label = {
                    Text(stringResource(when (f) {
                        PolicyFrequency.MANUAL -> R.string.bkc_f_manual; PolicyFrequency.DAILY -> R.string.bkc_f_daily; PolicyFrequency.WEEKLY -> R.string.bkc_f_weekly
                        PolicyFrequency.MONTHLY -> R.string.bkc_f_monthly; PolicyFrequency.INTERVAL -> R.string.bkc_f_interval; PolicyFrequency.ONCE -> R.string.bkc_f_once
                    }))
                })
            }
        }
        if (s.frequency == PolicyFrequency.WEEKLY) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            (1..7).forEach { day ->
                FilterChip(selected = day in s.weekdays, onClick = { onChange(s.copy(weekdays = if (day in s.weekdays) s.weekdays - day else s.weekdays + day)) },
                    label = { Text(java.time.DayOfWeek.of(day).getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())) })
            }
        }
        if (s.frequency == PolicyFrequency.MONTHLY) NumField(stringResource(R.string.bkc_day_of_month), s.dayOfMonth, Modifier.fillMaxWidth()) { v -> onChange(s.copy(dayOfMonth = v)) }
        if (s.frequency == PolicyFrequency.ONCE) OutlinedTextField(
            value = s.startDate, onValueChange = { onChange(s.copy(startDate = it.take(10))) }, singleLine = true, label = { Text(stringResource(R.string.bkc_date_label)) },
            supportingText = { Text("yyyy-MM-dd") }, modifier = Modifier.fillMaxWidth()
        )
        if (s.frequency == PolicyFrequency.INTERVAL) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                listOf(60L, 180L, 360L, 720L, 1440L).forEach { m -> FilterChip(selected = s.intervalMinutes == m, onClick = { onChange(s.copy(intervalMinutes = m)) }, label = { Text(bkcInterval(m)) }) }
            }
            NumField(stringResource(R.string.bkc_interval_minutes), s.intervalMinutes.toInt(), Modifier.fillMaxWidth()) { v -> onChange(s.copy(intervalMinutes = v.toLong())) }
        }
        if (s.frequency != PolicyFrequency.MANUAL && s.frequency != PolicyFrequency.INTERVAL) Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            NumField(stringResource(R.string.umdb_set_hour), s.hour, Modifier.weight(1f)) { v -> onChange(s.copy(hour = v)) }
            NumField(stringResource(R.string.umdb_set_minute), s.minute, Modifier.weight(1f)) { v -> onChange(s.copy(minute = v)) }
        }
        if (s.frequency == PolicyFrequency.INTERVAL) Text(stringResource(R.string.bkc_interval_from_now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** تغيير نوع التكرار يضبط افتراضات معقولة بدل ترك حقول فارغة (أسبوعي بلا أيام، شهري بلا يوم…). */
private fun defaultsFor(s: PolicySchedule, f: PolicyFrequency): PolicySchedule = when (f) {
    PolicyFrequency.WEEKLY -> s.copy(frequency = f, weekdays = s.weekdays.ifEmpty { setOf(5) })
    PolicyFrequency.MONTHLY -> s.copy(frequency = f, dayOfMonth = s.dayOfMonth.coerceIn(1, 31))
    PolicyFrequency.ONCE -> s.copy(frequency = f, startDate = s.startDate.ifBlank { java.time.LocalDate.now().plusDays(1).toString() })
    PolicyFrequency.INTERVAL -> s.copy(frequency = f, intervalMinutes = s.intervalMinutes.coerceAtLeast(15))
    else -> s.copy(frequency = f)
}

// ───────────────────────── نسخة سريعة ─────────────────────────

@Composable
internal fun QuickBackupSheet(
    q: QuickDraft, userTemplates: List<BackupTemplate>, units: List<RouterStorage>, folderOk: Map<String, Boolean>, defaultFolder: LocalDestination, canRun: Boolean,
    onChange: ((QuickDraft) -> QuickDraft) -> Unit, onPickFolder: () -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit
) {
    val t = BackupTemplates.find(q.templateId, userTemplates)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Text(TemplateText.name(q.templateId)?.let { stringResource(it) } ?: t?.name.orEmpty(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            TemplateText.desc(q.templateId)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(stringResource(R.string.bkc_step_what), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            KindPicker(q.kinds) { k -> onChange { it.copy(kinds = k) } }
            if (BackupKind.ROUTER_SCRIPT in q.kinds) SwitchLine(stringResource(R.string.rb_include_sensitive), q.includeSensitive) { v -> onChange { it.copy(includeSensitive = v) } }
            Text(stringResource(R.string.bkc_step_where), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (BackupKind.UM_DATABASE in q.kinds) Text(stringResource(R.string.bkc_um_where_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (q.kinds.any { it.isRouterFile }) {
                SwitchLine(stringResource(R.string.bkc_keep_on_router), q.destinations.router.enabled) { v -> onChange { it.copy(destinations = it.destinations.copy(router = it.destinations.router.copy(enabled = v))) } }
                if (q.destinations.router.enabled) RouterDestinationEditor(q.destinations.router, units) { r -> onChange { it.copy(destinations = it.destinations.copy(router = r)) } }
            }
            LocalDestinationEditor(q.destinations.local, folderOk[q.destinations.local.treeUri], { l -> onChange { it.copy(destinations = it.destinations.copy(local = l)) } }, defaultFolder, onPickFolder)
            if (t != null && t.schedule.frequency != PolicyFrequency.MANUAL) Row(Modifier.fillMaxWidth().toggleable(value = q.saveAsPolicy, role = Role.Checkbox, onValueChange = { v -> onChange { it.copy(saveAsPolicy = v) } }), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = q.saveAsPolicy, onCheckedChange = null)
                Text(stringResource(R.string.bkc_quick_save_policy, bkcScheduleText(t.schedule)), Modifier.padding(start = Dimens.SpaceSM))
            }
            if (!q.saveAsPolicy) Text(stringResource(R.string.bkc_quick_no_retention), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val needsDest = q.kinds.any { it.isRouterFile } && !q.destinations.router.enabled && !(q.destinations.local.enabled && q.destinations.local.treeUri.isNotBlank())
            val needsFolder = q.destinations.local.enabled && q.destinations.local.treeUri.isBlank()
            if (needsDest) Text(stringResource(R.string.bkc_i_dest), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (!canRun) Text(stringResource(R.string.bkc_offline_banner), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(onClick = onDismiss, Modifier.weight(1f)) { Text(stringResource(R.string.umdb_cancel)) }
                Button(onClick = onConfirm, enabled = canRun && q.kinds.isNotEmpty() && !needsDest && !needsFolder, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.bkc_backup_now)) }
            }
        }
    }
}

// ───────────────────────── قوالب لسياسة جديدة ─────────────────────────

@Composable
internal fun TemplatePickerSheet(userTemplates: List<BackupTemplate>, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.bkc_pick_template), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            (BackupTemplates.builtIn + userTemplates).forEach { t ->
                androidx.compose.material3.Card(onClick = { onPick(t.id) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Text(TemplateText.name(t.id)?.let { stringResource(it) } ?: t.name, fontWeight = FontWeight.Bold)
                        Text(TemplateText.desc(t.id)?.let { stringResource(it) } ?: t.kinds.sortedBy { it.ordinal }.map { stringResource(bkcKindRes(it)) }.joinToString(" + "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(bkcScheduleText(t.schedule) + " · " + stringResource(R.string.bkc_keep_fmt, t.retention.keepLast), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            OutlinedButton(onClick = { onPick(null) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bkc_blank_policy)) }
        }
    }
}

// ───────────────────────── الاستعادة والحذف ─────────────────────────

@Composable
internal fun RestoreDialog(plan: RestorePlan, onPassword: (String) -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var understood by remember(plan.item.key) { mutableStateOf(false) }
    val i = plan.item; val a = plan.advice
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bkc_restore_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(i.baseName, fontWeight = FontWeight.Bold)
                // ما هي ومن أين: النوع، التاريخ، الحجم، المصدر المستعمل
                BkcMetric(stringResource(R.string.bkc_restore_type), stringResource(bkcKindRes(i.kind)))
                if (i.createdAtMillis > 0) BkcMetric(stringResource(R.string.bkc_restore_date), bkcFormatDate(i.createdAtMillis))
                BkcMetric(stringResource(R.string.bkc_restore_size), bkcSize(i.sizeBytes))
                a.source?.let { BkcMetric(stringResource(R.string.bkc_restore_source), stringResource(bkcLocRes(it))) }
                if (i.rosVersion.isNotBlank()) BkcMetric(stringResource(R.string.bkc_restore_version), i.rosVersion)
                i.userCount?.let { BkcMetric(stringResource(R.string.bkc_restore_users), it.toString()) }
                if (a.blocked != null) Text(stringResource(bkcBlockRes(a.blocked)), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                else {
                    Text(stringResource(bkcEffectRes(a.effect)), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    a.warnings.forEach { Text("• " + stringResource(bkcWarningRes(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    Text(stringResource(R.string.bkc_restore_safety), style = MaterialTheme.typography.bodySmall)
                    if (i.kind == BackupKind.ROUTER_BINARY) OutlinedTextField(
                        value = plan.password, onValueChange = onPassword, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(R.string.rb_restore_password)) }, modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.toggleable(value = understood, role = Role.Checkbox, onValueChange = { understood = it })) {
                        Checkbox(checked = understood, onCheckedChange = null); Text(stringResource(R.string.rb_restore_understand), Modifier.padding(start = Dimens.SpaceSM))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = understood && a.blocked == null) { Text(stringResource(R.string.rb_restore_confirm), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.umdb_cancel)) } }
    )
}

@Composable
internal fun DeleteDialog(item: CatalogItem, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bkc_delete_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(item.baseName, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.bkc_delete_body))
                item.copies.forEach { Text("• " + stringResource(bkcLocRes(it.location)) + " — " + it.displayName, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.umdb_delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.umdb_cancel)) } }
    )
}
