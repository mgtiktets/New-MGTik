package ps.mgtik.hotspot.domain.weblogin

import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** رموز أخطاء نسخ/استعادة صفحات Hotspot Web Login (فوق [DbErr] المشتركة). */
object WlErr {
    const val BAD_PATH = "WL_BAD_PATH"
    const val EMPTY = "WL_EMPTY"
    const val TOO_LARGE = "WL_TOO_LARGE"
    const val NO_LOGIN_PAGE = "WL_NO_LOGIN_PAGE"
    /** فشل التطبيق على الراوتر ثم أُعيدت الملفات الأصلية بنجاح. */
    const val ROLLED_BACK = "WL_ROLLED_BACK"
    /** فشل التطبيق وتعذّرت إعادة الملفات الأصلية كلها: النسخة الأمنية محفوظة لإعادتها يدوياً. */
    const val ROLLBACK_FAILED = "WL_ROLLBACK_FAILED"
}

/** مدخل من `/file print` على الراوتر (الاسم بمساره الكامل، نوعه، حجمه). */
data class RouterEntry(val name: String, val type: String, val size: Long?, val id: String = "") {
    val isDirectory: Boolean get() = type.equals("directory", true) || type.equals("disk", true)
}

data class WlFile(val path: String, val size: Long, val sha256: String)

/** وصف النسخة داخل الـZIP (manifest.txt). [routerDir] هو المسار الذي أُخذت منه وتعود إليه الاستعادة. */
data class WlManifest(val routerDir: String, val host: String, val createdAt: Long, val files: List<WlFile>) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

enum class WlKind { BACKUP, SAFETY, RESTORE }
enum class WlStatus { SUCCESS, FAILED, ROLLED_BACK }

/**
 * سطر في Timeline. [kind]=BACKUP/SAFETY: نسخة ZIP موجودة محلياً باسم [fileName]؛ RESTORE: عملية استعادة من ذلك الملف.
 * النسخ الفاشلة لا تُسجَّل هنا إطلاقاً (لا نسخة ناجحة بلا ملف سليم)؛ الاستعادة الفاشلة تُسجَّل مع سببها.
 */
data class WlTimelineEntry(
    val id: String, val at: Long, val kind: WlKind, val status: WlStatus, val routerDir: String,
    val fileName: String, val sizeBytes: Long, val fileCount: Int, val durationMs: Long, val detail: String? = null
)

/** مختار الملفات تحت مجلد من قائمة الراوتر. */
data class WlSelection(val dirFound: Boolean, val files: List<RouterEntry>, val directories: List<String>)

/** قواعد نقية (بلا Android): المسارات، اختيار الملفات، الـmanifest، بناء الـZIP والتحقق منه، وترميز الـTimeline. */
object WebLoginRules {
    const val DEFAULT_DIR = "hotspot"
    const val MANIFEST = "manifest.txt"
    const val FILES = "files/"
    const val MAX_FILES = 500
    const val MAX_FILE_BYTES = 16L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
    const val MAX_TIMELINE = 200
    private const val MAGIC = "MGTIK-WEBLOGIN"
    private const val VERSION = 1

    // ───────── المسارات ─────────

    private fun safeSegments(path: String, maxLen: Int): Boolean =
        path.isNotEmpty() && path.length <= maxLen && path.none { it.isISOControl() || it == '"' || it == '\\' } &&
            path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }

    /** مسار المجلد على الراوتر بلا «/» في الطرفين، أو null إن كان غير صالح (فارغ، «..»، أجزاء فارغة، محارف تحكم). */
    fun normalizeDir(raw: String): String? = raw.trim().trim('/').takeIf { safeSegments(it, 128) }

    /** مسار نسبي آمن داخل المجلد/الـZIP: لا يبدأ بـ«/» ولا «..». */
    fun isSafeRelative(path: String): Boolean = safeSegments(path, 240) && '\t' !in path

    /** مجلد التجهيز المؤقت على الراوتر أثناء الاستعادة (شقيق للمجلد الأصلي على نفس الوحدة). */
    fun stagingDir(dir: String): String = "$dir-mgtik-restore-tmp"

    /** مجلدات المسار الأب أولاً: "a/b/c.html" ← ["a", "a/b"] (بلا الملف نفسه). */
    fun parentDirs(path: String): List<String> {
        val parts = path.split('/')
        return (1 until parts.size).map { parts.take(it).joinToString("/") }
    }

    /** اسم ملف الـZIP: weblogin-<host>-<dir>-<yyyyMMdd>-<HHmmss>.zip بمحارف آمنة فقط. */
    fun zipName(host: String, dir: String, y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int, prefix: String = "weblogin"): String {
        fun token(s: String) = s.replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').take(24)
        val parts = listOf(prefix, token(host), token(dir)).filter { it.isNotEmpty() }
        return "%s-%04d%02d%02d-%02d%02d%02d.zip".format(java.util.Locale.US, parts.joinToString("-"), y, mo, d, h, mi, s)
    }

    /** أسماء ملفات الـZIP المحلية: اسم بسيط بلا فواصل مسار، بامتداد zip. */
    fun isSafeZipName(name: String): Boolean = name.endsWith(".zip") && name.length <= 120 && name.none { it == '/' || it == '\\' || it.isISOControl() } && !name.startsWith(".")

    // ───────── اختيار الملفات من قائمة الراوتر ─────────

    /**
     * يستخرج ملفات المجلد [dir] (كل ما اسمه يبدأ بـ«dir/» وليس مجلداً). المجلدات الفارغة لا تُنسخ. مسار غير آمن أو حجم مجهول ⇒ رفض كامل
     * (لا نسخة ناقصة بصمت).
     */
    fun select(dir: String, listing: List<RouterEntry>): WlSelection {
        val prefix = "$dir/"
        val under = listing.filter { it.name.startsWith(prefix) }
        val files = under.filter { !it.isDirectory }
        files.forEach {
            val rel = it.name.removePrefix(prefix)
            if (!isSafeRelative(rel)) throw DbBackupException(WlErr.BAD_PATH, "unsafe path on router: ${it.name}")
            if (it.size == null) throw DbBackupException(DbErr.VERIFY, "router reports no size for ${it.name}")
        }
        val found = under.isNotEmpty() || listing.any { it.name == dir && it.isDirectory }
        return WlSelection(found, files.sortedBy { it.name }, under.filter { it.isDirectory }.map { it.name.removePrefix(prefix) })
    }

    /** حدود الحجم والعدد قبل أي تنزيل. */
    fun checkLimits(files: List<RouterEntry>) {
        if (files.isEmpty()) throw DbBackupException(WlErr.EMPTY, "no files found in the folder")
        if (files.size > MAX_FILES) throw DbBackupException(WlErr.TOO_LARGE, "more than $MAX_FILES files")
        if (files.any { (it.size ?: 0) > MAX_FILE_BYTES }) throw DbBackupException(WlErr.TOO_LARGE, "a file is larger than ${MAX_FILE_BYTES / 1024 / 1024} MB")
        if (files.sumOf { it.size ?: 0L } > MAX_TOTAL_BYTES) throw DbBackupException(WlErr.TOO_LARGE, "total size exceeds ${MAX_TOTAL_BYTES / 1024 / 1024} MB")
    }

    /** مساحة محلية كافية: الملفات المؤقتة + الـZIP + هامش. */
    fun hasLocalRoom(free: Long, totalBytes: Long): Boolean = free >= totalBytes * 3 + 1024 * 1024

    // ───────── manifest ─────────

    fun encodeManifest(m: WlManifest): String = buildString {
        append(MAGIC).append('\t').append(VERSION).append('\n')
        append("dir\t").append(m.routerDir).append('\n')
        append("host\t").append(m.host.replace(Regex("[\\t\\r\\n]"), " ")).append('\n')
        append("created\t").append(m.createdAt).append('\n')
        m.files.forEach { append("file\t").append(it.size).append('\t').append(it.sha256).append('\t').append(it.path).append('\n') }
    }

    fun parseManifest(text: String): WlManifest {
        fun bad(why: String): Nothing = throw DbBackupException(DbErr.CORRUPT, "bad manifest: $why")
        val lines = text.split('\n').filter { it.isNotBlank() }
        val head = lines.firstOrNull()?.split('\t') ?: bad("empty")
        if (head.getOrNull(0) != MAGIC || head.getOrNull(1)?.toIntOrNull() != VERSION) bad("unsupported header")
        var dir: String? = null; var host = ""; var created: Long? = null
        val files = ArrayList<WlFile>()
        for (l in lines.drop(1)) {
            val p = l.split('\t')
            when (p[0]) {
                "dir" -> dir = p.getOrNull(1)
                "host" -> host = p.getOrNull(1).orEmpty()
                "created" -> created = p.getOrNull(1)?.toLongOrNull()
                "file" -> {
                    if (p.size != 4) bad("file line")
                    val size = p[1].toLongOrNull()?.takeIf { it >= 0 } ?: bad("file size")
                    if (!Regex("[0-9a-f]{64}").matches(p[2])) bad("file hash")
                    if (!isSafeRelative(p[3])) throw DbBackupException(WlErr.BAD_PATH, "unsafe path in backup: ${p[3]}")
                    files += WlFile(p[3], size, p[2])
                }
                else -> bad("unknown line")
            }
        }
        val d = dir?.let(::normalizeDir) ?: bad("dir")
        if (files.isEmpty()) throw DbBackupException(WlErr.EMPTY, "backup contains no files")
        if (files.map { it.path }.toSet().size != files.size) bad("duplicate paths")
        return WlManifest(d, host, created ?: bad("created"), files)
    }

    // ───────── ZIP ─────────

    fun sha256Hex(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** يكتب [dest] من ملفات [sourceRoot] (المسارات النسبية في [manifest]). المانيفست أول مدخل. */
    fun writeZip(dest: File, manifest: WlManifest, sourceRoot: File) {
        ZipOutputStream(dest.outputStream().buffered()).use { z ->
            z.putNextEntry(ZipEntry(MANIFEST)); z.write(encodeManifest(manifest).toByteArray(Charsets.UTF_8)); z.closeEntry()
            manifest.files.forEach { f ->
                z.putNextEntry(ZipEntry(FILES + f.path))
                File(sourceRoot, f.path).inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    /**
     * فحص كامل قبل الاعتماد/الاستعادة: ZIP سليم (CRC لكل مدخل)، لا مدخلات غريبة أو مسارات خطرة، المانيفست موجود ومطابق تماماً للمحتوى
     * (المسارات والأحجام وبصمات SHA-256)، حدود الحجم، ووجود صفحة HTML واحدة على الأقل (login.html تحديداً أو غيرها). يرمي [DbBackupException].
     */
    fun verifyZip(zip: File): WlManifest {
        if (!zip.isFile || zip.length() == 0L) throw DbBackupException(DbErr.NOT_FOUND, "backup file is missing or empty")
        try {
            ZipFile(zip).use { z ->
                val entries = z.entries().toList()
                if (entries.size > MAX_FILES + 1) throw DbBackupException(DbErr.CORRUPT, "too many entries")
                val mEntry = z.getEntry(MANIFEST) ?: throw DbBackupException(DbErr.CORRUPT, "manifest is missing")
                val manifestText = z.getInputStream(mEntry).use { readBounded(it, 1024 * 1024).toString(Charsets.UTF_8) }
                val manifest = parseManifest(manifestText)
                val expected = manifest.files.associateBy { it.path }
                val seen = HashSet<String>()
                var total = 0L
                for (e in entries) {
                    if (e.name == MANIFEST) continue
                    if (e.isDirectory) continue
                    if (!e.name.startsWith(FILES)) throw DbBackupException(DbErr.CORRUPT, "unexpected entry: ${e.name}")
                    val rel = e.name.removePrefix(FILES)
                    if (!isSafeRelative(rel)) throw DbBackupException(WlErr.BAD_PATH, "unsafe path in backup: ${e.name}")
                    val want = expected[rel] ?: throw DbBackupException(DbErr.CORRUPT, "entry not in manifest: $rel")
                    if (!seen.add(rel)) throw DbBackupException(DbErr.CORRUPT, "duplicate entry: $rel")
                    val md = MessageDigest.getInstance("SHA-256")
                    var size = 0L
                    z.getInputStream(e).use { i ->   // نهاية التيار تتحقق من CRC وترمي ZipException عند التلف
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = i.read(buf); if (n < 0) break
                            size += n; total += n
                            if (size > MAX_FILE_BYTES || total > MAX_TOTAL_BYTES) throw DbBackupException(WlErr.TOO_LARGE, "backup content is too large")
                            md.update(buf, 0, n)
                        }
                    }
                    if (size != want.size || md.digest().joinToString("") { "%02x".format(it) } != want.sha256)
                        throw DbBackupException(DbErr.CORRUPT, "content does not match manifest: $rel")
                }
                if (seen.size != expected.size) throw DbBackupException(DbErr.CORRUPT, "files missing from the archive")
                if (manifest.files.none { it.path.endsWith(".html", true) }) throw DbBackupException(WlErr.NO_LOGIN_PAGE, "no html page in the backup")
                return manifest
            }
        } catch (e: DbBackupException) { throw e }
        catch (e: ZipException) { throw DbBackupException(DbErr.CORRUPT, "invalid zip: ${e.message}", cause = e) }
        catch (e: IOException) { throw DbBackupException(DbErr.CORRUPT, "cannot read zip: ${e.message}", cause = e) }
    }

    private fun readBounded(i: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = i.read(buf); if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw DbBackupException(DbErr.CORRUPT, "manifest is too large")
        }
        return out.toByteArray()
    }

    // ───────── Timeline ─────────

    private fun clean(s: String?) = s.orEmpty().replace(Regex("[\\t\\r\\n]+"), " ").take(300)

    fun encodeTimeline(entries: List<WlTimelineEntry>): String = entries.joinToString("\n") { e ->
        listOf(e.id, e.at, e.kind.name, e.status.name, clean(e.routerDir), clean(e.fileName), e.sizeBytes, e.fileCount, e.durationMs, clean(e.detail)).joinToString("\t")
    }

    /** أسطر تالفة تُهمل (لا يُسقط ملف سجل مشوَّه الشاشة). الأحدث أولاً. */
    fun decodeTimeline(text: String): List<WlTimelineEntry> = text.split('\n').mapNotNull { l ->
        val p = l.split('\t')
        if (p.size < 10) return@mapNotNull null
        runCatching {
            WlTimelineEntry(p[0], p[1].toLong(), WlKind.valueOf(p[2]), WlStatus.valueOf(p[3]), p[4], p[5], p[6].toLong(), p[7].toInt(), p[8].toLong(), p[9].ifEmpty { null })
        }.getOrNull()
    }.sortedByDescending { it.at }

    /** إضافة سطر مع حد أقصى للأسطر (الأقدم يسقط). */
    fun append(list: List<WlTimelineEntry>, e: WlTimelineEntry): List<WlTimelineEntry> = (listOf(e) + list.filter { it.id != e.id }).sortedByDescending { it.at }.take(MAX_TIMELINE)
}
