package ps.mgtik.hotspot.data.dbbackup

import android.database.sqlite.SQLiteConstraintException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.data.local.dao.UmBackupDao
import ps.mgtik.hotspot.data.local.dao.UmDbOperationDao
import ps.mgtik.hotspot.data.local.entity.UmBackupEntity
import ps.mgtik.hotspot.data.local.entity.UmDbOperationEntity
import ps.mgtik.hotspot.domain.dbbackup.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomBackupRepo @Inject constructor(private val dao: UmBackupDao) : BackupRepo {
    override fun observe(): Flow<List<BackupRecord>> = dao.observeAll().map { rows -> rows.mapNotNull { it.toDomainOrNull() } }
    override suspend fun all() = dao.getAll().mapNotNull { it.toDomainOrNull() }
    override suspend fun get(id: String) = dao.getById(id)?.toDomainOrNull()
    override suspend fun findBySlot(slotKey: String) = dao.findBySlot(slotKey)?.toDomainOrNull()
    override suspend fun insert(r: BackupRecord): Boolean = try { dao.insert(UmBackupEntity.from(r)); true } catch (e: SQLiteConstraintException) { false }
    override suspend fun update(r: BackupRecord) = dao.update(UmBackupEntity.from(r))
    override suspend fun delete(id: String) = dao.delete(id)
}

@Singleton
class RoomOperationLog @Inject constructor(
    private val dao: UmDbOperationDao,
    private val clock: DbClock
) : OperationLog {
    override suspend fun start(type: OpType, backupName: String?, host: String): Long {
        val id = dao.insert(UmDbOperationEntity(type = type.name, startedAt = clock.now(), durationMs = 0, backupName = backupName, deviceHost = host, result = OpResult.RUNNING.name, error = null))
        dao.trim(KEEP)
        return id
    }
    override suspend fun finish(id: Long, result: OpResult, error: String?, durationMs: Long) = dao.finish(id, result.name, error, durationMs)
    override fun observe(limit: Int): Flow<List<DbOperation>> = dao.observe(limit).map { rows -> rows.mapNotNull { it.toDomainOrNull() } }
    override suspend fun recoverInterrupted() = dao.failRunning()
    private companion object { const val KEEP = 500 }
}
