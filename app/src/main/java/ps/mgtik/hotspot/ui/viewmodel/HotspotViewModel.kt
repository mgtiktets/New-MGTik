package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.hotspot.ArchiveFailedException
import ps.mgtik.hotspot.data.hotspot.BatchLogRecorder
import ps.mgtik.hotspot.data.hotspot.archiveKey
import ps.mgtik.hotspot.domain.generation.RunStatus
import ps.mgtik.hotspot.data.hotspot.HotspotAddFailure
import ps.mgtik.hotspot.data.hotspot.HotspotAddOutcome
import ps.mgtik.hotspot.data.hotspot.HotspotBulkOpResult
import ps.mgtik.hotspot.data.hotspot.HotspotBulkTarget
import ps.mgtik.hotspot.data.hotspot.HotspotGenAttrs
import ps.mgtik.hotspot.data.hotspot.HotspotServer
import ps.mgtik.hotspot.data.hotspot.HotspotSession
import ps.mgtik.hotspot.data.hotspot.HotspotSource
import ps.mgtik.hotspot.data.hotspot.HotspotUser
import ps.mgtik.hotspot.data.hotspot.HotspotUserProfile
import ps.mgtik.hotspot.data.hotspot.GenerationFavoritesStore
import ps.mgtik.hotspot.data.hotspot.GenerationRecentsStore
import ps.mgtik.hotspot.domain.generation.GenerationTemplate
import ps.mgtik.hotspot.domain.generation.GeneratedCredential
import ps.mgtik.hotspot.domain.generation.GenerationFavorite
import ps.mgtik.hotspot.domain.generation.GenerationResults
import ps.mgtik.hotspot.domain.generation.GenerationRules
import ps.mgtik.hotspot.domain.generation.MergedOutcome
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner
import ps.mgtik.hotspot.domain.generation.PasswordType
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.usecase.FieldSpec
import ps.mgtik.hotspot.domain.usecase.FormEditEngine
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import ps.mgtik.hotspot.domain.usecase.HotspotEditSpecs
import ps.mgtik.hotspot.domain.usecase.RouterRejectionParser
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

/** حالة قائمة واحدة: لا أرقام ثابتة؛ الفشل يبقي آخر نتيجة ناجحة ظاهرة مع رسالة الخطأ. */
data class HotspotSection<T>(
    val items: List<T> = emptyList(),
    val loaded: Boolean = false,
    val loading: Boolean = false,
    @StringRes val errorResId: Int? = null
)

data class HotspotUiState(
    val users: HotspotSection<HotspotUser> = HotspotSection(),
    val profiles: HotspotSection<HotspotUserProfile> = HotspotSection(),
    val sessions: HotspotSection<HotspotSession> = HotspotSection(),
    /** معرّف العنصر الذي يُنفَّذ عليه إجراء الآن (يمنع الضغط المتكرر). */
    val busyId: String? = null,
    @StringRes val messageResId: Int? = null,
    val messageArgs: List<String> = emptyList(),
    /** نص رفض الراوتر كما وصل (مثل «already have such user»)؛ يُعرض بدل رسالة عامة. */
    val messageText: String? = null,
    val messageIsError: Boolean = false,
    /** خيارات تبويب Generation (تبقى عند التنقل بين التبويبات) والخطة المعاينة المبنية منها. */
    val genOptions: HotspotGenerationPlanner.Options = HotspotGenerationPlanner.Options(),
    val genPlan: HotspotGenerationPlanner.Plan? = null,
    val servers: HotspotSection<HotspotServer> = HotspotSection(),
    val genRun: GenerationRun? = null,
    /** عملية جماعية جارية على المستخدمين/الجلسات (تقدّم فعلي)؛ null = لا شيء جارٍ. */
    val bulk: HotspotBulkProgress? = null,
    /** الخيارات التي بُنيت عليها الخطة الحالية (لمقارنة الشكل عند التعديل). */
    val genShape: HotspotGenerationPlanner.Options? = null,
    /** إعدادات التوليد المحفوظة (تخزين محلي دائم). */
    val genFavorites: List<GenerationFavorite> = emptyList(),
    val genRecents: List<GenerationFavorite> = emptyList(),
    /** حالة حفظ نموذج الإنشاء/التعديل المفتوح: تبقى هنا (لا في رسالة عابرة) كي يعرضها النموذج نفسه بجانب الحقول. */
    val formSave: FormSaveState = FormSaveState.Idle,
    /** تقرير آخر عملية جماعية: نجاح/فشل كل مستخدم مع إمكانية إعادة محاولة الفاشل فقط؛ null = لا تقرير معروض. */
    val bulkReport: HotspotBulkReport? = null
)

/** نوع العملية الجماعية بمعاملاتها، لتُعاد على الفاشل فقط بالمعاملات نفسها. */
sealed interface BulkOpSpec {
    data class Disable(val disabled: Boolean) : BulkOpSpec
    data class Profile(val profile: String) : BulkOpSpec
    object Remove : BulkOpSpec
    /** أهدافها معرّفات جلسات نشطة لا مستخدمين. */
    object Disconnect : BulkOpSpec
    /** خصائص خاصة بكل هدف (معرّف المستخدم → الخصائص). */
    data class PerUser(val attrsById: Map<String, Map<String, String>>) : BulkOpSpec
}

data class HotspotBulkReport(
    @StringRes val titleRes: Int,
    val targets: List<HotspotBulkTarget>,
    val done: Int,
    val failures: List<HotspotAddFailure>,
    val notAttempted: Int,
    val abortReason: String?,
    val spec: BulkOpSpec
) {
    /** أهداف تستحق إعادة المحاولة: المرفوضة بالاسم + ما لم يُجرَّب (آخر الأهداف لأن التنفيذ متتابع). */
    val retryTargets: List<HotspotBulkTarget>
        get() {
            val failedNames = failures.map { it.username }.toSet()
            val tail = if (notAttempted > 0) targets.takeLast(notAttempted) else emptyList()
            return (targets.filter { it.name in failedNames } + tail).distinctBy { it.id }
        }
}

/** مراحل حفظ نموذج: انتظار، قيد التنفيذ، نجاح (يُغلق النموذج)، أو فشل بسببه وبالحقل المعني إن عُرف. */
sealed interface FormSaveState {
    object Idle : FormSaveState
    object Saving : FormSaveState
    object Succeeded : FormSaveState
    data class Failed(
        @StringRes val messageRes: Int,
        /** نص الراوتر كما وصل (مثل «invalid value for argument address»). */
        val routerDetail: String? = null,
        /** معرّف الحقل الذي رفضه الراوتر إن استُنتج من النص. */
        val fieldId: String? = null
    ) : FormSaveState
}

/** تقدّم عملية جماعية: [done] من [total]. */
data class HotspotBulkProgress(val done: Int, val total: Int)

/**
 * تنفيذ توليد على الراوتر: [done]/[total] التقدم، [outcome] النتيجة الفعلية بعد الانتهاء (null أثناء التنفيذ أو عند خطأ كلي [errorText]).
 * [credentials] هي الدفعة المرسلة نفسها (بكلمات مرورها) كي تبقى قابلة للنسخ والمشاركة بعد التنفيذ.
 */
data class GenerationRun(
    val running: Boolean,
    val done: Int,
    val total: Int,
    val credentials: List<GeneratedCredential>,
    val profile: String,
    val comment: String,
    val outcome: HotspotAddOutcome? = null,
    @StringRes val errorResId: Int? = null,
    val errorText: String? = null,
    /** إعدادات التشغيل وسجل الدفعة: تلزم لإعادة محاولة الفاشل فقط على الدفعة نفسها. */
    val attrs: HotspotGenAttrs? = null,
    val batchId: String? = null,
    /** عدّادات حيّة أثناء التنفيذ (ناجح/فاشل لهذه الجولة) وطلب إيقاف قيد الانتظار. */
    val okCount: Int = 0,
    val failCount: Int = 0,
    val cancelling: Boolean = false,
    /** مدة آخر جولة (التنفيذ الأول أو آخر إعادة محاولة) بالمللي ثانية؛ null أثناء التنفيذ. */
    val durationMs: Long? = null
)

/** حقول نموذج المستخدم (إضافة/تعديل). النصوص الفارغة تُرسل كما هي عند التعديل فتمسح الحقل (عدا السيرفر: لا يُمسح أبداً). */
data class HotspotUserForm(
    val name: String = "", val password: String = "", val profile: String = "", val comment: String = "",
    val limitUptime: String = "", val limitBytesTotal: String = "", val email: String = "", val macAddress: String = "",
    val limitBytesIn: String = "", val limitBytesOut: String = "", val server: String = "", val address: String = ""
) {
    fun toAttrs(includeName: Boolean): Map<String, String> = buildMap {
        if (includeName) put("name", name.trim())
        put("password", password); put("profile", profile.trim()); put("comment", comment.trim())
        put("limit-uptime", limitUptime.trim()); put("limit-bytes-total", limitBytesTotal.trim())
        put("limit-bytes-in", limitBytesIn.trim()); put("limit-bytes-out", limitBytesOut.trim())
        put("email", email.trim()); put("mac-address", macAddress.trim()); put("address", address.trim())
        // السيرفر لا قيمة «فارغة» له على الراوتر (الافتراضي all): لا يُرسل إلا إن كُتب صراحةً
        if (server.isNotBlank()) put("server", server.trim())
    }

    /** القيم مفتاحها [HotspotEditSpecs.U]: أساس المقارنة والتحقق في [FormEditEngine]. */
    fun values(): Map<String, String> = mapOf(
        HotspotEditSpecs.U.NAME to name, HotspotEditSpecs.U.PASSWORD to password, HotspotEditSpecs.U.PROFILE to profile,
        HotspotEditSpecs.U.COMMENT to comment, HotspotEditSpecs.U.LIMIT_UPTIME to limitUptime, HotspotEditSpecs.U.LIMIT_TOTAL to limitBytesTotal,
        HotspotEditSpecs.U.LIMIT_IN to limitBytesIn, HotspotEditSpecs.U.LIMIT_OUT to limitBytesOut, HotspotEditSpecs.U.EMAIL to email,
        HotspotEditSpecs.U.MAC to macAddress, HotspotEditSpecs.U.ADDRESS to address, HotspotEditSpecs.U.SERVER to server
    )

    fun with(id: String, v: String): HotspotUserForm = when (id) {
        HotspotEditSpecs.U.NAME -> copy(name = v); HotspotEditSpecs.U.PASSWORD -> copy(password = v)
        HotspotEditSpecs.U.PROFILE -> copy(profile = v); HotspotEditSpecs.U.COMMENT -> copy(comment = v)
        HotspotEditSpecs.U.LIMIT_UPTIME -> copy(limitUptime = v); HotspotEditSpecs.U.LIMIT_TOTAL -> copy(limitBytesTotal = v)
        HotspotEditSpecs.U.LIMIT_IN -> copy(limitBytesIn = v); HotspotEditSpecs.U.LIMIT_OUT -> copy(limitBytesOut = v)
        HotspotEditSpecs.U.EMAIL -> copy(email = v); HotspotEditSpecs.U.MAC -> copy(macAddress = v)
        HotspotEditSpecs.U.ADDRESS -> copy(address = v); HotspotEditSpecs.U.SERVER -> copy(server = v)
        else -> this
    }

    companion object {
        /** نموذج بقيم المستخدم المقروءة من الراوتر (الحدود الصفرية تظهر فارغة). */
        fun from(u: HotspotUser) = HotspotUserForm(
            name = u.name, password = u.password, profile = u.profile, comment = u.comment, limitUptime = u.limitUptime,
            limitBytesTotal = if (u.limitBytesTotal > 0) u.limitBytesTotal.toString() else "", email = u.email, macAddress = u.macAddress,
            limitBytesIn = if (u.limitBytesIn > 0) u.limitBytesIn.toString() else "",
            limitBytesOut = if (u.limitBytesOut > 0) u.limitBytesOut.toString() else "",
            server = u.server, address = u.address
        )
    }
}

/** حقول نموذج Profile (إضافة/تعديل). */
data class HotspotProfileForm(
    val name: String = "", val rateLimit: String = "", val sharedUsers: String = "", val sessionTimeout: String = "",
    val idleTimeout: String = "", val keepaliveTimeout: String = "", val addressPool: String = "",
    val statusAutorefresh: String = "", val macCookieTimeout: String = "", val addMacCookie: String = "",
    val transparentProxy: String = "", val onLogin: String = "", val onLogout: String = ""
) {
    fun toAttrs(includeName: Boolean): Map<String, String> = buildMap {
        if (includeName) put("name", name.trim())
        put("rate-limit", rateLimit.trim()); put("shared-users", sharedUsers.trim())
        put("session-timeout", sessionTimeout.trim()); put("idle-timeout", idleTimeout.trim())
        put("keepalive-timeout", keepaliveTimeout.trim()); put("address-pool", addressPool.trim())
        put("status-autorefresh", statusAutorefresh.trim()); put("mac-cookie-timeout", macCookieTimeout.trim())
        put("add-mac-cookie", addMacCookie.trim()); put("transparent-proxy", transparentProxy.trim())
        put("on-login", onLogin); put("on-logout", onLogout)
    }

    /** القيم مفتاحها [HotspotEditSpecs.P]؛ التعديل يرسل المتغيّر فقط عبر [FormEditEngine.payload]. */
    fun values(): Map<String, String> = mapOf(
        HotspotEditSpecs.P.NAME to name, HotspotEditSpecs.P.RATE to rateLimit, HotspotEditSpecs.P.SHARED to sharedUsers,
        HotspotEditSpecs.P.SESSION to sessionTimeout, HotspotEditSpecs.P.IDLE to idleTimeout, HotspotEditSpecs.P.KEEPALIVE to keepaliveTimeout,
        HotspotEditSpecs.P.POOL to addressPool, HotspotEditSpecs.P.AUTOREFRESH to statusAutorefresh,
        HotspotEditSpecs.P.MAC_COOKIE_TIMEOUT to macCookieTimeout, HotspotEditSpecs.P.ADD_MAC_COOKIE to addMacCookie,
        HotspotEditSpecs.P.PROXY to transparentProxy, HotspotEditSpecs.P.ON_LOGIN to onLogin, HotspotEditSpecs.P.ON_LOGOUT to onLogout
    )

    fun with(id: String, v: String): HotspotProfileForm = when (id) {
        HotspotEditSpecs.P.NAME -> copy(name = v); HotspotEditSpecs.P.RATE -> copy(rateLimit = v)
        HotspotEditSpecs.P.SHARED -> copy(sharedUsers = v); HotspotEditSpecs.P.SESSION -> copy(sessionTimeout = v)
        HotspotEditSpecs.P.IDLE -> copy(idleTimeout = v); HotspotEditSpecs.P.KEEPALIVE -> copy(keepaliveTimeout = v)
        HotspotEditSpecs.P.POOL -> copy(addressPool = v); HotspotEditSpecs.P.AUTOREFRESH -> copy(statusAutorefresh = v)
        HotspotEditSpecs.P.MAC_COOKIE_TIMEOUT -> copy(macCookieTimeout = v); HotspotEditSpecs.P.ADD_MAC_COOKIE -> copy(addMacCookie = v)
        HotspotEditSpecs.P.PROXY -> copy(transparentProxy = v); HotspotEditSpecs.P.ON_LOGIN -> copy(onLogin = v)
        HotspotEditSpecs.P.ON_LOGOUT -> copy(onLogout = v)
        else -> this
    }

    companion object {
        fun from(p: HotspotUserProfile) = HotspotProfileForm(
            name = p.name, rateLimit = p.rateLimit, sharedUsers = p.sharedUsers, sessionTimeout = p.sessionTimeout,
            idleTimeout = p.idleTimeout, keepaliveTimeout = p.keepaliveTimeout, addressPool = p.addressPool,
            statusAutorefresh = p.statusAutorefresh, macCookieTimeout = p.macCookieTimeout, addMacCookie = p.addMacCookie,
            transparentProxy = p.transparentProxy, onLogin = p.onLogin, onLogout = p.onLogout
        )
    }
}

/**
 * HotspotViewModel - شاشة Hotspot المستقلة (S42). يقرأ عبر [HotspotSource] (الاتصال المركزي الحالي)، ولا يلمس User Manager.
 * القوائم تُحمَّل عند أول فتح لكل تبويب وعند التحديث اليدوي فقط (لا استطلاع دوري ولا خدمة خلفية).
 * التوليد يُخطَّط ويُعاين في الذاكرة؛ والإضافة إلى الراوتر لا تتم إلا بطلب صريح ([runGeneration]).
 */
@HiltViewModel
class HotspotViewModel @Inject constructor(
    private val source: HotspotSource,
    private val getRouterConfig: GetRouterConfigUseCase,
    private val favorites: GenerationFavoritesStore,
    private val recents: GenerationRecentsStore,
    private val batchLog: BatchLogRecorder,
    private val auditRepository: IAuditRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(HotspotUiState(genFavorites = favorites.list(), genRecents = recents.list()))
    val uiState: StateFlow<HotspotUiState> = _uiState.asStateFlow()

    private suspend fun config(): RouterConfig? =
        try { getRouterConfig().first().takeIf { it.host.isNotBlank() } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    private fun <T> HotspotSection<T>.applying(r: AppResult<List<T>>): HotspotSection<T> = when (r) {
        is AppResult.Success -> HotspotSection(r.data, loaded = true)
        is AppResult.Error -> copy(loading = false, errorResId = ErrorTranslator.resIdOf(r.error))
        is AppResult.Loading -> copy(loading = false)
    }

    private suspend fun <T> read(call: suspend (RouterConfig) -> AppResult<List<T>>): AppResult<List<T>> {
        val cfg = config() ?: return AppResult.Error(ApiError.routerNotConfigured())
        return try { call(cfg) } catch (e: CancellationException) { throw e } catch (e: Exception) { AppResult.Error(ApiError.mapThrowable(e)) }
    }

    fun loadUsers(force: Boolean = false) {
        val s = _uiState.value.users
        if (s.loading || (s.loaded && !force)) return
        _uiState.value = _uiState.value.copy(users = s.copy(loading = true, errorResId = null))
        viewModelScope.launch {
            val r = try { read { source.listUsers(it) } } catch (e: CancellationException) {
                _uiState.update { it.copy(users = it.users.copy(loading = false)) }
                throw e
            }
            _uiState.update { it.copy(users = it.users.applying(r)) }
            // أسماء الراوتر تغيّرت ⇒ تُعاد الخطة كي تتخطى الموجود (لا تكرار)
            if (r is AppResult.Success && _uiState.value.genPlan != null) recomputePlan(reroll = true)
        }
    }

    fun loadProfiles(force: Boolean = false) {
        val s = _uiState.value.profiles
        if (s.loading || (s.loaded && !force)) return
        _uiState.value = _uiState.value.copy(profiles = s.copy(loading = true, errorResId = null))
        viewModelScope.launch {
            val r = try { read { source.listProfiles(it) } } catch (e: CancellationException) {
                _uiState.update { it.copy(profiles = it.profiles.copy(loading = false)) }
                throw e
            }
            _uiState.update { it.copy(profiles = it.profiles.applying(r)) }
        }
    }

    fun loadSessions(force: Boolean = false) {
        val s = _uiState.value.sessions
        if (s.loading || (s.loaded && !force)) return
        _uiState.value = _uiState.value.copy(sessions = s.copy(loading = true, errorResId = null))
        viewModelScope.launch {
            val r = try { read { source.listSessions(it) } } catch (e: CancellationException) {
                _uiState.update { it.copy(sessions = it.sessions.copy(loading = false)) }
                throw e
            }
            _uiState.update { it.copy(sessions = it.sessions.applying(r)) }
        }
    }

    /** تحديث مؤشرات مركز Hotspot من الراوتر؛ كل قسم يحتفظ بآخر قراءة ناجحة إذا فشل تحديثه. */
    fun refreshOverview() {
        loadUsers(force = true)
        loadProfiles(force = true)
        loadSessions(force = true)
    }

    /** تحميل ما يحتاجه تبويب التوليد: ملفات التعريف + أسماء المستخدمين الحالية (لتخطي المكرر). */
    fun loadForGeneration() {
        loadProfiles()
        loadUsers()
        loadServers()
        if (_uiState.value.genPlan == null) recomputePlan(reroll = true)
    }

    fun loadServers(force: Boolean = false) {
        val s = _uiState.value.servers
        if (s.loading || (s.loaded && !force)) return
        _uiState.update { it.copy(servers = s.copy(loading = true, errorResId = null)) }
        viewModelScope.launch {
            val r = try { read { source.listServers(it) } } catch (e: CancellationException) {
                _uiState.update { it.copy(servers = it.servers.copy(loading = false)) }
                throw e
            }
            _uiState.update { it.copy(servers = it.servers.applying(r)) }
        }
    }

    /**
     * يعيد بناء الخطة من الخيارات الحالية. كلمات المرور العشوائية لا تُعاد توليدها عند تعديل حقل لا يؤثر عليها
     * (الملف، السيرفر، التعليق، الحدود)، فتبقى المعاينة ثابتة ومطابقة لما سيُنشأ؛ [reroll] يفرض دفعة جديدة.
     */
    private fun recomputePlan(reroll: Boolean) {
        _uiState.update { st ->
            val taken = st.users.items.map { it.name }.toSet()
            val fresh = HotspotGenerationPlanner.plan(st.genOptions, taken)
            val old = st.genPlan
            val plan = if (!reroll && old != null && old.valid && fresh.valid && sameShape(st.genOptions, st.genShape)) {
                fresh.copy(credentials = old.credentials, firstUsername = old.firstUsername, lastUsername = old.lastUsername)
            } else fresh
            st.copy(genPlan = plan, genShape = st.genOptions)
        }
    }

    /** الخيارات المؤثرة في الأسماء/كلمات المرور وحدها (وجودها دليل على أن الدفعة السابقة ما زالت صالحة). */
    private fun sameShape(a: HotspotGenerationPlanner.Options, b: HotspotGenerationPlanner.Options?): Boolean = b != null &&
        a.count == b.count && a.userType == b.userType && a.prefix == b.prefix && a.startSerial == b.startSerial && a.digits == b.digits && a.randomNumbers == b.randomNumbers &&
        a.randomLength == b.randomLength && a.passwordMode == b.passwordMode && a.passwordType == b.passwordType &&
        a.passwordLength == b.passwordLength && a.fixedPassword == b.fixedPassword

    fun updateGenOptions(transform: (HotspotGenerationPlanner.Options) -> HotspotGenerationPlanner.Options) {
        _uiState.update { it.copy(genOptions = transform(it.genOptions)) }
        recomputePlan(reroll = false)
    }

    fun rerollGeneration() = recomputePlan(reroll = true)

    // ── مفضلات التوليد (محلية) ──
    fun saveGenerationFavorite(name: String, id: String? = null) {
        val list = favorites.upsert(name, _uiState.value.genOptions, System.currentTimeMillis(), id)
        _uiState.update { it.copy(genFavorites = list, messageResId = R.string.hgen_fav_saved, messageArgs = emptyList(), messageText = null, messageIsError = false) }
    }

    /** قالب جاهز: يدمج نمط الأسماء/كلمات المرور فوق الخيارات الحالية (العدد والباقة والخادم والتعليق والحدود تبقى). */
    fun applyGenerationTemplate(t: GenerationTemplate, nameForMessage: String) {
        _uiState.update {
            it.copy(genOptions = t.applyTo(it.genOptions), messageResId = R.string.hgen_fav_applied_fmt, messageArgs = listOf(nameForMessage),
                messageText = null, messageIsError = false)
        }
        recomputePlan(reroll = true)
    }

    /** إعادة استعمال إعداد عملية سابقة: نفس منطق استعادة المفضلة (استبدال كامل + تنبيه إن اختفت الباقة). */
    fun applyGenerationRecent(f: GenerationFavorite) = applyGenerationFavorite(f)

    fun deleteGenerationFavorite(id: String) {
        _uiState.update { it.copy(genFavorites = favorites.delete(id)) }
    }

    /** يستبدل خيارات النموذج كلها بالمحفوظة (لا دمج مع الحالية) ثم يعيد بناء المعاينة؛ ملف تعريف غير موجود الآن على الراوتر يُنبَّه إليه. */
    fun applyGenerationFavorite(f: GenerationFavorite) {
        val st = _uiState.value
        val missing = st.profiles.loaded && f.options.profile.isNotBlank() && st.profiles.items.none { it.name == f.options.profile }
        _uiState.update {
            it.copy(
                genOptions = f.options,
                messageResId = if (missing) R.string.hgen_fav_profile_missing_fmt else R.string.hgen_fav_applied_fmt,
                messageArgs = listOf(if (missing) f.options.profile else f.name), messageText = null, messageIsError = missing
            )
        }
        recomputePlan(reroll = true)
    }

    /** رسالة نتيجة: مورد نص + معاملاته. */
    private class Msg(@StringRes val res: Int, val args: List<String> = emptyList())

    /**
     * ينفّذ إجراءً على الراوتر. [asForm] = الإجراء حفظ نموذج مفتوح: تُحدَّث [HotspotUiState.formSave] (قيد التنفيذ/نجاح/فشل بسببه
     * وحقله المستنتج من [specs]) والنموذج نفسه يعرضها مع بقاء مدخلاته؛ ولا تُرسل رسالة عابرة للفشل تختفي خلف الورقة.
     */
    private fun <R> act(
        id: String, call: suspend (RouterConfig) -> AppResult<R>, onOk: (R) -> Msg, refresh: () -> Unit,
        asForm: Boolean = false, specs: List<FieldSpec> = emptyList(), auditAction: String = "hotspot.operation"
    ) {
        if (_uiState.value.busyId != null) return
        _uiState.update {
            it.copy(busyId = id, messageResId = null, messageText = null, formSave = if (asForm) FormSaveState.Saving else it.formSave)
        }
        viewModelScope.launch {
            val cfg = config()
            val r: AppResult<R> = if (cfg == null) AppResult.Error(ApiError.routerNotConfigured())
            else try { call(cfg) } catch (e: CancellationException) {
                _uiState.update { it.copy(busyId = null, formSave = if (asForm) FormSaveState.Idle else it.formSave) }
                refresh()
                throw e
            } catch (e: Exception) { AppResult.Error(ApiError.mapThrowable(e)) }
            if (r is AppResult.Success || r is AppResult.Error) {
                withContext(NonCancellable) {
                    try {
                        val severity = if (r is AppResult.Success) LogSeverity.INFO else LogSeverity.WARNING
                        auditRepository.logAction(auditAction, if (r is AppResult.Success) "Hotspot router operation completed" else "Hotspot router operation failed", severity)
                    } catch (_: Exception) { /* سجل التدقيق لا يغيّر نتيجة أمر الراوتر */ }
                }
            }
            _uiState.update { cur ->
                when (r) {
                    is AppResult.Success -> onOk(r.data).let {
                        cur.copy(
                            busyId = null, messageResId = it.res, messageArgs = it.args, messageText = null, messageIsError = false,
                            formSave = if (asForm) FormSaveState.Succeeded else cur.formSave
                        )
                    }
                    is AppResult.Error -> if (r.error.message == ArchiveFailedException.MESSAGE) cur.copy(
                        busyId = null, messageResId = R.string.harchive_failed, messageArgs = emptyList(), messageText = null, messageIsError = true,
                        formSave = if (asForm) FormSaveState.Failed(R.string.harchive_failed) else cur.formSave
                    ) else if (asForm) cur.copy(
                        busyId = null, messageResId = null, messageText = null, messageArgs = emptyList(), formSave = failedState(r.error, specs)
                    ) else cur.copy(
                        busyId = null, messageResId = ErrorTranslator.resIdOf(r.error), messageArgs = emptyList(),
                        // رفض الراوتر (اسم مكرر، profile مستعملة...) يُعرض بنصه الحقيقي
                        messageText = if (r.error.code == ApiError.CODE_ROUTER_REJECTED) r.error.message.takeIf { m -> m.isNotBlank() } else null,
                        messageIsError = true
                    )
                    is AppResult.Loading -> cur.copy(busyId = null, formSave = if (asForm) FormSaveState.Idle else cur.formSave)
                }
            }
            // الإضافة قد تنجح جزئياً ثم تنتهي مهلتها؛ نحدّث القوائم بعد أي نتيجة لا بعد النجاح فقط
            refresh()
        }
    }

    /** يحوّل خطأ حفظ إلى سبب مفهوم: رفض الراوتر يُحلَّل لاستنتاج الحقل، وغيره (انقطاع/مهلة/صلاحيات) بنصه المترجم. */
    private fun failedState(error: ApiError, specs: List<FieldSpec>): FormSaveState.Failed {
        if (error.code != ApiError.CODE_ROUTER_REJECTED) return FormSaveState.Failed(ErrorTranslator.resIdOf(error))
        val rej = RouterRejectionParser.parse(error.message, specs)
        return when {
            rej.itemMissing -> FormSaveState.Failed(R.string.hform_err_item_missing)
            else -> FormSaveState.Failed(ErrorTranslator.resIdOf(error), rej.detail.takeIf { it.isNotBlank() }, rej.fieldId)
        }
    }

    /** يُستدعى عند فتح نموذج جديد أو بعد إغلاقه كي لا يظهر فشل/نجاح عملية سابقة. */
    fun resetFormSave() { _uiState.update { if (it.formSave == FormSaveState.Idle) it else it.copy(formSave = FormSaveState.Idle) } }

    fun setUserDisabled(user: HotspotUser, disabled: Boolean) =
        act(user.id, { source.setUserDisabled(it, user.id, disabled) },
            { Msg(if (disabled) R.string.hotspot_msg_user_disabled else R.string.hotspot_msg_user_enabled) }, { loadUsers(force = true) }, auditAction = if (disabled) "hotspot.user.disable" else "hotspot.user.enable")

    /**
     * إجراء مباشر على مستخدم واحد: [disabled] (إن لم تكن null) يغيّر حالته أولاً، ثم تُنهى [sessions] (جلساته النشطة).
     * الحظر المؤقت = تعطيل + قطع، ويبقى حتى إعادة التفعيل يدوياً (لا مؤقّت تلقائي على الراوتر).
     * إعادة الاتصال = تفعيل المعطّل وقطع الجلسة القائمة ليعيد الجهاز تسجيل الدخول؛ الراوتر لا يملك أمر «اتصل الآن».
     */
    fun userSessionAction(user: HotspotUser, sessions: List<HotspotSession>, disabled: Boolean?, @StringRes done: Int) =
        act(user.id, { c ->
            val first: AppResult<Unit> = if (disabled != null) source.setUserDisabled(c, user.id, disabled) else AppResult.Success(Unit)
            when (first) {
                is AppResult.Success -> {
                    var failure: ApiError? = null
                    for (s in sessions) {
                        val r = source.disconnect(c, s.id)
                        if (r is AppResult.Error && failure == null) failure = r.error
                    }
                    if (failure != null) AppResult.Error(failure) else AppResult.Success(Unit)
                }
                is AppResult.Error -> AppResult.Error(first.error)
                is AppResult.Loading -> first
            }
        }, { Msg(done) }, { loadUsers(force = true); loadSessions(force = true) }, auditAction = "hotspot.session.action")

    fun resetUserCounters(user: HotspotUser) =
        act(user.id, { source.resetUserCounters(it, user.id) }, { Msg(R.string.hotspot_msg_counters_reset) }, { loadUsers(force = true) }, auditAction = "hotspot.user.reset_counters")

    /** تعطيل/تفعيل كل مستخدمي Profile (RouterOS لا يعطّل الـ Profile نفسه). بطلب صريح ومؤكَّد فقط. */
    fun setProfileUsersDisabled(profile: HotspotUserProfile, disabled: Boolean) =
        act(profile.id, { source.setProfileUsersDisabled(it, profile.name, disabled) },
            { r ->
                val key = if (disabled) R.string.hotspot_msg_profile_users_disabled_fmt else R.string.hotspot_msg_profile_users_enabled_fmt
                when {
                    r.failed > 0 -> Msg(R.string.hotspot_msg_profile_users_partial_fmt, listOf(r.changed.toString(), r.failed.toString(), r.firstError.orEmpty()))
                    r.changed == 0 && r.unchanged == 0 -> Msg(R.string.hotspot_msg_profile_no_users)
                    else -> Msg(key, listOf(r.changed.toString(), r.unchanged.toString()))
                }
            }, { loadUsers(force = true) }, auditAction = if (disabled) "hotspot.profile.users_disable" else "hotspot.profile.users_enable")

    fun removeUser(user: HotspotUser) =
        act(user.id, { source.removeUser(it, user.id, user.name) }, { Msg(R.string.hotspot_msg_user_removed) }, { loadUsers(force = true) }, auditAction = "hotspot.user.remove")

    /**
     * إنشاء مستخدم ([existing] = null) أو تعديل مستخدم موجود. التعديل يرسل الحقول المتغيّرة فقط (بقاعدة مسح صحيحة لكل نوع)؛
     * إرسال كل الحقول بما فيها الفارغة (address/mac-address/limit-bytes...) كان يُرفض من RouterOS بـ«invalid value».
     * بلا تغيير فعلي لا يُرسل أي طلب.
     */
    fun saveUser(existing: HotspotUser?, form: HotspotUserForm) {
        if (existing == null) act("new-user", { source.addUser(it, form.toAttrs(includeName = true)) },
            { Msg(R.string.hotspot_msg_user_created) }, { loadUsers(force = true) }, asForm = true, specs = HotspotEditSpecs.USER, auditAction = "hotspot.user.create")
        else {
            val changed = FormEditEngine.payload(HotspotEditSpecs.USER, HotspotUserForm.from(existing).values(), form.values())
            if (changed.isEmpty()) return
            act(existing.id, { source.updateUser(it, existing.id, changed) },
                { Msg(R.string.hotspot_msg_user_saved) }, { loadUsers(force = true) }, asForm = true, specs = HotspotEditSpecs.USER, auditAction = "hotspot.user.update")
        }
    }

    /** إنشاء Profile ([existing] = null) أو تعديلها (المتغيّر فقط؛ بلا تغيير لا طلب). */
    fun saveProfile(existing: HotspotUserProfile?, form: HotspotProfileForm) {
        if (existing == null) act("new-profile", { source.addProfile(it, form.toAttrs(includeName = true)) },
            { Msg(R.string.hotspot_msg_profile_created) }, { loadProfiles(force = true) }, asForm = true, specs = HotspotEditSpecs.PROFILE, auditAction = "hotspot.profile.create")
        else {
            val changed = FormEditEngine.payload(HotspotEditSpecs.PROFILE, HotspotProfileForm.from(existing).values(), form.values())
            if (changed.isEmpty()) return
            act(existing.id, { source.updateProfile(it, existing.id, changed) },
                { Msg(R.string.hotspot_msg_profile_saved) }, { loadProfiles(force = true) }, asForm = true, specs = HotspotEditSpecs.PROFILE, auditAction = "hotspot.profile.update")
        }
    }

    fun removeProfile(profile: HotspotUserProfile) =
        act(profile.id, { source.removeProfile(it, profile.id) }, { Msg(R.string.hotspot_msg_profile_removed) }, { loadProfiles(force = true) }, auditAction = "hotspot.profile.remove")

    @Volatile private var cancelRequested = false
    private var roundStartMs = 0L

    private fun stampDuration() = _uiState.update { s -> s.copy(genRun = s.genRun?.copy(durationMs = System.currentTimeMillis() - roundStartMs)) }

    /** إيقاف آمن: يكمل العنصر الجاري ثم يتوقف؛ ما أُنشئ محفوظ ومسجَّل، والباقي «لم يُجرَّب» ويُستأنف بإعادة المحاولة. */
    fun cancelGeneration() {
        if (_uiState.value.genRun?.running != true) return
        cancelRequested = true
        _uiState.update { it.copy(genRun = it.genRun?.copy(cancelling = true)) }
    }

    private fun countItem(ok: Boolean) = _uiState.update { s ->
        s.copy(genRun = s.genRun?.let { r -> if (ok) r.copy(okCount = r.okCount + 1) else r.copy(failCount = r.failCount + 1) })
    }

    /** ينفّذ الخطة الحالية على الراوتر (بطلب صريح ومؤكَّد فقط) مع تقدّم فعلي ونتيجة مفصّلة بالنجاح والفشل. */
    fun runGeneration() {
        val plan = _uiState.value.genPlan ?: return
        runBatch(_uiState.value.genOptions, plan, BatchLogRecorder.KIND_GENERATION)
    }

    /** دفعة من تبويب التوليد أو من نموذج الإنشاء: المسار نفسه وسجل واحد. */
    fun runBatch(o: HotspotGenerationPlanner.Options, plan: HotspotGenerationPlanner.Plan, kind: String) {
        if (!plan.valid || _uiState.value.busyId != null) return
        val rows = plan.credentials
        // تُسجَّل إعدادات التوليد فقط (لا نموذج إنشاء مستخدم واحد) عند بدء تنفيذ فعلي
        if (kind == BatchLogRecorder.KIND_GENERATION) {
            val list = try { recents.record(o, System.currentTimeMillis()) } catch (e: Exception) { null }
            if (list != null) _uiState.update { it.copy(genRecents = list) }
        }
        cancelRequested = false
        roundStartMs = System.currentTimeMillis()
        _uiState.update { it.copy(busyId = "add-generated", genRun = GenerationRun(true, 0, rows.size, rows, o.profile, o.comment.trim())) }
        viewModelScope.launch {
            val cfg = config()
            val attrs = HotspotGenAttrs(o.profile, o.comment.trim(), o.server, o.limitUptime, plan.limitBytes)
            val batchId = java.util.UUID.randomUUID().toString()
            _uiState.update { it.copy(genRun = it.genRun?.copy(attrs = attrs, batchId = batchId)) }
            val logged = cfg != null && try {
                batchLog.startHotspot(batchId, kind, cfg.archiveKey(), rows, attrs); true
            } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            if (cfg != null && !logged) {
                _uiState.update { it.copy(busyId = null, genRun = it.genRun?.copy(running = false, errorResId = R.string.blog_save_failed)) }
                return@launch
            }
            val r: AppResult<HotspotAddOutcome> = if (cfg == null) AppResult.Error(ApiError.routerNotConfigured())
            else try {
                source.addGenerated(
                    cfg, rows.map { c -> c.username to c.password }, attrs,
                    onItem = { i, ok, reason -> batchLog.item(batchId, i, ok, reason); countItem(ok) },
                    shouldStop = { cancelRequested }
                ) { done, total ->
                    _uiState.update { s -> s.copy(genRun = s.genRun?.copy(done = done, total = total)) }
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(busyId = null, genRun = it.genRun?.copy(running = false, cancelling = false, errorText = "Operation cancelled")) }
                loadUsers(force = true)
                throw e
            } catch (e: Exception) { AppResult.Error(ApiError.mapThrowable(e)) }
            if (cfg != null && (r is AppResult.Success || r is AppResult.Error)) withContext(NonCancellable) {
                try {
                    if (r is AppResult.Success) auditRepository.logAction(if (kind == BatchLogRecorder.KIND_CREATE_FORM) "hotspot.user.create_batch" else "hotspot.generation", "Created: ${r.data.added.size}; failed: ${r.data.failures.size}; not attempted: ${r.data.notAttempted.size}", if (r.data.failures.isEmpty() && r.data.notAttempted.isEmpty()) LogSeverity.INFO else LogSeverity.WARNING)
                    else auditRepository.logAction("hotspot.generation", "Generation operation failed", LogSeverity.WARNING)
                } catch (_: Exception) { /* batch log remains the detailed item ledger */ }
            }
            if (cfg != null) when (r) {
                is AppResult.Success -> batchLog.finish(batchId, RunStatus.COMPLETED, r.data.abortReason)
                // خطأ كلي (مهلة/انقطاع): ما أُضيف مسجَّل عنصراً عنصراً والباقي مجهول
                is AppResult.Error -> batchLog.finish(batchId, RunStatus.RUNNING, r.error.message)
                is AppResult.Loading -> Unit
            }
            _uiState.update { s ->
                val run = s.genRun ?: return@update s.copy(busyId = null)
                s.copy(
                    busyId = null,
                    genRun = when (r) {
                        is AppResult.Success -> run.copy(running = false, outcome = r.data)
                        is AppResult.Error -> run.copy(
                            running = false, errorResId = ErrorTranslator.resIdOf(r.error),
                            errorText = if (r.error.code == ApiError.CODE_ROUTER_REJECTED) r.error.message.takeIf { m -> m.isNotBlank() } else null
                        )
                        is AppResult.Loading -> run.copy(running = false)
                    }
                )
            }
            stampDuration()
            // قد تنجح الإضافة جزئياً ثم تنتهي مهلتها؛ نحدّث القائمة بعد أي نتيجة
            loadUsers(force = true)
        }
    }

    /**
     * يعيد محاولة العناصر التي تفيد إعادتها فقط (لم تُجرَّب أو فشلت لسبب مؤقت/مجهول)، ضمن [only] إن حُدِّدت.
     * لا يعيد توليد شيء ولا يلمس الناجح؛ النتيجة تُدمج في نتيجة الدفعة ويُحدَّث سجلها.
     */
    fun retryGeneration(only: Set<String> = emptySet()) {
        val st = _uiState.value
        val run = st.genRun ?: return
        val out = run.outcome ?: return
        val attrs = run.attrs ?: return
        if (st.busyId != null || run.running) return
        val items = GenerationResults.build(run.credentials, out.added, out.failures.map { it.username to it.reason }, out.notAttempted)
        val target = GenerationResults.retryable(items).filter { only.isEmpty() || it.username in only }
        if (target.isEmpty()) return
        val rows = target.map { it.username to it.password }
        cancelRequested = false
        roundStartMs = System.currentTimeMillis()
        _uiState.update { it.copy(busyId = "add-generated", genRun = run.copy(running = true, done = 0, total = rows.size, errorResId = null, errorText = null, okCount = 0, failCount = 0, cancelling = false, durationMs = null)) }
        viewModelScope.launch {
            val cfg = config()
            val r: AppResult<HotspotAddOutcome> = if (cfg == null) AppResult.Error(ApiError.routerNotConfigured())
            else try {
                source.addGenerated(
                    cfg, rows, attrs,
                    onItem = { i, ok, reason -> run.batchId?.let { id -> batchLog.item(id, target[i].index, ok, reason) }; countItem(ok) },
                    shouldStop = { cancelRequested }
                ) { done, total -> _uiState.update { s -> s.copy(genRun = s.genRun?.copy(done = done, total = total)) } }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(busyId = null, genRun = it.genRun?.copy(running = false, cancelling = false, errorText = "Operation cancelled")) }
                loadUsers(force = true)
                throw e
            } catch (e: Exception) { AppResult.Error(ApiError.mapThrowable(e)) }
            if (cfg != null && (r is AppResult.Success || r is AppResult.Error)) withContext(NonCancellable) {
                try {
                    if (r is AppResult.Success) auditRepository.logAction("hotspot.generation.retry", "Retried: ${rows.size}; added: ${r.data.added.size}; failed: ${r.data.failures.size}", if (r.data.failures.isEmpty() && r.data.notAttempted.isEmpty()) LogSeverity.INFO else LogSeverity.WARNING)
                    else auditRepository.logAction("hotspot.generation.retry", "Generation retry failed", LogSeverity.WARNING)
                } catch (_: Exception) { }
            }
            if (cfg != null && r is AppResult.Success) run.batchId?.let { batchLog.finish(it, RunStatus.COMPLETED, r.data.abortReason) }
            _uiState.update { s ->
                val cur = s.genRun ?: return@update s.copy(busyId = null)
                s.copy(
                    busyId = null,
                    genRun = when (r) {
                        is AppResult.Success -> {
                            val prev = MergedOutcome(out.added, out.failures.map { it.username to it.reason }, out.notAttempted)
                            val now = MergedOutcome(r.data.added, r.data.failures.map { it.username to it.reason }, r.data.notAttempted)
                            val m = GenerationResults.merge(prev, rows.map { it.first }, now)
                            cur.copy(
                                running = false,
                                outcome = HotspotAddOutcome(m.added, m.failures.map { HotspotAddFailure(it.first, it.second) }, m.notAttempted, r.data.abortReason)
                            )
                        }
                        // فشل كلي: النتيجة السابقة كما هي (لا فقد)، والسبب يُعرض فوقها
                        is AppResult.Error -> cur.copy(
                            running = false, errorResId = ErrorTranslator.resIdOf(r.error),
                            errorText = if (r.error.code == ApiError.CODE_ROUTER_REJECTED) r.error.message.takeIf { m -> m.isNotBlank() } else null
                        )
                        is AppResult.Loading -> cur.copy(running = false)
                    }
                )
            }
            stampDuration()
            loadUsers(force = true)
        }
    }

    private fun bulkRun(
        call: suspend (RouterConfig, (Int, Int) -> Unit) -> AppResult<HotspotBulkOpResult>, total: Int, refresh: () -> Unit,
        report: ((HotspotBulkOpResult) -> HotspotBulkReport)? = null, auditAction: String = "hotspot.bulk"
    ) {
        if (_uiState.value.busyId != null || total == 0) return
        _uiState.update { it.copy(busyId = "bulk", bulk = HotspotBulkProgress(0, total), messageResId = null, messageText = null, bulkReport = null) }
        viewModelScope.launch {
            val cfg = config()
            val r: AppResult<HotspotBulkOpResult> = if (cfg == null) AppResult.Error(ApiError.routerNotConfigured())
            else try { call(cfg) { d, t -> _uiState.update { s -> s.copy(bulk = HotspotBulkProgress(d, t)) } } }
            catch (e: CancellationException) {
                _uiState.update { it.copy(busyId = null, bulk = null) }
                refresh()
                throw e
            } catch (e: Exception) { AppResult.Error(ApiError.mapThrowable(e)) }
            if (r is AppResult.Success || r is AppResult.Error) {
                withContext(NonCancellable) {
                    try {
                        val severity = if (r is AppResult.Success && r.data.complete) LogSeverity.INFO else LogSeverity.WARNING
                        val detail = if (r is AppResult.Success) "Completed: ${r.data.done}; failed: ${r.data.failures.size}; not attempted: ${r.data.notAttempted}" else "Bulk Hotspot router operation failed"
                        auditRepository.logAction(auditAction, detail, severity)
                    } catch (_: Exception) { /* لا نُفشل العملية بسبب تعذّر تسجيلها */ }
                }
            }
            _uiState.update { s ->
                when (r) {
                    is AppResult.Success -> {
                        val o = r.data
                        // مع تقرير مفصّل يُعرض هو بدل الرسالة العابرة
                        if (report != null) s.copy(busyId = null, bulk = null, bulkReport = report(o), messageResId = null, messageText = null)
                        else if (o.complete) s.copy(busyId = null, bulk = null, messageResId = R.string.hbulk_done_fmt, messageArgs = listOf(o.done.toString()), messageText = null, messageIsError = false)
                        else s.copy(
                            busyId = null, bulk = null, messageResId = R.string.hbulk_partial_fmt, messageIsError = true, messageText = null,
                            messageArgs = listOf(o.done.toString(), (o.failures.size + o.notAttempted).toString(), o.failures.firstOrNull()?.let { f -> f.username + ": " + f.reason }.orEmpty())
                        )
                    }
                    is AppResult.Error -> s.copy(
                        busyId = null, bulk = null, messageResId = ErrorTranslator.resIdOf(r.error), messageArgs = emptyList(), messageIsError = true,
                        messageText = if (r.error.code == ApiError.CODE_ROUTER_REJECTED) r.error.message.takeIf { m -> m.isNotBlank() } else null
                    )
                    is AppResult.Loading -> s.copy(busyId = null, bulk = null)
                }
            }
            refresh()
        }
    }

    /** ينفّذ [spec] على [targets] ويبني تقريراً مفصّلاً بنتيجة كل عنصر. نقطة واحدة لكل العمليات الجماعية وإعادة المحاولة. */
    private fun runSpec(@StringRes titleRes: Int, targets: List<HotspotBulkTarget>, spec: BulkOpSpec) {
        val refresh: () -> Unit = { loadUsers(force = true); if (spec is BulkOpSpec.Disconnect) loadSessions(force = true) }
        bulkRun(
            { c, p ->
                when (spec) {
                    is BulkOpSpec.Disable -> source.bulkSetDisabled(c, targets, spec.disabled, p)
                    is BulkOpSpec.Profile -> source.bulkSetProfile(c, targets, spec.profile, p)
                    BulkOpSpec.Remove -> source.bulkRemoveUsers(c, targets, p)
                    BulkOpSpec.Disconnect -> source.bulkDisconnect(c, targets, p)
                    is BulkOpSpec.PerUser -> source.bulkUpdateUsers(c, targets.map { it to spec.attrsById.getValue(it.id) }, p)
                }
            },
            targets.size, refresh,
            report = { o -> HotspotBulkReport(titleRes, targets, o.done, o.failures, o.notAttempted, o.abortReason, spec) },
            auditAction = when (spec) {
                is BulkOpSpec.Disable -> if (spec.disabled) "hotspot.bulk.users.disable" else "hotspot.bulk.users.enable"
                is BulkOpSpec.Profile -> "hotspot.bulk.users.profile"
                BulkOpSpec.Remove -> "hotspot.bulk.users.remove"
                BulkOpSpec.Disconnect -> "hotspot.bulk.sessions.disconnect"
                is BulkOpSpec.PerUser -> "hotspot.bulk.users.update"
            }
        )
    }

    fun dismissBulkReport() { _uiState.update { it.copy(bulkReport = null) } }

    /** يعيد المحاولة على العناصر الفاشلة وغير المُجرَّبة فقط، بالعملية والمعاملات نفسها. */
    fun retryBulkFailed() {
        val rep = _uiState.value.bulkReport ?: return
        val t = rep.retryTargets
        if (t.isEmpty()) return
        runSpec(rep.titleRes, t, rep.spec)
    }

    private fun List<HotspotUser>.targets() = map { HotspotBulkTarget(it.id, it.name) }

    fun bulkSetUsersDisabled(users: List<HotspotUser>, disabled: Boolean) =
        runSpec(if (disabled) R.string.hui_op_disable else R.string.hui_op_enable, users.targets(), BulkOpSpec.Disable(disabled))

    fun bulkSetUsersProfile(users: List<HotspotUser>, profile: String) =
        runSpec(R.string.hui_op_profile, users.targets(), BulkOpSpec.Profile(profile))

    /** تعديل خصائص مستخدمين (حدود/ملاحظات/تمديد)؛ [attrsById] خصائص كل مستخدم بمعرّفه. */
    fun bulkUpdateUsers(@StringRes titleRes: Int, users: List<HotspotUser>, attrsById: Map<String, Map<String, String>>) =
        runSpec(titleRes, users.targets(), BulkOpSpec.PerUser(attrsById))

    /** قطع جلسات النشطين: كل جلسة هدف بمعرّفها واسم صاحبها (مستخدم بجلستين = هدفان). */
    fun bulkDisconnectSessions(sessions: List<HotspotSession>) =
        runSpec(R.string.hui_op_disconnect, sessions.map { HotspotBulkTarget(it.id, it.user) }, BulkOpSpec.Disconnect)

    fun bulkRemoveProfiles(profiles: List<HotspotUserProfile>) =
        bulkRun({ c, p -> source.bulkRemoveProfiles(c, profiles.map { HotspotBulkTarget(it.id, it.name) }, p) }, profiles.size, { loadProfiles(force = true) }, auditAction = "hotspot.bulk.profiles.remove")

    fun bulkRemoveUsers(users: List<HotspotUser>) =
        runSpec(R.string.hui_op_remove, users.targets(), BulkOpSpec.Remove)

    fun clearGenerationRun() { _uiState.update { it.copy(genRun = null) } }

    /** مستخدم طُلب فتحه من شاشة أخرى لا يوجد ضمن مستخدمي Hotspot المحليين (محذوف أو غير محلي): تُعرض رسالة بدل فتح قائمة بلا تفسير. */
    fun notifyUserNotFound(name: String) {
        _uiState.update { it.copy(messageResId = R.string.hotspot_msg_user_not_found_fmt, messageArgs = listOf(name), messageText = null, messageIsError = true) }
    }

    /** رسالة نجاح بسيطة (مثل تأكيد النسخ إلى الحافظة) دون أي تأثير على الراوتر. */
    fun notifyInfo(resId: Int) {
        _uiState.update { it.copy(messageResId = resId, messageArgs = emptyList(), messageText = null, messageIsError = false) }
    }

    fun clearMessage() { _uiState.value = _uiState.value.copy(messageResId = null, messageText = null, messageArgs = emptyList()) }
}
