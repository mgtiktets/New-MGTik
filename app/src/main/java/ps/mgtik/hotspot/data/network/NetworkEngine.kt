package ps.mgtik.hotspot.data.network

import ps.mgtik.hotspot.domain.network.SpeedTestMath
import ps.mgtik.hotspot.domain.network.SiteResult
import ps.mgtik.hotspot.domain.network.IspIdentity
import ps.mgtik.hotspot.ops.core.OpsRecorder
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.notification.SystemNotifier
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.network.SpeedMath
import ps.mgtik.hotspot.domain.network.IfRate
import ps.mgtik.hotspot.domain.network.IfRole
import ps.mgtik.hotspot.domain.network.LanAnalyzer
import ps.mgtik.hotspot.domain.network.LanSnapshot
import ps.mgtik.hotspot.domain.network.MonitorState
import ps.mgtik.hotspot.domain.network.NetAdvisor
import ps.mgtik.hotspot.domain.network.NetAnalyzer
import ps.mgtik.hotspot.domain.network.NetEventKind
import ps.mgtik.hotspot.domain.network.NetMonitor
import ps.mgtik.hotspot.domain.network.NetSafety
import ps.mgtik.hotspot.domain.network.NetSnapshot
import ps.mgtik.hotspot.domain.network.WanPlanner
import ps.mgtik.hotspot.domain.network.WanState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class EngineState(
    val host: String = "",
    val monitor: MonitorState = MonitorState(),
    val lan: LanSnapshot? = null,
    /** Last LAN read failed or was partial; cached data must not appear current. */
    val lanStale: Boolean = false,
    val rates: Map<String, List<IfRate>> = emptyMap(),
    val loading: Boolean = true,
    /** آخر قراءة فشلت: ما يُعرض قديم. */
    val stale: Boolean = false,
    val error: String? = null
)

/**
 * محرك واحد للمراقبة تتشاركه الشاشة والخدمة الدائمة: لا قراءات مكررة. الأحداث تُحفظ محلياً، وتنبيهات المزودين تظهر
 * كإشعار نظام محلي فقط (لا تمر بمركز الإشعارات لأنه يُزامن مع Firestore).
 */
data class SpeedResult(val mbps: Double, val wan: String?, val uploadMbps: Double? = null, val latencyMs: Long? = null)

data class WanCheckState(
    val host: String = "",
    val running: Boolean = false,
    val publicIp: String? = null,
    val publicIpRead: Boolean = false,
    val dns: DnsResult? = null,
    val speed: SpeedResult? = null,
    val speedFailed: Boolean = false,
    val speedRunning: Boolean = false,
    /** عنوان الاتصال ليس عنوان LAN للراوتر، فلا يُفحص DNS. */
    val dnsSkipped: Boolean = false
)

data class ProviderCheck(
    val identity: IspIdentity? = null,
    val sites: List<SiteResult> = emptyList(),
    val checking: Boolean = false,
    val checkedAtMs: Long? = null
)

data class ProvidersState(
    val host: String = "",
    val byWan: Map<String, ProviderCheck> = emptyMap(),
    /** هوية المسار الذي يخرج منه الهاتف. */
    val phonePath: IspIdentity? = null,
    val identityLoading: Boolean = false,
    val identityFailed: Boolean = false
)

@Singleton
class NetworkEngine @Inject constructor(
    private val source: NetworkCenterSource,
    private val router: IRouterStateManager,
    private val notifier: SystemNotifier,
    database: MgtikNetworkDatabase,
    private val diagnostics: WanDiagnostics,
    private val ops: OpsRecorder,
    @ApplicationContext private val context: Context
) {
    private val dao = database.dao()
    private val prefs = context.getSharedPreferences("network_center", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    /** آخر دورة مراقبة في هذه العملية (0 = لم تعمل منذ تشغيل التطبيق). يقرؤها مركز المهام. */
    @Volatile var lastCycleMs = 0L
        private set
    private var lastLanMs = 0L
    private val lastAutoMs = HashMap<String, Long>()

    var backgroundEnabled: Boolean
        get() = prefs.getBoolean("background", false)
        set(value) = prefs.edit().putBoolean("background", value).apply()

    /** الإصلاح التلقائي: استبعاد مزود منقطع من مستخدمي Hotspot وإعادته عند تعافيه. مغلق افتراضياً. */
    var autoHeal: Boolean
        get() = prefs.getBoolean("auto_heal", false)
        set(value) = prefs.edit().putBoolean("auto_heal", value).apply()

    /** نقطة واحدة لكل حدث: سجل الوحدة، ثم ما يهم منه إلى مركز العمليات. */
    private suspend fun store(events: List<NetEventEntity>) {
        dao.addEvents(events)
        events.mapNotNull(NetworkOpsMapper::toOps).forEach(ops::record)
    }

    /** إجراء نفّذه المستخدم على الراوتر من المركز (Hotspot/منفذ/توزيع). */
    fun recordOpsAction(subject: String, what: String, success: Boolean) =
        ops.record(NetworkOpsMapper.action(router.status.value.config.host, subject, what, success, System.currentTimeMillis()))

    fun events() = dao.events(router.status.value.config.host)

    fun savedDevices(host: String) = dao.deviceFlow(host)

    private val _aliasVersion = MutableStateFlow(0)
    /** يتغير عند كل تعديل اسم، ليعاد بناء قائمة الأجهزة. */
    val aliasVersion: StateFlow<Int> = _aliasVersion.asStateFlow()

    fun aliases(host: String): Map<String, String> {
        val prefix = "alias|$host|"
        return prefs.all.entries.filter { it.key.startsWith(prefix) }
            .mapNotNull { e -> (e.value as? String)?.let { e.key.removePrefix(prefix) to it } }.toMap()
    }

    /** اسم محلي داخل التطبيق فقط؛ لا يُكتب على الراوتر. الفارغ يحذفه. */
    fun setAlias(mac: String, alias: String) {
        val key = "alias|${router.status.value.config.host}|${mac.uppercase()}"
        prefs.edit().apply { if (alias.isBlank()) remove(key) else putString(key, alias.trim().take(40)) }.apply()
        _aliasVersion.update { it + 1 }
    }

    /** يحذف الجهاز من الحفظ المحلي فقط. */
    suspend fun forgetDevice(mac: String) {
        dao.forgetDevice(router.status.value.config.host, mac)
        setAlias(mac, "")
    }

    suspend fun recordLanAction(subject: String, op: String) {
        val host = router.status.value.config.host
        store(listOf(NetEventEntity(host = host, atMs = System.currentTimeMillis(), kind = LAN_ACTION, subject = subject, state = op, value = 0)))
    }

    private var lastIpMs = 0L
    private val _checks = MutableStateFlow(WanCheckState())
    val checks: StateFlow<WanCheckState> = _checks.asStateFlow()

    private suspend fun record(kind: String, subject: String, state: String?, value: Long) {
        val host = router.status.value.config.host
        store(listOf(NetEventEntity(host = host, atMs = System.currentTimeMillis(), kind = kind, subject = subject, state = state, value = value)))
    }

    /** يقرأ العنوان العام ويسجل حدثاً عند تغيره. */
    suspend fun refreshPublicAddress(config: RouterConfig) {
        lastIpMs = System.currentTimeMillis()
        val ip = source.publicAddress(config)
        _checks.update { it.copy(host = config.host, publicIp = ip, publicIpRead = true) }
        if (ip == null) return
        val key = "public_ip|${config.host}"
        val old = prefs.getString(key, null)
        if (old != null && old != ip) record(EXT_IP, ip, old, 0)
        prefs.edit().putString(key, ip).apply()
    }

    suspend fun checkDns() {
        val config = router.status.value.config
        if (config.host.isBlank()) return
        val snapshot = _state.value.monitor.last
        if (snapshot == null || !NetSafety.isLanAddress(snapshot, config.host)) {
            _checks.update { it.copy(dns = null, dnsSkipped = true) }
            refreshPublicAddress(config)
            return
        }
        _checks.update { it.copy(running = true, dnsSkipped = false) }
        try {
            val result = diagnostics.dns(config.host)
            _checks.update { it.copy(dns = result) }
            if (!result.answered) record(DNS_FAIL, config.host, result.rcode?.toString(), result.millis)
            refreshPublicAddress(config)
        } finally {
            _checks.update { it.copy(running = false) }
        }
    }

    private var topology: Pair<String, NetSnapshot>? = null

    /**
     * أي الواجهات منافذ مزودين، للعرض فقط: قراءة دون ping أو أحداث أو إصلاح تلقائي، ولا تمس حالة المراقبة.
     * تُعاد كل 5 دقائق، وتُستعمل لقطة المراقبة إن كانت أحدث.
     */
    suspend fun wanTopology(config: RouterConfig): NetSnapshot? {
        val now = System.currentTimeMillis()
        _state.value.takeIf { it.host == config.host }?.monitor?.last?.takeIf { now - it.atMs < TOPOLOGY_AGE_MS }?.let { return it }
        val cached = topology?.takeIf { it.first == config.host }?.second
        if (cached != null && now - cached.atMs < TOPOLOGY_AGE_MS) return cached
        val read = source.read(config) as? AppResult.Success ?: return cached
        return NetAnalyzer.analyze(read.data, config.host, now, overrides(config.host)).also { topology = config.host to it }
    }

    private val _providers = MutableStateFlow(ProvidersState())
    val providers: StateFlow<ProvidersState> = _providers.asStateFlow()

    suspend fun refreshIdentity() {
        if (_providers.value.identityLoading) return
        _providers.update { it.copy(identityLoading = true, identityFailed = false) }
        try {
            val found = diagnostics.identity()
            _providers.update { it.copy(phonePath = found, identityFailed = found == null) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _providers.update { it.copy(identityFailed = true) }
        } finally {
            _providers.update { it.copy(identityLoading = false) }
        }
    }

    /** يفحص المواقع الرئيسية عبر مزود واحد. فحص واحد في كل مرة رفقاً بموارد الراوتر. */
    suspend fun checkProvider(iface: String) {
        val config = router.status.value.config
        val snapshot = _state.value.monitor.last ?: return
        val wan = snapshot.wans.firstOrNull { it.iface == iface } ?: return
        if (config.host.isBlank() || _providers.value.byWan.values.any { it.checking }) return
        if (_providers.value.host != config.host) _providers.value = ProvidersState(host = config.host)
        fun edit(change: (ProviderCheck) -> ProviderCheck) =
            _providers.update { current ->
                if (current.host != config.host) current
                else current.copy(byWan = current.byWan + (iface to change(current.byWan[iface] ?: ProviderCheck())))
            }
        edit { it.copy(identity = null, sites = emptyList(), checkedAtMs = null, checking = true) }
        try {
            // الهوية لكل مزود ممكنة فقط إن كان على واجهته عنوان عام (لا خلف مودم أو CGNAT)
            snapshot.raw.addresses.filter { it["interface"] == iface }
                .mapNotNull { it["address"]?.substringBefore('/') }
                .firstOrNull(SpeedTestMath::isPublicIpv4)
                ?.let { ip -> diagnostics.identity(ip)?.let { found -> edit { it.copy(identity = found) } } }
            for (site in SpeedTestMath.SITES) {
                val ip = diagnostics.resolve(site.host)
                val result = if (ip == null) SiteResult(site.name, 0, 0, null)
                else source.siteCheck(config, wan, site.name, ip)
                edit { it.copy(sites = it.sites + result) }
            }
            edit { it.copy(checkedAtMs = System.currentTimeMillis()) }
        } finally {
            edit { it.copy(checking = false) }
        }
    }

    /**
     * الاختبار العام يعمل دون تغيير الواجهات. عند تمرير iface ينفذ اختباراً مستقلاً:
     * يعطل واجهات WAN الأخرى مؤقتاً، ثم يعيد كل واجهة إلى حالتها الأصلية في finally.
     */
    suspend fun speedTest(iface: String? = null) {
        val config = router.status.value.config
        if (config.host.isBlank() || _checks.value.speedRunning) return
        _checks.update { it.copy(running = true, speedRunning = true, speed = null, speedFailed = false) }
        val restore = linkedMapOf<String, Triple<String, Boolean, String?>>()
        try {
            if (iface != null) {
                val read = source.read(config, force = true)
                if (read !is AppResult.Success) {
                    _checks.update { it.copy(speedFailed = true) }
                    return
                }
                val snapshot = NetAnalyzer.analyze(read.data, config.host, System.currentTimeMillis(), overrides(config.host))
                val target = snapshot.interfaces.firstOrNull { it.name == iface }
                val others = snapshot.wans.filter { it.iface != iface }
                if (snapshot.wans.none { it.iface == iface } || target == null || target.disabled || !target.running ||
                    snapshot.managementInterfaces.isEmpty() || others.any { it.iface in snapshot.managementInterfaces }) {
                    _checks.update { it.copy(speedFailed = true) }
                    return
                }
                for (wan in others) {
                    val other = snapshot.interfaces.firstOrNull { it.name == wan.iface }
                    if (other == null) {
                        _checks.update { it.copy(speedFailed = true) }
                        return
                    }
                    val watchdog = if (other.disabled) null else {
                        when (val armed = source.armWanRestore(config, other.id, timeoutMinutes = WAN_RESTORE_WATCHDOG_MINUTES)) {
                            is AppResult.Success -> armed.data
                            else -> {
                                _checks.update { it.copy(speedFailed = true) }
                                return
                            }
                        }
                    }
                    restore[other.name] = Triple(other.id, other.disabled, watchdog)
                    if (!other.disabled && source.setDisabled(config, "/interface", other.id, true) !is AppResult.Success) {
                        _checks.update { it.copy(speedFailed = true) }
                        return
                    }
                }
                val verify = source.read(config, force = true)
                val rows = (verify as? AppResult.Success)?.data?.interfaces.orEmpty()
                if (others.any { wan ->
                    rows.firstOrNull { it["name"] == wan.iface }?.get("disabled") !in listOf("true", "yes")
                }) {
                    _checks.update { it.copy(speedFailed = true) }
                    return
                }
            }

            val latency = diagnostics.latency()
            val before = source.rxBytes(config)
            val download = diagnostics.download()
            if (download == null) {
                _checks.update { it.copy(speedFailed = true) }
                return
            }
            delay(1_500)
            val after = source.rxBytes(config)
            val measuredWan = if (iface != null) {
                if (before != null && after != null && iface in before && iface in after &&
                    after.getValue(iface) > before.getValue(iface)) iface else null
            } else {
                val onlyWan = _state.value.monitor.last?.wans?.singleOrNull()?.iface
                onlyWan?.takeIf { before != null && after != null && it in before && it in after }
            }
            if (iface != null && measuredWan == null) {
                _checks.update { it.copy(speedFailed = true) }
                return
            }
            val mbps = SpeedMath.mbps(download.bytes, download.millis)
            val up = diagnostics.upload()
            val upload = up?.let { SpeedMath.mbps(it.bytes, it.millis) }
            _checks.update { it.copy(speed = SpeedResult(mbps, measuredWan, upload, latency)) }
            record(SPEED_TEST, measuredWan ?: "?", null, (mbps * 1000).toLong())
            refreshIdentity()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _checks.update { it.copy(speedFailed = true) }
        } finally {
            withContext(NonCancellable) {
                var restoreFailed = false
                for ((interfaceName, saved) in restore.entries.toList().asReversed()) {
                    val (id, wasDisabled, watchdog) = saved
                    val result = runCatching { source.setDisabled(config, "/interface", id, wasDisabled) }.getOrNull()
                    if (result !is AppResult.Success) {
                        // لا نحذف حارس RouterOS عند فشل أمر الاستعادة.
                        restoreFailed = true
                        continue
                    }
                    val verify = runCatching { source.read(config, force = true) }.getOrNull()
                    val disabledText = (verify as? AppResult.Success)?.data?.interfaces
                        ?.firstOrNull { it["name"] == interfaceName }?.get("disabled")
                    val actualDisabled = when (disabledText) {
                        "true", "yes" -> true
                        "false", "no" -> false
                        else -> null
                    }
                    if (actualDisabled != wasDisabled) {
                        // لا نحذف الحارس قبل التأكد من عودة الواجهة إلى حالتها الأصلية.
                        restoreFailed = true
                        continue
                    }
                    if (watchdog != null &&
                        runCatching { source.disarmWanRestore(config, watchdog) }.getOrNull() !is AppResult.Success) {
                        // بقاء الحارس آمن: سيعيد الواجهة المفعلة أصلاً ثم يحذف نفسه عند الموعد.
                        restoreFailed = true
                    }
                }
                if (restoreFailed) _checks.update { it.copy(speedFailed = true, speed = null) }
                _checks.update { it.copy(running = false, speedRunning = false) }
                if (restore.isNotEmpty()) runCatching { cycle(force = true) }
            }
        }
    }

    fun setRole(iface: String, role: IfRole?) {
        val key = "role|${router.status.value.config.host}|$iface"
        prefs.edit().apply { if (role == null) remove(key) else putString(key, role.name) }.apply()
    }

    private fun overrides(host: String): Map<String, IfRole> {
        val prefix = "role|$host|"
        return prefs.all.entries.filter { it.key.startsWith(prefix) }
            .mapNotNull { e -> IfRole.entries.firstOrNull { it.name == e.value }?.let { e.key.removePrefix(prefix) to it } }
            .toMap()
    }

    /** حلقة الخدمة الدائمة: لا تعمل إلا إن فعّلها المستخدم والراوتر متصل. */
    suspend fun backgroundLoop() {
        while (true) {
            delay(30_000)
            if (!backgroundEnabled || router.status.value.state != RouterConnectionState.CONNECTED) continue
            try {
                cycle(force = false, minGapMs = 25_000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // المراقبة ثانوية: خطأها لا يُسقط الخدمة
            }
        }
    }

    suspend fun cycle(force: Boolean, minGapMs: Long = 0) = lock.withLock {
        val config = router.status.value.config
        val now = System.currentTimeMillis()
        if (config.host.isBlank()) {
            _state.update { it.copy(loading = false, stale = true, error = context.getString(R.string.net_no_data)) }
            return@withLock
        }
        if (config.host != _state.value.host) {
            _state.value = EngineState(host = config.host)
            lastLanMs = 0
            lastIpMs = 0
            _checks.value = WanCheckState(host = config.host)
            _providers.value = ProvidersState(host = config.host)
        } else if (!force && now - lastCycleMs < minGapMs) return@withLock
        lastCycleMs = now

        try {
            when (val read = source.read(config, force)) {
                is AppResult.Success -> {
                    val snapshot = NetAnalyzer.analyze(read.data, config.host, now, overrides(config.host))
                    val probes = source.probe(config, snapshot.wans)
                    val previous = _state.value.monitor
                    val monitor = NetMonitor.step(previous, snapshot, probes)
                    val newEvents = monitor.events.filter { it.atMs == snapshot.atMs }
                    // Recoveries observed while the process was stopped are persisted on the next successful snapshot.
                    val missed = monitor.wanStates.filter { (iface, st) ->
                        st == WanState.ONLINE && prefs.contains(downKey(iface)) && newEvents.none { it.iface == iface && it.kind == NetEventKind.WAN_STATE }
                    }.keys.map { NetEventEntity(host = config.host, atMs = now, kind = NetEventKind.WAN_STATE.name, subject = it, state = WanState.ONLINE.name, value = trackOutage(it, WanState.ONLINE, now)) }
                    val rows = missed + newEvents.map { e ->
                        var value = e.count
                        if (e.kind == NetEventKind.WAN_STATE) value = trackOutage(e.iface, e.wanState, now)
                        NetEventEntity(host = config.host, atMs = e.atMs, kind = e.kind.name, subject = e.iface, state = e.wanState?.name, value = value)
                    }
                    if (rows.isNotEmpty()) {
                        store(rows)
                        dao.prune(now - RETENTION_MS)
                    }
                    _state.update { state ->
                        val rates = monitor.rates.mapValues { (name, rate) -> (state.rates[name].orEmpty() + rate).takeLast(60) }
                        state.copy(monitor = monitor, rates = rates, loading = false, stale = false, error = null)
                    }
                    if (now - lastLanMs >= 60_000 || force) readLan(config, now)
                    if (now - lastIpMs >= 600_000) refreshPublicAddress(config)
                    if (autoHeal) heal(config)
                }
                is AppResult.Error -> _state.update { it.copy(loading = false, stale = true, error = read.error.message) }
                // Loading is not a successful refresh; retain the last snapshot but mark it stale.
                AppResult.Loading -> _state.update {
                    it.copy(loading = false, stale = true, error = context.getString(R.string.net_no_data))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update {
                it.copy(loading = false, stale = true, error = e.message?.takeIf(String::isNotBlank) ?: context.getString(R.string.net_no_data))
            }
        }
        Unit
    }

    /**
     * يعيد مدة الانقطاع بالثواني عند التعافي، ويرسل الإشعار المحلي. البداية محفوظة فتصمد لإعادة تشغيل التطبيق.
     * المدة من أول رصد للانقطاع إلى أول رصد للتعافي.
     */
    private fun trackOutage(iface: String, state: WanState?, now: Long): Long {
        val key = downKey(iface)
        val since = prefs.getLong(key, 0)
        if (NetAdvisor.isDown(state)) {
            if (since == 0L) {
                prefs.edit().putLong(key, now).apply()
                alert(iface, context.getString(R.string.net_alert_down, iface))
            }
            return 0
        }
        if (state != WanState.ONLINE || since == 0L) return 0
        prefs.edit().remove(key).apply()
        val seconds = (now - since) / 1000
        alert(iface, context.getString(R.string.net_alert_up, iface, seconds / 60))
        return seconds
    }

    private fun downKey(iface: String) = "down|${router.status.value.config.host}|$iface"

    private fun alert(iface: String, message: String) =
        notifier.show("net-wan-$iface", context.getString(R.string.net_title), message, null, null)

    private suspend fun readLan(config: RouterConfig, now: Long) {
        // Count failed attempts too, so a rejected LAN table does not trigger a retry on every monitor tick.
        lastLanMs = now
        val result = source.readLan(config)
        val raw = (result as? AppResult.Success)?.data
        if (raw == null) {
            _state.update { current ->
                if (current.host == config.host) current.copy(lanStale = true) else current
            }
            return
        }
        val wanSide = _state.value.monitor.last?.interfaces.orEmpty()
            .filter { it.role == IfRole.WAN || it.role == IfRole.WAN_CARRIER }.map { it.name }.toSet()
        val lan = LanAnalyzer.analyze(raw.copy(wanInterfaces = wanSide))
        // أجهزة مزود حُفظت سابقاً بالخطأ
        lan.wanMacs.forEach { dao.forgetDevice(config.host, it) }
        val known = dao.devices(config.host).associateBy { it.mac }
        val events = ArrayList<NetEventEntity>()
        val rows = lan.devices.filter { it.online }.map { d ->
            val old = known[d.mac]
            // أول مسح يؤسس القائمة دون إغراق السجل؛ العناوين العشوائية لا تُعد أجهزة جديدة
            if (old == null && known.isNotEmpty() && !d.randomMac) {
                events += NetEventEntity(host = config.host, atMs = now, kind = DEVICE_NEW, subject = d.name ?: d.mac, state = d.ip, value = 0)
            } else if (old?.ip != null && d.ip != null && old.ip != d.ip) {
                events += NetEventEntity(host = config.host, atMs = now, kind = DEVICE_IP, subject = d.name ?: d.mac, state = d.ip, value = 0)
            }
            NetDeviceEntity(config.host, d.mac, d.ip ?: old?.ip, d.name ?: old?.name, old?.firstSeenMs ?: now, now)
        }
        if (rows.isNotEmpty()) dao.saveDevices(rows)
        if (events.isNotEmpty()) store(events)
        _state.update { current ->
            if (current.host == config.host) current.copy(lan = lan, lanStale = raw.unavailableSources.isNotEmpty())
            else current
        }
    }

    /**
     * يغيّر قواعد MGTik فقط. ما استُبعد يدوياً لا يُمس؛ يُعاد تلقائياً ما استبعده هو فقط. فاصل دقيقتين بين تغييرين
     * لنفس المنفذ يمنع التأرجح مع رابط متذبذب.
     */
    private suspend fun heal(config: RouterConfig) {
        val snapshot = _state.value.monitor.last ?: return
        val states = _state.value.monitor.wanStates
        val now = System.currentTimeMillis()
        val servers = snapshot.interfaces.flatMap { it.hotspots }.filter { !it.disabled }.map { it.iface }.distinct()
        for (iface in servers) {
            if (now - (lastAutoMs[iface] ?: 0) < 120_000) continue
            val key = "auto|${config.host}|$iface"
            val excluded = WanPlanner.excludedFor(snapshot.raw.mangle, iface)
            val mine = prefs.getStringSet(key, emptySet()).orEmpty().filter { it in excluded }.toSet()
            val recovered = mine.filter { states[it] == WanState.ONLINE }.toSet()
            val dead = WanPlanner.balancedWans(snapshot, iface).filter { it !in excluded && NetAdvisor.isDown(states[it]) }.toSet()
            if (recovered.isEmpty() && dead.isEmpty()) continue
            val wanted = excluded - recovered + dead
            val plan = WanPlanner.plan(snapshot, iface, wanted, UUID.randomUUID().toString().take(8))
            if (plan !is WanPlanner.Plan.Apply) continue
            lastAutoMs[iface] = now
            if (source.applyWanPlan(config, plan) is AppResult.Success) {
                prefs.edit().putStringSet(key, mine - recovered + dead).apply()
                val message = context.getString(R.string.net_alert_auto, iface, wanted.joinToString().ifEmpty { "—" })
                store(listOf(NetEventEntity(host = config.host, atMs = now, kind = AUTO_HEAL, subject = iface, state = wanted.joinToString(), value = 0)))
                alert("auto-$iface", message)
                return // لقطة واحدة = تغيير واحد؛ المنفذ التالي بعد قراءة حديثة
            }
        }
    }

    /**
     * استبعاد يدوي تحت قفل المحرك نفسه وعلى قراءة جديدة، كي لا يتقاطع مع الإصلاح التلقائي فتتضاعف القواعد.
     * يعيد سبب الرفض إن رُفض، وهل نجح التنفيذ.
     */
    suspend fun applyExclusion(config: RouterConfig, iface: String, excluded: Set<String>): Pair<WanPlanner.Refusal?, Boolean> =
        lock.withLock {
            val read = source.read(config, force = true) as? AppResult.Success ?: return@withLock null to false
            val snapshot = NetAnalyzer.analyze(read.data, config.host, System.currentTimeMillis(), overrides(config.host))
            when (val plan = WanPlanner.plan(snapshot, iface, excluded, UUID.randomUUID().toString().take(8))) {
                is WanPlanner.Plan.Refused -> plan.reason to false
                is WanPlanner.Plan.Apply -> {
                    val done = source.applyWanPlan(config, plan) is AppResult.Success
                    // Keep auto-heal ownership if the manual router write failed; otherwise
                    // a later recovery would no longer know which exclusions it may restore.
                    if (done) forgetAutomatic(iface)
                    null to done
                }
            }
        }

    /** تغيير يدوي: يصبح قرار المستخدم ولا يعيده الإصلاح التلقائي. */
    fun forgetAutomatic(iface: String) = prefs.edit().remove("auto|${router.status.value.config.host}|$iface").apply()

    companion object {
        const val DEVICE_NEW = "DEVICE_NEW"
        const val DEVICE_IP = "DEVICE_IP"
        const val AUTO_HEAL = "AUTO_HEAL"
        const val LAN_ACTION = "LAN_ACTION"
        const val EXT_IP = "EXT_IP"
        const val DNS_FAIL = "DNS_FAIL"
        const val SPEED_TEST = "SPEED_TEST"
        private const val WAN_RESTORE_WATCHDOG_MINUTES = 3
        private const val TOPOLOGY_AGE_MS = 300_000L
        private const val RETENTION_MS = 90L * 86_400_000
    }
}
