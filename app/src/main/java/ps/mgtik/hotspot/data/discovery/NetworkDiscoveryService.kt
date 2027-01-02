package ps.mgtik.hotspot.data.discovery

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.local.dao.NetDeviceDao
import ps.mgtik.hotspot.data.local.entity.NetDeviceEntity
import ps.mgtik.hotspot.data.local.entity.NetEventEntity
import ps.mgtik.hotspot.data.local.entity.NetEvidenceEntity
import ps.mgtik.hotspot.data.local.entity.NetRunEntity
import ps.mgtik.hotspot.data.userman.ReadPriority
import ps.mgtik.hotspot.discovery.core.MergedDevice
import ps.mgtik.hotspot.discovery.core.SourceKind
import ps.mgtik.hotspot.discovery.core.ProtocolHealth
import ps.mgtik.hotspot.discovery.core.ProtocolHealthTracker
import ps.mgtik.hotspot.discovery.alerts.DiscoveryOpsEvents
import ps.mgtik.hotspot.discovery.history.EventType
import ps.mgtik.hotspot.discovery.history.ChangeDetector
import ps.mgtik.hotspot.discovery.history.Presence
import ps.mgtik.hotspot.discovery.history.StoredDevice
import ps.mgtik.hotspot.discovery.history.StoredIdentity
import ps.mgtik.hotspot.discovery.id.DeviceIdentifier
import ps.mgtik.hotspot.discovery.id.EvSource
import ps.mgtik.hotspot.discovery.id.Fact
import ps.mgtik.hotspot.discovery.id.FactStatus
import ps.mgtik.hotspot.discovery.id.Field
import ps.mgtik.hotspot.discovery.id.IdentificationReport
import ps.mgtik.hotspot.discovery.id.Level
import ps.mgtik.hotspot.discovery.id.ProbeTarget
import ps.mgtik.hotspot.discovery.report.AcceptanceReport
import ps.mgtik.hotspot.discovery.report.GroundTruth
import ps.mgtik.hotspot.discovery.run.DiscoveryOrchestrator
import ps.mgtik.hotspot.discovery.run.OrchestratorConfig
import ps.mgtik.hotspot.discovery.run.RunEvent
import ps.mgtik.hotspot.discovery.vendor.ExternalOutcome
import ps.mgtik.hotspot.discovery.vendor.HttpExternalVendorSource
import ps.mgtik.hotspot.discovery.vendor.VendorResolver
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject
import javax.inject.Singleton

data class DiscoveryOptions(
    /** تشغيل التعرف المتقدم (البروتوكولات) بعد جمع الأجهزة. */
    val identify: Boolean = true,
    val forceIdentify: Boolean = false,
    /** SNMP community **أدخلها المستخدم** (لا تخمين). null = لا SNMP. */
    val snmpCommunity: String? = null,
    /** بحث خارجي بـ OUI فقط؛ يتطلب موافقة صريحة (معطّل افتراضياً). */
    val externalLookup: Boolean = false,
    /** null = من الإعدادات. */
    val protocolTimeoutMs: Int? = null,
    /** أي الأجهزة يُعاد تعريفها (كل الشبكة/نطاق IP/واجهة/المجهولة فقط/تحديث المعروفة). */
    val scope: ps.mgtik.hotspot.discovery.run.DiscoveryScope = ps.mgtik.hotspot.discovery.run.DiscoveryScope(),
    /** SNMPv3 authPriv credentials, supplied for this run only; never persisted. */
    val snmpV3Credentials: ps.mgtik.hotspot.discovery.id.SnmpV3Credentials? = null
)

sealed interface DiscoveryRunState {
    data object Idle : DiscoveryRunState
    data class Collecting(val runId: Long) : DiscoveryRunState
    data class Identifying(val runId: Long, val done: Int, val total: Int) : DiscoveryRunState
}

sealed interface DiscoveryOutcome {
    data class Finished(val runId: Long, val status: String, val devices: Int, val identifiedFully: Int, val partial: Int, val unknown: Int, val failed: Int, val skipped: Int, val partialSources: List<String>) : DiscoveryOutcome
    /** الراوتر غير متصل أو تغيّر: لا قراءة، ولا تُعدّ الأجهزة مختفية. */
    data class NotConnected(val state: RouterConnectionState) : DiscoveryOutcome
    data class Failed(val reason: String) : DiscoveryOutcome
    data object AlreadyRunning : DiscoveryOutcome
}

/**
 * Smart Network Discovery — خدمة التشغيل: تربط NetworkDeviceSource (قراءة الراوتر عبر الاتصال والمنسّق الموجودين) ← الدمج ←
 * كشف التغيّر ← Room ← DiscoveryOrchestrator (التعرف بتوازٍ محدود خارج الراوتر) ← حفظ الأدلة/الهوية.
 *
 * التكامل مع حالة الراوتر: لا حالة اتصال خاصة. تُرفض الجولة إن لم تكن الحالة CONNECTED، وتُلغى الجولة الجارية فور تغيّر الحالة عن CONNECTED
 * أو تبدّل الراوتر (المفتاح host:port:user)، وتبقى البيانات المحلية كما هي ولا يُعتبر أي جهاز مختفياً بسبب جولة ناقصة.
 */
@Singleton
class NetworkDiscoveryService @Inject constructor(
    private val source: NetworkDeviceSource,
    private val oui: OuiRepository,
    private val dao: NetDeviceDao,
    private val router: IRouterStateManager,
    private val registryService: NetworkRegistryService,
    private val settings: DiscoverySettingsStore,
    private val reporter: DiscoveryReporter
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val _state = MutableStateFlow<DiscoveryRunState>(DiscoveryRunState.Idle)
    val state: StateFlow<DiscoveryRunState> = _state.asStateFlow()
    private val _protocolHealth = MutableStateFlow<Map<String, ProtocolHealth>>(emptyMap())
    val protocolHealth: StateFlow<Map<String, ProtocolHealth>> = _protocolHealth.asStateFlow()

    private fun recordProtocolHealth(results: List<ps.mgtik.hotspot.discovery.id.ProbeResult>) {
        val now = System.currentTimeMillis()
        _protocolHealth.value = results.fold(_protocolHealth.value) { current, result ->
            if (result.outcome == ps.mgtik.hotspot.discovery.id.Outcome.SKIPPED) current
            else current + (result.protocol to ProtocolHealthTracker.record(current[result.protocol], result, now))
        }
    }

    private fun joinList(l: List<String>) = l.joinToString(",")

    /** جولة كاملة: جمع + دمج + حفظ (+ تعرّف إن طُلب). */
    suspend fun run(options: DiscoveryOptions = DiscoveryOptions()): DiscoveryOutcome {
        if (!mutex.tryLock()) return DiscoveryOutcome.AlreadyRunning
        try {
            val st = router.status.value
            if (st.state != RouterConnectionState.CONNECTED) return DiscoveryOutcome.NotConnected(st.state)
            val config = st.config
            val routerId = source.routerIdOf(config)
            val now = System.currentTimeMillis()
            val runId = dao.insertRun(NetRunEntity(routerId = routerId, startedAt = now, finishedAt = null, status = "RUNNING", total = 0, identified = 0, partial = 0, unknown = 0, failed = 0, skipped = 0, sources = ""))
            // مراقبة الحالة: أي خروج عن CONNECTED أو تبدّل الراوتر يلغي الجولة
            return try { withContext(Dispatchers.Default) {
                val job = coroutineContext[Job]!!
                val watcher = scope.launch {
                    router.status.map { it.state to source.routerIdOf(it.config) }.distinctUntilChanged()
                        .filter { (s, id) -> s != RouterConnectionState.CONNECTED || id != routerId }.first()
                    job.cancel(kotlinx.coroutines.CancellationException("router state changed"))
                }
                try { doRun(runId, routerId, config, options, now) }
                catch (e: kotlinx.coroutines.CancellationException) {
                    withContext(kotlinx.coroutines.NonCancellable) { finishRun(runId, routerId, now, "CANCELLED", 0, 0, 0, 0, 0, 0, "") }
                    throw e
                } finally { watcher.cancel(); _state.value = DiscoveryRunState.Idle }
            } } catch (e: kotlinx.coroutines.CancellationException) {
                // إلغاء بسبب تغيّر حالة الراوتر (لا إلغاء المستدعي): يُعاد كنتيجة لا كاستثناء
                if (kotlin.coroutines.coroutineContext[Job]?.isActive != false) DiscoveryOutcome.Failed("router state changed") else throw e
            }
        } finally { mutex.unlock() }
    }

    private suspend fun finishRun(id: Long, routerId: String, startedAt: Long, status: String, total: Int, identified: Int, partial: Int, unknown: Int, failed: Int, skipped: Int, sources: String) {
        dao.updateRun(NetRunEntity(id, routerId, startedAt, System.currentTimeMillis(), status, total, identified, partial, unknown, failed, skipped, sources))
        dao.pruneRuns(routerId, KEEP_RUNS); dao.pruneEvents(System.currentTimeMillis() - settings.current.retentionDays * 86_400_000L)
    }

    private suspend fun doRun(runId: Long, routerId: String, config: ps.mgtik.hotspot.core.network.RouterConfig, options: DiscoveryOptions, startedAt: Long): DiscoveryOutcome {
        _state.value = DiscoveryRunState.Collecting(runId)
        reporter.log(DiscoveryOpsEvents.runStarted(System.currentTimeMillis(), runId, routerId))
        val snap = when (val r = source.snapshot(config, force = false, priority = ReadPriority.BACKGROUND)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> { finishRun(runId, routerId, startedAt, "FAILED", 0, 0, 0, 0, 0, 0, ""); reporter.log(DiscoveryOpsEvents.runFailed(System.currentTimeMillis(), runId, routerId, r.error.code)); return DiscoveryOutcome.Failed(r.error.code) }
            is AppResult.Loading -> { finishRun(runId, routerId, startedAt, "FAILED", 0, 0, 0, 0, 0, 0, ""); return DiscoveryOutcome.Failed("loading") }
        }
        val now = System.currentTimeMillis()
        val complete = !snap.collection.isPartial
        val srcSummary = snap.collection.outcomes.values.joinToString(";") { "${it.source}=" + if (it.ok) "ok:${it.rows}" else "err:${it.error?.code}" }
        val previous = dao.devicesOf(routerId)
        val prevStored = previous.map { it.toStored() }
        val det = ChangeDetector.detect(routerId, prevStored, snap.merge.devices, complete, now)
        val byKey = previous.associateBy { it.deviceKey }; val storedByKey = det.devices.associateBy { it.key }
        val current = snap.merge.devices.associateBy { it.key }
        // حفظ الاتصال الحالي (تحديث لا تكرار) + حالة الحضور لمن غاب
        val rows = ArrayList<NetDeviceEntity>()
        for (d in snap.merge.devices) rows += d.toEntity(byKey[d.key], storedByKey.getValue(d.key), now)
        for (p in previous) if (p.deviceKey !in current) storedByKey[p.deviceKey]?.let { s -> rows += p.copy(missingCount = s.missingCount, presence = s.presence.name, updatedAt = now) }
        dao.upsertDevices(rows)
        // Refresh topology facts on every collection, even when fingerprinting is skipped by cooldown.
        val neighborObservedAt = snap.collection.outcomes[SourceKind.NEIGHBOR]?.readAtMillis ?: now
        val topologyEvidence = snap.merge.devices.flatMap { device ->
            buildList {
                fun addNeighborFact(key: String, raw: String) {
                    device.neighborInfo[key]?.takeIf { it.isNotBlank() }?.let { value ->
                        add(NetEvidenceEntity(deviceKey = device.key, field = "SERVICES", source = "NEIGHBOR", value = value,
                            status = "DIRECT", strength = 1.0, observedAt = neighborObservedAt, raw = raw))
                    }
                }
                addNeighborFact("interface", "neighbor-interface")
                addNeighborFact("interface-name", "remote-interface")
                addNeighborFact("discovered-by", "discovered-by")
                addNeighborFact("age", "neighbor-age")
                addNeighborFact("address6", "neighbor-address6")
                addNeighborFact("system-caps-enabled", "system-caps-enabled")
            }
        }
        if (snap.collection.outcomes[SourceKind.NEIGHBOR]?.ok == true) dao.replaceNeighborTopologyEvidence(routerId, topologyEvidence)
        if (det.events.isNotEmpty()) dao.insertEvents(det.events.map { NetEventEntity(routerId = routerId, deviceKey = it.key, type = it.type.name, field = it.field, fromValue = it.from, toValue = it.to, at = it.at) })

        // سجلات Smart Logs والتنبيهات للتغيّرات الفعلية فقط. «الجولة الأولى» (لا أجهزة محفوظة قبلها) لا تنبّه بجهاز جديد
        val baseline = previous.isEmpty()
        val newKeys = det.events.filter { it.type == EventType.FIRST_SEEN }.map { it.key }.toSet()
        for (e in det.events) {
            val d = current[e.key] ?: continue
            when (e.type) {
                EventType.FIRST_SEEN -> { reporter.log(DiscoveryOpsEvents.deviceNew(e.at, runId, e.key, d.primaryIp)); reporter.newDevice(d, baseline) }
                EventType.IP_CHANGED -> reporter.log(DiscoveryOpsEvents.ipChanged(e.at, e.key, e.from, e.to))
                else -> Unit
            }
        }

        var full = 0; var partial = 0; var unknown = 0; var failed = 0; var skipped = 0
        var status = if (complete) "COMPLETED" else "PARTIAL"
        if (options.identify) {
            val resolver = if (options.externalLookup || settings.current.externalLookup) VendorResolver({ oui.currentOrEmpty() }, HttpExternalVendorSource(), externalEnabled = { true }) else null
            val enabledProbes = settings.current.enabledProbes().toMutableList()
            // Explicit per-run SNMPv3 credentials are an explicit opt-in, even if the general SNMP toggle is off.
            if (options.snmpV3Credentials?.valid == true && enabledProbes.none { it.protocol == "SNMPv3" }) {
                enabledProbes.add(ps.mgtik.hotspot.discovery.id.SnmpV3Probe())
            }
            val identifier = DeviceIdentifier(enabledProbes)
            val orch = DiscoveryOrchestrator(OrchestratorConfig(maxParallel = 3), identify = { d, attempt ->
                val prev = byKey[d.key]
                val lookup = oui.lookup(d.mac)
                val extra = ArrayList<Fact>()
                if (resolver != null) { (resolver.resolve(d.mac).external as? ExternalOutcome.Found)?.let { f -> extra += Fact(Field.VENDOR, f.vendor.organization, FactStatus.INFERRED, EvSource.EXTERNAL, observedAtMillis = f.vendor.fetchedAtMillis, raw = f.vendor.sourceName) } }
                // تأكيد المستخدم دليل مباشر لحقل النوع فقط (لا يُعمَّم على أجهزة أخرى)
                prev?.userKind?.let { extra += Fact(Field.KIND, it, FactStatus.DIRECT, EvSource.USER) }
                val ip = d.primaryIp?.takeIf { !d.ipConflict && d.leaseActive != false }
                val target = ip?.let { ProbeTarget(it, timeoutMs = (options.protocolTimeoutMs ?: (settings.current.timeoutSec * 1000)) * (attempt + 1), snmpCommunity = options.snmpCommunity, snmpV3Credentials = options.snmpV3Credentials) }
                withContext(Dispatchers.IO) { identifier.identify(d, lookup, target, System.currentTimeMillis(), extra) }
            })
            val last = previous.associate { it.deviceKey to it.identifiedAt }.filterValues { it > 0 }
            var done = 0
            val (targets, scopeForce) = ps.mgtik.hotspot.discovery.run.ScopeFilter.select(snap.merge.devices, options.scope) { d -> byKey[d.key].let { it == null || it.identifiedAt == 0L || (it.kind == null && it.model == null) } }
            orch.run(targets, last, options.forceIdentify || scopeForce).collect { ev ->
                when (ev) {
                    is RunEvent.Started -> _state.value = DiscoveryRunState.Identifying(runId, 0, ev.toProcess)
                    is RunEvent.DeviceDone -> { recordProtocolHealth(ev.report.probes); val dev = current.getValue(ev.key); val evs = persistIdentity(routerId, dev, ev.report, storedByKey[ev.key] ?: continue_(ev.key)); reportIdentity(runId, dev, ev.report, evs, ev.key in newKeys, baseline); done++; _state.value = DiscoveryRunState.Identifying(runId, done, (_state.value as? DiscoveryRunState.Identifying)?.total ?: 0) }
                    is RunEvent.DeviceFailed -> { failed++; done++ }
                    is RunEvent.Skipped -> skipped++
                    is RunEvent.Finished -> { full = ev.summary.identified; partial = ev.summary.partial; unknown = ev.summary.unknown }
                    else -> Unit
                }
            }
            if (failed > 0) status = "PARTIAL"
        }
        if (options.identify) runCatching { registryService.autoAdopt(routerId) }
        finishRun(runId, routerId, startedAt, status, snap.merge.devices.size, full, partial, unknown, failed, skipped, srcSummary)
        reporter.log(DiscoveryOpsEvents.runFinished(System.currentTimeMillis(), runId, routerId, status, snap.merge.devices.size, snap.collection.failed.map { it.source.name }))
        return DiscoveryOutcome.Finished(runId, status, snap.merge.devices.size, full, partial, unknown, failed, skipped, snap.collection.failed.map { it.source.name })
    }

    private fun continue_(key: String): StoredDevice = StoredDevice(key, null, 0, 0, 0, Presence.PRESENT, null)

    private suspend fun reportIdentity(runId: Long, d: MergedDevice, r: IdentificationReport, events: List<ps.mgtik.hotspot.discovery.history.DeviceEvent>, isNew: Boolean, baseline: Boolean) {
        val at = System.currentTimeMillis()
        if (isNew && r.assessment.kind.value == null && r.assessment.vendor.value == null) { reporter.log(DiscoveryOpsEvents.deviceUnknown(at, runId, d.key, d.primaryIp)); reporter.unknownDevice(d, baseline) }
        for (e in events) when (e.type) {
            EventType.IDENTITY_CHANGED -> { reporter.log(DiscoveryOpsEvents.identityChanged(e.at, runId, e.key, e.field, e.from, e.to)); reporter.identityChanged(d, e.field, e.from, e.to, e.at) }
            EventType.CONFLICT_DETECTED -> { reporter.log(DiscoveryOpsEvents.conflict(e.at, runId, e.key)); reporter.conflict(d) }
            else -> Unit
        }
    }

    private suspend fun persistIdentity(routerId: String, d: MergedDevice, r: IdentificationReport, stored: StoredDevice): List<ps.mgtik.hotspot.discovery.history.DeviceEvent> {
        val now = System.currentTimeMillis()
        val (updated, events) = ChangeDetector.applyIdentity(stored.copy(identity = dao.device(d.key)?.toStoredIdentity()), r.assessment, now)
        val id = updated.identity!!
        // محاولات البروتوكولات تُحفظ مع الأدلة (field=ATTEMPT) ليعيد التطبيق بناء «ماذا حاول المحرك ولماذا تعذّر» بعد إعادة التشغيل
        dao.replaceEvidence(d.key, r.facts.filter { it.status != FactStatus.UNAVAILABLE || it.raw != null }.map {
            NetEvidenceEntity(deviceKey = d.key, field = it.field.name, source = it.source.name, value = it.value, status = it.status.name, strength = it.strength, observedAt = if (it.observedAtMillis > 0) it.observedAtMillis else now, raw = it.raw)
        } + r.probes.map { NetEvidenceEntity(deviceKey = d.key, field = ATTEMPT_FIELD, source = it.protocol, value = it.detail, status = it.outcome.name, strength = it.durationMs.toDouble(), observedAt = now, raw = null) })
        dao.device(d.key)?.let { e ->
            dao.upsertDevices(listOf(e.copy(vendor = id.vendor, vendorLevel = id.vendorLevel.name, model = id.model, modelLevel = id.modelLevel.name, kind = id.kind, kindLevel = id.kindLevel.name, hasConflict = id.hasConflict, identifiedAt = now, updatedAt = now)))
        }
        if (events.isNotEmpty()) dao.insertEvents(events.map { NetEventEntity(routerId = routerId, deviceKey = it.key, type = it.type.name, field = it.field, fromValue = it.from, toValue = it.to, at = it.at) })
        return events
    }

    /**
     * تقرير الاختبار الميداني: يعيد تعريف **كل** الأجهزة الحالية (force) ويبني نتيجة منفصلة لكل جهاز، مع مقارنة بالحقيقة المعروفة
     * [truth] إن أدخلها المختبِر. لا يعرض إلا ما قاسه المحرك فعلاً.
     */
    suspend fun fieldReport(options: DiscoveryOptions, truth: List<GroundTruth> = emptyList()): String {
        val st = router.status.value
        if (st.state != RouterConnectionState.CONNECTED) return "الراوتر غير متصل (${st.state}): لا يمكن إجراء اختبار ميداني."
        val config = st.config
        val snap = when (val r = source.snapshot(config, force = true, priority = ReadPriority.USER_ACTION)) { is AppResult.Success -> r.data; is AppResult.Error -> return "فشلت قراءة الراوتر: ${r.error.code}"; is AppResult.Loading -> return "جارٍ التحميل" }
        val identifier = DeviceIdentifier(settings.current.enabledProbes()); val reports = HashMap<String, IdentificationReport>()
        val orch = DiscoveryOrchestrator(OrchestratorConfig(maxParallel = 3), identify = { d, attempt ->
            val ip = d.primaryIp?.takeIf { !d.ipConflict && d.leaseActive != false }
            val target = ip?.let { ProbeTarget(it, timeoutMs = (options.protocolTimeoutMs ?: (settings.current.timeoutSec * 1000)) * (attempt + 1), snmpCommunity = options.snmpCommunity) }
            withContext(Dispatchers.IO) { identifier.identify(d, oui.lookup(d.mac), target) }
        })
        orch.run(snap.merge.devices, force = true).collect { if (it is RunEvent.DeviceDone) reports[it.key] = it.report }
        val truthByMac = truth.associateBy { it.mac.uppercase() }
        val verdicts = snap.merge.devices.map { AcceptanceReport.verdict(it, reports[it.key], truthByMac[it.mac]) }
        val ouiStatus = oui.status()
        return AcceptanceReport.markdown("تقرير الاختبار الميداني — Smart Network Discovery", verdicts, listOf(
            "الراوتر: ${source.routerIdOf(config)}",
            "مصادر الراوتر: " + snap.collection.outcomes.values.joinToString("، ") { "${it.source}=" + if (it.ok) "${it.rows} صف" else "فشل(${it.error?.code})" },
            "قاعدة IEEE: ${ouiStatus.total} سجل · المصدر ${ouiStatus.meta?.origin ?: "—"} · SNMP: ${if (options.snmpCommunity.isNullOrEmpty()) "غير مفعّل" else "community مقدَّمة من المستخدم"} · بحث خارجي: ${if (options.externalLookup) "مفعّل (OUI فقط)" else "معطّل"}"
        ))
    }

    companion object {
        /** قيمة حقل صف الأدلة الذي يمثّل محاولة بروتوكول (لا دليلاً). */
        const val ATTEMPT_FIELD = "ATTEMPT"
        const val KEEP_RUNS = 50
        const val EVENT_RETENTION_MS = 90L * 24 * 3_600_000
    }
}

// ───────── تحويلات ─────────

private fun NetDeviceEntity.toStored() = StoredDevice(
    deviceKey, primaryIp, firstSeen, lastSeen, missingCount, runCatching { Presence.valueOf(presence) }.getOrDefault(Presence.PRESENT),
    toStoredIdentity()
)

private fun NetDeviceEntity.toStoredIdentity(): StoredIdentity? =
    if (identifiedAt == 0L) null else StoredIdentity(vendor, lvl(vendorLevel), model, lvl(modelLevel), kind, lvl(kindLevel), hasConflict)

private fun lvl(s: String) = runCatching { Level.valueOf(s) }.getOrDefault(Level.UNKNOWN)

private fun MergedDevice.toEntity(prev: NetDeviceEntity?, st: StoredDevice, now: Long): NetDeviceEntity {
    val oldIps = prev?.ips?.split(",")?.filter { it.isNotBlank() }.orEmpty()
    val allIps = (ips + oldIps).distinct().take(8)
    return NetDeviceEntity(
        deviceKey = key, routerId = key.substringBefore('|'), mac = mac, macClass = macClass.name, primaryIp = primaryIp ?: prev?.primaryIp,
        ips = allIps.joinToString(","), l3Interface = l3Interface, port = port, dhcpHostname = dhcpHostname, neighborIdentity = neighborIdentity, clientId = clientId,
        sources = sources.joinToString(",") { it.name }, ipConflict = ipConflict, firstSeen = prev?.firstSeen ?: st.firstSeenAt, lastSeen = st.lastSeenAt,
        missingCount = st.missingCount, presence = st.presence.name,
        vendor = prev?.vendor, vendorLevel = prev?.vendorLevel ?: Level.UNKNOWN.name, model = prev?.model, modelLevel = prev?.modelLevel ?: Level.UNKNOWN.name,
        kind = prev?.kind, kindLevel = prev?.kindLevel ?: Level.UNKNOWN.name, hasConflict = prev?.hasConflict ?: false, identifiedAt = prev?.identifiedAt ?: 0L,
        userName = prev?.userName, userKind = prev?.userKind, userNote = prev?.userNote, updatedAt = now
    )
}
