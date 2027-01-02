package ps.mgtik.hotspot.data.network

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.network.HealthSample
import ps.mgtik.hotspot.domain.network.RadiusCounters
import ps.mgtik.hotspot.domain.network.ServiceAlerts
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.domain.repository.ISettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

/** فحص دوري اختياري يعمل من [ps.mgtik.hotspot.ops.work.OpsAlertWorker]. ينشر إشعاراً فقط حين تتغير قائمة المشاكل. */
@Singleton
class NetworkServicesMonitor @Inject constructor(
    @ApplicationContext context: Context,
    private val source: NetworkServicesSource,
    private val settings: ISettingsRepository,
    private val publisher: INotificationPublisher
) {
    private val prefs = context.getSharedPreferences("net_services", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("monitor", false)
        set(value) { prefs.edit().putBoolean("monitor", value).apply() }

    suspend fun check() {
        if (!enabled) return
        val config = withTimeoutOrNull(10_000) { settings.getRouterConfig().firstOrNull() } ?: return
        if (config.host.isBlank()) return
        // فشل الاتصال نفسه يتكفل به تنبيه انقطاع الراوتر المركزي
        val data = (source.read(config, force = true) as? AppResult.Success)?.data ?: return
        val health = source.health(config)
        // لا نخلط خط الأساس بين منفذين أو جهازين مختلفين خلف عنوان الاتصال نفسه.
        val target = ServiceAlerts.targetIdentity(config.host, config.apiPort, data.routerId)
        val sameTarget = prefs.getString("target", null) == target
        val previous = if (sameTarget) loadHealth() else null
        val states = if (sameTarget) prefs.getStringSet("states", emptySet()).orEmpty()
            .associate { it.substringBefore('=') to it.substringAfter('=') } else emptyMap()
        val alerts = ServiceAlerts.evaluate(data.report, ServiceAlerts.capacity(data.tables), health, previous, states)
        val signature = ServiceAlerts.notificationSignature(alerts)
        if (alerts.isNotEmpty() && (!sameTarget || signature != prefs.getString("signature", ""))) {
            publisher.publish(AppEvent(
                title = "خدمات الشبكة تحتاج انتباهك",
                message = alerts.take(5).joinToString("\n"),
                level = NotificationLevel.WARNING,
                source = NotificationSource.ROUTEROS,
                targetType = NotificationTarget.NETWORK_SERVICES,
                dedupKey = "NET-SERVICES"
            ))
        }
        val edit = prefs.edit()
            .putString("target", target)
            .putString("signature", signature)
            .putStringSet("states", data.report.statuses.values.map { "${it.service.name}=${it.state.name}" }.toSet())
        // لا نمسح عدادات RADIUS السابقة بعينة فشل/غير مدعومة.
        val radiusBaseline = ServiceAlerts.radiusBaseline(previous, health)
        edit.putStringSet("radius", radiusBaseline.map {
            "${it.server}|${it.requests}|${it.rejects}|${it.timeouts}"
        }.toSet())
        edit.apply()
    }

    private fun loadHealth() = HealthSample(radius = prefs.getStringSet("radius", emptySet()).orEmpty().mapNotNull {
        val p = it.split('|')
        if (p.size != 4) null else RadiusCounters(p[0], p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0, p[3].toLongOrNull() ?: 0)
    })
}
