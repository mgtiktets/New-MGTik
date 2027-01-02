package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.servicespackages.ChangeResult
import ps.mgtik.hotspot.data.servicespackages.DeploymentController
import ps.mgtik.hotspot.data.servicespackages.DeploymentState
import ps.mgtik.hotspot.data.servicespackages.PackageAction
import ps.mgtik.hotspot.data.servicespackages.PackageActionResult
import ps.mgtik.hotspot.data.servicespackages.ServicesPackagesRepository
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.servicespackages.Advisor
import ps.mgtik.hotspot.domain.servicespackages.ChangePlan
import ps.mgtik.hotspot.domain.servicespackages.ChangeWarning
import ps.mgtik.hotspot.domain.servicespackages.Finding
import ps.mgtik.hotspot.domain.servicespackages.Inventory
import ps.mgtik.hotspot.domain.servicespackages.ServiceChange
import ps.mgtik.hotspot.domain.servicespackages.ServiceRules
import ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies
import ps.mgtik.hotspot.domain.servicespackages.UpdateInfo
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

data class ServicesPackagesUiState(
    val inventory: Inventory? = null,
    val update: UpdateInfo? = null,
    val findings: List<Finding> = emptyList(),
    val loading: Boolean = false,
    val applying: Boolean = false,
    val checkingUpdates: Boolean = false,
    /** خطة بانتظار تأكيد المستخدم أو إظهار سبب المنع. */
    val pending: ChangePlan? = null,
    val lastResult: ChangeResult? = null,
    @StringRes val errorResId: Int? = null,
    val packageNotice: String? = null
) {
    /** أثناء أي عملية لا تبدأ عملية أخرى. */
    val busy: Boolean get() = loading || applying || checkingUpdates
}

@HiltViewModel
class ServicesPackagesViewModel @Inject constructor(
    private val repository: ServicesPackagesRepository,
    private val getRouterConfig: GetRouterConfigUseCase,
    private val deployments: DeploymentController
) : ViewModel() {
    private val _state = MutableStateFlow(ServicesPackagesUiState())
    val state: StateFlow<ServicesPackagesUiState> = _state.asStateFlow()

    val activity: StateFlow<List<OpsEvent>> =
        repository.activity().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** الراوتر الذي قُرئت منه اللقطة: لا يُطبَّق تغيير أو تُعرض بيانات على راوتر آخر. */
    private var snapshotHost: String? = null

    init { refresh() }

    val deployment: StateFlow<DeploymentState> = deployments.state

    fun loadCatalog() = deploy { deployments.loadCatalog(it) }

    /** [fileNames] ما أكّده المستخدم في ورقة التأكيد. */
    fun transfer(fileNames: Set<String>, allowEnableFtp: Boolean) = deploy { config ->
        val selected = deployments.state.value.catalog?.packages.orEmpty().filter { it.fileName in fileNames }
        deployments.transfer(config, selected, allowEnableFtp)
    }

    fun rebootAndInstall() = deploy { deployments.rebootAndInstall(it) }
    fun uploadLocalPackage(file: java.io.File, allowEnableFtp: Boolean) = deploy { deployments.uploadLocalPackage(it, file, allowEnableFtp) }
    fun deleteRouterFile(name: String) = deploy { deployments.deleteFile(it, name) }
    fun cancelDeployment() = deployments.cancel()

    private fun deploy(block: (RouterConfig) -> Unit) {
        if (_state.value.busy || deployments.state.value.busy) return
        viewModelScope.launch { config()?.let(block) }
    }

    fun refresh() {
        if (_state.value.busy) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            val config = config() ?: return@launch
            load(config)
        }
    }

    private suspend fun load(config: RouterConfig) {
        when (val r = repository.inventory(config)) {
            is AppResult.Success -> {
                val update = _state.value.update.takeIf { snapshotHost == config.host }
                snapshotHost = config.host
                _state.update {
                    it.copy(inventory = r.data, update = update, findings = Advisor.analyze(r.data, update), loading = false, errorResId = null)
                }
            }
            is AppResult.Error -> _state.update { it.copy(loading = false, errorResId = ErrorTranslator.resIdOf(r.error)) }
            is AppResult.Loading -> _state.update { it.copy(loading = false) }
        }
    }

    /** لا يرسل شيئاً: يحسب الأثر والمنع ليُعرضا قبل التأكيد. */
    fun request(change: ServiceChange) {
        val inv = _state.value.inventory ?: return
        val services = inv.services ?: return
        if (_state.value.busy || deployments.state.value.busy) return
        _state.update { it.copy(pending = ServiceRules.plan(change, services, inv.link), lastResult = null) }
    }

    fun dismissPending() = _state.update { it.copy(pending = null) }
    fun dismissResult() = _state.update { it.copy(lastResult = null) }

    fun confirm() {
        val plan = _state.value.pending ?: return
        if (!plan.allowed || _state.value.busy || deployments.state.value.busy) return
        _state.update { it.copy(pending = null, applying = true) }
        viewModelScope.launch {
            val config = config() ?: return@launch
            if (config.host != snapshotHost) {
                _state.update { it.copy(applying = false) }
                refresh()
                return@launch
            }
            val result = repository.apply(config, plan.change, plan.warnings.toSet<ChangeWarning>())
            if (result is ChangeResult.NeedsReconfirm) {
                _state.update { it.copy(applying = false, pending = result.plan) }
            } else {
                _state.update { it.copy(applying = false, lastResult = result, loading = true) }
            }
            load(config)
        }
    }

    /** لا يعتمد التنفيذ على لقطة قديمة؛ المحرك يعيد التحقق ثم يقرأ نتيجة الأمر مستقلاً. */
    fun managePackage(
        name: String,
        action: PackageAction,
        confirmedAssessment: RouterFeatureDependencies.ChangeAssessment
    ) {
        if (_state.value.busy || deployments.state.value.busy) return
        _state.update { it.copy(applying = true, packageNotice = null, lastResult = null) }
        viewModelScope.launch {
            val config = config() ?: return@launch
            if (config.host != snapshotHost) {
                _state.update { it.copy(applying = false, packageNotice = "تغيّر الراوتر المحدد؛ حدّث البيانات وراجع التأكيد قبل المحاولة.") }
                refresh()
                return@launch
            }
            when (val result = repository.managePackage(config, name, action, confirmedAssessment)) {
                is PackageActionResult.Scheduled -> {
                    val item = result.packages.firstOrNull { it.name.equals(name, ignoreCase = true) }
                    val detail = item?.scheduled?.let { " · $it" } ?: ""
                    _state.update {
                        it.copy(applying = false, packageNotice = "أكد الراوتر جدولة ${action.routerCommand} للحزمة $name$detail", loading = true)
                    }
                    load(config)
                }
                is PackageActionResult.Rejected -> {
                    _state.update { it.copy(applying = false, packageNotice = "رفض RouterOS الأمر: ${result.message}", loading = true) }
                    load(config)
                }
                is PackageActionResult.NotApplied -> {
                    _state.update { it.copy(applying = false, packageNotice = "لم يؤكد RouterOS تطبيق الإجراء على $name. لم تُسجّل العملية كنجاح.", loading = true) }
                    load(config)
                }
                is PackageActionResult.Unknown -> {
                    _state.update {
                        it.copy(
                            applying = false,
                            packageNotice = "أُرسل الأمر إلى الراوتر، لكن تعذرت قراءة النتيجة. الحالة غير مؤكدة؛ لا تكرر الأمر قبل تحديث الحالة والتحقق منها.",
                            loading = true
                        )
                    }
                    load(config)
                }
                is PackageActionResult.Failed -> {
                    _state.update {
                        it.copy(applying = false, packageNotice = "لم يُرسل الأمر أو لم يجتز الفحص المسبق: ${result.error.message}")
                    }
                }
            }
        }
    }

    fun checkUpdates() {
        if (_state.value.busy) return
        _state.update { it.copy(checkingUpdates = true) }
        viewModelScope.launch {
            val config = config() ?: return@launch
            when (val r = repository.checkUpdates(config)) {
                is AppResult.Success -> {
                    _state.update { s ->
                        s.copy(
                            update = r.data, checkingUpdates = false, errorResId = null,
                            findings = s.inventory?.let { Advisor.analyze(it, r.data) } ?: s.findings,
                            // فحص التحديثات يحدّث قائمة الحزم على الراوتر
                            loading = true
                        )
                    }
                    load(config)
                }
                is AppResult.Error -> _state.update { it.copy(checkingUpdates = false, errorResId = ErrorTranslator.resIdOf(r.error)) }
                is AppResult.Loading -> _state.update { it.copy(checkingUpdates = false) }
            }
        }
    }

    private suspend fun config(): RouterConfig? {
        val cfg = try {
            getRouterConfig().first().takeIf { it.host.isNotBlank() }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (cfg == null) _state.update {
            it.copy(loading = false, applying = false, checkingUpdates = false, errorResId = R.string.dashboard_router_not_configured)
        }
        return cfg
    }
}
