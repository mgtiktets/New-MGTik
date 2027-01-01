package ps.mgtik.hotspot.data.logs

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UmSchemaAudit
import ps.mgtik.hotspot.data.userman.UmUnits
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.cleanup.RouterLogRow
import ps.mgtik.hotspot.domain.logs.ExecState
import ps.mgtik.hotspot.domain.logs.LogEvent
import ps.mgtik.hotspot.domain.logs.LoggingCapabilities
import ps.mgtik.hotspot.domain.logs.LoggingConfig
import ps.mgtik.hotspot.domain.logs.LoggingConfigParser
import ps.mgtik.hotspot.domain.logs.LoggingOp
import ps.mgtik.hotspot.domain.logs.LoggingVerifier
import ps.mgtik.hotspot.domain.logs.OpVerification
import ps.mgtik.hotspot.domain.logs.SystemLogMapper
import ps.mgtik.hotspot.domain.logs.UmLogMapper
import ps.mgtik.hotspot.domain.logs.VerifyStatus
import ps.mgtik.hotspot.domain.usecase.RouterTimeAxis
import ps.mgtik.hotspot.domain.usecase.UmLogParser
import javax.inject.Inject
import javax.inject.Singleton

data class SystemLogRead(val events: List<LogEvent>, val totalRows: Int, val truncated: Boolean, val routerNow: Long?, val readAtMillis: Long)

/** قراءة UM Log: [truncated] = قُرئ أكثر مما يُعرض فاقتُصر على الأحدث ([totalRead] = المقروء فعلاً). */
data class UmLogRead(val events: List<LogEvent>, val truncated: Boolean, val totalRead: Int)

data class ApplyOutcome(
    val state: ExecState,
    val verifications: List<OpVerification>,
    val appliedCount: Int,
    val failMessage: String?,
    val after: LoggingConfig?
)

/**
 * الوصول إلى سجلات RouterOS وإعدادات التسجيل عبر الاتصال المركزي. مبادئه:
 *  - القراءة فقط ما لم يُطلب [apply]؛ لا استطلاع دوري.
 *  - `/log` يُقرأ كاملاً بقراءة واحدة بطلب المستخدم (RouterOS بلا ترقيم) ثم يُقتصر في الذاكرة على أحدث [MAX_KEEP] سطراً.
 *  - الكتابة: عمليات متتابعة تتوقف عند أول رفض، ثم **إعادة قراءة** الإعدادات ومقارنتها قبل أي حكم بالنجاح.
 */
@Singleton
class LoggingRouterSource @Inject constructor(
    private val conn: RouterConnectionManager,
    private val userMan: UserManSource
) {
    private fun JsonObject.toStringMap(): Map<String, String> =
        entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()

    private suspend fun readConfigOn(api: RouterApi): LoggingConfig {
        val rules = api.print(RULES_PATH).map { it.toStringMap() }
        val actions = api.print(ACTIONS_PATH).map { it.toStringMap() }
        return LoggingConfig(LoggingConfigParser.rules(rules), LoggingConfigParser.actions(actions))
    }

    suspend fun readConfig(config: RouterConfig): AppResult<LoggingConfig> =
        conn.execute(config, kind = RouterOpKind.STANDARD) { api -> readConfigOn(api) }

    /** وسائط add للقواعد والوجهات من `/console/inspect` (API الثنائي فقط). null = تعذّر الفحص فلا تُقيَّد الواجهة بها. */
    suspend fun readAddArgs(config: RouterConfig): AppResult<Pair<Set<String>?, Set<String>?>> =
        conn.execute(config, kind = RouterOpKind.PROBE) { api ->
            UmSchemaAudit.children(api, listOf("system", "logging", "add"))?.toSet() to
                UmSchemaAudit.children(api, listOf("system", "logging", "action", "add"))?.toSet()
        }

    suspend fun readSystemLog(config: RouterConfig): AppResult<SystemLogRead> =
        conn.execute(config, kind = RouterOpKind.BULK) { api ->
            val clock = try { api.print("/system/clock").firstOrNull() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            val routerNow = UmUnits.parseRouterDateTime("${clock?.string("date").orEmpty()} ${clock?.string("time").orEmpty()}")
            val rows = api.print("/log", props = listOf(".id", "time", "topics", "message")).map {
                RouterLogRow(it.string(".id").orEmpty(), it.string("time").orEmpty(), it.string("topics").orEmpty(), it.string("message").orEmpty())
            }
            val kept = if (rows.size > MAX_KEEP) rows.takeLast(MAX_KEEP) else rows
            val nowMs = System.currentTimeMillis()
            val axis = RouterTimeAxis.of(routerNow, nowMs / 1000)
            SystemLogRead(SystemLogMapper.map(kept, routerNow, axis), rows.size, rows.size > MAX_KEEP, routerNow, nowMs)
        }

    /** UM Log عبر المنسّق المشترك (دمج الطلبات + TTL). لا بحث مرشَّح هنا: الأحدث حتى سقف المحلل. */
    suspend fun readUmLog(config: RouterConfig, force: Boolean): AppResult<UmLogRead> =
        when (val r = userMan.searchLogShared(config, null, null, force)) {
            is AppResult.Success -> {
                val snap = r.data
                val batch = UmLogParser.parse(snap.data, System.currentTimeMillis() / 1000, snap.readAtMillis)
                AppResult.Success(UmLogRead(UmLogMapper.toEvents(batch.entries), batch.truncated, batch.totalRead))
            }
            is AppResult.Error -> AppResult.Error(r.error)
            is AppResult.Loading -> AppResult.Loading
        }

    suspend fun apply(config: RouterConfig, ops: List<LoggingOp>): AppResult<ApplyOutcome> =
        conn.execute(config, kind = RouterOpKind.BULK) { api ->
            val before = readConfigOn(api)
            var applied = 0
            var failure: String? = null
            for (op in ops) {
                try { exec(api, op); applied++ } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.message ?: e.javaClass.simpleName; break }
            }
            // إعادة القراءة دائماً (حتى عند الفشل) لمعرفة الحالة الفعلية؛ تعذّرها = لا تحقق
            val after = try { readConfigOn(api) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (after == null) {
                ApplyOutcome(ExecState.NEEDS_REVIEW, ops.map { OpVerification(it, VerifyStatus.MISSING, "re-read failed") }, applied, failure ?: "re-read failed", null)
            } else {
                val v = LoggingVerifier.verify(ops, before, after)
                val state = if (failure != null) ExecState.FAILED else LoggingVerifier.overall(v)
                ApplyOutcome(state, v, applied, failure, after)
            }
        }

    private suspend fun exec(api: RouterApi, op: LoggingOp) {
        when (op) {
            is LoggingOp.AddRule -> api.add(RULES_PATH, buildMap {
                put("topics", op.topics.joinToString(",")); put("action", op.action)
                if (op.prefix.isNotBlank()) put("prefix", op.prefix)
            })
            is LoggingOp.SetRule -> api.set(RULES_PATH, op.id, op.props)
            is LoggingOp.RemoveRule -> check(api.remove(RULES_PATH, op.id)) { "remove rejected" }
            is LoggingOp.AddAction -> api.add(ACTIONS_PATH, buildMap { put("name", op.name); put("target", op.target); putAll(op.props) })
            is LoggingOp.SetAction -> api.set(ACTIONS_PATH, op.id, op.props)
            is LoggingOp.RemoveAction -> check(api.remove(ACTIONS_PATH, op.id)) { "remove rejected" }
        }
    }

    companion object {
        const val RULES_PATH = "/system/logging"
        const val ACTIONS_PATH = "/system/logging/action"
        const val MAX_KEEP = 3_000
    }
}
