package ps.mgtik.hotspot.ui.screens

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.data.network.FirewallSource
import ps.mgtik.hotspot.domain.firewall.FirewallAnalyzer
import ps.mgtik.hotspot.domain.firewall.FirewallTemplates
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import javax.inject.Inject

@HiltViewModel
class FirewallViewModel @Inject constructor(
    private val source: FirewallSource, private val router: IRouterStateManager, @ApplicationContext context: Context
) : ViewModel() {
    private val prefs = context.getSharedPreferences("mgtik_firewall_log", Context.MODE_PRIVATE)
    var data by mutableStateOf<Map<String, List<Map<String, String>>>>(emptyMap()); private set
    var log by mutableStateOf(prefs.getString("log", "").orEmpty().lines().filter { it.isNotBlank() }); private set
    var connections by mutableStateOf<List<Map<String, String>>>(emptyList()); private set
    var message by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    private val config get() = router.status.value.config

    init { act(null) }

    private fun record(text: String) {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        log = (listOf("$time  ${config.host}  $text") + log).take(100)
        prefs.edit().putString("log", log.joinToString("\n")).apply()
    }

    fun act(label: String?, test: Boolean = false, action: (suspend () -> AppResult<*>)? = null) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val done = try {
                    action?.invoke()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    message = "فشل التنفيذ: ${failure.message ?: "خطأ غير معروف"}"
                    if (label != null) record("$label: فشل")
                    null
                }
                if (done is AppResult.Error) message = "فشل التنفيذ: ${done.error}"
                else if (done is AppResult.Success || action == null) message = ""
                if (label != null && done != null) record("$label: ${if (done is AppResult.Error) "فشل" else "نجح"}")
                if (test && done is AppResult.Success) {
                    val check = try {
                        source.testConnection(config) is AppResult.Success
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    message = if (check) "نجح اتصال API جديد من التطبيق. هذا لا يثبت بقاء جلسة إدارة خارجية؛ تحقق من وصولك ثم ثبّت القواعد."
                        else "تعذر فتح اتصال API جديد. لا تثبّت القواعد؛ يفترض أن يحذفها حارس الخمس دقائق."
                    record(message)
                }
                try {
                    when (val r = source.read(config)) {
                        is AppResult.Success -> data = r.data
                        is AppResult.Error -> message = listOf(message, "تعذرت القراءة: ${r.error}").filter { it.isNotBlank() }.joinToString("\\n")
                        else -> Unit
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    message = listOf(message, "تعذرت القراءة: ${failure.message ?: "خطأ غير معروف"}")
                        .filter { it.isNotBlank() }.joinToString("\\n")
                }
            } finally {
                busy = false
            }
        }
    }

    fun loadConnections() = act(null) {
        source.connections(config).also { if (it is AppResult.Success) connections = it.data }
    }
    fun apply(rules: List<Map<String, String>>, tag: String, table: String = "filter") =
        act("إضافة ${rules.size} قاعدة في $table", test = true) { source.apply(config, tag, rules, table) }
    private fun transactionTag() = "mgtik-fwtx" + UUID.randomUUID().toString().replace("-", "").take(12)
    fun toggle(table: String, id: String, disabled: Boolean): Unit {
        val tag = transactionTag()
        act("${if (disabled) "تعطيل" else "تفعيل"} $id في $table") {
            source.setDisabled(config, table, id, disabled, tag)
        }
    }
    fun edit(table: String, id: String, values: Map<String, String>?): Unit {
        val tag = transactionTag()
        act("${if (values == null) "حذف" else "تعديل $values"} $id في $table") {
            source.edit(config, table, id, values, tag)
        }
    }
    fun keep(tag: String) = act("تثبيت $tag") { source.confirm(config, tag) }
    fun rollback(tag: String) = act("تراجع $tag") { source.rollback(config, tag) }
}

@Composable
fun FirewallCenterScreen(onBack: () -> Unit, vm: FirewallViewModel = hiltViewModel()) {
    var tab by remember { mutableStateOf(0) }
    var step by remember { mutableStateOf(1) }
    var wan by remember { mutableStateOf("") }
    var mgmt by remember { mutableStateOf("") }
    var hotspot by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Map<String, String>?>(null) }
    var editing by remember { mutableStateOf<Map<String, String>?>(null) }
    var deleting by remember { mutableStateOf<Map<String, String>?>(null) }
    var selected by remember { mutableStateOf(setOf(FirewallTemplates.Template.BASE)) }
    val d = vm.data
    val posture = remember(d) {
        FirewallAnalyzer.alerts(d["/ip/firewall/filter"].orEmpty(), d["/ip/service"].orEmpty(),
            d["/ip/firewall/address-list"].orEmpty(), d["/ip/firewall/nat"].orEmpty(),
            d["/ip/firewall/mangle"].orEmpty())
    }
    val highFindings = posture.count { it.level in setOf("حرج", "مرتفع") }
    val mediumFindings = posture.count { it.level == "متوسط" }
    val tables = mapOf(1 to "filter", 2 to "nat", 3 to "mangle", 6 to "raw")
    val table = tables[tab] ?: "filter"
    val parts = listOf("Filter" to "/ip/firewall/filter", "NAT" to "/ip/firewall/nat",
        "Mangle" to "/ip/firewall/mangle", "قوائم العناوين" to "/ip/firewall/address-list", "خدمات الراوتر" to "/ip/service",
        "Raw" to "/ip/firewall/raw", "Layer7" to "/ip/firewall/layer7-protocol",
        "Service Ports" to "/ip/firewall/service-port", "Interface Lists" to "/interface/list", "أعضاء القوائم" to "/interface/list/member")
    val pending = d["/system/scheduler"].orEmpty().mapNotNull { it["name"] }.firstOrNull { it.startsWith("mgtik-fw") }

    // اكتشاف WAN من قائمة الواجهات ثم من قاعدة masquerade، ويبقى قابلاً للتغيير
    LaunchedEffect(d) {
        if (wan.isEmpty()) wan = d["/interface/list/member"].orEmpty().firstOrNull { it["list"] == "WAN" }?.get("interface")
            ?: d["/ip/firewall/nat"].orEmpty().firstOrNull { it["action"] == "masquerade" }?.get("out-interface").orEmpty()
    }
    // شبكة الإدارة المقترحة: عنوان أول واجهة في قائمة LAN، وتبقى قابلة للتعديل
    LaunchedEffect(d) {
        if (mgmt.isEmpty()) {
            val lan = d["/interface/list/member"].orEmpty().filter { it["list"] == "LAN" }.mapNotNull { it["interface"] }
            d["/ip/address"].orEmpty().firstOrNull { it["interface"] in lan && it["disabled"] != "true" }?.let { a ->
                val network = a["network"]
                val address = a["address"].orEmpty()
                if (network != null && '/' in address) mgmt = "$network/${address.substringAfter('/')}"
            }
        }
    }
    editing?.let { old ->
        val keys = listOf("chain", "action", "src-address", "dst-address", "protocol", "dst-port", "in-interface") + when (table) {
            "nat" -> listOf("out-interface", "to-addresses", "to-ports")
            "mangle" -> listOf("new-packet-mark", "new-connection-mark", "new-routing-mark", "passthrough")
            else -> emptyList()
        }
        val input = remember(old) { mutableStateMapOf<String, String>().apply { keys.forEach { put(it, old[it].orEmpty()) } } }
        MgtikAlertDialog(onDismissRequest = { editing = null },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(if (old[".id"] == null) "قاعدة جديدة: تُحذف بعد 5 دقائق ما لم تثبّتها."
                        else "يُحفظ وضع القاعدة السابق على الراوتر ويُستعاد تلقائياً بعد 5 دقائق ما لم تثبّت التعديل. ترك الحقل فارغاً لا يمسحه.")
                    if (table == "mangle") Text("تغيير Mangle قد يعطل PCC أو الطوابير أو الهوتسبوت.")
                    keys.forEach { k -> ps.mgtik.hotspot.ui.designsystem.MgtikTextField(input[k].orEmpty(), { input[k] = it.trim() }, label = k) }
                }
            },
            confirmButton = {
                TextButton(enabled = !input["chain"].isNullOrBlank() && !input["action"].isNullOrBlank() && !vm.busy, onClick = {
                    val values = input.filter { (k, v) -> v.isNotBlank() && v != old[k] }
                    val id = old[".id"]
                    if (id != null) vm.edit(table, id, values) else {
                        val tag = "mgtik-fw${System.currentTimeMillis() / 1000}"
                        vm.apply(listOf(values + ("comment" to "$tag:0")), tag, table)
                    }
                    editing = null
                }) { Text("تنفيذ") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("إلغاء") } })
    }
    deleting?.let { r ->
        ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(onDismissRequest = { deleting = null },
            text = { Text("حذف: ${FirewallAnalyzer.explain(r)}؟ سيحفظ الراوتر القاعدة ويعيدها تلقائياً بعد 5 دقائق ما لم تثبّت الحذف.") },
            confirmButton = { TextButton({ deleting = null; r[".id"]?.let { vm.edit(table, it, null) } }) { Text("حذف") } },
            dismissButton = { TextButton({ deleting = null }) { Text("إلغاء") } })
    }

    confirm?.let { r ->
        val off = r["disabled"] != "true"
        ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(onDismissRequest = { confirm = null },
            text = { Text("${if (off) "تعطيل" else "تفعيل"}: ${FirewallAnalyzer.explain(r)}؟ سيُستعاد وضعها السابق تلقائياً بعد 5 دقائق ما لم تثبّت العملية.") },
            confirmButton = { TextButton({ confirm = null; r[".id"]?.let { vm.toggle(table, it, off) } }) { Text("تنفيذ") } },
            dismissButton = { TextButton({ confirm = null }) { Text("إلغاء") } })
    }

    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row { TextButton(onBack) { Text("رجوع") }; TextButton({ vm.act(null) }, enabled = !vm.busy) { Text("تحديث") } }
            Text("مركز الحماية المتقدم", style = MaterialTheme.typography.headlineSmall)
            if (vm.busy) ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress(Modifier.fillMaxWidth())
            if (vm.message.isNotBlank()) Text(vm.message, color = MaterialTheme.colorScheme.error)
            val filter = d["/ip/firewall/filter"].orEmpty()
            Text("قواعد Filter المفعّلة: ${filter.count { it["disabled"] != "true" }}، المعطلة: ${filter.count { it["disabled"] == "true" }}")
            Text("الاتصالات الحالية: ${d["/ip/firewall/connection/tracking"]?.firstOrNull()?.get("total-entries") ?: "؟"}، " +
                "حزم أسقطتها القواعد: ${filter.filter { it["action"] == "drop" }.sumOf { it["packets"]?.toLongOrNull() ?: 0L }}")
            Text("عناوين في قوائم حظر MGTik: ${d["/ip/firewall/address-list"].orEmpty().count {
                it["list"] in setOf("mgtik-blocked", "mgtik-scanners", "mgtik-flood") }}")
            pending?.let { tag ->
                Text("توجد عملية Firewall معلّقة. سيُنفّذ الراوتر الاستعادة تلقائياً بعد 5 دقائق إن لم تثبّت العملية. اختبر وصول الإدارة قبل التثبيت.")
                Row {
                    Button({ vm.keep(tag) }, enabled = !vm.busy) { Text("تثبيت") }
                    TextButton({ vm.rollback(tag) }, enabled = !vm.busy) { Text("تراجع الآن") }
                }
            }
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                (listOf("المعالج") + parts.map { it.first } + listOf("سجل التغييرات", "الاتصالات")).forEachIndexed { i, title ->
                    Tab(tab == i, { tab = i }, text = { Text(title) })
                }
            }
        }
        if (tab == 0) item {
            Text("مراجعة وضع الحماية", style = MaterialTheme.typography.titleMedium)
            if (d.isEmpty()) {
                Text("بانتظار قراءة إعدادات الراوتر؛ لا يمكن تقييم الحماية قبل اكتمال القراءة.")
            } else {
                Text("نتائج فحص الإعدادات وليست شهادة أمان: ${posture.size} ملاحظة")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("مرتفع/حرج: $highFindings", color = MaterialTheme.colorScheme.error)
                    Text("متوسط: $mediumFindings", color = MaterialTheme.colorScheme.tertiary)
                }
                posture.forEach { finding ->
                    val color = when (finding.level) {
                        "حرج", "مرتفع" -> MaterialTheme.colorScheme.error
                        "متوسط" -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    ps.mgtik.hotspot.ui.designsystem.MgtikCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(finding.level, color = color, style = MaterialTheme.typography.labelLarge)
                            Text(finding.text)
                        }
                    }
                }
                Text("ملاحظات PCC وFastTrack معلوماتية فقط؛ لا يغيّرها المعالج تلقائياً.")
            }
        }
        if (tab in tables) item { Button({ editing = emptyMap() }, enabled = !vm.busy && pending == null) { Text("إضافة قاعدة") } }
        if (tab == parts.size + 1) {
            item { Text("يسجل التغييرات المنفذة من هذا المركز فقط.") }
            items(vm.log) { Text(it) }
        } else if (tab == parts.size + 2) {
            item {
                Button({ vm.loadConnections() }, enabled = !vm.busy) { Text("قراءة الاتصالات") }
                Text("القراءة قد تثقل الراوتر عند كثرة الاتصالات. العدد: ${vm.connections.size}")
                vm.connections.groupingBy { it["src-address"].orEmpty().substringBefore(':') }.eachCount().entries
                    .sortedByDescending { it.value }.take(5).forEach { Text("أكثر المصادر: ${it.key} (${it.value})") }
            }
            items(vm.connections.take(100)) { c ->
                Text("${c["protocol"]} ${c["src-address"]} ← ${c["dst-address"]} ${c["tcp-state"].orEmpty()} ${c["timeout"].orEmpty()}")
            }
        } else if (tab > 0) items(d[parts[tab - 1].second].orEmpty()) { r ->
            ps.mgtik.hotspot.ui.designsystem.MgtikCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    if (r["chain"] != null) Text(FirewallAnalyzer.explain(r), style = MaterialTheme.typography.titleSmall)
                    if (r["comment"].orEmpty().startsWith("mgtik-fw")) Text("أنشأها MGTik", color = MaterialTheme.colorScheme.primary)
                    Text(r.filterKeys { it != ".id" }.entries.joinToString("\n") { "${it.key}: ${it.value}" })
                    val id = r[".id"]
                    if (tab in tables && id != null && r["dynamic"] != "true") TextButton({ confirm = r }, enabled = !vm.busy && pending == null) {
                        Text(if (r["disabled"] == "true") "تفعيل" else "تعطيل")
                    }
                    if (tab in tables && id != null && r["dynamic"] != "true") Row {
                        TextButton({ editing = r }, enabled = !vm.busy && pending == null) { Text("تعديل") }
                        TextButton({ deleting = r }, enabled = !vm.busy && pending == null) { Text("حذف") }
                    }
                }
            }
        } else item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("الخطوة $step من 3", style = MaterialTheme.typography.titleMedium)
                if (step == 1) {
                    Text("منفذ WAN (الإنترنت):")
                    d["/interface"].orEmpty().mapNotNull { it["name"] }.forEach { name ->
                        ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip(selected = wan == name, onClick = { wan = name }, label = name)
                    }
                    ps.mgtik.hotspot.ui.designsystem.MgtikTextField(mgmt, { mgmt = it.trim() }, label = "شبكة الإدارة (192.168.88.0/24)")
                    Text("منفذ الهوتسبوت (لقالب حمايته فقط):")
                    d["/interface"].orEmpty().mapNotNull { it["name"] }.forEach { name ->
                        ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip(selected = hotspot == name, onClick = { hotspot = name }, label = name)
                    }
                } else if (step == 2) {
                    FirewallTemplates.Template.entries.forEach { t ->
                        Row {
                            Checkbox(t in selected, { selected = if (it) selected + t else selected - t })
                            Text("${t.title}\n${t.note}")
                        }
                    }
                }
                val tag = remember(step) { "mgtik-fw${System.currentTimeMillis() / 1000}" }
                val plan = runCatching { FirewallTemplates.build(selected, wan, mgmt, tag, hotspot) }
                if (step == 3) {
                    Text("تضاف القواعد بعد قواعدك الحالية، فقد تسبقها قاعدة قبول أو إسقاط موجودة. " +
                        "إن كنت تدير الراوتر من الإنترنت مباشرة فقد ينقطع وصولك.")
                    FirewallAnalyzer.warnings(plan.getOrNull().orEmpty(), d["/ip/firewall/filter"].orEmpty(),
                        d["/ip/firewall/mangle"].orEmpty()).forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                    Text("ستُحفظ نسخة احتياطية على الراوتر قبل الإضافة.")
                    FirewallAnalyzer.missing(plan.getOrNull().orEmpty(), d["/ip/firewall/filter"].orEmpty()).forEach { r ->
                        Text(FirewallAnalyzer.explain(r)); Text(r.filterKeys { it != "comment" }.entries.joinToString(" ") { "${it.key}=${it.value}" }) }
                }
                plan.exceptionOrNull()?.let { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) }
                Row {
                    if (step > 1) TextButton({ step-- }) { Text("السابق") }
                    Button(enabled = !vm.busy && selected.isNotEmpty() && (step == 1 || plan.isSuccess) && (step < 3 || pending == null),
                        onClick = { if (step < 3) step++ else { vm.apply(plan.getOrThrow(), tag); step = 1 } }) {
                        Text(if (step < 3) "التالي" else "تطبيق")
                    }
                }
            }
        }
    }
}
