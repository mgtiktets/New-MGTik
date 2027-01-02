package ps.mgtik.hotspot.data.discovery

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.local.dao.NetDeviceDao
import ps.mgtik.hotspot.data.local.dao.NetRegistryDao
import ps.mgtik.hotspot.data.local.entity.NetEventEntity
import ps.mgtik.hotspot.data.local.entity.NetOutageEntity
import ps.mgtik.hotspot.data.local.entity.NetPresenceEntity
import ps.mgtik.hotspot.data.local.entity.NetRegistryEntity
import ps.mgtik.hotspot.data.userman.ReadPriority
import ps.mgtik.hotspot.discovery.core.SourceKind
import ps.mgtik.hotspot.discovery.id.PortProbe
import ps.mgtik.hotspot.discovery.alerts.DiscoveryOpsEvents
import ps.mgtik.hotspot.discovery.monitor.Alert
import ps.mgtik.hotspot.discovery.monitor.MonitorPolicy
import ps.mgtik.hotspot.discovery.monitor.Observation
import ps.mgtik.hotspot.discovery.monitor.PresenceEvent
import ps.mgtik.hotspot.discovery.monitor.PresenceRecord
import ps.mgtik.hotspot.discovery.monitor.PresenceState
import ps.mgtik.hotspot.discovery.monitor.PresenceTracker
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * مراقبة حضور الأجهزة المسجَّلة. **خفيفة بالتصميم:**
 *  - لا اتصال ولا Polling موازٍ: تقرأ جداول الراوتر الثلاثة (ARP/Bridge Host/Neighbor) عبر [NetworkDeviceSource] والمنسّق المشترك
 *    (TTL 15–60 ث، دمج الطلبات، أولوية خلفية) ⇒ ≤ 3 طلبات/دقيقة مهما كثرت الأجهزة. عقود DHCP **لا** تُعدّ دليل حضور (تبقى «bound» بعد المغادرة).
 *  - لا فحص لكل جهاز في كل دورة: التأكيد النشط (اتصال TCP بمنفذ إدارة معروف) فقط للمشتبه بهم.
 *  - لا حالة اتصال خاصة: عند أي حالة غير CONNECTED تُعلَّق المراقبة (لا غياب يُحسب) وبعد العودة تُتجاهل أول عيّنتين غائبتين.
 *  - تغيّر IP لا يغيّر الهوية (المفتاح MAC) ويُسجَّل حدثاً.
 * المراقبة تعمل ما دامت العملية حيّة: داخل [ps.mgtik.hotspot.data.notification.ConnectionMonitorService] (الاتصال الدائم) أو أثناء فتح التطبيق.
 * بلا أيّهما لا مراقبة (قيد نظام Android)، ولا يُدّعى غير ذلك.
 */
@Singleton
class DeviceMonitorService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val source: NetworkDeviceSource,
    private val registry: NetRegistryDao,
    private val devices: NetDeviceDao,
    private val router: IRouterStateManager,
    private val notifier: INotificationPublisher,
    private val settings: DiscoverySettingsStore,
    private val discovery: NetworkDiscoveryService,
    private val reporter: DiscoveryReporter
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private val tickLock = Mutex()
    @Volatile private var gapPending = true
    private val intervalMs: Long get() = settings.current.monitorIntervalSec * 1000L
    private val prober = PortProbe()

    /** يبدأ الحلقة إن لم تكن تعمل (آمن للاستدعاء المتكرر من أكثر من مكان). */
    @Synchronized fun ensureStarted() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                val next = try { tick() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { intervalMs }
                delay(next)
            }
        }
    }

    @Synchronized fun stop() { loop?.cancel(); loop = null }

    private fun policyFor(r: NetRegistryEntity): MonitorPolicy = settings.current.monitorPolicy(r.critical)

    /** دورة واحدة. يعيد مهلة الدورة التالية (أطول حين لا شيء يُراقَب). */
    suspend fun tick(now: Long = System.currentTimeMillis()): Long {
        if (!tickLock.tryLock()) return intervalMs
        try {
            val st = router.status.value
            if (st.state != RouterConnectionState.CONNECTED) { gapPending = true; return intervalMs }
            val config = st.config; val routerId = source.routerIdOf(config)
            maybeScheduledDiscovery(routerId, now)
            val monitored = registry.registeredOf(routerId).filter { it.monitored }
            if (monitored.isEmpty()) return if (settings.current.discoveryEveryMin > 0) intervalMs.coerceAtLeast(IDLE_INTERVAL_MS) else IDLE_INTERVAL_MS

            val col = (source.collect(config, setOf(SourceKind.ARP, SourceKind.BRIDGE_HOST, SourceKind.NEIGHBOR), force = false, priority = ReadPriority.BACKGROUND) as? AppResult.Success)?.data
            if (col == null) { gapPending = true; return intervalMs }
            val afterGap = gapPending; gapPending = false

            val presentMacs = HashMap<String, String?>() // MAC → IP
            for (rec in col!!.records) {
                val mac = rec.mac ?: continue
                if (rec.source == SourceKind.ARP && (rec.active == false || rec.extra["dynamic"] == "false")) continue // incomplete or static ARP is not live presence
                if (rec.source == SourceKind.BRIDGE_HOST && rec.extra["dynamic"] == "false") continue // static FDB entry is not live presence
                if (presentMacs[mac] == null) presentMacs[mac] = rec.ip else if (rec.ip != null && rec.source == SourceKind.ARP) presentMacs[mac] = rec.ip
            }
            val states = registry.presenceOf(routerId).associateBy { it.deviceKey }
            val out = ArrayList<NetPresenceEntity>()
            for (r in monitored) {
                val device = devices.device(r.deviceKey)
                val seenSources = device?.sources?.split(",")?.toSet().orEmpty()
                val coreSources = setOf(SourceKind.ARP, SourceKind.BRIDGE_HOST).filter { it.name in seenSources }
                val requiredSources = if (coreSources.isNotEmpty()) coreSources else listOf(SourceKind.NEIGHBOR).filter { it.name in seenSources }
                // Absence is counted only from a fresh successful read of every source
                // that previously contributed evidence for this device. A cached snapshot
                // is the same observation, not a new independent miss.
                if (requiredSources.isEmpty() || requiredSources.any { sourceKind ->
                        val outcome = col.outcomes[sourceKind]
                        outcome?.ok != true || outcome.fromCache || outcome.readAtMillis == null
                    }) {
                    gapPending = true
                    continue
                }
                val mac = r.deviceKey.substringAfter('|')
                val prev = states[r.deviceKey]?.toRecord(r.deviceKey)
                val ports = r.mgmtPorts.split(",").mapNotNull { it.toIntOrNull() }
                var present = presentMacs.containsKey(mac); var ip = presentMacs[mac] ?: prev?.lastIp
                if (!present && PresenceTracker.needsActiveProbe(prev, ports.isNotEmpty() && ip != null)) {
                    // تأكيد نشط خفيف قبل احتساب الغياب: لا يُفحص إلا المشتبه به وبمنفذ إدارة معروف
                    if (withContext(Dispatchers.IO) { prober.reachable(ip!!, ports) }) present = true
                }
                val res = PresenceTracker.step(prev, Observation(r.deviceKey, present, ip, ports.isNotEmpty() && ip != null), true, afterGap, now, policyFor(r))
                out += res.record.toEntity(now)
                handle(r, prev, res.record, res.events, res.alerts, routerId, now)
            }
            registry.upsertPresence(out)
            registry.pruneOutages(now - settings.current.retentionDays * 86_400_000L)
        } finally { tickLock.unlock() }
        return intervalMs
    }

    /**
     * اكتشاف دوري اختياري (الإعدادات: يدوي/كل 15 د…): يكشف الأجهزة الجديدة وتغيّر الهوية. خفيف: قراءة الراوتر مخزَّنة،
     * والتعرف يقتصر على ما لم يُعرَّف حديثاً (تهدئة 6 ساعات)؛ ولا يعمل إن كانت جولة أخرى جارية أو الراوتر غير متصل.
     */
    private suspend fun maybeScheduledDiscovery(routerId: String, now: Long) {
        val every = settings.current.discoveryEveryMin
        if (every <= 0) return
        // حدّ التكرار يُطبَّق على آخر محاولة، لا آخر نجاح فقط؛ وإلا فإن الفشل
        // المتكرر يعيد تشغيل الاكتشاف كل نبضة مراقبة (قد تكون كل 30–60 ثانية).
        val lastAttempt = devices.runsOf(routerId, 1).firstOrNull()?.startedAt ?: 0L
        if (now - lastAttempt < every * 60_000L) return
        try { discovery.run(DiscoveryOptions()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* يُعاد عند الموعد التالي */ }
    }

    private suspend fun displayName(r: NetRegistryEntity): String {
        r.displayName?.takeIf { it.isNotBlank() }?.let { return it }
        val d = devices.device(r.deviceKey)
        return d?.userName ?: d?.neighborIdentity ?: d?.dhcpHostname ?: d?.model ?: d?.primaryIp ?: r.deviceKey.substringAfter('|')
    }

    private fun fmt(t: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t))
    private fun dur(ms: Long): String { val m = ms / 60_000; return if (m < 60) context.getString(R.string.nd_dur_min, m.coerceAtLeast(1)) else context.getString(R.string.nd_dur_hm, m / 60, m % 60) }

    private suspend fun handle(r: NetRegistryEntity, prev: PresenceRecord?, now: PresenceRecord, events: List<PresenceEvent>, alerts: List<Alert>, routerId: String, at: Long) {
        // تغيّر IP: الهوية ثابتة (MAC)، يُحدَّث العنوان ويُسجَّل حدث
        if (prev?.lastIp != null && now.lastIp != null && prev.lastIp != now.lastIp && now.state == PresenceState.ONLINE) {
            devices.device(r.deviceKey)?.let { devices.upsertDevices(listOf(it.copy(primaryIp = now.lastIp, lastSeen = at, updatedAt = at))) }
            if (!devices.hasRecentTransition(r.deviceKey, "IP_CHANGED", prev.lastIp, now.lastIp, at - TRANSITION_DEDUP_WINDOW_MS)) {
                devices.insertEvents(listOf(NetEventEntity(routerId = routerId, deviceKey = r.deviceKey, type = "IP_CHANGED", field = null, fromValue = prev.lastIp, toValue = now.lastIp, at = at)))
            }
        }
        for (e in events) when (e) {
            is PresenceEvent.WentOffline -> {
                val existing = registry.openOutage(r.deviceKey)
                val alerted = alerts.any { it is Alert.DeviceOffline }
                if (existing == null) {
                    registry.insertOutage(NetOutageEntity(deviceKey = r.deviceKey, routerId = routerId, startedAt = e.since, detectedAt = e.detectedAt, endedAt = null, lastIp = e.lastIp, alerted = alerted))
                } else if (alerted && !existing.alerted) {
                    // استكمال علم التنبيه إذا انقطعت العملية بعد إنشاء سجل الانقطاع.
                    registry.updateOutage(existing.copy(alerted = true))
                }
            }
            is PresenceEvent.CameBack -> registry.openOutage(r.deviceKey)?.let { registry.updateOutage(it.copy(endedAt = e.backAt)) }
            is PresenceEvent.BecameUnstable -> if (!devices.hasRecentEvent(r.deviceKey, "BECAME_UNSTABLE", at - UNSTABLE_EVENT_DEDUP_WINDOW_MS)) {
                devices.insertEvents(listOf(NetEventEntity(routerId = routerId, deviceKey = r.deviceKey, type = "BECAME_UNSTABLE", field = null, fromValue = null, toValue = e.transitions.toString(), at = at)))
            }
        }
        for (a in alerts) reporter.log(when (a) {
            is Alert.DeviceOffline -> DiscoveryOpsEvents.offline(at, r.deviceKey, a.lastSeenAt, a.lastIp)
            is Alert.DeviceBack -> DiscoveryOpsEvents.back(at, r.deviceKey, at - a.outageMs, a.ip)
            is Alert.DeviceUnstable -> DiscoveryOpsEvents.unstable(at, r.deviceKey, a.transitions)
        })
        if (alerts.isEmpty()) return
        val name = displayName(r)
        for (a in alerts) notifier.publish(when (a) {
            is Alert.DeviceOffline -> AppEvent(
                title = context.getString(R.string.nd_notif_offline_title, name),
                message = context.getString(R.string.nd_notif_offline_msg, a.lastIp ?: "—", fmt(a.lastSeenAt)),
                level = if (r.critical) NotificationLevel.ERROR else NotificationLevel.WARNING, source = NotificationSource.ROUTEROS,
                targetType = ps.mgtik.hotspot.domain.model.NotificationTarget.NETWORK_DEVICE, targetId = r.deviceKey, dedupKey = "netdev:off:${r.deviceKey}:${a.lastSeenAt}"
            )
            is Alert.DeviceBack -> AppEvent(
                title = context.getString(R.string.nd_notif_back_title, name),
                message = context.getString(R.string.nd_notif_back_msg, a.ip ?: "—", dur(a.outageMs)),
                level = NotificationLevel.SUCCESS, source = NotificationSource.ROUTEROS,
                targetType = ps.mgtik.hotspot.domain.model.NotificationTarget.NETWORK_DEVICE, targetId = r.deviceKey, dedupKey = "netdev:back:${r.deviceKey}:${at - a.outageMs}"
            )
            is Alert.DeviceUnstable -> AppEvent(
                title = context.getString(R.string.nd_notif_unstable_title, name),
                message = context.getString(R.string.nd_notif_unstable_msg, a.transitions),
                level = NotificationLevel.WARNING, source = NotificationSource.ROUTEROS,
                targetType = ps.mgtik.hotspot.domain.model.NotificationTarget.NETWORK_DEVICE, targetId = r.deviceKey, dedupKey = "netdev:unstable:${r.deviceKey}:${at / 3_600_000}"
            )
        })
    }

    companion object {
        const val IDLE_INTERVAL_MS = 5 * 60_000L
        private const val TRANSITION_DEDUP_WINDOW_MS = 10 * 60_000L
        private const val UNSTABLE_EVENT_DEDUP_WINDOW_MS = 30 * 60_000L
        const val OUTAGE_RETENTION_MS = 180L * 24 * 3_600_000
    }
}

internal fun NetPresenceEntity.toRecord(key: String) = PresenceRecord(
    key, runCatching { PresenceState.valueOf(state) }.getOrDefault(PresenceState.UNKNOWN), lastSeen, lastIp, misses, offlineSince, offlineAlertSent, lastOfflineAlertAt,
    transitions.split(",").mapNotNull { it.toLongOrNull() }, unstableAlerted, ignoreTicks
)

internal fun PresenceRecord.toEntity(now: Long) = NetPresenceEntity(
    key, state.name, lastSeenAt, lastIp, consecutiveMisses, offlineSince, offlineAlertSent, lastOfflineAlertAt, transitions.joinToString(","), unstableAlerted, ignoreTicks, now
)
