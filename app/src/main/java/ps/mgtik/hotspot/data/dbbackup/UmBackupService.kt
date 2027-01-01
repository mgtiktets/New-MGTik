package ps.mgtik.hotspot.data.dbbackup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.domain.dbbackup.*
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** مهل/فواصل قابلة للتعديل في الاختبارات فقط. */
object DbBackupTuning {
    @Volatile var pollMs = 1_000L
    @Volatile var fileAppearAttempts = 180
    @Volatile var reconnectPollMs = 3_000L
    @Volatile var reconnectAttempts = 40
}

sealed interface CreateResult {
    val record: BackupRecord
    data class Created(override val record: BackupRecord) : CreateResult
    /** الموعد المجدول نُفّذ سابقاً: لا نسخة مكررة. */
    data class AlreadyDone(override val record: BackupRecord) : CreateResult
}

/**
 * خدمة النسخ الاحتياطي (منفصلة عن الاستعادة والصيانة). التسلسل: save على الراوتر (دون overwrite أبداً) ← انتظار استقرار الملف ←
 * تنزيل FTP بالاستئناف ← تحقق حجم ← تشفير وتخزين دائم محلي ← إعادة قراءة وفحص البصمة ← (اختياري) حذف نسخة الراوتر المؤقتة.
 * لا نجاح بمجرد نجاح أمر save: السجل يصبح READY فقط بعد التحقق المحلي الكامل.
 */
@Singleton
class UmBackupService @Inject constructor(
    private val router: UmRouterPort,
    private val transfer: FileTransferPort,
    private val vault: BackupVault,
    private val repo: BackupRepo,
    private val log: OperationLog,
    private val settings: SettingsPort,
    private val guard: DbOperationGuard,
    private val clock: DbClock
) {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** نسخة مستقلة بقفلها وسجلها. [slotKey] للمجدول فقط (يمنع التكرار ويتيح الاستئناف). */
    suspend fun create(type: BackupType = BackupType.MANUAL, slotKey: String? = null, progress: ProgressSink? = null, deleteRouterCopy: Boolean? = null): CreateResult {
        val op = when (type) { BackupType.SCHEDULED -> OpType.SCHEDULED_BACKUP; BackupType.SAFETY -> OpType.SAFETY_BACKUP; else -> OpType.BACKUP }
        return guard.exclusive(op) { sink ->
            logged(op, null) { createLocked(type, slotKey, { p -> sink(p); progress?.invoke(p) }, deleteRouterCopy) }
        }
    }

    /** للاستدعاء من داخل عملية تحمل القفل أصلاً (استعادة/صيانة). */
    internal suspend fun createLocked(type: BackupType, slotKey: String?, progress: ProgressSink, deleteRouterCopy: Boolean? = null): CreateResult {
        val op = when (type) { BackupType.SCHEDULED -> OpType.SCHEDULED_BACKUP; BackupType.SAFETY -> OpType.SAFETY_BACKUP; else -> OpType.BACKUP }
        val s = settings.get()
        val probe = router.probe()
        if (!probe.caps.canSave) throw DbBackupException(DbErr.UNSUPPORTED, "router does not support database save")

        val existing = slotKey?.let { repo.findBySlot(it) }
        if (existing != null && existing.status == BackupStatus.READY) return CreateResult.AlreadyDone(existing)

        // v6 لا يعرض حجم القاعدة: نقدّره بأكبر نسخة ناجحة سابقة كي لا يُتخطى فحص المساحة بصمت
        val need = probe.info.sizeBytes ?: repo.all().filter { it.status == BackupStatus.READY }.maxOfOrNull { it.sizeBytes } ?: 0L
        if (vault.freeBytes() < need * 3 + 8L * 1024 * 1024)
            throw DbBackupException(DbErr.NO_SPACE_LOCAL, "not enough local storage (free ${vault.freeBytes()}, need ~${need * 3})")
        probe.info.freeDiskBytes?.let { free ->
            if (need > 0 && free < need + need / 5 + 256 * 1024) throw DbBackupException(DbErr.NO_SPACE_ROUTER, "router free space $free is too small for a ${need}-byte backup")
        }

        val resume = existing != null // RUNNING/FAILED سابق لنفس الموعد: نعيد استعمال الاسم والملف المؤقت
        val name = existing?.name ?: pickName(type, probe.host, s)
        val id = existing?.id ?: UUID.randomUUID().toString()
        val file = "$name.umb"
        val base = BackupRecord(
            id = id, name = name, createdAtMillis = existing?.createdAtMillis ?: clock.now(), type = type, status = BackupStatus.RUNNING,
            routerOsVersion = probe.routerOsVersion, generation = probe.generation, deviceHost = probe.host,
            userCount = probe.info.userCount, slotKey = slotKey
        )
        if (existing == null) {
            if (!repo.insert(base)) return CreateResult.AlreadyDone(repo.findBySlot(slotKey!!) ?: base) // سباق: نُفّذ للتو
        } else repo.update(base)

        val temp = vault.tempFile(id)
        var createdOnRouter = false
        try {
            progress(OpProgress(op, "save", label = name))
            val onRouter = router.fileSize(file)
            if (onRouter != null && !(resume && onRouter > 0)) throw DbBackupException(DbErr.NAME_EXISTS, "router already has $file")
            if (onRouter == null) {
                createdOnRouter = true
                try {
                    router.saveDatabase(name, overwrite = false)
                } catch (e: DbBackupException) {
                    // v6 ينفّذ save بشكل متزامن وقد يتجاوز الرد مهلة العملية بينما يكمل الراوتر الكتابة؛ لا نفشل قبل أن نفحص الملف
                    if (!e.retryable) throw e
                }
            }
            val size = awaitRouterFile(file)

            progress(OpProgress(op, "download", 0, size, name))
            var have = if (temp.exists()) temp.length() else 0L
            if (have > size) { vault.shred(temp); have = 0L }
            if (have < size) {
                FileOutputStream(temp, true).use { out -> transfer.download(file, out, have) { done -> progress(OpProgress(op, "download", done, size, name)) } }
            }
            if (temp.length() != size) throw DbBackupException(DbErr.TRANSFER, "downloaded ${temp.length()} of $size bytes", retryable = true)

            progress(OpProgress(op, "verify", 0, 0, name))
            val sealed = vault.seal(id, temp)
            if (sealed.size != size) { vault.delete(id); throw DbBackupException(DbErr.VERIFY, "sealed size ${sealed.size} != router size $size") }
            val check = vault.verify(id)
            if (check.sha256 != sealed.sha256 || check.size != sealed.size) { vault.delete(id); throw DbBackupException(DbErr.CORRUPT, "stored copy failed verification") }
            vault.shred(temp)

            // السياسة قد تطلب الإبقاء على نسخة الراوتر؛ بدونها يسري الإعداد العام
            if (deleteRouterCopy ?: s.deleteRouterCopyAfterDownload) runCatching { router.removeFile(file) }

            val done = base.copy(status = BackupStatus.READY, integrity = IntegrityState.VERIFIED, sha256 = sealed.sha256, sizeBytes = sealed.size, error = null)
            repo.update(done); vault.writeManifest(done)
            applyRetention()
            return CreateResult.Created(done)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { repo.update(base.copy(status = BackupStatus.FAILED, error = "cancelled")) }
            throw e
        } catch (e: Exception) {
            val ex = e as? DbBackupException
            val retryable = ex?.retryable ?: false
            withContext(NonCancellable) {
                repo.update(base.copy(status = BackupStatus.FAILED, error = (e.message ?: e.javaClass.simpleName).take(300)))
                if (!retryable) {
                    vault.shred(temp)
                    if (createdOnRouter) runCatching { router.removeFile(file) }
                }
            }
            throw e
        }
    }

    /** السجلات RUNNING العالقة (قتل العملية/انقطاع) تُعلَّم فاشلة فيُستأنف موعدها بدل بقائها معلّقة. */
    suspend fun recoverStale(staleAfterMs: Long = 60 * 60_000L) {
        val now = clock.now()
        repo.all().filter { it.status == BackupStatus.RUNNING && now - it.createdAtMillis > staleAfterMs }
            .forEach { repo.update(it.copy(status = BackupStatus.FAILED, error = "interrupted")) }
    }

    /** مرة واحدة عند إقلاع العملية: لا شيء يمكن أن يكون جارياً، فكل RUNNING (نسخة/عملية) علقت بقتل التطبيق وتُعلَّم فاشلة (يُستأنف موعدها). */
    suspend fun recoverAfterProcessStart() {
        recoverStale(0)
        log.recoverInterrupted()
    }

    /** يعيد بناء الفهرس من ملفات الـ manifest إن فُقدت صفوف Room (إعادة إنشاء قاعدة الكاش لا تُضيّع النسخ). */
    suspend fun reindexFromDisk(): Int {
        val known = repo.all().map { it.id }.toSet()
        var n = 0
        for (m in vault.readManifests()) if (m.id !in known && vault.exists(m.id)) { repo.insert(m.copy(slotKey = null)); n++ }
        return n
    }

    /** استيراد ملف .umb من الجهاز كنسخة Uploaded. لا يُعرف جيله (null)، وسلامته = بصمة مأخوذة عند الاستيراد. */
    suspend fun importFile(displayName: String, source: InputStream, sizeHint: Long?): BackupRecord = guard.exclusive(OpType.BACKUP) { progress ->
        logged(OpType.BACKUP, displayName) {
            val id = UUID.randomUUID().toString()
            val temp = vault.tempFile(id)
            try {
                progress(OpProgress(OpType.BACKUP, "import", 0, sizeHint ?: 0, displayName))
                FileOutputStream(temp).use { out -> source.copyTo(out) }
                if (temp.length() == 0L) throw DbBackupException(DbErr.CORRUPT, "empty file")
                if (vault.freeBytes() < temp.length() * 2) throw DbBackupException(DbErr.NO_SPACE_LOCAL, "not enough local storage")
                val base = BackupNaming.sanitize(displayName.removeSuffix(".umb").removeSuffix(".UMB"))
                val name = BackupNaming.unique("up-$base".take(BackupNaming.MAX_LEN), repo.all().map { it.name })
                val sealed = vault.seal(id, temp)
                val v = vault.verify(id)
                if (v.sha256 != sealed.sha256) { vault.delete(id); throw DbBackupException(DbErr.CORRUPT, "stored copy failed verification") }
                val rec = BackupRecord(id, name, clock.now(), BackupType.UPLOADED, BackupStatus.READY, IntegrityState.VERIFIED, sealed.sha256, sealed.size, deviceHost = router.host())
                repo.insert(rec); vault.writeManifest(rec)
                rec
            } finally { vault.shred(temp) }
        }
    }

    /** حذف محلي لنسخ محددة. النسخ الجارية لا تُحذف. تُعيد id→نجاح. */
    suspend fun delete(ids: Collection<String>): Map<String, Boolean> = guard.exclusive(OpType.DELETE) { _ ->
        val out = LinkedHashMap<String, Boolean>()
        for (id in ids) {
            val r = repo.get(id)
            if (r == null || r.status == BackupStatus.RUNNING) { out[id] = false; continue }
            logged(OpType.DELETE, r.name) { vault.delete(id); repo.delete(id) }
            out[id] = true
        }
        out
    }

    /** يكتب النسخة (غير مشفّرة) إلى [out] بعد التحقق الكامل. المحتوى حساس: مسؤولية الواجهة التحذير. */
    suspend fun export(id: String, out: OutputStream): BackupRecord = guard.exclusive(OpType.EXPORT) { _ ->
        val r = repo.get(id)?.takeIf { it.status == BackupStatus.READY } ?: throw DbBackupException(DbErr.NOT_FOUND, "backup not found")
        logged(OpType.EXPORT, r.name) {
            val tmp = vault.tempFile("export-$id")
            try {
                val d = decryptVerified(r, tmp)
                tmp.inputStream().use { it.copyTo(out) }; out.flush()
                if (d.size != r.sizeBytes) throw DbBackupException(DbErr.VERIFY, "size mismatch")
            } finally { vault.shred(tmp) }
            r
        }
    }

    /** يفحص كل النسخ الجاهزة (بصمة + أوسمة التشفير) ويحدّث حالة السلامة. تُعيد عدد التالف. يُستدعى تحت قفل خارجي. */
    internal suspend fun verifyAllLocked(): Pair<Int, Int> {
        var ok = 0; var bad = 0
        for (r in repo.all().filter { it.status == BackupStatus.READY }) {
            val good = try { val v = vault.verify(r.id); v.sha256 == r.sha256 && v.size == r.sizeBytes } catch (e: DbBackupException) { false }
            repo.update(r.copy(integrity = if (good) IntegrityState.VERIFIED else IntegrityState.CORRUPT))
            if (good) ok++ else bad++
        }
        return ok to bad
    }

    /** فك تشفير + مطابقة البصمة المخزّنة؛ عند الفشل تُعلَّم النسخة CORRUPT. */
    internal suspend fun decryptVerified(r: BackupRecord, dest: File): SealResult {
        val d = try { vault.openToFile(r.id, dest) } catch (e: DbBackupException) {
            repo.update(r.copy(integrity = IntegrityState.CORRUPT)); vault.shred(dest); throw e
        }
        if (d.sha256 != r.sha256 || d.size != r.sizeBytes) {
            repo.update(r.copy(integrity = IntegrityState.CORRUPT)); vault.shred(dest)
            throw DbBackupException(DbErr.CORRUPT, "backup ${r.name} does not match its recorded fingerprint")
        }
        return d
    }

    /** سياسة الاحتفاظ: لا تحذف أحدث نسخة ناجحة أبداً (انظر [RetentionRules]). */
    suspend fun applyRetention(): Int {
        val victims = RetentionRules.select(repo.all(), settings.get(), clock.now())
        for (v in victims) { vault.delete(v.id); repo.delete(v.id) }
        if (victims.isNotEmpty()) {
            val id = log.start(OpType.CLEANUP, "removed ${victims.size}", router.host())
            log.finish(id, OpResult.SUCCESS, null, 0)
        }
        return victims.size
    }

    private suspend fun pickName(type: BackupType, host: String, s: BackupSettings): String {
        val at = ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock.now()), zone)
        val base = BackupNaming.build(s.namePattern, host, type, at)
        val taken = repo.all().map { it.name }.toMutableSet()
        repeat(8) {
            val n = BackupNaming.unique(base, taken)
            if (router.fileSize("$n.umb") == null) return n
            taken += n
        }
        throw DbBackupException(DbErr.NAME_EXISTS, "could not find a free backup name")
    }

    private suspend fun awaitRouterFile(file: String): Long {
        var prev = -1L
        repeat(DbBackupTuning.fileAppearAttempts) {
            // فشل قراءة عابر (راوتر مشغول بالكتابة) لا يُنهي الانتظار؛ يُحسب كمحاولة بلا ملف
            val sz = try {
                router.fileSize(file)
            } catch (e: DbBackupException) {
                if (!e.retryable) throw e
                null
            }
            if (sz != null && sz > 0 && sz == prev) return sz
            prev = sz ?: -1L
            delay(DbBackupTuning.pollMs)
        }
        throw DbBackupException(DbErr.VERIFY, "backup file $file did not appear on the router", retryable = true)
    }

    /** تسجيل عملية في سجل العمليات بمدتها ونتيجتها وخطئها؛ الإلغاء يُسجَّل CANCELLED. */
    internal suspend fun <T> logged(type: OpType, name: String?, block: suspend () -> T): T {
        val t0 = clock.now()
        val id = log.start(type, name, router.host())
        try {
            val r = block()
            withContext(NonCancellable) { log.finish(id, OpResult.SUCCESS, null, clock.now() - t0) }
            return r
        } catch (e: CancellationException) {
            withContext(NonCancellable) { log.finish(id, OpResult.CANCELLED, null, clock.now() - t0) }
            throw e
        } catch (e: Exception) {
            withContext(NonCancellable) { log.finish(id, OpResult.FAILED, "${(e as? DbBackupException)?.code ?: e.javaClass.simpleName}: ${e.message}".take(300), clock.now() - t0) }
            throw e
        }
    }
}
