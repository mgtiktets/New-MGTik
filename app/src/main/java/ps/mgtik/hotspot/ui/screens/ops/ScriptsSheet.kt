@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens.ops

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.scripts.RouterScript
import ps.mgtik.hotspot.data.scripts.ScriptSaveRequest
import ps.mgtik.hotspot.domain.scripts.ScriptDanger
import ps.mgtik.hotspot.domain.scripts.ScriptFieldKind
import ps.mgtik.hotspot.domain.scripts.ScriptRepeat
import ps.mgtik.hotspot.domain.scripts.ScriptRules
import ps.mgtik.hotspot.domain.scripts.ScriptTemplate
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.RouterScriptsUiState
import ps.mgtik.hotspot.ui.viewmodel.RouterScriptsViewModel

/** ما يحرره المشغّل. [original] = null لسكربت جديد؛ [source] هو ما سيُكتب فعلاً على الراوتر. */
private data class ScriptDraft(
    val original: RouterScript?,
    val template: ScriptTemplate?,
    val value: String,
    val name: String,
    val comment: String,
    val source: String,
    val repeat: ScriptRepeat,
    val time: String,
    val scheduleTouched: Boolean
) {
    fun withTemplate(t: ScriptTemplate, v: String = t.defaultValue, title: String): ScriptDraft = copy(
        template = t, value = v, source = t.build(v),
        name = if (original == null) t.suggestedName else name,
        comment = if (original == null) title else comment,
        repeat = if (original == null) t.suggestedRepeat else repeat,
        time = if (original == null) t.suggestedTime else time,
        scheduleTouched = original == null || scheduleTouched
    )

    val valueMissing: Boolean get() = template?.field != null && value.isBlank()
    val valid: Boolean get() = ScriptRules.validName(name) && source.isNotBlank() && !valueMissing &&
        (repeat == ScriptRepeat.NONE || repeat == ScriptRepeat.CUSTOM || ScriptRules.validTime(time))

    companion object {
        fun new() = ScriptDraft(null, null, "", "", "", "", ScriptRepeat.NONE, "04:00", false)

        fun of(s: RouterScript): ScriptDraft {
            val known = ScriptRules.recognize(s.source)
            val managed = s.schedules.firstOrNull { it.managed }
            return ScriptDraft(s, known?.first, known?.second.orEmpty(), s.name, s.comment, s.source,
                managed?.repeat ?: ScriptRepeat.NONE, managed?.time ?: "04:00", false)
        }
    }
}

/** قائمة سكربتات الراوتر ومحررها، بلغة المشغّل؛ الأوامر نفسها خلف «عرض الأوامر». */
@Composable
internal fun ScriptsDialog(onDismiss: () -> Unit, vm: RouterScriptsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    var draft by remember { mutableStateOf<ScriptDraft?>(null) }
    LaunchedEffect(Unit) { vm.clearNotices(); vm.load() }
    val openedSerial = remember(draft == null) { ui.savedSerial }
    LaunchedEffect(ui.savedSerial) { if (ui.savedSerial != openedSerial) draft = null }
    val back: () -> Unit = { if (draft != null) { draft = null; vm.clearNotices() } else onDismiss() }

    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(if (draft == null) R.string.ops_sc_title else R.string.ops_sc_editor_title)) },
                    navigationIcon = {
                        IconButton(onClick = back) {
                            Icon(if (draft == null) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                        }
                    },
                    actions = {
                        if (draft == null) IconButton(onClick = vm::load) { Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.ops_sc_refresh)) }
                    }
                )
            },
            floatingActionButton = {
                if (draft == null && ui.loaded) ExtendedFloatingActionButton(
                    onClick = { vm.clearNotices(); draft = ScriptDraft.new() },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.ops_sc_new)) }
                )
            }
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) {
                if (ui.loading || ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Notices(ui)
                val d = draft
                if (d == null) ScriptList(ui, onOpen = { vm.clearNotices(); draft = ScriptDraft.of(it) })
                else ScriptEditor(d, ui, vm) { draft = it }
            }
        }
    }
}

@Composable
private fun Notices(ui: RouterScriptsUiState) {
    Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding)) {
        ui.errorRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        ui.errorDetail?.takeIf { it.isNotBlank() }?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
        ui.messageRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun ScriptList(ui: RouterScriptsUiState, onOpen: (RouterScript) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = Dimens.ScreenHorizontalPadding, end = Dimens.ScreenHorizontalPadding, top = 8.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (ui.loaded && ui.scripts.isEmpty()) item { Text(stringResource(R.string.ops_sc_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(ui.scripts, key = { it.id }) { s ->
            Card(onClick = { onOpen(s) }, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s.comment.ifBlank { s.name }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (s.comment.isNotBlank()) Text(s.name, style = MaterialTheme.typography.labelSmall, fontFamily = MgtikMono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Status(s)
                }
            }
        }
    }
}

/** حالة السكربت بجمل قصيرة: يعمل الآن / خلل / الجدولة / آخر تشغيل. */
@Composable
private fun Status(s: RouterScript) {
    if (s.running) Text(stringResource(R.string.ops_sc_running), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
    if (s.invalid) Text(stringResource(R.string.ops_sc_invalid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
    if (s.schedules.isEmpty()) Text(stringResource(R.string.ops_sc_manual), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    s.schedules.forEach { sc ->
        val text = stringResource(repeatRes(sc.repeat)) + " · " + sc.time +
            if (sc.disabled) " · " + stringResource(R.string.ops_sc_sched_off) else ""
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (sc.disabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
    }
    Text(
        if (s.lastStarted.isBlank()) stringResource(R.string.ops_sc_never_ran) else stringResource(R.string.ops_sc_last_run_fmt, s.lastStarted, s.runCount),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ScriptEditor(d: ScriptDraft, ui: RouterScriptsUiState, vm: RouterScriptsViewModel, onChange: (ScriptDraft?) -> Unit) {
    var showCode by remember { mutableStateOf(false) }
    var confirmRun by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val original = d.original?.let { o -> ui.scripts.firstOrNull { it.id == o.id } ?: o }
    val titles = ScriptTemplate.entries.associateWith { stringResource(templateTitleRes(it)) }
    val nameTaken = d.original == null && ui.scripts.any { it.name.equals(d.name, ignoreCase = true) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        original?.let { s -> Column { Status(s) } }

        Text(stringResource(if (d.original == null) R.string.ops_sc_pick_template else R.string.ops_sc_replace_template), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ScriptTemplate.entries.forEach { t ->
                FilterChip(selected = d.template == t, onClick = { onChange(d.withTemplate(t, title = titles.getValue(t))) }, label = { Text(titles.getValue(t)) })
            }
        }
        d.template?.let { t ->
            Text(stringResource(templateHelpRes(t)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val field = t.field
            if (field != null) {
                OutlinedTextField(
                    value = d.value, onValueChange = { v -> onChange(d.copy(value = v, source = t.build(v))) }, singleLine = true,
                    label = { Text(stringResource(fieldRes(field))) }, modifier = Modifier.fillMaxWidth()
                )
                if (field == ScriptFieldKind.INTERFACE) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ui.interfaces.forEach { n -> FilterChip(selected = d.value == n, onClick = { onChange(d.copy(value = n, source = t.build(n))) }, label = { Text(n) }) }
                }
            }
        }
        if (d.template == null && d.source.isNotBlank()) Text(
            stringResource(R.string.ops_sc_custom_fmt, d.source.lineSequence().count { it.isNotBlank() }),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Dangers(d.source)

        OutlinedTextField(value = d.comment, onValueChange = { onChange(d.copy(comment = it)) }, label = { Text(stringResource(R.string.ops_sc_field_description)) }, modifier = Modifier.fillMaxWidth())
        if (d.original == null) {
            OutlinedTextField(
                value = d.name, onValueChange = { onChange(d.copy(name = it)) }, singleLine = true,
                label = { Text(stringResource(R.string.ops_sc_field_name)) }, textStyle = TextStyle(textDirection = TextDirection.Ltr),
                isError = d.name.isNotEmpty() && (!ScriptRules.validName(d.name) || nameTaken),
                supportingText = { Text(stringResource(if (nameTaken) R.string.ops_sc_name_taken else R.string.ops_sc_name_hint)) },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Text(stringResource(R.string.ops_sc_when), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(ScriptRepeat.NONE, ScriptRepeat.HOURLY, ScriptRepeat.DAILY, ScriptRepeat.WEEKLY).forEach { r ->
                FilterChip(selected = d.repeat == r, onClick = { onChange(d.copy(repeat = r, scheduleTouched = true)) }, label = { Text(stringResource(repeatRes(r))) })
            }
        }
        if (d.repeat == ScriptRepeat.CUSTOM) Text(stringResource(R.string.ops_sc_custom_schedule), style = MaterialTheme.typography.bodySmall)
        else if (d.repeat != ScriptRepeat.NONE) OutlinedTextField(
            value = d.time, onValueChange = { onChange(d.copy(time = it.take(5), scheduleTouched = true)) }, singleLine = true,
            label = { Text(stringResource(R.string.ops_sc_field_time)) }, isError = !ScriptRules.validTime(d.time),
            textStyle = TextStyle(textDirection = TextDirection.Ltr), modifier = Modifier.fillMaxWidth()
        )
        original?.schedules?.forEach { sc ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.ops_sc_sched_row_fmt, sc.name, sc.nextRun.ifBlank { "—" }),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                )
                Switch(checked = !sc.disabled, enabled = !ui.busy, onCheckedChange = { vm.setScheduleEnabled(sc.id, it) })
            }
        }

        TextButton(onClick = { showCode = !showCode }) { Text(stringResource(if (showCode) R.string.ops_sc_hide_code else R.string.ops_sc_show_code)) }
        // تعديل الأوامر يدوياً يفك ارتباطها بالقالب
        if (showCode) ScriptCodeField(d.original?.id?.let { "router-$it" } ?: "new-template", d.name, d.source) {
            onChange(d.copy(source = it, template = null))
        }

        Button(onClick = { confirmSave = true }, enabled = d.valid && !nameTaken && !ui.busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.ops_sc_save))
        }
        if (original != null) {
            // «تشغيل» يشغّل المحفوظ على الراوتر لا ما في المحرر
            val unsaved = d.source != original.source
            OutlinedButton(onClick = { confirmRun = true }, enabled = !ui.busy && !unsaved, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (unsaved) R.string.ops_sc_save_before_run else R.string.ops_sc_run))
            }
            TextButton(onClick = { confirmDelete = true }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ops_sc_delete), color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (confirmSave) ScriptConfirm(R.string.ops_sc_confirm_save, d.source, onDismiss = { confirmSave = false }) {
        confirmSave = false
        // الجدولة لا تُلمس إلا إن غيّرها المشغّل
        vm.save(ScriptSaveRequest(d.original?.id, d.name, d.comment.trim(), d.source, d.repeat.takeIf { d.scheduleTouched }, d.time))
    }
    if (confirmRun && original != null) ScriptConfirm(R.string.ops_sc_confirm_run, original.source, onDismiss = { confirmRun = false }) { confirmRun = false; vm.runNow(original) }
    if (confirmDelete && original != null) ScriptConfirm(R.string.ops_sc_confirm_delete, "", onDismiss = { confirmDelete = false }) { confirmDelete = false; vm.delete(original) }
}

@Composable
private fun Dangers(source: String) {
    ScriptRules.dangers(source).forEach { Text("⚠ " + stringResource(dangerRes(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun ScriptConfirm(@StringRes title: Int, source: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Column { Dangers(source) } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.ops_sc_yes)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ops_term_confirm_cancel)) } }
    )
}

@StringRes
private fun repeatRes(r: ScriptRepeat): Int = when (r) {
    ScriptRepeat.NONE -> R.string.ops_sc_repeat_none
    ScriptRepeat.HOURLY -> R.string.ops_sc_repeat_hourly
    ScriptRepeat.DAILY -> R.string.ops_sc_repeat_daily
    ScriptRepeat.WEEKLY -> R.string.ops_sc_repeat_weekly
    ScriptRepeat.CUSTOM -> R.string.ops_sc_repeat_custom
}

@StringRes
private fun fieldRes(f: ScriptFieldKind): Int = when (f) {
    ScriptFieldKind.INTERFACE -> R.string.ops_sc_field_interface
    ScriptFieldKind.USER -> R.string.ops_sc_field_user
    ScriptFieldKind.FILE -> R.string.ops_sc_field_file
    ScriptFieldKind.TEXT -> R.string.ops_sc_field_text
}

@StringRes
private fun dangerRes(d: ScriptDanger): Int = when (d) {
    ScriptDanger.REBOOT -> R.string.ops_sc_danger_reboot
    ScriptDanger.RESET -> R.string.ops_sc_danger_reset
    ScriptDanger.DELETE -> R.string.ops_sc_danger_delete
    ScriptDanger.DISABLE -> R.string.ops_sc_danger_disable
}

@StringRes
private fun templateTitleRes(t: ScriptTemplate): Int = when (t) {
    ScriptTemplate.REBOOT -> R.string.ops_sc_t_reboot
    ScriptTemplate.BACKUP -> R.string.ops_sc_t_backup
    ScriptTemplate.DISCONNECT_ALL -> R.string.ops_sc_t_disconnect
    ScriptTemplate.CLEAR_COOKIES -> R.string.ops_sc_t_cookies
    ScriptTemplate.DISABLE_EXPIRED -> R.string.ops_sc_t_expired
    ScriptTemplate.USER_OFF -> R.string.ops_sc_t_user_off
    ScriptTemplate.USER_ON -> R.string.ops_sc_t_user_on
    ScriptTemplate.INTERFACE_OFF -> R.string.ops_sc_t_port_off
    ScriptTemplate.INTERFACE_ON -> R.string.ops_sc_t_port_on
    ScriptTemplate.DNS_FLUSH -> R.string.ops_sc_t_dns
    ScriptTemplate.NOTE -> R.string.ops_sc_t_note
}

@StringRes
private fun templateHelpRes(t: ScriptTemplate): Int = when (t) {
    ScriptTemplate.REBOOT -> R.string.ops_sc_h_reboot
    ScriptTemplate.BACKUP -> R.string.ops_sc_h_backup
    ScriptTemplate.DISCONNECT_ALL -> R.string.ops_sc_h_disconnect
    ScriptTemplate.CLEAR_COOKIES -> R.string.ops_sc_h_cookies
    ScriptTemplate.DISABLE_EXPIRED -> R.string.ops_sc_h_expired
    ScriptTemplate.USER_OFF -> R.string.ops_sc_h_user_off
    ScriptTemplate.USER_ON -> R.string.ops_sc_h_user_on
    ScriptTemplate.INTERFACE_OFF -> R.string.ops_sc_h_port_off
    ScriptTemplate.INTERFACE_ON -> R.string.ops_sc_h_port_on
    ScriptTemplate.DNS_FLUSH -> R.string.ops_sc_h_dns
    ScriptTemplate.NOTE -> R.string.ops_sc_h_note
}
