package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserAdminDetails
import ps.mgtik.hotspot.domain.repository.IUserRepository
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

data class UserDetailUiState(
    val recordUuid: String = "",
    val username: String = "",
    /** حساب الراوتر: Loaded(null) = غير موجود على الراوتر (حالة متحققة، ليست خطأ). */
    val router: SectionState<RouterUserSnapshot?> = SectionState.NotLoaded,
    /** كلمة المرور المحفوظة سحابياً؛ Loaded(null) = لا مصدر محفوظ. */
    val storedPassword: SectionState<String?> = SectionState.NotLoaded,
    /** رابط الباقة ولقطة السعر من مصدر الإنشاء السحابي؛ Loaded(null) = لا مصدر (متبنّى). */
    val admin: SectionState<UserAdminDetails?> = SectionState.NotLoaded,
    /** فشل تحديث قراءة الراوتر مع بقاء آخر قراءة ناجحة معروضة (قيمة قديمة تحتاج مزامنة). null = القيمة حديثة. */
    @StringRes val routerStaleErrorResId: Int? = null,
    /** لحظة آخر قراءة ناجحة لحساب الراوتر (ms)؛ null = لم تنجح قراءة بعد. */
    val routerReadAt: Long? = null,
    /** true = المعروض لقطة محفوظة محلياً (Room) لم تؤكَّدها قراءة راوتر بعد في هذا الفتح؛ تتحوّل false بأول قراءة ناجحة. */
    val routerFromCache: Boolean = false
)

/**
 * UserDetailViewModel - الجزء التشغيلي والروابط السحابية لصفحة تفاصيل المستخدم (S16D):
 * قراءة حساب الراوتر وكلمة المرور المحفوظة ورابط الباقة/لقطة السعر. السجل الإداري والإجراءات من UsersViewModel
 * (مصدر واحد، بلا منطق مكرر)، والجلسة الحية من LiveSessionsViewModel المشترك. كل القراءات للعرض فقط.
 *
 * قواعد الحالة: الأقسام الثلاثة تُحمَّل بالتوازي ومستقلة (فشل أحدها لا يُسقط الباقي)؛ إعادة التحميل لنفس المستخدم
 * لا تمسح ما عُرض (تُبقي آخر قيمة وتُحدّثها)، والانتقال لمستخدم آخر يمسح كل شيء فلا تظهر بيانات السابق.
 */
@HiltViewModel
class UserDetailViewModel @Inject constructor(
    private val userRepository: IUserRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(UserDetailUiState())
    val uiState: StateFlow<UserDetailUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    /** جيل التحميل: يميّز آخر تحميل كي لا يمسح تحميلٌ قديم منتهٍ علَم «إجباري جارٍ» لتحميل أحدث. */
    private var loadGen = 0
    private var forcedInFlight = false

    /** فتح/إعادة تحميل مستخدم؛ المستخدم نفسه يحتفظ بما عُرض أثناء التحديث، ومستخدم آخر يبدأ فارغاً. */
    fun open(recordUuid: String, username: String) {
        val cur = _uiState.value
        if (cur.recordUuid != recordUuid || cur.username != username) {
            loadJob?.cancel()
            forcedInFlight = false
            _uiState.value = UserDetailUiState(recordUuid = recordUuid, username = username)
        }
        load()
    }

    /** زر التحديث: قراءة طازجة من الراوتر (تتجاوز اللقطة المشتركة الحديثة). */
    fun refresh() = load(force = true)

    private fun <T> SectionState<T>.orLoading(): SectionState<T> = if (this is SectionState.Loaded) this else SectionState.Loading

    private fun load(force: Boolean = false) {
        val s = _uiState.value
        if (s.recordUuid.isBlank() || s.username.isBlank()) return
        val uuid = s.recordUuid
        val username = s.username
        // قراءة إجبارية (زر التحديث) جارية: تحميل عادي لاحق (تغيّر سجل مثلاً) لا يُلغيها ولا يستبدلها بقراءة أضعف
        if (!force && forcedInFlight && loadJob?.isActive == true) return
        loadJob?.cancel()
        val gen = ++loadGen
        forcedInFlight = force
        // ما حُمِّل سابقاً يبقى ظاهراً أثناء التحديث؛ غيره يُعرض «جارٍ التحميل»
        _uiState.value = s.copy(router = s.router.orLoading(), storedPassword = s.storedPassword.orLoading(), admin = s.admin.orLoading())
        loadJob = viewModelScope.launch {
            try {
                coroutineScope {
                    val routerCall = async { userRepository.getRouterUserSnapshot(username, force) }
                    // عرض فوري من Room دون انتظار الراوتر: فقط إن لم يكن ثمة قراءة معروضة، ولا تتجاوز قراءة راوتر وصلت قبلها
                    if (s.router !is SectionState.Loaded) launch {
                        val cached = userRepository.getCachedRouterSnapshot(uuid) ?: return@launch
                        _uiState.update { cur ->
                            if (cur.recordUuid != uuid || cur.router is SectionState.Loaded) cur
                            else cur.copy(router = SectionState.Loaded(cached.snapshot), routerReadAt = cached.readAtMs, routerFromCache = true)
                        }
                    }
                    val pwdCall = async { userRepository.getStoredUserPassword(uuid) }
                    val adminCall = async { userRepository.getUserAdminDetails(uuid) }
                    val router = routerCall.await()
                    val readAt = System.currentTimeMillis()
                    // نجاح قراءة الراوتر فقط يُكتب محلياً (null = ثبت غياب الحساب فيُحذف الصف)؛ الفشل لا يمسّ آخر لقطة صحيحة
                    if (router is AppResult.Success) userRepository.saveRouterSnapshot(uuid, router.data, readAt)
                    val pwd = pwdCall.await()
                    val admin = adminCall.await()
                    // أُغلق/بُدّل المستخدم أثناء القراءة: لا نكتب نتيجته فوق مستخدم آخر
                    if (_uiState.value.recordUuid != uuid) return@coroutineScope
                    _uiState.value = _uiState.value.let { cur ->
                        when (router) {
                            is AppResult.Success -> cur.copy(router = SectionState.Loaded(router.data), routerStaleErrorResId = null, routerReadAt = readAt, routerFromCache = false)
                            is AppResult.Error -> {
                                val res = ErrorTranslator.resIdOf(router.error)
                                // فشل التحديث مع وجود قراءة سابقة: نُبقيها ونعلّمها قديمة بدل مسحها
                                if (cur.router is SectionState.Loaded) cur.copy(routerStaleErrorResId = res)
                                else cur.copy(router = SectionState.Failed(res), routerStaleErrorResId = null)
                            }
                            is AppResult.Loading -> cur
                        }.copy(
                            storedPassword = keepOrReplace(cur.storedPassword, pwd),
                            admin = keepOrReplace(cur.admin, admin)
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val res = ErrorTranslator.resIdOf(ApiError.mapThrowable(e))
                if (_uiState.value.recordUuid == uuid) {
                    _uiState.value = _uiState.value.let { cur ->
                        cur.copy(
                            router = if (cur.router is SectionState.Loaded) cur.router else SectionState.Failed(res),
                            routerStaleErrorResId = if (cur.router is SectionState.Loaded) res else null,
                            storedPassword = if (cur.storedPassword is SectionState.Loaded) cur.storedPassword else SectionState.Failed(res),
                            admin = if (cur.admin is SectionState.Loaded) cur.admin else SectionState.Failed(res)
                        )
                    }
                }
            } finally {
                if (gen == loadGen) forcedInFlight = false
            }
        }
    }

    /** نجاح ⇒ القيمة الجديدة؛ فشل ⇒ تبقى القيمة المحمّلة سابقاً إن وُجدت وإلا Failed. */
    private fun <T> keepOrReplace(old: SectionState<T>, r: AppResult<T>): SectionState<T> = when (r) {
        is AppResult.Success -> SectionState.Loaded(r.data)
        is AppResult.Error -> if (old is SectionState.Loaded) old else SectionState.Failed(ErrorTranslator.resIdOf(r.error))
        is AppResult.Loading -> old
    }
}
