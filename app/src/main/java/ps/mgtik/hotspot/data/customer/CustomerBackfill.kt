package ps.mgtik.hotspot.data.customer

import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.domain.repository.ISupportRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * CustomerBackfill - مسح خلفي يدوي/مستأنَف لتذاكر الدعم القديمة لبناء فهرس العملاء المحلي (بلا حقول سحابية جديدة).
 * كل صفحة قراءة واحدة من Firestore؛ لذلك يُشغَّل بطلب المستخدم وبحد صفحات لكل تشغيل، ويكمل من حيث توقف.
 */
@Singleton
class CustomerBackfill @Inject constructor(
    private val support: ISupportRepository,
    private val customers: CustomerRepository,
    private val prefs: AppPreferences
) {
    fun isDone(): Boolean = prefs.customerBackfillDone()

    /** إعادة المسح من البداية (مثلاً بعد تغيير رمز الدولة الافتراضي). */
    fun reset() = prefs.setCustomerBackfill(null, false)

    suspend fun runBatch(maxPages: Int = DEFAULT_MAX_PAGES): BackfillLoop.Outcome =
        BackfillLoop.run(
            startCursor = prefs.customerBackfillCursor(),
            pageSize = PAGE_SIZE,
            maxPages = maxPages,
            fetch = { cursor, size -> support.ticketsPage(cursor, size) },
            index = { customers.indexTickets(it) },
            saveProgress = { cursor, done -> prefs.setCustomerBackfill(cursor, done) }
        )

    companion object {
        const val PAGE_SIZE = 50
        const val DEFAULT_MAX_PAGES = 10
    }
}
