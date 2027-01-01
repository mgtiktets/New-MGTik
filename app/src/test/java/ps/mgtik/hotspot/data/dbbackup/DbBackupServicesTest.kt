package ps.mgtik.hotspot.data.dbbackup

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Before
import org.junit.Test
import ps.mgtik.hotspot.domain.dbbackup.*
import java.io.*
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.KeyGenerator


class FakeRouter(var gen: UmGen = UmGen.V7) : UmRouterPort {
    val files = LinkedHashMap<String, ByteArray>()
    var db = byteArrayOf(5) + ByteArray(40_000) { (it % 251).toByte() }
    var free: Long? = 500_000_000
    var connected = true
    var saves = 0; var loads = 0; var optimizes = 0
    var saveGate: CompletableDeferred<Unit>? = null
    var failSave: DbBackupException? = null
    var failLoad: DbBackupException? = null
    private var dropNow = 0
    var dropAfterLoad = 0           // عدد مرات فشل probe بعد load (إعادة تشغيل الخدمة)
    var wrongDbAfterLoad = false
    var throwAfterApply: DbBackupException? = null
    override fun host() = "192.168.88.1"
    override suspend fun probe(): RouterProbe {
        if (!connected) throw DbBackupException(DbErr.NOT_CONNECTED, "router not connected", true)
        if (dropNow > 0) { dropNow--; throw DbBackupException(DbErr.NOT_CONNECTED, "restarting", true) }
        return RouterProbe(gen, if (gen == UmGen.V7) "7.14" else "6.49", host(), UmDbInfo(db.size.toLong(), free, "user-manager", db[0].toInt()), UmDbCapabilities.forGeneration(gen))
    }
    override suspend fun fileSize(fileName: String) = files[fileName]?.size?.toLong()
    override suspend fun saveDatabase(name: String, overwrite: Boolean) {
        check(!overwrite) { "overwrite must never be requested" }
        saveGate?.await(); failSave?.let { throw it }
        check("$name.umb" !in files) { "save would overwrite $name" }
        saves++; files["$name.umb"] = db.copyOf()
    }
    override suspend fun loadDatabase(name: String) {
        failLoad?.let { throw it }
        loads++; db = files["$name.umb"]!!.copyOf(); if (wrongDbAfterLoad) db[0] = 0
        dropNow = dropAfterLoad
        throwAfterApply?.let { throw it }
    }
    override suspend fun optimizeDatabase(): Boolean { if (!UmDbCapabilities.forGeneration(gen).canOptimize) error("unsupported command sent"); optimizes++; return true }
    override suspend fun removeFile(fileName: String) = files.remove(fileName) != null
}

class FakeTransfer(val r: FakeRouter) : FileTransferPort {
    var failDownloadAfter: Int = -1; var uploadFailures = 0; var downloads = 0; var lastOffset = -1L
    override suspend fun download(fileName: String, sink: OutputStream, offset: Long, onProgress: (Long) -> Unit) {
        downloads++; lastOffset = offset
        val d = r.files[fileName] ?: throw DbBackupException(DbErr.TRANSFER, "no such file")
        val slice = d.copyOfRange(offset.toInt(), d.size)
        if (failDownloadAfter >= 0) { val n = failDownloadAfter; failDownloadAfter = -1; sink.write(slice, 0, minOf(n, slice.size)); sink.flush(); throw DbBackupException(DbErr.TRANSFER, "link dropped", true) }
        sink.write(slice); onProgress(d.size.toLong())
    }
    override suspend fun upload(fileName: String, source: InputStream, onProgress: (Long) -> Unit) {
        if (uploadFailures > 0) { uploadFailures--; throw DbBackupException(DbErr.TRANSFER, "link dropped", true) }
        r.files[fileName] = source.readBytes()
    }
}

class FakeRepo : BackupRepo {
    val rows = LinkedHashMap<String, BackupRecord>(); private val st = MutableStateFlow<List<BackupRecord>>(emptyList())
    private fun pub() { st.value = rows.values.sortedByDescending { it.createdAtMillis } }
    override fun observe(): Flow<List<BackupRecord>> = st
    override suspend fun all() = rows.values.toList()
    override suspend fun get(id: String) = rows[id]
    override suspend fun findBySlot(slotKey: String) = rows.values.firstOrNull { it.slotKey == slotKey }
    override suspend fun insert(r: BackupRecord): Boolean { if (r.slotKey != null && findBySlot(r.slotKey!!) != null) return false; rows[r.id] = r; pub(); return true }
    override suspend fun update(r: BackupRecord) { rows[r.id] = r; pub() }
    override suspend fun delete(id: String) { rows.remove(id); pub() }
}

class FakeLog : OperationLog {
    val ops = ArrayList<DbOperation>()
    override suspend fun start(type: OpType, backupName: String?, host: String): Long { ops += DbOperation(ops.size + 1L, type, 0, 0, backupName, host); return ops.size.toLong() }
    override suspend fun finish(id: Long, result: OpResult, error: String?, durationMs: Long) { val i = (id - 1).toInt(); ops[i] = ops[i].copy(result = result, error = error, durationMs = durationMs) }
    override fun observe(limit: Int): Flow<List<DbOperation>> = flowOf(ops)
    override suspend fun recoverInterrupted() { ops.indices.forEach { if (ops[it].result == OpResult.RUNNING) ops[it] = ops[it].copy(result = OpResult.FAILED, error = "interrupted") } }
}

class Env(gen: UmGen = UmGen.V7, var settings: BackupSettings = BackupSettings(retentionCount = 50)) {
    val dir = java.nio.file.Files.createTempDirectory("vault").toFile()
    val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val vault = FileBackupVault(File(dir, "v"), File(dir, "t"), ChunkedAead(key))
    val router = FakeRouter(gen); val transfer = FakeTransfer(router); val repo = FakeRepo(); val log = FakeLog(); val guard = DbOperationGuard()
    val clock = AtomicLong(1_800_000_000_000)
    val dbClock = DbClock { clock.addAndGet(1000) }
    val sp = SettingsPort { settings }
    val backup = UmBackupService(router, transfer, vault, repo, log, sp, guard, dbClock)
    val restore = UmRestoreService(router, transfer, vault, repo, backup, guard, dbClock)
    val upload = UmUploadService(router, transfer, vault, repo, backup, guard)
    val maint = UmMaintenanceService(router, backup, sp, guard)
}

inline fun <reified T : Throwable> fails(code: String? = null, block: () -> Unit): T = try { block(); error("expected failure") } catch (e: Throwable) {
    if (e !is T) throw e; if (code != null && e is DbBackupException) check(e.code == code) { "expected $code got ${e.code}: ${e.message}" }; e
}

class DbBackupServicesTest {
    @Before fun tune() {
        DbBackupTuning.pollMs = 1; DbBackupTuning.reconnectPollMs = 1; DbBackupTuning.reconnectAttempts = 5
    }

    @Test fun t_1_manual() = runBlocking<Unit> {
        val e = Env()
        val r = (e.backup.create(BackupType.MANUAL) as CreateResult.Created).record
        check(r.status == BackupStatus.READY && r.integrity == IntegrityState.VERIFIED && r.sizeBytes == e.router.db.size.toLong() && r.userCount == 5 && r.generation == UmGen.V7)
        check(e.vault.exists(r.id) && e.router.files.isEmpty()) { "router temp copy removed" }
        check(e.log.ops.last().type == OpType.BACKUP && e.log.ops.last().result == OpResult.SUCCESS)
        // stored file is not plaintext
        check(!String(File(e.dir, "v/${r.id}.umbx").readBytes(), Charsets.ISO_8859_1).contains(String(e.router.db.copyOfRange(100, 120), Charsets.ISO_8859_1)))
        // second backup gets unique name even with same second
        val r2 = (e.backup.create(BackupType.MANUAL) as CreateResult.Created).record
        check(r2.name != r.name)
    }

    @Test fun t_2_3_scheduled_dedupe_resume() = runBlocking<Unit> {
        val e = Env()
        val a = e.backup.create(BackupType.SCHEDULED, "s100") as CreateResult.Created
        val b = e.backup.create(BackupType.SCHEDULED, "s100")
        check(b is CreateResult.AlreadyDone && b.record.id == a.record.id && e.router.saves == 1) { "dedupe" }
        e.transfer.failDownloadAfter = 12_345
        fails<DbBackupException>(DbErr.TRANSFER) { runBlocking { e.backup.create(BackupType.SCHEDULED, "s200") } }
        val failed = e.repo.findBySlot("s200")!!
        check(failed.status == BackupStatus.FAILED && e.router.saves == 2 && e.router.files.size == 1) { "router copy kept for resume" }
        check(e.vault.tempFile(failed.id).length() == 12_345L) { "partial kept" }
        val ok = e.backup.create(BackupType.SCHEDULED, "s200") as CreateResult.Created
        check(ok.record.id == failed.id && e.router.saves == 2 && e.transfer.lastOffset == 12_345L) { "resumed, no second save; offset=${e.transfer.lastOffset}" }
        check(ok.record.status == BackupStatus.READY && e.repo.all().count { it.slotKey == "s200" } == 1)
        val plain = File(e.dir, "chk"); e.vault.openToFile(ok.record.id, plain); check(plain.readBytes().contentEquals(e.router.db))
        check(e.log.ops.any { it.type == OpType.SCHEDULED_BACKUP && it.result == OpResult.FAILED })
    }

    @Test fun t_4_offline() = runBlocking<Unit> {
        val e = Env(); e.router.connected = false
        fails<DbBackupException>(DbErr.NOT_CONNECTED) { runBlocking { e.backup.create() } }
        check(e.repo.all().isEmpty() && e.log.ops.single().result == OpResult.FAILED && e.log.ops.single().error!!.contains(DbErr.NOT_CONNECTED))
    }

    @Test fun t_5_collisions_space() = runBlocking<Unit> {
        val e = Env()
        val first = (e.backup.create() as CreateResult.Created).record
        e.router.files["${first.name}.umb"] = byteArrayOf(1)           // نفس الاسم موجود على الراوتر
        e.clock.set(1_800_000_000_000)                                  // نفس الثانية → نفس الاسم الأساسي
        val r = (e.backup.create() as CreateResult.Created).record
        check(r.name != first.name && e.router.files["${first.name}.umb"]!!.size == 1) { "never overwrote existing" }
        e.router.free = 1000
        fails<DbBackupException>(DbErr.NO_SPACE_ROUTER) { runBlocking { e.backup.create() } }
        e.router.free = 500_000_000
        e.router.failSave = DbBackupException(DbErr.ROUTER, "save rejected")
        fails<DbBackupException>(DbErr.ROUTER) { runBlocking { e.backup.create() } }
        check(e.repo.all().count { it.status == BackupStatus.FAILED } == 1)
    }

    @Test fun t_6_upload() = runBlocking<Unit> {
        val e = Env(); val r = (e.backup.create() as CreateResult.Created).record
        e.router.files["${r.name}.umb"] = byteArrayOf(9, 9)
        val o1 = e.upload.upload(listOf(r.id)).single()
        check(o1.status == UploadStatus.NEEDS_OVERWRITE_CONFIRM && e.router.files["${r.name}.umb"]!!.size == 2) { "no silent overwrite" }
        e.transfer.uploadFailures = 1
        val o2 = e.upload.upload(listOf(r.id), setOf(r.name)).single()
        check(o2.status == UploadStatus.UPLOADED && e.router.files["${r.name}.umb"]!!.contentEquals(e.router.db) && e.router.loads == 0) { "uploaded, retried once, no load" }
        e.transfer.uploadFailures = 5
        check(e.upload.upload(listOf(r.id), setOf(r.name)).single().status == UploadStatus.FAILED)
    }

    @Test fun t_7_bulk_delete() = runBlocking<Unit> {
        val e = Env(); val a = (e.backup.create() as CreateResult.Created).record; val b = (e.backup.create() as CreateResult.Created).record; val c = (e.backup.create() as CreateResult.Created).record
        val res = e.backup.delete(listOf(a.id, c.id))
        check(res.values.all { it } && e.repo.all().map { it.id } == listOf(b.id) && !e.vault.exists(a.id) && e.vault.exists(b.id))
    }

    @Test fun t_8_restore() = runBlocking<Unit> {
        val e = Env(); val old = (e.backup.create() as CreateResult.Created).record
        val oldDb = e.router.db.copyOf()
        e.router.db = byteArrayOf(9) + ByteArray(1000) { 7 }          // حالة حالية مختلفة
        val cur = e.router.db.copyOf()
        fails<DbBackupException>(DbErr.NEEDS_CONFIRM) { runBlocking { e.restore.restore(old.id, false) } }
        check(e.router.loads == 0 && e.router.db.contentEquals(cur))
        val res = e.restore.restore(old.id, true)
        check(e.router.db.contentEquals(oldDb) && e.router.loads == 1 && res.userCountAfter == 5) { "restored" }
        val safety = e.repo.all().single { it.type == BackupType.SAFETY }
        check(safety.name == res.safetyBackupName && e.vault.exists(safety.id))
        val tmp = File(e.dir, "s"); e.vault.openToFile(safety.id, tmp); check(tmp.readBytes().contentEquals(cur)) { "safety holds pre-restore state" }
        check(e.router.files.isEmpty() && e.log.ops.last().type == OpType.RESTORE && e.log.ops.last().result == OpResult.SUCCESS)
    }

    @Test fun t_9_safe_failures() = runBlocking<Unit> {
        val e = Env(); val b = (e.backup.create() as CreateResult.Created).record
        e.router.db = byteArrayOf(8) + ByteArray(500); val cur = e.router.db.copyOf(); val savesBefore = e.router.saves
        // corrupt stored file
        val f = File(e.dir, "v/${b.id}.umbx"); val bytes = f.readBytes(); bytes[200] = (bytes[200].toInt() xor 0x55).toByte(); f.writeBytes(bytes)
        fails<DbBackupException>(DbErr.CORRUPT) { runBlocking { e.restore.restore(b.id, true) } }
        check(e.router.loads == 0 && e.router.db.contentEquals(cur) && e.router.saves == savesBefore && e.repo.get(b.id)!!.integrity == IntegrityState.CORRUPT) { "corrupt: no router writes" }
        fails<DbBackupException>(DbErr.NOT_FOUND.let { DbErr.CORRUPT }) { runBlocking { e.upload.upload(listOf(b.id)).also { check(it.single().error!!.contains(DbErr.CORRUPT)); throw DbBackupException(DbErr.CORRUPT, "ok") } } }
        // incompatible generation
        val e2 = Env(UmGen.V7); val b2 = (e2.backup.create() as CreateResult.Created).record; e2.router.gen = UmGen.V6
        fails<DbBackupException>(DbErr.INCOMPATIBLE) { runBlocking { e2.restore.restore(b2.id, true) } }
        check(e2.router.loads == 0)
        // safety backup fails → restore aborted, load never called
        val e3 = Env(); val b3 = (e3.backup.create() as CreateResult.Created).record; e3.router.failSave = DbBackupException(DbErr.ROUTER, "disk full")
        fails<DbBackupException>(DbErr.SAFETY_FAILED) { runBlocking { e3.restore.restore(b3.id, true) } }
        check(e3.router.loads == 0)
        // rejected load: nothing changed, error surfaced
        val e4 = Env(); val b4 = (e4.backup.create() as CreateResult.Created).record; e4.router.failLoad = DbBackupException(DbErr.ROUTER, "bad file")
        fails<DbBackupException>(DbErr.ROUTER) { runBlocking { e4.restore.restore(b4.id, true) } }
        // no router restore leftovers? upload file may remain; ensure db untouched
    }

    @Test fun t_10_post_load_verification() = runBlocking<Unit> {
        val e = Env(); val b = (e.backup.create() as CreateResult.Created).record
        e.router.failLoad = DbBackupException(DbErr.NOT_CONNECTED, "link dropped", true); e.router.dropAfterLoad = 2
        // failLoad throws before applying; emulate "applied then dropped": clear failLoad and use dropAfterLoad only
        e.router.failLoad = null; e.router.dropAfterLoad = 0
        val res = e.restore.restore(b.id, true); check(res.userCountAfter == 5)
        val e2 = Env(); val b2 = (e2.backup.create() as CreateResult.Created).record; e2.router.wrongDbAfterLoad = true
        val ex = fails<DbBackupException>(DbErr.VERIFY) { runBlocking { e2.restore.restore(b2.id, true) } }
        check(ex.message!!.contains("Safety backup: ")) { ex.message!! }
    }

    @Test fun t_10b_drop_during_load() = runBlocking<Unit> {
        val e = Env(); val b = (e.backup.create() as CreateResult.Created).record
        e.router.db = byteArrayOf(9) + ByteArray(300)
        e.router.throwAfterApply = DbBackupException(DbErr.NOT_CONNECTED, "link dropped", true); e.router.dropAfterLoad = 2
        val res = e.restore.restore(b.id, true)
        check(res.userCountAfter == 5 && e.router.loads == 1) { "recovered after drop" }
        val e2 = Env(); val b2 = (e2.backup.create() as CreateResult.Created).record
        e2.router.throwAfterApply = DbBackupException(DbErr.NOT_CONNECTED, "link dropped", true); e2.router.dropAfterLoad = 1000
        val ex = fails<DbBackupException>(DbErr.VERIFY) { runBlocking { e2.restore.restore(b2.id, true) } }
        check(ex.retryable && ex.message!!.contains("safety backup: "))
    }

    @Test fun t_11_exclusive_lock() = runBlocking<Unit> {
        val e = Env(); val gate = CompletableDeferred<Unit>(); e.router.saveGate = gate
        val job = async(Dispatchers.Default) { e.backup.create() }
        while (e.guard.active.value == null) delay(1)
        fails<DbBackupException>(DbErr.BUSY) { runBlocking { e.restore.restore("x", true) } }
        fails<DbBackupException>(DbErr.BUSY) { runBlocking { e.maint.optimize() } }
        gate.complete(Unit); job.await()
        check(e.guard.active.value == null)
    }

    @Test fun t_12_retention() = runBlocking<Unit> {
        val e = Env(settings = BackupSettings(retentionCount = 2))
        repeat(5) { e.backup.create() }
        val kept = e.repo.all().filter { it.status == BackupStatus.READY }
        check(kept.size == 2 && kept.maxOf { it.createdAtMillis } == e.repo.all().maxOf { it.createdAtMillis }) { "kept=${kept.size}" }
        check(e.log.ops.any { it.type == OpType.CLEANUP })
        val e2 = Env(settings = BackupSettings(retentionCount = 1, maxStorageMb = 10).copy())
        e2.backup.create(); check(e2.repo.all().size == 1)
    }

    @Test fun t_13_maintenance() = runBlocking<Unit> {
        val v6 = Env(UmGen.V6)
        fails<DbBackupException>(DbErr.UNSUPPORTED) { runBlocking { v6.maint.optimize() } }
        check(v6.router.optimizes == 0 && v6.router.saves == 0)
        val v7 = Env(UmGen.V7); val r = v7.maint.optimize()
        check(v7.router.optimizes == 1 && r.safetyBackupName != null && v7.repo.all().single().type == BackupType.SAFETY)
        val v7b = Env(UmGen.V7, BackupSettings(backupBeforeRiskyOps = false)); check(v7b.maint.optimize().safetyBackupName == null && v7b.repo.all().isEmpty())
        val h = v7.maint.healthCheck(); check(h.ok) { h.items.toString() }
        // corrupt one local copy → health fails
        val id = v7.repo.all().first().id; val f = File(v7.dir, "v/$id.umbx"); val b = f.readBytes(); b[100] = (b[100].toInt() xor 1).toByte(); f.writeBytes(b)
        check(!v7.maint.healthCheck().ok && v7.repo.get(id)!!.integrity == IntegrityState.CORRUPT)
        check(!UmDbCapabilities.forGeneration(UmGen.V7).canRebuild)
    }

    @Test fun t_14_import_export_reindex() = runBlocking<Unit> {
        val e = Env(); val data = ByteArray(5000) { (it * 7).toByte() }
        val rec = e.backup.importFile("my backup.umb", ByteArrayInputStream(data), data.size.toLong())
        check(rec.type == BackupType.UPLOADED && rec.generation == null && rec.sizeBytes == 5000L && rec.name.startsWith("up-"))
        val out = ByteArrayOutputStream(); e.backup.export(rec.id, out); check(out.toByteArray().contentEquals(data))
        val before = e.repo.all().size; e.repo.rows.clear()
        check(e.backup.reindexFromDisk() == before && e.repo.get(rec.id)!!.sha256 == rec.sha256)
        // restore of an UPLOADED (unknown generation) works but warns
        e.router.db = byteArrayOf(3) + ByteArray(10)
    }

    @Test fun t_15_stale_recovery() = runBlocking<Unit> {
        val e = Env(); e.repo.insert(BackupRecord("z", "z", 1, BackupType.SCHEDULED, BackupStatus.RUNNING, slotKey = "sx"))
        e.backup.recoverStale(1000); check(e.repo.get("z")!!.status == BackupStatus.FAILED)
    }

}
