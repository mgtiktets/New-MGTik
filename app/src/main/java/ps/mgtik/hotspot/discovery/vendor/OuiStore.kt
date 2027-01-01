package ps.mgtik.hotspot.discovery.vendor

import java.io.File
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Properties

/** مصدر ملف: اسمه المحلي ورابطه (الروابط الافتراضية هي روابط IEEE الرسمية وقابلة للتغيير). */
data class OuiSourceSpec(val fileName: String, val url: String, val required: Boolean)

val IEEE_SOURCES = listOf(
    OuiSourceSpec("oui.csv", "https://standards-oui.ieee.org/oui/oui.csv", required = true),   // MA-L
    OuiSourceSpec("mam.csv", "https://standards-oui.ieee.org/oui28/mam.csv", required = false), // MA-M
    OuiSourceSpec("oui36.csv", "https://standards-oui.ieee.org/oui36/oui36.csv", required = false), // MA-S
    OuiSourceSpec("iab.csv", "https://standards-oui.ieee.org/iab/iab.csv", required = false)   // IAB
)

/** ما نعرفه عن القاعدة المثبَّتة: مصدرها وتاريخ كل ملف وإصدار الفهرس وبصمته. */
data class OuiMeta(
    val formatVersion: Int,
    val builtAtMillis: Long,
    /** SHA-256 لمحتوى الملفات المصغَّرة؛ يتغير عند تغيّر أي سجل (يعمل «إصداراً» للمحتوى). */
    val contentSha256: String,
    val origin: String,
    val files: Map<String, FileMeta>
) {
    data class FileMeta(val url: String?, val etag: String?, val lastModified: String?, val fetchedAtMillis: Long, val entries: Int, val note: String?)
    val totalEntries get() = files.values.sumOf { it.entries }
}

sealed interface FetchResult {
    data object NotModified : FetchResult
    data class Ok(val bytes: ByteArray, val etag: String?, val lastModified: String?) : FetchResult
    data class Failed(val reason: String) : FetchResult
}

interface HttpFetcher { fun fetch(url: String, etag: String?, lastModified: String?): FetchResult }

/** جلب HTTP بسيط (GET شرطي). لا يُرسل أي بيانات عن الشبكة أو الأجهزة؛ مجرد تنزيل ملف عام. */
class UrlFetcher(private val timeoutMs: Int = 30_000, private val maxBytes: Int = 40 * 1024 * 1024) : HttpFetcher {
    override fun fetch(url: String, etag: String?, lastModified: String?): FetchResult = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; c.requestMethod = "GET"; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "MGTik-OUI-Updater/1")
        etag?.let { c.setRequestProperty("If-None-Match", it) }; lastModified?.let { c.setRequestProperty("If-Modified-Since", it) }
        try {
            when (val code = c.responseCode) {
                304 -> FetchResult.NotModified
                200 -> {
                    val b = c.inputStream.use { it.readNBytes(maxBytes + 1) }
                    if (b.size > maxBytes) FetchResult.Failed("file too large") else FetchResult.Ok(b, c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
                }
                else -> FetchResult.Failed("HTTP $code")
            }
        } finally { c.disconnect() }
    } catch (e: java.io.IOException) { FetchResult.Failed(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")) }
}

enum class FileUpdate { UPDATED, NOT_MODIFIED, FAILED, REJECTED }
data class UpdateResult(val perFile: Map<String, Pair<FileUpdate, String?>>, val rebuilt: Boolean, val meta: OuiMeta?) {
    val anyUpdated get() = perFile.values.any { it.first == FileUpdate.UPDATED }
    val allFailed get() = perFile.isNotEmpty() && perFile.values.all { it.first == FileUpdate.FAILED }
}

/**
 * مخزن قاعدة الشركات على القرص: `src/` (ملفات csv) (نسخة مصغَّرة: Registry,Assignment,Org) + `oui.idx` + `oui.meta`.
 * التحديث يتحقق قبل الاستبدال (حد أدنى للسجلات، ورفض الانكماش > 10%)، ويحتفظ بالملف القديم عند الفشل، ويبني الفهرس ذرّياً.
 * تعذّر الإنترنت لا يمسّ القاعدة الحالية.
 */
class OuiStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis, private val minEntries: Map<String, Int> = mapOf("oui.csv" to 20_000)) {
    private val srcDir get() = File(dir, "src")
    val indexFile get() = File(dir, "oui.idx")
    private val metaFile get() = File(dir, "oui.meta")

    fun meta(): OuiMeta? {
        if (!metaFile.isFile) return null
        return try {
            val p = Properties().also { pr -> metaFile.reader(Charsets.UTF_8).use { pr.load(it) } }
            val names = p.getProperty("files", "").split(",").filter { it.isNotBlank() }
            OuiMeta(
                p.getProperty("formatVersion").toInt(), p.getProperty("builtAt").toLong(), p.getProperty("sha256"), p.getProperty("origin", ""),
                names.associateWith { n -> OuiMeta.FileMeta(p.getProperty("$n.url"), p.getProperty("$n.etag"), p.getProperty("$n.lastModified"), p.getProperty("$n.fetchedAt", "0").toLong(), p.getProperty("$n.entries", "0").toInt(), p.getProperty("$n.note")) }
            )
        } catch (e: Exception) { null }
    }

    private fun writeMeta(m: OuiMeta) {
        val p = Properties()
        p["formatVersion"] = m.formatVersion.toString(); p["builtAt"] = m.builtAtMillis.toString(); p["sha256"] = m.contentSha256; p["origin"] = m.origin
        p["files"] = m.files.keys.joinToString(",")
        for ((n, f) in m.files) {
            f.url?.let { p["$n.url"] = it }; f.etag?.let { p["$n.etag"] = it }; f.lastModified?.let { p["$n.lastModified"] = it }; f.note?.let { p["$n.note"] = it }
            p["$n.fetchedAt"] = f.fetchedAtMillis.toString(); p["$n.entries"] = f.entries.toString()
        }
        val tmp = File(dir, "oui.meta.tmp"); tmp.writer(Charsets.UTF_8).use { p.store(it, null) }
        metaFile.delete(); tmp.renameTo(metaFile)
    }

    /** يفتح الفهرس إن وُجد وسليماً، وإلا null (يُعامل كأنه غير مثبَّت). */
    fun open(): OuiIndex? = if (indexFile.isFile) try { OuiIndex.open(indexFile) } catch (e: java.io.IOException) { null } else null

    private fun minimalCsv(entries: List<OuiEntry>): String = buildString {
        for (e in entries.sortedBy { it.prefix }) { append(e.registry.label).append(',').append(e.prefix).append(",\"").append(e.organization.replace("\"", "\"\"")).append("\",\n") }
    }

    private fun readSrc(): Map<String, List<OuiEntry>> =
        srcDir.listFiles { f -> f.extension == "csv" }.orEmpty().associate { f -> f.name to f.reader(Charsets.UTF_8).use { IeeeCsv.parse(it).entries } }

    private fun rebuild(origin: String, newMeta: Map<String, OuiMeta.FileMeta>): OuiMeta {
        val all = readSrc()
        require(all.isNotEmpty()) { "no source files" }
        val md = MessageDigest.getInstance("SHA-256")
        for ((n, es) in all.toSortedMap()) { md.update(n.toByteArray()); md.update(minimalCsv(es).toByteArray()) }
        OuiIndex.build(all.values.flatten(), indexFile)
        val old = meta()?.files.orEmpty()
        val files = all.mapValues { (n, es) -> (newMeta[n] ?: old[n] ?: OuiMeta.FileMeta(null, null, null, clock(), es.size, null)).copy(entries = es.size) }
        val m = OuiMeta(1, clock(), md.digest().joinToString("") { "%02x".format(it) }, origin, files)
        writeMeta(m); return m
    }

    /** تثبيت أول من ملفات CSV مضمَّنة (assets) دون شبكة. [note] يوثّق أصلها وتاريخها صراحةً. */
    fun installBundled(csvs: Map<String, ByteArray>, note: String): OuiMeta {
        srcDir.mkdirs()
        val fm = HashMap<String, OuiMeta.FileMeta>()
        for ((name, bytes) in csvs) {
            val parsed = IeeeCsv.parse(StringReader(String(bytes, Charsets.UTF_8)))
            if (parsed.entries.isEmpty()) continue
            File(srcDir, name).writeText(minimalCsv(parsed.entries), Charsets.UTF_8)
            fm[name] = OuiMeta.FileMeta(null, null, null, clock(), parsed.entries.size, note)
        }
        return rebuild("bundled", fm)
    }

    /** يستورد ملفاً يدوياً (من منتقي ملفات). يرفض الفارغ والمنكمش كالتحديث. */
    fun importFile(name: String, bytes: ByteArray): Pair<FileUpdate, String?> = applyFile(name, bytes, null, null, null, "manual import").also { if (it.first == FileUpdate.UPDATED) rebuild("manual", emptyMap()) }

    private fun applyFile(name: String, bytes: ByteArray, url: String?, etag: String?, lm: String?, note: String?): Pair<FileUpdate, String?> {
        val parsed = IeeeCsv.parse(StringReader(String(bytes, Charsets.UTF_8)))
        val min = minEntries[name] ?: 1
        if (parsed.entries.size < min) return FileUpdate.REJECTED to "only ${parsed.entries.size} valid rows (min $min)"
        val prev = meta()?.files?.get(name)?.entries ?: 0
        if (prev > 0 && parsed.entries.size < prev * 0.9) return FileUpdate.REJECTED to "shrank from $prev to ${parsed.entries.size}"
        srcDir.mkdirs()
        File(srcDir, name).writeText(minimalCsv(parsed.entries), Charsets.UTF_8)
        pending[name] = OuiMeta.FileMeta(url, etag, lm, clock(), parsed.entries.size, note)
        return FileUpdate.UPDATED to null
    }
    private val pending = HashMap<String, OuiMeta.FileMeta>()

    fun update(fetcher: HttpFetcher, sources: List<OuiSourceSpec> = IEEE_SOURCES): UpdateResult {
        pending.clear()
        val res = LinkedHashMap<String, Pair<FileUpdate, String?>>()
        val old = meta()?.files.orEmpty()
        for (s in sources) {
            val o = old[s.fileName]
            res[s.fileName] = when (val r = fetcher.fetch(s.url, o?.etag, o?.lastModified)) {
                FetchResult.NotModified -> FileUpdate.NOT_MODIFIED to null
                is FetchResult.Failed -> FileUpdate.FAILED to r.reason
                is FetchResult.Ok -> applyFile(s.fileName, r.bytes, s.url, r.etag, r.lastModified, null)
            }
        }
        val needBuild = res.values.any { it.first == FileUpdate.UPDATED } || !indexFile.isFile
        val canBuild = srcDir.listFiles { f -> f.extension == "csv" }?.isNotEmpty() == true
        val m = if (needBuild && canBuild) rebuild("ieee", pending.toMap()) else meta()
        return UpdateResult(res, needBuild && canBuild, m)
    }
}
