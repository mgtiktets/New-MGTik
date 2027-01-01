package ps.mgtik.hotspot.data.routerbackup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.long
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.dbbackup.DbOperationGuard
import ps.mgtik.hotspot.data.userman.UmUnits
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.dbbackup.FileTransferPort
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.routerbackup.*
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** قفل عمليات نسخ الراوتر: عملية واحدة في كل لحظة (الطلب الثاني يُرفض فوراً بـ BUSY). مستقل عن قفل User Manager. */
@Singleton
class RouterBackupGuard @Inject constructor() {
    private val mutex = Mutex()
    private val _active = MutableStateFlow<RbProgress?>(null)
    val active: StateFlow<RbProgress?> = _active.asStateFlow()

    suspend fun <T> exclusive(op: RbOp, block: suspend ((RbProgress) -> Unit) -> T): T {
        if (!mutex.tryLock()) throw DbBackupException(DbErr.BUSY, "another router backup operation is running: ${_active.value?.op}", retryable = true)
        try {
            _active.value = RbProgress(op, "start")
            return block { _active.value = it }
        } finally {
            _active.value = null
            mutex.unlock()
        }
    }
}

sealed interface UploadResult {
    data class Uploaded(val file: RouterBackupFile) : UploadResult
    data class NeedsOverwrite(val name: String) : UploadResult
}

data class DownloadResult(val sizeBytes: Long, val sha256: String)

/** `submitted` = الأمر وصل أو يُرجَّح وصوله لكن الاتصال انقطع (إعادة تشغيل متوقعة بعد load): النتيجة النهائية غير مؤكدة. */
data class RestoreResult(val safetyBackup: String, val connectionLost: Boolean)

/**
 * نسخ إعدادات الراوتر (.backup/.rsc) فوق اتصال RouterOS الحالي ([RouterConnectionManager]) دون أي اتصال بديل.
 * التنزيل/الرفع عبر نفس منفذ FTP المستعمل لنسخ User Manager (API الراوتر لا ينقل ملفات).
 * قواعد ثابتة: لا كتابة فوق ملف قائم دون تأكيد، لا نجاح دون قراءة ثانية تثبت وجود الملف بحجمه، لا استعادة دون نسخة أمان ناجحة،
 * ولا حذف لما ليس .backup/.rsc (ملفات .umb وغيرها خارج نطاق هذه الوحدة).
 */
@Singleton
class RouterBackupService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val conn: RouterConnectionManager,
    private val routerState: IRouterStateManager,
    private val transfer: FileTransferPort,
    private val guard: RouterBackupGuard,
    private val dbGuard: DbOperationGuard,
    private val log: RouterBackupLog,
    private val clock: DbClock,
    private val opsLog: ps.mgtik.hotspot.data.files.FileOpsLog
) {
    // ───────────── قراءة ─────────────

    suspend fun info(): RouterBackupInfo = op(RouterOpKind.STANDARD) { api -> readInfo(api) }

    suspend fun list(): List<RouterBackupFile> = op(RouterOpKind.STANDARD) { api -> readFiles(api) }

    // ───────────── إنشاء ─────────────

    /** `/system backup save`. [name] = اسم أساسي اختياري؛ إن وُجد ملف بالاسم نفسه يُرفض (NAME_EXISTS) ولا يُستبدل. */
    suspend fun createBackup(name: String?, password: String?, directory: String = "", progress: ((RbProgress) -> Unit)? = null, rootSubfolderOk: Boolean = false): RouterBackupFile =
        create(RbOp.BACKUP, RouterFileKind.BINARY, name, "backup", directory, progress, rootSubfolderOk) { api, base, _ ->
            api.command("/system/backup/save", RouterBackupRules.backupArgs(base, password))
        }

    /** `/export` بصيغة تناسب الإصدار (v6/v7). */
    suspend fun exportConfig(name: String?, includeSensitive: Boolean, directory: String = "", progress: ((RbProgress) -> Unit)? = null, rootSubfolderOk: Boolean = false): RouterBackupFile =
        create(RbOp.EXPORT, RouterFileKind.SCRIPT, name, "config", directory, progress, rootSubfolderOk) { api, base, info ->
            api.command("/export", RouterBackupRules.exportArgs(base, includeSensitive, info.major))
        }

    private suspend fun create(
        op: RbOp, kind: RouterFileKind, name: String?, prefix: String, directory: String, progress: ((RbProgress) -> Unit)?, rootSubfolderOk: Boolean,
        command: suspend (RouterApi, String, RouterBackupInfo) -> Unit
    ): RouterBackupFile = guarded(op, null, progress) { p ->
        p(RbProgress(op, "prepare"))
        val (info, existing) = this.op(RouterOpKind.STANDARD) { api -> readInfo(api) to readFiles(api) }
        val estimate = maxOf(existing.maxOfOrNull { it.sizeBytes ?: 0L } ?: 0L, MIN_FREE_BYTES)
        // قراءة طازجة: وحدة USB قد تكون أُزيلت منذ فتح النافذة
        val unit = RouterStorageRules.resolveUnit(directory, info.storage, rootSubfolderOk)
        if (directory.isNotEmpty() && unit == null) throw DbBackupException(DbErr.NOT_FOUND, "storage '$directory' is not available on the router")
        val free = if (unit != null) unit.freeBytes else info.freeBytes
        if (!RouterBackupRules.hasRoomFor(free, estimate)) throw DbBackupException(DbErr.NO_SPACE_ROUTER, "router free space $free < $estimate")
        val taken = existing.map { RouterBackupRules.baseName(it.name) }
        val base = if (name.isNullOrBlank()) {
            val t = Instant.ofEpochMilli(clock.now()).atZone(ZoneId.systemDefault())
            RouterBackupRules.unique(RouterBackupRules.autoName(prefix, routerState.status.value.config.host, t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second), taken)
        } else {
            val b = RouterBackupRules.sanitize(name)
            val target = RouterStorageRules.join(directory, b)
            if (existing.any { it.kind == kind && it.name.substringBeforeLast('.').equals(target, ignoreCase = true) }) throw DbBackupException(DbErr.NAME_EXISTS, "$b.${kind.extension} already exists")
            b
        }
        val path = RouterStorageRules.join(directory, base)
        p(RbProgress(op, "run", label = "$path.${kind.extension}"))
        this.op(RouterOpKind.BULK) { api -> command(api, path, info) }
        p(RbProgress(op, "verify", label = "$path.${kind.extension}"))
        awaitFile("$path.${kind.extension}", p, op)
    }

    /** ينتظر ظهور الملف بحجم > 0 ثابت في قراءتين متتاليتين (الكتابة على فلاش بطيء قد تتأخر عن رد الأمر). */
    private suspend fun awaitFile(fileName: String, p: (RbProgress) -> Unit, op: RbOp): RouterBackupFile {
        var last: Long? = null
        repeat(VERIFY_POLLS) {
            val f = list().firstOrNull { it.name.equals(fileName, ignoreCase = true) }
            val size = f?.sizeBytes
            if (f != null && size != null && size > 0 && size == last) return f
            last = size
            p(RbProgress(op, "verify", label = fileName))
            delay(VERIFY_DELAY_MS)
        }
        throw DbBackupException(DbErr.VERIFY, "$fileName not found with a stable non-zero size after the command", retryable = true)
    }

    // ───────────── تنزيل (الراوتر ← الهاتف) ─────────────

    suspend fun download(file: RouterBackupFile, sink: OutputStream, progress: ((RbProgress) -> Unit)? = null): DownloadResult =
        guarded(RbOp.DOWNLOAD, file.name, progress) { p ->
            val current = list().firstOrNull { it.name == file.name } ?: throw DbBackupException(DbErr.NOT_FOUND, "${file.name} is no longer on the router")
            val size = current.sizeBytes?.takeIf { it > 0 } ?: throw DbBackupException(DbErr.VERIFY, "router reports no size for ${file.name}")
            val temp = File(context.cacheDir, "rb_dl_${clock.now()}.tmp")
            try {
                var attempt = 0
                while (temp.length() < size) {
                    attempt++
                    try {
                        FileOutputStream(temp, true).use { out ->
                            val offset = temp.length()
                            transfer.download(current.name, out, offset) { d -> p(RbProgress(RbOp.DOWNLOAD, "download", d, size, current.name)) }
                        }
                    } catch (e: DbBackupException) {
                        if (!e.retryable || attempt >= MAX_TRANSFER_ATTEMPTS) throw e
                    }
                    if (temp.length() < size && attempt >= MAX_TRANSFER_ATTEMPTS) throw DbBackupException(DbErr.TRANSFER, "download incomplete: ${temp.length()} of $size bytes", retryable = true)
                }
                if (temp.length() != size) throw DbBackupException(DbErr.VERIFY, "downloaded ${temp.length()} bytes, router has $size")
                p(RbProgress(RbOp.DOWNLOAD, "save", 0, size, current.name))
                val md = MessageDigest.getInstance("SHA-256")
                withContext(Dispatchers.IO) {
                    FileInputStream(temp).use { input ->
                        val buf = ByteArray(BUF)
                        var copied = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            sink.write(buf, 0, n); md.update(buf, 0, n); copied += n
                        }
                        sink.flush()
                        if (copied != size) throw DbBackupException(DbErr.VERIFY, "saved $copied bytes, expected $size")
                    }
                }
                DownloadResult(size, md.digest().joinToString("") { "%02x".format(it) })
            } finally { temp.delete() }
        }

    // ───────────── رفع (الهاتف ← الراوتر) ─────────────

    /** يرفع ملفاً فقط؛ لا يستعيده. لا استبدال لملف قائم دون [overwriteConfirmed]. */
    suspend fun upload(displayName: String, source: InputStream, overwriteConfirmed: Boolean, progress: ((RbProgress) -> Unit)? = null): UploadResult =
        guarded(RbOp.UPLOAD, displayName, progress) { p ->
            val kind = RouterBackupRules.requireUploadable(displayName, null)
            val target = RouterBackupRules.sanitize(RouterBackupRules.baseName(displayName), "uploaded") + "." + kind.extension
            val temp = File(context.cacheDir, "rb_up_${clock.now()}.tmp")
            try {
                p(RbProgress(RbOp.UPLOAD, "prepare", 0, 0, target))
                val size = withContext(Dispatchers.IO) {
                    var total = 0L
                    FileOutputStream(temp).use { out ->
                        val buf = ByteArray(BUF)
                        while (true) {
                            val n = source.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > RouterBackupRules.MAX_UPLOAD_BYTES) throw DbBackupException(RbErr.TOO_LARGE, "file is larger than the allowed upload size")
                            out.write(buf, 0, n)
                        }
                    }
                    total
                }
                if (size == 0L) throw DbBackupException(RbErr.BAD_TYPE, "file is empty")
                val (info, existing) = this.op(RouterOpKind.STANDARD) { api -> readInfo(api) to readFiles(api) }
                if (!RouterBackupRules.hasRoomFor(info.freeBytes, size + MIN_FREE_BYTES / 4)) throw DbBackupException(DbErr.NO_SPACE_ROUTER, "router free space ${info.freeBytes} < $size")
                if (existing.any { it.name.equals(target, ignoreCase = true) } && !overwriteConfirmed) return@guarded UploadResult.NeedsOverwrite(target)
                // الرفع يكتب فوق الأصل مباشرة: ننزّل نسخة منه أولاً ونعيدها إن فشل الاستبدال
                val original = existing.firstOrNull { it.name.equals(target, ignoreCase = true) }?.let { old ->
                    val copy = File(context.cacheDir, "rb_orig_${clock.now()}.tmp")
                    FileOutputStream(copy).use { out -> transfer.download(old.name, out, 0) { } }
                    if (copy.length() != old.sizeBytes) { copy.delete(); throw DbBackupException(DbErr.VERIFY, "could not keep a copy of $target; not overwritten") }
                    copy
                }
                var attempt = 0
                while (true) {
                    attempt++
                    try {
                        FileInputStream(temp).use { input -> transfer.upload(target, input) { d -> p(RbProgress(RbOp.UPLOAD, "upload", d, size, target)) } }
                        p(RbProgress(RbOp.UPLOAD, "verify", size, size, target))
                        val f = list().firstOrNull { it.name.equals(target, ignoreCase = true) }
                        if (f?.sizeBytes != size) throw DbBackupException(DbErr.TRANSFER, "router file size ${f?.sizeBytes} != $size", retryable = true)
                        original?.delete()
                        return@guarded UploadResult.Uploaded(f)
                    } catch (e: DbBackupException) {
                        if (!e.retryable || attempt >= MAX_TRANSFER_ATTEMPTS) {
                            if (original != null) {
                                val restored = runCatching { FileInputStream(original).use { transfer.upload(target, it) { } } }.isSuccess
                                if (restored) original.delete()
                                else throw DbBackupException(e.code, "${e.message}; the original could not be restored, a copy is kept at ${original.path}", cause = e)
                            }
                            throw e
                        }
                    }
                }
                error("unreachable")
            } finally { temp.delete() }
        }

    // ───────────── استعادة ─────────────

    /**
     * .backup: `/system backup load` (يستبدل الإعدادات كلها ويعيد التشغيل). .rsc: `/import` (ينفّذ أوامر الملف فوق الحالي؛ يتوقف عند أول خطأ).
     * نسخة أمان (.backup) إلزامية قبل الأمر؛ فشلها يلغي العملية. لا استعادة مع عملية User Manager جارية (إعادة التشغيل ستقطعها).
     */
    suspend fun restore(file: RouterBackupFile, password: String?, confirmed: Boolean, progress: ((RbProgress) -> Unit)? = null): RestoreResult {
        if (!confirmed) throw DbBackupException(DbErr.NEEDS_CONFIRM, "explicit confirmation is required")
        if (dbGuard.active.value != null) throw DbBackupException(DbErr.BUSY, "a User Manager database operation is running", retryable = true)
        return guarded(RbOp.RESTORE, file.name, progress) { p ->
            val current = list().firstOrNull { it.name == file.name } ?: throw DbBackupException(DbErr.NOT_FOUND, "${file.name} is no longer on the router")
            if (current.sizeBytes == null || current.sizeBytes <= 0) throw DbBackupException(DbErr.VERIFY, "${file.name} is empty")
            p(RbProgress(RbOp.RESTORE, "safety", label = current.name))
            val safety = try {
                val info = readInfoSafely()
                val t = Instant.ofEpochMilli(clock.now()).atZone(ZoneId.systemDefault())
                val existing = list()
                val base = RouterBackupRules.unique(
                    RouterBackupRules.autoName("safety", routerState.status.value.config.host, t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second),
                    existing.map { RouterBackupRules.baseName(it.name) }
                )
                // على أجهزة flash يُفقد الجذر (RAM) مع إعادة التشغيل التي تسببها الاستعادة
                val path = RouterStorageRules.join(RouterStorageRules.defaultPath(info?.storage.orEmpty()), base)
                if (!RouterBackupRules.hasRoomFor(info?.freeBytes, MIN_FREE_BYTES)) throw DbBackupException(DbErr.NO_SPACE_ROUTER, "not enough router space for the safety backup")
                this.op(RouterOpKind.BULK) { api -> api.command("/system/backup/save", RouterBackupRules.backupArgs(path, null)) }
                awaitFile("$path.backup", p, RbOp.RESTORE).name
            } catch (e: DbBackupException) {
                throw DbBackupException(DbErr.SAFETY_FAILED, "safety backup failed, restore cancelled: ${e.message}", e.retryable, e)
            }
            p(RbProgress(RbOp.RESTORE, "restore", label = current.name))
            val config = routerState.status.value.config.takeIf { it.host.isNotBlank() } ?: throw DbBackupException(DbErr.NOT_CONNECTED, "router is not configured")
            val res = conn.execute(config, kind = RouterOpKind.BULK) { api ->
                when (current.kind) {
                    RouterFileKind.BINARY -> api.command("/system/backup/load", buildMap { put("name", current.name); if (!password.isNullOrEmpty()) put("password", password) })
                    RouterFileKind.SCRIPT -> api.command("/import", mapOf("file-name" to current.name))
                }
            }
            when (res) {
                is AppResult.Success -> RestoreResult(safety, connectionLost = false)
                is AppResult.Error -> when {
                    res.error.code == ApiError.CODE_ROUTER_REJECTED -> throw DbBackupException(RouterBackupRules.classifyRouterMessage(res.error.message), res.error.message)
                    res.error.code == ApiError.CODE_ROUTER_OFFLINE || res.error.code == ApiError.CODE_ROUTER_NOT_CONFIGURED -> throw DbBackupException(DbErr.NOT_CONNECTED, res.error.message, retryable = true)
                    // الأمر أُرسل ثم انقطع الاتصال: متوقع بعد load (إعادة تشغيل). لا نعلن نجاحاً ولا فشلاً
                    current.kind == RouterFileKind.BINARY -> RestoreResult(safety, connectionLost = true)
                    else -> throw DbBackupException(DbErr.NOT_CONNECTED, res.error.message, retryable = true)
                }
                is AppResult.Loading -> throw DbBackupException(DbErr.ROUTER, "router busy", retryable = true)
            }
        }
    }

    // ───────────── حذف ─────────────

    /** يحذف ملفات .backup/.rsc فقط، ويتحقق بقراءة ثانية. يعيد اسم → هل حُذف (غير الموجود أصلاً يُعدّ محذوفاً). */
    suspend fun delete(files: List<RouterBackupFile>, progress: ((RbProgress) -> Unit)? = null): Map<String, Boolean> =
        guarded(RbOp.DELETE, files.firstOrNull()?.name, progress) { p ->
            val before = list().associateBy { it.name }
            val out = LinkedHashMap<String, Boolean>()
            files.forEachIndexed { i, f ->
                p(RbProgress(RbOp.DELETE, "delete", i.toLong(), files.size.toLong(), f.name))
                val cur = before[f.name]
                if (cur == null) { out[f.name] = true; return@forEachIndexed }
                if (RouterBackupRules.kindOf(cur.name) == null) { out[f.name] = false; return@forEachIndexed }
                try { this.op(RouterOpKind.STANDARD) { api -> api.remove("/file", cur.name) } } catch (e: DbBackupException) { out[f.name] = false; return@forEachIndexed }
            }
            val after = list().map { it.name }.toSet()
            files.forEach { f ->
                out[f.name] = f.name !in after
                opsLog.note(ps.mgtik.hotspot.data.files.FileOpType.DELETE, f.name, if (f.name !in after) null else "still on the router")
            }
            out
        }

    // ───────────── داخلي ─────────────

    private suspend fun readInfoSafely(): RouterBackupInfo? = try { info() } catch (e: DbBackupException) { null }

    private suspend fun readInfo(api: RouterApi): RouterBackupInfo {
        val res = api.print("/system/resource").firstOrNull()
        val version = res?.string("version").orEmpty()
        val identity = try { api.print("/system/identity").firstOrNull()?.string("name").orEmpty() } catch (e: CancellationException) { throw e } catch (e: Exception) { "" }
        val now = try {
            val c = api.print("/system/clock").firstOrNull()
            UmUnits.parseRouterDateTime("${c?.string("date").orEmpty()} ${c?.string("time").orEmpty()}")
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        val free = res?.long("free-hdd-space")
        val total = res?.long("total-hdd-space")
        return RouterBackupInfo(version, RouterBackupRules.majorOf(version), identity, free, total, now, readStorage(api, free, total))
    }

    private suspend fun readStorage(api: RouterApi, rootFree: Long?, rootTotal: Long?): List<RouterStorage> {
        // فشل قراءة الملفات يُرمى: بدونها لا نعرف إن كان الجذر في RAM
        val dirs = api.print("/file", props = listOf("name", "type")).filter { it.string("type") == "disk" }.mapNotNull { it.string("name") }
        // /disk للسعة فقط؛ غير متوفر على بعض الأجهزة/الصلاحيات
        val disks = try {
            api.print("/disk").map { r ->
                RouterDisk(listOfNotNull(r.string("mount-point"), r.string("slot"), r.string("name")), r.long("free"), r.long("size"))
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
        return RouterStorageRules.units(dirs, disks, rootFree, rootTotal)
    }

    private suspend fun readFiles(api: RouterApi): List<RouterBackupFile> =
        api.print("/file", props = listOf(".id", "name", "type", "size", "creation-time", "last-modified")).mapNotNull { r ->
            val name = r.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val kind = RouterBackupRules.kindOf(name) ?: return@mapNotNull null
            // RouterOS 7.16+ يعيد last-modified بدل creation-time
            val time = r.string("creation-time") ?: r.string("last-modified")
            RouterBackupFile(
                id = r.string(".id").orEmpty(), name = name, kind = kind, sizeBytes = r.long("size"),
                createdAtSeconds = UmUnits.parseRouterDateTime(time), createdRaw = time.orEmpty()
            )
        }.let { RouterBackupListing.sort(it) }

    /** ينفّذ [block] على الاتصال الحالي ويحوّل أخطاء الراوتر إلى [DbBackupException] مصنّفة. */
    internal suspend fun <T> op(kind: RouterOpKind, block: suspend (RouterApi) -> T): T {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: throw DbBackupException(DbErr.NOT_CONNECTED, "router is not configured")
        return when (val r = conn.execute(config, kind = kind, block = block)) {
            is AppResult.Success -> r.data
            is AppResult.Error ->
                if (r.error.code == ApiError.CODE_ROUTER_REJECTED) throw DbBackupException(RouterBackupRules.classifyRouterMessage(r.error.message), r.error.message)
                else throw DbBackupException(if (r.error.retryable || ApiError.isRouterConnectivityCode(r.error.code)) DbErr.NOT_CONNECTED else DbErr.ROUTER, r.error.message, r.error.retryable)
            is AppResult.Loading -> throw DbBackupException(DbErr.ROUTER, "router busy", retryable = true)
        }
    }

    /** قفل حصري + سجل العملية (نجاح/فشل ومدة). الاستثناءات غير المصنّفة تُحوَّل إلى DbBackupException كي لا تُسقط الواجهة. */
    private suspend fun <T> guarded(
        op: RbOp, fileName: String?, progress: ((RbProgress) -> Unit)?,
        body: suspend ((RbProgress) -> Unit) -> T
    ): T {
        val started = clock.now()
        fun record(ok: Boolean, err: String?) =
            log.record(RbOperation(started, op, fileName, if (ok) RbResult.SUCCESS else RbResult.FAILED, clock.now() - started, err))
        return try {
            val r = guard.exclusive(op) { sink -> body { sink(it); progress?.invoke(it) } }
            record(true, null)
            r
        } catch (e: CancellationException) {
            record(false, "cancelled")
            throw e
        } catch (e: DbBackupException) {
            if (e.code != DbErr.BUSY) record(false, "${e.code}: ${e.message}")
            throw e
        } catch (e: Exception) {
            record(false, e.message)
            throw DbBackupException(DbErr.ROUTER, e.message ?: e::class.java.simpleName, cause = e)
        }
    }

    private companion object {
        const val MIN_FREE_BYTES = 5L * 1024 * 1024
        const val VERIFY_POLLS = 12
        const val VERIFY_DELAY_MS = 700L
        const val MAX_TRANSFER_ATTEMPTS = 3
        const val BUF = 64 * 1024
    }
}
