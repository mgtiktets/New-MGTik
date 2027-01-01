package ps.mgtik.hotspot.ops.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** لا توجد عمليات UPDATE عمداً: السجل التاريخي لا يُعدَّل، يُضاف إليه ويُنظَّف بالسياسة فقط. */
@Dao
interface OpsEventDao {
    @Insert suspend fun insertAll(events: List<OpsEventEntity>)

    @Query("SELECT COUNT(*) FROM ops_events") suspend fun count(): Int
    @Query("SELECT COUNT(*) FROM ops_events") fun observeCount(): Flow<Int>
    @Query("SELECT IFNULL(SUM(size_bytes), 0) FROM ops_events") suspend fun sumSize(): Long

    @Query("SELECT COUNT(*) FROM ops_events WHERE severity >= :minSeverity AND timestamp_ms >= :since")
    fun observeCountSince(minSeverity: Int, since: Long): Flow<Int>

    @Query("SELECT * FROM ops_events ORDER BY timestamp_ms DESC, id DESC LIMIT 1")
    fun observeLatest(): Flow<OpsEventEntity?>

    @Query("SELECT * FROM ops_events ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<OpsEventEntity>

    // ── المشكلات (v2) ──
    @Query("SELECT * FROM ops_events WHERE fingerprint = :fp ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    suspend fun eventsForFingerprint(fp: String, limit: Int): List<OpsEventEntity>

    @Query("SELECT COUNT(*) FROM ops_events WHERE fingerprint = :fp AND timestamp_ms >= :from AND timestamp_ms < :to")
    suspend fun countForFingerprint(fp: String, from: Long, to: Long): Int

    @Query("SELECT * FROM ops_events WHERE correlation_id = :corr ORDER BY timestamp_ms ASC, id ASC LIMIT :limit")
    suspend fun byCorrelation(corr: String, limit: Int): List<OpsEventEntity>

    // ── المراقب (المرحلة 5) ──
    @Query("SELECT * FROM ops_events WHERE id = :id") suspend fun byId(id: Long): OpsEventEntity?

    /**
     * سجل الطلبات: كل ما هو طلب (REQUEST) أو طبقة نقل راوتر (api:) أو سحابة (cloud:). [opPrefix] حرفي بلا حروف بدل (api: / terminal: / cloud:).
     * البحث على اسم العملية ورمز الخطأ، ومعرّف الارتباط بمطابقة تامة. لا بحث في الأجسام هنا (مكلف؛ للمرحلة 7).
     */
    @Query(
        "SELECT * FROM ops_events WHERE (kind = 'REQUEST' OR operation LIKE 'api:%' OR operation LIKE 'cloud:%') " +
            "AND timestamp_ms >= :since AND severity >= :minSeverity AND status IN (:statuses) " +
            "AND (:opPrefix IS NULL OR operation LIKE :opPrefix || '%') " +
            "AND (:minDuration IS NULL OR duration_ms >= :minDuration) " +
            "AND (:kind = 0 " +
            "OR (:kind = 1 AND operation LIKE 'api:%' AND operation NOT LIKE 'api:print%' AND operation NOT LIKE 'api:raw %' " +
            "AND operation != 'api:execute' AND operation != 'api:rate-limited') " +
            "OR (:kind = 2 AND (operation LIKE 'api:print%' OR operation LIKE 'api:raw %'))) " +
            "AND (:q IS NULL OR operation LIKE '%' || :q || '%' ESCAPE '\\' OR error_code LIKE '%' || :q || '%' ESCAPE '\\' OR correlation_id = :qExact) " +
            "ORDER BY timestamp_ms DESC, id DESC LIMIT :limit"
    )
    fun observeRequests(
        since: Long, minSeverity: Int, statuses: List<String>, opPrefix: String?, minDuration: Long?, q: String?, qExact: String?, limit: Int, kind: Int
    ): Flow<List<OpsEventEntity>>

    /**
     * الخط الزمني الموحد: كل الأنواع والمصادر (أوامر، طلبات، أخطاء، انهيارات، ANR، أحداث نظام).
     * البحث الأساسي في العملية ورمز الخطأ ورسالته ومعرّف الارتباط؛ و[qBodies] (غير null) يضيف البحث في أجسام الطلب/الاستجابة
     * (أبطأ، ولذلك بمفتاح صريح من المستخدم).
     */
    @Query(
        "SELECT * FROM ops_events WHERE timestamp_ms >= :since AND severity >= :minSeverity AND source IN (:sources) " +
            "AND (:q IS NULL OR operation LIKE '%' || :q || '%' ESCAPE '\\' OR error_code LIKE '%' || :q || '%' ESCAPE '\\' " +
            "OR error_message LIKE '%' || :q || '%' ESCAPE '\\' OR correlation_id = :qExact " +
            "OR (:qBodies IS NOT NULL AND (request_body LIKE '%' || :qBodies || '%' ESCAPE '\\' OR response_body LIKE '%' || :qBodies || '%' ESCAPE '\\'))) " +
            "ORDER BY timestamp_ms DESC, id DESC LIMIT :limit"
    )
    fun observeTimeline(since: Long, minSeverity: Int, sources: List<String>, q: String?, qExact: String?, qBodies: String?, limit: Int): Flow<List<OpsEventEntity>>

    /** لقطة واحدة (غير تفاعلية) لأحداث التصدير، الأحدث أولاً. */
    @Query("SELECT * FROM ops_events WHERE timestamp_ms >= :since AND severity >= :minSeverity AND source IN (:sources) ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    suspend fun exportEvents(since: Long, minSeverity: Int, sources: List<String>, limit: Int): List<OpsEventEntity>

    @Query("SELECT MIN(timestamp_ms) FROM ops_events") suspend fun oldestTimestamp(): Long?
    @Query("SELECT COUNT(*) FROM ops_events WHERE severity >= :minSeverity") suspend fun countFrom(minSeverity: Int): Int
    @Query("DELETE FROM ops_events") suspend fun deleteAllEvents(): Int

    @Query("SELECT COUNT(*) FROM ops_events WHERE (operation LIKE 'api:%' OR operation LIKE 'cloud:%') AND status IN ('FAILED', 'TIMEOUT') AND timestamp_ms >= :since")
    fun observeFailedRequestsSince(since: Long): Flow<Int>

    /** أحدث أحداث عملية بعينها (الأحدث أولاً): لوحة المهام تلخّص منها حالة كل مهمة. */
    @Query("SELECT * FROM ops_events WHERE operation = :operation ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    fun observeByOperation(operation: String, limit: Int): Flow<List<OpsEventEntity>>

    @Query("SELECT COUNT(*) FROM ops_events WHERE operation LIKE 'cloud:%' AND timestamp_ms >= :since")
    fun observeCloudCountSince(since: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM ops_events WHERE operation LIKE 'cloud:%' AND status IN ('FAILED', 'TIMEOUT') AND timestamp_ms >= :since")
    fun observeCloudFailedSince(since: Long): Flow<Int>

    @Query("SELECT AVG(duration_ms) FROM ops_events WHERE (operation LIKE 'api:%' OR operation LIKE 'cloud:%') AND status = 'SUCCESS' AND duration_ms IS NOT NULL AND timestamp_ms >= :since")
    fun observeAvgLatencySince(since: Long): Flow<Double?>

    // ── الاحتفاظ ──
    @Query("DELETE FROM ops_events WHERE severity < :keepLongFrom AND timestamp_ms < :cutoff")
    suspend fun deleteNormalOlderThan(keepLongFrom: Int, cutoff: Long): Int

    @Query("DELETE FROM ops_events WHERE timestamp_ms < :cutoff")
    suspend fun deleteAllOlderThan(cutoff: Long): Int

    @Query("DELETE FROM ops_events WHERE id IN (SELECT id FROM ops_events WHERE severity < :keepLongFrom ORDER BY timestamp_ms ASC, id ASC LIMIT :n)")
    suspend fun deleteOldestNormal(keepLongFrom: Int, n: Int): Int

    @Query("DELETE FROM ops_events WHERE id IN (SELECT id FROM ops_events ORDER BY timestamp_ms ASC, id ASC LIMIT :n)")
    suspend fun deleteOldest(n: Int): Int
}

@Dao
interface TerminalDao {
    @Insert suspend fun insertHistory(e: TerminalHistoryEntity): Long

    /** قائمة السجل (بلا نص النتيجة). [q] منقّى من محارف LIKE ومعمّم بـ ESCAPE؛ [inOutput] = 1 يبحث في النتائج أيضاً. */
    @Query(
        "SELECT id, command, started_at, status, duration_ms, correlation_id, batch_id, message, error_code, transport, affected, total, failures, output_truncated, " +
            "(output IS NOT NULL AND length(output) > 0) AS has_output FROM terminal_history " +
            "WHERE (:onlyFailed = 0 OR status != 'SUCCESS') AND (:onlySuccess = 0 OR status = 'SUCCESS') AND started_at >= :since AND (:q = '' OR command LIKE '%' || :q || '%' ESCAPE '\\' OR message LIKE '%' || :q || '%' ESCAPE '\\' " +
            "OR (:inOutput = 1 AND output LIKE '%' || :q || '%' ESCAPE '\\')) ORDER BY id DESC LIMIT :limit"
    )
    suspend fun searchHistory(q: String, inOutput: Int, onlyFailed: Int, limit: Int, onlySuccess: Int, since: Long): List<TerminalHistoryRow>

    @Query("SELECT * FROM terminal_history WHERE id = :id")
    suspend fun historyById(id: Long): TerminalHistoryEntity?

    @Query("SELECT * FROM terminal_history WHERE correlation_id = :correlationId ORDER BY CASE WHEN status = 'CHECK_FAILED' THEN 1 ELSE 0 END, id DESC LIMIT 1")
    suspend fun historyByCorrelation(correlationId: String): TerminalHistoryEntity?

    @Query("DELETE FROM terminal_history WHERE id = :id") suspend fun deleteHistory(id: Long)

    @Query("SELECT COALESCE(SUM(length(output)), 0) FROM terminal_history")
    suspend fun totalOutputChars(): Long

    /** يُسقط نتائج أقدم [n] سجل يحمل نتيجة (يبقى الأمر وحالته) حين يتجاوز مجموع النتائج السقف. */
    @Query("UPDATE terminal_history SET output = NULL, output_truncated = 1 WHERE id IN (SELECT id FROM terminal_history WHERE output IS NOT NULL ORDER BY id ASC LIMIT :n)")
    suspend fun dropOldestOutputs(n: Int)

    @Query("DELETE FROM terminal_history WHERE id NOT IN (SELECT id FROM terminal_history ORDER BY id DESC LIMIT :keep)")
    suspend fun trimHistory(keep: Int): Int

    @Query("DELETE FROM terminal_history") suspend fun clearHistory()

    @Query("SELECT * FROM terminal_snippets ORDER BY created_at DESC")
    fun observeSnippets(): Flow<List<TerminalSnippetEntity>>

    @Insert suspend fun insertSnippet(e: TerminalSnippetEntity): Long

    @Query("DELETE FROM terminal_snippets WHERE id = :id") suspend fun deleteSnippet(id: Long)
}

@Dao
interface OpsIssueDao {
    @Query("SELECT * FROM ops_issues WHERE fingerprint = :fp") suspend fun get(fp: String): IssueEntity?
    @Query("SELECT * FROM ops_issues WHERE fingerprint = :fp") fun observe(fp: String): Flow<IssueEntity?>

    /** REPLACE (لا UPSERT: غير متاح قبل API 30). لا مفاتيح أجنبية على هذا الجدول فلا أثر جانبي للحذف الضمني. */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(i: IssueEntity)

    @Query(
        "SELECT * FROM ops_issues WHERE status IN (:statuses) AND category IN (:categories) AND severity >= :minSeverity " +
            "AND last_seen_ms >= :since AND (:q IS NULL OR title LIKE '%' || :q || '%' ESCAPE '\\') " +
            "ORDER BY last_seen_ms DESC LIMIT :limit"
    )
    fun observeFiltered(statuses: List<String>, categories: List<String>, minSeverity: Int, since: Long, q: String?, limit: Int): Flow<List<IssueEntity>>

    @Query("SELECT COUNT(*) FROM ops_issues WHERE status IN (:statuses)") fun observeCountByStatus(statuses: List<String>): Flow<Int>

    @Query("SELECT count FROM ops_issue_versions WHERE fingerprint = :fp AND app_version = :v") suspend fun versionCount(fp: String, v: String): Int?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putVersion(v: IssueVersionEntity)
    @Query("SELECT * FROM ops_issue_versions WHERE fingerprint = :fp ORDER BY count DESC, app_version DESC") suspend fun versions(fp: String): List<IssueVersionEntity>

    @Insert suspend fun addTimeline(t: IssueTimelineEntity)
    @Query("SELECT * FROM ops_issue_timeline WHERE fingerprint = :fp ORDER BY timestamp_ms ASC, id ASC") suspend fun timeline(fp: String): List<IssueTimelineEntity>

    @Query("UPDATE ops_issues SET note = :note WHERE fingerprint = :fp") suspend fun setNote(fp: String, note: String?): Int

    // ── الاحتفاظ بالملخصات: أطول من الأحداث لأنها صغيرة وتحمل حالة المطوّر ──
    @Query("SELECT COUNT(*) FROM ops_issues") suspend fun countAll(): Int
    @Query("SELECT * FROM ops_issues WHERE last_seen_ms >= :since ORDER BY last_seen_ms DESC LIMIT :limit") suspend fun listSince(since: Long, limit: Int): List<IssueEntity>
    @Query("DELETE FROM ops_issues") suspend fun deleteAllIssues(): Int
    @Query("DELETE FROM ops_issues WHERE last_seen_ms < :cutoff") suspend fun deleteOlderThan(cutoff: Long): Int
    @Query("DELETE FROM ops_issue_versions WHERE fingerprint NOT IN (SELECT fingerprint FROM ops_issues)") suspend fun deleteOrphanVersions(): Int
    @Query("DELETE FROM ops_issue_timeline WHERE fingerprint NOT IN (SELECT fingerprint FROM ops_issues)") suspend fun deleteOrphanTimeline(): Int
}

@Dao
interface TerminalScheduleDao {
    @Query("SELECT * FROM terminal_schedules ORDER BY id DESC") fun observeAll(): Flow<List<TerminalScheduleEntity>>
    @Query("SELECT * FROM terminal_schedules ORDER BY id ASC") suspend fun all(): List<TerminalScheduleEntity>
    @Insert suspend fun insert(e: TerminalScheduleEntity): Long
    @Query("DELETE FROM terminal_schedules WHERE id = :id") suspend fun delete(id: Long)
    @Query("UPDATE terminal_schedules SET enabled = :enabled, disabled_reason = NULL WHERE id = :id") suspend fun setEnabled(id: Long, enabled: Boolean)
    @Query("UPDATE terminal_schedules SET enabled = 0, disabled_reason = :reason WHERE id = :id") suspend fun disable(id: Long, reason: String)
    @Query("UPDATE terminal_schedules SET last_run_at = :at, last_status = :status, last_message = :message, last_output = :output WHERE id = :id")
    suspend fun recordRun(id: Long, at: Long, status: String, message: String?, output: String?)
    @Query("UPDATE terminal_schedules SET last_status = 'UNREACHABLE', last_message = :message WHERE id = :id") suspend fun recordUnreachable(id: Long, message: String?)
}
