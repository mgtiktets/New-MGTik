package ps.mgtik.hotspot.data.support

import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.local.dao.BulkDao
import ps.mgtik.hotspot.data.local.entity.BulkBatchEntity
import ps.mgtik.hotspot.data.local.entity.BulkItemEntity
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import ps.mgtik.hotspot.domain.support.BulkPlanner
import ps.mgtik.hotspot.domain.support.TemplateEngine
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** يسجل نتيجة عنصر دفعة (للإحصائيات). واجهة صغيرة كي تُختبر الخدمة بلا قاعدة بيانات. */
fun interface BulkItemRecorder {
    suspend fun record(batchId: String, ticket: SupportTicket, templateId: String?, sent: Boolean, now: Long)
}

/**
 * BulkSendService - إرسال جماعي آمن:
 *  1) [plan] معاينة بلا أي كتابة (استبعادات مع الأسباب)، والقالب ذو كلمة المرور مرفوض.
 *  2) [commit] يثبّت الدفعة وعناصرها محلياً أولاً (PENDING)، ثم يرسل تسلسلياً؛ كل تذكرة نتيجتها مستقلة.
 *  3) منع التكرار: معرّف رسالة حتمي لكل (دفعة، تذكرة) ⇒ إعادة الكتابة تستبدل المستند نفسه، و[execute] لا يعيد المرسَل أصلاً.
 *  4) [retryFailed] يعيد التذاكر الفاشلة فقط.
 * النص المُصيَّر لا يُخزَّن: يُعاد توليده من قالب الدفعة وبيانات التذكرة الحالية عند التنفيذ/إعادة المحاولة.
 */
@Singleton
class BulkSendService(
    private val dao: BulkDao,
    private val support: ISupportRepository,
    private val recorder: BulkItemRecorder
) {
    @Inject constructor(dao: BulkDao, support: ISupportRepository, events: SupportEventLog) :
        this(dao, support, BulkItemRecorder { batchId, ticket, templateId, sent, now -> events.recordBulkItem(batchId, ticket, templateId, sent, now) })

    data class Progress(val done: Int, val total: Int)
    data class Summary(val sent: Int, val failed: Int, val skipped: Int)

    suspend fun results(batchId: String): List<BulkItemEntity> = dao.items(batchId)

    fun plan(body: String, tickets: List<SupportTicket>, valuesOf: (SupportTicket) -> Map<String, String?>): BulkPlanner.Plan =
        BulkPlanner.plan(body, tickets, valuesOf)

    /** يثبّت الدفعة (استبعادات SKIPPED + المرسَل PENDING). يعيد معرّفها. */
    suspend fun commit(ready: BulkPlanner.Plan.Ready, templateId: String?, templateTitle: String, body: String, now: Long = System.currentTimeMillis()): String {
        require(TemplateEngine.variablesOf(body).none { it in TemplateEngine.SENSITIVE }) { "sensitive template is not allowed in bulk" }
        val id = UUID.randomUUID().toString().replace("-", "")
        val items = ready.entries.map {
            when (it) {
                is BulkPlanner.Entry.Send -> BulkItemEntity(id, it.ticketId, BulkItemEntity.PENDING, null, null, now)
                is BulkPlanner.Entry.Skip -> BulkItemEntity(id, it.ticketId, BulkItemEntity.SKIPPED, it.reason.name + (it.detail?.let { d -> ":$d" } ?: ""), null, now)
            }
        }
        dao.create(BulkBatchEntity(id, now, templateId, templateTitle, body, ready.sends.size), items)
        return id
    }

    /** يرسل عناصر PENDING (أو FAILED عند [onlyFailed]). [ticketOf]/[valuesOf] يوفّران التذكرة الحالية وبياناتها. */
    suspend fun execute(
        batchId: String,
        onlyFailed: Boolean,
        ticketOf: suspend (String) -> SupportTicket?,
        valuesOf: (SupportTicket) -> Map<String, String?>,
        onProgress: (Progress) -> Unit = {}
    ): Summary {
        val batch = dao.batch(batchId) ?: return Summary(0, 0, 0)
        val targetState = if (onlyFailed) BulkItemEntity.FAILED else BulkItemEntity.PENDING
        val todo = dao.items(batchId).filter { it.state == targetState }
        var sent = 0; var failed = 0
        todo.forEachIndexed { i, item ->
            val ticket = ticketOf(item.ticketId)
            val outcome = when {
                ticket == null -> Outcome(false, "TICKET_NOT_FOUND")
                else -> sendOne(batch, ticket, valuesOf)
            }
            val now = System.currentTimeMillis()
            dao.setItem(batchId, item.ticketId, if (outcome.ok) BulkItemEntity.SENT else BulkItemEntity.FAILED, null, outcome.error, now)
            if (ticket != null) recorder.record(batchId, ticket, batch.templateId, outcome.ok, now)
            if (outcome.ok) sent++ else failed++
            onProgress(Progress(i + 1, todo.size))
        }
        val skipped = dao.items(batchId).count { it.state == BulkItemEntity.SKIPPED }
        return Summary(sent, failed, skipped)
    }

    suspend fun retryFailed(
        batchId: String,
        ticketOf: suspend (String) -> SupportTicket?,
        valuesOf: (SupportTicket) -> Map<String, String?>,
        onProgress: (Progress) -> Unit = {}
    ) = execute(batchId, onlyFailed = true, ticketOf, valuesOf, onProgress)

    private data class Outcome(val ok: Boolean, val error: String?)

    private suspend fun sendOne(batch: BulkBatchEntity, ticket: SupportTicket, valuesOf: (SupportTicket) -> Map<String, String?>): Outcome {
        // يُعاد التقييم عند التنفيذ: حالة التذكرة قد تغيّرت (أُغلقت) أو نقصت بيانات، فلا يُرسل لها
        val plan = BulkPlanner.plan(batch.body, listOf(ticket), valuesOf) as? BulkPlanner.Plan.Ready
        val entry = plan?.entries?.singleOrNull()
        if (entry !is BulkPlanner.Entry.Send) {
            val why = (entry as? BulkPlanner.Entry.Skip)?.reason?.name ?: "BLOCKED"
            return Outcome(false, why)
        }
        val messageId = BulkPlanner.messageId(batch.batchId, ticket.id)
        return when (val r = support.reply(ticket, messageId, entry.text, entry.preview)) {
            is AppResult.Success -> Outcome(true, null)
            is AppResult.Error -> Outcome(false, r.error.code)
            else -> Outcome(false, "UNKNOWN")
        }
    }
}
