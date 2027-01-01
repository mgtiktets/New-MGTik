package ps.mgtik.hotspot.core.network

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import ps.mgtik.hotspot.core.result.ApiError
import kotlin.coroutines.coroutineContext

/**
 * RestRouterApi - RouterOS 7.1+ عبر REST (www / www-ssl). المسارات تُسبق بـ /rest.
 */
internal class RestRouterApi(
    private val client: HttpClient,
    override val port: Int
) : RouterApi {

    override val kind: RouterConnectionType = RouterConnectionType.REST

    /** مهلة الطلب حسب نوع العملية الجارية (سياق الكوروتين)؛ null = مهلة العميل الافتراضية. */
    private suspend fun opTimeoutMs(): Long? = coroutineContext[RouterOpTimeout]?.kind?.readTimeoutMs

    private fun HttpRequestBuilder.withOpTimeout(ms: Long?) {
        if (ms != null) timeout { requestTimeoutMillis = ms; socketTimeoutMillis = ms }
    }

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> {
        val t = opTimeoutMs()
        val response = client.get("/rest$path") {
            withOpTimeout(t)
            query.forEach { (k, v) -> parameter(k, v) }
            if (props.isNotEmpty()) parameter(".proplist", props.joinToString(","))
        }.requireCrudSuccess(path)
        // المسارات المفردة (system/resource) تعيد كائناً، والقوائم تعيد مصفوفة
        return when (val element = routerJson.parseToJsonElement(response.bodyAsText())) {
            is JsonArray -> element.map { it.jsonObject }
            is JsonObject -> listOf(element)
            else -> throw RouterApiException(ApiError.httpError(response.status.value, "Unexpected router response shape"))
        }
    }

    override suspend fun add(path: String, attrs: Map<String, Any?>) {
        val t = opTimeoutMs()
        client.put("/rest$path") { withOpTimeout(t); setBody(attrs.toRouterJson()) }.requireCrudSuccess(path)
    }

    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) {
        val t = opTimeoutMs()
        val id = restRef(path, ref)
        client.patch("/rest$path/$id") { withOpTimeout(t); setBody(attrs.toRouterJson()) }.requireCrudSuccess(path)
    }

    override suspend fun setSingle(path: String, attrs: Map<String, Any?>) {
        val t = opTimeoutMs()
        // القوائم المفردة (/ip/dns، /ppp/aaa) بلا سجلات: PATCH بلا .id يُرفض بـ 400، فيُنفَّذ أمر set عبر POST
        client.post("/rest$path/set") { withOpTimeout(t); setBody(attrs.toRouterJson()) }.requireCrudSuccess(path)
    }

    override suspend fun remove(path: String, ref: String): Boolean {
        val t = opTimeoutMs()
        val id = try { restRef(path, ref) } catch (e: RouterCommandRejected) { return false }
        val response = client.delete("/rest$path/$id") { withOpTimeout(t) }
        if (response.status == HttpStatusCode.NotFound) return false
        response.requireCrudSuccess(path)
        return true
    }

    /**
     * اسم يحوي «/» أو «#» أو «?» أو «%» أو مسافة لا يصلح جزءاً من رابط REST (مثل flash/x.backup): يُحوَّل إلى .id أولاً
     * كما يفعل API الثنائي. غير الموجود يبقى كما هو فيرد الراوتر 404.
     */
    private suspend fun restRef(path: String, ref: String): String {
        if (ref.startsWith("*") || ref.none { it in "/#?% " }) return ref
        val row = print(path, query = mapOf("name" to ref), props = listOf(".id", "name")).firstOrNull { it.string("name") == ref }
        return row?.string(".id") ?: throw RouterCommandRejected(NOT_FOUND_MESSAGE)
    }

    override suspend fun command(path: String, attrs: Map<String, Any?>) { commandRows(path, attrs) }

    override suspend fun commandRows(path: String, attrs: Map<String, Any?>): List<JsonObject> {
        val t = opTimeoutMs()
        val response = client.post("/rest$path") { withOpTimeout(t); setBody(attrs.toRouterJson()) }.requireCrudSuccess(path)
        // نجاح الأمر لا يتوقف على شكل الرد: رد فارغ أو غير JSON = لا صفوف
        return runCatching {
            when (val element = routerJson.parseToJsonElement(response.bodyAsText())) {
                is JsonArray -> element.filterIsInstance<JsonObject>()
                is JsonObject -> listOf(element).filter { it.isNotEmpty() }
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun action(path: String, action: String, ref: String?) {
        val t = opTimeoutMs()
        client.post("/rest$path/$action") {
            withOpTimeout(t)
            if (ref != null) setBody(mapOf<String, Any?>("numbers" to ref).toRouterJson())
        }.requireCrudSuccess(path)
    }

    /**
     * أوامر القراءة التي تعيد صفوفاً (POST على مسار الأمر). قائمة مغلقة عمداً: لا يتحول raw() إلى منفّذ أوامر عام
     * على REST، وما عداها يبقى غير مدعوم كما كان.
     */
    override suspend fun raw(path: String, attrs: Map<String, String>, query: Map<String, String>): List<JsonObject> {
        if (path !in READ_COMMANDS || query.isNotEmpty()) throw UnsupportedOperationException("raw() is not supported over REST for $path")
        val t = opTimeoutMs()
        val response = client.post("/rest$path") { withOpTimeout(t); setBody(attrs.toRouterJson()) }.requireCrudSuccess(path)
        return when (val element = routerJson.parseToJsonElement(response.bodyAsText())) {
            is JsonArray -> element.map { it.jsonObject }
            is JsonObject -> listOf(element)
            else -> emptyList()
        }
    }

    override fun close() = client.close()

    /**
     * نتيجة أي عملية CRUD (قراءة/إضافة/تعديل/حذف/أمر):
     * 401 مصادقة، 403 صلاحيات، 5xx عطل خادم قابل لإعادة المحاولة (لا رفض أمر)،
     * 404 = «المسار/العنصر غير موجود» ← [RouterCommandRejected] بنص موحّد مع `no such command` في API الثنائي، فلا تُسقط الجلسة (dropApi)،
     * وأي 4xx آخر رفض لهذا الأمر بنص الراوتر (مثل «already have such user»).
     * 404 على مسار فحص النقل [PROBE_PATH] وحده يعني أن خدمة REST غير متاحة (ERR_ROUTER_REST_UNAVAILABLE) وهو حصراً مرحلة اكتشاف النقل.
     */
    private suspend fun HttpResponse.requireCrudSuccess(path: String): HttpResponse {
        val code = status.value
        if (code in 200..299) return this
        if (path == PROBE_PATH) return requireRouterSuccess()
        throw when {
            status == HttpStatusCode.Unauthorized -> RouterApiException(ApiError.routerAuthFailed())
            // 403: المستخدم صادق لكن صلاحياته لا تكفي (سياسة المجموعة)
            status == HttpStatusCode.Forbidden -> RouterApiException(ApiError.routerPermissionDenied())
            status == HttpStatusCode.NotFound -> RouterCommandRejected(NOT_FOUND_MESSAGE)
            code in 500..599 -> RouterApiException(ApiError.httpError(code, "Router returned HTTP $code"))
            else -> RouterCommandRejected(runCatching { bodyAsText() }.getOrDefault("").take(160).ifBlank { "HTTP $code" })
        }
    }

    private companion object {
        /** مسار فحص النقل في openAuto/فحص الاتصال؛ موجود دائماً في RouterOS 7.1+ فغيابه = لا خدمة REST. */
        const val PROBE_PATH = "/system/resource"
        val READ_COMMANDS = setOf(
            "/ping", "/interface/ethernet/monitor", "/interface/monitor-traffic",
            "/interface/bridge/monitor", "/interface/bridge/port/monitor", "/radius/monitor"
        )
        /** نفس صياغة trap الراوتر في API الثنائي ليظهر رفض «غير موجود» بنص واحد عبر وسيلتي النقل. */
        const val NOT_FOUND_MESSAGE = "no such command or directory (not found)"
    }
}
