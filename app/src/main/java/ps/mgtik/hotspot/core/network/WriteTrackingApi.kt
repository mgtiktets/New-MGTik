package ps.mgtik.hotspot.core.network

import kotlinx.serialization.json.JsonObject

/**
 * مغلِّف شفاف حول [RouterApi] يرصد أي أمر كتابة (add/set/setSingle/remove/action/command) ويستدعي [onWrite] مرة واحدة
 * لكل مسار كتابة مختلف، حتى لو فشلت لاحقاً (قد تكون طُبّقت جزئياً). يستعمله المصدر لإبطال كاش القراءات تلقائياً بدل
 * تتبّع كل دالة كتابة يدوياً (نسيان واحدة = بيانات قديمة تُعرض كحديثة).
 */
internal class WriteTrackingApi(
    private val delegate: RouterApi,
    private val onWrite: (path: String) -> Unit
) : RouterApi {
    private val notified = HashSet<String>()
    /** يُبلَّغ مرة لكل مسار كتابة مختلف (لا لكل أمر)، قبل التنفيذ، فيعرف المستمع أي موارد تأثرت. */
    private fun wrote(path: String) { if (notified.add(path)) onWrite(path) }

    override val kind: RouterConnectionType get() = delegate.kind
    override val port: Int get() = delegate.port
    override fun isUsable(): Boolean = delegate.isUsable()
    override fun close() = delegate.close()

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> =
        delegate.print(path, query, props)

    override val pagingSupport: PagingSupport get() = delegate.pagingSupport
    override suspend fun printPage(path: String, query: Map<String, String>, props: List<String>, request: PageRequest): RouterPage<JsonObject> =
        delegate.printPage(path, query, props, request)

    override suspend fun add(path: String, attrs: Map<String, Any?>) { wrote(path); delegate.add(path, attrs) }
    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) { wrote(path); delegate.set(path, ref, attrs) }
    override suspend fun setSingle(path: String, attrs: Map<String, Any?>) { wrote(path); delegate.setSingle(path, attrs) }
    override suspend fun raw(path: String, attrs: Map<String, String>, query: Map<String, String>) = delegate.raw(path, attrs, query)
    override suspend fun remove(path: String, ref: String): Boolean { wrote(path); return delegate.remove(path, ref) }
    override suspend fun action(path: String, action: String, ref: String?) { wrote(path); delegate.action(path, action, ref) }
    override suspend fun command(path: String, attrs: Map<String, Any?>) { wrote(path); delegate.command(path, attrs) }
    override suspend fun commandRows(path: String, attrs: Map<String, Any?>): List<JsonObject> { wrote(path); return delegate.commandRows(path, attrs) }
}
