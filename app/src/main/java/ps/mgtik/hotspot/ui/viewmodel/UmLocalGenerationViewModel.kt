package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.IdempotencyKeyProvider
import ps.mgtik.hotspot.data.userman.UmStartMode
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.generation.GenerationRules
import ps.mgtik.hotspot.domain.model.GenerationCommandRequest
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.VALIDITY_START_ASSIGNED
import ps.mgtik.hotspot.domain.model.VALIDITY_START_FIRST_AUTH
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.usecase.StartNewOrderGenerationUseCase
import javax.inject.Inject

data class UmLocalGenerationInput(
    val count: Int,
    val prefix: String,
    val format: String,
    val codeLength: Int,
    val mode: String,
    val passwordType: String,
    val passwordLength: Int,
    val comment: String
)

data class UmLocalGenerationState(
    val profiles: List<Profile> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val refreshedAt: Long? = null,
    val isSubmitting: Boolean = false,
    val errorMessageResId: Int? = null,
    val fieldErrors: Map<String, Int> = emptyMap()
)

sealed interface UmLocalGenerationEvent {
    data class Started(val executionId: String) : UmLocalGenerationEvent
}

@HiltViewModel
class UmLocalGenerationViewModel @Inject constructor(
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager,
    private val startGenerationUseCase: StartNewOrderGenerationUseCase
) : ViewModel() {
    private val _state = MutableStateFlow(UmLocalGenerationState())
    val state: StateFlow<UmLocalGenerationState> = _state.asStateFlow()
    private val eventChannel = Channel<UmLocalGenerationEvent>(Channel.BUFFERED)
    val events: Flow<UmLocalGenerationEvent> = eventChannel.receiveAsFlow()
    private var formKey: String? = null

    init { refresh() }

    fun refresh() {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: run {
            _state.value = _state.value.copy(loading = false, error = null, errorMessageResId = R.string.um_error_router_required)
            return
        }
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null, errorMessageResId = null)
            try {
                when (val result = userMan.listPackagesShared(config, force = true)) {
                    is AppResult.Success -> _state.value = _state.value.copy(
                        profiles = result.data.map { p ->
                            Profile(
                                id = p.name,
                                linkedProfileName = p.name,
                                displayNameAr = p.name,
                                displayNameEn = p.name,
                                rateLimitTxKbps = p.txKbps,
                                rateLimitRxKbps = p.rxKbps,
                                sharedUsers = p.sharedUsers,
                                limitUptimeSeconds = p.uptimeSeconds,
                                limitTransferBytes = p.transferBytes,
                                validityHours = ((p.validitySeconds ?: 0L) / 3600L).toInt(),
                                validityUnlimited = p.validityUnlimited,
                                sharedUnlimited = p.sharedUnlimited,
                                validityStart = if (p.startMode == UmStartMode.ON_ASSIGN) VALIDITY_START_ASSIGNED else VALIDITY_START_FIRST_AUTH
                            )
                        }.sortedBy { it.linkedProfileName.lowercase() },
                        error = null,
                        refreshedAt = System.currentTimeMillis()
                    )
                    is AppResult.Error -> _state.value = _state.value.copy(error = result.error.message)
                    is AppResult.Loading -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message, errorMessageResId = if (e.message.isNullOrBlank()) R.string.um_error_generation_profiles_load else null)
            } finally {
                _state.value = _state.value.copy(loading = false)
            }
        }
    }

    fun start(profile: Profile?, input: UmLocalGenerationInput) {
        if (_state.value.isSubmitting) return
        val violations = GenerationRules.validate(
            profile?.id.orEmpty(), "router-local", input.count, input.format, input.prefix, input.codeLength,
            input.mode, input.passwordType, input.passwordLength, input.comment
        )
        if (profile == null || violations.isNotEmpty()) {
            _state.value = _state.value.copy(
                fieldErrors = violations.mapValues { (_, code) -> GenerationMessages.forCode(code) },
                errorMessageResId = null
            )
            return
        }
        val key = formKey ?: IdempotencyKeyProvider.generateKey().also { formKey = it }
        val request = GenerationCommandRequest(
            profileId = profile.linkedProfileName,
            profileName = profile.linkedProfileName,
            ownerId = "router-local",
            count = input.count,
            format = input.format,
            prefix = input.prefix,
            codeLength = input.codeLength,
            mode = input.mode,
            passwordType = input.passwordType,
            passwordLength = input.passwordLength,
            comment = input.comment.trim()
        )
        viewModelScope.launch {
            _state.value = _state.value.copy(isSubmitting = true, fieldErrors = emptyMap(), errorMessageResId = null)
            try {
                val result = try {
                    startGenerationUseCase(request, key)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppResult.Error(ps.mgtik.hotspot.core.result.ApiError.mapThrowable(e))
                }
                when (result) {
                    is AppResult.Success -> {
                        formKey = null
                        eventChannel.send(UmLocalGenerationEvent.Started(result.data.executionId))
                    }
                    is AppResult.Error -> _state.value = _state.value.copy(
                        fieldErrors = result.error.fieldErrors?.mapValues { (_, code) -> GenerationMessages.forCode(code) } ?: emptyMap(),
                        errorMessageResId = GenerationMessages.forCode(result.error.code)
                    )
                    is AppResult.Loading -> Unit
                }
            } finally {
                _state.value = _state.value.copy(isSubmitting = false)
            }
        }
    }
}
