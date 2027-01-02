package ps.mgtik.hotspot.data.discovery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.ReadPolicy
import ps.mgtik.hotspot.data.userman.ReadPriority
import ps.mgtik.hotspot.data.userman.ReadTag
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.discovery.core.DeviceMerger
import ps.mgtik.hotspot.discovery.core.MergeResult
import ps.mgtik.hotspot.discovery.core.RawRecord
import ps.mgtik.hotspot.discovery.core.RecordParsers
import ps.mgtik.hotspot.discovery.core.SourceKind
import ps.mgtik.hotspot.discovery.core.SourceHealth
import ps.mgtik.hotspot.discovery.core.SourceHealthTracker
import ps.mgtik.hotspot.discovery.core.EvidenceTopologyBuilder
import javax.inject.Inject
import javax.inject.Singleton

/** ما جرى لمصدر واحد في قراءة واحدة: نجاح (عدد الصفوف) أو فشل مستقل لا يُسقط بقية المصادر. */
data class SourceOutcome(
    val source: SourceKind,
    val rows: Int?,
    val error: ApiError?,
    val fromCache: Boolean,
    val readAtMillis: Long?,
    val durationMs: Long = 0L
) {
    val ok: Boolean get() = error == null
}

data class DeviceCollection(
    val records: List<RawRecord>,
    val outcomes: Map<SourceKind, SourceOutcome>,
    /** صفوف مهملة عمداً (معطّلة/لاغية/عناوين الراوتر المحلية) أو غير قابلة للقراءة. */
    val ignoredRows: Int
) {
    val failed: List<SourceOutcome> get() = outcomes.values.filter { !it.ok }
    /** بعض المصادر فشلت: النتيجة ناقصة وتُعرض كبيانات جزئية، لا كنجاح كامل. */
    val isPartial: Boolean get() = failed.isNotEmpty()
}

data class DeviceSnapshot(val collection: DeviceCollection, val merge: MergeResult, val routerId: String, val topologyRelations: List<ps.mgtik.hotspot.discovery.core.TopologyRelation> = emptyList())

/**
 * NetworkDeviceSource — Discovery Data Sources. يقرأ جداول RouterOS الأربعة **للقراءة فقط** عبر:
 *  - [RouterConnectionManager] (الاتصال الحالي؛ لا اتصال ثانٍ)،
 *  - [ps.mgtik.hotspot.data.userman.RouterReadCoordinator] المشترك (دمج الطلبات المتطابقة + TTL + أولوية + إبطال)،
 *  بقراءات متتابعة (توازٍ = 1) بأولوية BACKGROUND افتراضياً كي لا تزاحم الشاشات المرئية، وبـ `.proplist` لتقليل الحمولة.
 * الدمج والتحليل يجريان داخل التطبيق على Dispatchers.Default لا على الراوتر ولا على الخيط الرئيسي.
 */
@Singleton
class NetworkDeviceSource @Inject constructor(
    private val connectionManager: RouterConnectionManager,
    private val userMan: UserManSource
) {
    private val healthLock = Any()
    private val _sourceHealth = MutableStateFlow<Map<SourceKind, SourceHealth>>(emptyMap())
    val sourceHealth: StateFlow<Map<SourceKind, SourceHealth>> = _sourceHealth.asStateFlow()

    private fun recordHealth(outcome: SourceOutcome) = synchronized(healthLock) {
        val next = SourceHealthTracker.record(
            previous = _sourceHealth.value[outcome.source], source = outcome.source,
            succeeded = outcome.ok, fromCache = outcome.fromCache, rows = outcome.rows,
            latencyMillis = outcome.durationMs, error = outcome.error?.message,
            nowMillis = System.currentTimeMillis()
        )
        _sourceHealth.value = _sourceHealth.value + (outcome.source to next)
    }
    fun routerIdOf(config: RouterConfig) = "${config.host}:${config.port}:${config.username}"

    private fun resource(s: SourceKind) = when (s) {
        SourceKind.ARP -> ReadPolicy.ND_ARP
        SourceKind.DHCP_LEASE -> ReadPolicy.ND_LEASE
        SourceKind.BRIDGE_HOST -> ReadPolicy.ND_BRIDGE
        SourceKind.NEIGHBOR -> ReadPolicy.ND_NEIGHBOR
    }

    /** الحقول المطلوبة فقط؛ الحقل غير الموجود في إصدار الراوتر يُهمل ولا يفشل الطلب. */
    private fun props(s: SourceKind): List<String> = when (s) {
        SourceKind.ARP -> listOf("address", "mac-address", "interface", "complete", "dynamic", "disabled", "invalid", "comment")
        SourceKind.DHCP_LEASE -> listOf(
            "address", "mac-address", "active-address", "active-mac-address", "client-id", "active-client-id", "host-name",
            "server", "status", "disabled", "dynamic", "last-seen", "comment"
        )
        SourceKind.BRIDGE_HOST -> listOf("mac-address", "on-interface", "bridge", "vid", "local", "external", "dynamic", "age")
        SourceKind.NEIGHBOR -> listOf("address", "address4", "address6", "mac-address", "interface", "interface-name", "identity", "platform", "board", "version", "software-id", "system-caps", "system-caps-enabled", "age")
    }

    private fun JsonObject.toRow(): Map<String, String> {
        val m = LinkedHashMap<String, String>(size)
        for ((k, v) in this) if (v is JsonPrimitive && v !is JsonNull) m[k] = v.content
        return m
    }

    private suspend fun readRows(config: RouterConfig, s: SourceKind, force: Boolean, priority: ReadPriority) =
        userMan.reads.read<List<Map<String, String>>>(
            key = userMan.readKey(config, resource(s)),
            maxAgeMs = ReadPolicy.ttlMs(resource(s)),
            force = force,
            priority = priority,
            tags = setOf(ReadTag.NETWORK),
            sizeOf = { it.size }
        ) {
            connectionManager.execute(config, kind = RouterOpKind.STANDARD) { api: RouterApi ->
                api.print(s.routerPath, props = props(s)).map { it.toRow() }
            }
        }

    /**
     * يجمع السجلات من المصادر المطلوبة. فشل مصدر لا يوقف الباقي. تُعاد قيمة خطأ فقط إن فشلت **كل** المصادر
     * (غالباً انقطاع الراوتر)، وعندها لا تُعدّ الأجهزة مختفية: المستدعي يحتفظ بآخر بيانات محلية.
     */
    suspend fun collect(
        config: RouterConfig,
        sources: Set<SourceKind> = SourceKind.entries.toSet(),
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.BACKGROUND
    ): AppResult<DeviceCollection> {
        val records = ArrayList<RawRecord>()
        val outcomes = LinkedHashMap<SourceKind, SourceOutcome>()
        var ignored = 0
        for (s in SourceKind.entries.filter { it in sources }) {
            // الإلغاء (CancellationException) ينتشر من تلقاء نفسه ولا يُبتلع هنا
            val startedAt = System.nanoTime()
            val res = try { readRows(config, s, force, priority) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { AppResult.Error(ApiError(ApiError.CODE_UNEXPECTED_CLIENT, e.message ?: e.javaClass.simpleName)) }
            val durationMs = (System.nanoTime() - startedAt) / 1_000_000L
            val outcome = when (res) {
                is AppResult.Success -> {
                    var kept = 0
                    for (row in res.data.data) {
                        val r = RecordParsers.parse(s, row)
                        if (r == null) ignored++ else { records += r; kept++ }
                    }
                    SourceOutcome(s, kept, null, res.data.fromCache, res.data.readAtMillis, durationMs)
                }
                is AppResult.Error -> SourceOutcome(s, null, res.error, false, null, durationMs)
                is AppResult.Loading -> SourceOutcome(s, null, ApiError(ApiError.CODE_UNEXPECTED_CLIENT, "loading"), false, null, durationMs)
            }
            outcomes[s] = outcome
            recordHealth(outcome)
        }
        if (outcomes.isNotEmpty() && outcomes.values.none { it.ok }) {
            return AppResult.Error(outcomes.values.first().error!!)
        }
        return AppResult.Success(DeviceCollection(records, outcomes, ignored))
    }

    /** قراءة + دمج (الدمج خارج الخيط الرئيسي). */
    suspend fun snapshot(
        config: RouterConfig,
        sources: Set<SourceKind> = SourceKind.entries.toSet(),
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.BACKGROUND
    ): AppResult<DeviceSnapshot> {
        val c = when (val r = collect(config, sources, force, priority)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return AppResult.Error(r.error)
            is AppResult.Loading -> return AppResult.Loading
        }
        val id = routerIdOf(config)
        val merged = withContext(Dispatchers.Default) { DeviceMerger.merge(id, c.records) }
        val observedAt = c.outcomes.mapValues { it.value.readAtMillis }
        val relations = EvidenceTopologyBuilder.relations(id, merged.devices, observedAt)
        return AppResult.Success(DeviceSnapshot(c, merged, id, relations))
    }
}
