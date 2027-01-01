package ps.mgtik.hotspot.domain.notification

import ps.mgtik.hotspot.domain.model.MgtikNotification

/**
 * NotificationMerge - دمج إشعارات Room (مصدر العرض المحلي) مع إشعارات Firestore (أجهزة أخرى) بالمعرّف (§4.2، §8).
 * القواعد:
 *  - المعرّف الواحد يظهر مرة واحدة؛ الحقول من النسخة الأحدث زمنياً (timestamp)، وعند التساوي المحلية.
 *  - isRead = قُرئ في أي المصدرين (القراءة لا تعود غير مقروءة بسبب تأخر مزامنة).
 *    استثناء: إن كان التكرار (repeatCount) في النسخة الفائزة أكبر منه في الأخرى فالحدث جديد وغير مقروء كما نُشر.
 *  - الترتيب تنازلي بالوقت ثم بالمعرّف لثبات الترتيب، والسقف [limit].
 */
object NotificationMerge {
    fun merge(
        local: List<MgtikNotification>,
        cloud: List<MgtikNotification>,
        limit: Int = NotificationRetention.MAX_EVENTS
    ): List<MgtikNotification> {
        val byId = LinkedHashMap<String, MgtikNotification>()
        for (c in cloud) byId[c.id] = c
        for (l in local) {
            val c = byId[l.id]
            byId[l.id] = if (c == null) l else pick(l, c)
        }
        return byId.values
            .sortedWith(compareByDescending<MgtikNotification> { it.timestamp }.thenBy { it.id })
            .take(limit)
    }

    private fun pick(local: MgtikNotification, cloud: MgtikNotification): MgtikNotification {
        val winner = if (cloud.timestamp > local.timestamp) cloud else local
        val loser = if (winner === cloud) local else cloud
        // حدث مكرَّر أحدث = غير مقروء بحق، فلا نرث "مقروء" من نسخة أقدم أقل تكراراً
        val isNewerOccurrence = winner.repeatCount > loser.repeatCount
        val read = if (isNewerOccurrence) winner.isRead else (local.isRead || cloud.isRead)
        return winner.copy(isRead = read)
    }
}
