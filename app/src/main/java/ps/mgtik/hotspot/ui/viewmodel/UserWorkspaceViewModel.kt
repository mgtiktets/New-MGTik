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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.IdempotencyKeyProvider
import ps.mgtik.hotspot.domain.model.AuditLog
import ps.mgtik.hotspot.domain.model.LocalUserRecord
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SystemClass
import ps.mgtik.hotspot.domain.model.TrackedSession
import ps.mgtik.hotspot.domain.model.UserRecordStatus
import ps.mgtik.hotspot.domain.model.UserSessionStats
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.repository.IOwnerRepository
import ps.mgtik.hotspot.domain.repository.ISessionHistoryRepository
import ps.mgtik.hotspot.domain.repository.ISubscriptionRepository
import ps.mgtik.hotspot.domain.repository.IUserRepository
import ps.mgtik.hotspot.domain.usecase.UserAuditFilter
import ps.mgtik.hotspot.domain.usecase.UserEditRules
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

/** حالة قسم تحميل منفصل: لا نخلط «لم يُحمَّل» و«فشل» و«لا بيانات» (الأخيرة ليست صفراً). */
sealed interface SectionState<out T> {
    data object NotLoaded : SectionState<Nothing>
    data object Loading : SectionState<Nothing>
    data class Loaded<T>(val value: T) : SectionState<T>
    data class Failed(@StringRes val errorResId: Int) : SectionState<Nothing>
}

enum class WorkspaceAction { DISABLE, ENABLE }

data class UserWorkspaceUiState(
    val username: String = "",
    val accountLoading: Boolean = true,
    /** null بعد انتهاء التحميل = الحساب غير مسجَّل في سجل المستخدمين السحابي (مستخدم راوتر فقط). */
    val record: LocalUserRecord? = null,
    val subscription: Subscription? = null,
    val ownerName: String? = null,
    /** كلمة مرور الحساب بعد حلّها ([UserWorkspaceViewModel.resolvePassword]) للنسخ والمشاركة؛ null = لم تُحلّ بعد. */
    val password: String? = null,
    val accountErrorResId: Int? = null,
    /** إحصائيات الحساب المُغلقة؛ Loaded(null) = لا سجل بعد (غير متاحة وليست صفراً). */
    val stats: SectionState<UserSessionStats?> = SectionState.NotLoaded,
    val history: SectionState<List<TrackedSession>> = SectionState.NotLoaded,
    val activity: SectionState<List<AuditLog>> = SectionState.NotLoaded,
    val busy: WorkspaceAction? = null,
    @StringRes val messageResId: Int? = null,
    val messageArg: String? = null,
    val messageIsError: Boolean = false
) {
    /** المشترك الشهري: يُدار بدورة الاشتراك لا بإجراءات المستخدم العادي. */
    val isSubscriber: Boolean get() = subscription != null || record?.systemClass == SystemClass.SUBSCRIPTION
}

/**
 * عرض الحالة لمستخدم محدَّد: إن كانت الحالة المشتركة (Activity-scoped) لمستخدم آخر تُعاد حالة فارغة،
 * فلا تومض بيانات المستخدم السابق قبل أن يُنفَّذ open() للمستخدم الجديد.
 */
fun UserWorkspaceUiState.forUser(username: String, accountLoading: Boolean = true): UserWorkspaceUiState =
    if (this.username == username) this else UserWorkspaceUiState(username = username, accountLoading = accountLoading)

/**
 * UserWorkspaceViewModel - مساحة عمل مستخدم واحد (المستوى الثالث).
 *
 * الجلسة الحالية لا تُجلب هنا: تأتي من LiveSessionsViewModel المشترك (مصدر واحد للجلسات الحية، لا طلبات مكررة).
 * هنا: بيانات الحساب (سجل المستخدمين/الاشتراك/المالك)، الإحصائيات التراكمية، سجل الجلسات عند الطلب، النشاطات، والإجراءات.
 * الفصل (Disconnect) ينفَّذ عبر LiveSessionsViewModel.disconnect نفسه. التعطيل/التفعيل عبر IUserRepository (مباشر، متحقَّق)،
 * والمستودع هو الذي يقطع الجلسات الحية ويسجّل سبب الإنهاء عند التعطيل (لا قطع مكرر هنا).
 *
 * يُفتح بوضعين: كامل (S31: مستخدم غير مُدار أو بحاجة بيانات الحساب)، أو دون الحساب (S16D: السجل متوفر أصلاً هناك).
 */
@HiltViewModel
class UserWorkspaceViewModel @Inject constructor(
    private val userRepository: IUserRepository,
    private val subscriptionRepository: ISubscriptionRepository,
    private val ownerRepository: IOwnerRepository,
    private val sessionHistory: ISessionHistoryRepository,
    private val auditRepository: IAuditRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(UserWorkspaceUiState())
    val uiState: StateFlow<UserWorkspaceUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var historyJob: Job? = null
    private var activityJob: Job? = null
    private var statsJob: Job? = null
    /** طُلبت الإحصاءات التراكمية لهذا الفتح ([loadStats])؟ التحديث اليدوي يعيد قراءتها فقط إن طُلبت. */
    private var statsRequested: Boolean = false
    private var withAccount: Boolean = true
    private var knownRecordUuid: String? = null

    /**
     * فتح مساحة عمل مستخدم (أو إعادة فتحها بآخر)؛ يُلغي أي تحميل قديم ويصفّر الحالة.
     * [recordUuid] يُمرَّر حين يكون السجل معروفاً (S16D) لمطابقة سجل النشاط؛ [withAccount] = false يتجاوز جلب الحساب/الاشتراك/المالك.
     */
    fun open(username: String, recordUuid: String? = null, withAccount: Boolean = true) {
        loadJob?.cancel(); historyJob?.cancel(); activityJob?.cancel(); statsJob?.cancel()
        statsRequested = false
        this.withAccount = withAccount
        this.knownRecordUuid = recordUuid
        _uiState.value = UserWorkspaceUiState(username = username, accountLoading = withAccount)
        refresh()
    }

    /**
     * إعادة تحديث الأساسيات: بيانات الحساب (إن كان مطلوباً) ثم نشاط المستخدم من سجل التدقيق (الجلسة الحية تُحدَّث دورياً من مصدرها).
     * الإحصاءات التراكمية **لا** تُجلب هنا عند الفتح: تُؤجَّل عمداً إلى [loadStats] بعد اكتمال الأساسيات؛ والتحديث اليدوي يعيدها بعد الحساب إن كانت طُلبت.
     */
    fun refresh() {
        val username = _uiState.value.username
        if (username.isBlank()) return
        loadJob?.cancel(); activityJob?.cancel(); statsJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    accountLoading = withAccount, accountErrorResId = null,
                    stats = if (statsRequested) SectionState.Loading else it.stats, activity = SectionState.Loading
                )
            }
            if (withAccount) loadAccount(username)
            // النشاط يحتاج سجل الحساب (للمطابقة بالـUUID) فيبدأ بعده؛ عبر المسار الوحيد startActivity (لا تحميلان متداخلان)
            startActivity(username)
            // الإحصاءات بعد الأساسيات (وفي المستودع تنتظر هدوء جدولة الراوتر أيضاً)
            if (statsRequested) startStats(username)
            // إن كان سجل الجلسات مفتوحاً سابقاً نحدّثه أيضاً
            if (_uiState.value.history !is SectionState.NotLoaded) loadHistory()
        }
    }

    /**
     * بدء الإحصاءات التراكمية للحساب (قراءة جلساته المغلقة من الراوتر): مؤجَّلة عن فتح الشاشة عمداً. تستدعيها الواجهة بعد أن تنتهي
     * قراءة الجلسة الحيّة الأولى (الأهم للمستخدم) أو بعد مهلة قصيرة، فلا تزاحم الطلبات الأساسية. مرة واحدة لكل فتح.
     */
    fun loadStats() {
        val username = _uiState.value.username
        if (username.isBlank() || statsRequested) return
        statsRequested = true
        _uiState.update { it.copy(stats = SectionState.Loading) }
        startStats(username)
    }

    /**
     * كلمة مرور الحساب للنسخ/المشاركة، من الأرخص إلى الأغلى، وتتوقف عند أول مصدر يعطيها: المحفوظة في الحالة، اشتراك الحساب،
     * المخزَّنة في السحابة (مستند واحد)، ثم صف الحساب على الراوتر (قراءة مرشَّحة بالاسم، مشتركة بالكاش). null = غير متاحة.
     */
    suspend fun resolvePassword(): String? {
        val st = _uiState.value
        val username = st.username
        st.password?.let { return it }
        fun keep(pw: String): String { if (isCurrent(username)) _uiState.update { it.copy(password = pw) }; return pw }
        st.subscription?.routerPassword?.takeIf { it.isNotBlank() }?.let { return keep(it) }
        try {
            st.record?.let { rec ->
                (userRepository.getStoredUserPassword(rec.recordUuid) as? AppResult.Success)?.data
                    ?.takeIf { it.isNotBlank() }?.let { return keep(it) }
            }
            // من صف المستخدم وحده: لا لقطة استهلاك ولا جلسات لمجرد نسخ كلمة المرور
            (userRepository.getRouterUserPassword(username) as? AppResult.Success)?.data
                ?.takeIf { it.isNotBlank() }?.let { return keep(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // مصدر غير متاح: كلمة المرور غير متاحة، لا خطأ يقطع المشاركة
        }
        return null
    }

    private fun startStats(username: String) {
        statsJob?.cancel()
        statsJob = viewModelScope.launch { loadStats(username) }
    }

    /** تحديث سجل النشاط فقط (بعد تغيّر حالة السجل من خارج هذا الـViewModel، مثل تفعيل/تعطيل من S16D). */
    fun reloadActivity() {
        val username = _uiState.value.username
        if (username.isBlank()) return
        startActivity(username)
    }

    /** المسار الوحيد لتحميل النشاط: أي طلب جديد يُلغي الجاري، فلا تتزاحم قراءتان لسجل التدقيق ولا تكتب الأقدم فوق الأحدث. */
    private fun startActivity(username: String) {
        activityJob?.cancel()
        activityJob = viewModelScope.launch { loadActivity(username) }
    }

    private fun isCurrent(username: String) = _uiState.value.username == username

    private suspend fun loadAccount(username: String) {
        try {
            // سجل هذا المستخدم واشتراكه وحدهما (استعلامان مرشَّحان على الخادم) بدل الاستماع لكل المستخدمين وكل الاشتراكات ثم الترشيح هنا.
            // مصدران مستقلان: يُقرآن معاً (لا انتظار الأول قبل بدء الثاني)
            val (userRes, subRes) = coroutineScope {
                val usersCall = async { withTimeoutOrNull(LOAD_TIMEOUT_MS) { userRepository.getManagedUserByUsername(username) } }
                val subsCall = async { withTimeoutOrNull(LOAD_TIMEOUT_MS) { subscriptionRepository.getLatestSubscriptionOfUser(username) } }
                usersCall.await() to subsCall.await()
            }
            // انتهاء المهلة ≠ «لا سجل»: لا نعرض الحساب «غير مسجَّل» بسبب بطء القراءة
            val timedOut = userRes == null || subRes == null
            val failure = (userRes as? AppResult.Error)?.error ?: (subRes as? AppResult.Error)?.error
            val record = (userRes as? AppResult.Success)?.data
            val sub = (subRes as? AppResult.Success)?.data
            val ownerId = record?.ownerId?.takeIf { it.isNotBlank() } ?: sub?.ownerId?.takeIf { it.isNotBlank() }
            val subOwnerName = sub?.ownerName?.takeIf { it.isNotBlank() }
            val ownerName = ownerId?.let { id ->
                withTimeoutOrNull(LOAD_TIMEOUT_MS) { ownerRepository.getOwnerAccount(id).first()?.name } ?: subOwnerName
            } ?: subOwnerName
            if (!isCurrent(username)) return
            _uiState.update {
                it.copy(
                    accountLoading = false, record = record, subscription = sub, ownerName = ownerName,
                    accountErrorResId = when {
                        failure != null -> ErrorTranslator.resIdOf(failure)
                        timedOut -> ErrorTranslator.resIdOf(ApiError.operationTimeout())
                        else -> null
                    }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(username)) return
            _uiState.update { it.copy(accountLoading = false, accountErrorResId = ErrorTranslator.resIdOf(ApiError.mapThrowable(e))) }
        }
    }

    private suspend fun loadStats(username: String) {
        val res = sessionHistory.getUserStats(username)
        if (!isCurrent(username)) return
        _uiState.update {
            it.copy(
                stats = when (res) {
                    is AppResult.Success -> SectionState.Loaded(res.data)
                    is AppResult.Error -> SectionState.Failed(ErrorTranslator.resIdOf(res.error))
                    is AppResult.Loading -> SectionState.Loading
                }
            )
        }
    }

    private suspend fun loadActivity(username: String) {
        try {
            val uuid = _uiState.value.record?.recordUuid ?: knownRecordUuid
            // سجلات هذا المستخدم وحدها (ترشيح في قاعدة البيانات)، لا سجل النظام كله ثم الترشيح في الذاكرة
            val mine = withTimeoutOrNull(LOAD_TIMEOUT_MS) { auditRepository.getLogsForUser(username, uuid, ACTIVITY_LIMIT) }
            if (!isCurrent(username)) return
            _uiState.update {
                it.copy(
                    activity = if (mine == null) SectionState.Failed(ErrorTranslator.resIdOf(ApiError.operationTimeout()))
                    else SectionState.Loaded(mine)
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(username)) return
            _uiState.update { it.copy(activity = SectionState.Failed(ErrorTranslator.resIdOf(ApiError.mapThrowable(e)))) }
        }
    }

    /** سجل الجلسات السابقة: عند الطلب فقط (لا يُحمَّل عند فتح الشاشة). */
    fun loadHistory() {
        val username = _uiState.value.username
        if (username.isBlank()) return
        historyJob?.cancel()
        _uiState.update { it.copy(history = SectionState.Loading) }
        historyJob = viewModelScope.launch {
            val res = sessionHistory.getSessionHistory(username, HISTORY_LIMIT)
            if (!isCurrent(username)) return@launch
            _uiState.update {
                it.copy(
                    history = when (res) {
                        is AppResult.Success -> SectionState.Loaded(res.data)
                        is AppResult.Error -> SectionState.Failed(ErrorTranslator.resIdOf(res.error))
                        is AppResult.Loading -> SectionState.Loading
                    }
                )
            }
        }
    }

    /**
     * تعطيل حساب مستخدم عادي: المستودع يعطّل على الراوتر مع تحقق ويحدّث Firestore ويسجّل النشاط،
     * ثم يقطع الجلسة الحية ويتحقق (RouterOS لا يفصل الجلسة الجارية عند تعطيل الحساب) ويسجّل سبب الإنهاء.
     * المشترك الشهري مرفوض هنا: يُدار من دورة الاشتراك.
     */
    fun disable() = runAction(WorkspaceAction.DISABLE)

    /** إعادة تفعيل مستخدم عادي معطَّل فقط (المنتهي EXPIRED والمشترك الشهري لهما مسارهما). */
    fun enable() = runAction(WorkspaceAction.ENABLE)

    private fun runAction(action: WorkspaceAction) {
        val s = _uiState.value
        if (s.busy != null) return
        val record = s.record ?: return postError(R.string.ws_err_not_managed)
        when {
            s.isSubscriber -> return postError(R.string.ws_err_subscription_managed)
            action == WorkspaceAction.DISABLE && record.status != UserRecordStatus.ACTIVE -> return postError(R.string.ws_err_not_active)
            action == WorkspaceAction.ENABLE && record.status != UserRecordStatus.DISABLED -> return postError(R.string.ws_err_not_disabled)
        }
        val username = record.routerUsername
        _uiState.update { it.copy(busy = action, messageResId = null) }
        viewModelScope.launch {
            val key = IdempotencyKeyProvider.generateKey()
            val result = if (action == WorkspaceAction.DISABLE) {
                userRepository.disableUser(record.recordUuid, key, skipQueue = true)
            } else {
                userRepository.enableUser(record.recordUuid, key, skipQueue = true)
            }
            // دائماً نعيد قراءة السجل بعد المحاولة: فشل قطع الجلسة يأتي بعد أن سُجِّل التعطيل فعلاً،
            // فلا تبقى الشاشة تعرض «نشط» بزر تعطيل مفعّل لحساب معطَّل.
            when (result) {
                is AppResult.Success -> reloadRecordAfterAction(
                    username,
                    if (action == WorkspaceAction.DISABLE) R.string.ws_msg_disabled_session_ended else R.string.ws_msg_enabled
                )
                is AppResult.Error ->
                    if (action == WorkspaceAction.DISABLE && result.error.code == UserEditRules.ERR_SESSION_DISCONNECT_FAILED) {
                        reloadRecordAfterAction(username, R.string.ws_msg_disabled_session_failed, isError = true)
                    } else {
                        reloadRecordAfterAction(username, ErrorTranslator.resIdOf(result.error), isError = true, withName = false)
                    }
                is AppResult.Loading -> _uiState.update { it.copy(busy = null) }
            }
        }
    }

    private suspend fun reloadRecordAfterAction(
        username: String, @StringRes msg: Int, isError: Boolean = false, withName: Boolean = true
    ) {
        val updated = try {
            (userRepository.getManagedUserByUsername(username) as? AppResult.Success)?.data
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (!isCurrent(username)) return
        _uiState.update {
            it.copy(
                busy = null, record = updated ?: it.record,
                messageResId = msg, messageArg = if (withName) username else null, messageIsError = isError
            )
        }
        startActivity(username)
    }

    private fun postError(@StringRes res: Int) {
        _uiState.update { it.copy(messageResId = res, messageArg = null, messageIsError = true) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(messageResId = null, messageArg = null) }
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 8_000L
        const val HISTORY_LIMIT = 30
        const val ACTIVITY_LIMIT = 50
    }
}
