package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.domain.switching.BridgeVlanTemplates
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.BridgeVlanViewModel
import java.util.UUID

@Composable
fun BridgeVlanWizardScreen(
    onBack: () -> Unit,
    viewModel: BridgeVlanViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    var bridgeName by rememberSaveable { mutableStateOf("br-vlan120") }
    var vlanText by rememberSaveable { mutableStateOf("120") }
    var accessPorts by remember { mutableStateOf(setOf<String>()) }
    var trunkPorts by remember { mutableStateOf(setOf<String>()) }
    var confirmApply by remember { mutableStateOf(false) }
    var confirmRollback by remember { mutableStateOf(false) }
    var confirmKeep by remember { mutableStateOf(false) }
    val tag = remember { "mgtik-vlan-" + UUID.randomUUID().toString().replace("-", "").take(16) }

    BackHandler(onBack = onBack)
    val snapshot = state.snapshot
    val rows = snapshot?.rows.orEmpty()
    val candidates = rows["/interface"].orEmpty()
        .filter { it["type"] == "ether" || it["type"] == "wlan" }
        .filter { it["disabled"] != "true" && it["disabled"] != "yes" }
        .mapNotNull { it["name"] }.distinct().sorted()
    val vlanId = vlanText.toIntOrNull()
    val request = vlanId?.let {
        BridgeVlanTemplates.Request(bridgeName.trim(), it, accessPorts.toList(), trunkPorts.toList(), tag)
    }
    val plan = remember(request) { runCatching { request?.let { BridgeVlanTemplates.build(it) } ?: emptyList() } }
    val criticalPaths = listOf(
        "/interface", "/interface/bridge", "/interface/bridge/port", "/interface/bridge/vlan",
        "/interface/vlan", "/interface/bonding", "/ip/address", "/ip/route",
        "/ip/dhcp-client", "/interface/pppoe-client", "/ip/dhcp-server", "/ip/dhcp-relay",
        "/ip/hotspot", "/interface/pppoe-server/server", "/ip/neighbor",
        "/ip/firewall/filter", "/ip/firewall/nat", "/ip/firewall/mangle", "/ip/firewall/raw",
        "/interface/list/member", "/queue/tree",
        "/user/active", "/ip/arp", "/interface/bridge/host", "/system/scheduler"
    )
    val readSafe = snapshot != null && criticalPaths.none { it in snapshot.errors }
    val pending = state.pendingTag != null

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text("معالج الجسور وVLAN وPVID") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                }
            },
            actions = {
                IconButton(onClick = viewModel::refresh, enabled = !state.busy) {
                    if (state.busy) CircularProgressIndicator() else Icon(Icons.Default.Refresh, contentDescription = "تحديث")
                }
            }
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("إنشاء جسر جديد معزول", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "المعالج لا يعيد تشكيل جسر قائم. يختار منافذ غير مستخدمة، يضبط PVID لمنافذ الوصول، ويضيف VLAN للمنافذ الموسومة، ثم يفعّل VLAN Filtering أخيراً.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("لا ينشئ هذا المعالج عناوين IP أو DHCP أو NAT؛ هذه إعدادات طبقة ثانية فقط.")
                Text("منافذ Access تستخدم PVID = رقم VLAN. منافذ Trunk تقبل الإطارات الموسومة فقط، دون Native/Untagged VLAN، وتبقى على PVID 1.")
            }
            if (state.busy) item { CircularProgressIndicator() }
            if (state.message.isNotBlank()) item {
                Text(state.message, color = if (state.message.startsWith("فشل") || state.message.startsWith("تعذرت")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
            if (snapshot == null) item {
                Card { Text("بانتظار قراءة الراوتر. لن يظهر المعالج كجاهز قبل نجاح القراءة.", Modifier.padding(12.dp)) }
            }
            if (snapshot != null && snapshot.errors.isNotEmpty()) item {
                Card {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("بعض جداول الحماية لم تُقرأ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        snapshot.errors.forEach { (path, error) -> Text("$path: $error", style = MaterialTheme.typography.bodySmall) }
                        Text("التطبيق معطّل حتى تنجح قراءة جميع الجداول اللازمة.")
                    }
                }
            }
            if (pending) item {
                Card {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("تغيير محمي بانتظار القرار", fontWeight = FontWeight.Bold)
                        Text("سيعيد الراوتر التراجع تلقائياً بعد خمس دقائق ما لم تثبّت التكوين. افحص التوصيلات والاتصال قبل التثبيت.")
                        if (state.pendingRequest != null) {
                            Button(onClick = { confirmKeep = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                                Text("تثبيت التكوين وإلغاء المؤقت")
                            }
                        } else {
                            Text("هذا الحارس من جلسة سابقة؛ لا يمكن تثبيته دون إعادة التحقق. يمكنك التراجع عنه فقط.")
                        }
                        OutlinedButton(onClick = { confirmRollback = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                            Text("تراجع الآن")
                        }
                    }
                }
            }
            item {
                HorizontalDivider()
                Text("إعداد الجسر", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    value = bridgeName,
                    onValueChange = { bridgeName = it },
                    label = { Text("اسم الجسر الجديد") },
                    supportingText = { Text("أحرف إنجليزية وأرقام وشرطة فقط، بحد أقصى 32 حرفاً.") },
                    singleLine = true,
                    enabled = !pending,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = vlanText,
                    onValueChange = { vlanText = it.filter(Char::isDigit).take(4) },
                    label = { Text("رقم VLAN") },
                    supportingText = { Text("من 1 إلى 4094. سيُستخدم كـ PVID لمنافذ الوصول.") },
                    singleLine = true,
                    enabled = !pending,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                Text("اختيار منافذ Ethernet", style = MaterialTheme.typography.titleLarge)
                Text("تأكد أن المنافذ غير مستخدمة حالياً. أي منفذ يحمل عنواناً أو خدمة أو مساراً أو اتصال الإدارة سيرفضه الراوتر عند الفحص النهائي.")
            }
            if (candidates.isEmpty()) item { Text("لم يتم العثور على منافذ Ethernet/WLAN قابلة للاختيار.") }
            items(candidates, key = { it }) { port ->
                Card {
                    Column(Modifier.padding(10.dp)) {
                        Text(port, fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = port in accessPorts,
                                enabled = !pending,
                                onCheckedChange = { checked ->
                                    accessPorts = if (checked) accessPorts + port else accessPorts - port
                                    if (checked) trunkPorts = trunkPorts - port
                                }
                            )
                            Text("منفذ وصول (Access) — PVID = VLAN")
                            Spacer(Modifier.weight(1f))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = port in trunkPorts,
                                enabled = !pending,
                                onCheckedChange = { checked ->
                                    trunkPorts = if (checked) trunkPorts + port else trunkPorts - port
                                    if (checked) accessPorts = accessPorts - port
                                }
                            )
                            Text("منفذ trunk — Tagged")
                        }
                    }
                }
            }
            item {
                HorizontalDivider()
                Text("معاينة الخطة", style = MaterialTheme.typography.titleLarge)
                Text("سيُنشأ الجسر مع VLAN Filtering معطّلاً، ثم تُضاف المنافذ وVLAN، ويُفعّل Filtering كآخر خطوة.")
                plan.exceptionOrNull()?.let { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) }
                plan.getOrNull()?.forEachIndexed { index, item ->
                    val command = if (index == plan.getOrNull()?.lastIndex && item.path == "/interface/bridge") {
                        "/interface/bridge set [find name=\"$bridgeName\"] vlan-filtering=yes"
                    } else {
                        "${item.path} add " + item.attrs.entries.joinToString(" ") { (key, value) -> "$key=$value" }
                    }
                    Card { Text(command, Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall) }
                }
                Text(
                    "قبل التطبيق سيعيد التطبيق قراءة جلسة الإدارة وARP والجسور والمنافذ والعناوين والمسارات وخدمات DHCP/PPPoE. إذا لم يستطع إثبات سلامة المنفذ فسيرفض التغيير.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = { confirmApply = true },
                    enabled = readSafe && !state.busy && !pending && plan.isSuccess && plan.getOrNull()?.isNotEmpty() == true,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("مراجعة ثم تطبيق مع حارس تراجع 5 دقائق") }
            }
        }
    }

    if (confirmKeep) {
        AlertDialog(
            onDismissRequest = { confirmKeep = false },
            title = { Text("تثبيت التكوين؟") },
            text = { Text("سيُلغى حارس التراجع. تأكد أنك اختبرت الاتصال عبر الجسر الجديد وأن VLAN وPVID يعملان كما توقعت.") },
            confirmButton = { Button(onClick = { confirmKeep = false; viewModel.confirm() }, enabled = !state.busy) { Text("تثبيت نهائي") } },
            dismissButton = { TextButton(onClick = { confirmKeep = false }) { Text("إلغاء") } }
        )
    }
    if (confirmRollback) {
        AlertDialog(
            onDismissRequest = { confirmRollback = false },
            title = { Text("التراجع عن الجسر؟") },
            text = { Text("ستُحذف فقط عناصر الجسر وVLAN والمنافذ التي تحمل علامة هذه العملية. لن تُحذف إعدادات أخرى.") },
            confirmButton = { Button(onClick = { confirmRollback = false; viewModel.rollback() }, enabled = !state.busy) { Text("تأكيد التراجع") } },
            dismissButton = { TextButton(onClick = { confirmRollback = false }) { Text("إلغاء") } }
        )
    }

    if (confirmApply && request != null) {
        AlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text("تأكيد تطبيق الجسر وVLAN") },
            text = {
                Text(
                    "سيُنشأ جسر جديد باسم $bridgeName وVLAN $vlanId. منافذ الوصول: ${accessPorts.joinToString().ifEmpty { "لا يوجد" }}. منافذ trunk: ${trunkPorts.joinToString().ifEmpty { "لا يوجد" }}.\n\nلن تُلمس الجسور أو المنافذ الحالية. سيُنشأ حارس تراجع تلقائي لخمس دقائق. لا تثبّت التغيير إلا بعد التأكد من الاتصال."
                )
            },
            confirmButton = {
                Button(onClick = { confirmApply = false; viewModel.apply(request) }, enabled = !state.busy) {
                    Text("أوافق على التطبيق")
                }
            },
            dismissButton = { TextButton(onClick = { confirmApply = false }) { Text("إلغاء") } }
        )
    }
}
