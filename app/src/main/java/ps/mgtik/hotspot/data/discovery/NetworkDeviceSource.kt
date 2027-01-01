package ps.mgtik.hotspot.data.discovery

import kotlinx.coroutines.Dispatchers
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
import javax.inject.Inject
import javax.inject.Singleton

/** ما جرى لمصدر واحد في قراءة واحدة: نجاح (عدد الصفوف) أو فشل مستقل لا يُسقط بقية المصادر. */
data class SourceOutcome(
    val source: SourceKind,
    val rows: Int?,
    val error: ApiError?,
    val fromCache: Boolean,
    val readAtMillis: Long?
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

data class DeviceSnapshot(val collection: DeviceCollection, val merge: MergeResult, val routerId: String)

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
        SourceKind.NEIGHBOR -> listOf("address", "address4", "address6", "mac-address", "interface", "interface-name", "identity", "platform", "board", "version", "software-id", "system-caps", "system-caps-enabled", "discovered-by", "age")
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
            when (val res = readRows(config, s, force, priority)) {
                is AppResult.Success -> {
                    var kept = 0
                    for (row in res.data.data) {
                        val r = RecordParsers.parse(s, row)
                        if (r == null) ignored++ else { records += r; kept++ }
                    }
                    outcomes[s] = SourceOutcome(s, kept, null, res.data.fromCache, res.data.readAtMillis)
                }
                is AppResult.Error -> outcomes[s] = SourceOutcome(s, null, res.error, false, null)
                is AppResult.Loading -> outcomes[s] = SourceOutcome(s, null, ApiError(ApiError.CODE_UNEXPECTED_CLIENT, "loading"), false, null)
            }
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
        return AppResult.Success(DeviceSnapshot(c, merged, id))
    }
}
