package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.IdempotencyKeyProvider
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.repository.IUserRepository
import ps.mgtik.hotspot.domain.usecase.*
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

/** حالة قراءة مؤشرات الاستهلاك من User Manager (S16). */
sealed interface UsageStatsState {
    data object Idle : UsageStatsState
    /** أول قراءة جارية: لا أرقام تُعرض. */
    data object Loading : UsageStatsState
    /** [refreshing] = إعادة قراءة جارية وآخر لقطة ناجحة معروضة. */
    data class Loaded(val snapshot: UserUsageSnapshot, val refreshing: Boolean = false) : UsageStatsState
    /** تعذّرت القراءة: لا أرقام (لا نعرض آخر لقطة قديمة على أنها حالية). */
    data class Failed(@StringRes val errorResId: Int) : UsageStatsState
}

/** تقدّم إجراء جماعي جارٍ: [done] من [total] (تُنفَّذ المعالجة تسلسلياً مستخدماً بعد مستخدم). */
data class BulkProgress(val action: BulkUserAction, val done: Int, val total: Int)

/**
 * نتيجة إجراء جماعي: [succeeded] اكتمل، [queued] وُضع في الطابور (بانتظار التنفيذ لا مكتمل)، [failed] فشل.
 * [failedUuids] تبقى محدَّدة في الواجهة لإعادة المحاولة عليها وحدها.
 */
data class BulkResult(
    val action: BulkUserAction, val total: Int, val succeeded: Int, val queued: Int, val failed: Int,
    val failedUuids: Set<String>
)

data class UsersUiState(
    val managedUsers: List<LocalUserRecord> = emptyList(),
    val nullUsers: List<DiscoveryRecord> = emptyList(),
    val archivedUsers: List<ArchivedUserSnapshot> = emptyList(),
    /** تحميل أول صفحة من الأرشيف فقط (لا يُخفي قوائم المشتركين في S16). */
    val isLoading: Boolean = false,
    /** تحميل صفحة لاحقة من الأرشيف. */
    val isLoadingMore: Boolean = false,
    /** هل بقيت صفحات في الأرشيف لم تُحمَّل. */
    val hasMoreArchived: Boolean = false,
    /** فشل تحميل الأرشيف (يُعرض في S22 مع إعادة المحاولة؛ منفصل عن رسائل عمليات S16). */
    @StringRes val archiveErrorResId: Int? = null,
    /** لم تصل بعد أول لقطة للمشتركين (S16 يعرض مؤشر تحميل بدل «لا سجلات»). */
    val isUsersLoading: Boolean = true,
    /** فشل تحميل قائمة المشتركين (مُدارون أو Null)؛ تعرضه S16 كحالة خطأ مع إعادة المحاولة حين تكون القائمة فارغة. منفصل عن errorMessageResId (رسائل العمليات). */
    @StringRes val usersLoadErrorResId: Int? = null,
    val isSyncing: Boolean = false,
    /** عملية على مشترك (تفعيل/تعطيل/تجديد/أرشفة/ربط) قيد التنفيذ؛ تمنع الضغط المتكرر. */
    val isProcessing: Boolean = false,
    @StringRes val errorMessageResId: Int? = null,
    @StringRes val successMessageResId: Int? = null,
    /** أوامر أرشفة/تعديل لم تكتمل (Pending) أو فشلت، مفهرسة بمعرّف السجل؛ لا تُعرض أبداً كمكتملة. */
    val pendingOps: Map<String, UserPendingOperation> = emptyMap(),
    /** معرّفات السجلات المُدارة الغائبة عن الراوتر (سجل اكتشاف MISSING مفتوح). */
    val missingKeys: Set<String> = emptySet(),
    /** حفظ تعديل مستخدم جارٍ (شاشة التعديل). */
    val isEditSaving: Boolean = false,
    /** خطأ آخر محاولة حفظ تعديل (يُعرض داخل شاشة التعديل لا في S16). */
    @StringRes val editErrorResId: Int? = null,
    /** قُبل التعديل (نُفِّذ أو وُضع في الطابور)؛ تستهلكه شاشة التعديل ثم تعود. */
    val editAccepted: Boolean = false,
    /** نجح الحفظ لكن عملية الراوتر الإلزامية لم تكتمل (PENDING/FAILED): تحذير لا نجاح كامل. */
    @StringRes val warningMessageResId: Int? = null,
    /** إنشاء مستخدم فردي جارٍ (يمنع الضغط المتكرر داخل النموذج). */
    val isCreating: Boolean = false,
    /** خطأ آخر محاولة إنشاء (يُعرض داخل نموذج الإنشاء لا كرسالة عامة). */
    @StringRes val createErrorResId: Int? = null,
    /** قُبل الإنشاء (حُفظ السجل، مكتملاً أو معلّقاً)؛ تستهلكه الواجهة لإغلاق النموذج. */
    val createAccepted: Boolean = false,
    /** مؤشرات حالة الاستهلاك ونشاط اليوم (قراءة User Manager). */
    val usage: UsageStatsState = UsageStatsState.Idle,
    /** الحالة العامة لكل مستخدم من محرك UM (null = لا مصدر إسنادات على هذا الراوتر أو لم تُقرأ بعد؛ فلاتر الحالة العامة مخفية). */
    val aggregates: ps.mgtik.hotspot.domain.umengine.AssignmentAggregates? = null,
    /** إجراء جماعي جارٍ (null = لا شيء). يمنع غيره من العمليات عبر [isProcessing]. */
    val bulk: BulkProgress? = null,
    /** نتيجة آخر إجراء جماعي؛ تستهلكها الواجهة ثم [UsersViewModel.clearBulkResult]. */
    val bulkResult: BulkResult? = null
)

/**
 * UsersViewModel - إدارة دورة حياة المستخدم وأرشيف الحسابات السابقة (§8)
 */
@HiltViewModel
class UsersViewModel @Inject constructor(
    private val getSessionStateUseCase: GetSessionStateUseCase,
    private val userRepository: IUserRepository,
    private val listManagedUsersUseCase: ListManagedUsersUseCase,
    private val listNullUsersUseCase: ListNullUsersUseCase,
    private val enableUserUseCase: EnableUserUseCase,
    private val disableUserUseCase: DisableUserUseCase,
    private val renewUserPackageUseCase: RenewUserPackageUseCase,
    private val archiveUserUseCase: ArchiveUserUseCase,
    private val editUserUseCase: EditUserUseCase,
    private val reconcileUserRegistryUseCase: ReconcileUserRegistryUseCase,
    private val getArchivedUsersUseCase: GetArchivedUsersUseCase,
    private val createNormalUserUseCase: CreateNormalUserUseCase,
    private val createManagedSubscriberUseCase: CreateManagedSubscriberUseCase,
    private val userMan: ps.mgtik.hotspot.data.userman.UserManSource,
    private val getRouterConfig: ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase,
    private val routerState: ps.mgtik.hotspot.domain.repository.IRouterStateManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(UsersUiState())
    val uiState: StateFlow<UsersUiState> = _uiState.asStateFlow()

    private var archivedJob: Job? = null
    private var managedJob: Job? = null
    private var nullJob: Job? = null
    private var usageJob: Job? = null
    private var aggregatesJob: Job? = null
    private var archiveCursor: String? = null

    private companion object {
        const val ARCHIVE_PAGE_SIZE = 30
    }

    init {
        observeManagedUsers()
        observeNullUsers()
        observePendingOperations()
        observeMissingUsers()
        observeUsageTriggers()
        // بعد عودة الاتصال أو استئناف التطبيق، أعد قراءة مؤشرات User Manager التي ربما فشلت أثناء الانقطاع.
        routerState.events
            .onEach { event ->
                if (event is ps.mgtik.hotspot.domain.model.RouterStateEvent.Reconnected ||
                    event is ps.mgtik.hotspot.domain.model.RouterStateEvent.ConnectionResumed
                ) refreshUsage(force = true)
            }
            .launchIn(viewModelScope)
    }

    /** تحديث المؤشرات عند تغيّر بيانات المستخدمين (مُدارون أو Null)؛ debounce يجمع دفعات اللقطات المتتالية في قراءة واحدة. */
    @OptIn(FlowPreview::class)
    private fun observeUsageTriggers() {
        // يتغيّر الزناد بتغيّر «مجموعة الأسماء» فقط: تحديث حقل (حالة مزامنة/وقت) في سجل لا يغيّر ما يُقرأ من الراوتر،
        // وكان كل لقطة Firestore تُطلق قراءة دفعية كاملة جديدة.
        // تُشتق الأسماء من قائمتين فقط (لا من كل حالة الشاشة): تغيّر isProcessing/تقدّم الجماعي/الرسائل لا يعيد بناء مجموعات كل المستخدمين
        val managedNames = _uiState.map { it.managedUsers }.distinctUntilChanged().map { l -> l.mapTo(HashSet()) { it.routerUsername } }.distinctUntilChanged()
        val nullNames = _uiState.map { it.nullUsers }.distinctUntilChanged().map { l -> l.mapTo(HashSet()) { it.routerUsername } }.distinctUntilChanged()
        combine(managedNames, nullNames) { managed, nulls -> managed to nulls }
            .distinctUntilChanged()
            .filter { (managed, nulls) -> managed.isNotEmpty() || nulls.isNotEmpty() }
            .debounce(600)
            .onEach { refreshUsage() }
            .launchIn(viewModelScope)
    }

    /** قراءة دفعية واحدة من User Manager؛ استدعاء جديد يلغي السابق. تُحتفظ آخر لقطة ناجحة معروضة أثناء إعادة القراءة فقط. */
    fun refreshUsage(force: Boolean = false) {
        usageJob?.cancel()
        _uiState.update {
            it.copy(usage = (it.usage as? UsageStatsState.Loaded)?.copy(refreshing = true) ?: UsageStatsState.Loading)
        }
        usageJob = viewModelScope.launch {
            val res = safe { userRepository.getUsageSnapshot(force) }
            _uiState.update {
                when (res) {
                    is AppResult.Success -> it.copy(usage = UsageStatsState.Loaded(res.data))
                    is AppResult.Error -> it.copy(usage = UsageStatsState.Failed(ErrorTranslator.resIdOf(res.error)))
                    is AppResult.Loading -> it
                }
            }
        }
        refreshAggregates(force)
    }

    /**
     * الحالة العامة لكل المستخدمين من محرك UM (قراءة واحدة مشتركة). فشل القراءة أو غياب المصدر يُخفي فلاتر الحالة العامة
     * ولا يُبقي نتيجة قديمة على أنها حالية.
     */
    fun refreshAggregates(force: Boolean = false) {
        aggregatesJob?.cancel()
        aggregatesJob = viewModelScope.launch {
            val config = try { getRouterConfig().first().takeIf { it.host.isNotBlank() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            val res = if (config == null) null else safe { userMan.assignmentAggregatesShared(config, force) }
            _uiState.update { it.copy(aggregates = (res as? AppResult.Success)?.data) }
        }
    }

    private fun observeMissingUsers() {
        getSessionStateUseCase.gate(onSignedOut = { _uiState.update { it.copy(missingKeys = emptySet()) } }) { userRepository.listMissingUsers() }
            .onEach { list -> _uiState.update { it.copy(missingKeys = list.mapTo(HashSet()) { d -> d.key }) } }
            .catch { /* مؤشر عرض فقط */ }
            .launchIn(viewModelScope)
    }

    private fun observePendingOperations() {
        getSessionStateUseCase.gate(onSignedOut = { _uiState.update { it.copy(pendingOps = emptyMap()) } }) { userRepository.observePendingOperations() }
            .onEach { ops -> _uiState.update { it.copy(pendingOps = ops) } }
            .catch { /* الحالة المعلّقة للعرض فقط؛ فشل مراقبتها لا يعطّل القوائم */ }
            .launchIn(viewModelScope)
    }

    private fun observeManagedUsers() {
        managedJob?.cancel()
        managedJob = getSessionStateUseCase.gate(onSignedOut = { archivedJob?.cancel(); archiveCursor = null; usageJob?.cancel(); aggregatesJob?.cancel(); _uiState.update { it.copy(managedUsers = emptyList(), nullUsers = emptyList(), archivedUsers = emptyList(), hasMoreArchived = false, usage = UsageStatsState.Idle, aggregates = null, usersLoadErrorResId = null) } }) { listManagedUsersUseCase() }
            .onEach { list -> _uiState.update { it.copy(managedUsers = list, isUsersLoading = false, usersLoadErrorResId = null) } }
            .catch { e ->
                val res = ErrorTranslator.resIdOf(ApiError.mapThrowable(e))
                _uiState.update { it.copy(isUsersLoading = false, usersLoadErrorResId = res, errorMessageResId = res) }
            }
            .launchIn(viewModelScope)
    }

    private fun observeNullUsers() {
        nullJob?.cancel()
        nullJob = getSessionStateUseCase.gate { listNullUsersUseCase() }
            .onEach { list -> _uiState.update { it.copy(nullUsers = list, usersLoadErrorResId = null) } }
            .catch { e ->
                val res = ErrorTranslator.resIdOf(ApiError.mapThrowable(e))
                _uiState.update { it.copy(usersLoadErrorResId = res, errorMessageResId = res) }
            }
            .launchIn(viewModelScope)
    }

    /** إعادة محاولة تحميل قوائم المشتركين بعد فشل (تنتهي المراقبة عند الخطأ، فتُعاد من جديد). */
    fun retryLoadUsers() {
        _uiState.update { it.copy(isUsersLoading = true, usersLoadErrorResId = null) }
        observeManagedUsers()
        observeNullUsers()
    }

    /**
     * يعيد تحميل الأرشيف من أول صفحة (يُستدعى عند فتح S22 وبعد كل أرشفة ناجحة). استدعاء جديد يلغي السابق،
     * فلا تتراكم طلبات ولا تُخلط صفحات جلسة قديمة بجديدة.
     */
    fun loadArchivedUsers() {
        archivedJob?.cancel()
        archiveCursor = null
        _uiState.update { it.copy(isLoading = true, isLoadingMore = false, archiveErrorResId = null) }
        archivedJob = viewModelScope.launch {
            when (val res = fetchArchivePage(null)) {
                is AppResult.Success -> {
                    archiveCursor = res.data.nextCursor
                    _uiState.update {
                        it.copy(
                            archivedUsers = res.data.items,
                            hasMoreArchived = res.data.nextCursor != null,
                            isLoading = false
                        )
                    }
                }
                is AppResult.Error -> _uiState.update {
                    it.copy(isLoading = false, archiveErrorResId = ErrorTranslator.resIdOf(res.error))
                }
                is AppResult.Loading -> _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    /** الصفحة التالية من الأرشيف؛ لا شيء إن لم تبقَ صفحات أو كان تحميل جارياً. */
    fun loadMoreArchivedUsers() {
        val cursor = archiveCursor ?: return
        val st = _uiState.value
        if (st.isLoading || st.isLoadingMore || !st.hasMoreArchived) return
        _uiState.update { it.copy(isLoadingMore = true, archiveErrorResId = null) }
        archivedJob = viewModelScope.launch {
            when (val res = fetchArchivePage(cursor)) {
                is AppResult.Success -> {
                    archiveCursor = res.data.nextCursor
                    _uiState.update {
                        // دمج بلا تكرار (معرّف الأرشيف مفتاح القائمة في الواجهة)
                        val merged = (it.archivedUsers + res.data.items).distinctBy { a -> a.archiveId }
                        it.copy(archivedUsers = merged, hasMoreArchived = res.data.nextCursor != null, isLoadingMore = false)
                    }
                }
                is AppResult.Error -> _uiState.update {
                    it.copy(isLoadingMore = false, archiveErrorResId = ErrorTranslator.resIdOf(res.error))
                }
                is AppResult.Loading -> _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    private suspend fun fetchArchivePage(cursor: String?): AppResult<ArchivedUsersPage> =
        if (!getSessionStateUseCase().first().isAuthenticated) {
            AppResult.Success(ArchivedUsersPage(emptyList(), null))
        } else try {
            getArchivedUsersUseCase(ARCHIVE_PAGE_SIZE, cursor)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Error(ApiError.mapThrowable(e))
        }

    fun syncWithRouter() {
        if (_uiState.value.isSyncing) return
        _uiState.update { it.copy(isSyncing = true, successMessageResId = null, errorMessageResId = null) }
        viewModelScope.launch {
            val res = safe { reconcileUserRegistryUseCase() }
            _uiState.update {
                when (res) {
                    is AppResult.Success -> it.copy(isSyncing = false, successMessageResId = R.string.msg_users_synced)
                    is AppResult.Error -> it.copy(isSyncing = false, errorMessageResId = ErrorTranslator.resIdOf(res.error))
                    is AppResult.Loading -> it.copy(isSyncing = false)
                }
            }
            // قراءة إجبارية واحدة بعد كل مزامنة (نجحت أو فشلت): نتيجتها أو خطؤها يظهر في الشريط؛ ولا يستدعيها أحد قبلها
            refreshUsage(force = true)
        }
    }

    fun enableUser(recordUuid: String) = runOperation(R.string.msg_user_enabled) { enableUserUseCase(recordUuid) }

    fun disableUser(recordUuid: String) = runOperation(R.string.msg_user_disabled) { disableUserUseCase(recordUuid) }

    /** تجديد NORMAL: target = null ⇒ الباقة الحالية. QUEUED ⇒ «بانتظار التنفيذ»؛ التحديث الفعلي يصل بتغيّر السجل بعد نجاح التنفيذ. */
    fun renewPackage(recordUuid: String, target: RenewTarget? = null) =
        runOperation(R.string.msg_user_renewed, queuedResId = R.string.msg_user_renew_queued) { renewUserPackageUseCase(recordUuid, target) }

    /** QUEUED ⇒ رسالة «بانتظار التنفيذ» (لا «تمت»)؛ COMPLETED ⇒ رسالة النجاح. */
    fun archiveUser(recordUuid: String, reason: String) =
        runOperation(R.string.msg_user_archived, queuedResId = R.string.msg_user_archive_queued) { archiveUserUseCase(recordUuid, reason) }

    fun editUser(request: UserEditRequest) {
        if (_uiState.value.isEditSaving) return
        _uiState.update { it.copy(isEditSaving = true, editErrorResId = null, editAccepted = false) }
        viewModelScope.launch {
            val res = safe { editUserUseCase(request) }
            _uiState.update {
                when (res) {
                    is AppResult.Success -> {
                        val queued = res.data == UserOperationOutcome.QUEUED
                        it.copy(
                            isEditSaving = false,
                            editAccepted = true,
                            successMessageResId = if (queued) R.string.msg_user_edit_queued else R.string.msg_user_edited
                        )
                    }
                    is AppResult.Error -> it.copy(isEditSaving = false, editErrorResId = ErrorTranslator.resIdOf(res.error))
                    is AppResult.Loading -> it.copy(isEditSaving = false)
                }
            }
        }
    }

    /** تستهلكه شاشة التعديل بعد العودة، وتمسح خطأ المحاولة السابقة عند فتحها. */
    fun clearEditState() {
        _uiState.update { it.copy(editAccepted = false, editErrorResId = null) }
    }

    /** حذف حساب المستخدم من الراوتر (يبقى سجله السحابي «مفقوداً»). QUEUED ⇒ معلّق لا مكتمل. */
    fun deleteFromRouter(recordUuid: String) =
        runOperation(R.string.msg_user_router_deleted, queuedResId = R.string.msg_user_router_delete_queued) {
            userRepository.deleteUserFromRouter(recordUuid, IdempotencyKeyProvider.generateKey())
        }

    fun reExportToRouter(recordUuid: String) =
        runOperation(R.string.msg_user_reexported, queuedResId = R.string.msg_user_reexport_queued) {
            userRepository.reExportUserToRouter(recordUuid, IdempotencyKeyProvider.generateKey())
        }

    /** غاب الحساب عن الراوتر ⇒ يُعاد إنشاؤه من مصدره المحفوظ (يشمل المستخدم الفردي الذي لم يكتمل إنشاؤه)؛ موجود ⇒ تُعاد مزامنة حالته. */
    fun retryUserSync(recordUuid: String) = runOperation(R.string.msg_user_sync_retried) {
        userRepository.retryCreationFailedUser(recordUuid, IdempotencyKeyProvider.generateKey())
    }

    // ───────────── إنشاء مستخدم فردي (S16) ─────────────

    /**
     * مستخدم عادي فردي. SYNCED ⇒ نجاح؛ PENDING/FAILED ⇒ السجل محفوظ لكن الحساب لم يُنشأ على الراوتر بعد: تحذير صريح
     * (يظهر السجل بشارة المزامنة وزر إعادة المزامنة)، لا «تم الإنشاء». [key] يُولَّد مرة لكل فتح للنموذج (idempotency).
     */
    fun createNormalUser(draft: NewNormalUser, key: String) = runCreate {
        when (val res = safe { createNormalUserUseCase(draft, key) }) {
            is AppResult.Success -> {
                val synced = res.data.syncStatus == UserSyncStatus.SYNCED
                CreateResult.Accepted(
                    success = if (synced) R.string.msg_user_created else null,
                    warning = if (synced) null else
                        if (res.data.syncStatus == UserSyncStatus.FAILED) R.string.msg_user_created_router_failed else R.string.msg_user_created_router_pending
                )
            }
            is AppResult.Error -> CreateResult.Rejected(ErrorTranslator.resIdOf(res.error))
            is AppResult.Loading -> CreateResult.Rejected(null)
        }
    }

    /** مشترك شهري: المسار نفسه الذي تستعمله لوحة الفوترة (CreateSubscriptionUseCase) مع مالك admin؛ التنفيذ المعلّق على الراوتر يظهر تحذيراً. */
    fun createSubscriber(draft: NewSubscription, subscriptionId: String) = runCreate {
        when (val res = safe { createManagedSubscriberUseCase(draft, subscriptionId) }) {
            is AppResult.Success -> {
                val synced = res.data.execution == SubscriptionExecution.SYNCED
                CreateResult.Accepted(
                    success = if (synced) R.string.msg_subscription_created else null,
                    warning = if (synced) null else R.string.sub_msg_router_pending
                )
            }
            is AppResult.Error -> CreateResult.Rejected(ErrorTranslator.resIdOf(res.error))
            is AppResult.Loading -> CreateResult.Rejected(null)
        }
    }

    private sealed interface CreateResult {
        data class Accepted(@StringRes val success: Int?, @StringRes val warning: Int?) : CreateResult
        data class Rejected(@StringRes val errorResId: Int?) : CreateResult
    }

    private fun runCreate(block: suspend () -> CreateResult) {
        if (_uiState.value.isCreating) return
        _uiState.update { it.copy(isCreating = true, createErrorResId = null, createAccepted = false) }
        viewModelScope.launch {
            val res = block()
            _uiState.update {
                when (res) {
                    is CreateResult.Accepted -> it.copy(
                        isCreating = false, createAccepted = true,
                        successMessageResId = res.success, warningMessageResId = res.warning
                    )
                    is CreateResult.Rejected -> it.copy(isCreating = false, createErrorResId = res.errorResId ?: R.string.ERR_UNKNOWN)
                }
            }
        }
    }

    /** تستهلكه الواجهة بعد إغلاق نموذج الإنشاء، وتمسح خطأ المحاولة السابقة عند فتحه. */
    fun clearCreateState() {
        _uiState.update { it.copy(createAccepted = false, createErrorResId = null) }
    }

    fun disableNullUser(routerUsername: String) = runOperation(R.string.msg_null_user_disabled) {
        userRepository.disableNullUser(routerUsername, IdempotencyKeyProvider.generateKey())
    }

    fun deleteNullUser(routerUsername: String) = runOperation(R.string.msg_null_user_deleted) {
        userRepository.deleteNullUser(routerUsername, IdempotencyKeyProvider.generateKey())
    }

    fun adoptNullUser(routerUsername: String, ownerId: String) {
        if (ownerId.isBlank()) return
        runOperation(R.string.msg_user_adopted) {
            userRepository.adoptNullUser(routerUsername, ownerId, IdempotencyKeyProvider.generateKey())
        }
    }

    // ───────────── الإجراءات الجماعية (S16) ─────────────

    /**
     * ينفّذ [action] على [recordUuids] **تسلسلياً** (الراوتر اتصال واحد) بنفس حالات الإجراء الفردي ومفاتيح idempotency مستقلة لكل مستخدم.
     * فشل مستخدم لا يوقف الباقي؛ النتيجة تفصّل المكتمل/المعلّق/الفاشل. [reason] لازم للأرشفة، و[renewTarget] للتجديد (null = الباقة الحالية).
     */
    @Volatile private var cancelBulkRequested = false

    fun runBulk(action: BulkUserAction, recordUuids: List<String>, reason: String? = null, renewTarget: RenewTarget? = null) {
        val ids = recordUuids.distinct()
        if (ids.isEmpty() || _uiState.value.isProcessing) return
        if (action == BulkUserAction.ARCHIVE && reason.isNullOrBlank()) return
        cancelBulkRequested = false
        _uiState.update { it.copy(isProcessing = true, bulk = BulkProgress(action, 0, ids.size), bulkResult = null, successMessageResId = null, errorMessageResId = null) }
        viewModelScope.launch {
            var ok = 0
            var queued = 0
            val failed = LinkedHashSet<String>()
            if (action == BulkUserAction.DELETE_FROM_ROUTER) {
                when (val result = safe {
                    userRepository.deleteUsersFromRouter(ids, shouldCancel = { cancelBulkRequested }) { done, total ->
                        _uiState.update { it.copy(bulk = BulkProgress(action, done, total)) }
                    }
                }) {
                    is AppResult.Success -> {
                        val completed = result.data.items.filter {
                            it.status == ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.DELETED ||
                                it.status == ps.mgtik.hotspot.domain.model.LocalUmDeleteStatus.ALREADY_ABSENT
                        }
                        ok = completed.size
                        failed += result.data.items.filterNot { it in completed }.map { it.recordUuid }
                    }
                    else -> failed += ids
                }
            } else {
                ids.forEachIndexed { i, uuid ->
                    val res = safe {
                        when (action) {
                            BulkUserAction.ENABLE -> enableUserUseCase(uuid)
                            BulkUserAction.DISABLE -> disableUserUseCase(uuid)
                            BulkUserAction.RENEW -> renewUserPackageUseCase(uuid, renewTarget)
                            BulkUserAction.ARCHIVE -> archiveUserUseCase(uuid, reason!!.trim())
                            BulkUserAction.DELETE_FROM_ROUTER -> error("handled above")
                            BulkUserAction.REEXPORT -> userRepository.reExportUserToRouter(uuid, IdempotencyKeyProvider.generateKey())
                            BulkUserAction.RETRY_SYNC -> userRepository.retryCreationFailedUser(uuid, IdempotencyKeyProvider.generateKey())
                        }
                    }
                    when (res) {
                        is AppResult.Success -> if (res.data == UserOperationOutcome.QUEUED) queued++ else ok++
                        else -> failed += uuid
                    }
                    _uiState.update { it.copy(bulk = BulkProgress(action, i + 1, ids.size)) }
                }
            }
            cancelBulkRequested = false
            _uiState.update {
                it.copy(
                    isProcessing = false, bulk = null,
                    bulkResult = BulkResult(action, ids.size, ok, queued, failed.size, failed)
                )
            }
            refreshUsage(force = true)
        }
    }

    /** يوقف الحذف بعد إكمال التحقق من الدفعة الحالية؛ لا يقطع أوامر RouterOS في منتصف الدفعة. */
    fun cancelBulk() { cancelBulkRequested = true }

    fun clearBulkResult() {
        _uiState.update { it.copy(bulkResult = null) }
    }

    private suspend fun <T> safe(block: suspend () -> AppResult<T>): AppResult<T> = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        AppResult.Error(ApiError.mapThrowable(e))
    }

    private fun runOperation(
        @StringRes successResId: Int,
        @StringRes queuedResId: Int? = null,
        block: suspend () -> AppResult<*>
    ) {
        if (_uiState.value.isProcessing) return
        _uiState.update { it.copy(isProcessing = true, successMessageResId = null, errorMessageResId = null) }
        viewModelScope.launch {
            val res = safe(block)
            _uiState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isProcessing = false,
                        successMessageResId = if (queuedResId != null && res.data == UserOperationOutcome.QUEUED) queuedResId else successResId
                    )
                    is AppResult.Error -> it.copy(isProcessing = false, errorMessageResId = ErrorTranslator.resIdOf(res.error))
                    is AppResult.Loading -> it.copy(isProcessing = false)
                }
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(successMessageResId = null, errorMessageResId = null, warningMessageResId = null) }
    }
}
