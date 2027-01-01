package ps.mgtik.hotspot.domain.governance.maintenance

import ps.mgtik.hotspot.domain.routerhealth.Level
import ps.mgtik.hotspot.domain.routerhealth.ReadState
import ps.mgtik.hotspot.domain.routerhealth.Reading
import ps.mgtik.hotspot.domain.routerhealth.RouterHealthRules
import ps.mgtik.hotspot.domain.routerhealth.RouterHealthSnapshot

data class HealthLine(val title: String, val value: String, val level: Level)

/** يحوّل قراءة الصحة القائمة إلى بنود تقرير، بالحدود المعتمدة في [RouterHealthRules]. قياس لحظي لا اتجاه. */
object HealthReport {
    fun build(s: RouterHealthSnapshot): List<HealthLine> {
        val resources = s.resources.value
        val interfaces = s.interfaces.value
        return listOf(
            line("المعالج", s.resources, resources?.cpuLoadPercent, "%", RouterHealthRules.cpu(resources?.cpuLoadPercent)),
            line("الذاكرة المستعملة", s.resources, resources?.memory?.usedPercent, "%", RouterHealthRules.memory(resources?.memory?.usedPercent)),
            line("التخزين المستعمل", s.resources, resources?.storage?.usedPercent, "%", RouterHealthRules.storage(resources?.storage?.usedPercent)),
            line("الحرارة", s.temperatureC, s.temperatureC.value, "°C", RouterHealthRules.temperature(s.temperatureC.value)),
            line("الجهد", s.voltageV, s.voltageV.value, "V", Level.NEUTRAL),
            line(
                "واجهات مفعّلة غير متصلة", s.interfaces,
                interfaces?.let { if (it.downEnabled == 0) "0" else it.downEnabledNames.joinToString() }, "",
                RouterHealthRules.interfaces(interfaces)
            )
        )
    }

    private fun line(title: String, reading: Reading<*>, value: Any?, unit: String, level: Level): HealthLine =
        if (value != null) HealthLine(title, "$value$unit", level)
        else HealthLine(title, reason(reading.state), Level.NEUTRAL)

    private fun reason(state: ReadState) = when (state) {
        ReadState.UNSUPPORTED_BY_DEVICE, ReadState.AVAILABLE -> "لا يعرضها الجهاز"
        ReadState.UNAVAILABLE_IN_VERSION -> "غير متاحة في هذا الإصدار"
        ReadState.FAILED -> "تعذّرت القراءة"
        ReadState.NOT_TESTED -> "لم تُفحص"
    }
}
