package ps.mgtik.hotspot.data.backuppolicy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.data.dbbackup.CreateResult
import ps.mgtik.hotspot.data.dbbackup.UmBackupService
import ps.mgtik.hotspot.data.routerbackup.RouterBackupService
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.dbbackup.BackupRecord
import ps.mgtik.hotspot.domain.dbbackup.BackupType
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.routerbackup.*
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ينفّذ السياسات فوق خدمات النسخ القائمة دون منطق موازٍ: [UmBackupService] لقاعدة User Manager (مخزن مشفّر + تحقق بصمة)،
 * و[RouterBackupService] لـ .backup/.rsc (تحقق وجود بحجم ثابت). النسخ المحلية عبر [LocalBackupFolder] مع تحقق الحجم.
 *
 * السياسة:
 *  - لا تداخل لنفس السياسة. موعد مجدول والراوتر غير متصل ⇒ يُؤجَّل ويبقى معلّقاً (يُسجَّل مرة واحدة) ويُعاد كل دورة؛ موعد أحدث يحل محل الفائت.
 *  - فشل كامل (لم تُنشأ نسخة) ⇒ حتى [MAX_ATTEMPTS] محاولات ثم يُغلق الموعد. نجاح جزئي (نُسخ بعض الوجهات) ⇒ لا إعادة (تفادي نسخ مكررة)؛
 *    يُبلَّغ ويُصلَح الجزء الفاشل بـ«تشغيل الآن» أو نسخ الملف إلى الهاتف من المكتبة.
 *  - الاحتفاظ لا يحذف إلا ملفات هذه السياسة (بادئة اسمها) ولا يحذف أحدث نسخة سليمة، وفشله لا يُفشل التشغيل.
 *  - النسخ اليدوي السريع (بلا سياسة) لا احتفاظ تلقائي له أبداً.
 * الدقة تقريبية (دورة WorkManager 15 دقيقة + Doze).
 */
@Singleton
class BackupPolicyRunner @Inject constructor(
    private val store: BackupPolicyStore,
    private val um: UmBackupService,
    private val router: RouterBackupService,
    private val folder: LocalBackupFolder,
    private val routerState: IRouterStateManager,
    private val clock: DbClock,
    private val events: BackupPolicyEventSink
) {
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val _runningIds = MutableStateFlow<Set<String>>(emptySet())
    /** للعرض فقط (مركز المهام): ما يُنفَّذ الآن فعلاً في هذه العملية. */
    val runningIds: StateFlow<Set<String>> = _runningIds.asStateFlow()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** يستدعيه العامل الدوري: ينفّذ كل موعد مستحق. */
    suspend fun runDue() {
        val now = clock.now()
        val due = store.policies.value.filter { PolicyMath.pendingSlot(it, now, zone) != null }
        if (due.isEmpty()) return
        val connected = withTimeoutOrNull(CONNECT_WAIT_MS) { routerState.status.first { it.state == RouterConnectionState.CONNECTED } } != null
        for (p in due) runScheduled(p.id, connected)
    }

    private suspend fun runScheduled(id: String, connected: Boolean) {
        val p = store.get(id) ?: return
        val now = clock.now()
        val slot = PolicyMath.pendingSlot(p, now, zone) ?: return
        val skipped = PolicyMath.skippedBefore(p, slot, zone)
        if (skipped > 0 && p.noteLoggedSlot != slot) record(p, PolicyRun(p.id, p.name, now, now, slot, PolicyTrigger.SCHEDULED, PolicyRunStatus.MISSED, message = "$skipped earlier slot(s) were missed; only the latest runs"))
        if (!connected) {
            if (PolicyMath.onceExpired(p, slot, now)) {
                record(p, PolicyRun(p.id, p.name, now, now, slot, PolicyTrigger.SCHEDULED, PolicyRunStatus.MISSED, message = "one-time backup expired: router unreachable for 24h"))
                store.updatePolicy(id) { it.copy(lastDoneSlot = slot) }
                return
            }
            if (p.noteLoggedSlot != slot) {
                record(p, PolicyRun(p.id, p.name, now, now, slot, PolicyTrigger.SCHEDULED, PolicyRunStatus.SKIPPED_OFFLINE, message = "router unreachable; postponed and will retry"))
                store.updatePolicy(id) { it.copy(noteLoggedSlot = slot) }
            }
            return
        }
        val run = execute(p, slot, PolicyTrigger.SCHEDULED) ?: return
        when (run.status) {
            PolicyRunStatus.SKIPPED_OFFLINE, PolicyRunStatus.SKIPPED_BUSY -> Unit
            PolicyRunStatus.SUCCESS, PolicyRunStatus.PARTIAL, PolicyRunStatus.MISSED -> store.updatePolicy(id) { it.copy(lastDoneSlot = slot, attempts = 0, attemptSlot = 0) }
            PolicyRunStatus.FAILED -> store.updatePolicy(id) { cur ->
                val n = (if (cur.attemptSlot == slot) cur.attempts else 0) + 1
                if (n >= MAX_ATTEMPTS) cur.copy(lastDoneSlot = slot, attempts = 0, attemptSlot = 0) else cur.copy(attemptSlot = slot, attempts = n)
            }
        }
    }

    /** تنفيذ يدوي فوري لسياسة محفوظة (يعمل حتى لو كانت معطّلة) ولا يمسّ موعداً مجدولاً. */
    suspend fun runNow(id: String): PolicyRun? = store.get(id)?.let { execute(it, 0L, PolicyTrigger.MANUAL) }

    /** نسخ يدوي سريع من قالب بلا حفظ سياسة: ملفاته بادئتها man- ولا يطالها الاحتفاظ التلقائي. */
    suspend fun runAdHoc(name: String, kinds: Set<BackupKind>, destinations: BackupDestinations, options: PolicyOptions): PolicyRun? =
        execute(BackupPolicy(id = ADHOC_ID, name = name, kinds = kinds, destinations = destinations, options = options, schedule = PolicySchedule(PolicyFrequency.MANUAL)), 0L, PolicyTrigger.MANUAL)

    private suspend fun execute(p: BackupPolicy, slot: Long, trigger: PolicyTrigger): PolicyRun? {
        val started = clock.now()
        if (!running.add(p.id)) {
            return if (trigger == PolicyTrigger.MANUAL) record(p, PolicyRun(p.id, p.name, started, started, slot, trigger, PolicyRunStatus.SKIPPED_BUSY, message = "previous run still in progress")) else null
        }
        _runningIds.update { it + p.id }
        try {
            val outcomes = ArrayList<CopyOutcome>()
            var offline = false; var busy = false
            for (kind in p.kinds.sortedBy { it.ordinal }) {
                try {
                    outcomes += runKind(p, kind, slot, trigger)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DbBackupException) {
                    if (e.code == DbErr.NOT_CONNECTED) offline = true
                    if (e.code == DbErr.BUSY) busy = true
                    outcomes += CopyOutcome(kind, primaryLocation(kind), false, error = "${e.code}: ${e.message}".take(220))
                } catch (e: Exception) {
                    outcomes += CopyOutcome(kind, primaryLocation(kind), false, error = (e.message ?: e.javaClass.simpleName).take(220))
                }
            }
            val ok = outcomes.count { it.ok }
            val status = when {
                outcomes.isNotEmpty() && ok == outcomes.size -> PolicyRunStatus.SUCCESS
                ok > 0 -> PolicyRunStatus.PARTIAL
                offline -> PolicyRunStatus.SKIPPED_OFFLINE
                busy -> PolicyRunStatus.SKIPPED_BUSY
                else -> PolicyRunStatus.FAILED
            }
            val msg = outcomes.firstOrNull { !it.ok }?.error.orEmpty()
            val transient = status == PolicyRunStatus.SKIPPED_OFFLINE || status == PolicyRunStatus.SKIPPED_BUSY
            // موعد مؤجَّل يتكرر كل دورة: يُسجَّل مرة واحدة لكل موعد (واليدوي يُسجَّل دائماً)
            val persist = trigger == PolicyTrigger.MANUAL || !transient || p.noteLoggedSlot != slot
            if (trigger == PolicyTrigger.SCHEDULED && transient && persist) store.updatePolicy(p.id) { it.copy(noteLoggedSlot = slot) }
            val run = PolicyRun(p.id, p.name, started, clock.now(), slot, trigger, status, outcomes, msg)
            return record(p, run, persist)
        } finally { running.remove(p.id); _runningIds.update { it - p.id } }
    }

    private fun primaryLocation(kind: BackupKind) = if (kind == BackupKind.UM_DATABASE) CopyLocation.DEVICE_VAULT else CopyLocation.ROUTER

    private suspend fun runKind(p: BackupPolicy, kind: BackupKind, slot: Long, trigger: PolicyTrigger): List<CopyOutcome> =
        if (kind == BackupKind.UM_DATABASE) runUm(p, trigger, slot) else runRouterFile(p, kind)

    // ───────────── قاعدة User Manager ─────────────

    private suspend fun runUm(p: BackupPolicy, trigger: PolicyTrigger, slot: Long): List<CopyOutcome> {
        val type = if (trigger == PolicyTrigger.SCHEDULED) BackupType.SCHEDULED else BackupType.MANUAL
        val key = if (trigger == PolicyTrigger.SCHEDULED && slot > 0) PolicyMath.slotKey(p.id, slot) else null
        // الملف المؤقت على الراوتر يُحذف دائماً: نسخ UM لا تُحفظ على الراوتر بل في المخزن المشفّر
        val rec = um.create(type, key, deleteRouterCopy = true).record
        val out = mutableListOf(CopyOutcome(BackupKind.UM_DATABASE, CopyLocation.DEVICE_VAULT, true, rec.name, rec.sizeBytes, rosVersion = rec.routerOsVersion))
        val local = p.destinations.local
        if (local.enabled) out += exportUm(p, rec, local)
        if (local.enabled && p.id != ADHOC_ID) runCatching { retainLocal(p, BackupKind.UM_DATABASE, local.treeUri) }
        return out
    }

    private suspend fun exportUm(p: BackupPolicy, rec: BackupRecord, local: LocalDestination): CopyOutcome {
        val name = PolicyNames.umLocalFile(adhocAware(p), rec.name)
        return try {
            if (folder.list(local.treeUri).any { it.name.equals(name, ignoreCase = true) }) {
                CopyOutcome(BackupKind.UM_DATABASE, CopyLocation.LOCAL_FOLDER, true, name, rec.sizeBytes)     // نُسخ سابقاً (إعادة موعد)
            } else {
                val (doc, actual, out) = folder.create(local.treeUri, name)
                try { out.use { um.export(rec.id, it) } } catch (e: Exception) { folder.delete(doc); throw e }
                CopyOutcome(BackupKind.UM_DATABASE, CopyLocation.LOCAL_FOLDER, true, actual, rec.sizeBytes)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            CopyOutcome(BackupKind.UM_DATABASE, CopyLocation.LOCAL_FOLDER, false, name, error = describe(e))
        }
    }

    // ───────────── .backup / .rsc ─────────────

    private suspend fun runRouterFile(p: BackupPolicy, kind: BackupKind): List<CopyOutcome> {
        val info = router.info()
        val dest = p.destinations.router
        val keepOnRouter = dest.enabled
        // وجهة الراوتر المؤقتة (حين الحفظ على الهاتف فقط): الوحدة الدائمة إن وُجدت
        val dir = if (keepOnRouter) dest.directory else RouterStorageRules.defaultPath(info.storage)
        val rootSub = keepOnRouter && dest.storage.isBlank() && dest.subfolder.isNotBlank()
        if (dir.isNotEmpty() && RouterStorageRules.resolveUnit(dir, info.storage, rootSub) == null)
            throw DbBackupException(DbErr.NOT_FOUND, "storage '$dir' is not available on the router")

        val host = routerState.status.value.config.host
        val at = Instant.ofEpochMilli(clock.now()).atZone(zone).toLocalDateTime()
        val taken = router.list().map { RouterBackupRules.baseName(it.name) }
        val base = RouterBackupRules.unique(PolicyNames.routerBase(adhocAware(p), kind, host, at), taken)
        val file = when (kind) {
            BackupKind.ROUTER_BINARY -> router.createBackup(base, null, dir, null, rootSub)
            else -> router.exportConfig(base, p.options.includeSensitive, dir, null, rootSub)
        }
        store.updateSnapshot { it.copy(lastConfigBackupMillis = clock.now(), rosVersion = info.rosVersion, freeBytes = info.freeBytes, atMillis = clock.now()) }

        val out = ArrayList<CopyOutcome>()
        var localOk = false
        val local = p.destinations.local
        if (local.enabled) {
            val o = copyToLocal(file, kind, local.treeUri, info.rosVersion)
            localOk = o.ok; out += o
        }
        if (keepOnRouter || !localOk) {
            // الراوتر وجهة مختارة، أو نسخة الهاتف فشلت فنُبقي نسخة الراوتر كي لا تبقى بلا أي نسخة
            out.add(0, CopyOutcome(kind, CopyLocation.ROUTER, true, file.name, file.sizeBytes ?: 0L, rosVersion = info.rosVersion))
        } else {
            // الهاتف فقط وتمّ التحقق: الملف المؤقت على الراوتر يُحذف
            runCatching { router.delete(listOf(file)) }
        }
        if (p.id != ADHOC_ID) {
            if (keepOnRouter) runCatching { retainRouter(p, kind, dir, info) }
            if (local.enabled) runCatching { retainLocal(p, kind, local.treeUri) }
        }
        return out
    }

    private suspend fun copyToLocal(file: RouterBackupFile, kind: BackupKind, treeUri: String, ros: String): CopyOutcome {
        val want = file.name.substringAfterLast('/')
        return try {
            val (doc, name, out) = folder.create(treeUri, want)
            try {
                val r = out.use { router.download(file, it) }
                if (file.sizeBytes != null && r.sizeBytes != file.sizeBytes) throw DbBackupException(DbErr.VERIFY, "saved ${r.sizeBytes} bytes, router has ${file.sizeBytes}")
                CopyOutcome(kind, CopyLocation.LOCAL_FOLDER, true, name, r.sizeBytes, rosVersion = ros)
            } catch (e: Exception) { folder.delete(doc); throw e }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            CopyOutcome(kind, CopyLocation.LOCAL_FOLDER, false, want, error = describe(e))
        }
    }

    /** نسخة موجودة على الراوتر إلى المجلد المحلي (من المكتبة). يرمي عند الفشل ويحذف الجزء المكتوب. */
    suspend fun copyRouterFileToLocal(file: RouterBackupFile, treeUri: String): String {
        val kind = if (file.kind == RouterFileKind.BINARY) BackupKind.ROUTER_BINARY else BackupKind.ROUTER_SCRIPT
        val o = copyToLocal(file, kind, treeUri, "")
        if (!o.ok) throw DbBackupException(DbErr.TRANSFER, o.error)
        return o.name
    }

    // ───────────── الاحتفاظ ─────────────

    private suspend fun retainRouter(p: BackupPolicy, kind: BackupKind, dir: String, info: RouterBackupInfo) {
        val own = router.list().filter { f ->
            val k = if (f.kind == RouterFileKind.BINARY) BackupKind.ROUTER_BINARY else BackupKind.ROUTER_SCRIPT
            k == kind && f.name.substringBeforeLast('/', "") == dir && PolicyNames.owns(p.id, kind, f.name)
        }
        val copies = own.map { f ->
            val at = PolicyNames.parseStamp(f.name, zone) ?: f.createdAtSeconds?.let { RouterClock.toMillis(it, info.routerNowSeconds, clock.now(), zone) } ?: return   // وقت مجهول: لا حذف
            StoredCopy(f.name, f.name, at, f.sizeBytes ?: 0L)
        }
        val victims = RetentionPlanner.select(copies, p.retention, clock.now()).map { v -> own.first { it.name == v.ref } }
        if (victims.isNotEmpty()) router.delete(victims)
    }

    private suspend fun retainLocal(p: BackupPolicy, kind: BackupKind, treeUri: String) {
        val own = folder.list(treeUri).filter { PolicyNames.owns(p.id, kind, it.name) }
        val copies = own.map { StoredCopy(it.ref, it.name, PolicyNames.parseStamp(it.name, zone) ?: it.modifiedMillis.takeIf { m -> m > 0 } ?: return, it.sizeBytes) }
        RetentionPlanner.select(copies, p.retention, clock.now()).forEach { folder.delete(it.ref) }
    }

    // ───────────── داخلي ─────────────

    private fun adhocAware(p: BackupPolicy): String? = if (p.id == ADHOC_ID) null else p.id

    private fun describe(e: Exception): String = ((e as? DbBackupException)?.let { "${it.code}: ${it.message}" } ?: e.message ?: e.javaClass.simpleName).take(220)

    private suspend fun record(p: BackupPolicy, run: PolicyRun, persist: Boolean = true): PolicyRun {
        if (!persist) return run
        store.addRun(run)
        if (p.id != ADHOC_ID && (run.status != PolicyRunStatus.SKIPPED_BUSY || run.trigger == PolicyTrigger.MANUAL)) {
            store.updatePolicy(p.id) { it.copy(lastRunMillis = run.finishedAtMillis, lastStatus = run.status, lastMessage = run.message.take(200)) }
        }
        if (run.status == PolicyRunStatus.SUCCESS && run.outcomes.any { it.ok && it.kind.isRouterFile }) store.updateSnapshot { it.copy(lastConfigBackupMillis = run.finishedAtMillis) }
        try { events.runFinished(run) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* الإشعار ثانوي */ }
        return run
    }

    companion object {
        const val ADHOC_ID = "adhoc"
        const val MAX_ATTEMPTS = 3
        private const val CONNECT_WAIT_MS = 25_000L
    }
}
