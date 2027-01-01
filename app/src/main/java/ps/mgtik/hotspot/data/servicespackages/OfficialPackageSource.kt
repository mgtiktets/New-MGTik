package ps.mgtik.hotspot.data.servicespackages

import kotlinx.coroutines.ensureActive
import ps.mgtik.hotspot.domain.servicespackages.CatalogPackage
import ps.mgtik.hotspot.domain.servicespackages.CatalogRequest
import ps.mgtik.hotspot.domain.servicespackages.PackageCatalog
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.CRC32
import kotlin.coroutines.coroutineContext

/** فتح عنوان HTTPS؛ قابل للاستبدال في الاختبارات. */
fun interface UrlOpener {
    /** يعيد المحتوى وطوله (أو -1)؛ null = 404. */
    fun open(url: String): Pair<InputStream, Long>?
}

/** لا تُتبع إعادة توجيه إلا داخل mikrotik.com وعبر HTTPS. */
object HttpsMikrotikOpener : UrlOpener {
    override fun open(url: String): Pair<InputStream, Long>? {
        var current = URL(url)
        repeat(4) {
            val host = current.host.lowercase()
            if (current.protocol != "https" || !(host == "mikrotik.com" || host.endsWith(".mikrotik.com")))
                throw IOException("Refusing non-official URL: $current")
            val c = current.openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            val code = c.responseCode
            when {
                code == 200 -> return c.inputStream to c.contentLengthLong
                code == 404 -> return null
                code in 300..399 -> current = URL(current, c.getHeaderField("Location") ?: throw IOException("HTTP $code"))
                else -> throw IOException("HTTP $code")
            }
        }
        throw IOException("Too many redirects")
    }
}

/** أرشيف منزَّل. [checksumVerified] = طابق ملف .sha256 المنشور من MikroTik؛ false = لا ملف منشور. */
data class DownloadedArchive(val request: CatalogRequest, val file: File, val checksumVerified: Boolean, val packages: List<CatalogPackage>)

class ChecksumMismatch : IOException("SHA-256 mismatch")

class OfficialPackageSource(
    private val dir: File,
    private val opener: UrlOpener = HttpsMikrotikOpener,
    private val attempts: Int = 3,
    private val maxBytes: Long = 200L * 1024 * 1024
) {
    /** ينزّل الأرشيف أو يعيد استعمال نسخة سابقة طابقت البصمة المنشورة. */
    suspend fun fetch(request: CatalogRequest, progress: (Long, Long) -> Unit = { _, _ -> }): DownloadedArchive {
        dir.mkdirs()
        val expected = opener.open(request.checksumUrl)?.first?.use { it.readNBytesCompat(1024) }
            ?.let { Regex("[0-9a-fA-F]{64}").find(it.decodeToString())?.value?.lowercase() ?: throw IOException("Bad checksum file") }
        val target = File(dir, request.zipName)
        if (expected != null && target.isFile && sha256(target) == expected) return archive(request, target, true)

        var last: IOException? = null
        repeat(attempts) {
            val part = File(dir, "${request.zipName}.part")
            try {
                download(request.zipUrl, part, progress)
                if (expected != null && sha256(part) != expected) throw ChecksumMismatch()
                target.delete()
                if (!part.renameTo(target)) throw IOException("Cannot store download")
                return archive(request, target, expected != null)
            } catch (e: IOException) {
                last = e
            } finally {
                part.delete()
            }
        }
        throw last ?: IOException("Download failed")
    }

    private suspend fun download(url: String, to: File, progress: (Long, Long) -> Unit) {
        val (input, length) = opener.open(url) ?: throw IOException("Not found: $url")
        input.use { source ->
            to.outputStream().use { out ->
                val buffer = ByteArray(32 * 1024)
                var done = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = source.read(buffer)
                    if (n < 0) break
                    done += n
                    if (done > maxBytes) throw IOException("Download too large")
                    out.write(buffer, 0, n)
                    progress(done, length)
                }
                if (length >= 0 && done != length) throw IOException("Incomplete download: $done of $length")
            }
        }
    }

    private fun archive(request: CatalogRequest, file: File, verified: Boolean): DownloadedArchive {
        val packages = ZipFile(file).use { zip ->
            zip.entries().asSequence().filterNot { it.isDirectory }
                .mapNotNull { e -> PackageCatalog.packageName(e.name, request)?.let { CatalogPackage(it, e.name, e.size) } }
                .toList()
        }
        if (packages.isEmpty()) throw IOException("No compatible packages in archive")
        return DownloadedArchive(request, file, verified, packages)
    }

    /** يفك حزمة واحدة ويتحقق من الطول وCRC وترويسة NPK. */
    fun extract(archive: DownloadedArchive, pkg: CatalogPackage): File {
        require(PackageCatalog.packageName(pkg.fileName, archive.request) != null)
        val out = File(dir, pkg.fileName)
        ZipFile(archive.file).use { zip ->
            val entry = zip.getEntry(pkg.fileName) ?: throw IOException("Missing ${pkg.fileName}")
            zip.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
            val crc = CRC32()
            out.inputStream().use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) { val n = input.read(buffer); if (n < 0) break; crc.update(buffer, 0, n) }
            }
            if (out.length() != entry.size || crc.value != entry.crc) { out.delete(); throw IOException("Corrupt file ${pkg.fileName}") }
        }
        val magic = out.inputStream().use { it.readNBytesCompat(4) }
        if (!magic.contentEquals(NPK_MAGIC)) { out.delete(); throw IOException("Not an NPK package: ${pkg.fileName}") }
        return out
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** InputStream.readNBytes غير متاحة على minSdk 28. */
    private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
        val buffer = ByteArray(limit)
        var size = 0
        while (size < limit) { val n = read(buffer, size, limit - size); if (n < 0) break; size += n }
        return buffer.copyOf(size)
    }

    companion object {
        val NPK_MAGIC = byteArrayOf(0x1E, 0xF1.toByte(), 0xD0.toByte(), 0xBA.toByte())
    }
}
