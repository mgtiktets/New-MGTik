package ps.mgtik.hotspot.ui.viewmodel

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.router.RouterClockSource
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.dbbackup.BackupRepo
import ps.mgtik.hotspot.domain.dbbackup.BackupStatus
import ps.mgtik.hotspot.domain.model.ClockSyncResult
import ps.mgtik.hotspot.domain.model.RouterClockReading
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.usecase.GetSessionStateUseCase
import javax.inject.Inject

/** حالة آخر محاولة لجلب ساعة الراوتر منذ (إعادة) الاتصال. */
enum class ClockFetch { PENDING, OK, FAILED }

data class OverviewClockState(
    val reading: RouterClockReading? = null,
    /** مؤقّت الجهاز الرتيب ([SystemClock.elapsedRealtime]) لحظة القراءة؛ يُحسب منه تقدّم الساعة دون أي اعتماد على وقت الهاتف. */
    val readAtElapsedMs: Long = 0L,
    val fetch: ClockFetch = ClockFetch.PENDING
)

/** حالة أمر «ضبط ساعة الراوتر»: نتيجته تُعرض مرة واحدة ثم تُستهلك عبر [OverviewInsightsViewModel.consumeClockSync]. */
sealed interface ClockSyncState {
    data object Idle : ClockSyncState
    data object Running : ClockSyncState
    data class Done(val result: ClockSyncResult) : ClockSyncState
    data class Failed(@androidx.annotation.StringRes val messageResId: Int) : ClockSyncState
}

/** ملخص النسخ الاحتياطية لـ User Manager من الفهرس المحلي الفعلي: الفاشلة والجارية لا تُحتسب. */
data class OverviewBackupState(
    val loaded: Boolean = false,
    val failed: Boolean = false,
    /** وقت إنشاء أحدث نسخة ناجحة (READY)؛ null = لا نسخة ناجحة. */
    val lastSuccessMillis: Long? = null,
    val readyCount: Int = 0,
    /** آخر محاولة نسخ فاشلة أحدث من آخر نسخة ناجحة (أو لا ناجحة أصلاً)؛ تغذّي مركز التشخيص. */
    val failedAfterLastSuccess: Boolean = false
)

data class OverviewInsightsUiState(
    val clock: OverviewClockState = OverviewClockState(),
    val clockSync: ClockSyncState = ClockSyncState.Idle,
    /** إجمالي UM Log؛ null = لم يُقرأ بعد (لا صفر مضلل). */
    val logCount: Int? = null,
    /** آخر محاولة قراءة للعدد فشلت (القيمة السابقة إن وُجدت قديمة). */
    val logCountFailed: Boolean = false,
    val backups: OverviewBackupState = OverviewBackupState()
)

/**
 * OverviewInsightsViewModel - مؤشرات شاشة Overview الإضافية، كلها من مصادر فعلية وبالاتصال المركزي القائم:
 *  - ساعة الراوتر: قراءة `/system/clock` مرة كل [CLOCK_RESYNC_MS] والتقدّم بينها محلياً بمؤقّت رتيب (لا طلب كل ثانية).
 *  - عدد UM Log: قراءة خلفية مشتركة بنافذة طويلة ([UserManSource.logCountShared]).
 *  - النسخ الاحتياطية: تدفّق حيّ من الفهرس المحلي، فيتحدّث المؤشر فور اكتمال نسخة جديدة.
 *
 * القراءات من الراوتر تعمل ما دامت الشاشة مرئية فقط ([acquire]/[release] كبقية الشاشات)، وتتوقف بانقطاع الراوتر وتُستأنف فور عودته.
 */
@HiltViewModel
class OverviewInsightsViewModel @Inject constructor(
    private val clockSource: RouterClockSource,
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager,
    backupRepo: BackupRepo,
    getSessionState: GetSessionStateUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(OverviewInsightsUiState())
    val uiState: StateFlow<OverviewInsightsUiState> = _uiState.asStateFlow()

    private var holders = 0
    private var pollJob: Job? = null
    private val clockLock = Mutex()
    private val logsLock = Mutex()

    companion object {
        const val CLOCK_RESYNC_MS = 60_000L
        const val LOG_COUNT_INTERVAL_MS = 120_000L
    }

    init {
        backupRepo.observe()
            .onEach { list ->
                val ready = list.filter { it.status == BackupStatus.READY }
                val lastOk = ready.maxOfOrNull { r -> r.createdAtMillis }
                val lastFailed = list.filter { it.status == BackupStatus.FAILED }.maxOfOrNull { r -> r.createdAtMillis }
                val failedAfter = lastFailed != null && (lastOk == null || lastFailed > lastOk)
                _uiState.update {
                    it.copy(backups = OverviewBackupState(loaded = true, lastSuccessMillis = lastOk, readyCount = ready.size, failedAfterLastSuccess = failedAfter))
                }
            }
            .catch { _uiState.update { it.copy(backups = OverviewBackupState(loaded = true, failed = true)) } }
            .launchIn(viewModelScope)

        // خروج المستخدم: لا تبقى قراءات الراوتر في الذاكرة لمن يدخل بعده
        getSessionState()
            .map { it.isAuthenticated }
            .distinctUntilChanged()
            .onEach { authed ->
                if (!authed) _uiState.update { it.copy(clock = OverviewClockState(), logCount = null, logCountFailed = false) }
            }
            .launchIn(viewModelScope)
    }

    fun acquire() {
        holders++
        if (holders == 1) {
            pollJob = viewModelScope.launch {
                routerState.status.map { it.isConnected }.distinctUntilChanged().collectLatest { connected ->
                    if (!connected) {
                        // الانقطاع: ما بين أيدينا يصير «قديماً» فتتوقف الساعة عن التقدّم ويُعلَّم العدد
                        _uiState.update { it.copy(clock = it.clock.copy(fetch = ClockFetch.PENDING)) }
                        return@collectLatest
                    }
                    coroutineScope {
                        launch { while (true) { fetchClock(); delay(CLOCK_RESYNC_MS) } }
                        launch { while (true) { fetchLogCount(force = false); delay(LOG_COUNT_INTERVAL_MS) } }
                    }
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
        }
    }

    /** تحديث يدوي (زر التحديث في Overview): قراءة فورية للساعة والعدد دون تداخل مع قراءة جارية. */
    fun refresh() {
        if (holders == 0 || !routerState.status.value.isConnected) return
        viewModelScope.launch { fetchClock() }
        viewModelScope.launch { fetchLogCount(force = true) }
    }

    private suspend fun fetchClock() {
        if (!clockLock.tryLock()) return
        try {
            val t0 = SystemClock.elapsedRealtime()
            when (val r = clockSource.read()) {
                is AppResult.Success -> {
                    // نقطة المنتصف تقرّب زمن الذهاب والإياب: القراءة تعود بوقت لحظة المعالجة على الراوتر لا لحظة الإرسال
                    val mid = (t0 + SystemClock.elapsedRealtime()) / 2
                    _uiState.update { it.copy(clock = OverviewClockState(r.data, mid, ClockFetch.OK)) }
                }
                is AppResult.Error -> _uiState.update { it.copy(clock = it.clock.copy(fetch = ClockFetch.FAILED)) }
                is AppResult.Loading -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            clockLock.unlock()
        }
    }

    /**
     * ضبط ساعة الراوتر على الهاتف (بعد تأكيد المستخدم في الواجهة). لا يتداخل مع قراءة جارية ولا مع ضبط جارٍ؛
     * وبنجاحه تُستبدل قراءة الشاشة بقراءة التحقق نفسها فيتحدّث العرض فوراً دون انتظار الدورة التالية.
     */
    fun syncClock() {
        if (holders == 0 || !routerState.status.value.isConnected) return
        if (_uiState.value.clockSync == ClockSyncState.Running) return
        _uiState.update { it.copy(clockSync = ClockSyncState.Running) }
        viewModelScope.launch {
            // القراءة الدورية تتوقف أثناء الضبط كي لا تعرض وقتاً وسيطاً أو تتزاحم على الاتصال
            clockLock.lock()
            try {
                when (val r = clockSource.sync()) {
                    is AppResult.Success -> {
                        val mid = SystemClock.elapsedRealtime()
                        _uiState.update { it.copy(clock = OverviewClockState(r.data.after, mid, ClockFetch.OK), clockSync = ClockSyncState.Done(r.data)) }
                    }
                    is AppResult.Error -> _uiState.update { it.copy(clockSync = ClockSyncState.Failed(ErrorTranslator.resIdOf(r.error))) }
                    is AppResult.Loading -> Unit
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(clockSync = ClockSyncState.Idle) }
                throw e
            } finally {
                clockLock.unlock()
            }
        }
    }

    fun consumeClockSync() {
        _uiState.update { if (it.clockSync is ClockSyncState.Running) it else it.copy(clockSync = ClockSyncState.Idle) }
    }

    private suspend fun fetchLogCount(force: Boolean) {
        if (!logsLock.tryLock()) return
        try {
            val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: return
            when (val r = userMan.logCountShared(config, force)) {
                is AppResult.Success -> _uiState.update { it.copy(logCount = r.data.data, logCountFailed = false) }
                is AppResult.Error -> _uiState.update { it.copy(logCountFailed = true) }
                is AppResult.Loading -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            logsLock.unlock()
        }
    }
}
