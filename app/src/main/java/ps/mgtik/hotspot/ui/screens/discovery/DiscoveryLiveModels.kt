package ps.mgtik.hotspot.ui.screens.discovery

enum class LiveRunStatus { IDLE, COLLECTING, IDENTIFYING, DONE, PARTIAL, CANCELLED, FAILED, NOT_CONNECTED, ALREADY_RUNNING }

/** حالة جولة الاكتشاف الحقيقية (من NetworkDiscoveryService)، لا محاكاة. */
data class LiveRunUi(
    val status: LiveRunStatus = LiveRunStatus.IDLE,
    val done: Int = 0,
    val total: Int = 0,
    val devices: Int = 0,
    val failedSources: List<String> = emptyList(),
    val reason: String? = null
) {
    val running: Boolean get() = status == LiveRunStatus.COLLECTING || status == LiveRunStatus.IDENTIFYING
}
