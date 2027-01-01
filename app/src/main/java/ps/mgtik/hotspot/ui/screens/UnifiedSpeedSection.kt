package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.data.network.QueueSource

/** قالب موحد لخدمة واحدة: يشمل الحسابات المحلية وحسابات يوزر مانجر عبر البروفايل. */
@Composable
internal fun UnifiedSpeedSection(data: QueueSource.Snapshot, busy: Boolean, apply: (String, QueueSource.Group, List<String>) -> Unit) {
    var pppoe by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    val picked = remember(pppoe) { mutableStateMapOf<String, Boolean>() }
    val form = remember(pppoe) { mutableStateListOf("", "", "", "", "0", "0") }
    val path = if (pppoe) "/ppp/profile" else "/ip/hotspot/user/profile"
    val profiles = if (pppoe) data.ppp else data.hotspot
    val chosen = profiles.filter { picked[it[".id"]] == true }
    val rate = Regex("[1-9][0-9]*[kM]")
    val valid = form[0].isNotBlank() && Regex("([0-9]{1,3}[.]){3}[0-9]{1,3}/([1-9]|[12][0-9]|3[0-2])").matches(form[1]) &&
        rate.matches(form[2]) && rate.matches(form[3]) && form.drop(4).all { it == "0" || rate.matches(it) } && chosen.isNotEmpty()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            FilterChip(!pppoe, { pppoe = false }, { Text("الهوتسبوت") })
            Spacer(Modifier.width(8.dp))
            FilterChip(pppoe, { pppoe = true }, { Text("البرودباند") })
        }
        listOf("اسم السياسة", "شبكة المشتركين (10.5.50.0/24)", "إجمالي الرفع (20M)", "إجمالي التنزيل (100M)",
            "رفع كل عنوان في PCQ (0 بلا حد)", "تنزيل كل عنوان في PCQ (0 بلا حد)").forEachIndexed { i, label ->
            OutlinedTextField(form[i], { form[i] = it.trim() }, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        Text("البروفايلات المشمولة (التي لها طابور أب لا تُعدّل):")
        profiles.forEach { p ->
            val id = p[".id"] ?: return@forEach
            val parent = p["parent-queue"] ?: "none"
            Row {
                Checkbox(picked[id] == true, { picked[id] = it }, enabled = parent == "none")
                Text("${p["name"]}\nRate Limit: ${p["rate-limit"] ?: "-"}، الأب: $parent")
            }
        }
        Button({ preview = true }, enabled = valid && !busy) { Text("معاينة") }
    }
    if (preview) AlertDialog(
        onDismissRequest = { preview = false },
        text = {
            Text("سيضاف طابور ${form[0]} ونوعا PCQ للشبكة ${form[1]} بإجمالي ${form[2]}/${form[3]}، " +
                "وتُربط به البروفايلات: ${chosen.joinToString { it["name"].orEmpty() }}.\n" +
                "لا يتغير Rate Limit ولا الباقات. يسري الربط بعد إعادة اتصال المشترك. " +
                "عند التراجع أعد اتصال من اتصل بعد التطبيق.\n" +
                "متصلون بحد مكرر حالياً: ${data.subscribers.count { it.policy.name == "DOUBLE" }}")
        },
        confirmButton = {
            TextButton({
                preview = false
                apply(path, QueueSource.Group(form[0], form[1], form[2], form[3], form[4], form[5]), chosen.mapNotNull { it[".id"] })
            }) { Text("تنفيذ") }
        },
        dismissButton = { TextButton({ preview = false }) { Text("إلغاء") } })
}

/** سقف واحد يشترك فيه أكثر من طابور مجموعة، مثل سياستي الهوتسبوت والبرودباند. */
@Composable
internal fun SharedCapSection(queues: List<Map<String, String>>, busy: Boolean, apply: (String, String, List<String>) -> Unit) {
    var name by remember { mutableStateOf("") }
    var up by remember { mutableStateOf("") }
    var down by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf(false) }
    val picked = remember { mutableStateMapOf<String, Boolean>() }
    val free = queues.filter { it["dynamic"] != "true" && (it["parent"] ?: "none") == "none" }
    val chosen = free.filter { picked[it[".id"]] == true }
    val rate = Regex("[1-9][0-9]*[kM]")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("سقف مشترك بين السياسات", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(name, { name = it.trim() }, label = { Text("اسم السقف المشترك") }, singleLine = true)
        OutlinedTextField(up, { up = it.trim() }, label = { Text("إجمالي الرفع (30M)") }, singleLine = true)
        OutlinedTextField(down, { down = it.trim() }, label = { Text("إجمالي التنزيل (150M)") }, singleLine = true)
        free.forEach { q ->
            val id = q[".id"] ?: return@forEach
            Row {
                Checkbox(picked[id] == true, { picked[id] = it })
                Text("${q["name"]}\n${q["target"]}، ${q["max-limit"]}")
            }
        }
        Button({ preview = true }, enabled = !busy && name.isNotBlank() && rate.matches(up) && rate.matches(down) && chosen.size > 1) {
            Text("معاينة")
        }
    }
    if (preview) AlertDialog(
        onDismissRequest = { preview = false },
        text = { Text("سيضاف طابور $name بسقف $up/$down، ويصبح أباً لـ: ${chosen.joinToString { it["name"].orEmpty() }}.") },
        confirmButton = {
            TextButton({ preview = false; apply(name, "$up/$down", chosen.mapNotNull { it[".id"] }) }) { Text("تنفيذ") }
        },
        dismissButton = { TextButton({ preview = false }) { Text("إلغاء") } })
}
