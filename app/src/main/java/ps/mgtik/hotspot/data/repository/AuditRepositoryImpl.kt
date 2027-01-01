package ps.mgtik.hotspot.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.local.dao.AuditLogDao
import ps.mgtik.hotspot.data.local.entity.AuditLogEntity
import ps.mgtik.hotspot.data.mapping.SyncErrorReporter
import ps.mgtik.hotspot.domain.model.AuditLog
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.repository.IAuthRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * AuditRepositoryImpl - تنفيذ سجلات التدقيق الهندسي والعملياتي (§10).
 */
@Singleton
class AuditRepositoryImpl @Inject constructor(
    private val auditLogDao: AuditLogDao,
    private val authRepository: IAuthRepository,
    private val reporter: SyncErrorReporter
) : IAuditRepository {

    override fun getLogs(severity: LogSeverity?): Flow<List<AuditLog>> {
        val flow = if (severity == null) {
            auditLogDao.getAllLogs()
        } else {
            auditLogDao.getLogsBySeverity(severity.name)
        }
        return flow.map { entities ->
            entities.mapNotNull { e ->
                // لا يُبلَّغ هنا بسجل تدقيق مرفوض عبر audit_log نفسها دون حارس: المُبلِّغ يكرر مرة لكل معرّف
                e.toDomainOrNull() ?: run { reporter.rejected("audit_log", e.id, "unknown severity '${e.severity}'"); null }
            }
        }
    }

    override suspend fun getLogsForUser(username: String, recordUuid: String?, limit: Int): List<AuditLog> {
        val name = username.trim()
        if (name.isEmpty() || limit <= 0) return emptyList()
        // الاحتواء النصي أوسع من «الكلمة الكاملة» (ali داخل khalid): نقرأ دفعات من المجموعة الفوقية ونصفّي بدقة حتى يكتمل الحد أو تنتهي أو نبلغ سقف المسح
        val out = ArrayList<AuditLog>()
        var offset = 0
        while (out.size < limit && offset < MAX_SCAN) {
            val batch = auditLogDao.findForUser(name, recordUuid.orEmpty(), BATCH, offset)
            if (batch.isEmpty()) break
            out += ps.mgtik.hotspot.domain.usecase.UserAuditFilter.filter(batch.mapNotNull { it.toDomainOrNull() }, name, recordUuid, limit - out.size)
            offset += batch.size
            if (batch.size < BATCH) break
        }
        return out
    }

    override suspend fun logAction(action: String, detail: String, severity: LogSeverity): AppResult<Unit> {
        val user = authRepository.getCurrentUser()
        val log = AuditLog(
            action = action,
            detail = detail,
            userId = user?.uid ?: "system",
            severity = severity
        )
        auditLogDao.insertLog(AuditLogEntity.fromDomain(log))
        return AppResult.Success(Unit)
    }

    override suspend fun pruneInfoLogs(infoDays: Int): Int =
        auditLogDao.deleteOldInfoLogs(System.currentTimeMillis() - infoDays * 24 * 60 * 60 * 1000L)

    override suspend fun clearOldLogs(days: Int): AppResult<Unit> {
        val timestamp = System.currentTimeMillis() - (days * 24 * 60 * 60 * 1000L)
        auditLogDao.deleteOldLogs(timestamp)
        return AppResult.Success(Unit)
    }

    private companion object {
        const val BATCH = 200
        const val MAX_SCAN = 2_000
    }
}
