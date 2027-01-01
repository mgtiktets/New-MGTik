package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.theme.Dimens

/*
 * نظام الفلاتر الموحّد (قابل لإعادة الاستخدام في كل الشاشات):
 *  - FilterGroup: مجموعة خيارات (متعددة أو مفردة، مع بحث داخلي للقوائم الطويلة).
 *  - FilterSelection: الاختيار الحالي؛ داخل المجموعة OR وبين المجموعات AND (يطبّقه المستدعي).
 *  - MgtikFilterSheet: ورقة سفلية بنسخة مسودة + تطبيق/إعادة تعيين.
 *  - ActiveFilterChips: الفلاتر النشطة كعناصر يمكن إزالة كلٍّ منها منفرداً.
 *  - rememberFilterSelection: حالة محفوظة (تبقى عند التنقل وإعادة إنشاء الشاشة).
 */

enum class FilterMode { Multi, Single }

@Immutable
data class FilterOption(val key: String, val label: String)

@Immutable
data class FilterGroup(
    val id: String,
    val title: String,
    val options: List<FilterOption>,
    val mode: FilterMode = FilterMode.Multi,
    val searchable: Boolean = false,
    /** للمجموعة المفردة: الخيار الافتراضي (لا يُعدّ فلتراً نشطاً ولا يظهر كشريحة). */
    val defaultKey: String? = null
)

@Immutable
data class FilterSelection(val selected: Map<String, Set<String>> = emptyMap()) {
    /** المفاتيح المختارة صراحةً في المجموعة (فارغة = لا تصفية أو الافتراضي). */
    fun keys(groupId: String): Set<String> = selected[groupId] ?: emptySet()

    fun toggle(group: FilterGroup, key: String): FilterSelection {
        val current = keys(group.id)
        val next: Set<String> = when (group.mode) {
            FilterMode.Multi -> if (key in current) current - key else current + key
            FilterMode.Single -> if (key in current || key == group.defaultKey) emptySet() else setOf(key)
        }
        return withGroup(group.id, next)
    }

    fun remove(groupId: String, key: String): FilterSelection = withGroup(groupId, keys(groupId) - key)

    private fun withGroup(groupId: String, keys: Set<String>): FilterSelection =
        FilterSelection(if (keys.isEmpty()) selected - groupId else selected + (groupId to keys))

    val isEmpty: Boolean get() = selected.isEmpty()
    val activeCount: Int get() = selected.values.sumOf { it.size }
}

@Immutable
data class ActiveFilter(val groupId: String, val key: String, val label: String)

fun activeFilters(groups: List<FilterGroup>, selection: FilterSelection): List<ActiveFilter> =
    groups.flatMap { g ->
        g.options.filter { it.key in selection.keys(g.id) }.map { ActiveFilter(g.id, it.key, it.label) }
    }

private const val SEP = "\u0001"

val FilterSelectionSaver: Saver<FilterSelection, Any> = Saver(
    save = { sel -> ArrayList(sel.selected.flatMap { (g, ks) -> ks.map { k -> g + SEP + k } }) },
    restore = { raw ->
        @Suppress("UNCHECKED_CAST")
        val list = raw as? List<String> ?: emptyList()
        val map = HashMap<String, Set<String>>()
        list.forEach { entry ->
            val i = entry.indexOf(SEP)
            if (i > 0) map[entry.substring(0, i)] = (map[entry.substring(0, i)] ?: emptySet()) + entry.substring(i + 1)
        }
        FilterSelection(map)
    }
)

@Composable
fun rememberFilterSelection(): MutableState<FilterSelection> =
    rememberSaveable(stateSaver = FilterSelectionSaver) { mutableStateOf(FilterSelection()) }

/** أقصى عدد خيارات يُرسم في مجموعة قابلة للبحث (يحمي الأداء مع قوائم طويلة كالملاك). */
private const val MAX_VISIBLE_OPTIONS = 30

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MgtikFilterSheet(
    groups: List<FilterGroup>,
    initial: FilterSelection,
    onApply: (FilterSelection) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(initial) }

    fun close(after: () -> Unit) {
        scope.launch { sheetState.hide(); after(); onDismiss() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.ds_filter_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { draft = FilterSelection() }, enabled = !draft.isEmpty) {
                    Text(stringResource(R.string.ds_filter_reset))
                }
            }
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceLG)
            ) {
                groups.forEach { group ->
                    var query by remember(group.id) { mutableStateOf("") }
                    val chosen = draft.keys(group.id)
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Text(group.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        if (group.searchable) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                placeholder = { Text(stringResource(R.string.ds_filter_search_options)) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        val matching = remember(group.options, query) {
                            val q = query.trim()
                            if (q.isEmpty()) group.options else group.options.filter { it.label.contains(q, ignoreCase = true) }
                        }
                        val shown = if (group.searchable) {
                            (matching.filter { it.key in chosen } + matching.filter { it.key !in chosen }).take(MAX_VISIBLE_OPTIONS)
                        } else matching
                        if (shown.isEmpty()) {
                            Text(
                                stringResource(R.string.ds_filter_no_match),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM),
                            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                        ) {
                            shown.forEach { opt ->
                                val isSelected = if (group.mode == FilterMode.Single && chosen.isEmpty()) {
                                    opt.key == group.defaultKey
                                } else opt.key in chosen
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { draft = draft.toggle(group, opt.key) },
                                    label = { Text(opt.label) }
                                )
                            }
                        }
                        if (group.searchable && matching.size > shown.size) {
                            Text(
                                stringResource(R.string.ds_filter_more_fmt, shown.size, matching.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            Button(
                onClick = { val result = draft; close { onApply(result) } },
                modifier = Modifier.fillMaxWidth().padding(bottom = Dimens.SpaceLG)
            ) { Text(stringResource(R.string.ds_filter_apply)) }
        }
    }
}

/** شرائح الفلاتر النشطة؛ كل شريحة تُزال منفردةً، وزر «مسح الكل» عند وجود أكثر من شريحة. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActiveFilterChips(
    filters: List<ActiveFilter>,
    onRemove: (ActiveFilter) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (filters.isEmpty()) return
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM),
        verticalAlignment = Alignment.CenterVertically
    ) {
        filters.forEach { f ->
            val removeDesc = stringResource(R.string.ds_filter_remove_fmt, f.label)
            InputChip(
                selected = true,
                onClick = { onRemove(f) },
                label = { Text(f.label) },
                trailingIcon = {
                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeSmall))
                },
                modifier = Modifier.semantics { contentDescription = removeDesc }
            )
        }
        if (filters.size > 1) {
            TextButton(onClick = onClearAll) { Text(stringResource(R.string.ds_filter_clear_all)) }
        }
    }
}
