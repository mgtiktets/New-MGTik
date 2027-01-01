package ps.mgtik.hotspot.domain.notification

import java.util.UUID

/**
 * NotificationIds - اشتقاق معرّف الإشعار (= معرّف مستند Firestore وصف Room).
 * حتمي حين يوجد [AppEvent.eventId] أو [AppEvent.dedupKey] فتكرار النشر لا يُنشئ سجلاً جديداً.
 * المعرّف صالح كاسم مستند Firestore (بلا "/" ولا ".." ولا فراغات) وأقل من 150 حرفاً.
 */
object NotificationIds {
    const val PREFIX_DEDUP = "DK-"
    const val PREFIX_RANDOM = "EVT-"
    private const val MAX_LEN = 140
    private val UNSAFE = Regex("[^A-Za-z0-9_-]")

    /** معرّف حتمي لمفتاح منع التكرار؛ مفاتيح تختلف بالأحرف غير الآمنة فقط تحصل على لاحقة بصمة تمنع التصادم. */
    fun fromDedupKey(dedupKey: String): String {
        val clean = UNSAFE.replace(dedupKey.trim(), "_")
        val needsHash = clean != dedupKey.trim() || clean.length > MAX_LEN - PREFIX_DEDUP.length - 9
        val base = clean.take(MAX_LEN - PREFIX_DEDUP.length - 9)
        return if (needsHash) "$PREFIX_DEDUP$base-${Integer.toHexString(dedupKey.trim().hashCode())}" else "$PREFIX_DEDUP$base"
    }

    /** نفس تنقية المعرّف الصريح (يحافظ على البادئات القديمة PAY-/GEN-/QCF- كما هي لأنها آمنة أصلاً). */
    fun fromExplicit(eventId: String): String {
        val trimmed = eventId.trim()
        val clean = UNSAFE.replace(trimmed, "_")
        return if (clean == trimmed && clean.length <= MAX_LEN) clean
        else clean.take(MAX_LEN - 9) + "-" + Integer.toHexString(trimmed.hashCode())
    }

    /** المعرّف النهائي للحدث. [random] قابل للحقن للاختبار. */
    fun resolve(event: AppEvent, random: () -> String = { UUID.randomUUID().toString().take(8) }): String {
        event.eventId?.takeIf { it.isNotBlank() }?.let { return fromExplicit(it) }
        event.dedupKey?.takeIf { it.isNotBlank() }?.let { return fromDedupKey(it) }
        return PREFIX_RANDOM + random()
    }
}
