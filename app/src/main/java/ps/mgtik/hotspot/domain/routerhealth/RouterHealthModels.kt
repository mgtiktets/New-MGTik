package ps.mgtik.hotspot.domain.routerhealth

/**
 * حالة كل قراءة منفصلة بصدق (لا قيمة وهمية ولا صفر مضلل):
 * AVAILABLE قيمة فعلية؛ UNSUPPORTED_BY_DEVICE الطلب نجح لكن الجهاز لا يعرض هذه القراءة (لا مستشعر)؛
 * UNAVAILABLE_IN_VERSION الراوتر رفض المسار/الأمر في إصدار RouterOS هذا؛ FAILED تعذّرت القراءة أو كانت القيمة غير معقولة؛
 * NOT_TESTED لم تُقرأ بعد أو لا توجد آلية تحقق موثوقة لها في التطبيق.
 */
enum class ReadState { AVAILABLE, UNSUPPORTED_BY_DEVICE, UNAVAILABLE_IN_VERSION, FAILED, NOT_TESTED }

data class Reading<out T>(val state: ReadState, val value: T? = null, val note: String? = null) {
    val available: Boolean get() = state == ReadState.AVAILABLE && value != null
    companion object {
        fun <T> ok(v: T) = Reading(ReadState.AVAILABLE, v)
        fun <T> unsupported(note: String? = null): Reading<T> = Reading(ReadState.UNSUPPORTED_BY_DEVICE, null, note)
        fun <T> unavailableInVersion(note: String? = null): Reading<T> = Reading(ReadState.UNAVAILABLE_IN_VERSION, null, note)
        fun <T> failed(note: String? = null): Reading<T> = Reading(ReadState.FAILED, null, note)
        fun <T> notTested(note: String? = null): Reading<T> = Reading(ReadState.NOT_TESTED, null, note)
    }
}

data class Capacity(val totalBytes: Long, val freeBytes: Long) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    /** نسبة الاستعمال 0..100؛ null إن كان الإجمالي غير صالح. */
    val usedPercent: Int? get() = if (totalBytes > 0) ((usedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else null
}

data class SystemInfo(
    val version: String?, val architecture: String?, val boardName: String?, val platform: String?,
    val uptime: String?, val uptimeSeconds: Long?, val buildTime: String?
)

data class ResourceInfo(val cpuLoadPercent: Int?, val cpuCount: Int?, val memory: Capacity?, val storage: Capacity?, val badBlocksPercent: Int?)

data class InterfaceSummary(val total: Int, val running: Int, val disabled: Int, val downEnabledNames: List<String>) {
    /** مفعّلة لكن غير متصلة (كابل مفصول أو الطرف الآخر مغلق). */
    val downEnabled: Int get() = downEnabledNames.size
}

data class HardwareInfo(val model: String?, val serial: String?, val firmware: String?, val currentFirmware: String?)

enum class ServiceKey { BRIDGE, DHCP_SERVER, DNS, HOTSPOT, RADIUS }

/** [configured] عدد العناصر المعرَّفة، [active] المفعّلة منها (غير معطّلة وغير invalid). */
data class ServiceState(val configured: Int, val active: Int, val detail: String? = null) {
    val isOn: Boolean get() = active > 0
}

data class RouterHealthSnapshot(
    val readAtMs: Long,
    val system: Reading<SystemInfo>,
    val resources: Reading<ResourceInfo>,
    val temperatureC: Reading<Double>,
    val voltageV: Reading<Double>,
    val interfaces: Reading<InterfaceSummary>,
    val services: Map<ServiceKey, Reading<ServiceState>>,
    val hardware: Reading<HardwareInfo>,
    /** حالة WAN والإنترنت: لا آلية تحقق فعلية في التطبيق بعد ⇒ NOT_TESTED دائماً (لا تخمين). */
    val wan: Reading<Boolean> = Reading.notTested(),
    val internet: Reading<Boolean> = Reading.notTested()
)
