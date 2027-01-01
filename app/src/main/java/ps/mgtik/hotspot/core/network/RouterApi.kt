package ps.mgtik.hotspot.core.network

import kotlinx.serialization.json.JsonObject

/**
 * رفض الراوتر لأمر بعينه (قيمة غير صالحة، عنصر مكرر، ...). يختلف عن [RouterApiException] الذي يمثل فشل
 * اتصال/مصادقة/خدمة. لا يُسقط الاتصال المخزَّن، ويحمل نص الراوتر كما وصل لتصنيفه عند المستدعي.
 */
class RouterCommandRejected(val routerMessage: String) : Exception(routerMessage)

/**
 * RouterApi - واجهة موحّدة لأوامر RouterOS بصيغة المسارات (مثل "/ip/hotspot/user")، منفصلة عن وسيلة النقل:
 * REST على RouterOS 7.1+، أو API الثنائي على RouterOS 6.x و7.x. طبقة البيانات لا تعرف أيهما يعمل.
 *
 * كل القيم المرجعة نصوص كما يعيدها RouterOS في الحالتين (مثل "cpu-load" = "3" و"running" = "true").
 */
interface RouterApi : AutoCloseable {
    val kind: RouterConnectionType
    /** المنفذ الفعلي المستعمل لهذا الاتصال. */
    val port: Int

    /** هل ما زال الاتصال صالحاً لإعادة الاستخدام؟ (المقبس المغلق لا يُعاد استعماله). */
    fun isUsable(): Boolean = true

    /** print: صفوف المسار (مسار مفرد مثل /system/resource يعيد صفاً واحداً). */
    suspend fun print(
        path: String,
        query: Map<String, String> = emptyMap(),
        props: List<String> = emptyList()
    ): List<JsonObject>

    /**
     * ما تدعمه وسيلة النقل من الترقيم الحقيقي (من الراوتر نفسه). [PagingSupport.NONE] في [BinaryRouterApi] و[RestRouterApi]:
     * `print` في RouterOS لا يوفّر offset ولا limit ولا cursor في API الثنائي ولا في REST (يوفّر `.proplist` ومرشحات المساواة فقط).
     */
    val pagingSupport: PagingSupport get() = PagingSupport.NONE

    /**
     * قراءة بحجم دفعة وحدّ نتائج وموضع استكمال. التنفيذ الافتراضي صادق: يقرأ الجدول **كاملاً** بقراءة واحدة ثم يقتطع الصفحة
     * ([PageMode.LOCAL_WINDOW]) و[RouterPage.transferredRows] يكشف ذلك. فكل استدعاء = قراءة كاملة؛ لا تستدعِه لكل صفحة،
     * وللتصفح المتتابع استعمل `RouterReadCoordinator.readPage` الذي يقرأ مرة ويقدّم الصفحات من لقطة محلية.
     * إلغاء القراءة = إلغاء الكوروتين (يقطع تبادل API فيُغلق المقبس ويُعاد الاتصال في الطلب التالي).
     */
    suspend fun printPage(
        path: String,
        query: Map<String, String> = emptyMap(),
        props: List<String> = emptyList(),
        request: PageRequest = PageRequest()
    ): RouterPage<JsonObject> {
        val all = print(path, query, props)
        val w = PageWindow.slice(all, request.offset, request.pageSize, request.maxRows)
        return RouterPage(w.items, w.nextOffset, all.size, PageMode.LOCAL_WINDOW)
    }

    /** add: إضافة عنصر. الرفض يرمي [RouterCommandRejected]. */
    suspend fun add(path: String, attrs: Map<String, Any?>)

    /** set: تعديل عنصر بالاسم أو بمعرّفه (.id يبدأ بـ *). */
    suspend fun set(path: String, ref: String, attrs: Map<String, Any?>)

    /**
     * set على مسار مفرد بلا عناصر (مثل /user-manager في RouterOS 7): تعديل إعداداته مباشرة دون .id.
     * REST: POST على `<path>/set`. API الثنائي: `<path>/set` بلا .id.
     */
    suspend fun setSingle(path: String, attrs: Map<String, Any?>) {
        throw UnsupportedOperationException("setSingle() is not supported by ${this::class.simpleName}")
    }

    /** remove: حذف عنصر بالاسم أو المعرّف. يعيد false إن لم يكن موجوداً أصلاً. */
    suspend fun remove(path: String, ref: String): Boolean

    /** أمر على المسار (مثل reset-counters على عنصر، أو reboot على /system بلا عنصر). */
    suspend fun action(path: String, action: String, ref: String? = null)

    /**
     * أمر قراءة بصيغة API الخام يعيد صفوفاً (مثل `/console/inspect` بـ `=request=child`)، للتدقيق والتشخيص، ولأوامر `monitor once` في وحدة Switching (قراءة فقط).
     * API الثنائي كاملاً، وREST لقائمة أوامر قراءة محددة فقط؛ غيرها يعرضه المستدعي «غير مختبر».
     */
    suspend fun raw(path: String, attrs: Map<String, String> = emptyMap(), query: Map<String, String> = emptyMap()): List<JsonObject> {
        throw UnsupportedOperationException("raw() is not supported by ${this::class.simpleName}")
    }

    /** ينفّذ أمراً كاملاً بخصائص (مثل create-and-activate-profile في UserMan v6): المسار هو المسار الكامل للأمر. */
    /** [command] مع الصفوف التي يعيدها الراوتر (ping، traceroute، monitor once). الافتراضي: تنفيذ بلا صفوف. */
    suspend fun commandRows(path: String, attrs: Map<String, Any?> = emptyMap()): List<JsonObject> {
        command(path, attrs)
        return emptyList()
    }

    suspend fun command(path: String, attrs: Map<String, Any?> = emptyMap()) {
        throw UnsupportedOperationException("command() is not supported by ${this::class.simpleName}")
    }
}

/** صف واحد من مسار مفرد (مثل /system/resource)؛ يرمي استثناءً مصنَّفاً إن جاء الرد فارغاً. */
suspend fun RouterApi.printSingle(path: String): JsonObject =
    print(path).firstOrNull() ?: throw RouterApiException(
        ps.mgtik.hotspot.core.result.ApiError.httpError(200, "Empty router response for $path")
    )
