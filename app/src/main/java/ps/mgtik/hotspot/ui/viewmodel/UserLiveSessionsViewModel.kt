package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.LiveRegistry
import ps.mgtik.hotspot.data.userman.LiveSessionRegistry
import ps.mgtik.hotspot.domain.model.DisconnectOutcome
import ps.mgtik.hotspot.domain.model.LiveSession
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.usecase.DisconnectSessionUseCase
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import ps.mgtik.hotspot.domain.usecase.GetUserLiveSessionsUseCase
import ps.mgtik.hotspot.domain.usecase.LivePollPolicy
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

/**
 * UserLiveSessionsViewModel - جلسة مستخدم **واحد** الحيّة لشاشة مساحة المستخدم.
 *
 * بخلاف [LiveSessionsViewModel] (كل المتصلين، لـ Overview والمستخدمين النشطين) لا يُجلب هنا شيء عن غير هذا المستخدم:
 * الترشيح يتم على الراوتر نفسه (قراءة جلسات مرشَّحة بالمستخدم، باقته من صفه، تأكيد NAS لصفوفه)، فلا ينزل جدول الجلسات
 * ولا جدول المستخدمين ولا جدول NAS كاملاً مع كل دورة. الحالة بنفس شكل [LiveSessionsUiState] فتبقى الواجهة والبطاقات كما هي.
 *
 * الدورة تعمل ما دامت الشاشة مرئية فقط ([acquire]/[release] معدودان)، بحلقة واحدة متسلسلة وفاصل متكيّف مع بطء الراوتر ([LivePollPolicy])،
 * والتحديث اليدوي يوقظها فوراً. ما يُخزَّن بالذاكرة فقط. المثيل يملكه مدخل التنقل للشاشة فيُنهى بخروجها.
 */
@HiltViewModel
class UserLiveSessionsViewModel @Inject constructor(
    private val getUserLiveSessions: GetUserLiveSessionsUseCase,
    private val disconnectSession: DisconnectSessionUseCase,
    private val getRouterConfig: GetRouterConfigUseCase,
    private val auditRepository: IAuditRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LiveSessionsUiState())
    val uiState: StateFlow<LiveSessionsUiState> = _uiState.asStateFlow()

    @Volatile private var username: String = ""
    private var holders = 0
    private var pollJob: Job? = null
    private val refreshNow = Channel<Unit>(Channel.CONFLATED)

    companion object {
        const val POLL_INTERVAL_MS = 15_000L
    }

    /** يحدّد المستخدم المستهدف؛ تغييره يصفّر الحالة (لا تظهر جلسة مستخدم سابق) ويوقظ الدورة فوراً. */
    fun open(name: String) {
        val u = name.trim()
        if (u == username) return
        username = u
        _uiState.value = LiveSessionsUiState()
        refreshNow.trySend(Unit)
    }

    fun acquire() {
        holders++
        if (holders != 1) return
        // العودة للشاشة: ما بين أيدينا من غيابها لا يُعدّ مباشراً حتى يؤكده أول جلب جديد
        if (_uiState.value.hasData) _uiState.value = _uiState.value.copy(source = LiveDataSource.CACHED)
        pollJob = viewModelScope.launch {
            var failures = 0
            // الأول بعد الفتح وما أيقظه تحديث يدوي = VISIBLE؛ ما أطلقه انتهاء الفاصل = استطلاع دوري BACKGROUND
            var background = false
            while (true) {
                val target = username
                if (target.isEmpty()) {
                    refreshNow.receive(); background = false
                    continue
                }
                val t0 = System.nanoTime()
                val ok = fetchOnce(target, background)
                val tookMs = (System.nanoTime() - t0) / 1_000_000
                failures = if (ok) 0 else failures + 1
                val woken = withTimeoutOrNull(LivePollPolicy.nextDelayMs(tookMs, failures, POLL_INTERVAL_MS)) { refreshNow.receive(); true } == true
                background = !woken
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
    private suspend fun fetchOnce(target: String, background: Boolean): Boolean {
        _uiState.value = _uiState.value.copy(isRefreshing = true)
        val config = try { getRouterConfig().first() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        val result: AppResult<List<LiveSession>> = when {
            config == null || config.host.isBlank() -> AppResult.Error(ApiError.routerNotConfigured())
            else -> try {
                getUserLiveSessions(config, target, background)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Error(ApiError.mapThrowable(e))
            }
        }
        // انتقلت الشاشة لمستخدم آخر أثناء القراءة: نتيجة المستخدم السابق لا تُكتب
        if (target != username) return false
        _uiState.value = when (result) {
            is AppResult.Success -> {
                val now = System.currentTimeMillis()
                val reg = LiveSessionRegistry.update(_uiState.value.registry, result.data, now)
                _uiState.value.copy(
                    registry = reg, sessions = reg.sessions, lastSuccessAt = now, source = LiveDataSource.LIVE,
                    isRefreshing = false, errorResId = null, errorIsConnectivity = false
                )
            }
            is AppResult.Error -> {
                val tooOld = LiveSessionRegistry.isUnverifiableTooLong(_uiState.value.lastSuccessAt, System.currentTimeMillis())
                val base = if (tooOld) _uiState.value.copy(registry = LiveRegistry(), sessions = emptyList(), lastSuccessAt = null) else _uiState.value
                base.copy(
                    source = if (base.hasData) LiveDataSource.CACHED else LiveDataSource.NONE,
                    isRefreshing = false,
                    errorResId = ErrorTranslator.resIdOf(result.error),
                    errorIsConnectivity = ApiError.isRouterConnectivityCode(result.error.code) ||
                        result.error.code == ApiError.CODE_ROUTER_NOT_CONFIGURED
                )
            }
            is AppResult.Loading -> _uiState.value.copy(isRefreshing = false)
        }
        return result is AppResult.Success
    }

    /** فصل الجلسة الحالية فقط (لا تعطيل للحساب). الواجهة تطلب التأكيد قبل الاستدعاء. البحث عن الجلسة بين جلسات هذا المستخدم وحده. */
    fun disconnect(session: LiveSession) {
        if (_uiState.value.disconnectingId != null) return
        _uiState.value = _uiState.value.copy(disconnectingId = session.sessionId, messageResId = null)
        viewModelScope.launch {
            val config = try { getRouterConfig().first() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            val res: AppResult<DisconnectOutcome> = if (config == null || config.host.isBlank()) {
                AppResult.Error(ApiError.routerNotConfigured())
            } else try {
                disconnectSession(config, session.sessionId, session.username)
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
                        messageResId = if (res.data == DisconnectOutcome.ALREADY_GONE) R.string.live_msg_already_gone else R.string.live_msg_disconnected,
                        messageArg = session.username, messageIsError = false
                    )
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
