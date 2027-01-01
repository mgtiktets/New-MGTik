package ps.mgtik.hotspot.data.network

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.quality.PingStats
import javax.inject.Inject

/** قراءة فقط: لا تحتوي أي أمر كتابة. */
class QualitySource @Inject constructor(private val manager: RouterConnectionManager) {
    data class Link(val name: String, val running: Boolean, val rxBps: Long, val txBps: Long)
    data class Sample(val ping: PingStats, val links: List<Link>, val cpu: Int?)

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.content.orEmpty()

    suspend fun read(config: RouterConfig, host: String) = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
        val props = listOf("name", "running", "disabled", "rx-byte", "tx-byte")
        val first = api.print("/interface", props = props).associateBy { it.text("name") }
        val start = System.nanoTime()
        val replies = api.raw("/ping", mapOf("address" to host, "count" to "5"))
        delay(1000)
        val second = api.print("/interface", props = props)
        val seconds = (System.nanoTime() - start) / 1e9
        val links = second.filter { it.text("disabled") != "true" }.map { row ->
            fun rate(key: String): Long {
                val now = row.text(key).toLongOrNull() ?: return 0
                val before = first[row.text("name")]?.text(key)?.toLongOrNull() ?: return 0
                return (maxOf(now - before, 0) * 8 / seconds).toLong()
            }
            Link(row.text("name"), row.text("running") == "true", rate("rx-byte"), rate("tx-byte"))
        }
        val times = replies.distinctBy { it.text("seq") }.mapNotNull { PingStats.millis(it.text("time")) }
        Sample(PingStats.of(5, times), links,
            api.print("/system/resource").firstOrNull()?.text("cpu-load")?.toIntOrNull())
    }
}
