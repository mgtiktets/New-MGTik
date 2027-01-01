package ps.mgtik.hotspot.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.Search
import ps.mgtik.hotspot.data.hotspot.ADD_CANCELLED
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.generation.ExportColumn
import ps.mgtik.hotspot.domain.generation.ExportScope
import ps.mgtik.hotspot.domain.generation.FailureKind
import ps.mgtik.hotspot.domain.generation.GeneratedCredential
import ps.mgtik.hotspot.domain.generation.GenerationExport
import ps.mgtik.hotspot.domain.generation.GenerationResults
import ps.mgtik.hotspot.domain.generation.HotspotGeneration
import ps.mgtik.hotspot.domain.generation.ItemStatus
import ps.mgtik.hotspot.domain.generation.ResultFilter
import ps.mgtik.hotspot.domain.generation.ResultItem
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.util.ShareFiles
import ps.mgtik.hotspot.ui.viewmodel.GenerationRun
import ps.mgtik.hotspot.ui.viewmodel.HotspotViewModel
import java.io.File

/**
 * شاشة نتائج التوليد المستقلة: ملخص، مرشّحات حسب الحالة، قائمة كاملة بالتحديد المتعدد، سبب كل فشل مع الإجراء المقترح،
 * وإعادة محاولة الفاشل فقط وتصدير/نسخ. تُعرض بدل شاشة الإعدادات حين تتوفر نتيجة فعلية من الراوتر.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun HotspotResultsScreen(run: GenerationRun, vm: HotspotViewModel, onClose: () -> Unit) {
    val out = run.outcome ?: return
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val items = remember(run.credentials, out) {
        GenerationResults.build(run.credentials, out.added, out.failures.map { it.username to it.reason }, out.notAttempted)
    }
    val summary = remember(items) { GenerationResults.summarize(items) }
    var filter by rememberSaveable { mutableStateOf(ResultFilter.ALL) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var exportOpen by remember { mutableStateOf(false) }
    // المحفِّظان هنا (خارج ورقة التصدير) كي لا يُلغى تسجيلهما عند إغلاق الورقة قبل وصول نتيجة اختيار الملف
    val saveTxt = rememberTextSaver("text/plain")
    val saveCsv = rememberTextSaver("text/csv")
    var query by rememberSaveable { mutableStateOf("") }
    val visible = remember(items, filter, query) { GenerationResults.search(GenerationResults.filter(items, filter), query) }
    val retryTargets = remember(items, selected) { GenerationResults.retryable(items).filter { selected.isEmpty() || it.username in selected } }
    val ext = LocalMgtikExtendedColors.current
    val background = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.surface else Color.White
    BackHandler { if (selected.isNotEmpty()) selected = emptySet() else if (!run.running) onClose() }

    Scaffold(
        containerColor = background,
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.hres_title)) },
                navigationIcon = { IconButton(onClick = onClose, enabled = !run.running) { Icon(Icons.Default.Close, stringResource(R.string.hgen_result_dismiss)) } }
            )
        },
        bottomBar = {
            Surface(color = background, tonalElevation = Dimens.ElevationLevel2) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(Dimens.SpaceMD),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                ) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f), enabled = !run.running,
                        onClick = {
                            val pick = if (selected.isNotEmpty()) items.filter { it.username in selected } else items.filter { it.status == ItemStatus.CREATED }
                            clipboard.setText(AnnotatedString(HotspotGeneration.toClipboardText(pick.map { GeneratedCredential(it.username, it.password) })))
                            Toast.makeText(ctx, R.string.hotspot_gen_copied, Toast.LENGTH_SHORT).show()
                        }
                    ) { Icon(Icons.Default.ContentCopy, null, Modifier.size(Dimens.IconSizeSmall)); Text(" " + stringResource(if (selected.isEmpty()) R.string.hres_copy_created else R.string.hres_copy), maxLines = 1) }
                    Button(modifier = Modifier.weight(1f), enabled = !run.running, onClick = { exportOpen = true }) {
                        Icon(Icons.Default.Share, null, Modifier.size(Dimens.IconSizeSmall)); Text(" " + stringResource(R.string.hres_export), maxLines = 1)
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f), enabled = !run.running && retryTargets.isNotEmpty(),
                        onClick = { vm.retryGeneration(selected); selected = emptySet() }
                    ) { Icon(Icons.Default.Refresh, null, Modifier.size(Dimens.IconSizeSmall)); Text(" " + stringResource(R.string.hres_retry_fmt, retryTargets.size), maxLines = 1) }
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxWidth()) {
            if (run.running) {
                LinearProgressIndicator(progress = { if (run.total == 0) 0f else run.done / run.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                Column(Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    // المرحلة: قبل أول عنصر يُقرأ جدول المستخدمين لمنع التكرار، ثم تبدأ الإضافة
                    Text(
                        if (run.cancelling) stringResource(R.string.hres_cancelling)
                        else if (run.done == 0 && run.okCount + run.failCount == 0) stringResource(R.string.hres_phase_prepare)
                        else stringResource(R.string.hres_retrying, run.done, run.total),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(stringResource(R.string.hres_run_counts_fmt, run.okCount, run.failCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = vm::cancelGeneration, enabled = !run.cancelling) { Text(stringResource(R.string.hres_cancel_safe)) }
                }
            }
            val cancelledOutcome = run.outcome?.takeIf { !run.running && it.abortReason == ADD_CANCELLED }
            if (cancelledOutcome != null) {
                Text(
                    stringResource(R.string.hres_cancelled_note_fmt, cancelledOutcome.notAttempted.size), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceXS)
                )
            }
            if (run.errorResId != null || run.errorText != null) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(Dimens.ScreenHorizontalPadding)) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Text(stringResource(R.string.hres_retry_failed_title), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text(run.errorText ?: stringResource(run.errorResId ?: R.string.ERR_UNKNOWN), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.hres_retry_failed_kept), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            // ملخص
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
            ) {
                SummaryTile(stringResource(R.string.hres_created), summary.created, ext.success, Modifier.weight(1f))
                SummaryTile(stringResource(R.string.hres_failed), summary.failed, MaterialTheme.colorScheme.error, Modifier.weight(1f))
                SummaryTile(stringResource(R.string.hres_skipped), summary.skipped, ext.warning, Modifier.weight(1f))
                SummaryTile(stringResource(R.string.hres_pending), summary.notAttempted, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
            }
            // حالة العملية ككل ومدة آخر جولة (منفصلتان عن نجاح كل بطاقة)
            val state = GenerationResults.runState(summary, run.outcome?.abortReason == ADD_CANCELLED)
            Text(
                stringResource(
                    when (state) {
                        GenerationResults.RunState.COMPLETE -> R.string.hres_state_complete
                        GenerationResults.RunState.PARTIAL -> R.string.hres_state_partial
                        GenerationResults.RunState.CANCELLED -> R.string.hres_state_cancelled
                        GenerationResults.RunState.FAILED -> R.string.hres_state_failed
                    }
                ) + (run.durationMs?.let { " · " + stringResource(R.string.hres_duration_fmt, GenerationResults.formatDuration(it)) } ?: ""),
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding)
            )
            Text(
                if (summary.unresolved + summary.skipped == 0) stringResource(R.string.hres_all_done)
                else stringResource(R.string.hres_attention_fmt, summary.unresolved + summary.skipped) + " · " + stringResource(R.string.hres_logged_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding)
            )
            OutlinedTextField(
                value = query, onValueChange = { query = it; selected = emptySet() }, singleLine = true,
                label = { Text(stringResource(R.string.hres_search)) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = ""; selected = emptySet() }) { Icon(Icons.Default.Close, stringResource(R.string.hres_search_clear)) } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding)
            )
            // مرشّحات الحالة
            FlowRow(
                Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
            ) {
                listOf(
                    ResultFilter.ALL to (stringResource(R.string.hres_filter_all) to summary.total),
                    ResultFilter.CREATED to (stringResource(R.string.hres_created) to summary.created),
                    ResultFilter.FAILED to (stringResource(R.string.hres_failed) to summary.failed),
                    ResultFilter.SKIPPED to (stringResource(R.string.hres_skipped) to summary.skipped),
                    ResultFilter.NOT_ATTEMPTED to (stringResource(R.string.hres_pending) to summary.notAttempted)
                ).filter { (f, v) -> f == ResultFilter.ALL || v.second > 0 }.forEach { (f, v) ->
                    FilterChip(selected = filter == f, onClick = { filter = f; selected = emptySet() }, label = { Text("${v.first} (${v.second})") })
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = visible.map { it.username }.toSet() }, enabled = visible.isNotEmpty()) {
                    Text(stringResource(R.string.hres_select_all_fmt, visible.size))
                }
                if (selected.isNotEmpty()) {
                    TextButton(onClick = { selected = emptySet() }) { Text(stringResource(R.string.hres_clear_selection)) }
                    Text(stringResource(R.string.hres_selected_fmt, selected.size), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            HorizontalDivider()
            LazyColumn(Modifier.weight(1f)) {
                items(visible, key = { it.index }) { item ->
                    ResultRow(
                        item, item.username in selected,
                        onCopy = {
                            clipboard.setText(AnnotatedString(HotspotGeneration.toClipboardText(listOf(GeneratedCredential(item.username, item.password)))))
                            Toast.makeText(ctx, R.string.hotspot_gen_copied, Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        selected = if (item.username in selected) selected - item.username else selected + item.username
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    if (exportOpen) ExportSheet(items, selected, run.profile, saveTxt = saveTxt, saveCsv = saveCsv, onDismiss = { exportOpen = false })
}

@Composable
private fun SummaryTile(label: String, count: Int, color: Color, modifier: Modifier) {
    Surface(shape = MaterialTheme.shapes.medium, color = color.copy(alpha = 0.12f), modifier = modifier) {
        Column(Modifier.padding(vertical = Dimens.SpaceSM), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun ResultRow(item: ResultItem, checked: Boolean, onCopy: () -> Unit, onToggle: () -> Unit) {
    val ext = LocalMgtikExtendedColors.current
    val (icon, tint) = when (item.status) {
        ItemStatus.CREATED -> Icons.Default.CheckCircle to ext.success
        ItemStatus.FAILED -> Icons.Default.ErrorOutline to MaterialTheme.colorScheme.error
        ItemStatus.SKIPPED -> Icons.Default.Warning to ext.warning
        ItemStatus.NOT_ATTEMPTED -> Icons.Default.Refresh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXS),
        verticalAlignment = Alignment.Top
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Column(Modifier.weight(1f).padding(top = Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Icon(icon, null, Modifier.size(Dimens.IconSizeSmall), tint = tint)
                Text(item.username, fontFamily = MgtikMono, fontWeight = FontWeight.Medium)
            }
            Text(item.password, fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (item.status != ItemStatus.CREATED) {
                item.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = tint, fontFamily = MgtikMono) }
                Text(suggestion(item), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer4()
            }
        }
        if (item.status == ItemStatus.CREATED) IconButton(onClick = onCopy) { Icon(Icons.Default.ContentCopy, stringResource(R.string.hres_copy_one), Modifier.size(Dimens.IconSizeSmall)) }
    }
}

@Composable
private fun Spacer4() = androidx.compose.foundation.layout.Spacer(Modifier.size(Dimens.SpaceXS))

@Composable
private fun suggestion(item: ResultItem): String = stringResource(
    when {
        item.status == ItemStatus.NOT_ATTEMPTED -> R.string.hres_why_pending
        item.kind == FailureKind.TRANSIENT -> R.string.hres_tip_transient
        item.kind == FailureKind.CONFLICT -> R.string.hres_tip_conflict
        item.kind == FailureKind.INVALID_DATA -> R.string.hres_tip_invalid
        else -> R.string.hres_tip_unknown
    }
)

/** عدد أسطر المعاينة (الرأس + بضعة سجلات)؛ الملف الكامل يُبنى من المحتوى نفسه. */
private const val PREVIEW_LINES = 8

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ExportSheet(
    items: List<ResultItem>, selected: Set<String>, profile: String,
    saveTxt: (String, String) -> Unit, saveCsv: (String, String) -> Unit, onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var scope by remember { mutableStateOf(if (selected.isNotEmpty()) ExportScope.SELECTED else ExportScope.CREATED) }
    var csv by remember { mutableStateOf(false) }   // TXT هو الافتراضي
    // قائمة مرتبة: ترتيبها هو ترتيب أعمدة الملف
    var columns by remember { mutableStateOf(listOf(ExportColumn.USERNAME, ExportColumn.PASSWORD)) }
    val defaultBase = remember { hotspotTxtName("hotspot_results", "txt").removeSuffix(".txt") }
    var nameInput by remember { mutableStateOf(defaultBase) }
    val chosen = remember(items, scope, selected) { GenerationExport.select(items, scope, selected) }
    val lCreated = stringResource(R.string.hres_created); val lFailed = stringResource(R.string.hres_failed)
    val lSkipped = stringResource(R.string.hres_skipped); val lPending = stringResource(R.string.hres_pending)
    val statusLabels = remember(lCreated, lFailed, lSkipped, lPending) {
        mapOf(ItemStatus.CREATED to lCreated, ItemStatus.FAILED to lFailed, ItemStatus.SKIPPED to lSkipped, ItemStatus.NOT_ATTEMPTED to lPending)
    }
    // المصدر الوحيد للمعاينة والحفظ والمشاركة
    val content = remember(chosen, columns, csv, profile, statusLabels) {
        GenerationExport.content(chosen, columns, csv, profile) { statusLabels.getValue(it.status) }
    }
    val finalName = GenerationExport.fileName(nameInput, csv, defaultBase)
    val colLabels = mapOf(
        ExportColumn.USERNAME to stringResource(R.string.hres_col_username), ExportColumn.PASSWORD to stringResource(R.string.hres_col_password),
        ExportColumn.STATUS to stringResource(R.string.hres_col_status), ExportColumn.REASON to stringResource(R.string.hres_col_reason),
        ExportColumn.PROFILE to stringResource(R.string.hres_col_profile)
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Text(stringResource(R.string.hres_export_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.hres_scope), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                listOf(
                    ExportScope.CREATED to R.string.hres_scope_created, ExportScope.FAILED to R.string.hres_scope_failed,
                    ExportScope.ALL to R.string.hres_scope_all, ExportScope.SELECTED to R.string.hres_scope_selected
                ).forEach { (k, r) ->
                    FilterChip(selected = scope == k, enabled = k != ExportScope.SELECTED || selected.isNotEmpty(), onClick = { scope = k }, label = { Text(stringResource(r)) })
                }
            }
            Text(stringResource(R.string.hres_format), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                FilterChip(selected = csv, onClick = { csv = true }, label = { Text("CSV") })
                FilterChip(selected = !csv, onClick = { csv = false }, label = { Text("TXT") })
            }
            if (csv) Text(stringResource(R.string.hres_csv_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.hres_columns), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                ExportColumn.values().forEach { c ->
                    FilterChip(
                        selected = c in columns, label = { Text(colLabels.getValue(c)) },
                        // لا يُترك التصدير بلا أعمدة: آخر عمود محدد لا يُلغى
                        onClick = { columns = GenerationExport.toggleColumn(columns, c) }
                    )
                }
            }
            if (columns.size > 1) {
                Text(stringResource(R.string.hres_col_order), style = MaterialTheme.typography.labelLarge)
                columns.forEachIndexed { i, c ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. " + colLabels.getValue(c), Modifier.weight(1f))
                        IconButton(onClick = { columns = GenerationExport.moveColumn(columns, c, -1) }, enabled = i > 0) {
                            Icon(Icons.Default.ArrowUpward, stringResource(R.string.hres_col_up))
                        }
                        IconButton(onClick = { columns = GenerationExport.moveColumn(columns, c, +1) }, enabled = i < columns.lastIndex) {
                            Icon(Icons.Default.ArrowDownward, stringResource(R.string.hres_col_down))
                        }
                    }
                }
            }
            OutlinedTextField(
                value = nameInput, onValueChange = { nameInput = it.take(80) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.hres_filename)) }, suffix = { Text(if (csv) ".csv" else ".txt") }
            )
            if (finalName != nameInput.trim() + (if (csv) ".csv" else ".txt"))
                Text(stringResource(R.string.hres_final_name_fmt, finalName), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.hres_export_count_fmt, chosen.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // معاينة حرفية من المحتوى نفسه الذي سيُحفظ (علامة Tab تُعرض ⇥ للعرض فقط)
            if (chosen.isNotEmpty()) {
                val pv = remember(content) { GenerationExport.preview(content, PREVIEW_LINES) }
                Text(stringResource(R.string.hres_preview), style = MaterialTheme.typography.labelLarge)
                Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(Dimens.RadiusMD), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        pv.text.replace("\t", " ⇥ "), Modifier.padding(Dimens.SpaceMD).horizontalScroll(rememberScrollState()),
                        fontFamily = MgtikMono, style = MaterialTheme.typography.bodySmall, softWrap = false
                    )
                }
                if (pv.truncated) Text(stringResource(R.string.hres_preview_more_fmt, PREVIEW_LINES - 1, chosen.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(
                enabled = chosen.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
                onClick = {
                    (if (csv) saveCsv else saveTxt)(finalName, content)
                    onDismiss()
                }
            ) { Icon(Icons.Default.Save, null, Modifier.size(Dimens.IconSizeSmall)); Text(" " + stringResource(R.string.hres_export_save)) }
            OutlinedButton(
                enabled = chosen.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
                onClick = { shareResults(ctx, finalName, csv, content); onDismiss() }
            ) { Icon(Icons.Default.Share, null, Modifier.size(Dimens.IconSizeSmall)); Text(" " + stringResource(R.string.hres_export_share)) }
        }
    }
}

/** يكتب الملف في cacheDir/exports (مسار FileProvider الحالي) ثم يشاركه؛ لا يلمس الراوتر. */
private fun shareResults(context: Context, fileName: String, csv: Boolean, content: String) {
    runCatching {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeText(content, Charsets.UTF_8)
        ShareFiles.share(context, file, if (csv) "text/csv" else "text/plain")
    }.onFailure { Toast.makeText(context, R.string.hotspot_gen_share_failed, Toast.LENGTH_SHORT).show() }
}
