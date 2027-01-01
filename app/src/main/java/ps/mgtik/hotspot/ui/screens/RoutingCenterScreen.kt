package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.network.RoutingSnapshot
import ps.mgtik.hotspot.data.network.RoutingSource
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.routing.RoutingTemplates
import ps.mgtik.hotspot.ui.components.center.SectionCard
import ps.mgtik.hotspot.ui.components.center.Tone
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class RoutingViewModel @Inject constructor(
    private val source: RoutingSource,
    private val router: IRouterStateManager
) : ViewModel() {
    var snapshot by mutableStateOf<RoutingSnapshot?>(null)
        private set
    var message by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set

    private val config get() = router.status.value.config

    init { act(null) }

    fun act(action: (suspend () -> AppResult<*>)?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val actionResult = action?.invoke()
                message = when (actionResult) {
                    is AppResult.Error -> "فشل التنفيذ: ${actionResult.error}"
                    is AppResult.Success<*> -> "اكتملت العملية، جارٍ تحديث حالة الراوتر."
                    else -> ""
                }
                when (val result = source.read(config)) {
                    is AppResult.Success -> snapshot = result.data
                    is AppResult.Error -> message = listOf(message, "تعذرت قراءة بيانات التوجيه: ${result.error}")
                        .filter { it.isNotBlank() }.joinToString("\\n")
                    AppResult.Loading -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "حدث خطأ غير متوقع أثناء عملية التوجيه"
            } finally {
                busy = false
            }
        }
    }

    fun apply(items: List<RoutingTemplates.Item>, tag: String) = act { source.apply(config, tag, items) }
    fun keep(tag: String) = act { source.confirm(config, tag) }
    fun rollback(tag: String) = act { source.rollback(config, tag) }
}

@Composable
fun RoutingCenterScreen(onBack: () -> Unit, vm: RoutingViewModel = hiltViewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    var step by remember { mutableIntStateOf(1) }
    var template by remember { mutableStateOf(RoutingTemplates.Template.STATIC) }
    var sectionSearch by remember { mutableStateOf("") }
    LaunchedEffect(tab) { sectionSearch = "" }
    var first by remember(template) { mutableStateOf("") }
    var second by remember(template) { mutableStateOf("") }
    val tag = remember(template) { "mgtik-rt${UUID.randomUUID().toString().replace("-", "").take(24)}" }

    val snapshot = vm.snapshot
    val rows = snapshot?.rows.orEmpty()
    val errors = snapshot?.errors.orEmpty()
    val parts = listOf(
        "عناوين IP" to "/ip/address",
        "جداول ARP" to "/ip/arp",
        "تجمعات العناوين" to "/ip/pool",
        "واجهات VLAN" to "/interface/vlan",
        "الجسور" to "/interface/bridge",
        "المسارات" to "/ip/route",
        "قواعد التوجيه" to "/ip/route/rule",
        "الواجهات" to "/interface",
        "VRF" to "/ip/route/vrf",
        "جيران OSPF" to "/routing/ospf/neighbor",
        "BGP" to "/routing/bgp/peer"
    )
    val schedulerKnown = snapshot != null && SCHEDULER_PATH !in errors
    val pending = if (schedulerKnown) {
        rows[SCHEDULER_PATH].orEmpty().firstOrNull { it["name"].orEmpty().startsWith("mgtik-rt") }?.get("name")
    } else null
    val routes = rows["/ip/route"].orEmpty()
    val defaults = routes.filter { it["dst-address"] == "0.0.0.0/0" }
    val activeDefaults = defaults.filter { it["active"] == "true" && it["disabled"] != "true" }
    val gatewaySuggestions = remember(routes, rows["/interface"]) {
        (routes.filter { it["dst-address"] == "0.0.0.0/0" && it["disabled"] != "true" }
            .mapNotNull { it["gateway"] } +
            rows["/interface"].orEmpty().filter { it["disabled"] != "true" }.mapNotNull { it["name"] })
            .filter { it.isNotBlank() }.distinct()
    }
    val plan = remember(template, first, second, tag) {
        runCatching { RoutingTemplates.build(template, first, second, tag) }
    }

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onBack) { Text("رجوع") }
                TextButton({ vm.act(null) }, enabled = !vm.busy) { Text("تحديث بيانات الراوتر") }
            }
            Text("مركز المسارات والعناوين", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "راجع عناوين الشبكة وواجهات VLAN والجسور والمسارات، وأنشئ تغييرات التوجيه عبر معالج محمي.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (vm.busy) ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress(Modifier.fillMaxWidth())
            if (vm.message.isNotBlank()) {
                Text(vm.message, color = if (vm.message.startsWith("فشل") || vm.message.startsWith("تعذرت")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
            if (snapshot == null && !vm.busy) {
                Text("لم تُحمّل بيانات الراوتر بعد. لا يمكن تنفيذ أي تغيير قبل نجاح القراءة.", color = MaterialTheme.colorScheme.error)
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("المسارات", routes.size.toString(), Modifier.weight(1f))
                MetricCard("الافتراضية النشطة", activeDefaults.size.toString(), Modifier.weight(1f))
                MetricCard("تغييرات معلّقة", if (pending == null) "0" else "1", Modifier.weight(1f))
            }
        }

        if (errors[SCHEDULER_PATH] != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        "تعذرت قراءة حارس التراجع: ${errors[SCHEDULER_PATH]}. تم تعطيل التطبيق حتى تتأكد حالة الحماية.",
                        Modifier.padding(12.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        pending?.let { operation ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("تغيير بانتظار التأكيد", fontWeight = FontWeight.Bold)
                        Text("أُضيف التكوين مع حارس تراجع مؤقت. افحص الاتصال والنتيجة قبل تثبيته.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.keep(operation) }, enabled = !vm.busy) { Text("تثبيت التغيير") }
                            OutlinedButton(onClick = { vm.rollback(operation) }, enabled = !vm.busy) { Text("تراجع الآن") }
                        }
                    }
                }
            }
        }

        item {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                (listOf("الرئيسية", "إنشاء تكوين") + parts.map { it.first }).forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
                }
            }
        }

        if (tab >= 2) {
            item {
                OutlinedTextField(
                    value = sectionSearch,
                    onValueChange = { sectionSearch = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("بحث في القسم الحالي") }
                )
            }
        }

        when (tab) {
            0 -> item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("مهام التوجيه اليومية", style = MaterialTheme.typography.titleLarge)
                    QuickActionCard(
                        "إنشاء تكوين جديد",
                        "اختر الهدف من قوالب واضحة واتبع المعالج خطوة بخطوة.",
                        "فتح المعالج"
                    ) { tab = 1; step = 1 }
                    QuickActionCard(
                        "مراجعة المسارات الافتراضية",
                        "اعرف البوابات النشطة والمسارات التي قد تتعارض مع إضافة جديدة.",
                        "عرض المسارات"
                    ) { tab = 7 }
                    QuickActionCard(
                        "فحص قواعد التوجيه",
                        "راجع قواعد توجيه الشبكات والأجهزة.",
                        "عرض القواعد"
                    ) { tab = 8 }
                    Text("ملخص المسارات الافتراضية", style = MaterialTheme.typography.titleMedium)
                    if (defaults.isEmpty()) {
                        Text("لا توجد مسارات افتراضية مقروءة، أو لم تكتمل قراءة الراوتر.")
                    } else {
                        defaults.forEach { route ->
                            ps.mgtik.hotspot.ui.designsystem.MgtikCard(modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(route["gateway"] ?: "بوابة غير معروفة", fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "الحالة: ${if (route["active"] == "true") "نشط" else "غير نشط"} • المسافة: ${route["distance"] ?: "1"}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Text(route["comment"].orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Text(
                        "تنبيه: لا يغيّر هذا المركز قواعد PCC/NTH تلقائيًا. إذا اكتشف موازنة مزودين، يمنع القوالب الافتراضية العامة حتى لا يفسد التوزيع القائم.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            1 -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("معالج إنشاء تكوين", style = MaterialTheme.typography.titleLarge)
                    Text("الخطوة $step من 3", style = MaterialTheme.typography.titleMedium)
                    ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress(progress = step / 3f, modifier = Modifier.fillMaxWidth())

                    if (step == 1) {
                        Text("ماذا تريد أن تنفّذ؟", style = MaterialTheme.typography.titleMedium)
                        RoutingTemplates.Template.entries.forEach { option ->
                            Card(
                                onClick = { template = option },
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (template == option) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surface
                                ),
                                border = if (template == option) CardDefaults.outlinedCardBorder() else null
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(option.title, fontWeight = FontWeight.SemiBold)
                                    Text(option.description, style = MaterialTheme.typography.bodySmall)
                                    Text(option.purpose, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    } else {
                        Text(template.description, style = MaterialTheme.typography.bodyMedium)
                        if (template != RoutingTemplates.Template.DEFAULT) {
                            OutlinedTextField(
                                value = first,
                                onValueChange = { first = it },
                                label = { Text(template.labels[0]) },
                                supportingText = { Text(if (template == RoutingTemplates.Template.POLICY_DEVICE) "اكتب عنوان جهاز واحد دون /24." else "مثال: 172.16.1.0/24") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }
                        OutlinedTextField(
                            value = second,
                            onValueChange = { second = it },
                            label = { Text(template.labels[1]) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        if (gatewaySuggestions.isNotEmpty()) {
                            Text("اختيارات اكتُشفت من الراوتر", style = MaterialTheme.typography.titleSmall)
                            gatewaySuggestions.chunked(2).forEach { group ->
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    group.forEach { candidate ->
                                        AssistChip(
                                            onClick = {
                                                if (template == RoutingTemplates.Template.FAILOVER && first.isBlank()) first = candidate
                                                else second = candidate
                                            },
                                            label = { Text(candidate) }
                                        )
                                    }
                                }
                            }
                        }
                        if (template == RoutingTemplates.Template.FAILOVER) {
                            Text("اختر بوابتين مختلفتين. الترتيب الأول أساسي والثاني احتياطي.", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    if (step == 3) {
                        HorizontalDivider()
                        Text("مراجعة قبل التنفيذ", style = MaterialTheme.typography.titleMedium)
                        Text("الهدف: ${template.title}", fontWeight = FontWeight.SemiBold)
                        Text("لن تُحذف أو تُعدّل مسارات المستخدم الحالية. سيُضاف التكوين بعلامة خاصة وحارس تراجع لمدة خمس دقائق.")
                        plan.getOrNull()?.forEach { item ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(if (item.path == "/ip/route") "مسار" else "قاعدة توجيه", fontWeight = FontWeight.SemiBold)
                                    item.attrs.filterKeys { it != "comment" }.forEach { (key, value) ->
                                        Text("${friendlyField(key)}: $value", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        plan.exceptionOrNull()?.let { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) }
                        Text(
                            "مهم: فحص Ping للبوابة لا يثبت وصول الإنترنت، كما أن هذا المعالج لا ينشئ قواعد NAT ولا يعدّل PCC/NTH.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (step > 1) {
                            OutlinedButton(onClick = { step-- }, enabled = !vm.busy) { Text("السابق") }
                        }
                        Button(
                            onClick = {
                                if (step < 3) step++ else vm.apply(plan.getOrThrow(), tag)
                            },
                            enabled = !vm.busy && (
                                step == 1 ||
                                    (step == 2 && plan.isSuccess) ||
                                    (step == 3 && plan.isSuccess && schedulerKnown && pending == null && snapshot != null)
                                )
                        ) {
                            Text(if (step < 3) "التالي" else "تطبيق مع حماية التراجع")
                        }
                    }
                }
            }
            else -> {
                val path = parts[tab - 2].second
                errors[path]?.let { error ->
                    item { Text("تعذر تحميل هذا القسم من الراوتر: $error", color = MaterialTheme.colorScheme.error) }
                }
                val sectionRows = rows[path].orEmpty().filter { row ->
                    sectionSearch.isBlank() || row.values.any { it.contains(sectionSearch.trim(), ignoreCase = true) }
                }
                if (sectionRows.isEmpty() && path !in errors) {
                    item {
                        Text(
                            when {
                                snapshot == null -> "بانتظار القراءة…"
                                sectionSearch.isNotBlank() -> "لا توجد نتائج مطابقة."
                                else -> "لا توجد عناصر في هذا القسم."
                            }
                        )
                    }
                }
                items(sectionRows) { row ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            row.filterKeys { it != ".id" }.forEach { (key, value) ->
                                Text("${friendlyField(key)}: $value", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    SectionCard(label, modifier, accent = true) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun QuickActionCard(title: String, description: String, action: String, onClick: () -> Unit) {
    SectionCard(
        title,
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        subtitle = description,
        status = action,
        tone = Tone.NEUTRAL,
        accent = true
    ) {}
}

private fun friendlyField(key: String): String = when (key) {
    "address" -> "عنوان IP"
    "network" -> "الشبكة"
    "actual-interface" -> "الواجهة الفعلية"
    "pool" -> "تجمع العناوين"
    "mac-address" -> "عنوان MAC"
    "dst-address" -> "الوجهة"
    "src-address" -> "المصدر"
    "gateway" -> "البوابة"
    "distance" -> "الأولوية"
    "routing-mark" -> "جدول التوجيه"
    "table" -> "الجدول"
    "action" -> "الإجراء"
    "check-gateway" -> "فحص البوابة"
    "name" -> "الاسم"
    "interface" -> "الواجهة"
    "disabled" -> "معطّل"
    "active" -> "نشط"
    else -> key
}

private const val SCHEDULER_PATH = "/system/scheduler"
