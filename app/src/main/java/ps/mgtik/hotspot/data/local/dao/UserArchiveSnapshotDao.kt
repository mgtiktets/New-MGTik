package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import ps.mgtik.hotspot.data.local.entity.UserArchiveSnapshotEntity

/**
 * أرشيف المستخدمين المحلي (Room فقط، لا سحابة). الصفحات بمؤشّر (archived_at, archive_id) تنازلياً:
 * الترتيب الثانوي بالمعرّف يمنع تخطّي لقطات تشترك في اللحظة نفسها. القوائم والعدّ لا يشملان إلا اللقطات المؤكَّدة.
 */
@Dao
interface UserArchiveSnapshotDao {
    /** إدراج/استبدال: إعادة تنفيذ الأرشفة لا تُنتج نسخة ثانية (المفتاح = معرّف السجل). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserArchiveSnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<UserArchiveSnapshotEntity>)

    @Query("UPDATE user_archive_snapshots SET finalized = 1 WHERE archive_id IN (:archiveIds)")
    suspend fun markFinalizedAll(archiveIds: List<String>): Int

    @Query("SELECT archive_id FROM user_archive_snapshots WHERE finalized = 1 AND archive_id IN (:archiveIds)")
    suspend fun finalizedIds(archiveIds: List<String>): List<String>

    @Query("SELECT * FROM user_archive_snapshots WHERE archive_id = :archiveId LIMIT 1")
    suspend fun get(archiveId: String): UserArchiveSnapshotEntity?

    @Query("UPDATE user_archive_snapshots SET finalized = 1 WHERE archive_id = :archiveId")
    suspend fun markFinalized(archiveId: String): Int

    @Query("SELECT * FROM user_archive_snapshots WHERE finalized = 1 ORDER BY archived_at DESC, archive_id DESC LIMIT :limit")
    suspend fun firstPage(limit: Int): List<UserArchiveSnapshotEntity>

    @Query(
        "SELECT * FROM user_archive_snapshots WHERE finalized = 1 AND (archived_at < :archivedAt OR (archived_at = :archivedAt AND archive_id < :archiveId))" +
            " ORDER BY archived_at DESC, archive_id DESC LIMIT :limit"
    )
    suspend fun pageAfter(archivedAt: Long, archiveId: String, limit: Int): List<UserArchiveSnapshotEntity>

    @Query("SELECT COUNT(*) FROM user_archive_snapshots WHERE finalized = 1")
    suspend fun countFinalized(): Long

    /** اسم الدخول محجوز بأرشيف (مؤكَّد أو قيد الإنهاء): الأرشفة لا تحذف الحساب من الراوتر. */
    @Query("SELECT EXISTS(SELECT 1 FROM user_archive_snapshots WHERE router_username = :routerUsername)")
    suspend fun usernameExists(routerUsername: String): Boolean
}
