package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.hotspot.HotspotAllowedAppsRouter
import ps.mgtik.hotspot.data.hotspot.HotspotPolicyProfile
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApp
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApps
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedAppsPlan
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import javax.inject.Inject

data class HotspotAllowedAppsState(
    val profiles: List<HotspotPolicyProfile> = emptyList(),
    val selectedProfile: String? = null,
    val apps: List<HotspotAllowedApp> = HotspotAllowedApps.presets,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val preview: HotspotAllowedAppsPlan? = null,
    val previewApps: List<HotspotAllowedApp>? = null,
    val activeOnRouter: Boolean = false,
    val rollbackAvailable: Boolean = false,
    val error: String? = null,
    val message: String? = null
)

private data class AppliedPolicyRecord(
    val sourceList: String,
    val originalAddressList: String
)

@HiltViewModel
class HotspotAllowedAppsViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val getRouterConfig: GetRouterConfigUseCase,
    private val router: HotspotAllowedAppsRouter,
    private val auditRepository: IAuditRepository
) : ViewModel() {
    // السياسة التشغيلية تُنسخ احتياطياً؛ لقطة التراجع مرتبطة بهذا الراوتر والجهاز ولا تُنقل.
    private val prefs = context.getSharedPreferences("hotspot_allowed_apps_profiles", Context.MODE_PRIVATE)
    private val runtimePrefs = context.getSharedPreferences("hotspot_allowed_apps_runtime", Context.MODE_PRIVATE)
    private val lock = Mutex()
    @Volatile private var volatileRollback: Pair<String, AppliedPolicyRecord>? = null
    private val _state = MutableStateFlow(HotspotAllowedAppsState())
    val state = _state.asStateFlow()

    init { refresh() }

    private suspend fun audit(action: String, detail: String, severity: LogSeverity = LogSeverity.INFO) {
        withContext(NonCancellable) {
            try { auditRepository.logAction(action, detail, severity) } catch (_: Exception) { /* audit is best-effort */ }
        }
    }

    private suspend fun config(): RouterConfig? =
        try { getRouterConfig().first().takeIf { it.host.isNotBlank() } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }

    fun refresh() {
        if (_state.value.loading || _state.value.busy) return
        _state.update { it.copy(loading = true, error = null, message = null, preview = null, previewApps = null) }
        viewModelScope.launch {
            lock.withLock {
                val cfg = config()
                if (cfg == null) {
                    _state.update { it.copy(loading = false, error = "إعداد اتصال الراوتر غير متاح.") }
                    return@withLock
                }
                when (val result = router.profiles(cfg)) {
                    is AppResult.Success -> {
                        val profiles = result.data.sortedBy { it.name.lowercase() }
                        val selected = _state.value.selectedProfile?.takeIf { name -> profiles.any { it.name == name } }
                            ?: profiles.firstOrNull()?.name
                        _state.update { it.copy(profiles = profiles, selectedProfile = selected, loading = false) }
                        if (selected != null) loadProfilePolicy(selected)
                    }
                    is AppResult.Error -> _state.update { it.copy(loading = false, error = result.error.message) }
                    is AppResult.Loading -> _state.update { it.copy(loading = false) }
                }
            }
        }.also { job ->
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    _state.update { it.copy(loading = false, busy = false, error = "تم إلغاء العملية؛ تحقّق من حالة الراوتر قبل إعادة المحاولة.") }
                }
            }
        }
    }

    fun selectProfile(name: String) {
        if (_state.value.busy || _state.value.selectedProfile == name) return
        _state.update { it.copy(selectedProfile = name, preview = null, previewApps = null, error = null, message = null) }
        loadProfilePolicy(name)
    }

    private fun loadProfilePolicy(name: String) {
        val key = prefKey(name)
        val saved = prefs.getString(key, null)
        val parsed = saved?.let(::decodeApps)
        val apps = if (parsed == null) HotspotAllowedApps.presets else {
            val overrides = parsed.associateBy { it.id }
            HotspotAllowedApps.presets.map { overrides[it.id] ?: it } +
                parsed.filter { item -> HotspotAllowedApps.presets.none { it.id == item.id } }
        }
        val profile = _state.value.profiles.firstOrNull { it.name == name }
        val record = readApplied(name)
        val expectedSource = HotspotAllowedApps.sourceList(name)
        val active = profile?.addressList == expectedSource
        _state.update {
            it.copy(
                apps = apps,
                preview = null,
                previewApps = null,
                activeOnRouter = active,
                rollbackAvailable = record != null && record.sourceList == expectedSource,
                error = null,
                message = null
            )
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        if (_state.value.activeOnRouter) {
            _state.update { it.copy(error = "تراجع عن السياسة الحالية أولاً، ثم عدّل التطبيقات وأعد المعاينة.") }
            return
        }
        updateApps { apps -> apps.map { if (it.id == id) it.copy(enabled = enabled) else it } }
    }

    fun saveApp(app: HotspotAllowedApp) {
        if (_state.value.activeOnRouter) {
            _state.update { it.copy(error = "تراجع عن السياسة الحالية أولاً قبل تعديل الدومينات.") }
            return
        }
        val normalized = app.copy(
            id = app.id.trim().lowercase(),
            name = app.name.trim().replace("|", " ").replace("\n", " "),
            domains = app.domains.mapNotNull(HotspotAllowedApps::domain).distinct()
        )
        if (!HotspotAllowedApps.isValid(normalized)) {
            _state.update { it.copy(error = "اسم التطبيق أو أحد الدومينات غير صالح.") }
            return
        }
        updateApps { apps ->
            if (apps.any { it.id == normalized.id }) apps.map { if (it.id == normalized.id) normalized else it }
            else apps + normalized
        }
    }

    fun deleteCustomApp(id: String) {
        if (_state.value.activeOnRouter || HotspotAllowedApps.presets.any { it.id == id }) return
        updateApps { apps -> apps.filterNot { it.id == id } }
    }

    private fun updateApps(transform: (List<HotspotAllowedApp>) -> List<HotspotAllowedApp>) {
        if (_state.value.activeOnRouter) return
        val name = _state.value.selectedProfile ?: return
        val apps = transform(_state.value.apps)
        _state.update { it.copy(apps = apps, preview = null, previewApps = null, error = null, message = "حُفظت الإعدادات محلياً فقط؛ لم يُرسل أي أمر للراوتر.") }
        prefs.edit().putString(prefKey(name), encodeApps(apps)).apply()
    }

    fun preview() {
        val profile = _state.value.selectedProfile ?: return
        if (_state.value.busy) return
        val apps = _state.value.apps
        _state.update { it.copy(busy = true, error = null, message = null, preview = null, previewApps = null) }
        viewModelScope.launch {
            lock.withLock {
                val cfg = config()
                if (cfg == null) {
                    _state.update { it.copy(busy = false, error = "إعداد اتصال الراوتر غير متاح.") }
                    return@withLock
                }
                when (val result = router.preview(cfg, profile, apps)) {
                    is AppResult.Success -> _state.update {
                        it.copy(busy = false, preview = result.data, previewApps = apps)
                    }
                    is AppResult.Error -> _state.update { it.copy(busy = false, error = result.error.message) }
                    is AppResult.Loading -> _state.update { it.copy(busy = false) }
                }
            }
        }.also { job ->
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    _state.update { it.copy(loading = false, busy = false, error = "تم إلغاء العملية؛ تحقّق من حالة الراوتر قبل إعادة المحاولة.") }
                }
            }
        }
    }

    fun applyPreview() {
        val plan = _state.value.preview ?: return
        val apps = _state.value.previewApps ?: return
        if (!plan.isValid || !plan.hasChanges || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null, message = null) }
        viewModelScope.launch {
            lock.withLock {
                val cfg = config()
                if (cfg == null) {
                    _state.update { it.copy(busy = false, error = "إعداد اتصال الراوتر غير متاح.") }
                    return@withLock
                }
                when (val result = router.apply(cfg, plan, apps)) {
                    is AppResult.Success -> {
                        val old = readApplied(plan.profileName)
                        val record = AppliedPolicyRecord(
                            result.data.sourceList,
                            old?.originalAddressList ?: plan.originalAddressList
                        )
                        val rollbackSaved = writeApplied(plan.profileName, record)
                        if (rollbackSaved) {
                            audit("hotspot.allowed_apps.apply", "Applied policy for profile; source list: ${result.data.sourceList}")
                            _state.update {
                                it.copy(
                                    busy = false, activeOnRouter = true, rollbackAvailable = true,
                                    preview = null, previewApps = null,
                                    profiles = it.profiles.map { p -> if (p.name == plan.profileName) p.copy(addressList = record.sourceList) else p },
                                    message = "تم تطبيق السياسة والتحقق منها، وحُفظت لقطة التراجع محلياً."
                                )
                            }
                        } else {
                            volatileRollback = plan.profileName to record
                            when (val undo = router.rollback(
                                cfg, plan.profileName, record.sourceList, record.originalAddressList
                            )) {
                                is AppResult.Success -> {
                                    audit("hotspot.allowed_apps.apply", "Policy application was automatically reverted because its recovery record could not be saved", LogSeverity.WARNING)
                                    volatileRollback = null
                                    _state.update {
                                        it.copy(
                                            busy = false, activeOnRouter = false, rollbackAvailable = false,
                                            preview = null, previewApps = null,
                                            profiles = it.profiles.map { p -> if (p.name == plan.profileName) p.copy(addressList = record.originalAddressList) else p },
                                            error = "تعذر حفظ لقطة التراجع محلياً؛ لذلك ألغيت التطبيق تلقائياً وأعدت إعداد البروفايل الأصلي."
                                        )
                                    }
                                }
                                is AppResult.Error -> {
                                    audit("hotspot.allowed_apps.apply", "Policy applied but automatic rollback failed: ${undo.error.message}", LogSeverity.CRITICAL)
                                    _state.update {
                                        it.copy(
                                            busy = false, activeOnRouter = true, rollbackAvailable = true,
                                            error = "طُبقت السياسة لكن تعذر حفظ لقطة التراجع، كما فشل التراجع التلقائي: ${undo.error.message}. لا تعدّل البروفايل يدوياً قبل مراجعة قواعد MGTIK."
                                        )
                                    }
                                }
                                is AppResult.Loading -> _state.update {
                                    it.copy(busy = false, activeOnRouter = true, rollbackAvailable = false,
                                        error = "تعذر حفظ لقطة التراجع؛ نتيجة التراجع التلقائي غير مؤكدة.")
                                }
                            }
                        }
                    }
                    is AppResult.Error -> {
                        audit("hotspot.allowed_apps.apply", "Policy application failed", LogSeverity.WARNING)
                        _state.update { it.copy(busy = false, error = result.error.message) }
                    }
                    is AppResult.Loading -> _state.update { it.copy(busy = false) }
                }
            }
        }.also { job ->
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    _state.update { it.copy(loading = false, busy = false, error = "تم إلغاء العملية؛ تحقّق من حالة الراوتر قبل إعادة المحاولة.") }
                }
            }
        }
    }

    fun rollback() {
        val name = _state.value.selectedProfile ?: return
        val record = readApplied(name) ?: run {
            _state.update { it.copy(error = "لا توجد لقطة استعادة محلية موثوقة لهذا البروفايل؛ لن أنفذ تراجعاً تخمينياً.") }
            return
        }
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null, message = null) }
        viewModelScope.launch {
            lock.withLock {
                val cfg = config()
                if (cfg == null) {
                    _state.update { it.copy(busy = false, error = "إعداد اتصال الراوتر غير متاح.") }
                    return@withLock
                }
                when (val result = router.rollback(cfg, name, record.sourceList, record.originalAddressList)) {
                    is AppResult.Success -> {
                        audit("hotspot.allowed_apps.rollback", "Rolled back policy for profile")
                        withContext(Dispatchers.IO) { runtimePrefs.edit().remove(appliedKey(name)).commit() }
                        volatileRollback = null
                        _state.update {
                            it.copy(
                                busy = false, activeOnRouter = false, rollbackAvailable = false,
                                profiles = it.profiles.map { p -> if (p.name == name) p.copy(addressList = record.originalAddressList) else p },
                                message = "تم التراجع وإرجاع خاصية address-list الأصلية وإزالة العناصر التي تحمل تعليق الميزة فقط."
                            )
                        }
                    }
                    is AppResult.Error -> {
                        audit("hotspot.allowed_apps.rollback", "Policy rollback failed", LogSeverity.WARNING)
                        _state.update { it.copy(busy = false, error = result.error.message) }
                    }
                    is AppResult.Loading -> _state.update { it.copy(busy = false) }
                }
            }
        }.also { job ->
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    _state.update { it.copy(loading = false, busy = false, error = "تم إلغاء العملية؛ تحقّق من حالة الراوتر قبل إعادة المحاولة.") }
                }
            }
        }
    }

    private fun prefKey(profile: String): String =
        "policy:" + Base64.encodeToString(profile.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun appliedKey(profile: String) = "applied:" + prefKey(profile)

    private fun encodeApps(apps: List<HotspotAllowedApp>) = apps.joinToString("\n") { app ->
        listOf(app.id, app.name.replace("|", " ").replace("\n", " "), app.enabled.toString(), app.domains.joinToString(",")).joinToString("|")
    }

    private fun decodeApps(value: String): List<HotspotAllowedApp>? = value.lineSequence().mapNotNull { line ->
        val parts = line.split("|", limit = 4)
        if (parts.size != 4) null else HotspotAllowedApp(
            parts[0], parts[1], parts[2] == "true", parts[3].split(',').filter { it.isNotBlank() }
        ).takeIf(HotspotAllowedApps::isValid)
    }.toList().takeIf { it.isNotEmpty() }

    private fun readApplied(profile: String): AppliedPolicyRecord? = runCatching {
        val parts = runtimePrefs.getString(appliedKey(profile), null)?.split("|", limit = 3)
            ?: return volatileRollback?.takeIf { it.first == profile }?.second
        if (parts.size != 2) return null
        val original = when {
            parts[1] == "e:" -> ""
            parts[1].startsWith("v:") -> String(Base64.decode(parts[1].removePrefix("v:"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            else -> return null
        }
        AppliedPolicyRecord(parts[0], original)
    }.getOrNull()

    private suspend fun writeApplied(profile: String, record: AppliedPolicyRecord): Boolean = withContext(Dispatchers.IO) {
        val original = if (record.originalAddressList.isEmpty()) "e:" else
            "v:" + Base64.encodeToString(record.originalAddressList.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        runtimePrefs.edit()
            .putString(appliedKey(profile), listOf(record.sourceList, original).joinToString("|"))
            .commit()
    }
}
