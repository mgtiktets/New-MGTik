package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.hilt.navigation.compose.hiltViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.network.NetworkCenterSource
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.network.BalanceBuilder
import ps.mgtik.hotspot.domain.network.IfRole
import ps.mgtik.hotspot.domain.network.NetAnalyzer
import ps.mgtik.hotspot.domain.network.NetSnapshot
import ps.mgtik.hotspot.domain.network.WanDiscovery
import ps.mgtik.hotspot.domain.network.flag
import ps.mgtik.hotspot.domain.network.text
import javax.inject.Inject

data class WanDiscoveryState(
    val text: String? = null, val loading: Boolean = false, val failed: Boolean = false,
    /** واجهة المزود ← الوزن كما يكتبه المشغل. */
    val weights: Map<String, String> = emptyMap(),
    val preview: String? = null
)

@HiltViewModel
class WanDiscoveryViewModel @Inject constructor(
    private val source: NetworkCenterSource,
    private val router: IRouterStateManager
) : ViewModel() {
    private val _state = MutableStateFlow(WanDiscoveryState())
    val state = _state.asStateFlow()

    private var snapshot: NetSnapshot? = null
    private var candidates: List<WanDiscovery.Line> = emptyList()

    fun setWeight(iface: String, value: String) {
        _state.value = _state.value.copy(weights = _state.value.weights + (iface to value), preview = null)
    }

    /** معاينة نصية فقط من آخر فحص؛ لا يُرسل شيء إلى الراوتر. */
    fun preview(method: BalanceBuilder.Method) {
        val snap = snapshot ?: return
        val lan = snap.interfaces.singleOrNull { it.role == IfRole.LAN && !it.disabled && it.address != null }
        val row = snap.raw.addresses.firstOrNull { it.text("interface") == lan?.name && !it.flag("disabled") }
        val text = if (lan == null || row == null) "تعذر تحديد شبكة محلية واحدة بشكل مؤكد." else {
            val lines = candidates.map {
                val gateway = if (it.kind == WanDiscovery.Kind.PPPOE) it.iface else it.gateway.orEmpty()
                BalanceBuilder.Line(it.iface, gateway, _state.value.weights[it.iface]?.toIntOrNull() ?: 0)
            }
            val subnet = row.text("network") + "/" + row.text("address").substringAfter('/')
            when (val result = BalanceBuilder.build(method, lines, lan.name, subnet, snap.raw)) {
                is BalanceBuilder.Result.Refused -> "لا يمكن توليد الخطة: " + reason(result.reason)
                is BalanceBuilder.Result.Preview -> "معاينة $method (لم يُنفَّذ شيء):\n" + result.add.joinToString("\n") { cmd ->
                    cmd.menu + " add " + cmd.params.entries.joinToString(" ") { "${it.key}=${it.value}" }
                }
            }
        }
        _state.value = _state.value.copy(preview = text)
    }

    private fun reason(r: BalanceBuilder.Refusal) = when (r) {
        BalanceBuilder.Refusal.NEEDS_TWO_LINES -> "يلزم خطان عاملان على الأقل."
        BalanceBuilder.Refusal.BAD_LINE -> "تحقق من الأوزان (1 إلى 1000) ومن بوابة كل خط."
        BalanceBuilder.Refusal.TOO_MANY_SLOTS -> "الأوزان تولد قواعد كثيرة، بسّط النسبة."
        BalanceBuilder.Refusal.UNREADABLE_STATE -> "تعذرت قراءة بعض إعدادات الراوتر."
        BalanceBuilder.Refusal.EXISTING_BALANCER -> "يوجد PCC أو NTH مفعّل، ولن نضيف توزيعاً فوقه."
        BalanceBuilder.Refusal.FASTTRACK_ENABLED -> "FastTrack مفعّل ويتعارض مع التوزيع."
        BalanceBuilder.Refusal.ROUTEROS_7 -> "المعاينة تولد أوامر RouterOS 6 فقط، وهذا الراوتر بصيغة v7."
    }

    /** يعمل بطلب المشغل فقط؛ قراءة دون أي تعديل. */
    fun discover() {
        if (_state.value.loading) return
        val config = router.status.value.config
        _state.value = WanDiscoveryState(loading = true)
        viewModelScope.launch {
            val result = if (config.host.isBlank()) null else source.read(config, force = true)
            snapshot = null
            _state.value = if (result is AppResult.Success) {
                val snap = NetAnalyzer.analyze(result.data, config.host, System.currentTimeMillis())
                val report = WanDiscovery.discover(snap)
                snapshot = snap
                candidates = report.lines.filter { it.running && it.role != WanDiscovery.Role.DISABLED }
                WanDiscoveryState(text = report.toText(), weights = candidates.associate { it.iface to "1" })
            } else WanDiscoveryState(failed = true)
        }
    }
}

@Composable
fun WanDiscoveryCard(viewModel: WanDiscoveryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("اكتشاف خطوط الإنترنت", style = MaterialTheme.typography.titleMedium)
            Button(onClick = viewModel::discover, enabled = !state.loading) {
                Text(if (state.loading) "جارٍ الفحص…" else "فحص الراوتر")
            }
            if (state.failed) Text("تعذر الفحص، تحقق من الاتصال بالراوتر.", color = MaterialTheme.colorScheme.error)
            state.weights.forEach { (iface, weight) ->
                OutlinedTextField(weight, { viewModel.setWeight(iface, it) }, label = { Text("وزن $iface") }, singleLine = true)
            }
            if (state.text != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BalanceBuilder.Method.entries.forEach { m ->
                    OutlinedButton(onClick = { viewModel.preview(m) }) { Text("معاينة $m") }
                }
            }
            state.preview?.let { SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall) } }
            state.text?.let { SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall) } }
        }
    }
}
