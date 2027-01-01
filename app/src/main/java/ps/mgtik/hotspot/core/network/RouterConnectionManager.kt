package ps.mgtik.hotspot.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * RouterConnectionManager - المدير المركزي لدورة حياة اتصال RouterOS (§14 - §21)
 *
 * يدعم RouterOS 7.x (REST) و6.x (API الثنائي). في وضع AUTO تُجرَّب REST أولاً ثم API إن لم تتوفر،
 * ويُخزَّن الاتصال الناجح (مع TTL) فلا يُعاد الاكتشاف في كل طلب.
 */
@Singleton
class RouterConnectionManager @Inject constructor(
    private val restClient: RouterOsRestClient
) {
    // تُقرأ من خيوط متعددة (الساغا تنفّذ عدة طلبات متوازية، والواجهة تستعلم isConnected) فتُعلَّم @Volatile
    @Volatile private var activeApi: RouterApi? = null
    @Volatile private var lastUsedTimestamp: Long = 0
    @Volatile private var currentConfig: RouterConfig? = null
    @Volatile private var isLastConnectionHealthy: Boolean = false
    // آخر وسيلة نقل نجح بها الاكتشاف التلقائي لهذا الإعداد بالذات: راوتر v6 (أو v7 بلا www) لا يُعاد انتظار مهلة REST في كل إعادة اتصال
    @Volatile private var autoResolved: Pair<RouterConfig, RouterConnectionType>? = null
    private val mutex = Mutex()

    /**
     * بوابة العمليات التشغيلية: غير null = الراوتر غير متاح الآن (منقطع/وضع غير متصل/غير مُهيّأ) فتُرفض الطلبات فوراً
     * قبل أي اتصال بدل انتظار مهلة جديدة. يضبطها مدير الحالة المركزي وحده؛ الفحص والمراقبة يتجاوزانها (bypassGate).
     */
    @Volatile private var gateError: ApiError? = null
    /** يميّز العمليات التي بدأت قبل إغلاق/تبديل بوابة الجلسة عن العمليات الجديدة. */
    @Volatile private var gateGeneration: Long = 0

    @Synchronized
    fun setOperationGate(error: ApiError?) {
        if (error != null) gateGeneration++
        gateError = error
    }

    /** عدد العمليات التشغيلية الجارية الآن (غير الفحص). المراقب المركزي يتجنّب إسقاط الاتصال/فحصه وعملية تعمل عليه. */
    private val inFlight = AtomicInteger(0)
    fun hasOperationInFlight(): Boolean = inFlight.get() > 0

    /** عملية ثقيلة (BULK) واحدة في كل مرة: عمليتان ثقيلتان متوازيتان على اتصال واحد تتنافسان وتنتهيان بمهلة كلية. */
    private val bulkPermit = Semaphore(1)

    // tryEmit بمخزن صغير: emit المعلِّق كان يُنفَّذ داخل القفل، فمشترك بطيء كان يجمّد كل طلبات الراوتر
    private val _connectionEvents = MutableSharedFlow<ConnectionEvent>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val connectionEvents: SharedFlow<ConnectionEvent> = _connectionEvents.asSharedFlow()

    /** مراقب مركز العمليات (اختياري). null = لا قياس ولا أي تكلفة إضافية. يُضبط مرة عند الإقلاع. */
    @Volatile var observer: RouterCallObserver? = null

    suspend fun <T> execute(
        config: RouterConfig,
        bypassGate: Boolean = false,
        kind: RouterOpKind = RouterOpKind.STANDARD,
        block: suspend (RouterApi) -> T
    ): AppResult<T> {
        val obs = observer ?: return executeCore(config, bypassGate, kind, null, block)
        val started = System.currentTimeMillis()
        val meta = ExecMeta(obs, bypassGate, kind, config.host, kotlin.coroutines.coroutineContext)
        val result = try {
            executeCore(config, bypassGate, kind, meta, block)
        } catch (e: CancellationException) {
            report(obs, meta, started, null, cancelled = true)
            throw e
        }
        report(obs, meta, started, (result as? AppResult.Error)?.error, cancelled = false)
        return result
    }

    private fun report(obs: RouterCallObserver, meta: ExecMeta, startedMs: Long, error: ApiError?, cancelled: Boolean) {
        try {
            obs.executeFinished(RouterExecuteResult(startedMs, System.currentTimeMillis() - startedMs, meta.bypassGate, meta.opKind, meta.host, meta.context, error, meta.calls.get(), cancelled, meta.executeId))
        } catch (_: Throwable) { /* المراقبة لا تؤثر على نتيجة الطلب */ }
    }

    private suspend fun <T> executeCore(
        config: RouterConfig,
        bypassGate: Boolean,
        kind: RouterOpKind,
        meta: ExecMeta?,
        block: suspend (RouterApi) -> T
    ): AppResult<T> {
        if (!bypassGate) gateError?.let { return AppResult.Error(it) }
        // لقطة جيل البوابة: لا نسمح لطلب انتظر دور التنفيذ أن يفتح جلسة بعد تسجيل الخروج/الانقطاع،
        // حتى لو أُعيد فتح البوابة قبل أن يصل دوره.
        val operationGateGeneration = gateGeneration
        // كل عمل الراوتر (اتصال + تبادل + فك JSON) على Dispatchers.IO لا على خيط الاستدعاء (قد يكون الرئيسي)،
        // بمهلة قراءة حسب النوع ومهلة كلية تمنع استمرار العملية بلا حدود
        val counted = !bypassGate
        if (counted) inFlight.incrementAndGet()
        val result = try {
            withContext(Dispatchers.IO + RouterOpTimeout(kind)) {
                withTimeoutOrNull(kind.totalTimeoutMs) {
                    if (kind == RouterOpKind.BULK) {
                        // انتظار الدور محدود بسقف خاص (ضمن المهلة الكلية للعملية)
                        val got = withTimeoutOrNull(BULK_WAIT_MS) { bulkPermit.acquire(); true } == true
                        if (!got) return@withTimeoutOrNull AppResult.Error(ApiError.timeout())
                        try { executeInternal(config, meta, bypassGate, operationGateGeneration, block) } finally { bulkPermit.release() }
                    } else executeInternal(config, meta, bypassGate, operationGateGeneration, block)
                }
            }
        } finally {
            if (counted) inFlight.decrementAndGet()
        } ?: run {
            // اتصال قائم وسليم حتى هذه العملية = بلغت سقفها الكلي لطولها (لا مشكلة اتصال): رسالة واضحة ولا إبلاغ للمراقب
            val connectionWasAlive = activeApi?.isUsable() == true && isLastConnectionHealthy
            // لا نُسقط activeApi هنا بلا هوية: قد يكون طلب أحدث قد أنشأ جلسة جديدة بعد بدء هذه المهلة.
            // الإلغاء التعاوني يوقف الطلب القديم، والطلب التالي يتحقق من صلاحية الاتصال قبل إعادة استخدامه.
            AppResult.Error(if (connectionWasAlive) ApiError.operationTimeout() else ApiError.timeout())
        }
        // فشل اتصال حقيقي أثناء عملية تشغيلية: نبلّغ المراقب المركزي ليتحقق فوراً (لا ينتظر دورته)
        if (!bypassGate && result is AppResult.Error && ApiError.isRouterConnectivityCode(result.error.code)) {
            _connectionEvents.tryEmit(ConnectionEvent.OperationFailed(result.error))
        }
        return result
    }

    private suspend fun <T> executeInternal(
        config: RouterConfig,
        meta: ExecMeta?,
        bypassGate: Boolean,
        operationGateGeneration: Long,
        block: suspend (RouterApi) -> T
    ): AppResult<T> {
        val api = try {
            mutex.withLock {
                if (!bypassGate && (gateGeneration != operationGateGeneration || gateError != null)) {
                    throw RouterApiException(gateError ?: ApiError.routerOffline())
                }
                val connected = getOrConnect(config)
                // قد تُغلق البوابة أثناء إنشاء الاتصال؛ لا نُعيد اتصالاً أنشأه طلب قديم بعد انتهاء الجلسة.
                if (!bypassGate && (gateGeneration != operationGateGeneration || gateError != null)) {
                    if (activeApi === connected) {
                        connected.close()
                        activeApi = null
                        currentConfig = null
                        isLastConnectionHealthy = false
                    }
                    throw RouterApiException(gateError ?: ApiError.routerOffline())
                }
                connected
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RouterApiException) {
            if (e.error.code != ApiError.CODE_ROUTER_OFFLINE) dropApi(null)
            return AppResult.Error(e.error)
        } catch (e: Exception) {
            // فشل إنشاء الاتصال لا يملك حق إسقاط اتصال أحدث ربما أنشأه طلب متزامن بعد انتهاء هذه المحاولة.
            // getOrConnect ينظف النقل القديم بنفسه قبل محاولة الفتح، وdropApi(api) أدناه يقيّد الإسقاط بهوية النقل.
            return AppResult.Error(ApiError.mapThrowable(e))
        }

        return try {
            val result = block(if (meta != null) ObservedRouterApi(api, meta) else api)
            isLastConnectionHealthy = true
            AppResult.Success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RouterCommandRejected) {
            // الراوتر رفض هذا الأمر فقط؛ الاتصال سليم ولا يُسقط
            isLastConnectionHealthy = true
            AppResult.Error(
                ApiError(code = ApiError.CODE_ROUTER_REJECTED, message = e.routerMessage, retryable = false)
            )
        } catch (e: RouterApiException) {
            // لا نُسقط النقل عند رفض صلاحية (403) أو خطأ خادم (5xx): هذه لا تعني أن الجلسة/المقبس مات.
            // نُسقطه فقط عند خطأ اتصال/مصادقة مصنَّف، كي لا تقطع استجابة عابرة طلبات REST المتوازية.
            if (ApiError.isRouterConnectivityCode(e.error.code)) dropApi(api)
            AppResult.Error(e.error)
        } catch (e: Exception) {
            val error = ApiError.mapThrowable(e)
            // أخطاء التحويل/البيانات أو أخطاء التطبيق لا تعني موت المقبس؛ لا نقطع الجلسة بسببها.
            if (ApiError.isRouterConnectivityCode(error.code)) dropApi(api)
            AppResult.Error(error)
        }
    }

    /**
     * يُسقط الاتصال المخزَّن، لكن فقط إن كان هو الذي فشل بنفسه ([failed]؛ null = الفشل قبل الحصول على اتصال).
     * طلبات متوازية على اتصال قديم قد تفشل بعد أن أُنشئ اتصال جديد سليم؛ إسقاطه كان يقطع الطلبات الجارية للجميع بلا سبب.
     */
    private suspend fun dropApi(failed: RouterApi?) {
        mutex.withLock {
            if (failed == null || activeApi === failed) {
                activeApi?.close()
                activeApi = null
                currentConfig = null
                isLastConnectionHealthy = false
            }
        }
    }

    private suspend fun getOrConnect(config: RouterConfig): RouterApi {
        val now = System.currentTimeMillis()

        val existing = activeApi
        if (existing != null &&
            existing.isUsable() &&
            config.sameEndpoint(currentConfig) &&
            (now - lastUsedTimestamp) < NetworkConfig.ROUTER_CONNECTION_TTL_MS
        ) {
            lastUsedTimestamp = now
            return existing
        }

        val isReconnect = existing != null && config.sameEndpoint(currentConfig)
        existing?.close()
        activeApi = null
        currentConfig = null

        val api = open(config)
        activeApi = api
        currentConfig = config
        lastUsedTimestamp = now

        if (isReconnect) {
            _connectionEvents.tryEmit(ConnectionEvent.AutoReconnected)
        }

        return api
    }

    /** نقطة حقن للاختبارات فقط: إن عُيّنت تُستعمل بدل فتح اتصال REST/API حقيقي. لا تُضبط في الإنتاج. */
    @Volatile internal var apiOverride: RouterApi? = null

    private suspend fun open(config: RouterConfig): RouterApi = apiOverride ?: when (config.connectionType) {
        RouterConnectionType.REST -> RestRouterApi(restClient.createClient(config), config.port)
        RouterConnectionType.API -> BinaryRouterApi.connect(config)
        RouterConnectionType.AUTO -> openAuto(config)
    }

    /**
     * REST أولاً (RouterOS 7.1+)، وإن لم تتوفر (لا خدمة www / 404 / انقطاع) فـ API الثنائي (RouterOS 6.x).
     * رفض المصادقة في REST يوقف الاكتشاف فوراً: كلمة المرور خاطئة ولا جدوى من تجربة وسيلة أخرى.
     */
    private suspend fun openAuto(config: RouterConfig): RouterApi {
        // وسيلة ناجحة سابقاً لنفس الإعداد: API أولاً (بلا انتظار مهلة REST)؛ أي فشل غير المصادقة يعيدنا للاكتشاف الكامل
        if (autoResolved?.takeIf { config.sameEndpoint(it.first) }?.second == RouterConnectionType.API) {
            try {
                return BinaryRouterApi.connect(config)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if ((e as? RouterApiException)?.error?.code == ApiError.CODE_ROUTER_AUTH_FAILED) throw e
                autoResolved = null
            }
        }

        val rest = RestRouterApi(restClient.createClient(config), config.port)
        val restError: ApiError = try {
            rest.printSingle("/system/resource")
            autoResolved = config to RouterConnectionType.REST
            return rest
        } catch (e: CancellationException) {
            rest.close()
            throw e
        } catch (e: Exception) {
            rest.close()
            (e as? RouterApiException)?.error ?: ApiError.mapThrowable(e)
        }
        if (restError.code == ApiError.CODE_ROUTER_AUTH_FAILED) throw RouterApiException(restError)

        try {
            val api = BinaryRouterApi.connect(config)
            autoResolved = config to RouterConnectionType.API
            return api
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val apiError = (e as? RouterApiException)?.error ?: ApiError.mapThrowable(e)
            // فشل REST لأن المنفذ/الخدمة مغلقة أو المسار غير موجود (404): REST ليس وسيلة هذا الراوتر (غالباً v6)،
            // فخطأ API الثنائي هو السبب الأساسي؛ وكذلك خطأ المصادقة منه. غير ذلك (مهلة/TLS/5xx...) خطأ REST يبقى الأدق.
            val restNotApplicable = restError.code == ApiError.CODE_ROUTER_PORT_CLOSED ||
                restError.code == ApiError.CODE_ROUTER_REST_UNAVAILABLE
            throw RouterApiException(
                if (apiError.code == ApiError.CODE_ROUTER_AUTH_FAILED || restNotApplicable) apiError else restError
            )
        }
    }

    fun isConnected(): Boolean {
        return activeApi?.isUsable() == true &&
                isLastConnectionHealthy &&
                (System.currentTimeMillis() - lastUsedTimestamp) < NetworkConfig.ROUTER_CONNECTION_TTL_MS
    }

    fun disconnect() {
        activeApi?.close()
        activeApi = null
        currentConfig = null
        isLastConnectionHealthy = false
    }

    /** إسقاط الاتصال المخزَّن تحت القفل (آمن أثناء وجود طلبات جارية)؛ يُستعمل عند انقطاع مؤكَّد أو تغيّر الجلسة. */
    suspend fun reset() = dropApi(null)

    private companion object { const val BULK_WAIT_MS = 60_000L }

    sealed class ConnectionEvent {
        object AutoReconnected : ConnectionEvent()
        /** فشل اتصال (شبكة/مهلة/مصادقة/خدمة) في عملية تشغيلية؛ لا يشمل رفض الراوتر لأمر بعينه. */
        data class OperationFailed(val error: ApiError) : ConnectionEvent()
    }
}
