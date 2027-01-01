package ps.mgtik.hotspot.core.network

import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.result.ApiError
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

/**
 * مراقب اختياري لطلبات الراوتر (يُضبط من مركز العمليات). لا يغيّر أي سلوك: كل استدعاء له محروس بـ try/catch،
 * وغيابه (null) = المسار القديم نفسه بلا أي تكلفة. لا يعيد المحاولة ولا يفتح اتصالاً ولا يعدّل الطلبات.
 */
interface RouterCallObserver {
    /** يُستدعى قبل إرسال طلب RouterApi واحد؛ يرجع رمزاً يُمرَّر إلى [callFinished]. */
    fun callStarted(info: RouterCallInfo): Long
    fun callFinished(token: Long, info: RouterCallInfo, result: RouterCallResult)
    /** نهاية عملية execute كاملة (تشمل ما فشل قبل أي طلب: بوابة مغلقة، فشل اتصال، مهلة). */
    fun executeFinished(result: RouterExecuteResult)
}

data class RouterCallInfo(
    val method: String,
    val path: String,
    val ref: String?,
    val query: Map<String, String>,
    val props: List<String>,
    val attrs: Map<String, Any?>?,
    val transport: RouterConnectionType,
    val port: Int,
    val host: String,
    val bypassGate: Boolean,
    val opKind: RouterOpKind,
    val context: CoroutineContext,
    val startedAtMs: Long,
    /** يجمع كل طلبات execute الواحد (يُستعمل معرّف ارتباط تلقائياً حين لا يوجد OpsCorrelation). */
    val executeId: String
)

enum class RouterCallOutcome { SUCCESS, REJECTED, FAILED, CANCELLED }

data class RouterCallResult(
    val durationMs: Long,
    val outcome: RouterCallOutcome,
    val error: ApiError? = null,
    val rows: List<JsonObject>? = null,
    val note: String? = null,
    val throwable: Throwable? = null
)

data class RouterExecuteResult(
    val startedAtMs: Long,
    val durationMs: Long,
    val bypassGate: Boolean,
    val opKind: RouterOpKind,
    val host: String,
    val context: CoroutineContext,
    /** null = نجحت العملية. */
    val error: ApiError?,
    /** عدد طلبات RouterApi التي سُجّلت داخلها (0 = فشلت قبل أي طلب). */
    val callCount: Int,
    val cancelled: Boolean,
    val executeId: String
)

/** بيانات العملية المشتركة بين كل طلبات الـ execute الواحد. */
internal class ExecMeta(
    val observer: RouterCallObserver,
    val bypassGate: Boolean,
    val opKind: RouterOpKind,
    val host: String,
    val context: CoroutineContext,
    val calls: AtomicInteger = AtomicInteger(),
    val executeId: String = java.util.UUID.randomUUID().toString()
)

/** مغلِّف شفاف حول [RouterApi] يبلّغ المراقب بكل طلب: البدء، الانتهاء، المدة، الرد/الخطأ. يعيد رمي كل استثناء كما هو. */
internal class ObservedRouterApi(private val delegate: RouterApi, private val meta: ExecMeta) : RouterApi {

    override val kind: RouterConnectionType get() = delegate.kind
    override val port: Int get() = delegate.port
    override fun isUsable(): Boolean = delegate.isUsable()
    override fun close() = delegate.close()
    override val pagingSupport: PagingSupport get() = delegate.pagingSupport

    private suspend fun <T> observe(
        method: String, path: String, ref: String? = null, query: Map<String, String> = emptyMap(), props: List<String> = emptyList(),
        attrs: Map<String, Any?>? = null, rows: (T) -> List<JsonObject>? = { null }, note: (T) -> String? = { null }, block: suspend () -> T
    ): T {
        val started = System.currentTimeMillis()
        val info = RouterCallInfo(method, path, ref, query, props, attrs, delegate.kind, delegate.port, meta.host, meta.bypassGate, meta.opKind, meta.context, started, meta.executeId)
        meta.calls.incrementAndGet()
        val token = try { meta.observer.callStarted(info) } catch (_: Throwable) { -1L }
        try {
            val r = block()
            finish(token, info, RouterCallResult(System.currentTimeMillis() - started, RouterCallOutcome.SUCCESS, rows = runCatching { rows(r) }.getOrNull(), note = runCatching { note(r) }.getOrNull()))
            return r
        } catch (e: kotlinx.coroutines.CancellationException) {
            finish(token, info, RouterCallResult(System.currentTimeMillis() - started, RouterCallOutcome.CANCELLED, throwable = e))
            throw e
        } catch (e: RouterCommandRejected) {
            finish(token, info, RouterCallResult(System.currentTimeMillis() - started, RouterCallOutcome.REJECTED, ApiError(code = ApiError.CODE_ROUTER_REJECTED, message = e.routerMessage, retryable = false), throwable = e))
            throw e
        } catch (e: RouterApiException) {
            finish(token, info, RouterCallResult(System.currentTimeMillis() - started, RouterCallOutcome.FAILED, e.error, throwable = e))
            throw e
        } catch (e: Exception) {
            finish(token, info, RouterCallResult(System.currentTimeMillis() - started, RouterCallOutcome.FAILED, runCatching { ApiError.mapThrowable(e) }.getOrNull(), throwable = e))
            throw e
        }
    }

    private fun finish(token: Long, info: RouterCallInfo, r: RouterCallResult) { try { meta.observer.callFinished(token, info, r) } catch (_: Throwable) { } }

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> =
        observe("print", path, query = query, props = props, rows = { it }) { delegate.print(path, query, props) }

    override suspend fun printPage(path: String, query: Map<String, String>, props: List<String>, request: PageRequest): RouterPage<JsonObject> =
        observe("printPage", path, query = query, props = props, rows = { it.rows }, note = { "transferredRows=${it.transferredRows} mode=${it.mode}" }) { delegate.printPage(path, query, props, request) }

    override suspend fun add(path: String, attrs: Map<String, Any?>) = observe("add", path, attrs = attrs) { delegate.add(path, attrs) }
    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) = observe("set", path, ref = ref, attrs = attrs) { delegate.set(path, ref, attrs) }
    override suspend fun setSingle(path: String, attrs: Map<String, Any?>) = observe("setSingle", path, attrs = attrs) { delegate.setSingle(path, attrs) }
    override suspend fun remove(path: String, ref: String): Boolean = observe("remove", path, ref = ref, note = { "removed=$it" }) { delegate.remove(path, ref) }
    override suspend fun action(path: String, action: String, ref: String?) = observe("action:$action", path, ref = ref) { delegate.action(path, action, ref) }
    override suspend fun command(path: String, attrs: Map<String, Any?>) = observe("command", path, attrs = attrs) { delegate.command(path, attrs) }
    override suspend fun commandRows(path: String, attrs: Map<String, Any?>): List<JsonObject> =
        observe("command", path, attrs = attrs, rows = { it }) { delegate.commandRows(path, attrs) }
    override suspend fun raw(path: String, attrs: Map<String, String>, query: Map<String, String>): List<JsonObject> =
        observe("raw", path, query = query, attrs = attrs, rows = { it }) { delegate.raw(path, attrs, query) }
}
