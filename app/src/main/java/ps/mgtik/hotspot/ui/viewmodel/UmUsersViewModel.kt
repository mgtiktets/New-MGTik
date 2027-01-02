package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UmPackage
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.data.userman.PageToken
import ps.mgtik.hotspot.domain.umengine.AggregateState
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

enum class UmUsersFilter { ALL, ENABLED, DISABLED }
enum class UmSubscriptionFilter { ALL, ACTIVE, WAITING, USED, EXPIRED, NO_PROFILE, NEEDS_REVIEW }

internal fun requiresFullUserSnapshot(
    query: String,
    filter: UmUsersFilter,
    profileFilter: String?,
    subscriptionFilter: UmSubscriptionFilter
): Boolean =
    query.isNotBlank() ||
        filter != UmUsersFilter.ALL ||
        profileFilter != null ||
        subscriptionFilter != UmSubscriptionFilter.ALL


data class UmUsersUiState(
    val users: List<UmUser> = emptyList(),
    val profiles: List<UmPackage> = emptyList(),
    val query: String = "",
    val filter: UmUsersFilter = UmUsersFilter.ALL,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val nextPage: PageToken? = null,
    val totalCount: Int = 0,
    val profileFilter: String? = null,
    val subscriptionFilter: UmSubscriptionFilter = UmSubscriptionFilter.ALL,
    val assignmentStates: Map<String, AggregateState> = emptyMap(),
    val subscriptionStatesAvailable: Boolean = false,
    val selectedUsernames: Set<String> = emptySet()
) {
    val visibleUsers: List<UmUser>
        get() = users.asSequence()
            .filter { user -> query.isBlank() || user.name.contains(query.trim(), true) || user.comment.orEmpty().contains(query.trim(), true) || user.packageName.orEmpty().contains(query.trim(), true) }
            .filter { user -> when (filter) { UmUsersFilter.ALL -> true; UmUsersFilter.ENABLED -> !user.disabled; UmUsersFilter.DISABLED -> user.disabled } }
            .filter { user -> profileFilter == null || user.packageName.equals(profileFilter, ignoreCase = true) }
            .filter { user ->
                if (!subscriptionStatesAvailable || subscriptionFilter == UmSubscriptionFilter.ALL) true
                else when (subscriptionFilter) {
                    UmSubscriptionFilter.ALL -> true
                    UmSubscriptionFilter.ACTIVE -> assignmentStates[user.name.lowercase()] == AggregateState.ACTIVE
                    UmSubscriptionFilter.WAITING -> assignmentStates[user.name.lowercase()] == AggregateState.WAITING
                    UmSubscriptionFilter.USED -> assignmentStates[user.name.lowercase()] == AggregateState.READY
                    UmSubscriptionFilter.EXPIRED -> assignmentStates[user.name.lowercase()] == AggregateState.EXPIRED
                    UmSubscriptionFilter.NO_PROFILE -> assignmentStates[user.name.lowercase()] == AggregateState.NO_PROFILE
                    UmSubscriptionFilter.NEEDS_REVIEW -> assignmentStates[user.name.lowercase()] == AggregateState.NEEDS_REVIEW
                }
            }
            .sortedBy { it.name.lowercase() }
            .toList()
}

@HiltViewModel
class UmUsersViewModel @Inject constructor(
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager,
    private val audit: IAuditRepository,
    @ApplicationContext private val appContext: Context
) : ViewModel() {
    private fun message(@StringRes id: Int, vararg args: Any): String = appContext.getString(id, *args)

    private val _state = MutableStateFlow(UmUsersUiState())
    val state: StateFlow<UmUsersUiState> = _state.asStateFlow()

    init { refresh() }

    fun setQuery(value: String) {
        _state.value = _state.value.copy(query = value)
        if (value.isNotBlank()) loadAllPagesForFiltering()
    }
    fun setFilter(value: UmUsersFilter) {
        _state.value = _state.value.copy(filter = value)
        if (value != UmUsersFilter.ALL) loadAllPagesForFiltering()
    }
    fun setProfileFilter(value: String?) {
        _state.value = _state.value.copy(profileFilter = value)
        if (value != null) loadAllPagesForFiltering()
    }
    fun setSubscriptionFilter(value: UmSubscriptionFilter) {
        _state.value = _state.value.copy(subscriptionFilter = value)
        if (value != UmSubscriptionFilter.ALL) loadAllPagesForFiltering()
    }

    fun setUserSelected(username: String, selected: Boolean) {
        val key = username.lowercase()
        val next = _state.value.selectedUsernames.toMutableSet()
        if (selected) next += key else next -= key
        _state.value = _state.value.copy(selectedUsernames = next)
    }

    fun selectVisibleUsers() {
        _state.value = _state.value.copy(
            selectedUsernames = _state.value.visibleUsers.map { it.name.lowercase() }.toSet()
        )
    }

    fun clearSelection() {
        _state.value = _state.value.copy(selectedUsernames = emptySet())
    }

    /** تنفيذ جماعي متسلسل على الراوتر مع تحقق مستقل لكل حساب؛ الفشل الجزئي لا يخفي نجاح بقية الحسابات. */
    fun setSelectedDisabled(disabled: Boolean) {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: run {
            _state.value = _state.value.copy(error = message(R.string.um_error_router_required))
            return
        }
        if (_state.value.saving) return
        val selected = _state.value.users.filter { it.name.lowercase() in _state.value.selectedUsernames }
        if (selected.isEmpty()) return
        viewModelScope.launch {
            _state.value = _state.value.copy(saving = true, error = null, notice = null)
            val succeeded = linkedSetOf<String>()
            val failures = mutableListOf<String>()
            try {
                selected.forEach { user ->
                    when (val result = userMan.enforceDisabledState(config, user.name, disabled)) {
                        is AppResult.Success -> if (result.data) {
                            succeeded += user.name.lowercase()
                            recordAudit(
                                if (disabled) "UM_USER_DISABLED" else "UM_USER_ENABLED",
                                "User Manager account ${user.name}"
                            )?.let { failures += message(R.string.um_error_bulk_audit, user.name, it) }
                        } else {
                            failures += message(R.string.um_error_bulk_user_missing, user.name)
                            recordAudit(
                                if (disabled) "UM_USER_DISABLE_NOT_FOUND" else "UM_USER_ENABLE_NOT_FOUND",
                                "User Manager account ${user.name}"
                            )?.let { failures += message(R.string.um_error_bulk_audit, user.name, it) }
                        }
                        is AppResult.Error -> {
                            failures += "${user.name}: ${result.error.message}"
                            recordAudit(
                                if (disabled) "UM_USER_DISABLE_FAILED" else "UM_USER_ENABLE_FAILED",
                                "User Manager account ${user.name}: ${result.error.message}"
                            )?.let { failures += message(R.string.um_error_bulk_audit, user.name, it) }
                        }
                        is AppResult.Loading -> failures += message(R.string.um_error_bulk_incomplete, user.name)
                    }
                }
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(
                    users = _state.value.users.map { user ->
                        if (user.name.lowercase() in succeeded) user.copy(disabled = disabled) else user
                    },
                    selectedUsernames = _state.value.selectedUsernames - succeeded,
                    saving = false,
                    notice = message(R.string.um_notice_bulk_cancelled, succeeded.size, selected.size)
                )
                throw e
            } catch (e: Exception) {
                failures += e.message ?: message(R.string.um_error_bulk_failed, e.message ?: "")
            }
            _state.value = _state.value.copy(
                users = _state.value.users.map { user ->
                    if (user.name.lowercase() in succeeded) user.copy(disabled = disabled) else user
                },
                selectedUsernames = _state.value.selectedUsernames - succeeded,
                saving = false,
                notice = message(R.string.um_notice_bulk_updated, succeeded.size, selected.size),
                error = failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
            )
        }
    }

    fun refresh() {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: run {
            _state.value = _state.value.copy(error = message(R.string.um_error_router_required), loading = false)
            return
        }
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            try {
                val users = userMan.listUsersPage(config, force = true)
                val profiles = userMan.listPackagesShared(config, force = true)
                val assignments = userMan.assignmentAggregatesShared(config, force = true)
                val userPage = (users as? AppResult.Success)?.data
                val profileData = (profiles as? AppResult.Success)?.data
                val assignmentData = (assignments as? AppResult.Success)?.data
                _state.value = _state.value.copy(
                    users = userPage?.items ?: _state.value.users,
                    nextPage = userPage?.next,
                    totalCount = userPage?.total ?: _state.value.totalCount,
                    profiles = profileData ?: _state.value.profiles,
                    assignmentStates = assignmentData?.byUser ?: emptyMap(),
                    subscriptionStatesAvailable = assignmentData?.complete == true,
                    subscriptionFilter = if (assignmentData?.complete == true) _state.value.subscriptionFilter else UmSubscriptionFilter.ALL,
                    error = (users as? AppResult.Error)?.error?.message
                        ?: (profiles as? AppResult.Error)?.error?.message
                        ?: (assignments as? AppResult.Error)?.error?.message
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: message(R.string.um_error_refresh_failed, e.message ?: ""))
            } finally {
                _state.value = _state.value.copy(loading = false)
                if (needsAllPagesForFiltering()) loadAllPagesForFiltering()
            }
        }
    }

    /** استكمال نافذة المستخدمين من اللقطة نفسها؛ لا يعيد تنزيل الجدول من الراوتر لكل صفحة. */
    fun loadNextPage() {
        val token = _state.value.nextPage ?: return
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: run {
            _state.value = _state.value.copy(error = message(R.string.um_error_router_required))
            return
        }
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            try {
                when (val result = userMan.listUsersPage(config, token = token)) {
                    is AppResult.Success -> {
                        val page = result.data
                        val merged = LinkedHashMap(_state.value.users.associateBy { it.name.lowercase() })
                        page.items.forEach { merged[it.name.lowercase()] = it }
                        _state.value = _state.value.copy(
                            users = merged.values.toList(),
                            nextPage = page.next,
                            totalCount = page.total
                        )
                    }
                    is AppResult.Error -> _state.value = _state.value.copy(error = result.error.message)
                    is AppResult.Loading -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: message(R.string.um_error_next_page_failed, e.message ?: ""))
            } finally {
                _state.value = _state.value.copy(loading = false)
                if (needsAllPagesForFiltering()) loadAllPagesForFiltering()
            }
        }
    }

    /**
     * البحث والتصفية يجب أن يشملا اللقطة كلها لا الصفحة المرئية فقط.
     * الصفحات التالية تُقتطع من لقطة القراءة نفسها في الذاكرة؛ لا يُعاد طلب جدول المستخدمين من الراوتر.
     */
    private fun needsAllPagesForFiltering(): Boolean = requiresFullUserSnapshot(
        _state.value.query,
        _state.value.filter,
        _state.value.profileFilter,
        _state.value.subscriptionFilter
    )

    private fun loadAllPagesForFiltering() {
        if (_state.value.loading || _state.value.nextPage == null || !needsAllPagesForFiltering()) return
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: run {
            _state.value = _state.value.copy(error = message(R.string.um_error_router_required))
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            try {
                var token = _state.value.nextPage
                while (token != null) {
                    when (val result = userMan.listUsersPage(config, token = token)) {
                        is AppResult.Success -> {
                            val page = result.data
                            val merged = LinkedHashMap(_state.value.users.associateBy { it.name.lowercase() })
                            page.items.forEach { merged[it.name.lowercase()] = it }
                            token = page.next
                            _state.value = _state.value.copy(users = merged.values.toList(), nextPage = token)
                        }
                        is AppResult.Error -> {
                            _state.value = _state.value.copy(error = result.error.message)
                            token = null
                        }
                        is AppResult.Loading -> token = null
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: message(R.string.um_error_filter_failed, e.message ?: ""))
            } finally {
                _state.value = _state.value.copy(loading = false)
            }
        }
    }

    fun setDisabled(user: UmUser, disabled: Boolean) {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: run {
            _state.value = _state.value.copy(error = message(R.string.um_error_router_required))
            return
        }
        if (_state.value.saving) return
        viewModelScope.launch {
            _state.value = _state.value.copy(saving = true, error = null, notice = null)
            try {
                when (val result = userMan.enforceDisabledState(config, user.name, disabled)) {
                    is AppResult.Success -> {
                        if (result.data) {
                            _state.value = _state.value.copy(users = _state.value.users.map { if (it.name.equals(user.name, true)) it.copy(disabled = disabled) else it })
                            val auditFailure = recordAudit(
                                if (disabled) "UM_USER_DISABLED" else "UM_USER_ENABLED",
                                "User Manager account ${user.name}"
                            )
                            _state.value = _state.value.copy(
                                error = auditFailure?.let { message(R.string.um_error_audit_after_router, it) }
                            )
                        }
                        _state.value = _state.value.copy(notice = if (result.data) message(R.string.um_notice_router_updated) else message(R.string.um_notice_router_user_missing))
                    }
                    is AppResult.Error -> {
                        _state.value = _state.value.copy(error = result.error.message)
                        recordAudit(
                            if (disabled) "UM_USER_DISABLE_FAILED" else "UM_USER_ENABLE_FAILED",
                            "User Manager account ${user.name}: ${result.error.message}"
                        )
                    }
                    is AppResult.Loading -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: message(R.string.um_error_router_update_failed, e.message ?: ""))
            } finally {
                _state.value = _state.value.copy(saving = false)
            }
        }
    }

    fun updateDetails(user: UmUser, password: String, comment: String) {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: run {
            _state.value = _state.value.copy(error = message(R.string.um_error_router_required))
            return
        }
        if (_state.value.saving) return
        viewModelScope.launch {
            _state.value = _state.value.copy(saving = true, error = null, notice = null)
            try {
                when (val result = userMan.updateUserDetails(
                    config = config,
                    name = user.name,
                    password = password.takeIf { it.isNotBlank() },
                    comment = comment
                )) {
                    is AppResult.Success -> {
                        if (result.data) {
                            _state.value = _state.value.copy(
                                users = _state.value.users.map {
                                    if (it.name.equals(user.name, true)) it.copy(comment = comment) else it
                                },
                                notice = message(R.string.um_notice_user_details_updated)
                            )
                            val auditFailure = recordAudit("UM_USER_DETAILS_UPDATED", "User Manager account ${user.name}")
                            if (auditFailure != null) {
                                _state.value = _state.value.copy(
                                    error = message(R.string.um_error_audit_after_router, auditFailure)
                                )
                            }
                        } else {
                            _state.value = _state.value.copy(error = message(R.string.um_error_user_details_unverified))
                        }
                    }
                    is AppResult.Error -> {
                        _state.value = _state.value.copy(error = result.error.message)
                        recordAudit("UM_USER_DETAILS_UPDATE_FAILED", "User Manager account ${user.name}: ${result.error.message}")
                    }
                    is AppResult.Loading -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: message(R.string.um_error_user_details_failed, e.message ?: ""))
            } finally {
                _state.value = _state.value.copy(saving = false)
            }
        }
    }

    private suspend fun recordAudit(action: String, target: String): String? = try {
        when (val result = audit.logAction(action, target, LogSeverity.INFO)) {
            is AppResult.Success -> null
            is AppResult.Error -> result.error.message.ifBlank { message(R.string.um_error_audit_write_failed) }
            is AppResult.Loading -> message(R.string.um_error_audit_write_failed)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message ?: message(R.string.um_error_audit_write_failed)
    }

    fun create(username: String, password: String, profileName: String, comment: String) {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: run {
            _state.value = _state.value.copy(error = message(R.string.um_error_router_required))
            return
        }
        val name = username.trim()
        if (name.isBlank() || password.isBlank() || profileName.isBlank()) {
            _state.value = _state.value.copy(error = message(R.string.um_error_credentials_required))
            return
        }
        if (_state.value.saving) return
        viewModelScope.launch {
            _state.value = _state.value.copy(saving = true, error = null, notice = null)
            try {
                when (val result = userMan.createUser(
                    config = config,
                    name = name,
                    password = password,
                    comment = comment.trim(),
                    packageName = profileName,
                    disabled = false
                )) {
                    is AppResult.Success -> {
                        val auditFailure = recordAudit("UM_USER_CREATED", "User Manager account $name")
                        _state.value = _state.value.copy(
                            notice = if (auditFailure == null) message(R.string.um_notice_account_created)
                                else message(R.string.um_notice_account_created_audit_failed, auditFailure)
                        )
                        refresh()
                    }
                    is AppResult.Error -> {
                        _state.value = _state.value.copy(error = result.error.message)
                        recordAudit("UM_USER_CREATE_FAILED", "User Manager account $name: ${result.error.message}")
                    }
                    is AppResult.Loading -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: message(R.string.um_error_account_create_failed, e.message ?: ""))
            } finally {
                _state.value = _state.value.copy(saving = false)
            }
        }
    }
}
