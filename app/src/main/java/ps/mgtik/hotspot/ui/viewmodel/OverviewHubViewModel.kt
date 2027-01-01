package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import ps.mgtik.hotspot.data.local.dao.GenerationDao
import ps.mgtik.hotspot.data.local.dao.OfflineCommandDao
import ps.mgtik.hotspot.domain.model.MAX_COMMAND_ATTEMPTS
import ps.mgtik.hotspot.domain.overview.DiagnosticsThresholds
import ps.mgtik.hotspot.domain.overview.LiveDropTracker
import ps.mgtik.hotspot.domain.overview.StreakCounter
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

/**
 * حالة مركز التشخيص التي لا مصدر لها في بقية نماذج Overview: تاريخ قصير للحمل، تتابعات الاشتباه، وعدّادات Room المحلية.
 * كلها مستمعات على تدفقات موجودة (لا طلب جديد للراوتر ولا مؤقّت).
 */
data class OverviewHubUiState(
    /** آخر [HISTORY_SIZE] قراءة CPU منذ فتح التطبيق فقط (لا تُحفظ ولا تُقدَّم كتاريخ). */
    val cpuHistory: List<Int> = emptyList(),
    val cpuHighStreak: Int = 0,
    val memLowStreak: Int = 0,
    val freeMemPercent: Int? = null,
    /** null = لم يُقرأ بعد. */
    val failedGenerations: Int? = null,
    val exhaustedQueueCommands: Int? = null,
    val liveDropFrom: Int? = null,
    /** وصلت نبضة ناجحة واحدة على الأقل في هذه الجلسة: شرط لقول «سليمة». */
    val hasLiveReading: Boolean = false
) {
    companion object { const val HISTORY_SIZE = 30 }
}

@HiltViewModel
class OverviewHubViewModel @Inject constructor(
    private val routerState: IRouterStateManager,
    generationDao: GenerationDao,
    offlineDao: OfflineCommandDao
) : ViewModel() {

    private val _uiState = MutableStateFlow(OverviewHubUiState())
    val uiState: StateFlow<OverviewHubUiState> = _uiState.asStateFlow()

    private val cpuStreak = StreakCounter { it >= DiagnosticsThresholds.CPU_HIGH_PERCENT }
    private val memStreak = StreakCounter { it < DiagnosticsThresholds.FREE_MEM_LOW_PERCENT }
    private val dropTracker = LiveDropTracker()

    init {
        // النبضة الدورية (10ث) موجودة أصلاً في RouterStatus؛ نستمع فقط ولا نطلب شيئاً من الراوتر
        routerState.status
            .distinctUntilChanged { a, b -> a.isConnected == b.isConnected && a.health.lastCheckedAt == b.health.lastCheckedAt }
            .onEach { s ->
                if (!s.isConnected || !s.health.isOnline || s.health.isChecking) {
                    if (!s.isConnected) {
                        // قراءات قديمة لا تبني اشتباهاً جديداً
                        cpuStreak.reset(); memStreak.reset(); dropTracker.reset()
                        _uiState.update { it.copy(cpuHighStreak = 0, memLowStreak = 0, freeMemPercent = null, liveDropFrom = null) }
                    }
                    return@onEach
                }
                val cpu = s.health.cpuLoadPercent
                val total = s.info?.totalRamMb ?: 0L
                val freePct = if (total > 0) (s.health.freeMemoryMb * 100 / total).toInt().coerceIn(0, 100) else null
                val cpuS = cpuStreak.feed(cpu)
                val memS = if (freePct != null) memStreak.feed(freePct) else { memStreak.reset(); 0 }
                _uiState.update {
                    it.copy(
                        cpuHistory = (it.cpuHistory + cpu).takeLast(OverviewHubUiState.HISTORY_SIZE),
                        cpuHighStreak = cpuS, memLowStreak = memS, freeMemPercent = freePct, hasLiveReading = true
                    )
                }
            }
            .launchIn(viewModelScope)

        val since = System.currentTimeMillis() - FAILED_WINDOW_MS
        generationDao.observeUnresolvedFailedCount(since)
            .map<Int, Int?> { it }
            .catch { emit(null) }
            .onEach { n -> _uiState.update { it.copy(failedGenerations = n) } }
            .launchIn(viewModelScope)

        offlineDao.observeExhaustedCount(MAX_COMMAND_ATTEMPTS)
            .map<Int, Int?> { it }
            .catch { emit(null) }
            .onEach { n -> _uiState.update { it.copy(exhaustedQueueCommands = n) } }
            .launchIn(viewModelScope)
    }

    /** تُستدعى من الشاشة مع كل قراءة جلسات **حيّة** ناجحة فقط (لا مخزَّنة). */
    fun onLiveCount(count: Int) {
        dropTracker.onLiveCount(count)
        val d = dropTracker.dropFrom
        _uiState.update { if (it.liveDropFrom == d) it else it.copy(liveDropFrom = d) }
    }

    private companion object { const val FAILED_WINDOW_MS = 7L * 24 * 3600 * 1000 }
}
