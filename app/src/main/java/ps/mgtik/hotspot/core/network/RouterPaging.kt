package ps.mgtik.hotspot.core.network

/**
 * كيف قُدِّمت الصفحة:
 * - [LOCAL_WINDOW]: القراءة كلها نُزِّلت من الراوتر ثم اقتُطعت الصفحة في الذاكرة. هذا هو الوضع الوحيد المنفَّذ اليوم.
 * - [SERVER_CURSOR]: الراوتر نفسه يسلّم الصفحة التالية فقط. محجوز لوسيلة نقل تدعمه فعلاً؛ **لا تدعمه أي وسيلة نقل حالياً**
 *   (RouterOS API الثنائي وREST لا يوفّران offset ولا limit ولا cursor في `print`)، ولا يجوز لأي كود إعلانه دون إثبات على راوتر.
 */
enum class PageMode { LOCAL_WINDOW, SERVER_CURSOR }

/** ما تدعمه وسيلة النقل من الترقيم لمسار معيّن. [NONE] = لا ترقيم من الراوتر (الحالة في الوسيلتين اليوم). */
enum class PagingSupport { NONE, SERVER_CURSOR }

/**
 * طلب قراءة محدودة: [pageSize] حجم الدفعة، [maxRows] حد أقصى للنتائج الكلية (null = بلا حد)،
 * [offset] موضع الاستكمال (0 = البداية).
 */
data class PageRequest(val pageSize: Int = PageWindow.DEFAULT_PAGE_SIZE, val maxRows: Int? = null, val offset: Int = 0)

/**
 * صفحة من قراءة راوتر. [hasMore] = توجد بيانات بعدها، [nextOffset] موضع الاستكمال (null عند انتهاء البيانات).
 * [transferredRows] = عدد الصفوف التي نُقلت **فعلاً** من الراوتر لإنتاج هذه الصفحة (يكشف إن كان الترقيم حقيقياً:
 * في [PageMode.LOCAL_WINDOW] يساوي حجم الجدول كله لا حجم الصفحة).
 */
data class RouterPage<T>(
    val rows: List<T>,
    val nextOffset: Int?,
    val transferredRows: Int,
    val mode: PageMode
) {
    val hasMore: Boolean get() = nextOffset != null
}

/** اقتطاع نافذة من قائمة محلية (دالة نقية). */
object PageWindow {
    const val DEFAULT_PAGE_SIZE = 50
    const val MAX_PAGE_SIZE = 500

    class Window<T>(val items: List<T>, val nextOffset: Int?)

    /** [offset] خارج الحدود يُقيَّد؛ [maxRows] يقصّ القائمة قبل الاقتطاع. نهاية البيانات: [Window.nextOffset] = null. */
    fun <T> slice(all: List<T>, offset: Int, pageSize: Int, maxRows: Int? = null): Window<T> {
        val limit = maxRows?.coerceAtLeast(0)?.let { minOf(it, all.size) } ?: all.size
        val from = offset.coerceIn(0, limit)
        val to = minOf(from + pageSize.coerceIn(1, MAX_PAGE_SIZE), limit)
        return Window(all.subList(from, to), if (to < limit) to else null)
    }
}
