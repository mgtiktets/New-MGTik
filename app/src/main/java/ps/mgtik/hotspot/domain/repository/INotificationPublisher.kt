package ps.mgtik.hotspot.domain.repository

import ps.mgtik.hotspot.domain.notification.AppEvent

/**
 * INotificationPublisher - منتج الإشعارات: نقطة واحدة تُنشئ إشعارات مركز الإشعارات (S20) عند وقوع أحداث فعلية.
 * فشل الكتابة لا يجوز أن يُفشل العملية الأصلية، لذا الدوال لا ترمي ولا تُرجع نتيجة.
 * المعرّفات حتمية (eventId أو dedupKey) فتكرار الاستدعاء (مثل retry للـ Worker) لا يُنشئ إشعاراً مكرراً.
 *
 * [publish] هي العقد العام لكل المصادر (Backup/Cleanup/اتصال/مزامنة...)؛ الدوال الأربع أدناه أغلفة فوقها تحفظ سلوكها السابق.
 */
interface INotificationPublisher {
    /** النشر العام: حفظ دائم ← تسليم شريط النظام من الطابور. يرمي عند فشل الحفظ المحلي كي يستطيع المصدر إعادة المحاولة. */
    suspend fun publish(event: AppEvent)

    /** يعيد محاولة تسليم عناصر شريط Android المحفوظة قبل توقف العملية. */
    suspend fun recoverPendingTray()

    /** دفعة مسجَّلة بنجاح لفاتورة. */
    suspend fun paymentRecorded(paymentId: String, invoiceId: String, amountMinor: Long)

    /** انتهاء توليد الكروت؛ [partial] = اكتمل مع فشل بعض الكروت. */
    suspend fun generationCompleted(executionId: String, partial: Boolean, orderId: String? = null)

    /**
     * فشل نهائي لتوليد الكروت. [errorCode] رمز الخطأ (يُترجم إلى نص مفهوم، ولا يُعرض الرمز خاماً)،
     * و[rawDetail] نص تقني اختياري يُنقّى ويُخزَّن للتشخيص فقط.
     */
    suspend fun generationFailed(executionId: String, errorCode: String, orderId: String? = null, rawDetail: String? = null)

    /** فشل عملية معلّقة في الطابور نهائياً (فشل منطقي أو استنفاد المحاولات)؛ [errorCode] رمز الخطأ. */
    suspend fun queueCommandFailed(commandId: String, errorCode: String)
}
