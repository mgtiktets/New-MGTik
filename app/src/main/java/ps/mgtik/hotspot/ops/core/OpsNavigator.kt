package ps.mgtik.hotspot.ops.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** وجهة ربط بين أقسام مركز العمليات. */
sealed interface OpsLink {
    /** سلسلة عملية كاملة (كل أحداث المعرّف) في الخط الزمني. */
    data class Chain(val correlationId: String) : OpsLink
    /** حدث بعينه في فاحص الطلبات. */
    data class Event(val id: Long) : OpsLink
    /** مشكلة في Diagnostics. */
    data class Issue(val fingerprint: String) : OpsLink
    /** نتيجة تنفيذ في سجل Terminal (من حدث Monitor بنفس معرّف الارتباط). */
    data class TerminalEntry(val correlationId: String) : OpsLink
    /** الخط الزمني مفلتراً بحد أدنى للخطورة (ومصدر اختياري) آخر 24 ساعة؛ من مؤشرات «الآن». */
    data class Feed(val minSeverity: OpsSeverity, val source: OpsSource? = null, val query: String? = null) : OpsLink
    /** سجل الطلبات بمرشحات جاهزة (فاشلة فقط / أبطأ من حد) آخر 24 ساعة. */
    data class Requests(val failuresOnly: Boolean = false, val minDurationMs: Long? = null) : OpsLink
}

/**
 * قناة ربط بين الأقسام: من يريد الانتقال يضع الوجهة، والقسم المعني يلتقطها (ولو أُنشئ بعد الوضع) ثم يستهلكها.
 * [consume] مشروط بالمطابقة حتى لا يمحو قسمٌ وجهةً وُضعت لقسم آخر.
 */
@Singleton
class OpsNavigator @Inject constructor() {
    private val _pending = MutableStateFlow<OpsLink?>(null)
    val pending: StateFlow<OpsLink?> = _pending.asStateFlow()

    fun open(link: OpsLink) { _pending.value = link }
    fun consume(link: OpsLink) { _pending.compareAndSet(link, null) }
}

fun OpsLink.targetsMonitor() = this is OpsLink.Chain || this is OpsLink.Event || this is OpsLink.Feed || this is OpsLink.Requests
fun OpsLink.targetsDiagnostics() = this is OpsLink.Issue

fun OpsLink.targetsTerminal() = this is OpsLink.TerminalEntry
