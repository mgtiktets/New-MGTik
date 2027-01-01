package ps.mgtik.hotspot.domain.files

import java.io.InputStream
import java.util.zip.ZipInputStream

/** ملف أو مجلد على الراوتر كما يعيده `/file print`. [name] هو المسار الكامل (flash/x.backup). */
data class RouterFile(val id: String, val name: String, val type: String, val size: Long?, val timeSeconds: Long?) {
    val isDirectory get() = type == "directory" || type == "disk"
    val baseName get() = name.substringAfterLast('/')
    val parent get() = name.substringBeforeLast('/', "")
    val extension get() = baseName.substringAfterLast('.', "").lowercase()
}

enum class FileKind { FOLDER, BACKUP, SCRIPT, TEXT, LOG, CSV, JSON, ZIP, PACKAGE, DATABASE, WEB, UNKNOWN }

enum class FileSort { NAME, SIZE, DATE }

/** الوحدة التي يرتبط بها الملف حسب مساره ونوعه. */
enum class FileModule { BACKUP, USER_MANAGER, WEB_LOGIN, SUPPORT, DIAGNOSTICS }

data class LogSummary(val total: Int, val errors: Int, val warnings: Int, val repeated: List<Pair<String, Int>>)

enum class CleanupReason { TEMPORARY, OLD_BACKUP, DUPLICATE }

data class CleanupCandidate(val file: RouterFile, val reason: CleanupReason)

/** سبب رفض إجراء على مجلد. */
enum class FolderProblem { DISK, PROTECTED, INTO_ITSELF, TARGET_EXISTS, NO_PARENT, BAD_PATH, TOO_MANY }

/** محتوى مجلد بكل عمقه. [newestSeconds]: أحدث تاريخ داخله. */
data class FolderStats(val files: Int, val folders: Int, val bytes: Long, val largest: RouterFile?, val newestSeconds: Long?)

object FileRules {
    /** حد العناصر في نسخ مجلد: كل ملف تنزيل ثم رفع (hEX S خفيف). */
    const val MAX_FOLDER_ENTRIES = 300
    const val MAX_EDIT_BYTES = 256L * 1024
    const val MAX_VIEW_BYTES = 1024L * 1024
    private const val DAY = 86_400L

    fun kindOf(f: RouterFile): FileKind = if (f.isDirectory) FileKind.FOLDER else when (f.extension) {
        "backup" -> FileKind.BACKUP
        "rsc" -> FileKind.SCRIPT
        "txt", "conf", "cfg", "ini", "md", "xml" -> FileKind.TEXT
        "log" -> FileKind.LOG
        "csv", "tsv" -> FileKind.CSV
        "json" -> FileKind.JSON
        "zip" -> FileKind.ZIP
        "npk" -> FileKind.PACKAGE
        "umb", "db" -> FileKind.DATABASE
        "html", "htm", "css", "js" -> FileKind.WEB
        else -> FileKind.UNKNOWN
    }

    private val systemRoots = setOf("hotspot", "user-manager", "um5files", "skins", "pub")

    /** قد يلزم النظام: حزم، قواعد بيانات، صفحات الهوتسبوت، مجلدات النظام ووحدات التخزين. */
    fun isProtected(f: RouterFile): Boolean {
        val parts = f.name.lowercase().split('/')
        return kindOf(f) == FileKind.PACKAGE || kindOf(f) == FileKind.DATABASE || f.type == "disk" || f.name == "flash" ||
            parts.any { it in systemRoots || it.startsWith("um-before-migration") }
    }

    /** يحتاج مراجعة = غير معروف أو محمي. لا يعني أبداً أنه غير ضروري. */
    fun needsReview(f: RouterFile) = !f.isDirectory && kindOf(f) == FileKind.UNKNOWN

    fun isSafePath(path: String): Boolean =
        path.isNotBlank() && path.length <= 200 && !path.startsWith("/") && !path.endsWith("/") &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." } && path.none { it.isISOControl() || it == '"' || it == '\\' }

    fun isSafeName(name: String) = '/' !in name && isSafePath(name)

    fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"

    /** كل ما تحت المجلد [dir] بأي عمق. */
    fun treeOf(all: List<RouterFile>, dir: String) = all.filter { it.name.startsWith("$dir/") }

    fun folderStats(all: List<RouterFile>, dir: String): FolderStats {
        val (folders, files) = treeOf(all, dir).partition { it.isDirectory }
        return FolderStats(
            files.size, folders.size, files.sumOf { it.size ?: 0L }, files.maxByOrNull { it.size ?: 0L },
            (files + folders).mapNotNull { it.timeSeconds }.maxOrNull()
        )
    }

    /** يُسقط من التحديد ما هو داخل مجلد محدد أيضاً (المجلد يشمله). */
    fun topLevel(items: List<RouterFile>) = items.filter { f -> items.none { it.isDirectory && f.name.startsWith(it.name + "/") } }

    fun retarget(name: String, from: String, to: String) = to + name.removePrefix(from)

    /** حذف مجلد بمحتواه: لا وحدة تخزين، ولا مجلد فيه عنصر محمي. المجلد الفارغ يُحذف كأي عنصر. */
    fun deleteProblem(folder: RouterFile, all: List<RouterFile>): FolderProblem? {
        val tree = treeOf(all, folder.name)
        return when {
            folder.type == "disk" -> FolderProblem.DISK
            tree.isNotEmpty() && (tree + folder).any { isProtected(it) } -> FolderProblem.PROTECTED
            else -> null
        }
    }

    /** نسخ ([move] = false) أو نقل مجلد إلى المسار الكامل [target]. */
    fun transferProblem(folder: RouterFile, target: String, all: List<RouterFile>, move: Boolean): FolderProblem? {
        val tree = treeOf(all, folder.name)
        val parent = target.substringBeforeLast('/', "")
        return when {
            folder.type == "disk" -> FolderProblem.DISK
            move && (tree + folder).any { isProtected(it) } -> FolderProblem.PROTECTED
            target == folder.name || target.startsWith(folder.name + "/") -> FolderProblem.INTO_ITSELF
            all.any { it.name == target } -> FolderProblem.TARGET_EXISTS
            parent.isNotEmpty() && all.none { it.name == parent && it.isDirectory } -> FolderProblem.NO_PARENT
            !isSafePath(target) || tree.any { !isSafePath(it.name) || !isSafePath(retarget(it.name, folder.name, target)) } -> FolderProblem.BAD_PATH
            tree.size > MAX_FOLDER_ENTRIES -> FolderProblem.TOO_MANY
            else -> null
        }
    }

    fun childrenOf(all: List<RouterFile>, dir: String) = all.filter { it.parent == dir }

    fun sort(files: List<RouterFile>, by: FileSort): List<RouterFile> {
        val c: Comparator<RouterFile> = when (by) {
            FileSort.NAME -> compareBy { it.baseName.lowercase() }
            FileSort.SIZE -> compareByDescending { it.size ?: -1L }
            FileSort.DATE -> compareByDescending { it.timeSeconds ?: Long.MIN_VALUE }
        }
        return files.sortedWith(compareByDescending<RouterFile> { it.isDirectory }.then(c))
    }

    fun largest(all: List<RouterFile>, n: Int = 10) = all.filter { !it.isDirectory }.sortedByDescending { it.size ?: 0L }.take(n)

    fun recent(all: List<RouterFile>, n: Int = 5) =
        all.filter { !it.isDirectory && it.timeSeconds != null }.sortedByDescending { it.timeSeconds }.take(n)

    /** مجموعات قد تكون مكررة: الحجم نفسه. لا تصير «مؤكدة» إلا بتطابق البصمة. */
    fun sameSizeGroups(all: List<RouterFile>): List<List<RouterFile>> =
        all.filter { !it.isDirectory && (it.size ?: 0L) > 0 }.groupBy { it.size }.values.filter { it.size > 1 }.toList()

    /** [hashes]: المسار ← SHA-256 لما نُزّل فعلاً. */
    fun confirmedDuplicates(all: List<RouterFile>, hashes: Map<String, String>): List<List<RouterFile>> =
        all.filter { it.name in hashes }.groupBy { hashes[it.name] to it.size }.values.filter { it.size > 1 }.toList()

    /** أسماء متشابهة: المجلد والاسم والامتداد نفسه بعد إزالة الأرقام (مثل تاريخ النسخة). */
    fun similarNameGroups(all: List<RouterFile>): List<List<RouterFile>> =
        all.filter { !it.isDirectory }.groupBy { it.parent + "/" + it.baseName.lowercase().replace(Regex("[0-9]+"), "#") }
            .values.filter { it.size > 1 }.toList()

    /**
     * مرشحو التنظيف. لا محمي ولا غير معروف. المؤقت: أقدم من يوم. النسخ: أقدم من [backupDays] مع إبقاء أحدث [keepBackups].
     * المكرر المؤكد: كل النسخ عدا الأحدث. ملف بلا تاريخ لا يُعدّ قديماً.
     */
    fun cleanupCandidates(
        all: List<RouterFile>, nowSeconds: Long, hashes: Map<String, String> = emptyMap(), backupDays: Int = 30, keepBackups: Int = 3
    ): List<CleanupCandidate> {
        val files = all.filter { !it.isDirectory && !isProtected(it) }
        val out = LinkedHashMap<String, CleanupCandidate>()
        fun add(f: RouterFile, r: CleanupReason) { if (f.name !in out) out[f.name] = CleanupCandidate(f, r) }
        files.filter { (it.extension == "tmp" || it.baseName.startsWith("mgtik-tmp")) && it.timeSeconds != null && nowSeconds - it.timeSeconds > DAY }
            .forEach { add(it, CleanupReason.TEMPORARY) }
        listOf(FileKind.BACKUP, FileKind.SCRIPT).forEach { k ->
            files.filter { kindOf(it) == k }.sortedByDescending { it.timeSeconds ?: Long.MAX_VALUE }.drop(keepBackups)
                .filter { it.timeSeconds != null && nowSeconds - it.timeSeconds > backupDays * DAY }
                .forEach { add(it, CleanupReason.OLD_BACKUP) }
        }
        confirmedDuplicates(files.filter { kindOf(it) != FileKind.UNKNOWN }, hashes).forEach { g ->
            g.sortedByDescending { it.timeSeconds ?: Long.MIN_VALUE }.drop(1).forEach { add(it, CleanupReason.DUPLICATE) }
        }
        return out.values.toList()
    }

    fun moduleOf(f: RouterFile): FileModule? {
        val n = f.name.lowercase()
        return when {
            n.split('/').any { it == "hotspot" } -> FileModule.WEB_LOGIN
            kindOf(f) == FileKind.DATABASE || n.split('/').any { it == "user-manager" || it == "um5files" } -> FileModule.USER_MANAGER
            kindOf(f) == FileKind.BACKUP || kindOf(f) == FileKind.SCRIPT -> FileModule.BACKUP
            f.baseName.lowercase().startsWith("supout") -> FileModule.SUPPORT
            kindOf(f) == FileKind.LOG || f.baseName.lowercase().startsWith("autosupout") -> FileModule.DIAGNOSTICS
            else -> null
        }
    }

    /** أقدم من [days] بساعة الراوتر. القِدم لا يعني أن الملف غير ضروري. */
    fun oldFiles(all: List<RouterFile>, nowSeconds: Long, days: Int = 90) =
        all.filter { !it.isDirectory && it.timeSeconds != null && nowSeconds - it.timeSeconds > days * DAY }.sortedBy { it.timeSeconds }

    fun isLog(f: RouterFile) = kindOf(f) == FileKind.LOG || (f.extension == "txt" && "log" in f.baseName.lowercase())

    private val errorWords = Regex("\\b(error|critical|failed|failure)\\b", RegexOption.IGNORE_CASE)
    private val warningWords = Regex("\\b(warning|denied|timeout)\\b", RegexOption.IGNORE_CASE)

    fun isErrorLine(line: String) = errorWords.containsMatchIn(line)
    fun isWarningLine(line: String) = warningWords.containsMatchIn(line)

    /** عدّ الأخطاء والتحذيرات وأكثر الأسطر تكراراً (بعد توحيد الأرقام فيُهمل الوقت والعناوين). */
    fun analyzeLog(text: String): LogSummary {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        val repeated = lines.filter { isErrorLine(it) || isWarningLine(it) }
            .groupingBy { it.replace(Regex("[0-9]+"), "#").trim() }.eachCount()
            .entries.filter { it.value > 1 }.sortedByDescending { it.value }.take(5).map { it.key to it.value }
        return LogSummary(lines.size, lines.count { isErrorLine(it) }, lines.count { !isErrorLine(it) && isWarningLine(it) }, repeated)
    }

    fun looksBinary(bytes: ByteArray) = bytes.any { it == 0.toByte() }

    /**
     * فحص شكلي لملف .rsc: توازن الأقواس وعلامات التنصيص (يتجاهل التعليقات). لا يضمن نجاح التنفيذ.
     * @return رقم أول سطر فيه خلل أو null.
     */
    fun rscProblemLine(text: String): Int? {
        val stack = ArrayDeque<Pair<Char, Int>>()
        var line = 1; var inString = false; var stringLine = 0; var lineStart = true; var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') { line++; lineStart = true; i++; continue }
            if (inString) {
                if (c == '\\') { if (text.getOrNull(i + 1) == '\n') line++; i += 2; continue }
                if (c == '"') inString = false
            } else if (lineStart && c == '#') {
                while (i < text.length && text[i] != '\n') i++
                continue
            } else when (c) {
                '\\' -> { if (text.getOrNull(i + 1) == '\n') line++; i += 2; continue }
                '"' -> { inString = true; stringLine = line }
                '{', '[', '(' -> stack.addLast(c to line)
                '}', ']', ')' -> {
                    val open = stack.removeLastOrNull()?.first
                    if (open != when (c) { '}' -> '{'; ']' -> '['; else -> '(' }) return line
                }
            }
            if (!c.isWhitespace()) lineStart = false
            i++
        }
        return if (inString) stringLine else stack.firstOrNull()?.second
    }

    /** CSV بسيط يدعم التنصيص؛ حتى [maxRows] صفاً. */
    fun parseCsv(text: String, separator: Char = ',', maxRows: Int = 200): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endCell() { row.add(cell.toString()); cell.clear() }
        fun endRow() { endCell(); if (row.size > 1 || row[0].isNotEmpty()) rows.add(row); row = ArrayList() }
        while (i < text.length && rows.size < maxRows) {
            val c = text[i]
            if (quoted) {
                if (c == '"') { if (text.getOrNull(i + 1) == '"') { cell.append('"'); i++ } else quoted = false } else cell.append(c)
            } else when (c) {
                '"' -> quoted = true
                separator -> endCell()
                '\n' -> endRow()
                '\r' -> {}
                else -> cell.append(c)
            }
            i++
        }
        if (rows.size < maxRows && (cell.isNotEmpty() || row.isNotEmpty())) endRow()
        return rows
    }

    /** فهرس أرشيف ZIP (أسماء فقط، دون فك إلى القرص). */
    fun zipEntries(input: InputStream, max: Int = 500): List<String> {
        val out = ArrayList<String>()
        ZipInputStream(input).use { z ->
            while (out.size < max) out.add((z.nextEntry ?: break).name)
        }
        return out
    }
}
