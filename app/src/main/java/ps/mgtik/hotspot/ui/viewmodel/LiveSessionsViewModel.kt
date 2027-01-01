package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.hotspot.HotspotSource
import ps.mgtik.hotspot.data.userman.LiveRegistry
import ps.mgtik.hotspot.data.userman.LiveSessionRegistry
import ps.mgtik.hotspot.domain.model.ActiveSession
import ps.mgtik.hotspot.domain.model.DisconnectOutcome
import ps.mgtik.hotspot.domain.model.LiveSession
import ps.mgtik.hotspot.domain.model.LiveSnapshot
import ps.mgtik.hotspot.domain.usecase.DisconnectSessionUseCase
import ps.mgtik.hotspot.domain.usecase.GetLiveSessionsUseCase
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import ps.mgtik.hotspot.domain.usecase.ActiveSessionRules
import ps.mgtik.hotspot.domain.usecase.GetSessionStateUseCase
import ps.mgtik.hotspot.domain.usecase.LivePollPolicy
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

/** مصدر الأرقام المعروضة: LIVE = آخر جلب نجح، CACHED = آخر جلب فشل فنعرض آخر نتيجة ناجحة (قديمة) مُعلَّمة صراحةً. */
enum class LiveDataSource { NONE, LIVE, CACHED }

data class LiveSessionsUiState(
    val sessions: List<LiveSession> = emptyList(),
    /** سجل الجلسات (مفتاحه sessionId) وملخصه المشتق؛ يتغير إصداره فقط حين يتغير شيء فعلاً. */
    val registry: LiveRegistry = LiveRegistry(),
    /** وقت آخر جلب ناجح (ملّي ثانية)؛ null = لم ينجح أي جلب بعد (لا أرقام تُعرض). */
    val lastSuccessAt: Long? = null,
    val source: LiveDataSource = LiveDataSource.NONE,
    /** جلب جارٍ الآن (تحميل أول أو تحديث). */
    val isRefreshing: Boolean = false,
    /** خطأ آخر محاولة جلب؛ null عند النجاح. */
    @StringRes val errorResId: Int? = null,
    /** true = الخطأ انقطاع اتصال بالراوتر/عدم تهيئته؛ false = فشل جلب البيانات نفسها. */
    val errorIsConnectivity: Boolean = false,
    /** معرّف الجلسة التي يُنفَّذ فصلها الآن (يمنع الضغط المتكرر). */
    val disconnectingId: String? = null,
    @StringRes val messageResId: Int? = null,
    /** اسم المستخدم لتنسيق رسالة النتيجة (%1$s). */
    val messageArg: String? = null,
    val messageIsError: Boolean = false,
    /** جلسات Hotspot النشطة كما قرئت آخر مرة (قبل إسقاط ما يطابق جلسة User Manager)؛ تُدمج في [active]. */
    val hotspotSessions: List<ActiveSession> = emptyList(),
    /** وقت آخر قراءة ناجحة لجلسات Hotspot؛ null = لم تنجح أي قراءة (القائمة الموحّدة جزئية: User Manager وحده). */
    val hotspotLastSuccessAt: Long? = null,
    /** NONE = لا قراءة ناجحة، LIVE = آخر قراءة نجحت، CACHED = آخر قراءة فشلت فنعرض آخر نتيجة ناجحة (قديمة). */
    val hotspotSource: LiveDataSource = LiveDataSource.NONE,
    @StringRes val hotspotErrorResId: Int? = null,
    /**
     * القائمة الموحّدة للمتصلين الآن (User Manager + Hotspot بلا عدّ مزدوج): مصدر وحيد لعدد Overview وعناصر شاشة الجلسات النشطة.
     * تُحسب بـ [ActiveSessionRules.merge] عند كل تغيّر في أي من المصدرين.
     */
    val active: List<ActiveSession> = emptyList(),
    /** true فقط للحالة المشتركة بين Overview وشاشة الجلسات النشطة؛ حالة مستخدم واحد ([UserLiveSessionsViewModel]) لا تقرأ Hotspot فلا تُوصَف بأنها جزئية. */
    val tracksHotspot: Boolean = false
) {
    val hasData: Boolean get() = lastSuccessAt != null
    /** الرقم الإجمالي المعروض؛ null = لا بيانات ناجحة بعد (تُعرض «—» لا صفر مضلل). */
    val activeCount: Int? get() = if (hasData) active.size else null
    /** true = القائمة تغطي المصدرين بقراءة حيّة؛ false = جزء من الأرقام (Hotspot) غير مؤكد الآن ويجب إعلان ذلك. */
    val coversHotspotLive: Boolean get() = hotspotSource == LiveDataSource.LIVE
    val hotspotPartial: Boolean get() = tracksHotspot && hasData && !coversHotspotLive
    /** مباشر بالكامل: User Manager وHotspot كلاهما من قراءة ناجحة حديثة. */
    val isFullyLive: Boolean get() = source == LiveDataSource.LIVE && (!tracksHotspot || coversHotspotLive)
    val profileNames: List<String> get() = registry.summary.profileNames
}

/**
 * LiveSessionsViewModel - المتصلون الآن من RouterOS عبر الخدمات الحالية (RouterConnectionManager)، مشترك بين
 * بطاقة Overview وشاشة المستخدمين النشطين.
 *
 * التحديث الدوري يعمل فقط ما دامت شاشة مرئية: كل شاشة تستدعي [acquire] عند ظهورها و[release] عند اختفائها أو ذهاب
 * التطبيق للخلفية؛ عند بلوغ العدّاد صفراً يُلغى الطلب الجاري ولا يبقى مؤقّت. حلقة واحدة متسلسلة تمنع تداخل الجلبات،
 * والتحديث اليدوي يوقظها فوراً دون طلب موازٍ. الأرقام المخزنة في الذاكرة فقط (لا تُعرض كمباشرة أبداً).
 */
@HiltViewModel
class LiveSessionsViewModel @Inject constructor(
    private val getLiveSessions: GetLiveSessionsUseCase,
    private val disconnectSession: DisconnectSessionUseCase,
    private val getRouterConfig: GetRouterConfigUseCase,
    private val getSessionState: GetSessionStateUseCase,
    private val auditRepository: IAuditRepository,
    private val hotspotSource: HotspotSource,
    private val routerState: ps.mgtik.hotspot.domain.repository.IRouterStateManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(LiveSessionsUiState(tracksHotspot = true))
    val uiState: StateFlow<LiveSessionsUiState> = _uiState.asStateFlow()

    private var holders = 0
    private var pollJob: Job? = null
    private val refreshNow = Channel<Unit>(Channel.CONFLATED)

    companion object {
        const val POLL_INTERVAL_MS = 15_000L
    }

    init {
        // عند استعادة الاتصال أو العودة من الخلفية، أي شاشة جلسات ظاهرة تطلب لقطة جديدة فوراً.
        routerState.events
            .onEach { event ->
                if (event is ps.mgtik.hotspot.domain.model.RouterStateEvent.Reconnected ||
                    event is ps.mgtik.hotspot.domain.model.RouterStateEvent.ConnectionResumed
                ) refresh()
            }
            .launchIn(viewModelScope)

        // خروج المستخدم: لا تبقى جلسات الراوتر في الذاكرة لمن يدخل بعده
        getSessionState()
            .map { it.isAuthenticated }
            .distinctUntilChanged()
            .onEach { authed ->
                if (!authed) {
                    _uiState.value = LiveSessionsUiState(tracksHotspot = true)
                }
            }
            .launchIn(viewModelScope)
    }

    fun acquire() {
        holders++
        if (holders == 1) {
            // العودة للشاشة: ما بين أيدينا من غيابها لا يُعدّ مباشراً حتى يؤكده أول جلب جديد
            if (_uiState.value.hasData) _uiState.value = _uiState.value.copy(
                source = LiveDataSource.CACHED,
                hotspotSource = if (_uiState.value.hotspotLastSuccessAt != null) LiveDataSource.CACHED else LiveDataSource.NONE
            )
            pollJob = viewModelScope.launch {
                var failures = 0
                // الأول بعد الفتح وما أيقظه تحديث يدوي = VISIBLE؛ ما أطلقه انتهاء الفاصل = استطلاع دوري BACKGROUND (حالة محلية للحلقة لا مشتركة)
                var background = false
                while (true) {
                    val t0 = System.nanoTime()
                    val ok = fetchOnce(background)
                    val tookMs = (System.nanoTime() - t0) / 1_000_000
                    failures = if (ok) 0 else failures + 1
                    // الفاصل يتسع مع بطء الراوتر ومع الفشل المتتالي (انظر LivePollPolicy)؛ التحديث اليدوي يوقظ الحلقة فوراً
                    val woken = withTimeoutOrNull(LivePollPolicy.nextDelayMs(tookMs, failures, POLL_INTERVAL_MS)) { refreshNow.receive(); true } == true
                    background = !woken
                }
            }
        }
    }

    fun release() {
        if (holders == 0) return
        holders--
        if (holders == 0) {
            pollJob?.cancel()
            pollJob = null
            _uiState.value = _uiState.value.copy(isRefreshing = false)
        }
    }

    /** تحديث يدوي: يوقظ الحلقة الجارية؛ لا طلب موازٍ لما هو جارٍ. */
    fun refresh() {
        if (holders > 0) refreshNow.trySend(Unit)
    }

    /** true = نجح الجلب. */
    private suspend fun fetchOnce(background: Boolean = false): Boolean {
        _uiState.value = _uiState.value.copy(isRefreshing = true)
        val config = try { getRouterConfig().first() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        val result: AppResult<LiveSnapshot> = when {
            config == null || config.host.isBlank() -> AppResult.Error(ApiError.routerNotConfigured())
            else -> try {
                getLiveSessions(config, background)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Error(ApiError.mapThrowable(e))
            }
        }
        // جلسات Hotspot تأتي من اللقطة نفسها (قراءة واحدة لـ /ip/hotspot/active في الدورة)؛ فشلها لا يُسقط القائمة ولا يُعدّ فشل الجلب
        // الجلسات الحية مصدرها الراوتر وتبقى في الذاكرة فقط: لا تسجيل لها في Firestore (سياسة التخزين)
        _uiState.value = when (result) {
            is AppResult.Success -> {
                val now = System.currentTimeMillis()
                val reg = LiveSessionRegistry.update(_uiState.value.registry, result.data.sessions, now)
                _uiState.value.copy(
                    registry = reg, sessions = reg.sessions, lastSuccessAt = now, source = LiveDataSource.LIVE,
                    isRefreshing = false, errorResId = null, errorIsConnectivity = false
                ).withHotspot(result.data, now).withActive()
            }
            is AppResult.Error -> {
                val tooOld = LiveSessionRegistry.isUnverifiableTooLong(_uiState.value.lastSuccessAt, System.currentTimeMillis())
                val base = (if (tooOld) _uiState.value.copy(
                    registry = LiveRegistry(), sessions = emptyList(), lastSuccessAt = null,
                    hotspotSessions = emptyList(), hotspotLastSuccessAt = null
                ) else _uiState.value).withStaleHotspot()
                base.copy(
                    // آخر نتيجة ناجحة (إن وُجدت) تبقى ظاهرة لكن مُعلَّمة «مخزنة»؛ لا تُقدَّم كمباشرة. بعد غياب طويل جداً
                    // يُفرَّغ السجل (غير معروف) بدل عرض جلسات قد تكون انتهت منذ ساعات.
                    source = if (base.hasData) LiveDataSource.CACHED else LiveDataSource.NONE,
                    isRefreshing = false,
                    errorResId = ErrorTranslator.resIdOf(result.error),
                    errorIsConnectivity = ApiError.isRouterConnectivityCode(result.error.code) ||
                        result.error.code == ApiError.CODE_ROUTER_NOT_CONFIGURED
                ).withActive()
            }
            is AppResult.Loading -> _uiState.value.copy(isRefreshing = false)
        }
        return result is AppResult.Success
    }

    /** يدمج جلسات Hotspot من اللقطة: النجاح يحدّث القائمة، والفشل يُبقي آخر نجاح مُعلَّماً «مخزناً» (أو يفرّغه إن طال غيابه). */
    private fun LiveSessionsUiState.withHotspot(snapshot: LiveSnapshot, now: Long): LiveSessionsUiState =
        if (snapshot.hotspot != null) copy(
            hotspotSessions = snapshot.hotspot,
            hotspotLastSuccessAt = now, hotspotSource = LiveDataSource.LIVE, hotspotErrorResId = null
        ) else withStaleHotspot(snapshot.hotspotError?.let { ErrorTranslator.resIdOf(it) } ?: hotspotErrorResId)

    private fun LiveSessionsUiState.withStaleHotspot(errorRes: Int? = hotspotErrorResId): LiveSessionsUiState {
        val tooOld = LiveSessionRegistry.isUnverifiableTooLong(hotspotLastSuccessAt, System.currentTimeMillis())
        val base = if (tooOld) copy(hotspotSessions = emptyList(), hotspotLastSuccessAt = null) else this
        return base.copy(
            hotspotSource = if (base.hotspotLastSuccessAt != null) LiveDataSource.CACHED else LiveDataSource.NONE,
            hotspotErrorResId = errorRes
        )
    }

    /** يعيد حساب القائمة الموحّدة من المصدرين؛ Hotspot لم تنجح قراءته قط ⇒ null (User Manager وحده، والواجهة تعلن أنه جزئي). */
    private fun LiveSessionsUiState.withActive(): LiveSessionsUiState =
        copy(active = ActiveSessionRules.merge(sessions, if (hotspotLastSuccessAt != null) hotspotSessions else null))

    /** فصل الجلسة الحالية فقط (لا تعطيل للحساب). الواجهة تطلب التأكيد قبل الاستدعاء. */
    fun disconnect(session: LiveSession) {
        if (_uiState.value.disconnectingId != null) return
        _uiState.value = _uiState.value.copy(disconnectingId = session.sessionId, messageResId = null)
        viewModelScope.launch {
            val config = try { getRouterConfig().first() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            val res: AppResult<DisconnectOutcome> = if (config == null || config.host.isBlank()) {
                AppResult.Error(ApiError.routerNotConfigured())
            } else try {
                disconnectSession(config, session.sessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Error(ApiError.mapThrowable(e))
            }
            _uiState.value = when (res) {
                is AppResult.Success -> {
                    auditRepository.logAction("DISCONNECT_SESSION", "Disconnected session of user ${session.username}", LogSeverity.INFO)
                    // تُزال فوراً من القائمة المعروضة؛ جلب التحقق التالي يؤكد حالة الراوتر الفعلية
                    val reg = LiveSessionRegistry.update(
                        _uiState.value.registry, _uiState.value.sessions.filterNot { it.sessionId == session.sessionId }, System.currentTimeMillis()
                    )
                    _uiState.value.copy(
                        disconnectingId = null,
                        registry = reg, sessions = reg.sessions,
                        // الفصل يُنهي الاتصال على NAS أيضاً: صف Hotspot المطابق لهذه الجلسة يزول معها فلا يظهر اتصالاً مستقلاً حتى الجلب التالي
                        hotspotSessions = _uiState.value.hotspotSessions.filterNot { ActiveSessionRules.sameConnection(session, it) },
                        messageResId = if (res.data == DisconnectOutcome.ALREADY_GONE) R.string.live_msg_already_gone else R.string.live_msg_disconnected,
                        messageArg = session.username, messageIsError = false
                    ).withActive()
                }
                is AppResult.Error -> _uiState.value.copy(
                    disconnectingId = null, messageResId = ErrorTranslator.resIdOf(res.error), messageArg = null, messageIsError = true
                )
                is AppResult.Loading -> _uiState.value.copy(disconnectingId = null)
            }
            refresh()
        }
    }

    /** فصل جلسة من القائمة الموحّدة حسب مصدرها: User Manager (فصل على NAS) أو Hotspot (إزالة صف `/ip/hotspot/active`). */
    fun disconnectActive(session: ActiveSession) {
        val um = session.um
        if (um != null) disconnect(um) else disconnectHotspot(session)
    }

    /** فصل جلسة Hotspot محلية مباشرة من شاشة الجلسات النشطة (لا تعطيل للحساب). جلسة اختفت قبل الأمر تُعدّ منتهية أصلاً. */
    private fun disconnectHotspot(session: ActiveSession) {
        if (_uiState.value.disconnectingId != null) return
        _uiState.value = _uiState.value.copy(disconnectingId = session.key, messageResId = null)
        viewModelScope.launch {
            val config = try { getRouterConfig().first() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            val res: AppResult<Boolean> = if (config == null || config.host.isBlank()) {
                AppResult.Error(ApiError.routerNotConfigured())
            } else try {
                hotspotSource.disconnect(config, session.sourceId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Error(ApiError.mapThrowable(e))
            }
            _uiState.value = when (res) {
                is AppResult.Success -> {
                    auditRepository.logAction("DISCONNECT_SESSION", "Disconnected Hotspot session of user ${session.username}", LogSeverity.INFO)
                    _uiState.value.copy(
                        disconnectingId = null,
                        hotspotSessions = _uiState.value.hotspotSessions.filterNot { it.key == session.key },
                        messageResId = if (res.data) R.string.live_msg_disconnected else R.string.live_msg_already_gone,
                        messageArg = session.username, messageIsError = false
                    ).withActive()
                }
                is AppResult.Error -> _uiState.value.copy(
                    disconnectingId = null, messageResId = ErrorTranslator.resIdOf(res.error), messageArg = null, messageIsError = true
                )
                is AppResult.Loading -> _uiState.value.copy(disconnectingId = null)
            }
            refresh()
        }
    }

    fun clearMessage() {
        _uiState.value = _uiState.value.copy(messageResId = null, messageArg = null)
    }
}
