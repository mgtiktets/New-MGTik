package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.customer.CustomerRepository
import ps.mgtik.hotspot.data.hotspot.HotspotSource
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules
import ps.mgtik.hotspot.domain.support.SupportBehavior
import ps.mgtik.hotspot.domain.support.SupportSourceMapper
import ps.mgtik.hotspot.domain.support.SupportUserSource
import ps.mgtik.hotspot.domain.support.UserVarData
import ps.mgtik.hotspot.domain.support.VariableSourceDecision
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.data.support.ReplyTemplate
import ps.mgtik.hotspot.data.support.SupportEventLog
import ps.mgtik.hotspot.data.support.SupportVariables
import ps.mgtik.hotspot.data.support.TemplateLibrary
import ps.mgtik.hotspot.data.support.TemplateRepository
import ps.mgtik.hotspot.domain.model.MessageSender
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.SupportMessage
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.repository.IUserRepository
import ps.mgtik.hotspot.domain.support.ReplySuggester
import ps.mgtik.hotspot.domain.support.SupportContext
import ps.mgtik.hotspot.ui.screens.ticketStatusRes
import ps.mgtik.hotspot.domain.support.SupportTime
import ps.mgtik.hotspot.domain.support.TemplateEngine
import ps.mgtik.hotspot.domain.support.VariantKind
import ps.mgtik.hotspot.ui.util.formatIsoDateTime
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.formatLimitDuration
import javax.inject.Inject

enum class WorkspaceSheet { NONE, TEMPLATES, COMPOSE }

/** تركيب رد من قالب: القالب والصيغة وما أدخله الموظف، والنص المُصيَّر (المتغيرات الناقصة تبقى ظاهرة). */
data class ComposeState(
    val template: ReplyTemplate,
    val variantKind: String = VariantKind.STANDARD,
    val inputs: Map<String, String> = emptyMap(),
    val rendered: TemplateEngine.Rendered,
    val loadingRouter: Boolean = false,
    val routerFailed: Boolean = false,
    /** هل يحتاج القالب بيانات من الراوتر (فيلزم مصدر)؟ */
    val needsSource: Boolean = false,
    /** المصدر المعتمد حالياً (null = لم يُختر بعد ⇒ لا قيم راوتر تُفترض). */
    val source: SupportUserSource? = null,
    /** المصادر المتاحة فعلاً للاختيار/التبديل. */
    val sourceOptions: List<SupportUserSource> = emptyList(),
    val sourceUnavailable: Boolean = false,
    /** القيم النهائية لمتغيرات الراوتر في القالب: الاسم ← القيمة (null = غير متوفرة). تُعرض قبل الإدراج. */
    val usedValues: List<Pair<String, String?>> = emptyList(),
    /** بذرة تنويع `{{#pick}}`: ثابتة لنفس التذكرة والقالب، ويغيّرها الموظف بزر «صياغة أخرى». */
    val seed: Int = 0
)

data class WorkspaceUiState(
    val customerKey: String? = null,
    val card: CustomerRepository.Card? = null,
    val library: TemplateLibrary? = null,
    val suggestion: ReplySuggester.Suggestion? = null,
    val suggestedTemplates: List<ReplyTemplate> = emptyList(),
    /** تصنيف هذه التذكرة كما حدده الموظف (من الفهرس المحلي). */
    val currentTopic: String? = null,
    val sheet: WorkspaceSheet = WorkspaceSheet.NONE,
    val compose: ComposeState? = null
)

/**
 * SupportWorkspaceViewModel - مساحة عمل التذكرة: ملف العميل (من الهاتف) + اقتراح الردود + تركيب الردود من القوالب.
 * لا مستمعات سحابية: تستقبل التذكرة والرسائل من الشاشة ([onContext]) فلا تتضاعف القراءات.
 * بيانات الراوتر (الباقة/الاستهلاك/كلمة المرور) تُقرأ مرة واحدة فقط عند فتح قالب يحتاجها، ولا تُخزَّن.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SupportWorkspaceViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val customers: CustomerRepository,
    private val templates: TemplateRepository,
    private val events: SupportEventLog,
    private val users: IUserRepository,
    private val prefs: AppPreferences,
    private val hotspotSource: HotspotSource,
    private val getRouterConfig: GetRouterConfigUseCase
) : ViewModel() {

    private data class Ctx(val ticket: SupportTicket?, val messages: List<SupportMessage>)

    private val ctx = MutableStateFlow(Ctx(null, emptyList()))
    private val _ui = MutableStateFlow(WorkspaceUiState())
    val ui: StateFlow<WorkspaceUiState> = _ui.asStateFlow()

    /** رقم التواصل بصيغته الدولية «+…» (برمز الدولة المضبوط في إعدادات الدعم)، أو null إن لم يكن رقماً موثوقاً. */
    fun normalizedPhone(contact: String?): String? = customers.keyOf(contact)

    /** بيانات المستخدم من المصدر المحمَّل؛ المفتاح (المصدر|اسم المستخدم) يمنع استعمال بيانات مصدر أو مستخدم آخر. */
    private var routerData: UserVarData? = null
    private var routerLoadedKey: String? = null
    private fun keyOf(source: SupportUserSource, username: String) = source.name + "|" + username.trim().lowercase()

    init {
        viewModelScope.launch { runCatching { templates.seedIfNeeded() } }
        viewModelScope.launch {
            ctx.map { it.ticket?.contact }.distinctUntilChanged()
                .flatMapLatest { contact ->
                    val key = customers.keyOf(contact)
                    if (key == null) flowOf(null) else customers.observeCard(key)
                }
                .catch { emit(null) }
                .collect { card ->
                    _ui.update { it.copy(card = card, customerKey = card?.key) }
                    recompute()
                }
        }
        viewModelScope.launch {
            templates.observeLibrary().catch { }.collect { lib -> _ui.update { it.copy(library = lib) }; recompute() }
        }
        viewModelScope.launch {
            // تُفهرس التذكرة المفتوحة محلياً (حتى لو فُتحت من إشعار) عند تغيّر التذكرة نفسها فقط، لا عند كل رسالة
            ctx.map { it.ticket }.distinctUntilChanged().collect { t ->
                t?.let { try { customers.indexTickets(listOf(it)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { } }
            }
        }
        viewModelScope.launch {
            ctx.collect { recompute() }
        }
    }

    fun onContext(ticket: SupportTicket?, messages: List<SupportMessage>) {
        val c = Ctx(ticket, messages)
        if (ctx.value != c) ctx.value = c
    }

    // ───────── اقتراح الردود ─────────
    private fun recompute() {
        try { recomputeUnsafe() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { _ui.update { it.copy(suggestion = null, suggestedTemplates = emptyList()) } }
    }

    private fun recomputeUnsafe() {
        val s = _ui.value
        val t = ctx.value.ticket
        val lib = s.library
        if (t == null || lib == null) { _ui.update { it.copy(suggestion = null, suggestedTemplates = emptyList()) }; return }
        // وصف التذكرة ثم رسائل العميل من الأقدم: الأحدث أثقل وزناً في تحديد المشكلة الحالية
        val customerTexts = listOf(t.description) + ctx.value.messages.filter { it.sender == MessageSender.CUSTOMER }.takeLast(5).map { it.message }
        val others = s.card?.tickets.orEmpty().filter { it.ticketId != t.id && it.topic != null }.maxByOrNull { it.lastMessageAt }
        val refs = lib.templates.map { ReplySuggester.TemplateRef(it.id, it.topics, it.favorite, lib.useCounts[it.id] ?: 0) }
        val suggestion = ReplySuggester.suggestFromConversation(customerTexts, refs, lastTopicCode = others?.topic, topics = lib.topics)
        val byId = lib.templates.associateBy { it.id }
        val topic = s.card?.tickets?.firstOrNull { it.ticketId == t.id }?.topic
        _ui.update { it.copy(suggestion = suggestion, suggestedTemplates = suggestion.templateIds.mapNotNull(byId::get), currentTopic = topic) }
    }

    // ───────── ملف العميل ─────────
    private fun withKey(block: suspend (String) -> Unit) {
        val key = _ui.value.customerKey ?: return
        viewModelScope.launch { try { block(key) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: IllegalArgumentException) { } }
    }

    fun setName(name: String) = withKey { customers.setName(it, name) }
    fun setRating(r: Int?) = withKey { customers.setRating(it, r) }
    fun saveNote(noteId: String?, text: String) = withKey { customers.saveNote(it, noteId, text) }
    fun deleteNote(noteId: String) { viewModelScope.launch { try { customers.deleteNote(noteId) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { } } }
    fun addTag(tag: String) = withKey { customers.addTag(it, tag) }
    fun removeTag(tag: String) = withKey { customers.removeTag(it, tag) }
    fun confirmUserLink(username: String) = withKey { customers.linkUser(it, username, confirmed = true) }
    fun unlinkUser() = withKey { customers.linkUser(it, null, confirmed = false) }
    fun deleteCustomer() = withKey { customers.deleteCustomer(it) }

    /** تصنيف مشكلة هذه التذكرة بقرار الموظف (null يمسحه). */
    fun setTopic(code: String?) {
        val t = ctx.value.ticket ?: return
        viewModelScope.launch {
            customers.setTicketTopic(t.id, code)
            if (code != null) events.recordTopic(t.id, code)
        }
    }

    // ───────── القوالب ─────────
    fun setFavorite(id: String, favorite: Boolean) { viewModelScope.launch { templates.setFavorite(id, favorite) } }
    fun openTemplates() = _ui.update { it.copy(sheet = WorkspaceSheet.TEMPLATES) }
    fun closeSheet() = _ui.update { it.copy(sheet = WorkspaceSheet.NONE, compose = null) }
    fun backToList() = _ui.update { it.copy(sheet = WorkspaceSheet.TEMPLATES, compose = null) }

    fun startCompose(template: ReplyTemplate) {
        val needsRouter = TemplateEngine.variablesOf(template.body()).any { it in ROUTER_VARS } ||
            template.variants.values.any { v -> TemplateEngine.variablesOf(v).any { it in ROUTER_VARS } }
        val msgs = ctx.value.messages
        val lastCustomer = msgs.lastOrNull { it.sender == MessageSender.CUSTOMER }?.message.orEmpty()
        val variant = SupportContext.recommendVariant(template.variants.keys, _ui.value.suggestion?.repeatedTopic == true, msgs.none { it.sender == MessageSender.ADMIN }, lastCustomer.trim().length)
        val seed = (ctx.value.ticket?.id.orEmpty() + template.id).hashCode()
        _ui.update { it.copy(sheet = WorkspaceSheet.COMPOSE, compose = renderCompose(ComposeState(template, variantKind = variant, rendered = TemplateEngine.Rendered("", emptyList(), false), loadingRouter = needsRouter, seed = seed))) }
        val username = ctx.value.ticket?.username?.trim().orEmpty()
        if (!needsRouter) return
        if (username.isEmpty()) {
            _ui.update { s -> s.compose?.let { s.copy(compose = renderCompose(it.copy(loadingRouter = false, needsSource = false))) } ?: s }
            return
        }
        viewModelScope.launch {
            val available = availableSources()
            when (val d = SupportBehavior.resolveVariableSource(prefs.supportVariableSourceMode(), available)) {
                is VariableSourceDecision.Use -> {
                    updateCompose { it.copy(needsSource = true, sourceOptions = available.sortedBy { o -> o.ordinal }) }
                    loadSource(d.source, username)
                }
                // لا اختيار صالح: نسأل الموظف ولا نفترض مصدراً
                is VariableSourceDecision.Ask -> updateCompose { it.copy(loadingRouter = false, needsSource = true, source = null, sourceOptions = d.options) }
                VariableSourceDecision.NoneAvailable -> updateCompose { it.copy(loadingRouter = false, needsSource = true, sourceUnavailable = true) }
            }
        }
    }

    /** اختيار الموظف (أو تبديله) لمصدر بيانات المستخدم لهذا الرد فقط؛ لا يغيّر الإعداد المحفوظ. */
    fun chooseSource(source: SupportUserSource) {
        val username = ctx.value.ticket?.username?.trim().orEmpty()
        if (username.isEmpty()) return
        viewModelScope.launch { loadSource(source, username) }
    }

    private fun updateCompose(f: (ComposeState) -> ComposeState) =
        _ui.update { s -> s.compose?.let { s.copy(compose = renderCompose(f(it))) } ?: s }

    /** المصدر متاح فعلاً إذا كان الراوتر مضبوطاً (كلا المصدرين يقرآن عبره). */
    private suspend fun availableSources(): Set<SupportUserSource> {
        val configured = try { getRouterConfig().first().host.isNotBlank() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
        return if (configured) SupportUserSource.entries.toSet() else emptySet()
    }

    private suspend fun loadSource(source: SupportUserSource, username: String) {
        val key = keyOf(source, username)
        if (routerLoadedKey == key && routerData != null) { updateCompose { it.copy(source = source, loadingRouter = false, routerFailed = false) }; return }
        updateCompose { it.copy(source = source, loadingRouter = true, routerFailed = false) }
        val data: UserVarData? = try {
            when (source) {
                SupportUserSource.USER_MANAGER -> (users.getRouterUserSnapshot(username) as? AppResult.Success)?.data?.let {
                    UserVarData(it.password?.takeIf { p -> p.isNotBlank() }, it.profile, it.limitTransferBytes, it.usedBytes, it.periodEndEpochSeconds, it.usedUptimeSeconds)
                }
                SupportUserSource.HOTSPOT -> {
                    val cfg = getRouterConfig().first().takeIf { it.host.isNotBlank() }
                    val r = cfg?.let { hotspotSource.listUsers(it) }
                    (r as? AppResult.Success)?.data?.firstOrNull { it.name.equals(username, ignoreCase = true) }?.let {
                        SupportSourceMapper.fromHotspot(it.password, it.profile, it.limitBytesTotal, it.bytesIn, it.bytesOut, LiveSessionRules.parseUptimeSeconds(it.uptime))
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        // نتيجة متأخرة لمصدر لم يعد المختار تُهمل (يمنع خلط بيانات مصدرين)
        if (_ui.value.compose?.source != source) return
        routerData = data; routerLoadedKey = if (data != null) key else null
        updateCompose { it.copy(loadingRouter = false, routerFailed = data == null) }
    }

    /** صياغة أخرى: يغيّر اختيار `{{#pick}}` دون المساس بما أدخله الموظف. */
    fun reshuffle() = _ui.update { s -> s.compose?.let { s.copy(compose = renderCompose(it.copy(seed = it.seed + 1))) } ?: s }

    fun setVariant(kind: String) = _ui.update { s -> s.compose?.let { s.copy(compose = renderCompose(it.copy(variantKind = kind))) } ?: s }

    fun setInput(name: String, value: String) =
        _ui.update { s -> s.compose?.let { s.copy(compose = renderCompose(it.copy(inputs = it.inputs + (name to value.take(200))))) } ?: s }

    private fun renderCompose(c: ComposeState): ComposeState {
        val body = c.template.body(c.variantKind)
        val values = valuesFor(c.inputs, c.source)
        val used = TemplateEngine.variablesOf(body).filter { it in ROUTER_VARS }.map { it to values[it]?.takeIf { v -> v.isNotBlank() } }
        return c.copy(rendered = TemplateEngine.render(body, values, c.seed), usedValues = used)
    }

    /** قيم المتغيرات: ما أدخله الموظف يتقدم على بيانات الراوتر، وهي تتقدم على ملف العميل. كلمة المرور للمسار الفردي فقط. */
    private fun valuesFor(inputs: Map<String, String>, source: SupportUserSource?): Map<String, String?> {
        val t = ctx.value.ticket
        val card = _ui.value.card
        val snap = if (source != null && t != null) routerData.takeIf { routerLoadedKey == keyOf(source, t.username) } else null
        val src = SupportVariables.Source(
            customerName = card?.displayName, phoneDisplay = card?.key, username = t?.username,
            password = snap?.password, packageName = snap?.profile,
            packageSize = snap?.limitBytes?.let { formatLimitBytes(context, it) },
            usage = snap?.usedBytes?.let { formatLimitBytes(context, it) },
            expiryDate = snap?.periodEndEpochSeconds?.let { formatIsoDateTime(SupportTime.iso(it * 1000)) },
            usageDuration = snap?.usedUptimeSeconds?.let { formatLimitDuration(context, it) },
            agentName = prefs.supportAgentName(),
            // سياق المحادثة
            greeting = SupportContext.greeting(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)),
            today = java.text.SimpleDateFormat("d/M/yyyy", java.util.Locale.US).format(java.util.Date()),
            ticketNumber = t?.shortId?.let { "#$it" },
            issueTopic = _ui.value.library?.topics?.firstOrNull { it.code == _ui.value.currentTopic }?.label ?: _ui.value.suggestion?.topics?.firstOrNull()?.topic?.label,
            ticketStatus = t?.status?.let { context.getString(ticketStatusRes(it)) },
            daysLeft = SupportContext.daysLeft(snap?.periodEndEpochSeconds?.let { it * 1000 }, System.currentTimeMillis())?.toString(),
            repeatedIssue = _ui.value.suggestion?.repeatedTopic == true,
            firstReply = ctx.value.messages.none { it.sender == MessageSender.ADMIN },
            followUp = ctx.value.messages.any { it.sender == MessageSender.ADMIN }
        )
        return SupportVariables.build(src, includePassword = true) + inputs.filterValues { it.isNotBlank() }
    }

    companion object {
        /** متغيرات مصدرها قراءة الراوتر. */
        val ROUTER_VARS = setOf("password", "package_name", "package_size", "usage", "expiry_date", "usage_duration")
    }
}
