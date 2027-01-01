package ps.mgtik.hotspot.domain.model

/**
 * RouterInterface - واجهة شبكة على الراوتر (RouterRepositoryImpl.getInterfaces).
 */
data class RouterInterface(
    val name: String = "",
    val type: String = "",
    val isRunning: Boolean = false,
    val disabled: Boolean = false,
    val macAddress: String = "",
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L
)
