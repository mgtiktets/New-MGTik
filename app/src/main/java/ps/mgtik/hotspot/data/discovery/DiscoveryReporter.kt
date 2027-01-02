package ps.mgtik.hotspot.data.discovery

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.discovery.alerts.AlertPolicy
import ps.mgtik.hotspot.discovery.alerts.DeviceAlertType
import ps.mgtik.hotspot.discovery.core.MergedDevice
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.core.OpsRecorder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * نقطة واحدة لإبلاغ ما تكتشفه الوحدة: Smart Logs عبر [OpsRecorder] الموجود، والإشعارات عبر [INotificationPublisher] الموجود.
 * لا نظام سجلات/إشعارات موازٍ. التنبيهات الاختيارية تمر على [AlertPolicy] (استثناءات + بدء أساس الجولة الأولى + إعدادات الأنواع).
 */
@Singleton
class DiscoveryReporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ops: OpsRecorder,
    private val notifier: INotificationPublisher,
    private val settings: DiscoverySettingsStore
) {
    fun log(e: OpsEvent) = ops.record(e)

    fun nameOf(d: MergedDevice): String = d.neighborIdentity ?: d.dhcpHostname ?: d.primaryIp ?: d.mac

    private suspend fun alert(type: DeviceAlertType, mac: String, baseline: Boolean, event: AppEvent) {
        if (AlertPolicy.allowed(type, mac, settings.current, baseline)) notifier.publish(event)
    }

    suspend fun newDevice(d: MergedDevice, baseline: Boolean) = alert(DeviceAlertType.NEW_DEVICE, d.mac, baseline, AppEvent(
        title = context.getString(R.string.nd_notif_new_title, nameOf(d)), message = context.getString(R.string.nd_notif_new_msg, d.primaryIp ?: "—", d.mac),
        level = NotificationLevel.INFO, source = NotificationSource.ROUTEROS, targetType = NotificationTarget.NETWORK_DEVICE, targetId = d.key, dedupKey = "netdev:new:${d.key}"
    ))

    suspend fun unknownDevice(d: MergedDevice, baseline: Boolean) = alert(DeviceAlertType.UNKNOWN_DEVICE, d.mac, baseline, AppEvent(
        title = context.getString(R.string.nd_notif_unknown_title), message = context.getString(R.string.nd_notif_unknown_msg, d.primaryIp ?: "—", d.mac),
        level = NotificationLevel.WARNING, source = NotificationSource.ROUTEROS, targetType = NotificationTarget.NETWORK_DEVICE, targetId = d.key, dedupKey = "netdev:unknown:${d.key}"
    ))

    suspend fun identityChanged(d: MergedDevice, field: String?, from: String?, to: String?, at: Long) = alert(DeviceAlertType.IDENTITY_CHANGED, d.mac, false, AppEvent(
        title = context.getString(R.string.nd_notif_identity_title, nameOf(d)), message = context.getString(R.string.nd_notif_identity_msg, field ?: "—", from ?: "—", to ?: "—"),
        level = NotificationLevel.WARNING, source = NotificationSource.ROUTEROS, targetType = NotificationTarget.NETWORK_DEVICE, targetId = d.key, dedupKey = "netdev:identity:${d.key}:$field:$to"
    ))

    suspend fun externalMonitoringEvent(deviceKey: String, provider: String, state: String, eventKey: String, at: Long) {
        val isUp = state == "UP"
        val severity = if (isUp) OpsSeverity.INFO else OpsSeverity.ERROR
        ops.record(OpsEvent(
            timestampMs = at, source = OpsSource.APP, kind = OpsKind.EVENT, severity = severity,
            status = if (isUp) OpsStatus.SUCCESS else OpsStatus.FAILED,
            correlationId = "external-monitor:$eventKey", operation = "nd.external.state",
            module = "discovery", target = deviceKey, transport = provider,
            errorMessage = "External monitoring reported $state"
        ))
        notifier.publish(AppEvent(
            title = if (isUp) "عودة جهاز حسب المراقبة الخارجية" else "تنبيه مراقبة خارجية: الجهاز متوقف",
            message = "المصدر: $provider · الحالة: $state",
            level = if (isUp) NotificationLevel.INFO else NotificationLevel.ERROR,
            source = NotificationSource.APP, targetType = NotificationTarget.NETWORK_DEVICE,
            targetId = deviceKey, dedupKey = "nd:external:$eventKey"
        ))
    }

    suspend fun conflict(d: MergedDevice) = alert(DeviceAlertType.CONFLICT, d.mac, false, AppEvent(
        title = context.getString(R.string.nd_notif_conflict_title, nameOf(d)), message = context.getString(R.string.nd_notif_conflict_msg),
        level = NotificationLevel.WARNING, source = NotificationSource.ROUTEROS, targetType = NotificationTarget.NETWORK_DEVICE, targetId = d.key, dedupKey = "netdev:conflict:${d.key}"
    ))
}
