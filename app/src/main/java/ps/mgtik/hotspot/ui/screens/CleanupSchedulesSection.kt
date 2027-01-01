@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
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
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import ps.mgtik.hotspot.ui.viewmodel.ScheduleTemplate
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.cleanup.CleanupFilterEngine
import ps.mgtik.hotspot.domain.cleanup.CleanupScope
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.FilterLogic
import ps.mgtik.hotspot.domain.cleanup.schedule.*
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.CleanupScheduleViewModelBase
import ps.mgtik.hotspot.ui.viewmodel.ScheduleEditor
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** قسم «الجدولة» داخل تبويب Cleanup: قائمة المجدولات المستقلة لهذا التبويب وإدارتها (إضافة/تعديل/تفعيل/حذف/تنفيذ يدوي/سجل). */
@Composable
internal fun CleanupSchedulesSection(scope: CleanupScope, vm: CleanupScheduleViewModelBase, modifier: Modifier = Modifier) {
    val s by vm.ui.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val manual = s.lastManual
    val manualText = manual?.let { stringResource(R.string.cl_manual_result, stringResource(runStatusRes(it.status)), it.processed) }
    LaunchedEffect(manual) { if (manualText != null) { snackbar.showSnackbar(manualText); vm.consumeManual() } }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxSize(), contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            item(key = "intro") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Text(stringResource(if (scope == CleanupScope.UM) R.string.cl_sch_intro_um else R.string.cl_sch_intro_router), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.cl_sch_android_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = vm::newSchedule, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Text(stringResource(R.string.cl_sch_add), Modifier.padding(start = Dimens.SpaceSM)) }
                }
            }
            item(key = "templates") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Text(stringResource(R.string.cl_sch_templates), style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        ScheduleTemplate.forScope(scope).forEach { t ->
                            AssistChip(onClick = { vm.newFromTemplate(t) }, label = { Text(stringResource(templateRes(t.key))) })
                        }
                    }
                }
            }
            if (s.schedules.isEmpty()) item(key = "empty") {
                MgtikEmptyStateWithAction(icon = Icons.Default.Schedule, title = stringResource(R.string.cl_sch_empty), hint = stringResource(R.string.cl_sch_empty_hint), modifier = Modifier.fillMaxWidth())
            }
            items(s.schedules, key = { it.id }) { sc ->
                ScheduleCard(
                    sc, running = sc.id in s.runningIds,
                    onToggle = { vm.setEnabled(sc, it) }, onRun = { vm.runNow(sc) }, onEdit = { vm.edit(sc) },
                    onHistory = { vm.showHistory(sc) }, onDelete = { vm.requestDelete(sc) }
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    s.editor?.let { ScheduleEditorSheet(it, scope, vm) }
    s.historyFor?.let { sc -> ScheduleHistorySheet(sc, s.history, vm::hideHistory) }
    s.deleteConfirm?.let { sc ->
        MgtikAlertDialog(
            onDismissRequest = vm::dismissDelete,
            title = { Text(stringResource(R.string.cl_sch_delete_title)) },
            text = { Text(stringResource(R.string.cl_sch_delete_body, sc.name)) },
            confirmButton = { TextButton(onClick = vm::confirmDelete) { Text(stringResource(R.string.umdb_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = vm::dismissDelete) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }
}

@Composable
private fun ScheduleCard(sc: CleanupSchedule, running: Boolean, onToggle: (Boolean) -> Unit, onRun: () -> Unit, onEdit: () -> Unit, onHistory: () -> Unit, onDelete: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val next = CleanupScheduleMath.nextRun(sc, System.currentTimeMillis(), zone)
    val stateRes = when {
        !sc.enabled -> R.string.cl_sch_state_off
        sc.lastStatus == RunStatus.FAILED -> R.string.cl_sch_state_failed
        else -> R.string.cl_sch_state_on
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sc.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(targetRes(sc.target)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                }
                Text(stringResource(stateRes), style = MaterialTheme.typography.labelMedium,
                    color = if (stateRes == R.string.cl_sch_state_failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = Dimens.SpaceSM))
                Switch(checked = sc.enabled, onCheckedChange = onToggle)
            }
            Text(filterSummary(sc), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(patternSummary(sc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.cl_sch_next, next?.let { fmt(it) } ?: stringResource(R.string.cl_sch_none)), style = MaterialTheme.typography.bodySmall)
            Text(
                if (sc.lastRunMillis > 0) stringResource(R.string.cl_sch_last, fmt(sc.lastRunMillis), sc.lastStatus?.let { stringResource(runStatusRes(it)) }.orEmpty())
                else stringResource(R.string.cl_sch_never_run),
                style = MaterialTheme.typography.bodySmall, color = if (sc.lastStatus == RunStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (sc.lastMessage.isNotBlank()) Text(sc.lastMessage, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = onRun, enabled = !running) { Icon(Icons.Default.PlayArrow, stringResource(R.string.cl_sch_run_now)) }
                IconButton(onClick = onHistory) { Icon(Icons.Default.History, stringResource(R.string.umdb_history)) }
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, stringResource(R.string.cl_sch_edit)) }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.umdb_delete)) }
            }
        }
    }
}

@Composable
private fun filterSummary(sc: CleanupSchedule): String = when {
    sc.target == CleanupTarget.ROUTER_LOGS -> stringResource(R.string.cl_sch_logs_summary, sc.minEntries)
    else -> CleanupFilterEngine.describe(sc.filter).ifBlank { "—" } + "  ·  " + stringResource(R.string.cl_sch_limit_summary, sc.maxItems)
}

@Composable
private fun patternSummary(sc: CleanupSchedule): String {
    val time = "%02d:%02d".format(sc.hour, sc.minute)
    return when (sc.kind) {
        ScheduleKind.DAILY -> stringResource(R.string.cl_sch_sum_daily, time)
        ScheduleKind.WEEKLY -> stringResource(R.string.cl_sch_sum_weekly, sc.weekdays.sorted().joinToString("، ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }, time)
        ScheduleKind.MONTHLY -> stringResource(R.string.cl_sch_sum_monthly, sc.dayOfMonth, time)
        ScheduleKind.INTERVAL -> stringResource(R.string.cl_sch_sum_interval, if (sc.intervalMinutes % 60 == 0L) "${sc.intervalMinutes / 60}" else "%.1f".format(Locale.ROOT, sc.intervalMinutes / 60.0), sc.startDate, time)
        ScheduleKind.ONCE -> stringResource(R.string.cl_sch_sum_once, sc.startDate, time)
    }
}

// ───────────────────────── المحرر ─────────────────────────

@Composable
private fun SectionCard(@StringRes title: Int, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun ScheduleEditorSheet(e: ScheduleEditor, scope: CleanupScope, vm: CleanupScheduleViewModelBase) {
    val actions = remember(vm) { ConditionActions(vm::setField, vm::setOp, vm::setText, vm::setDataUnit, vm::setSpanUnit, vm::removeCondition) }
    var filtersOpen by remember(e.id) { mutableStateOf(e.drafts.isEmpty()) }
    val filtersVisible = filtersOpen || e.invalidDrafts.isNotEmpty() || ScheduleIssue.FILTER_INVALID in e.issues
    ModalBottomSheet(onDismissRequest = vm::dismissEditor, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            Text(stringResource(if (e.id == null) R.string.cl_sch_add else R.string.cl_sch_edit), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            SectionCard(R.string.cl_sch_step_what) {
                OutlinedTextField(value = e.name, onValueChange = vm::setName, singleLine = true, label = { Text(stringResource(R.string.cl_sch_name)) }, isError = ScheduleIssue.NAME_EMPTY in e.issues, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.cl_sch_type), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    scope.schedulableTargets.forEach { t -> FilterChip(selected = e.target == t, enabled = e.id == null, onClick = { vm.setTarget(t) }, label = { Text(stringResource(targetRes(t))) }) }
                }
                if (e.target == CleanupTarget.ROUTER_LOGS) {
                    Text(stringResource(R.string.cl_sch_logs_whole), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    OutlinedTextField(value = e.minEntries, onValueChange = vm::setMinEntries, singleLine = true, label = { Text(stringResource(R.string.cl_sch_min_entries)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (e.drafts.isEmpty()) stringResource(R.string.umc_no_conditions) else stringResource(R.string.cl_sch_filters_count, e.drafts.size),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium
                        )
                        TextButton(onClick = { filtersOpen = !filtersOpen }) { Text(stringResource(if (filtersVisible) R.string.cl_sch_filters_hide else R.string.cl_sch_filters_edit)) }
                    }
                    if (filtersVisible) {
                        ConditionSections(e.drafts, e.invalidDrafts, e.target, actions, busy = false) { vm.addCondition(it) }
                        OutlinedTextField(value = e.protectedUsernames, onValueChange = vm::setProtectedUsernames, label = { Text(stringResource(R.string.umc_protect_usernames)) }, modifier = Modifier.fillMaxWidth())
                        if (e.target == CleanupTarget.USERS || e.target == CleanupTarget.HOTSPOT_USERS)
                            OutlinedTextField(value = e.protectedProfiles, onValueChange = vm::setProtectedProfiles, label = { Text(stringResource(R.string.umc_protect_profiles)) }, modifier = Modifier.fillMaxWidth())
                    }
                    if (ScheduleIssue.FILTER_INVALID in e.issues) Text(stringResource(R.string.cl_si_filter), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = e.maxItems, onValueChange = vm::setMaxItems, singleLine = true, label = { Text(stringResource(R.string.cl_sch_max_items)) },
                        supportingText = { Text(stringResource(R.string.cl_sch_max_items_hint)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                }
            }

            SectionCard(R.string.cl_sch_step_when) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    ScheduleKind.entries.forEach { k -> FilterChip(selected = e.kind == k, onClick = { vm.setKind(k) }, label = { Text(stringResource(kindRes(k))) }) }
                }
                if (e.kind == ScheduleKind.WEEKLY) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    (1..7).forEach { d -> FilterChip(selected = d in e.weekdays, onClick = { vm.toggleWeekday(d) }, label = { Text(DayOfWeek.of(d).getDisplayName(TextStyle.SHORT, Locale.getDefault())) }) }
                }
                if (e.kind == ScheduleKind.MONTHLY) OutlinedTextField(value = e.dayOfMonth, onValueChange = vm::setDayOfMonth, singleLine = true, label = { Text(stringResource(R.string.cl_sch_day_of_month)) },
                    supportingText = { Text(stringResource(R.string.cl_sch_day_of_month_hint)) }, isError = ScheduleIssue.DAY_OF_MONTH_INVALID in e.issues,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                if (e.kind == ScheduleKind.INTERVAL) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        listOf("0.25" to 15, "0.5" to 30, "1" to 60, "3" to 180, "6" to 360, "12" to 720, "24" to 1440).forEach { (hours, min) ->
                            FilterChip(selected = e.intervalHours == hours, onClick = { vm.setIntervalHours(hours) },
                                label = { Text(if (min < 60) stringResource(R.string.cl_sch_chip_min, min) else stringResource(R.string.cl_sch_chip_hour, min / 60)) })
                        }
                    }
                    OutlinedTextField(value = e.intervalHours, onValueChange = vm::setIntervalHours, singleLine = true, label = { Text(stringResource(R.string.cl_sch_interval_hours)) },
                        supportingText = { Text(stringResource(R.string.cl_sch_interval_hint)) }, isError = ScheduleIssue.INTERVAL_INVALID in e.issues,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                }
                Text(stringResource(if (e.kind == ScheduleKind.ONCE) R.string.cl_sch_date_once else R.string.cl_sch_start_date), style = MaterialTheme.typography.labelLarge)
                DateField(e.startDate, futureOnly = e.kind == ScheduleKind.ONCE, onPick = vm::setStartDate)
                Text(stringResource(R.string.cl_sch_time), style = MaterialTheme.typography.labelLarge)
                TimeField(e.hour, e.minute, onPick = vm::setTime)
                Text(stringResource(R.string.cl_sch_start_date_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val next = vm.nextPreview(e)
                Text(
                    stringResource(R.string.cl_sch_next_preview, next?.let { fmt(it) } ?: stringResource(R.string.cl_sch_none)),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.cl_sch_enabled), Modifier.weight(1f))
                Switch(checked = e.enabled, onCheckedChange = vm::setEditorEnabled)
            }
            e.issues.filter { it != ScheduleIssue.FILTER_INVALID }.distinct().forEach { Text(stringResource(issueRes(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = vm::dismissEditor, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.umdb_cancel)) }
                Button(onClick = vm::save, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.cl_sch_save)) }
            }
        }
    }
}

/** منتقي تاريخ Material بدل الكتابة اليدوية. مرة واحدة: لا يسمح بيوم ماضٍ. القيمة تُخزَّن yyyy-MM-dd. */
@Composable
private fun DateField(value: String, futureOnly: Boolean, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.CalendarMonth, null)
        Text(value.ifBlank { stringResource(R.string.cl_sch_pick_date) }, Modifier.padding(start = Dimens.SpaceSM))
    }
    if (open) {
        val todayUtc = java.time.LocalDate.now().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        val initial = runCatching { java.time.LocalDate.parse(value).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = initial,
            selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = !futureOnly || utcTimeMillis >= todayUtc }
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()) }
                    open = false
                }) { Text(stringResource(R.string.cl_ok)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.umdb_cancel)) } }
        ) { DatePicker(state = state) }
    }
}

/** منتقي وقت 24 ساعة؛ القيم تُخزَّن ساعة ودقيقة منفصلتين كما يتوقع المجدول. */
@Composable
private fun TimeField(hour: String, minute: String, onPick: (Int, Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val h = hour.toIntOrNull()?.coerceIn(0, 23) ?: 3
    val m = minute.toIntOrNull()?.coerceIn(0, 59) ?: 0
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.AccessTime, null)
        Text("%02d:%02d".format(h, m), Modifier.padding(start = Dimens.SpaceSM))
    }
    if (open) {
        val state = rememberTimePickerState(initialHour = h, initialMinute = m, is24Hour = true)
        MgtikAlertDialog(
            onDismissRequest = { open = false },
            text = { TimePicker(state = state) },
            confirmButton = { TextButton(onClick = { onPick(state.hour, state.minute); open = false }) { Text(stringResource(R.string.cl_ok)) } },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.umdb_cancel)) } }
        )
    }
}

@StringRes
private fun templateRes(key: String): Int = when (key) {
    "um_expired_daily" -> R.string.cl_tpl_um_expired_daily
    "um_ended_sessions_weekly" -> R.string.cl_tpl_um_sessions_weekly
    "hs_expired_daily" -> R.string.cl_tpl_hs_expired_daily
    "hs_disabled_weekly" -> R.string.cl_tpl_hs_disabled_weekly
    else -> R.string.cl_tpl_logs_monthly
}

// ───────────────────────── السجل ─────────────────────────

@Composable
private fun ScheduleHistorySheet(sc: CleanupSchedule, runs: List<ScheduleRun>, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.cl_sch_history_title, sc.name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (runs.isEmpty()) Text(stringResource(R.string.umdb_history_empty))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
                items(runs, key = { "${it.startedAtMillis}-${it.status}-${it.trigger}" }) { r ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                            Row {
                                Text(stringResource(runStatusRes(r.status)), Modifier.weight(1f), fontWeight = FontWeight.Bold,
                                    color = if (r.status == RunStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                                Text(stringResource(if (r.trigger == RunTrigger.MANUAL) R.string.cl_sch_trigger_manual else R.string.cl_sch_trigger_auto), style = MaterialTheme.typography.labelMedium)
                            }
                            Text(fmt(r.startedAtMillis), style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.cl_sch_run_counts, r.matched, r.processed, r.failed), style = MaterialTheme.typography.bodySmall)
                            if (r.message.isNotBlank()) Text(r.message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────── مساعدات ─────────────────────────

private val dtFmt: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
private fun fmt(ms: Long): String = dtFmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

@StringRes
internal fun runStatusRes(s: RunStatus): Int = when (s) {
    RunStatus.SUCCESS -> R.string.cl_rs_success; RunStatus.PARTIAL -> R.string.cl_rs_partial; RunStatus.FAILED -> R.string.cl_rs_failed
    RunStatus.NOTHING_TO_DO -> R.string.cl_rs_nothing; RunStatus.SKIPPED_OFFLINE -> R.string.cl_rs_offline; RunStatus.SKIPPED_LIMIT -> R.string.cl_rs_limit
    RunStatus.SKIPPED_BUSY -> R.string.cl_rs_busy; RunStatus.MISSED -> R.string.cl_rs_missed
}

@StringRes
private fun kindRes(k: ScheduleKind): Int = when (k) {
    ScheduleKind.DAILY -> R.string.cl_kind_daily; ScheduleKind.WEEKLY -> R.string.cl_kind_weekly; ScheduleKind.MONTHLY -> R.string.cl_kind_monthly
    ScheduleKind.INTERVAL -> R.string.cl_kind_interval; ScheduleKind.ONCE -> R.string.cl_kind_once
}

@StringRes
private fun issueRes(i: ScheduleIssue): Int = when (i) {
    ScheduleIssue.NAME_EMPTY -> R.string.cl_si_name; ScheduleIssue.TARGET_NOT_FOR_SCOPE -> R.string.cl_si_target; ScheduleIssue.FILTER_INVALID -> R.string.cl_si_filter
    ScheduleIssue.START_DATE_INVALID -> R.string.cl_si_start; ScheduleIssue.WEEKDAYS_EMPTY -> R.string.cl_si_weekdays; ScheduleIssue.DAY_OF_MONTH_INVALID -> R.string.cl_si_dom
    ScheduleIssue.INTERVAL_INVALID -> R.string.cl_si_interval; ScheduleIssue.TIME_INVALID -> R.string.cl_si_time; ScheduleIssue.ONCE_IN_PAST -> R.string.cl_si_once_past
    ScheduleIssue.LIMIT_INVALID -> R.string.cl_si_limit
    ScheduleIssue.LOG_SCHEDULE_DISABLED -> R.string.cl_si_log_schedule_disabled
}
