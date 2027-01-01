package ps.mgtik.hotspot.data.weblogin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.long
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.data.dbbackup.DbOperationGuard
import ps.mgtik.hotspot.data.routerbackup.RouterBackupGuard
import ps.mgtik.hotspot.data.routerbackup.RouterBackupLog
import ps.mgtik.hotspot.data.routerbackup.RouterBackupService
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.dbbackup.FileTransferPort
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.routerbackup.RbOp
import ps.mgtik.hotspot.domain.routerbackup.RbOperation
import ps.mgtik.hotspot.domain.routerbackup.RbProgress
import ps.mgtik.hotspot.domain.routerbackup.RbResult
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupRules
import ps.mgtik.hotspot.domain.routerbackup.RouterStorageRules
import ps.mgtik.hotspot.domain.weblogin.*
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * نسخ واستعادة مجلد صفحات Hotspot Web Login على الراوتر (html-directory). نفس قناة الراوتر ونفس FTP المستعملين في نسخ الراوتر، ونفس
 * القفل الحصري [RouterBackupGuard]: لا تتزامن هذه العمليات مع أي نسخ/استعادة راوتر آخر، والطلب الثاني يُرفض فوراً بـ BUSY.
 *
 * النسخ: تنزيل كل ملف (حجم + SHA-256) ← إعادة قراءة الراوتر للتأكد أن شيئاً لم يتغير ← ZIP مؤقت يُفحص كاملاً ← نقل إلى مجلد التطبيق ← فحص ثانٍ
 * ← سطر Timeline. أي فشل يحذف المؤقت ولا يترك ZIP ولا سطراً ناجحاً.
 * الاستعادة: فحص ZIP ← نسخة أمان ZIP للمجلد الحالي (إلزامية إن وُجد) ← رفع كامل إلى مجلد مؤقت على الراوتر والتحقق من الأحجام (الأصل لم يُمَسّ)
 * ← حذف المؤقت ← الكتابة فوق الأصل ← تحقق ← وإن فشل شيء: إعادة الملفات الأصلية من نسخة الأمان. الاستعادة تضيف/تستبدل ملفات النسخة ولا تحذف
 * ما زاد على الراوتر.
 */
@Singleton
class WebLoginBackupService @Inject constructor(
    private val router: RouterBackupService,
    private val routerState: IRouterStateManager,
    private val transfer: FileTransferPort,
    private val guard: RouterBackupGuard,
    private val dbGuard: DbOperationGuard,
    private val log: RouterBackupLog,
    private val store: WebLoginStore,
    private val clock: DbClock
) {
    // ───────────── اكتشاف المجلد ─────────────

    /** مجلدات مقترحة: html-directory في ملفات Hotspot الشخصية + كل مجلد فيه login.html. القراءة فقط. */
    suspend fun detectDirs(): List<String> {
        val scanned = listing().filter { !it.isDirectory && it.name.endsWith("/login.html") }.map { it.name.removeSuffix("/login.html") }
        val profiles = try {
            router.op(RouterOpKind.STANDARD) { api -> api.print("/ip/hotspot/profile", props = listOf("html-directory")).mapNotNull { it.string("html-directory") } }
        } catch (e: DbBackupException) { emptyList() }
        return (profiles + scanned).mapNotNull(WebLoginRules::normalizeDir).distinct()
    }

    /** فحص نسخة محلية دون أي اتصال بالراوتر (لنافذة تأكيد الاستعادة). */
    suspend fun inspect(entry: WlTimelineEntry): WlManifest = withContext(Dispatchers.IO) { WebLoginRules.verifyZip(zipOf(entry)) }

    // ───────────── نسخ ─────────────

    suspend fun backup(dirRaw: String, progress: ((RbProgress) -> Unit)? = null): WlTimelineEntry {
        val dir = WebLoginRules.normalizeDir(dirRaw) ?: throw DbBackupException(WlErr.BAD_PATH, "invalid router folder path")
        requireNoDbOperation()
        return guarded(RbOp.WEBLOGIN_BACKUP, dir, progress) { p -> snapshot(dir, WlKind.BACKUP, RbOp.WEBLOGIN_BACKUP, p) }
    }

    /** ينسخ [dir] إلى ZIP محلي ويسجّله. يحذف كل مؤقت عند الفشل. يُستعمل للنسخ اليدوي ولنسخة الأمان قبل الاستعادة. */
    private suspend fun snapshot(dir: String, kind: WlKind, op: RbOp, p: (RbProgress) -> Unit): WlTimelineEntry {
        val started = clock.now()
        p(RbProgress(op, "prepare", label = dir))
        val sel = WebLoginRules.select(dir, listing())
        if (!sel.dirFound) throw DbBackupException(DbErr.NOT_FOUND, "folder '$dir' was not found on the router")
        WebLoginRules.checkLimits(sel.files)
        val total = sel.files.sumOf { it.size ?: 0L }
        if (!WebLoginRules.hasLocalRoom(store.freeBytes(), total)) throw DbBackupException(DbErr.NO_SPACE_LOCAL, "not enough free space on the phone")

        val work = store.newWorkDir(started)
        var finalZip: File? = null
        try {
            val src = File(work, "files").also { it.mkdirs() }
            val got = ArrayList<WlFile>()
            var done = 0L
            for (e in sel.files) {
                val rel = e.name.removePrefix("$dir/")
                val target = childOf(src, rel).also { it.parentFile?.mkdirs() }
                val sha = downloadOne(e, target) { d -> p(RbProgress(op, "download", done + d, total, e.name)) }
                done += e.size ?: 0L
                got += WlFile(rel, target.length(), sha)
            }
            // لا نعتمد النسخة إلا إذا بقي مجلد الراوتر على حاله طوال التنزيل (اكتمال النقل + عدم تغيّر المصدر)
            p(RbProgress(op, "verify", label = dir))
            val after = WebLoginRules.select(dir, listing()).files.associate { it.name to it.size }
            if (after != sel.files.associate { it.name to it.size }) throw DbBackupException(DbErr.VERIFY, "router files changed during the backup", retryable = true)

            val manifest = WlManifest(dir, routerState.status.value.config.host, started, got)
            p(RbProgress(op, "zip", label = dir))
            val tmpZip = File(work, "out.zip")
            withContext(Dispatchers.IO) {
                WebLoginRules.writeZip(tmpZip, manifest, src)
                if (WebLoginRules.verifyZip(tmpZip) != manifest) throw DbBackupException(DbErr.VERIFY, "archive does not match what was downloaded")
            }
            p(RbProgress(op, "save", label = dir))
            val name = freeZipName(dir, started, kind)
            val dest = store.zipFile(name)
            withContext(Dispatchers.IO) {
                finalZip = dest   // قبل النقل: أي نقل ناقص يُحذف في finally
                if (!tmpZip.renameTo(dest)) { tmpZip.copyTo(dest, overwrite = false); tmpZip.delete() }
                if (WebLoginRules.verifyZip(dest) != manifest) throw DbBackupException(DbErr.VERIFY, "saved archive failed verification")
            }
            val now = clock.now()
            val entry = WlTimelineEntry(newId(), now, kind, WlStatus.SUCCESS, dir, name, dest.length(), got.size, now - started)
            try { store.append(entry) } catch (e: IOException) { throw DbBackupException(DbErr.VERIFY, "cannot record the backup: ${e.message}", cause = e) }
            finalZip = null
            return entry
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { work.deleteRecursively(); finalZip?.delete() }
        }
    }

    private suspend fun downloadOne(e: RouterEntry, target: File, onBytes: (Long) -> Unit): String {
        var attempt = 0
        while (true) {
            attempt++
            val md = MessageDigest.getInstance("SHA-256")
            try {
                DigestOutputStream(FileOutputStream(target, false), md).use { out -> transfer.download(e.name, out, 0L, onBytes) }
                if (target.length() != e.size) throw DbBackupException(DbErr.VERIFY, "${e.name}: downloaded ${target.length()} bytes, router has ${e.size}", retryable = true)
                return md.digest().joinToString("") { "%02x".format(it) }
            } catch (ex: DbBackupException) {
                if (!ex.retryable || attempt >= MAX_ATTEMPTS) throw ex
            }
        }
    }

    // ───────────── استعادة ─────────────

    suspend fun restore(entry: WlTimelineEntry, confirmed: Boolean, progress: ((RbProgress) -> Unit)? = null): WlTimelineEntry {
        if (!confirmed) throw DbBackupException(DbErr.NEEDS_CONFIRM, "explicit confirmation is required")
        if (entry.kind == WlKind.RESTORE) throw DbBackupException(DbErr.NOT_FOUND, "this timeline row is not a backup copy")
        requireNoDbOperation()
        return guarded(RbOp.WEBLOGIN_RESTORE, entry.fileName, progress) { p ->
            val started = clock.now()
            try {
                val count = doRestore(entry, p)
                WlTimelineEntry(newId(), clock.now(), WlKind.RESTORE, WlStatus.SUCCESS, entry.routerDir, entry.fileName, entry.sizeBytes, count, clock.now() - started)
                    .also { record(it) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val code = (e as? DbBackupException)?.code
                val status = if (code == WlErr.ROLLED_BACK) WlStatus.ROLLED_BACK else WlStatus.FAILED
                record(WlTimelineEntry(newId(), clock.now(), WlKind.RESTORE, status, entry.routerDir, entry.fileName, entry.sizeBytes, entry.fileCount, clock.now() - started, "${code ?: "ERR"}: ${e.message}"))
                throw e
            }
        }
    }

    private fun record(e: WlTimelineEntry) { try { store.append(e) } catch (_: IOException) { /* السجل لا يُفشل العملية */ } }

    /** يعيد عدد الملفات المطبّقة. */
    private suspend fun doRestore(entry: WlTimelineEntry, p: (RbProgress) -> Unit): Int {
        val zip = zipOf(entry)
        p(RbProgress(RbOp.WEBLOGIN_RESTORE, "verify", label = entry.fileName))
        val manifest = withContext(Dispatchers.IO) { WebLoginRules.verifyZip(zip) }   // لا نلمس الراوتر قبل أن يثبت سلامة الملف
        val dir = manifest.routerDir
        val staging = WebLoginRules.stagingDir(dir)

        p(RbProgress(RbOp.WEBLOGIN_RESTORE, "prepare", label = dir))
        val listed = listing()
        if (dir.contains('/')) {
            val top = dir.substringBefore('/')
            if (listed.none { it.name == top }) throw DbBackupException(DbErr.NOT_FOUND, "storage '$top' is not available on the router")
        }
        val info = router.info()
        val free = RouterStorageRules.resolveUnit(dir, info.storage, rootSubfolderOk = true)?.freeBytes ?: info.freeBytes
        if (!RouterBackupRules.hasRoomFor(free, manifest.totalBytes + MARGIN_BYTES)) throw DbBackupException(DbErr.NO_SPACE_ROUTER, "router free space $free is not enough")

        // نسخة الأمان: إلزامية متى وُجد شيء يُستبدل؛ فشلها يلغي العملية قبل أي تغيير
        val before = WebLoginRules.select(dir, listed)
        val existing = before.files.associate { it.name.removePrefix("$dir/") to (it.size ?: 0L) }
        var safety: WlTimelineEntry? = null
        if (existing.isNotEmpty()) {
            p(RbProgress(RbOp.WEBLOGIN_RESTORE, "safety", label = dir))
            safety = try { snapshot(dir, WlKind.SAFETY, RbOp.WEBLOGIN_RESTORE, p) }
            catch (e: DbBackupException) { throw DbBackupException(DbErr.SAFETY_FAILED, "safety backup failed, restore cancelled: ${e.message}", e.retryable, e) }
        }

        // رفع تجريبي كامل إلى مجلد مؤقت: يثبت أن الراوتر يقبل كل الملفات بأحجامها قبل المساس بالأصل
        removeTree(staging)
        try {
            uploadAll(zip, manifest, staging, "upload", p)
            verifySizes(staging, manifest)
        } finally { withContext(NonCancellable) { try { removeTree(staging) } catch (_: Exception) { } } }

        // التطبيق على المجلد الأصلي؛ أي فشل يعيد الأصل
        val touched = ArrayList<String>()
        try {
            uploadAll(zip, manifest, dir, "restore", p, touched)
            verifySizes(dir, manifest)
        } catch (e: Exception) {
            val rolled = withContext(NonCancellable) { rollback(dir, touched, existing, safety) }
            if (e is CancellationException) throw e
            throw DbBackupException(
                if (rolled) WlErr.ROLLED_BACK else WlErr.ROLLBACK_FAILED,
                if (rolled) "restore failed and the original files were put back: ${e.message}"
                else "restore failed and the original files could not be fully put back (safety copy: ${safety?.fileName}): ${e.message}",
                (e as? DbBackupException)?.retryable ?: false, e
            )
        }
        return manifest.files.size
    }

    private suspend fun uploadAll(zip: File, manifest: WlManifest, base: String, stage: String, p: (RbProgress) -> Unit, touched: MutableList<String>? = null) {
        val known = listing().map { it.name }.toSet()
        // مجلدات ناقصة فقط، الأب أولاً. المقطع الأول (وحدة تخزين/جذر) تحققنا من وجوده ولا ننشئه
        val dirs = (listOf(base) + manifest.files.flatMap { WebLoginRules.parentDirs("$base/${it.path}") }).distinct()
            .filter { (it.contains('/') || it == base) && it !in known }.sortedBy { it.length }
        dirs.forEach { transfer.makeDirectory(it) }
        val total = manifest.totalBytes
        var done = 0L
        for (f in manifest.files) {
            touched?.add(f.path)
            uploadEntry(zip, FILES_PREFIX + f.path, "$base/${f.path}") { d -> p(RbProgress(RbOp.WEBLOGIN_RESTORE, stage, done + d, total, f.path)) }
            done += f.size
        }
    }

    private suspend fun uploadEntry(zip: File, entryName: String, target: String, onBytes: (Long) -> Unit) {
        var attempt = 0
        while (true) {
            attempt++
            try {
                ZipFile(zip).use { z ->
                    val e = z.getEntry(entryName) ?: throw DbBackupException(DbErr.CORRUPT, "entry missing in archive: $entryName")
                    z.getInputStream(e).use { transfer.upload(target, it, onBytes) }
                }
                return
            } catch (ex: DbBackupException) {
                if (!ex.retryable || attempt >= MAX_ATTEMPTS) throw ex
            }
        }
    }

    /** كل ملف النسخة موجود تحت [base] بالحجم نفسه. */
    private suspend fun verifySizes(base: String, manifest: WlManifest) {
        val now = listing().filter { !it.isDirectory }.associate { it.name to it.size }
        manifest.files.forEach { f ->
            val got = now["$base/${f.path}"]
            if (got != f.size) throw DbBackupException(DbErr.VERIFY, "$base/${f.path}: router has ${got ?: "nothing"}, expected ${f.size} bytes", retryable = true)
        }
    }

    /**
     * إعادة الحال السابقة للملفات التي لُمست: ما كان موجوداً يُعاد من نسخة الأمان، وما أنشأته الاستعادة يُحذف. true = تحقق بقراءة ثانية
     * أن كل ملف عاد كما كان (الحجم). لا استثناءات: الفشل يعني false.
     */
    private suspend fun rollback(dir: String, touched: List<String>, existing: Map<String, Long>, safety: WlTimelineEntry?): Boolean = try {
        val safetyZip = safety?.let { zipOf(it) }
        for (path in touched) {
            if (path in existing) {
                val z = safetyZip ?: return false
                uploadEntry(z, FILES_PREFIX + path, "$dir/$path") { }
            } else {
                val ent = listing().firstOrNull { it.name == "$dir/$path" }
                if (ent != null) router.op(RouterOpKind.STANDARD) { api -> api.remove("/file", ent.id.ifEmpty { ent.name }) }
            }
        }
        val now = listing().filter { !it.isDirectory }.associate { it.name to it.size }
        touched.all { path -> if (path in existing) now["$dir/$path"] == existing[path] else "$dir/$path" !in now }
    } catch (e: Exception) { false }

    /** يحذف ملفات [root] ثم مجلداته من الأعمق؛ لا شيء إن لم يوجد. */
    private suspend fun removeTree(root: String) {
        val all = listing().filter { it.name == root || it.name.startsWith("$root/") }
        if (all.isEmpty()) return
        val ordered = all.sortedWith(compareBy<RouterEntry>({ it.isDirectory }).thenByDescending { it.name.length })
        router.op(RouterOpKind.STANDARD) { api -> ordered.forEach { e -> try { api.remove("/file", e.id.ifEmpty { e.name }) } catch (ex: CancellationException) { throw ex } catch (_: Exception) { } } }
    }

    // ───────────── داخلي ─────────────

    private suspend fun listing(): List<RouterEntry> = router.op(RouterOpKind.STANDARD) { api ->
        api.print("/file", props = listOf(".id", "name", "type", "size")).mapNotNull { r ->
            val name = r.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RouterEntry(name, r.string("type").orEmpty(), r.long("size"), r.string(".id").orEmpty())
        }
    }

    private fun zipOf(e: WlTimelineEntry): File = try { store.zipFile(e.fileName) } catch (_: IllegalArgumentException) { throw DbBackupException(DbErr.NOT_FOUND, "backup file name is invalid") }

    private fun childOf(root: File, rel: String): File {
        val f = File(root, rel)
        if (!f.canonicalPath.startsWith(root.canonicalPath + File.separator)) throw DbBackupException(WlErr.BAD_PATH, "unsafe path: $rel")
        return f
    }

    private fun requireNoDbOperation() {
        if (dbGuard.active.value != null) throw DbBackupException(DbErr.BUSY, "a User Manager database operation is running", retryable = true)
    }

    private fun newId(): String = "wl_" + clock.now() + "_" + UUID.randomUUID().toString().take(6)

    private fun freeZipName(dir: String, at: Long, kind: WlKind): String {
        val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        val prefix = if (kind == WlKind.SAFETY) "weblogin-safety" else "weblogin"
        val base = WebLoginRules.zipName(routerState.status.value.config.host, dir, t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second, prefix)
        var n = base; var i = 2
        while (store.exists(n)) { n = base.removeSuffix(".zip") + "-$i.zip"; i++ }
        return n
    }

    /** قفل حصري + سجل العملية في سجل نسخ الراوتر (نجاح/فشل ومدة). BUSY لا يُسجَّل (لم تبدأ عملية). */
    private suspend fun <T> guarded(op: RbOp, label: String?, progress: ((RbProgress) -> Unit)?, body: suspend ((RbProgress) -> Unit) -> T): T {
        val started = clock.now()
        fun rec(ok: Boolean, err: String?) = log.record(RbOperation(started, op, label, if (ok) RbResult.SUCCESS else RbResult.FAILED, clock.now() - started, err))
        return try {
            val r = guard.exclusive(op) { sink -> body { sink(it); progress?.invoke(it) } }
            rec(true, null); r
        } catch (e: CancellationException) { rec(false, "cancelled"); throw e }
        catch (e: DbBackupException) { if (e.code != DbErr.BUSY) rec(false, "${e.code}: ${e.message}"); throw e }
        catch (e: Exception) { rec(false, e.message); throw DbBackupException(DbErr.ROUTER, e.message ?: e::class.java.simpleName, cause = e) }
    }

    private companion object {
        const val FILES_PREFIX = WebLoginRules.FILES
        const val MAX_ATTEMPTS = 3
        const val MARGIN_BYTES = 1024L * 1024
    }
}
