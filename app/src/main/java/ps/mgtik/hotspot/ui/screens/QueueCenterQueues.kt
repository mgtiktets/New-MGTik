@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.domain.queue.QueueMetrics
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikSearchField
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.MgtikTheme

private enum class RowFilter(val title: String) {
    ALL("الكل"), BUSY("مزدحمة"), ACTIVE("تعمل"), DISABLED("معطلة"), DYNAMIC("ديناميكية");

    fun matches(q: Map<String, String>) = when (this) {
        ALL -> true
        BUSY -> (QueueMetrics.usage(q) ?: 0f) >= 0.75f
        ACTIVE -> q["disabled"] != "true"
        DISABLED -> q["disabled"] == "true"
        DYNAMIC -> q["dynamic"] == "true"
    }
}

/** السرعة الحالية مقابل الحد، وشريط الإشغال إن وُجد حد. */
@Composable
internal fun QueueRate(q: Map<String, String>) {
    val pair = QueueMetrics.pair(q["rate"])
    val text = when {
        pair != null -> "↓ ${QueueMetrics.format(pair.down)}   ↑ ${QueueMetrics.format(pair.up)}"
        else -> QueueMetrics.single(q["rate"])?.let { QueueMetrics.format(it) } ?: "السرعة غير متوفرة"
    }
    Text(text, style = MaterialTheme.typography.bodyMedium)
    val limit = QueueMetrics.pair(q["max-limit"])?.let { "الحد ↓ ${limitText(it.down)}  ↑ ${limitText(it.up)}" }
        ?: QueueMetrics.single(q["max-limit"])?.let { "الحد ${limitText(it)}" }
    limit?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    QueueMetrics.usage(q)?.let { usage ->
        val color = when (QueueMetrics.load(usage)) {
            QueueMetrics.Load.NORMAL -> MgtikTheme.extendedColors.success
            QueueMetrics.Load.HIGH -> MgtikTheme.extendedColors.warning
            QueueMetrics.Load.SATURATED -> MaterialTheme.colorScheme.error
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            LinearProgressIndicator(progress = { usage.coerceIn(0f, 1f) }, modifier = Modifier.weight(1f), color = color)
            Text("${(usage * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

private fun limitText(bps: Long) = if (bps == 0L) "بلا حد" else QueueMetrics.format(bps)

/** حالة شاشة قائمة واحدة: البحث والمرشح والتحديد والتفاصيل والتعديل. */
internal class QueueListState {
    var search by mutableStateOf("")
    var selecting by mutableStateOf(false)
    val picked = mutableStateMapOf<String, Boolean>()
    var open by mutableStateOf<String?>(null)
    var editing by mutableStateOf<Map<String, String>?>(null)
    var adding by mutableStateOf(false)
    var filterName by mutableStateOf("ALL")
}

internal fun LazyListScope.queueList(
    path: String, rows: List<Map<String, String>>, state: QueueListState, vm: QueueCenterViewModel, ask: Ask
) {
    val isQueue = path == "/queue/simple" || path == "/queue/tree"
    val isProfile = path.endsWith("/profile")
    val filter = RowFilter.valueOf(state.filterName)
    val shown = rows.filter { q ->
        filter.matches(q) && (state.search.isBlank() || q.values.any { it.contains(state.search, true) })
    }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            if (isProfile) Text("اربط البروفايل بطابور المجموعة عبر parent-queue ليبقى Rate Limit الفردي كما هو. " +
                "قيمة الراديوس من يوزر مانجر قد تتقدم على البروفايل، فتحقق بعد إعادة اتصال المشترك.",
                style = MaterialTheme.typography.bodySmall)
            MgtikSearchField(query = state.search, onQueryChange = { state.search = it }, placeholder = "بحث")
            if (isQueue) FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                RowFilter.values().forEach { f ->
                    MgtikFilterChip(selected = filter == f, onClick = { state.filterName = f.name },
                        label = "${f.title} (${rows.count(f::matches)})")
                }
            }
            if (!isProfile) Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Button({ state.adding = true }, enabled = !vm.busy) { Text("إضافة") }
                if (isQueue) OutlinedButton({ state.selecting = !state.selecting; state.picked.clear() }) {
                    Text(if (state.selecting) "إنهاء التحديد" else "تحديد متعدد")
                }
            }
            if (state.selecting) {
                val chosen = rows.filter { state.picked[it[".id"]] == true && it["dynamic"] != "true" }
                Row {
                    listOf(false to "تفعيل", true to "تعطيل").forEach { (off, title) ->
                        TextButton(enabled = !vm.busy && chosen.isNotEmpty(), onClick = {
                            ask("$title ${chosen.size} طوابير: ${chosen.joinToString { it["name"].orEmpty() }}؟") {
                                vm.bulk(path, chosen, off); state.picked.clear()
                            }
                        }) { Text("$title المحدد (${chosen.size})") }
                    }
                }
            }
            if (shown.isEmpty()) Text("لا توجد عناصر مطابقة.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    items(shown) { q ->
        val id = q[".id"]
        MgtikCard(modifier = Modifier.fillMaxWidth(), onClick = { state.open = id }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.selecting && q["dynamic"] != "true" && id != null)
                    Checkbox(state.picked[id] == true, { state.picked[id] = it })
                Column(Modifier.weight(1f)) {
                    Text(q["name"].orEmpty(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    val sub = when {
                        isProfile -> "السرعة ${q["rate-limit"] ?: "-"} · الأب ${q["parent-queue"] ?: "none"}"
                        path == "/queue/type" -> listOfNotNull(q["kind"], q["pcq-rate"], q["pcq-classifier"]).joinToString(" · ")
                        else -> listOfNotNull(q["target"] ?: q["packet-mark"], q["parent"]?.takeIf { it != "none" }?.let { "تحت $it" })
                            .joinToString(" · ")
                    }
                    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when {
                    q["invalid"] == "true" -> MgtikStatusChip("غير صالح", StatusTone.ERROR)
                    q["disabled"] == "true" -> MgtikStatusChip("معطل", StatusTone.NEUTRAL)
                    q["dynamic"] == "true" -> MgtikStatusChip("ديناميكي", StatusTone.INFO)
                }
            }
            if (isQueue) QueueRate(q)
        }
    }
}

/** ورقة التفاصيل ونافذة الإضافة والتعديل لعناصر القائمة. */
@Composable
internal fun QueueListOverlays(
    path: String, rows: List<Map<String, String>>, state: QueueListState, vm: QueueCenterViewModel, ask: Ask
) {
    val isQueue = path == "/queue/simple" || path == "/queue/tree"
    val isProfile = path.endsWith("/profile")
    rows.firstOrNull { state.open != null && it[".id"] == state.open }?.let { q ->
        val id = q.getValue(".id")
        val off = q["disabled"] == "true"
        ModalBottomSheet(onDismissRequest = { state.open = null }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(Dimens.SpaceLG),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Text(q["name"].orEmpty(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                (fields(path) - "name" + listOf("rate", "dropped", "bytes")).forEach { k ->
                    q[k]?.takeIf { it.isNotBlank() }?.let { Text("$k: $it") }
                }
                if (q["dynamic"] != "true" && (isProfile || q["default"] != "true")) Row {
                    TextButton({ state.editing = q; state.open = null }, enabled = !vm.busy) { Text("تعديل") }
                    if (isQueue) TextButton(enabled = !vm.busy, onClick = {
                        state.open = null
                        ask("${if (off) "تفعيل" else "تعطيل"} ${q["name"]}؟") { vm.toggle(id, path, !off) }
                    }) { Text(if (off) "تفعيل" else "تعطيل") }
                    if (!isProfile) TextButton(enabled = !vm.busy, onClick = {
                        state.open = null
                        ask("حذف ${q["name"]}؟ التراجع يعيد إنشاءه وقد يتغير ترتيبه.") { vm.delete(path, q) }
                    }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
                } else Text("هذا العنصر للقراءة فقط (ديناميكي أو افتراضي).", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (state.adding || state.editing != null) {
        val old = state.editing
        val input = remember(old, path) { mutableStateMapOf<String, String>().apply { fields(path).forEach { put(it, old?.get(it).orEmpty()) } } }
        val changed = input.filter { (k, v) -> v != old?.get(k).orEmpty() }
        fun close() { state.adding = false; state.editing = null }
        MgtikAlertDialog(
            onDismissRequest = ::close,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    fields(path).filter { !isProfile || it == "parent-queue" }
                        .forEach { k -> MgtikTextField(input[k].orEmpty(), { input[k] = it }, label = k) }
                }
            },
            confirmButton = {
                TextButton(enabled = changed.isNotEmpty() && !input["name"].isNullOrBlank(), onClick = {
                    val values = changed.toMap()
                    ask("تطبيق على $path:\n" + values.entries.joinToString("\n") { "${it.key}: ${old?.get(it.key).orEmpty()} ← ${it.value}" }) {
                        vm.save(path, old, values)
                    }
                    close()
                }) { Text("معاينة") }
            },
            dismissButton = { TextButton(::close) { Text("إلغاء") } })
    }
}
