package ps.mgtik.hotspot.data.discovery

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.discovery.run.ScopeFilter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Active IP scan performed by RouterOS itself. Results remain a separate evidence set:
 * a responding IP is not automatically promoted to a durable device identity.
 */
data class ActiveScanHost(
    val address: String,
    val macAddress: String?,
    val responseTime: String?,
    val dnsName: String?,
    val snmpName: String?,
    val netbiosName: String?
)

data class ActiveScanSnapshot(
    val cidr: String,
    val durationSeconds: Int,
    val hosts: List<ActiveScanHost>,
    val completedAtMillis: Long
)

object ActiveNetworkScanPolicy {
    const val MIN_PREFIX = 24
    const val MAX_DURATION_SECONDS = 12
    const val DEFAULT_DURATION_SECONDS = 8

    fun isAllowedCidr(cidr: String): Boolean {
        if (!ScopeFilter.validCidr(cidr)) return false
        val prefix = cidr.substringAfterLast('/').toIntOrNull() ?: return false
        // Bound scan size to at most one /24 (256 addresses); /23 and broader are rejected.
        return prefix in MIN_PREFIX..32
    }

    fun isAllowedDuration(seconds: Int): Boolean = seconds in 5..MAX_DURATION_SECONDS
}

object ActiveNetworkScanParser {
    private fun JsonObject.value(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

    fun parse(cidr: String, rows: List<JsonObject>): List<ActiveScanHost> {
        if (!ActiveNetworkScanPolicy.isAllowedCidr(cidr)) return emptyList()
        val unique = LinkedHashMap<String, ActiveScanHost>()
        rows.forEach { row ->
            val address = row.value("address") ?: row.value("ADDRESS") ?: return@forEach
            if (!ScopeFilter.cidrContains(cidr, address)) return@forEach
            // RouterOS may report its own address without a MAC. Keep it as a responding IP,
            // but never infer a hardware identity from the missing MAC.
            unique.putIfAbsent(
                address,
                ActiveScanHost(
                    address = address,
                    macAddress = row.value("mac-address") ?: row.value("MAC-ADDRESS"),
                    responseTime = row.value("time") ?: row.value("TIME"),
                    dnsName = row.value("dns") ?: row.value("DNS"),
                    snmpName = row.value("snmp") ?: row.value("SNMP"),
                    netbiosName = row.value("netbios") ?: row.value("NETBIOS")
                )
            )
        }
        return unique.values.toList()
    }
}

@Singleton
class ActiveNetworkScanner @Inject constructor(
    private val connectionManager: RouterConnectionManager
) {
    /**
     * RouterOS /tool/ip-scan is supported by RouterOS 6.x and 7.x.
     * Duration is explicitly bounded; cancellation closes the active transport and the
     * router-side command has its own duration ceiling.
     */
    suspend fun scan(
        config: RouterConfig,
        cidr: String,
        durationSeconds: Int = ActiveNetworkScanPolicy.DEFAULT_DURATION_SECONDS
    ): AppResult<ActiveScanSnapshot> {
        val normalized = cidr.trim()
        if (!ActiveNetworkScanPolicy.isAllowedCidr(normalized) ||
            !ActiveNetworkScanPolicy.isAllowedDuration(durationSeconds)
        ) {
            return AppResult.Error(
                ApiError(ApiError.CODE_UNEXPECTED_CLIENT, "invalid or oversized active scan scope")
            )
        }

        return when (val result = connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            api.commandRows(
                "/tool/ip-scan",
                mapOf("address-range" to normalized, "duration" to "${durationSeconds}s")
            )
        }) {
            is AppResult.Success -> AppResult.Success(
                ActiveScanSnapshot(
                    cidr = normalized,
                    durationSeconds = durationSeconds,
                    hosts = ActiveNetworkScanParser.parse(normalized, result.data),
                    completedAtMillis = System.currentTimeMillis()
                )
            )
            is AppResult.Error -> AppResult.Error(result.error)
            is AppResult.Loading -> AppResult.Loading
        }
    }
}
