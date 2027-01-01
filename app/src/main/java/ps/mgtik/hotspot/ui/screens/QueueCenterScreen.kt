package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import ps.mgtik.hotspot.R
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.network.QueueSource
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

@HiltViewModel
class QueueCenterViewModel @Inject constructor(private val source: QueueSource, private val router: IRouterStateManager) : ViewModel() {
    var data by mutableStateOf<QueueSource.Snapshot?>(null); private set
    var message by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set

    init { refresh(null) }

    fun refresh(action: (suspend () -> AppResult<*>)?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val done = action?.invoke()
            message = if (done is AppResult.Error) "فشل التنفيذ: ${done.error.message}" else ""
            when (val r = source.read(router.status.value.config)) {
                is AppResult.Success -> data = r.data
                is AppResult.Error -> { data = null; message += "\nتعذرت القراءة: ${r.error.message}" }
                else -> Unit
            }
            busy = false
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

    fun toggle(id: String, path: String, disabled: Boolean) = refresh { source.save(config, path, id, mapOf("disabled" to if (disabled) "yes" else "no")) }
    fun apply(g: QueueSource.Group) = refresh { source.applyGroup(router.status.value.config, g) }
}

@Composable
fun QueueCenterScreen(onBack: () -> Unit, vm: QueueCenterViewModel = hiltViewModel()) {
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var search by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) }
    val picked = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(tab) { picked.clear() }
    var live by remember { mutableStateOf(false) }
    val single = remember { mutableStateListOf("", "", "", "") }
    LaunchedEffect(live) { while (live) { delay(30_000); vm.refresh(null) } }
    var editing by remember { mutableStateOf<Map<String, String>?>(null) }
    var adding by remember { mutableStateOf(false) }
    val path = listOf("/queue/simple", "/queue/tree", "/queue/type", "", "/ip/hotspot/user/profile", "/ppp/profile").getOrElse(tab - 1) { "" }
    val labels = listOf("اسم المجموعة", "الشبكة (مثل 10.5.50.0/24)", "إجمالي الرفع (20M)", "إجمالي التنزيل (100M)", "رفع المشترك (2M)", "تنزيل المشترك (10M)")
    val form = remember { mutableStateListOf("", "", "", "", "", "") }

    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row { TextButton(onBack) { Text("رجوع") }; TextButton({ vm.refresh(null) }, enabled = !vm.busy) { Text("تحديث") } }
            Text(stringResource(R.string.drawer_item_speed_queues), style = MaterialTheme.typography.headlineSmall)
            if (vm.busy) ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress(Modifier.fillMaxWidth())
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                listOf("نظرة عامة", "Simple", "Tree", "Types", "القوالب", "الهوتسبوت", "البرودباند", "المعالج", "الباقات", "الجودة", "المتصلون", "القالب الموحد").forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
                }
            }
            vm.undo?.let { TextButton({ confirm = "التراجع عن آخر تغيير؟" to { vm.undoLast() } }, enabled = !vm.busy) { Text("تراجع") } }
            if (vm.message.isNotBlank()) Text(vm.message, color = MaterialTheme.colorScheme.error)
        }
        vm.data?.let { d ->
            if (tab == 0) item {
                val r = d.report
                Row { Switch(live, { live = it }); Text("  تحديث تلقائي كل 30 ثانية") }
                Text("المعالج ${d.resource["cpu-load"] ?: "؟"}%، الذاكرة الحرة ${d.resource["free-memory"]?.toLongOrNull()?.div(1048576) ?: "؟"} MB")
                Text("ثابتة ${r.static}، ديناميكية ${r.dynamic}، معطلة ${r.disabled}، شجرية ${r.tree}")
                r.findings.forEach { Text("${it.code.text()} ${it.subject} ${it.other}", color = MaterialTheme.colorScheme.error) }
            }
            if (tab == 4) item {
                Text("سرعة مستقلة لمشترك", style = MaterialTheme.typography.titleMedium)
                listOf("اسم الطابور", "عنوان IP", "الرفع (2M)", "التنزيل (10M)").forEachIndexed { i, label ->
                    OutlinedTextField(single[i], { single[i] = it.trim() }, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                Button(enabled = !vm.busy && single.none { it.isBlank() }, onClick = {
                    val values = mapOf("name" to single[0], "target" to single[1], "max-limit" to "${single[2]}/${single[3]}")
                    confirm = "إضافة طابور ${single[0]} للهدف ${single[1]} بحد ${single[2]}/${single[3]}. تأكد أن المشترك لا يملك Rate Limit من الراديوس أو طابوراً ديناميكياً." to
                        { vm.save("/queue/simple", null, values) }
                }) { Text("معاينة") }
                Text("مجموعة PCQ بسقف إجمالي", style = MaterialTheme.typography.titleMedium)
                labels.forEachIndexed { i, label ->
                    OutlinedTextField(form[i], { form[i] = it.trim() }, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                val rate = Regex("[1-9][0-9]*[kM]")
                val ok = form[0].isNotBlank() && Regex("([0-9]{1,3}[.]){3}[0-9]{1,3}/([1-9]|[12][0-9]|3[0-2])").matches(form[1]) && form.drop(2).all { rate.matches(it) }
                Button(enabled = ok && !vm.busy, onClick = {
                    val g = QueueSource.Group(form[0], form[1], form[2], form[3], form[4], form[5])
                    confirm = ("سيضاف نوعا PCQ وطابور ${g.name} للهدف ${g.target}، بإجمالي ${g.totalUp}/${g.totalDown} " +
                        "ولكل عنوان ${g.userUp}/${g.userDown}. طوابير الهوتسبوت وPPPoE الديناميكية قد تسبقه فلا يشملها السقف.") to { vm.apply(g) }
                }) { Text("معاينة") }
            }
            if (tab == 7) item {
                QueuePlanSection(vm.busy) { items -> vm.plan(items) }
            }
            if (tab == 9) item { QualityMonitorSection() }
            if (tab == 8) item {
                Text("باقات يوزر مانجر (للقراءة فقط)", style = MaterialTheme.typography.titleMedium)
                if (d.limitations.isEmpty()) Text("لا توجد قيود، أو المسار غير مدعوم على هذا الراوتر.")
                d.limitations.forEach { l ->
                    val used = d.packages.filter { it["limitation"] == l["name"] }.mapNotNull { it["profile"] }.distinct().joinToString()
                    Text("${l["name"]}: تنزيل ${l["rate-limit-tx"] ?: "-"}، رفع ${l["rate-limit-rx"] ?: "-"}\nالباقات: ${used.ifBlank { "-" }}")
                    val group = l["group-name"].orEmpty()
                    if (group.isBlank()) Text("المجموعة غير محددة، فلا يمكن تحديد بروفايل السرعة من هنا.")
                    else listOf("الهوتسبوت" to d.hotspot, "البرودباند" to d.ppp).forEach { (service, profiles) ->
                        val p = profiles.firstOrNull { it["name"] == group }
                        Text(if (p == null) "$service: لا يوجد بروفايل باسم $group"
                            else "$service: بروفايل $group، سياسة السرعة: ${p["parent-queue"]?.takeIf { it != "none" } ?: "غير مربوط"}")
                    }
                }
            }
            if (tab == 11) item {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    UnifiedSpeedSection(d, vm.busy) { path, g, ids -> vm.unified(path, g, ids) }
                    SharedCapSection(d.queues, vm.busy) { name, limit, ids -> vm.share(name, limit, ids) }
                }
            }
            if (tab == 10) {
                item {
                    Text("هوتسبوت ${d.subscribers.count { !it.pppoe }}، برودباند ${d.subscribers.count { it.pppoe }}، " +
                        "حد مكرر ${d.subscribers.count { it.policy.name == "DOUBLE" }}")
                    ps.mgtik.hotspot.ui.designsystem.MgtikSearchField(query = search, onQueryChange = { search = it }, placeholder = "بحث")
                }
                items(d.subscribers.filter { it.user.contains(search, true) || it.address.contains(search) }) { s ->
                    Text("${s.user} (${s.address})\n${if (s.pppoe) "برودباند" else "الهوتسبوت"}، " +
                        "${if (s.radius) "يوزر مانجر / RADIUS" else "حساب محلي"}: ${s.policy.title}")
                }
            }
            if (tab == 0) item {
                TextButton({ vm.capture() }) { Text("التقاط قياس «قبل»") }
                vm.before?.let { b ->
                    Text("المعالج: ${b.resource["cpu-load"]}% ← ${d.resource["cpu-load"]}%")
                    d.queues.forEach { q ->
                        val old = b.queues.firstOrNull { it[".id"] == q[".id"] }
                        Text("${q["name"]}: السرعة ${old?.get("rate") ?: "جديد"} ← ${q["rate"]}، الإسقاط ${old?.get("dropped") ?: "-"} ← ${q["dropped"]}")
                    }
                }
            }
            if (tab == 1 || tab == 2) item {
                val rows = (if (tab == 1) d.queues else d.tree).filter { picked[it[".id"]] == true && it["dynamic"] != "true" }
                Row {
                    listOf(false to "تفعيل", true to "تعطيل").forEach { (off, title) ->
                        TextButton(enabled = !vm.busy && rows.isNotEmpty(), onClick = {
                            confirm = "$title ${rows.size} طوابير: ${rows.joinToString { it["name"].orEmpty() }}؟" to { vm.bulk(path, rows, off); picked.clear() }
                        }) { Text("$title المحدد (${rows.size})") }
                    }
                }
            }
            if (tab in listOf(1, 2, 3, 5, 6)) {
                item {
                    if (tab <= 3) Button({ adding = true }, enabled = !vm.busy) { Text("إضافة") }
                    else Text("اربط البروفايل بطابور المجموعة عبر parent-queue ليبقى Rate Limit الفردي كما هو. " +
                        "قيمة الراديوس من يوزر مانجر قد تتقدم على البروفايل، فتحقق بعد إعادة اتصال المشترك.")
                    OutlinedTextField(search, { search = it }, label = { Text("بحث") }, modifier = Modifier.fillMaxWidth())
                }
                val rows = when (tab) { 1 -> d.queues; 2 -> d.tree; 3 -> d.types; 5 -> d.hotspot; else -> d.ppp }
                items(rows.filter { search.isBlank() || it.values.any { v -> v.contains(search, true) } }) { q ->
                    val off = q["disabled"] == "true"
                    val id = q[".id"]
                    ps.mgtik.hotspot.ui.designsystem.MgtikCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(q["name"].orEmpty(), style = MaterialTheme.typography.titleSmall)
                            if (tab <= 2 && q["dynamic"] != "true" && id != null) Checkbox(picked[id] == true, { picked[id] = it })
                            (fields(path) - "name" + listOf("rate", "dropped")).forEach { k ->
                                q[k]?.takeIf { it.isNotBlank() }?.let { Text("$k: $it") }
                            }
                            if (q["dynamic"] != "true" && (tab > 3 || q["default"] != "true") && id != null) Row {
                                TextButton({ editing = q }, enabled = !vm.busy) { Text("تعديل") }
                                if (tab < 3) TextButton(enabled = !vm.busy, onClick = {
                                    confirm = "${if (off) "تفعيل" else "تعطيل"} ${q["name"]}؟" to { vm.toggle(id, path, !off) }
                                }) { Text(if (off) "تفعيل" else "تعطيل") }
                                if (tab <= 3) TextButton(enabled = !vm.busy, onClick = {
                                    confirm = "حذف ${q["name"]}؟ التراجع يعيد إنشاءه وقد يتغير ترتيبه." to { vm.delete(path, q) }
                                }) { Text("حذف") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding || editing != null) {
        val old = editing
        val input = remember(old, path) { mutableStateMapOf<String, String>().apply { fields(path).forEach { put(it, old?.get(it).orEmpty()) } } }
        val changed = input.filter { (k, v) -> v != old?.get(k).orEmpty() }
        ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
            onDismissRequest = { adding = false; editing = null },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    fields(path).filter { tab <= 3 || it == "parent-queue" }.forEach { k -> ps.mgtik.hotspot.ui.designsystem.MgtikTextField(input[k].orEmpty(), { input[k] = it }, label = k) }
                }
            },
            confirmButton = {
                TextButton(enabled = changed.isNotEmpty() && !input["name"].isNullOrBlank(), onClick = {
                    confirm = "تطبيق على $path:\n" + changed.entries.joinToString("\n") { "${it.key}: ${old?.get(it.key).orEmpty()} ← ${it.value}" } to
                        { vm.save(path, old, changed) }
                    adding = false; editing = null
                }) { Text("معاينة") }
            },
            dismissButton = { TextButton({ adding = false; editing = null }) { Text("إلغاء") } })
    }
    confirm?.let { (text, act) ->
        ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(onDismissRequest = { confirm = null }, text = { Text(text) },
            confirmButton = { TextButton({ confirm = null; act() }) { Text("تنفيذ") } },
            dismissButton = { TextButton({ confirm = null }) { Text("إلغاء") } })
    }
}

private fun ps.mgtik.hotspot.domain.queue.QueueDiagnostics.Code.text() = when (name) {
    "INVALID" -> "طابور غير صالح:"
    "DUPLICATE_TARGET" -> "هدف مكرر:"
    "SHADOWED" -> "طابور محجوب بطابور أعم:"
    "FASTTRACK" -> "FastTrack مفعّل وقد يتجاوز الطوابير"
    "PCQ_NO_CLASSIFIER" -> "PCQ بلا classifier:"
    "MISSING_MARK" -> "علامة غير موجودة في Mangle:"
    else -> "Simple وTree معاً، راجع التعارض"
}

private fun fields(path: String) = when (path) {
    "/queue/simple" -> listOf("name", "target", "max-limit", "limit-at", "parent", "queue", "priority", "packet-marks")
    "/queue/tree" -> listOf("name", "parent", "packet-mark", "max-limit", "limit-at", "queue", "priority")
    "/ip/hotspot/user/profile", "/ppp/profile" -> listOf("name", "rate-limit", "parent-queue")
    else -> listOf("name", "kind", "pcq-rate", "pcq-classifier", "pcq-limit", "pcq-total-limit")
}