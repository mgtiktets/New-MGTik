package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import ps.mgtik.hotspot.domain.queue.QueueTemplates

/** معالج الإعداد: الطريقة ثم الأسئلة ثم معاينة كل الأوامر قبل التنفيذ. */
@Composable
fun QueuePlanSection(busy: Boolean, onApply: (List<QueueTemplates.Item>) -> Unit) {
    var method by remember { mutableStateOf(QueueTemplates.Method.SINGLE) }
    val f = remember { mutableStateMapOf<String, String>() }
    var plan by remember { mutableStateOf<List<QueueTemplates.Item>?>(null) }
    var error by remember { mutableStateOf("") }
    Column {
        Text("1. طريقة التوزيع", style = MaterialTheme.typography.titleMedium)
        QueueTemplates.Method.values().forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(method == m, { method = m }); Text(m.title) }
        }
        Text("2. البيانات", style = MaterialTheme.typography.titleMedium)
        val asks = mutableListOf("name" to "اسم السياسة", "down" to "إجمالي التنزيل (100M)", "up" to "إجمالي الرفع (20M)")
        when (method) {
            QueueTemplates.Method.SINGLE -> asks += "target" to "عنوان المشترك"
            QueueTemplates.Method.PCQ -> asks += listOf("target" to "شبكة المجموعة", "users" to "عدد المشتركين",
                "userDown" to "سقف تنزيل المشترك (اختياري)", "userUp" to "سقف رفع المشترك (اختياري)")
            else -> {
                asks += listOf("lan" to "منفذ LAN", "wan" to "منفذ WAN")
                if (method == QueueTemplates.Method.SERVICES) asks += listOf("target" to "شبكة الهوتسبوت", "target2" to "شبكة البرودباند")
            }
        }
        asks.forEach { (key, label) ->
            OutlinedTextField(f[key].orEmpty(), { f[key] = it.trim() }, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Button(enabled = !busy, onClick = {
            fun v(k: String) = f[k].orEmpty()
            try {
                plan = QueueTemplates.build(QueueTemplates.Answers(method, v("name"), v("target"), v("target2"), v("lan"), v("wan"),
                    v("up"), v("down"), v("userUp"), v("userDown"), v("users").toIntOrNull() ?: 0))
                error = ""
            } catch (e: IllegalArgumentException) { error = e.message.orEmpty() }
        }) { Text("3. معاينة") }
        plan?.let { items ->
            items.forEach { Text("${it.path} add ${it.attrs.entries.joinToString(" ") { a -> "${a.key}=${a.value}" }}", style = MaterialTheme.typography.bodySmall) }
            Button(enabled = !busy, onClick = { plan = null; onApply(items) }) { Text("تنفيذ ${items.size} أوامر") }
        }
    }
}
