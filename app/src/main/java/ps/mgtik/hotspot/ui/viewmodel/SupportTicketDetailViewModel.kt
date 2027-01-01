package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import ps.mgtik.hotspot.domain.repository.IUserRepository
import ps.mgtik.hotspot.data.hotspot.HotspotSource
import ps.mgtik.hotspot.data.hotspot.HotspotUser
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules
import ps.mgtik.hotspot.domain.usecase.SupportUserSummary
import ps.mgtik.hotspot.domain.usecase.ValidityRules
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.formatLimitDuration
import ps.mgtik.hotspot.domain.support.TicketLifecycle
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import java.util.UUID
import javax.inject.Inject

/** مصدر بيانات المستخدم: User Manager أم Hotspot المحلي (يختاره الموظف لكل عملية؛ لا تخمين). */
typealias UserSource = ps.mgtik.hotspot.domain.support.SupportUserSource

data class SupportDetailUiState(
    val ticket: SupportTicket? = null,
    val messages: List<SupportMessage> = emptyList(),
    val messageLimit: Int = SupportTicketDetailViewModel.PAGE_SIZE,
    val hasOlder: Boolean = false,
    val isLoading: Boolean = true,
    val notFound: Boolean = false,
    val isSending: Boolean = false,
    val history: List<TicketHistoryEvent>? = null,
    val historyLoading: Boolean = false,
    @StringRes val loadErrorResId: Int? = null,
    @StringRes val actionErrorResId: Int? = null
) {
    val allowedStatuses: List<TicketStatus>
        get() = ticket?.let { TicketLifecycle.allowedTransitions(it.status).toList() }.orEmpty()
    val canReply: Boolean get() = ticket?.let { TicketLifecycle.canReply(it.status) } == true
}

/**
 * SupportTicketDetailViewModel - محادثة تذكرة واحدة (معرّفها من وسيط المسار ticketId).
 * مستمعان فقط: وثيقة التذكرة والرسائل (آخر N)؛ يُلغيان بتدمير الـ ViewModel. الرسائل مفتاحها messageId فلا تتكرر.
 * معرّف رسالة الرد يبقى ثابتاً للمسودة نفسها حتى النجاح، فإعادة الإرسال لا تنشئ رسالة ثانية.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SupportTicketDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ISupportRepository,
    private val userRepository: IUserRepository,
    @ApplicationContext private val context: Context,
    private val notifier: ps.mgtik.hotspot.data.notification.SupportNotifier,
    private val sender: ps.mgtik.hotspot.data.support.SupportSender,
    private val customers: ps.mgtik.hotspot.data.customer.CustomerRepository,
    private val hotspotSource: HotspotSource,
    private val getRouterConfig: GetRouterConfigUseCase,
    private val prefs: ps.mgtik.hotspot.data.local.prefs.AppPreferences
) : ViewModel() {

    /** قرار الضغط على اسم المستخدم من إعدادات الدعم (الافتراضي بلا تخصيص: نافذة الخيارين كما كانت). تُقرأ عند كل ضغطة فيسري تغيير الإعداد فوراً. */
    fun usernameTapDecision(): ps.mgtik.hotspot.domain.support.TapDecision =
        ps.mgtik.hotspot.domain.support.SupportBehavior.resolveTap(prefs.supportUsernameTapMode(), prefs.supportDefaultUserSource())

    private val ticketId: String = savedStateHandle.get<String>("ticketId").orEmpty()

    private val _uiState = MutableStateFlow(SupportDetailUiState())
    val uiState: StateFlow<SupportDetailUiState> = _uiState.asStateFlow()

    private val messageLimit = MutableStateFlow(PAGE_SIZE)
    private var draftId: String? = null
    private var draftText: String? = null
    private var lastMarkedUnread = 0
    // مسودة ملخص المستخدم: نفس النص = نفس معرّف الرسالة، فإعادة الإرسال بعد فشل لا تكرر الرسالة
    private var summaryDraftId: String? = null
    private var summaryDraftText: String? = null
    private var historyJob: Job? = null

    init {
        notifier.activeTicketId = ticketId
        viewModelScope.launch {
            repository.observeTicket(ticketId)
                .catch { e -> _uiState.update { it.copy(isLoading = false, loadErrorResId = ErrorTranslator.resIdOf(ApiError.mapThrowable(e))) } }
                .collect { t ->
                    _uiState.update { it.copy(ticket = t, isLoading = false, notFound = t == null, loadErrorResId = null) }
                    // الشاشة مفتوحة = اطّلعت الإدارة: يُصفَّر العدّاد كلما ارتفع (رسائل جديدة أثناء الفتح)
                    if (t != null && t.unreadByAdmin > 0 && t.unreadByAdmin != lastMarkedUnread) {
                        lastMarkedUnread = t.unreadByAdmin
                        repository.markRead(ticketId)
                    } else if (t != null && t.unreadByAdmin == 0) lastMarkedUnread = 0
                }
        }
        viewModelScope.launch {
            messageLimit.flatMapLatest { limit ->
                repository.observeMessages(ticketId, limit).map { limit to it }
            }.catch { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                _uiState.update { it.copy(actionErrorResId = ErrorTranslator.resIdOf(ApiError.mapThrowable(e))) }
            }
                .collect { (limit, list) ->
                    _uiState.update { it.copy(messages = list, messageLimit = limit, hasOlder = list.size >= limit) }
                }
        }
    }

    override fun onCleared() {
        if (notifier.activeTicketId == ticketId) notifier.activeTicketId = null
        super.onCleared()
    }

    fun loadOlder() {
        val s = _uiState.value
        if (!s.hasOlder) return
        messageLimit.update { it + PAGE_SIZE }
    }

    /**
     * [sensitive] = المسودة حملت كلمة مرور من قالب: تُعتَّم معاينة التذكرة. [templateId] لإحصائيات الاستخدام.
     * لا يتغير سلوك المعرّف الثابت للمسودة (إعادة الإرسال لا تكرر الرسالة).
     */
    fun send(text: String, sensitive: Boolean = false, templateId: String? = null, onAccepted: () -> Unit) {
        val t = _uiState.value.ticket ?: return
        val body = text.trim().take(MAX_LEN)
        if (body.isEmpty() || _uiState.value.isSending || !TicketLifecycle.canReply(t.status)) return
        // نفس المسودة = نفس المعرّف؛ نص مختلف = مسودة جديدة
        if (draftText != body) { draftId = UUID.randomUUID().toString(); draftText = body }
        val id = draftId!!
        _uiState.update { it.copy(isSending = true, actionErrorResId = null) }
        viewModelScope.launch {
            val r = try {
                sender.send(t, id, ps.mgtik.hotspot.domain.support.TemplateEngine.Rendered(body, emptyList(), sensitive), templateId)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
                AppResult.Error(ApiError.mapThrowable(if (e is Exception) e else RuntimeException(e)))
            }
            when (r) {
                is AppResult.Success -> { draftId = null; draftText = null; _uiState.update { it.copy(isSending = false) }; onAccepted() }
                is AppResult.Error -> _uiState.update { it.copy(isSending = false, actionErrorResId = ErrorTranslator.resIdOf(r.error)) }
                AppResult.Loading -> Unit
            }
        }
    }

    private fun <T> guarded(block: suspend () -> AppResult<T>, onOk: () -> Unit) {
        if (_uiState.value.isSending) return
        _uiState.update { it.copy(isSending = true, actionErrorResId = null) }
        viewModelScope.launch {
            val r = try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
                AppResult.Error(ApiError.mapThrowable(if (e is Exception) e else RuntimeException(e)))
            }
            when (r) {
                is AppResult.Success -> { _uiState.update { it.copy(isSending = false) }; onOk() }
                is AppResult.Error -> _uiState.update { it.copy(isSending = false, actionErrorResId = ErrorTranslator.resIdOf(r.error)) }
                AppResult.Loading -> _uiState.update { it.copy(isSending = false) }
            }
        }
    }

    /** تعديل رسالة إدارة؛ النص المطابق للحالي لا يكتب شيئاً. */
    fun editMessage(m: SupportMessage, newText: String) {
        val t = _uiState.value.ticket ?: return
        val text = newText.trim().take(MAX_LEN)
        if (text.isEmpty() || text == m.message) return
        guarded({ repository.editMessage(t, m, text) }) { }
    }

    fun deleteMessage(m: SupportMessage) {
        val t = _uiState.value.ticket ?: return
        guarded({ repository.deleteMessage(t, m) }) { }
    }

    /** حذف التذكرة كلياً ثم [onDeleted] (للرجوع من الشاشة). */
    fun deleteTicket(onDeleted: () -> Unit) {
        val id = _uiState.value.ticket?.id ?: return
        guarded({ repository.deleteTicket(id) }) {
            viewModelScope.launch { try { customers.forgetTicket(id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { } }
            onDeleted()
        }
    }

    /**
     * يرسل ملخص بيانات مستخدم الطلب (الحالة والباقة والاستهلاك، والصلاحية لـ User Manager فقط) كرسالة في المحادثة.
     * [source] يحدد من أين تُجلب البيانات: User Manager ⇒ سجل المستخدم المُدار + قراءة الراوتر المشتركة؛
     * Hotspot ⇒ `/ip/hotspot/user` على الاتصال المركزي. لا كلمة مرور فيه. الغائب لا يُرسم ولا يُخمَّن.
     */
    fun shareUserSummary(source: UserSource) {
        val t = _uiState.value.ticket ?: return
        if (_uiState.value.isSending || !TicketLifecycle.canReply(t.status)) return
        val username = t.username.trim()
        if (username.isEmpty()) { _uiState.update { it.copy(actionErrorResId = R.string.support_summary_no_user) }; return }
        _uiState.update { it.copy(isSending = true, actionErrorResId = null) }
        viewModelScope.launch {
            val composed = try {
                when (source) {
                    UserSource.USER_MANAGER -> loadUserManagerSummary(username)
                    UserSource.HOTSPOT -> loadHotspotSummary(username)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                SummaryResult.Failed(ErrorTranslator.resIdOf(ApiError.mapThrowable(e)))
            }
            val body = when (composed) {
                is SummaryResult.Failed -> { _uiState.update { it.copy(isSending = false, actionErrorResId = composed.resId) }; return@launch }
                is SummaryResult.Ready -> composed.text.take(MAX_LEN)
            }
            // نفس النص = نفس المعرّف (إعادة الإرسال بعد فشل لا تكرر الرسالة)؛ تغيّر المصدر يغيّر العنوان فيصير نصاً جديداً
            if (summaryDraftText != body) { summaryDraftId = UUID.randomUUID().toString(); summaryDraftText = body }
            when (val r = repository.reply(t, summaryDraftId!!, body)) {
                is AppResult.Success -> { summaryDraftId = null; summaryDraftText = null; _uiState.update { it.copy(isSending = false) } }
                is AppResult.Error -> _uiState.update { it.copy(isSending = false, actionErrorResId = ErrorTranslator.resIdOf(r.error)) }
                AppResult.Loading -> Unit
            }
        }
    }

    private sealed interface SummaryResult {
        data class Ready(val text: String) : SummaryResult
        data class Failed(@StringRes val resId: Int) : SummaryResult
    }

    private suspend fun loadUserManagerSummary(username: String): SummaryResult {
        val record = (userRepository.getManagedUserByUsername(username) as? AppResult.Success)?.data
        val snapRes = userRepository.getRouterUserSnapshot(username)
        val snapshot = (snapRes as? AppResult.Success)?.data
        if (record == null && snapshot == null) {
            val err = (snapRes as? AppResult.Error)?.error?.let { ErrorTranslator.resIdOf(it) } ?: R.string.support_summary_no_data
            return SummaryResult.Failed(err)
        }
        return SummaryResult.Ready(composeUserSummary(username, record, snapshot))
    }

    private suspend fun loadHotspotSummary(username: String): SummaryResult {
        val cfg = try { getRouterConfig().first().takeIf { it.host.isNotBlank() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            ?: return SummaryResult.Failed(ErrorTranslator.resIdOf(ApiError.routerNotConfigured()))
        return when (val r = hotspotSource.listUsers(cfg)) {
            is AppResult.Error -> SummaryResult.Failed(ErrorTranslator.resIdOf(r.error))
            AppResult.Loading -> SummaryResult.Failed(R.string.support_summary_no_data)
            is AppResult.Success -> {
                val user = r.data.firstOrNull { it.name.equals(username, ignoreCase = true) }
                    ?: return SummaryResult.Failed(R.string.support_summary_no_hotspot_user)
                SummaryResult.Ready(composeHotspotSummary(user))
            }
        }
    }

    private fun summaryLabels(headingRes: Int) = SupportUserSummary.Labels(
        heading = context.getString(headingRes),
        username = context.getString(R.string.ws_share_username),
        status = context.getString(R.string.ws_share_status),
        packageName = context.getString(R.string.support_summary_package),
        validityLeft = context.getString(R.string.ws_share_remaining),
        dataUsage = context.getString(R.string.support_summary_data),
        timeUsage = context.getString(R.string.support_summary_time)
    )

    /**
     * Hotspot: لا تاريخ صلاحية ولا وقت بدء (حقائق Hotspot)، فلا سطر «المتبقي». الاستهلاك = رفع + تنزيل منذ آخر تصفير،
     * والوقت = مدة الاتصال التراكمية؛ الحد الصفري = بلا حدّ فلا يُعرض.
     */
    private fun composeHotspotSummary(u: HotspotUser): String {
        val usedBytes = u.bytesIn + u.bytesOut
        val limitBytes = SupportUserSummary.hotspotLimit(u.limitBytesTotal)
        val usedSec = LiveSessionRules.parseUptimeSeconds(u.uptime)
        val limitSec = SupportUserSummary.hotspotLimit(LiveSessionRules.parseUptimeSeconds(u.limitUptime))
        val state = SupportUserSummary.hotspotState(u.disabled, usedBytes, limitBytes, usedSec, limitSec)
        val data = SupportUserSummary.Data(
            username = u.name,
            status = context.getString(when (state) {
                SupportUserSummary.HotspotState.DISABLED -> R.string.user_status_disabled
                SupportUserSummary.HotspotState.EXHAUSTED -> R.string.user_status_expired
                SupportUserSummary.HotspotState.ACTIVE -> R.string.user_status_active
            }),
            packageName = u.profile,
            validityLeft = null,
            dataUsage = SupportUserSummary.usageText(formatLimitBytes(context, usedBytes), limitBytes?.let { formatLimitBytes(context, it) }),
            timeUsage = SupportUserSummary.usageText(usedSec?.let { formatLimitDuration(context, it) }, limitSec?.let { formatLimitDuration(context, it) })
        )
        return SupportUserSummary.build(summaryLabels(R.string.support_summary_heading_hotspot), data)
    }

    private fun composeUserSummary(username: String, record: LocalUserRecord?, snap: RouterUserSnapshot?): String {
        val statusRes = when {
            record != null -> when (record.status) {
                UserRecordStatus.ACTIVE -> R.string.user_status_active
                UserRecordStatus.DISABLED -> R.string.user_status_disabled
                UserRecordStatus.EXPIRED -> R.string.user_status_expired
            }
            snap != null -> if (snap.disabled) R.string.user_status_disabled else R.string.user_status_active
            else -> null
        }
        val validity = ValidityRules.fromRouterPeriod(snap, java.time.Instant.now())?.let {
            if (it.expired) context.getString(R.string.ua_validity_expired) else formatLimitDuration(context, it.remainingSeconds)
        }
        val data = SupportUserSummary.Data(
            username = username,
            status = statusRes?.let(context::getString),
            packageName = snap?.profile,
            validityLeft = validity,
            dataUsage = SupportUserSummary.usageText(
                snap?.usedBytes?.let { formatLimitBytes(context, it) }, snap?.limitTransferBytes?.let { formatLimitBytes(context, it) }
            ),
            timeUsage = SupportUserSummary.usageText(
                snap?.usedUptimeSeconds?.let { formatLimitDuration(context, it) }, snap?.limitUptimeSeconds?.let { formatLimitDuration(context, it) }
            )
        )
        return SupportUserSummary.build(summaryLabels(R.string.support_summary_heading_um), data)
    }

    /** يمنع النقرات المتزامنة على انتقال الحالة؛ كل انتقال يمر عبر قفل إجراءات الشاشة نفسه. */
    fun changeStatus(to: TicketStatus) {
        val t = _uiState.value.ticket ?: return
        if (!TicketLifecycle.canTransition(t.status, to)) return
        guarded({ repository.changeStatus(t, to) }) { }
    }

    /** تحميل سجل واحد في كل مرة مع حالة تحميل واضحة، وإتاحة إعادة المحاولة بعد الفشل. */
    fun loadHistory() {
        if (historyJob?.isActive == true) return
        _uiState.update { it.copy(historyLoading = true, actionErrorResId = null) }
        historyJob = viewModelScope.launch {
            try {
                when (val r = repository.history(ticketId)) {
                    is AppResult.Success -> _uiState.update { it.copy(history = r.data) }
                    is AppResult.Error -> _uiState.update { it.copy(history = null, actionErrorResId = ErrorTranslator.resIdOf(r.error)) }
                    AppResult.Loading -> _uiState.update { it.copy(history = null) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(history = null, actionErrorResId = ErrorTranslator.resIdOf(ApiError.mapThrowable(e))) }
            } finally {
                _uiState.update { it.copy(historyLoading = false) }
            }
        }
    }

    fun dismissHistory() {
        historyJob?.cancel()
        historyJob = null
        _uiState.update { it.copy(history = null, historyLoading = false) }
    }
    fun clearActionError() = _uiState.update { it.copy(actionErrorResId = null) }

    companion object {
        const val PAGE_SIZE = 30
        const val MAX_LEN = 2000
    }
}
