package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import ps.mgtik.hotspot.data.local.entity.RouterUserSnapshotEntity

/** كاش آخر لقطة راوتر لكل مستخدم مُدار (قراءة فورية عند الفتح؛ الراوتر هو المصدر). */
@Dao
interface RouterUserSnapshotDao {
    @Query("SELECT * FROM router_user_snapshots WHERE record_uuid = :recordUuid LIMIT 1")
    suspend fun get(recordUuid: String): RouterUserSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RouterUserSnapshotEntity)

    /** ثبت غياب الحساب عن الراوتر (قراءة ناجحة أعادت «غير موجود»). */
    @Query("DELETE FROM router_user_snapshots WHERE record_uuid = :recordUuid")
    suspend fun delete(recordUuid: String)

    /** سياسة الاحتفاظ: لقطات لم تُجدَّد منذ [cutoffMs] (مستخدم لم يُفتح/أُرشف) تُحذف. */
    @Query("DELETE FROM router_user_snapshots WHERE read_at < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM router_user_snapshots")
    suspend fun clearAll()
}
