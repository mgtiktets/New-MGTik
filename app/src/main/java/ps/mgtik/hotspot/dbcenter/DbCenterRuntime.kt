package ps.mgtik.hotspot.dbcenter

import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * قاعدة مُدارة: ملفها وقبضة SQLite الحية. لا نغلق القاعدة ولا نحذف ملفها أبداً (singletons Room مشتركة مع كل التطبيق):
 * كل العمليات تعمل على الاتصال الحي، والاستعادة معاملة ذرّية بدل استبدال الملف.
 */
class ManagedDb(
    val id: DbId,
    val file: File,
    private val handle: () -> SupportSQLiteDatabase,
    /** يُستدعى بعد أي كتابة خام لإيقاظ Flows في Room (invalidationTracker.refreshVersionsAsync). */
    private val onRawWrite: () -> Unit = {}
) {
    val db: SupportSQLiteDatabase get() = handle()
    fun notifyRawWrite() = onRawWrite()
}

class ManagedDatabases(list: List<ManagedDb>) {
    private val map = list.associateBy { it.id }
    val all: List<ManagedDb> get() = map.values.sortedBy { it.id.ordinal }
    operator fun get(id: DbId): ManagedDb = map.getValue(id)
}

data class DbProgress(val phase: String, val done: Long = 0, val total: Long = 0, val db: DbId? = null)

class DbBusyException(val activePhase: String?) : IllegalStateException("another database operation is running: $activePhase")
class DbCenterException(val code: Code, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Code { BLOCKED_BY_POLICY, SCHEMA_MISMATCH, BACKUP_CORRUPT, BACKUP_NOT_FOUND, NO_SPACE, INTEGRITY_FAILED, VERIFY_FAILED, ROLLED_BACK, INVALID_REQUEST, UNSUPPORTED }
}

/**
 * قفل حصري واحد لكل عمليات المركز (تنظيف/نسخ/استعادة/تصدير/صيانة): لا عمليتان معاً (نسخ أثناء استعادة = ضياع بيانات).
 * الطلب الثاني يُرفض فوراً (لا انتظار صامت). مستقل عن [ps.mgtik.hotspot.data.dbbackup.DbOperationGuard] الخاص بقاعدة User Manager على الراوتر.
 */
class DbCenterGuard {
    private val mutex = Mutex()
    private val _active = MutableStateFlow<DbProgress?>(null)
    val active: StateFlow<DbProgress?> = _active.asStateFlow()

    suspend fun <T> exclusive(phase: String, block: suspend (report: (DbProgress) -> Unit) -> T): T {
        if (!mutex.tryLock()) throw DbBusyException(_active.value?.phase)
        try {
            _active.value = DbProgress(phase)
            return block { _active.value = it }
        } finally {
            _active.value = null
            mutex.unlock()
        }
    }
}

/**
 * سجل النشاط المركزي: ملف JSON Lines خارج قواعد البيانات عمداً. لو خُزّن داخل mgtik_core.db لضاع سجل الاستعادة نفسه عند استعادة تلك القاعدة.
 * كل عملية تكتب سطر RUNNING عند البدء وسطراً نهائياً بالمعرّف نفسه؛ القراءة تأخذ آخر سطر لكل معرّف.
 * عملية بقيت RUNNING بعد إعادة التشغيل = انقطعت ⇒ [recoverInterrupted] تحسمها INTERRUPTED.
 */
class ActivityLog(private val file: File, private val clock: () -> Long = { System.currentTimeMillis() }) {

    @Serializable
    private data class Row(
        val id: String, val type: String, val db: String? = null, val startedAt: Long, val durationMs: Long = 0, val result: String,
        val title: String, val bytesBefore: Long? = null, val bytesAfter: Long? = null, val rows: Long? = null, val freed: Long? = null, val detail: String? = null
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    init { file.parentFile?.mkdirs() }

    class Handle internal constructor(val id: String, val type: ActivityType, val db: DbId?, val startedAt: Long, val title: String)

    fun begin(type: ActivityType, db: DbId?, title: String, bytesBefore: Long? = null): Handle {
        val h = Handle(UUID.randomUUID().toString(), type, db, clock(), title)
        append(Row(h.id, type.name, db?.name, h.startedAt, 0, "RUNNING", title, bytesBefore))
        return h
    }

    fun finish(
        h: Handle, result: ActivityResult, bytesBefore: Long? = null, bytesAfter: Long? = null,
        rows: Long? = null, freed: Long? = null, detail: String? = null
    ): ActivityEntry {
        val now = clock()
        val row = Row(h.id, h.type.name, h.db?.name, h.startedAt, (now - h.startedAt).coerceAtLeast(0), result.name, h.title, bytesBefore, bytesAfter, rows, freed, detail?.take(MAX_DETAIL))
        append(row)
        return row.toEntry()
    }

    /** يسجل حدثاً فورياً (تحليل/تحقق) دون begin/finish. */
    fun record(type: ActivityType, db: DbId?, title: String, result: ActivityResult, detail: String? = null, durationMs: Long = 0): ActivityEntry {
        val now = clock()
        val row = Row(UUID.randomUUID().toString(), type.name, db?.name, now - durationMs, durationMs, result.name, title, detail = detail?.take(MAX_DETAIL))
        append(row)
        return row.toEntry()
    }

    fun recoverInterrupted(): Int = synchronized(lock) {
        val stuck = readAll().filter { it.result == RUNNING }
        stuck.forEach { append(Row(it.id, it.type, it.db, it.startedAt, (clock() - it.startedAt).coerceAtLeast(0), ActivityResult.INTERRUPTED.name, it.title, it.bytesBefore, it.bytesAfter, it.rows, it.freed, "process ended before completion")) }
        stuck.size
    }

    private fun append(row: Row) = synchronized(lock) {
        file.appendText(json.encodeToString(row) + "\n")
        if (file.length() > MAX_FILE_BYTES) compact()
    }

    private fun readAll(): List<Row> {
        if (!file.isFile) return emptyList()
        val byId = LinkedHashMap<String, Row>()
        file.forEachLine { line ->
            if (line.isNotBlank()) runCatching { json.decodeFromString<Row>(line) }.getOrNull()?.let { byId.remove(it.id); byId[it.id] = it }
        }
        return byId.values.toList()
    }

    /** يحتفظ بآخر [KEEP] عملية فقط، بكتابة ذرّية (ملف مؤقت ثم rename). */
    private fun compact() {
        val keep = readAll().takeLast(KEEP)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(keep.joinToString("") { json.encodeToString(it) + "\n" })
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }

    private fun Row.toEntry() = ActivityEntry(
        id, runCatching { ActivityType.valueOf(type) }.getOrDefault(ActivityType.MAINTENANCE), db?.let { d -> DbId.entries.firstOrNull { it.name == d } },
        startedAt, durationMs, if (result == RUNNING) ActivityResult.INTERRUPTED else runCatching { ActivityResult.valueOf(result) }.getOrDefault(ActivityResult.FAILED),
        title, bytesBefore, bytesAfter, rows, freed, detail
    )

    fun recent(limit: Int = 200): List<ActivityEntry> = synchronized(lock) { readAll().takeLast(limit).reversed().map { it.toEntry() } }

    private companion object {
        const val RUNNING = "RUNNING"
        const val MAX_FILE_BYTES = 512 * 1024L
        const val KEEP = 1000
        const val MAX_DETAIL = 2000
    }
}
