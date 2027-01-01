package ps.mgtik.hotspot.discovery.vendor

import ps.mgtik.hotspot.discovery.core.Mac

data class ExternalVendor(val organization: String, val sourceName: String, val fetchedAtMillis: Long)

/**
 * مصدر خارجي معتمد (يُنفَّذ لاحقاً بموافقة صريحة). يتلقى **OUI فقط** (أول 6 خانات HEX) ولا شيء آخر عن الشبكة.
 * null = لا نتيجة. يرمي استثناءً عند فشل الشبكة.
 */
interface ExternalVendorSource {
    val name: String
    suspend fun query(oui: String): ExternalVendor?
}

/** كاش النتائج الخارجية (ذاكرة الآن؛ Room في مهمة التخزين). موجب وسالب. */
interface ExternalVendorCache {
    fun get(oui: String): CachedExternal?
    fun put(oui: String, value: CachedExternal)
}

data class CachedExternal(val vendor: ExternalVendor?, val cachedAtMillis: Long, val failureUntilMillis: Long = 0L)

class InMemoryExternalVendorCache : ExternalVendorCache {
    private val m = HashMap<String, CachedExternal>()
    @Synchronized override fun get(oui: String) = m[oui]
    @Synchronized override fun put(oui: String, value: CachedExternal) { m[oui] = value }
}

sealed interface ExternalOutcome {
    /** نتيجة بحث خارجي: ليست إثباتاً لهوية الجهاز ولا تعلو على IEEE. */
    data class Found(val vendor: ExternalVendor, val fromCache: Boolean) : ExternalOutcome
    data class NotFound(val fromCache: Boolean) : ExternalOutcome
    data class Failed(val reason: String) : ExternalOutcome
    /** تراجع بعد فشل سابق: لا طلب جديد قبل انقضاء فترة التهدئة. */
    data object BackingOff : ExternalOutcome
    data object Disabled : ExternalOutcome
    /** لا حاجة (النتيجة المحلية كافية أو العنوان لا يصلح للبحث). */
    data object NotNeeded : ExternalOutcome
}

data class VendorResolution(val local: VendorLookup, val external: ExternalOutcome)

/**
 * يحلّ الشركة بالترتيب: قاعدة IEEE المحلية أولاً (المرجع)، ثم المصدر الخارجي **فقط** إن غاب التخصيص محلياً،
 * وكان البحث الخارجي مفعّلاً بموافقة، وبكاش (لا يُعاد السؤال عن OUI نفسه) وتراجع بعد الفشل. تعذّر الإنترنت لا يوقف شيئاً.
 */
class VendorResolver(
    private val database: () -> OuiLookup,
    private val external: ExternalVendorSource?,
    private val cache: ExternalVendorCache = InMemoryExternalVendorCache(),
    private val externalEnabled: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
    private val positiveTtlMs: Long = 90L * DAY,
    private val negativeTtlMs: Long = 7L * DAY,
    private val failureBackoffMs: Long = 10L * 60_000L
) {
    suspend fun resolve(mac: String?): VendorResolution {
        val local = database().lookup(mac)
        val needsExternal = local is VendorLookup.NotAllocated || local is VendorLookup.SubBlockNotLoaded || local is VendorLookup.DatabaseEmpty
        if (!needsExternal) return VendorResolution(local, ExternalOutcome.NotNeeded)
        if (external == null || !externalEnabled()) return VendorResolution(local, ExternalOutcome.Disabled)
        val oui = Mac.hex(mac)!!.substring(0, 6)
        val now = clock()
        cache.get(oui)?.let { c ->
            if (c.failureUntilMillis > now) return VendorResolution(local, ExternalOutcome.BackingOff)
            val ttl = if (c.vendor != null) positiveTtlMs else negativeTtlMs
            if (c.failureUntilMillis == 0L && now - c.cachedAtMillis < ttl) {
                return VendorResolution(local, c.vendor?.let { ExternalOutcome.Found(it, true) } ?: ExternalOutcome.NotFound(true))
            }
        }
        return try {
            val v = external.query(oui)
            cache.put(oui, CachedExternal(v, now))
            VendorResolution(local, v?.let { ExternalOutcome.Found(it, false) } ?: ExternalOutcome.NotFound(false))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            cache.put(oui, CachedExternal(null, now, failureUntilMillis = now + failureBackoffMs))
            VendorResolution(local, ExternalOutcome.Failed(e.message ?: e::class.java.simpleName))
        }
    }

    private companion object { const val DAY = 24L * 60 * 60 * 1000 }
}

/**
 * مصدر خارجي: يرسل **OUI فقط** (3 بايتات، لا MAC كاملاً) إلى قاعدة بيانات عامة قابلة للتحديث، افتراضياً macvendors.com
 * (GET `/{oui}` يعيد اسم الشركة نصاً، 404 = لا نتيجة). لا مفتاح API، لكن له حدّ طلبات مجاني ⇒ الكاش والتراجع في [VendorResolver] إلزاميان.
 * لا يُستعمل إلا بموافقة المستخدم وحين تغيب النتيجة المحلية. النتيجة «غير موثّقة» ولا تُرفع إلى مؤكدة.
 */
class HttpExternalVendorSource(
    private val urlTemplate: String = "https://api.macvendors.com/{oui}",
    override val name: String = "macvendors.com",
    private val timeoutMs: Int = 8_000,
    private val clock: () -> Long = System::currentTimeMillis
) : ExternalVendorSource {
    override suspend fun query(oui: String): ExternalVendor? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(oui.matches(Regex("^[0-9A-Fa-f]{6}$"))) { "OUI must be exactly 6 hex digits" }
        val shown = oui.uppercase().chunked(2).joinToString(":")
        val c = java.net.URL(urlTemplate.replace("{oui}", shown)).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; c.setRequestProperty("User-Agent", "MGTik-OUI/1"); c.instanceFollowRedirects = false
        try {
            when (val code = c.responseCode) {
                200 -> c.inputStream.use { it.readNBytes(512) }.toString(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() && it.length < 200 && !it.startsWith("{") && !it.startsWith("<") }
                    ?.let { ExternalVendor(it, name, clock()) }
                404 -> null
                else -> throw java.io.IOException("HTTP $code")
            }
        } finally { c.disconnect() }
    }
}
