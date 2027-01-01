package ps.mgtik.hotspot.data.customer

import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.SupportTicket

/**
 * حلقة المسح الخلفي المرقَّم (منطق نقي بلا Android/Firebase، قابل للاختبار).
 * تقرأ صفحات بترتيب آخر نشاط، تفهرسها، وتحفظ المؤشر بعد كل صفحة ناجحة فيمكن الاستئناف عند الانقطاع.
 * الصفحة التالية تبدأ من مؤشر **شامل**؛ إن لم يتقدم المؤشر والصفحة ممتلئة تتوقف الحلقة (stalled) بدل أن تدور بلا نهاية.
 */
object BackfillLoop {
    data class Outcome(
        val pages: Int,
        val tickets: Int,
        val indexed: Int,
        val done: Boolean,
        val stalled: Boolean,
        val failed: Boolean
    )

    suspend fun run(
        startCursor: String?,
        pageSize: Int,
        maxPages: Int,
        fetch: suspend (cursor: String?, size: Int) -> AppResult<List<SupportTicket>>,
        index: suspend (List<SupportTicket>) -> Int,
        saveProgress: (cursor: String?, done: Boolean) -> Unit
    ): Outcome {
        require(pageSize > 1 && maxPages > 0)
        var cursor = startCursor
        var pages = 0; var total = 0; var indexed = 0
        while (pages < maxPages) {
            val page = when (val r = fetch(cursor, pageSize)) {
                is AppResult.Success -> r.data
                else -> return Outcome(pages, total, indexed, done = false, stalled = false, failed = true)
            }
            pages++; total += page.size
            if (page.isNotEmpty()) indexed += index(page)
            val last = page.lastOrNull()?.lastMessageAt?.takeIf { it.isNotEmpty() }
            if (page.size < pageSize || last == null) {
                saveProgress(cursor, true)
                return Outcome(pages, total, indexed, done = true, stalled = false, failed = false)
            }
            if (last == cursor) return Outcome(pages, total, indexed, done = false, stalled = true, failed = false)
            cursor = last
            saveProgress(cursor, false)
        }
        return Outcome(pages, total, indexed, done = false, stalled = false, failed = false)
    }
}
