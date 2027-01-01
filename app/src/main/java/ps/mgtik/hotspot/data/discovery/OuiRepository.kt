package ps.mgtik.hotspot.data.discovery

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.discovery.vendor.FileUpdate
import ps.mgtik.hotspot.discovery.vendor.HttpFetcher
import ps.mgtik.hotspot.discovery.vendor.OuiDatabase
import ps.mgtik.hotspot.discovery.vendor.OuiIndex
import ps.mgtik.hotspot.discovery.vendor.OuiLookup
import ps.mgtik.hotspot.discovery.vendor.OuiMeta
import ps.mgtik.hotspot.discovery.vendor.OuiRegistry
import ps.mgtik.hotspot.discovery.vendor.OuiStore
import ps.mgtik.hotspot.discovery.vendor.UpdateResult
import ps.mgtik.hotspot.discovery.vendor.UrlFetcher
import ps.mgtik.hotspot.discovery.vendor.VendorLookup
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

data class OuiStatus(val counts: Map<OuiRegistry, Int>, val meta: OuiMeta?) {
    val total: Int get() = counts.values.sum()
    val installed: Boolean get() = total > 0
}

/**
 * قاعدة IEEE المحلية على القرص (فهرس ثنائي مفتوح بالبحث الثنائي: لا تحميل للقاعدة في الذاكرة).
 *  - أول استعمال: يُبنى الفهرس من ملفات CSV في `assets/oui/` المضمَّنة (لقطة موثّقة في SOURCE.txt) دون إنترنت.
 *  - التحديث من IEEE دون تحديث التطبيق ([update]) أو استيراد ملف يدوي ([import])، بتحقق قبل الاستبدال وإبقاء القديم عند الفشل.
 *  - المصدر والتاريخ والبصمة في [OuiStatus.meta].
 */
@Singleton
class OuiRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private val store = OuiStore(File(context.filesDir, "oui"))
    private val lock = Mutex()
    @Volatile private var index: OuiIndex? = null
    private val empty = OuiDatabase.empty()

    private fun bundledCsvs(): Map<String, ByteArray> = OUI_ASSETS.mapNotNull { n ->
        try { n to context.assets.open("oui/$n").use { it.readBytes() } } catch (e: java.io.IOException) { null }
    }.toMap()

    private fun ensureLocked(): OuiLookup {
        index?.let { return it }
        val opened = store.open() ?: run {
            val csvs = bundledCsvs()
            if (csvs.isEmpty()) return empty
            val note = try { context.assets.open("oui/SOURCE.txt").use { String(it.readBytes(), Charsets.UTF_8) } } catch (e: java.io.IOException) { "bundled snapshot" }
            try { store.installBundled(csvs, note.lineSequence().firstOrNull().orEmpty().ifBlank { "bundled snapshot" }) } catch (e: Exception) { return empty }
            store.open()
        }
        index = opened
        return opened ?: empty
    }

    suspend fun lookupSource(): OuiLookup = index ?: withContext(Dispatchers.IO) { lock.withLock { ensureLocked() } }

    /** نسخة متزامنة لما حُمِّل (أو فارغة) لاستعمالها داخل [VendorResolver]؛ تُستدعى بعد [lookupSource]. */
    fun currentOrEmpty(): OuiLookup = index ?: empty

    /** بحث محلي بحت، بلا شبكة. */
    suspend fun lookup(mac: String?): VendorLookup = lookupSource().lookup(mac)

    suspend fun status(): OuiStatus = withContext(Dispatchers.IO) { lock.withLock { val l = ensureLocked(); OuiStatus(l.counts, store.meta()) } }

    /** تحديث من IEEE. لا يُرسَل أي شيء عن الشبكة/الأجهزة؛ مجرد تنزيل ملفات عامة. فشل الإنترنت لا يمسّ القاعدة الحالية. */
    suspend fun update(fetcher: HttpFetcher = UrlFetcher()): UpdateResult = withContext(Dispatchers.IO) {
        lock.withLock {
            val r = store.update(fetcher)
            if (r.rebuilt) { index?.close(); index = null }
            ensureLocked(); r
        }
    }

    suspend fun import(fileName: String, input: InputStream): Pair<FileUpdate, String?> = withContext(Dispatchers.IO) {
        if (fileName !in OUI_ASSETS) return@withContext FileUpdate.REJECTED to "unsupported file name"
        val bytes = try { input.use { it.readBytes() } } catch (e: java.io.IOException) { return@withContext FileUpdate.FAILED to "read failed" }
        lock.withLock { val r = store.importFile(fileName, bytes); if (r.first == FileUpdate.UPDATED) { index?.close(); index = null; ensureLocked() }; r }
    }

    companion object { val OUI_ASSETS = listOf("oui.csv", "mam.csv", "oui36.csv", "iab.csv") }
}
