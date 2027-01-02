package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import ps.mgtik.hotspot.data.quality.QualityAlert
import ps.mgtik.hotspot.data.quality.QualityDao
import ps.mgtik.hotspot.data.quality.QualitySample
import ps.mgtik.hotspot.domain.quality.QualityAnalyzer
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.network.QualitySource
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

@HiltViewModel
class QualityViewModel @Inject constructor(private val source: QualitySource, private val router: IRouterStateManager,
    private val dao: QualityDao) : ViewModel() {
    var history by mutableStateOf<List<QualitySample>>(emptyList()); private set
    var alerts by mutableStateOf<List<QualityAlert>>(emptyList()); private set
    var analysis by mutableStateOf<List<QualityAnalyzer.Finding>?>(null); private set
    var days by mutableStateOf(1); private set
    private val key get() = router.status.value.config.host

    init { load(1) }

    fun load(period: Int) { days = period; viewModelScope.launch { reload() } }

    private suspend fun reload() {
        // ضعف الفترة للمقارنة بالفترة السابقة
        history = dao.samples(key, System.currentTimeMillis() - days * 2 * DAY)
        alerts = dao.alerts(key)
    }

    fun mark(alert: QualityAlert, status: String) { viewModelScope.launch { dao.put(alert.copy(status = status)); reload() } }

    private suspend fun store(s: QualitySource.Sample, wan: String) {
        val now = System.currentTimeMillis()
        val link = s.links.firstOrNull { it.name == wan }
        dao.add(QualitySample(key, now, s.ping.avgMs, s.ping.jitterMs, s.ping.lossPercent,
            link?.rxBps?.div(1000), link?.txBps?.div(1000), s.cpu))
        dao.prune(now - 60 * DAY)
        val recent = dao.samples(key, now - 15 * 60_000).map { QualityAnalyzer.Point(it.latency, it.jitter, it.loss, it.cpu) }
        analysis = QualityAnalyzer.analyze(recent)
        analysis?.let { found ->
            val open = dao.alerts(key).filter { it.endedAt == null }
            found.filter { f -> open.none { it.type == f.key } }.forEach {
                dao.put(QualityAlert(key, it.key, now, null, "NEW", it.title, "${it.confidence}. ${it.evidence}. ${it.advice}"))
            }
            open.filter { a -> found.none { it.key == a.type } }.forEach {
                dao.put(it.copy(endedAt = now, status = if (it.status == "IGNORED") "IGNORED" else "RESOLVED"))
            }
        }
        reload()
    }

    var sample by mutableStateOf<QualitySource.Sample?>(null); private set
    var error by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set

    fun measure(host: String, wan: String) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                when (val result = source.read(router.status.value.config, host)) {
                    is AppResult.Success -> {
                        sample = result.data
                        error = ""
                        store(result.data, wan)
                    }
                    is AppResult.Error -> error = "تعذر القياس: ${result.error.message}"
                    else -> Unit
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = "تعذر القياس: ${failure.message ?: "خطأ غير معروف"}"
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun QualityMonitorSection(vm: QualityViewModel = hiltViewModel()) {
    var host by remember { mutableStateOf("8.8.8.8") }
    var wan by remember { mutableStateOf("ether1") }
    var auto by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(auto) { while (auto) { vm.measure(host, wan); delay(60_000) } }
    Column {
        OutlinedTextField(wan, { wan = it.trim() }, label = { Text("واجهة WAN المحفوظة في السجل") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Row { Switch(auto, { auto = it }); Text("  جمع كل دقيقة ما دامت الشاشة مفتوحة") }
        OutlinedTextField(host, { host = it.trim() }, label = { Text("هدف الفحص من الراوتر") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Button(enabled = !vm.busy && host.isNotBlank(), onClick = { vm.measure(host, wan) }) { Text("قياس الآن") }
        if (vm.error.isNotBlank()) Text(vm.error, color = MaterialTheme.colorScheme.error)
        vm.sample?.let { s ->
            fun ms(v: Double?) = v?.let { "%.1f ms".format(it) } ?: "غير متوفر"
            Text("زمن الاستجابة: ${ms(s.ping.avgMs)}")
            Text("التذبذب (تقديري من ${s.ping.received} ردود): ${ms(s.ping.jitterMs)}")
            Text("الفقد: ${s.ping.lossPercent}% من ${s.ping.sent} حزم")
            s.links.forEach {
                Text("${it.name} ${if (it.running) "متصل" else "مفصول"}: استقبال ${it.rxBps / 1000} kbps، إرسال ${it.txBps / 1000} kbps")
            }
        }
        Text("التحليل", style = MaterialTheme.typography.titleMedium)
        val found = vm.analysis
        if (found == null) Text("غير كافٍ للتشخيص: يلزم 3 قياسات خلال 15 دقيقة.")
        else if (found.isEmpty()) Text("لم تتحقق أي قاعدة تشخيص في آخر العينات.")
        else found.forEach { Text("${it.title} (${it.confidence})\n${it.evidence}\n${it.advice}") }
        vm.alerts.forEach { a ->
            Card(Modifier.fillMaxWidth()) {
                Column {
                    Text("${a.title}: ${a.status}، ${time(a.startedAt)}" + (a.endedAt?.let { " إلى ${time(it)}" } ?: ""))
                    Text(a.detail, style = MaterialTheme.typography.bodySmall)
                    if (a.endedAt == null) Row {
                        TextButton({ vm.mark(a, "FOLLOWING") }) { Text("متابعة") }
                        TextButton({ vm.mark(a, "IGNORED") }) { Text("تجاهل") }
                    }
                }
            }
        }
        Text("التقارير", style = MaterialTheme.typography.titleMedium)
        Row { listOf(1 to "يوم", 7 to "أسبوع", 30 to "شهر").forEach { (d, t) -> TextButton({ vm.load(d) }) { Text(if (vm.days == d) "• $t" else t) } } }
        val from = System.currentTimeMillis() - vm.days * DAY
        val (current, previous) = vm.history.partition { it.at >= from }
        LatencyChart(current.mapNotNull { it.latency }.takeLast(200))
        listOf("الحالية" to current, "السابقة" to previous).forEach { (title, list) -> Text("$title: ${summary(list)}") }
        TextButton(enabled = current.isNotEmpty(), onClick = {
            val csv = "router,time,latency_ms,jitter_ms,loss_pct,rx_kbps,tx_kbps,cpu\n" + current.takeLast(2000).joinToString("\n") {
                listOf(it.router, time(it.at), it.latency, it.jitter, it.loss, it.rxKbps, it.txKbps, it.cpu).joinToString(",") { v -> v?.toString().orEmpty() }
            }
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_TEXT, csv), "CSV"))
        }) { Text("مشاركة CSV") }
    }
}

@Composable
private fun LatencyChart(values: List<Double>) {
    if (values.size < 2) return
    val color = MaterialTheme.colorScheme.primary
    val max = values.max().coerceAtLeast(1.0)
    Text("زمن الاستجابة عبر العينات (أعلى ${max.toInt()}ms)")
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val step = size.width / (values.size - 1)
        fun point(i: Int) = Offset(i * step, size.height * (1 - (values[i] / max).toFloat()))
        for (i in 1 until values.size) drawLine(color, point(i - 1), point(i), strokeWidth = 4f)
    }
}

private const val DAY = 86_400_000L

private fun time(at: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(at))

private fun summary(list: List<QualitySample>): String {
    if (list.isEmpty()) return "لا توجد عينات"
    fun n(v: Double) = if (v.isNaN()) "-" else v.toInt().toString()
    val latency = list.mapNotNull { it.latency }
    val peak = list.filter { it.rxKbps != null }.maxByOrNull { it.rxKbps ?: 0 }
    return "${list.size} عينة من ${time(list.first().at)}، الزمن ${n(latency.average())}ms (أقل ${latency.minOrNull()?.toInt() ?: "-"}، أعلى ${latency.maxOrNull()?.toInt() ?: "-"})، " +
        "التذبذب ${n(list.mapNotNull { it.jitter }.average())}ms، الفقد ${n(list.mapNotNull { it.loss }.average())}%، " +
        "التنزيل ${n(list.mapNotNull { it.rxKbps }.average())}kbps، الرفع ${n(list.mapNotNull { it.txKbps }.average())}kbps، " +
        "المعالج ${n(list.mapNotNull { it.cpu }.average())}%" + (peak?.let { "، الذروة ${time(it.at)}" } ?: "")
}
