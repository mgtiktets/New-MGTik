package ps.mgtik.hotspot.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.IdempotencyKeyProvider
import ps.mgtik.hotspot.data.broadband.BroadbandData
import ps.mgtik.hotspot.data.broadband.BroadbandSource
import ps.mgtik.hotspot.data.broadband.LinkedRoute
import ps.mgtik.hotspot.data.broadband.linkedRoute
import ps.mgtik.hotspot.data.broadband.Op
import ps.mgtik.hotspot.domain.broadband.Broadband as B
import ps.mgtik.hotspot.domain.model.AccountSource
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SubscriptionStatus
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.repository.ISubscriptionRepository
import ps.mgtik.hotspot.domain.subscription.SubscriberDirectory
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

data class BroadbandState(
    val data: BroadbandData? = null,
    val busy: Boolean = false,
    val message: String? = null,
    /** آخر قراءة فشلت: المعروض قديم. */
    val stale: String? = null,
    /** ملف CSV جاهز للحفظ. */
    val export: String? = null,
    /** null = لم تُقرأ الاشتراكات بعد. */
    val subscriptions: List<Subscription>? = null
)

@HiltViewModel
class BroadbandViewModel @Inject constructor(
    private val source: BroadbandSource,
    private val router: IRouterStateManager,
    private val subscriptions: ISubscriptionRepository
) : ViewModel() {
    private val _state = MutableStateFlow(BroadbandState())
    val state = _state.asStateFlow()
    private val config get() = router.status.value.config

    private val queue = Mutex()

    init {
        viewModelScope.launch {
            subscriptions.getSubscriptions()
                .catch { e -> _state.update { it.copy(message = "تعذرت قراءة الاشتراكات: ${e.message}") } }
                .collect { list -> _state.update { it.copy(subscriptions = list) } }
        }
    }

    /** اشتراك يملك الحساب [name] إن وُجد. */
    fun linked(name: String): Subscription? {
        val account = _state.value.data?.accounts?.firstOrNull { it.name == name } ?: return null
        val source = if (account.source == B.Source.SECRET) AccountSource.PPP else AccountSource.USER_MANAGER
        return SubscriberDirectory.linked(_state.value.subscriptions.orEmpty(), name, source)
    }

    /** ينفذ أمراً على حساب مربوط عبر محرك الاشتراك. يعيد (نجح؟، ملاحظة). */
    private suspend fun runLinked(op: Op, sub: Subscription): Pair<Boolean, String> {
        val result = when (val route = linkedRoute(op, sub)) {
            LinkedRoute.Renew -> subscriptions.renewSubscription(sub.id, IdempotencyKeyProvider.generateKey())
            LinkedRoute.Suspend -> subscriptions.suspendSubscription(sub.id)
            LinkedRoute.Resume -> subscriptions.resumeSubscription(sub.id)
            LinkedRoute.Resync -> subscriptions.reapplySubscription(sub.id)
            is LinkedRoute.Refused -> return false to "${op.target}: ${route.reason}"
            LinkedRoute.Skip, LinkedRoute.Router -> return true to ""
        }
        return when (result) {
            is AppResult.Success -> true to when {
                result.data.pendingOp != null -> "${op.target}: حُفظ في الاشتراك ولم يُنفذ على الراوتر بعد"
                op is Op.Renew -> "${op.target}: جُدد الاشتراك بمدته وصدرت فاتورته"
                else -> ""
            }
            is AppResult.Error -> false to "${op.target}: ${result.error.message}"
            else -> false to "${op.target}: لم يكتمل"
        }
    }

    /** العمليات تنتظر دورها؛ لا يُسقط أمر وافق عليه المشغل لأن تحديثاً كان جارياً. */
    private fun work(block: suspend () -> Unit) {
        viewModelScope.launch {
            queue.withLock {
                _state.update { it.copy(busy = true) }
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(message = "خطأ: ${e.message}") }
                } finally {
                    _state.update { it.copy(busy = false) }
                }
            }
        }
    }

    private suspend fun load(force: Boolean = false) {
        val target = config
        // بيانات راوتر آخر لا تبقى على الشاشة
        _state.update { if (it.data != null && it.data.router != source.key(target)) it.copy(data = null) else it }
        // مهلة قصيرة لأول قراءة للاشتراكات حتى لا يُعطَّل حساب مدفوع ولا يتعطل التعطيل التلقائي لغيره
        val subs = _state.value.subscriptions ?: withTimeoutOrNull(3_000) { _state.first { it.subscriptions != null }.subscriptions }
        val managed = subs?.filter { it.source != AccountSource.HOTSPOT && it.status != SubscriptionStatus.CANCELLED }
            ?.map { it.customerUsername }?.toSet()
        val result = if (target.host.isBlank()) null else source.read(target, force, managed)
        if (result is AppResult.Success) _state.update { it.copy(data = result.data, stale = null) }
        else {
            val reason = if (result == null) "لم يُضبط اتصال الراوتر" else
                "تعذر قراءة الراوتر: " + (result as? AppResult.Error)?.error?.message.orEmpty()
            _state.update { it.copy(stale = reason) }
        }
    }

    /** تحديث بطلب المشغل: يمسح رسالة العملية السابقة. */
    fun refresh() {
        if (!queue.isLocked) work {
            _state.update { it.copy(message = null) }
            load(force = true)
        }
    }

    /** تحديث دوري صامت لشاشة الجلسات، دون إجبار قراءة User Manager الثقيلة. */
    fun poll() {
        if (!queue.isLocked) work { load() }
    }

    fun run(op: Op, onSuccess: () -> Unit = {}) = run(listOf(op), onSuccess)

    /** [onSuccess] يُستدعى فقط إن نجحت كل العمليات، فلا تضيع مدخلات النموذج عند الرفض. */
    fun run(ops: List<Op>, onSuccess: () -> Unit = {}) {
        if (ops.isEmpty()) return
        work {
            _state.update { it.copy(message = null) }
            val target = config
            if (_state.value.data?.router != source.key(target)) {
                load(force = true)
                _state.update { it.copy(message = "تغيّر الراوتر المتصل؛ لم يُنفذ شيء. راجع البيانات ثم أعد المحاولة") }
                return@work
            }
            // لا نعرف أي الحسابات تملكها اشتراكات: لا تجديد ولا تاريخ خارج الفواتير
            if (_state.value.subscriptions == null && ops.any { it !is Op.Add && it !is Op.Edit && it !is Op.Disconnect }) {
                _state.update { it.copy(message = "لم تُقرأ الاشتراكات بعد؛ أعد المحاولة بعد لحظات") }
                return@work
            }
            val userManagerNames = _state.value.data?.let { data ->
                data.accounts.filter { it.source == B.Source.USER_MANAGER }.map { it.name }.toSet() + data.umUnlinked
            }.orEmpty()
            val touchesUserManager = ops.any { op ->
                op.target in userManagerNames || (op is Op.Add && op.source == B.Source.USER_MANAGER)
            }
            val userManagerReadiness = _state.value.data?.packageReadiness?.firstOrNull {
                it.feature == ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.USER_MANAGER
            }
            if (touchesUserManager && userManagerReadiness?.ready != true) {
                val detail = userManagerReadiness?.detail ?: "تعذر التحقق من حزمة user-manager"
                _state.update { it.copy(message = "لم تُنفذ العملية على حسابات User Manager: $detail. راجع مركز خدمات والحزم ثم أعد القراءة.") }
                return@work
            }
            val direct = mutableListOf<Op>()
            var linkedDone = 0
            val linkedErrors = mutableListOf<String>()
            val linkedNotes = mutableListOf<String>()
            for (op in ops) {
                val sub = linked(op.target)?.takeIf { op !is Op.Add && linkedRoute(op, it) != LinkedRoute.Router }
                if (sub == null) direct += op
                else runLinked(op, sub).let { (ok, note) ->
                    if (ok) { linkedDone++; if (note.isNotEmpty()) linkedNotes += note } else linkedErrors += note
                }
            }
            val routed = if (direct.isEmpty()) null else source.run(target, direct)
            load()
            val errors = linkedErrors + routed?.errors.orEmpty()
            val notes = linkedNotes + routed?.notes.orEmpty()
            val more = errors.size - 5
            val text = "نجح ${linkedDone + (routed?.done ?: 0)} من ${ops.size}" +
                errors.take(5).joinToString("") { "\n$it" } +
                (if (more > 0) "\nو$more أخطاء أخرى" else "") +
                notes.take(5).joinToString("") { "\n$it" }
            _state.update { it.copy(message = text) }
            if (errors.isEmpty()) onSuccess()
        }
    }

    fun export(withPasswords: Boolean) = work {
        val data = _state.value.data ?: return@work
        val passwords = if (withPasswords) source.passwords(config) else emptyMap()
        val csv = B.toCsv(data.accounts.map { a ->
            val m = data.book.subs[a.name] ?: B.Meta()
            B.CsvLine(a.name, passwords[a.name].orEmpty(), a.profile, m.fullName, m.phone,
                m.end?.let { LocalDate.ofEpochDay(it).toString() }.orEmpty())
        })
        _state.update { it.copy(export = csv) }
    }

    fun exported(ok: Boolean) = _state.update { it.copy(export = null, message = if (ok) "تم التصدير" else "لم يُحفظ الملف") }

    /** يحلل الملف دون تنفيذ؛ الاستيراد ينشئ PPP Secrets جديدة فقط بعد تأكيد المشغل. */
    fun parseImport(text: String): List<Op> {
        val data = _state.value.data ?: return emptyList()
        return try {
            val lines = B.parseCsv(text)
            require(lines.isNotEmpty()) { "لا أسطر للاستيراد" }
            val availableProfiles = data.profiles.mapNotNull { it["name"] }.toSet()
            lines.forEachIndexed { index, line ->
                require(line.username == line.username.trim() && line.username.isNotBlank()) {
                    "اسم المستخدم غير صالح في السطر ${index + 2}"
                }
                require(line.password.isNotEmpty()) { "كلمة المرور مفقودة للمستخدم ${line.username}" }
                require(line.profile in availableProfiles) { "البروفايل ${line.profile.ifBlank { "غير محدد" }} غير موجود للمستخدم ${line.username}" }
                if (line.end.isNotEmpty()) LocalDate.parse(line.end)
            }
            lines.map { line ->
                Op.Add(line.username, line.password, line.profile, B.Source.SECRET, line.fullName, line.phone,
                    days = data.book.planDays[line.profile]?.toLong(),
                    end = line.end.takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it).toEpochDay() })
            }
        } catch (e: Exception) {
            _state.update { it.copy(message = "ملف غير صالح: ${e.message}") }
            emptyList()
        }
    }
}
