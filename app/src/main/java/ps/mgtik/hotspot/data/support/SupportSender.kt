package ps.mgtik.hotspot.data.support

import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import ps.mgtik.hotspot.domain.support.TemplateEngine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SupportSender - نقطة الإرسال الوحيدة من الواجهة: يمنع إرسال رسالة بمتغيرات ناقصة، يعتّم معاينة الرسائل الحاملة لأسرار
 * في مستند التذكرة، ويسجل حدث الرد محلياً بعد نجاح الكتابة فقط.
 */
@Singleton
class SupportSender @Inject constructor(
    private val support: ISupportRepository,
    private val events: SupportEventLog
) {
    suspend fun send(ticket: SupportTicket, messageId: String, rendered: TemplateEngine.Rendered, templateId: String?): AppResult<Unit> {
        if (!rendered.complete || rendered.text.isBlank()) {
            return AppResult.Error(ApiError(ApiError.CODE_VALIDATION_FAILED, "Message has missing variables or is empty"))
        }
        val result = support.reply(ticket, messageId, rendered.text, TemplateEngine.safePreview(rendered))
        if (result is AppResult.Success) {
            try { events.recordReply(ticket, messageId, templateId) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
        return result
    }

    /** رد حر (بلا قالب): نفس المسار والحماية. */
    suspend fun sendPlain(ticket: SupportTicket, messageId: String, text: String): AppResult<Unit> =
        send(ticket, messageId, TemplateEngine.render(text.trim(), emptyMap()), templateId = null)
}
