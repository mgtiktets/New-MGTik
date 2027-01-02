@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.network.QueueSource
import ps.mgtik.hotspot.domain.queue.QueueMetrics
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import ps.mgtik.hotspot.ui.designsystem.MgtikMetricCard
import ps.mgtik.hotspot.ui.designsystem.MgtikPanel
import ps.mgtik.hotspot.ui.designsystem.MgtikSectionHeader
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterGroup
import ps.mgtik.hotspot.ui.screens.modules.CenterHomeScreen
import ps.mgtik.hotspot.ui.screens.modules.CenterTone
import ps.mgtik.hotspot.ui.theme.Dimens
import javax.inject.Inject

@HiltViewModel
class QueueCenterViewModel @Inject constructor(private val source: QueueSource, private val router: IRouterStateManager) : ViewModel() {
    var data by mutableStateOf<QueueSource.Snapshot?>(null); private set
    var message by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var readAt by mutableStateOf<Long?>(null); private set

    init { refresh(null) }

    fun refresh(action: (suspend () -> AppResult<*>)?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                var operationError = ""
                if (action != null) {
                    val done = try {
                        action.invoke()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        operationError = "فشل التنفيذ: ${error.message ?: "خطأ غير معروف"}"
                        null
                    }
                    if (done is AppResult.Error) operationError = "فشل التنفيذ: ${done.error.message}"
                }

                try {
                    when (val result = source.read(router.status.value.config)) {
                        is AppResult.Success -> {
                            data = result.data
                            readAt = System.currentTimeMillis()
                        }
                        is AppResult.Error -> {
                            // Keep the last successful snapshot visible, but explicitly mark it as stale.
                            operationError = listOf(operationError, "تعذرت القراءة من الراوتر: ${result.error.message}")
                                .filter { it.isNotBlank() }.joinToString("\n")
                        }
                        else -> Unit
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    operationError = listOf(operationError, "تعذرت القراءة من الراوتر: ${error.message ?: "خطأ غير معروف"}")
                        .filter { it.isNotBlank() }.joinToString("\n")
                }
                message = operationError
            } finally {
                busy = false
            }
        }
    }

    var undo by mutableStateOf<(suspend () -> AppResult<*>)?>(null); private set
    private val config get() = router.status.value.config

    fun save(path: String, old: Map<String, String>?, values: Map<String, String>) = refresh {
        val id = old?.get(".id")
        val done = source.save(config, path, id, values)
        if (done is AppResult.Success) {
            val row = done.data
            val newId = row.getValue(".id")
            undo = if (old == null) { suspend { source.remove(config, path, newId) } }
            else { suspend { source.revert(config, path, row, values.keys.associateWith { k -> old[k].orEmpty().ifEmpty { if (k == "parent-queue") "none" else "" } }) } }
        }
        done
    }

    fun delete(path: String, old: Map<String, String>) = refresh {
        val done = source.remove(config, path, old.getValue(".id"))
        if (done is AppResult.Success) {
            val keep = old.filter { (k, v) -> k in fields(path) && v.isNotBlank() }
            undo = { source.save(config, path, null, keep) }
        }
        done
    }

    var before by mutableStateOf<QueueSource.Snapshot?>(null); private set
    fun capture() { before = data }

    fun plan(items: List<ps.mgtik.hotspot.domain.queue.QueueTemplates.Item>) = refresh {
        before = data
        val done = source.applyPlan(config, items)
        if (done is AppResult.Success) { val made = done.data; undo = { source.removeAll(config, made) } }
        done
    }

    fun bulk(path: String, rows: List<Map<String, String>>, disabled: Boolean) = refresh {
        val ids = rows.filter { (it["disabled"] == "true") != disabled }.mapNotNull { it[".id"] }
        if (ids.isEmpty()) return@refresh AppResult.Success(Unit)
        val done = source.setMany(config, path, ids, disabled)
        if (done is AppResult.Success) undo = { source.setMany(config, path, ids, !disabled) }
        done
    }

    fun unified(path: String, g: QueueSource.Group, ids: List<String>) = refresh {
        before = data
        val done = source.applyUnified(config, path, g, ids)
        if (done is AppResult.Success) undo = { source.removeUnified(config, path, g.name, ids) }
        done
    }

    fun share(name: String, limit: String, ids: List<String>) = refresh {
        before = data
        val done = source.share(config, name, limit, ids)
        if (done is AppResult.Success) undo = { source.unshare(config, name, ids) }
        done
    }

    fun undoLast() { val action = undo ?: return; undo = null; refresh(action) }

    fun toggle(id: String, path: String, disabled: Boolean) = refresh {
        val done = source.save(config, path, id, mapOf("disabled" to if (disabled) "yes" else "no"))
        if (done is AppResult.Success) {
            undo = { source.save(config, path, id, mapOf("disabled" to if (disabled) "no" else "yes")) }
        }
        done
    }
    fun apply(g: QueueSource.Group) = refresh { source.applyGroup(router.status.value.config, g) }
}

/** طلب تأكيد: نص المعاينة ثم الإجراء. */
internal typealias Ask = (String, () -> Unit) -> Unit

/** لوحة تشغيل تفتح منها شاشات متخصصة، بدلاً من التبويبات. */
@Composable
fun QueueCenterScreen(onBack: () -> Unit, vm: QueueCenterViewModel = hiltViewModel()) {
    var page by rememberSaveable { mutableStateOf("") }
    var live by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val ask: Ask = { text, act -> confirm = text to act }
    LaunchedEffect(live) { while (live) { delay(30_000); vm.refresh(null) } }
    BackHandler(page.isNotEmpty()) { page = "" }

    val status: @Composable () -> Unit = { QueueStatusBar(vm, ask) }
    if (page.isEmpty()) QueueHub(vm, live, { live = it }, status, onOpen = { page = it }, onBack = onBack)
    else QueuePage(page, vm, status, ask) { page = "" }

    confirm?.let { (text, act) ->
        MgtikAlertDialog(onDismissRequest = { confirm = null }, text = { Text(text) },
            confirmButton = { TextButton({ confirm = null; act() }) { Text("تنفيذ") } },
            dismissButton = { TextButton({ confirm = null }) { Text("إلغاء") } })
    }
}

/** حالة القراءة والأخطاء والتراجع، ظاهرة في كل شاشة. */
@Composable
private fun QueueStatusBar(vm: QueueCenterViewModel, ask: Ask) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        if (vm.busy) MgtikLinearProgress(Modifier.fillMaxWidth())
        if (vm.message.isNotBlank()) Text(vm.message.trim(), color = MaterialTheme.colorScheme.error)
        if (vm.undo != null) MgtikPanel(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("آخر تغيير قابل للتراجع", Modifier.weight(1f))
                TextButton({ ask("التراجع عن آخر تغيير؟") { vm.undoLast() } }, enabled = !vm.busy) { Text("تراجع") }
            }
        }
    }
}

@Composable
private fun QueueHub(
    vm: QueueCenterViewModel, live: Boolean, setLive: (Boolean) -> Unit,
    status: @Composable () -> Unit, onOpen: (String) -> Unit, onBack: () -> Unit
) {
    val d = vm.data
    fun card(title: Int, text: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, route: String,
             metric: Int? = null, tone: CenterTone = CenterTone.NORMAL) =
        CenterCard(title, text, icon, route, metric?.toString(), tone = tone)
    val banner: (@Composable () -> Unit)? = if (d != null) { { Overview(d, onOpen) } } else null
    CenterHomeScreen(
        title = R.string.drawer_item_speed_queues,
        onBack = onBack,
        onOpen = onOpen,
        header = { Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) { status(); LivePanel(vm, live, setLive) } },
        banner = banner,
        main = listOf(
            card(R.string.qc_simple, R.string.qc_simple_desc, Icons.Default.Speed, "simple", d?.queues?.size),
            card(R.string.qc_tree, R.string.qc_tree_desc, Icons.Default.AccountTree, "tree", d?.tree?.size),
            card(R.string.qc_policies, R.string.qc_policies_desc, Icons.Default.Tune, "policies"),
            card(R.string.qc_subscribers, R.string.qc_subscribers_desc, Icons.Default.People, "subscribers", d?.subscribers?.size)
        ),
        more = listOf(
            CenterGroup(R.string.qc_group_setup, listOf(
                card(R.string.qc_wizard, R.string.qc_wizard_desc, Icons.Default.AutoFixHigh, "wizard"),
                card(R.string.qc_types, R.string.qc_types_desc, Icons.Default.Category, "types", d?.types?.size),
                card(R.string.qc_hotspot, R.string.qc_hotspot_desc, Icons.Default.Wifi, "hotspot", d?.hotspot?.size),
                card(R.string.qc_ppp, R.string.qc_ppp_desc, Icons.Default.Router, "ppp", d?.ppp?.size)
            )),
            CenterGroup(R.string.qc_group_watch, listOf(
                card(R.string.qc_quality, R.string.qc_quality_desc, Icons.Default.MonitorHeart, "quality"),
                card(R.string.qc_compare, R.string.qc_compare_desc, Icons.Default.Compare, "compare"),
                card(R.string.qc_packages, R.string.qc_packages_desc, Icons.Default.Inventory2, "packages", d?.limitations?.size)
            ))
        )
    )
}

@Composable
private fun LivePanel(vm: QueueCenterViewModel, live: Boolean, setLive: (Boolean) -> Unit) {
    val d = vm.data
    val total = d?.let { QueueMetrics.total(it.queues) }
    MgtikPanel {
        MgtikSectionHeader(
            title = "حركة الطوابير الآن",
            subtitle = vm.readAt?.let { "آخر قراءة ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it))}" } ?: "لم تتم القراءة بعد",
            trailing = { IconButton({ vm.refresh(null) }, enabled = !vm.busy) { Icon(Icons.Default.Refresh, "تحديث") } }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            MgtikMetricCard("تنزيل", total?.let { QueueMetrics.format(it.down) }, Modifier.weight(1f))
            MgtikMetricCard("رفع", total?.let { QueueMetrics.format(it.up) }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            MgtikMetricCard("المعالج", d?.resource?.get("cpu-load")?.let { "$it%" }, Modifier.weight(1f))
            MgtikMetricCard("الذاكرة الحرة", d?.resource?.get("free-memory")?.toLongOrNull()?.let { "${it / 1048576} MB" }, Modifier.weight(1f))
        }
        Text("المجموع من طوابير Simple العليا، وليس قياساً لمنفذ WAN.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Switch(live, setLive)
            Text("تحديث تلقائي كل 30 ثانية")
        }
    }
}

/** ما يحتاج الانتباه ثم الأكثر استهلاكاً. */
@Composable
private fun Overview(d: QueueSource.Snapshot, onOpen: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        MgtikPanel {
            val findings = d.report.findings
            MgtikSectionHeader(
                title = "يحتاج انتباهك",
                subtitle = "ثابتة ${d.report.static}، ديناميكية ${d.report.dynamic}، معطلة ${d.report.disabled}",
                trailing = {
                    MgtikStatusChip(if (findings.isEmpty()) "سليم" else "${findings.size} ملاحظة",
                        if (findings.isEmpty()) StatusTone.SUCCESS else StatusTone.WARNING)
                }
            )
            if (findings.isEmpty()) Text("لم يرصد الفحص أي تعارض في الطوابير.", style = MaterialTheme.typography.bodySmall)
            findings.forEach { f ->
                Text("• ${f.code.text()} ${f.subject} ${f.other}".trim(), color = MaterialTheme.colorScheme.error)
            }
        }
        val top = QueueMetrics.top(d.queues, 5)
        if (top.isNotEmpty()) MgtikPanel {
            MgtikSectionHeader(title = "الأعلى استهلاكاً", trailing = { TextButton({ onOpen("simple") }) { Text("الكل") } })
            top.forEach { q -> MgtikCard(Modifier.fillMaxWidth(), onClick = { onOpen("simple") }) {
                Text(q["name"].orEmpty(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                QueueRate(q)
            } }
        }
    }
}

internal fun ps.mgtik.hotspot.domain.queue.QueueDiagnostics.Code.text() = when (name) {
    "INVALID" -> "طابور غير صالح:"
    "DUPLICATE_TARGET" -> "هدف مكرر:"
    "SHADOWED" -> "طابور محجوب بطابور أعم:"
    "FASTTRACK" -> "FastTrack مفعّل وقد يتجاوز الطوابير"
    "PCQ_NO_CLASSIFIER" -> "PCQ بلا classifier:"
    "MISSING_MARK" -> "علامة غير موجودة في Mangle:"
    "MARK_DIRECTION_CONFLICT" -> "علامة الحزم نفسها مستخدمة عبر سلاسل Mangle مختلفة، راجع اتجاه المطابقة:"
    "TREE_NO_TRAFFIC" -> "لا توجد حزم أو بايتات مسجلة لهذا الطابور في العداد الحالي:"
    else -> "Simple وTree معاً، راجع التعارض"
}

internal fun fields(path: String) = when (path) {
    "/queue/simple" -> listOf("name", "target", "max-limit", "limit-at", "parent", "queue", "priority", "packet-marks")
    "/queue/tree" -> listOf("name", "parent", "packet-mark", "max-limit", "limit-at", "queue", "priority")
    "/ip/hotspot/user/profile", "/ppp/profile" -> listOf("name", "rate-limit", "parent-queue")
    else -> listOf("name", "kind", "pcq-rate", "pcq-classifier", "pcq-limit", "pcq-total-limit")
}