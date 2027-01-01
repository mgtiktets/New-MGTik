package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.network.NetworkEngine
import ps.mgtik.hotspot.data.switching.SwitchSource
import ps.mgtik.hotspot.domain.network.Balancing
import ps.mgtik.hotspot.domain.network.BalanceKind
import ps.mgtik.hotspot.domain.network.CounterSample
import ps.mgtik.hotspot.domain.network.SpeedTestMath
import ps.mgtik.hotspot.domain.network.WanTraffic
import ps.mgtik.hotspot.domain.network.WanTrafficMath
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.switching.TableRead
import javax.inject.Inject

data class WanTrafficState(
    val rows: List<WanTraffic> = emptyList(),
    val balancing: Balancing = Balancing(BalanceKind.NONE),
    val loading: Boolean = true,
    /** آخر قراءة فشلت: ما يُعرض قديم. */
    val failed: Boolean = false
)

@HiltViewModel
class WanTrafficViewModel @Inject constructor(
    private val switching: SwitchSource,
    private val network: NetworkEngine,
    private val router: IRouterStateManager
) : ViewModel() {
    private val _state = MutableStateFlow(WanTrafficState())
    val state: StateFlow<WanTrafficState> = _state.asStateFlow()

    private var host = ""
    private var samples: Map<String, CounterSample> = emptyMap()
    private var sampledAtMs = 0L

    /** تعمل ما دامت البطاقة ظاهرة. منافذ المزودين من محرك الشبكة، والعدّادات من طبقة المسارات والمنافذ. */
    suspend fun poll() {
        while (true) {
            read()
            delay(15_000)
        }
    }

    private suspend fun read() {
        val config = router.status.value.config
        if (config.host != host) {
            host = config.host
            samples = emptyMap()
            sampledAtMs = 0
            _state.value = WanTrafficState()
        }
        val topology = if (host.isBlank()) null else network.wanTopology(config)
        val counters = if (topology == null) null else (switching.readCounters(config) as? AppResult.Success)?.data
        val table = counters?.data?.interfaces as? TableRead.Ok
        if (topology == null || counters == null || table == null) {
            _state.value = _state.value.copy(loading = false, failed = true)
            return
        }
        // القيمة نفسها من الذاكرة المؤقتة: لا فرق يُحسب منها
        if (counters.readAtMillis == sampledAtMs) return
        val current = table.rows.mapNotNull { r ->
            val name = r["name"] ?: return@mapNotNull null
            name to CounterSample(r["type"], r["running"] == "true", r["rx-byte"]?.toLongOrNull(), r["tx-byte"]?.toLongOrNull())
        }.toMap()
        val seconds = (counters.readAtMillis - sampledAtMs) / 1000.0
        // بعد انقطاع طويل (البطاقة كانت مخفية) لا يوصف المتوسط بأنه «الآن»
        val previous = if (seconds > 45) emptyMap() else samples
        _state.value = WanTrafficState(
            rows = WanTrafficMath.rows(
                topology.wans.map { it.iface },
                topology.raw.pppoeClients.filter { it["disabled"] != "true" }.mapNotNull { it["interface"] }.toSet(),
                previous, current, seconds
            ),
            balancing = SpeedTestMath.balancing(topology.raw.mangle),
            loading = false
        )
        samples = current
        sampledAtMs = counters.readAtMillis
    }
}
