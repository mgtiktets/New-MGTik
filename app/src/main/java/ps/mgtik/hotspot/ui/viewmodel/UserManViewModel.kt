package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UmStatus
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.model.RouterStatus
import ps.mgtik.hotspot.domain.model.UserManConfig
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.repository.ISettingsRepository
import ps.mgtik.hotspot.domain.usecase.UserManConfigValidator
import ps.mgtik.hotspot.domain.usecase.UserManField
import ps.mgtik.hotspot.domain.usecase.UserManFieldError
import ps.mgtik.hotspot.ui.util.RouterErrorTexts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class UserManUiState(
    /** الإعداد المحلي المحفوظ (الشاشة تبدأ مسودتها منه). */
    val saved: UserManConfig = UserManConfig(),
    val configLoaded: Boolean = false,
    val isSaving: Boolean = false,
    val isChecking: Boolean = false,
    /** نسخ احتياطي/تحسين/فحص أو تنظيف بقايا: عملية صيانة جارية. */
    val isMaintaining: Boolean = false,
    val status: UmStatus? = null,
    val statusCheckedAtMillis: Long = 0L,
    /** فشل آخر فحص حالة (نص مترجم)؛ يُصفَّر عند نجاح فحص لاحق. */
    @StringRes val statusErrorRes: Int? = null,
    val fieldErrors: Map<UserManField, UserManFieldError> = emptyMap(),
    /** null = لم يُفحص بعد. */
    val orphans: List<String>? = null,
    val lastCleanedCount: Int? = null,
    val lastBackupName: String? = null,
    /** true = آخر تحسين نُفّذ، false = غير مدعوم في هذا الجيل، null = لم يُجرَّ. */
    val lastOptimizeSupported: Boolean? = null,
    @StringRes val successMessageResId: Int? = null,
    @StringRes val errorMessageResId: Int? = null,
    /** سبب رفض الراوتر الفعلي (حتى 160 حرفاً) يُعرض بجانب [errorMessageResId] عند ERR_ROUTER_REJECTED؛ null غير ذلك. */
    val errorDetail: String? = null,
    /** null = لم تُفحص القراءات بعد. */
    val readChecks: List<ps.mgtik.hotspot.data.userman.UmReadCheck>? = null,
    /** عدّادات قراءات الراوتر المشتركة منذ بدء التطبيق (نوع المورد ← أرقام)، تُؤخذ مع فحص القراءات. */
    val readStats: Map<String, ps.mgtik.hotspot.data.userman.ReadStats> = emptyMap(),
    val isCheckingReads: Boolean = false,
    /** آخر فحص قدرات استعلام (null = لم يُجرَ). نتيجته تفعّل ميزات الجلب المشروطة لهذا الراوتر فقط. */
    val probeReport: ps.mgtik.hotspot.data.userman.UmProbeReport? = null,
    val auditText: String? = null,
    /** تقرير تدقيق قدرات التسجيل (قراءة فقط)، منفصل عن تقرير مصادر المستخدم. */
    val loggingAuditText: String? = null,
    val isProbing: Boolean = false,
    @StringRes val probeErrorRes: Int? = null
) {
    val isBusy: Boolean get() = isSaving || isChecking || isMaintaining || isCheckingReads || isProbing
}

/**
 * UserManViewModel - شاشة بيانات مصادقة/ربط User Manager وبطاقة صيانته في الإعدادات.
 *
 * - الإعداد (الجيل/Customer لـ v6/بيانات RADIUS) يُحفظ محلياً ويُعتمد في [UserManSource] فوراً.
 * - كل عملية على الراوتر تمرّ بالمدير المركزي للاتصال (لا اتصال مستقل) فتُرفض فوراً إن كان الراوتر غير متاح.
 * - لا تثبيت حزم ولا تهيئة راوتر (Provisioning/NAS/RADIUS) من هذا الـ ViewModel: دوره حفظ بيانات الربط وفحص/صيانة قاعدة UM فقط.
 */
@HiltViewModel
class UserManViewModel @Inject constructor(
    private val userMan: UserManSource,
    private val settingsRepository: ISettingsRepository,
    private val routerState: IRouterStateManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(UserManUiState())
    val uiState: StateFlow<UserManUiState> = _uiState.asStateFlow()

    val routerStatus: StateFlow<RouterStatus> = routerState.status

    init {
        // إعداد User Manager محلي؛ لا نربطه بجلسة Firebase ولا نوقفه عند تسجيل الخروج.
        settingsRepository.getUserManConfig()
            .onEach { cfg ->
                userMan.applyConfig(cfg)
                _uiState.update { it.copy(saved = cfg, configLoaded = true, errorMessageResId = null) }
            }
            .catch {
                _uiState.update { it.copy(configLoaded = false, errorMessageResId = R.string.umc_local_config_unavailable) }
            }
            .launchIn(viewModelScope)
    }

    /** الراوتر المحفوظ؛ null = لم يُهيَّأ (تُعرض رسالة ولا يُجرى اتصال). */
    private fun routerConfigOrNull(): RouterConfig? =
        routerState.status.value.config.takeIf { it.host.isNotBlank() }

    // ───────────── الفحص ─────────────

    /** يقرأ حالة User Manager من الراوتر. [redetect] يعيد قراءة إصدار RouterOS ويعيد اختيار اللهجة. */
    fun refresh(redetect: Boolean = false) {
        if (_uiState.value.isBusy) return
        viewModelScope.launch { checkInternal(redetect) }
    }

    private suspend fun checkInternal(redetect: Boolean = false) {
        val router = routerConfigOrNull() ?: run {
            _uiState.update { it.copy(statusErrorRes = R.string.settings_router_not_configured) }
            return
        }
        _uiState.update { it.copy(isChecking = true, statusErrorRes = null) }
        try {
            val res = userMan.status(router, refreshVersion = redetect)
            _uiState.update {
                when (res) {
                    is AppResult.Success -> it.copy(status = res.data, statusCheckedAtMillis = System.currentTimeMillis(), statusErrorRes = null)
                    is AppResult.Error -> it.copy(statusErrorRes = RouterErrorTexts.umOperationRes(res.error.code, isRead = true))
                    is AppResult.Loading -> it
                }
            }
        } finally {
            _uiState.update { it.copy(isChecking = false) }
        }
    }

    /** فحص كل قراءة على حدة (باقات/حدود/مستخدمون/جلسات) لتحديد أيها فشل وسببه. */
    fun checkReads() {
        if (_uiState.value.isBusy) return
        viewModelScope.launch {
            val router = routerConfigOrNull() ?: run {
                _uiState.update { it.copy(statusErrorRes = R.string.settings_router_not_configured) }
                return@launch
            }
            _uiState.update { it.copy(isCheckingReads = true) }
            try {
                val checks = userMan.readChecks(router)
                _uiState.update { it.copy(readChecks = checks, readStats = userMan.reads.stats()) }
            } finally {
                _uiState.update { it.copy(isCheckingReads = false) }
            }
        }
    }

    /**
     * فحص قدرات استعلام User Manager على مستخدم واحد (قراءة فقط): تطابق عدّادات الصف مع مجموع الجلسات، وصحة التصفية الزمنية على الراوتر.
     * الحكم يُحفظ لهذا الراوتر؛ غير قاطع/فاشل = تبقى القراءة الكاملة المرشَّحة بالمستخدم كما كانت.
     */
    /** تدقيق مصادر بيانات المستخدم (قراءة فقط): يملأ [UserManUiState.auditText] بتقرير للنسخ. */
    fun runSchemaAudit(username: String) {
        val name = username.trim()
        if (name.isEmpty() || _uiState.value.isBusy) return
        viewModelScope.launch {
            val router = routerConfigOrNull() ?: return@launch
            _uiState.update { it.copy(isProbing = true, probeErrorRes = null, auditText = null) }
            try {
                when (val r = userMan.schemaAudit(router, name)) {
                    is AppResult.Success -> _uiState.update { it.copy(auditText = r.data) }
                    is AppResult.Error -> _uiState.update { it.copy(probeErrorRes = ps.mgtik.hotspot.ui.util.ErrorTranslator.resIdOf(r.error)) }
                    is AppResult.Loading -> Unit
                }
            } finally {
                _uiState.update { it.copy(isProbing = false) }
            }
        }
    }

    /** تدقيق قدرات التسجيل على الراوتر (قراءة فقط): يملأ [UserManUiState.loggingAuditText]؛ لا يحتاج اسم مستخدم. */
    fun runLoggingAudit() {
        if (_uiState.value.isBusy) return
        viewModelScope.launch {
            val router = routerConfigOrNull() ?: return@launch
            _uiState.update { it.copy(isProbing = true, probeErrorRes = null, loggingAuditText = null) }
            try {
                when (val r = userMan.loggingAudit(router)) {
                    is AppResult.Success -> _uiState.update { it.copy(loggingAuditText = r.data) }
                    is AppResult.Error -> _uiState.update { it.copy(probeErrorRes = ps.mgtik.hotspot.ui.util.ErrorTranslator.resIdOf(r.error)) }
                    is AppResult.Loading -> Unit
                }
            } finally {
                _uiState.update { it.copy(isProbing = false) }
            }
        }
    }

    fun probeCapabilities(username: String) {
        val name = username.trim()
        if (name.isEmpty() || _uiState.value.isBusy) return
        viewModelScope.launch {
            val router = routerConfigOrNull() ?: run {
                _uiState.update { it.copy(statusErrorRes = R.string.settings_router_not_configured) }
                return@launch
            }
            _uiState.update { it.copy(isProbing = true, probeErrorRes = null) }
            try {
                when (val r = userMan.probeCapabilities(router, name)) {
                    is AppResult.Success -> _uiState.update { it.copy(probeReport = r.data) }
                    is AppResult.Error -> _uiState.update { it.copy(probeErrorRes = ps.mgtik.hotspot.ui.util.ErrorTranslator.resIdOf(r.error)) }
                    is AppResult.Loading -> Unit
                }
            } finally {
                _uiState.update { it.copy(isProbing = false) }
            }
        }
    }

    // ───────────── الإعداد ─────────────

    fun clearFieldError(field: UserManField) { _uiState.update { it.copy(fieldErrors = it.fieldErrors - field) } }

    fun save(draft: UserManConfig) {
        if (_uiState.value.isBusy) return
        viewModelScope.launch { saveInternal(draft, requireSecret = false) }
    }

    private suspend fun saveInternal(draft: UserManConfig, requireSecret: Boolean): Boolean {
        val cfg = UserManConfigValidator.normalize(draft)
        val errors = UserManConfigValidator.validate(cfg, requireSecret)
        if (errors.isNotEmpty()) {
            _uiState.update { it.copy(fieldErrors = errors) }
            return false
        }
        _uiState.update { it.copy(isSaving = true, fieldErrors = emptyMap(), successMessageResId = null, errorMessageResId = null, errorDetail = null) }
        return try {
            val res = try {
                settingsRepository.updateUserManConfig(cfg)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Error(ApiError.mapThrowable(e))
            }
            when (res) {
                is AppResult.Success -> {
                    userMan.applyConfig(cfg)
                    _uiState.update { it.copy(saved = cfg, configLoaded = true, errorMessageResId = null, successMessageResId = R.string.um_saved) }
                    true
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(errorMessageResId = ps.mgtik.hotspot.ui.util.ErrorTranslator.resIdOf(res.error)) }
                    false
                }
                is AppResult.Loading -> false
            }
        } finally {
            _uiState.update { it.copy(isSaving = false) }
        }
    }

    // ───────────── الصيانة ─────────────

    /** نسخة احتياطية من قاعدة User Manager على الراوتر نفسه (ملف .umb في Files). */
    fun backup() = maintain { router ->
        val name = "mgtik-um-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        when (val res = userMan.backupDatabase(router, name)) {
            is AppResult.Success -> _uiState.update { it.copy(isMaintaining = false, lastBackupName = name, successMessageResId = R.string.um_backup_done) }
            is AppResult.Error -> fail(res.error)
            is AppResult.Loading -> _uiState.update { it.copy(isMaintaining = false) }
        }
    }

    fun optimize() = maintain { router ->
        when (val res = userMan.optimizeDatabase(router)) {
            is AppResult.Success -> _uiState.update {
                it.copy(isMaintaining = false, lastOptimizeSupported = res.data,
                    successMessageResId = if (res.data) R.string.um_optimize_done else R.string.um_optimize_unsupported)
            }
            is AppResult.Error -> fail(res.error)
            is AppResult.Loading -> _uiState.update { it.copy(isMaintaining = false) }
        }
    }

    fun scanOrphans() = maintain { router ->
        when (val res = userMan.findOrphanLimitations(router)) {
            is AppResult.Success -> _uiState.update { it.copy(isMaintaining = false, orphans = res.data, lastCleanedCount = null) }
            is AppResult.Error -> fail(res.error)
            is AppResult.Loading -> _uiState.update { it.copy(isMaintaining = false) }
        }
    }

    /** يحذف البقايا التي عُرضت للمستخدم فقط (القائمة المفحوصة)، لا ما قد يظهر بعدها. */
    fun cleanOrphans() {
        val names = _uiState.value.orphans.orEmpty()
        if (names.isEmpty()) return
        maintain { router ->
            when (val res = userMan.removeOrphanLimitations(router, names)) {
                is AppResult.Success -> _uiState.update { it.copy(isMaintaining = false, orphans = emptyList(), lastCleanedCount = res.data, successMessageResId = R.string.um_orphans_cleaned) }
                is AppResult.Error -> fail(res.error)
                is AppResult.Loading -> _uiState.update { it.copy(isMaintaining = false) }
            }
        }
    }

    private fun maintain(block: suspend (RouterConfig) -> Unit) {
        if (_uiState.value.isBusy) return
        val router = routerConfigOrNull() ?: run {
            _uiState.update { it.copy(errorMessageResId = R.string.settings_router_not_configured) }
            return
        }
        _uiState.update { it.copy(isMaintaining = true, successMessageResId = null, errorMessageResId = null, errorDetail = null) }
        viewModelScope.launch {
            try {
                block(router)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(ApiError.mapThrowable(e))
            } finally {
                _uiState.update { it.copy(isMaintaining = false) }
            }
        }
    }

    /** فشل عملية كتابة/صيانة على UM: نص عام للرمز + سبب الراوتر الفعلي عند الرفض (مثل Consumer غير موجود أو عنصر مرتبط/مستخدم). */
    private fun fail(error: ApiError) {
        _uiState.update {
            it.copy(
                isMaintaining = false,
                errorMessageResId = RouterErrorTexts.umOperationRes(error.code, isRead = false),
                errorDetail = RouterErrorTexts.rejectionDetail(error)
            )
        }
    }

    fun clearMessages() { _uiState.update { it.copy(successMessageResId = null, errorMessageResId = null, errorDetail = null) } }
}
