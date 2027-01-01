package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserActivityAnalysis
import ps.mgtik.hotspot.domain.repository.IUmLogRepository
import ps.mgtik.hotspot.domain.repository.IUserRepository
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

sealed interface UserActivityState {
    data object Idle : UserActivityState
    data object Loading : UserActivityState
    /**
     * [snapshot] = عدّادات الباقة من الراوتر لمؤشري الاستهلاك والزمن؛ null = تعذّرت قراءتها (يبقى التحليل صالحاً).
     * [refreshing] = إعادة تحميل مع إبقاء النتيجة السابقة ظاهرة.
     */
    data class Loaded(
        val analysis: UserActivityAnalysis,
        val snapshot: RouterUserSnapshot?,
        val refreshing: Boolean = false,
        /** سبب تعذّر قراءة عدّادات الباقة (null = قُرئت أو المستخدم غير موجود على الراوتر)؛ لا فشل صامت. */
        @StringRes val snapshotErrorResId: Int? = null
    ) : UserActivityState
    data class Failed(@StringRes val errorResId: Int) : UserActivityState
}

/**
 * UserActivityViewModel - تحليل نشاط مستخدم واحد من UM Log وجلساته (قراءة فقط). مشترك بين شاشتي مساحة المستخدم
 * (من Overview ومن صفحة المستخدمين) فيظهر التحليل نفسه في الموضعين.
 */
@HiltViewModel
class UserActivityViewModel @Inject constructor(
    private val logRepository: IUmLogRepository,
    private val userRepository: IUserRepository
) : ViewModel() {

    private val _state = MutableStateFlow<UserActivityState>(UserActivityState.Idle)
    val state: StateFlow<UserActivityState> = _state.asStateFlow()

    private var username: String = ""
    private var job: Job? = null

    fun open(username: String) = open(username, force = false)

    private fun open(username: String, force: Boolean) {
        val u = username.trim()
        if (u.isEmpty()) return
        if (u != this.username) _state.value = UserActivityState.Idle
        this.username = u
        load(force)
    }

    fun refresh() = load(force = true)

    private fun load(force: Boolean) {
        if (username.isEmpty()) return
        val target = username
        job?.cancel()
        _state.value = (_state.value as? UserActivityState.Loaded)?.copy(refreshing = true) ?: UserActivityState.Loading
        job = viewModelScope.launch {
            try {
                kotlinx.coroutines.coroutineScope {
                    // اللقطة تبدأ مع التحليل لا بعده: تنضم لقراءة جارية من شاشة التفاصيل نفسها (دمج الطلبات المتطابقة) بدل قراءة ثانية بعد انتهاء الأولى
                    val snapCall = async {
                        // عدّادات الباقة اختيارية: فشلها لا يُسقط التحليل
                        var r = userRepository.getRouterUserSnapshot(target)
                        if (r is AppResult.Error && r.error.retryable) {
                            delay(1_500L)
                            r = userRepository.getRouterUserSnapshot(target)
                        }
                        r
                    }
                    val res = logRepository.readUserActivity(target, forceRefresh = force)
                    if (target != username) { snapCall.cancel(); return@coroutineScope }
                    when (res) {
                        is AppResult.Success -> {
                            val snapRes = snapCall.await()
                            val snap = (snapRes as? AppResult.Success)?.data
                            val snapErr = (snapRes as? AppResult.Error)?.let { ErrorTranslator.resIdOf(it.error) }
                            if (target == username) _state.value = UserActivityState.Loaded(res.data, snap, snapshotErrorResId = snapErr)
                        }
                        is AppResult.Error -> { snapCall.cancel(); _state.value = UserActivityState.Failed(ErrorTranslator.resIdOf(res.error)) }
                        is AppResult.Loading -> snapCall.cancel()
                    }
                    Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UserActivityState.Failed(ErrorTranslator.resIdOf(ApiError.mapThrowable(e)))
            }
        }
    }
}
