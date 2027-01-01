package ps.mgtik.hotspot.dbcenter

import java.io.File

/**
 * الصيانة الفعلية لـ SQLite/Room. لا عمليات شكلية: كل إجراء له شرط جدوى ويُقاس أثره (حجم الملف + WAL قبل/بعد، والمدة).
 *  - فحص السلامة: quick_check خفيف أو integrity_check كامل (+ foreign_key_check).
 *  - WAL checkpoint(TRUNCATE): يعيد ملف -wal إلى الصفر (يفيد حين يكبر WAL).
 *  - PRAGMA optimize: يحدّث إحصاءات المخطط حيث يلزم فقط (أخف من ANALYZE الكامل).
 *  - REINDEX: يُقترح فقط عند وجود أخطاء فهارس في فحص السلامة.
 *  - VACUUM: الوحيد الذي يُصغّر الملف فعلاً؛ ثقيل ويحجب الكتابة طوال تنفيذه، لذا مشروط بنسبة صفحات حرة وبمساحة قرص ≥ 2× الحجم.
 * لا ينشئ فهارس ولا يعدّل مخطط Room (Room يتحقق من تطابق الفهارس عند الفتح؛ فهرس إضافي يدوي يكسر الفتح).
 */
class OptimizeEngine(
    private val dbs: ManagedDatabases,
    private val inspector: SqliteInspector,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    data class Eligibility(val ok: Boolean, val reason: LText)

    fun vacuumEligibility(id: DbId, minFreeRatio: Double = VACUUM_MIN_RATIO): Eligibility {
        val m = dbs[id]; val st = inspector.dbStat(m.db, id, m.file)
        if (st.freeBytes < MIN_FREE_BYTES || st.fragmentation < minFreeRatio) return Eligibility(false,
            LText("لا جدوى: الصفحات الحرة ${st.freeBytes / 1024} KB (${(st.fragmentation * 100).toInt()}%) أقل من العتبة.", "Not worthwhile: free pages ${st.freeBytes / 1024} KB (${(st.fragmentation * 100).toInt()}%) below threshold."))
        val disk = m.file.parentFile?.usableSpace ?: 0L
        if (disk < (st.fileBytes + st.walBytes) * 2 + MIN_FREE_BYTES) return Eligibility(false, LText("المساحة الحرة على القرص لا تكفي (يلزم ضعف حجم القاعدة).", "Not enough free disk space (twice the database size is required)."))
        return Eligibility(true, LText("يوفّر حتى ${st.freeBytes / 1024} KB.", "Can reclaim up to ${st.freeBytes / 1024} KB."))
    }

    fun run(action: MaintenanceAction, id: DbId): MaintenanceOutcome {
        val m = dbs[id]; val db = m.db
        val before = inspector.dbStat(db, id, m.file).totalBytes
        val t0 = clock()
        var ok = true; val detail: String
        when (action) {
            MaintenanceAction.QUICK_CHECK, MaintenanceAction.FULL_INTEGRITY_CHECK -> {
                val problems = inspector.integrityProblems(db, full = action == MaintenanceAction.FULL_INTEGRITY_CHECK)
                val fk = inspector.foreignKeyViolations(db)
                ok = problems.isEmpty() && fk.isEmpty()
                detail = if (ok) "ok" else buildString {
                    if (problems.isNotEmpty()) append("integrity: ${problems.take(5).joinToString("; ")}")
                    if (fk.isNotEmpty()) { if (isNotEmpty()) append(" | "); append("foreign keys: ${fk.size} violations, e.g. ${fk.take(3).joinToString { it.table + "→" + it.parent }}") }
                }
            }
            MaintenanceAction.WAL_CHECKPOINT -> {
                val mode = inspector.pragmaString(db, "journal_mode")
                if (!mode.equals("wal", true)) { detail = "journal_mode=$mode: no WAL to checkpoint" }
                else detail = db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { c -> if (c.moveToFirst()) { ok = c.getInt(0) == 0; "busy=${c.getInt(0)} log=${c.getInt(1)} checkpointed=${c.getInt(2)}" } else "no result" }
            }
            MaintenanceAction.ANALYZE -> { db.execSQL("PRAGMA optimize"); detail = "planner statistics refreshed where needed" }
            MaintenanceAction.REINDEX -> { db.execSQL("REINDEX"); detail = "all indexes rebuilt" }
            MaintenanceAction.VACUUM -> {
                val el = vacuumEligibility(id, minFreeRatio = 0.0)
                if (!el.ok && inspector.dbStat(db, id, m.file).freeBytes < MIN_FREE_BYTES) throw DbCenterException(DbCenterException.Code.BLOCKED_BY_POLICY, el.reason.en)
                if (!el.ok) throw DbCenterException(DbCenterException.Code.NO_SPACE, el.reason.en)
                if (inspector.pragmaString(db, "journal_mode").equals("wal", true)) db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
                db.execSQL("VACUUM")
                detail = "database file rebuilt"
            }
            MaintenanceAction.CREATE_BACKUP -> throw DbCenterException(DbCenterException.Code.INVALID_REQUEST, "backup is handled by the backup engine")
        }
        m.notifyRawWrite()
        val after = inspector.dbStat(db, id, m.file).totalBytes
        return MaintenanceOutcome(action, id, ok, before, after, clock() - t0, detail)
    }

    private companion object { const val VACUUM_MIN_RATIO = 0.20; const val MIN_FREE_BYTES = 512L * 1024 }
}
