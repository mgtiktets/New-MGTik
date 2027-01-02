package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.discovery.DiscoveryOptions
import ps.mgtik.hotspot.data.discovery.NetworkDiscoveryService
import ps.mgtik.hotspot.data.discovery.OuiRepository
import ps.mgtik.hotspot.data.discovery.OuiStatus
import ps.mgtik.hotspot.discovery.report.GroundTruth
import ps.mgtik.hotspot.discovery.id.DeviceKind
import ps.mgtik.hotspot.discovery.simulation.EnvironmentFault
import ps.mgtik.hotspot.discovery.simulation.EnvironmentScale
import ps.mgtik.hotspot.discovery.simulation.NetworkEnvironmentSimulator
import ps.mgtik.hotspot.discovery.simulation.NetworkLifecycleSimulator
import javax.inject.Inject

data class DiscoveryLabState(val running: Boolean = false, val report: String? = null, val simulationReport: String? = null, val updating: Boolean = false, val ouiLine: String? = null, val message: String? = null)

/**
 * مختبر الاكتشاف (للاختبار الميداني على شبكتك الفعلية): يشغّل التعرف على كل أجهزة الراوتر المتصل حالياً ويُنتج تقريراً منفصلاً لكل جهاز.
 * الحقيقة المعروفة تُدخل بسطر لكل جهاز: `MAC=الشركة|الموديل|النوع|الوصف` (حقول اختيارية) وتُستعمل للمقارنة فقط ولا تدخل في التعرف.
 */
@HiltViewModel
class DiscoveryLabViewModel @Inject constructor(
    private val service: NetworkDiscoveryService,
    private val oui: OuiRepository
) : ViewModel() {
    private val _state = MutableStateFlow(DiscoveryLabState())
    val state: StateFlow<DiscoveryLabState> = _state.asStateFlow()

    init { refreshOui() }

    private fun refreshOui() = viewModelScope.launch {
        val s: OuiStatus = oui.status()
        _state.value = _state.value.copy(ouiLine = "IEEE: ${s.total} سجل · ${s.meta?.origin ?: "غير مثبَّتة"}" + (s.meta?.builtAtMillis?.let { " · بُنيت " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: ""))
    }

    fun updateOui() {
        if (_state.value.updating) return
        _state.value = _state.value.copy(updating = true, message = null)
        viewModelScope.launch {
            val r = oui.update()
            val msg = r.perFile.entries.joinToString(" · ") { (f, v) -> "$f=${v.first}" + (v.second?.let { " ($it)" } ?: "") }
            _state.value = _state.value.copy(updating = false, message = msg)
            refreshOui()
        }
    }

    fun run(snmpCommunity: String, truthText: String, external: Boolean) {
        if (_state.value.running) return
        _state.value = _state.value.copy(running = true, report = null, message = null)
        viewModelScope.launch {
            val report = try {
                service.fieldReport(DiscoveryOptions(snmpCommunity = snmpCommunity.trim().ifEmpty { null }, externalLookup = external), parseTruth(truthText))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { "فشل التقرير: ${e.javaClass.simpleName}: ${e.message}" }
            _state.value = _state.value.copy(running = false, report = report)
        }
    }


    /** Runs synthetic fixtures through the production record merger without touching Room or the router. */
    fun simulate(scale: EnvironmentScale, fault: EnvironmentFault) {
        viewModelScope.launch {
            val env = NetworkEnvironmentSimulator.create(scale, fault)
            val merged = env.resolve()
            val conflictCount = merged.count { it.ipConflict }
            val vlanCount = env.records.mapNotNull { it.extra["vid"] }.distinct().size
            val lines = listOf(
                "محاكاة معزولة — لا تتصل بالراوتر ولا تحفظ بيانات في سجل الأجهزة.",
                "الحجم: ${scale.name} · الأجهزة المتوقعة: ${env.expectedDeviceCount}",
                "الأجهزة الناتجة بعد دمج الأدلة: ${merged.size}",
                "السجلات المولّدة: ${env.records.size} · مصادر متوقفة: ${env.unavailableSources.joinToString().ifEmpty { "لا يوجد" }}",
                "شبكات VLAN الممثلة: $vlanCount · أجهزة بعناوين متعارضة: $conflictCount",
                "السيناريو: ${fault.name}",
                "ملاحظة: النتائج تختبر طبقة التطبيع والدمج فقط؛ لا تمثل قياس أداء أجهزة أو بروتوكولات حقيقية."
            )
            val lifecycle = NetworkLifecycleSimulator.run()
            val report = lines.joinToString("\n") + "\n\n" + lifecycle.render()
            _state.value = _state.value.copy(simulationReport = report)
        }
    }

    internal fun parseTruth(text: String): List<GroundTruth> = text.lineSequence().mapNotNull { line ->
        val mac = ps.mgtik.hotspot.discovery.core.Mac.normalize(line.substringBefore('=').trim()) ?: return@mapNotNull null
        val f = line.substringAfter('=', "").split("|").map { it.trim().ifEmpty { null } }
        GroundTruth(mac, f.getOrNull(0), f.getOrNull(1), f.getOrNull(2)?.let { k -> runCatching { DeviceKind.valueOf(k.uppercase()) }.getOrNull() }, f.getOrNull(3))
    }.toList()
}
