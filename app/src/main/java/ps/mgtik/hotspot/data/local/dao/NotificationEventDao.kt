package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.NotificationEventEntity

/** كل الاستعلامات مقيّدة بـ adminUid (عزل الأدمن)، عدا [adoptOrphans] الذي يتبنّى الأحداث بلا جلسة. */
@Dao
interface NotificationEventDao {

    @Query("SELECT * FROM notification_event WHERE admin_uid = :uid ORDER BY occurred_at DESC LIMIT :limit")
    fun observe(uid: String, limit: Int): Flow<List<NotificationEventEntity>>

    @Query("SELECT * FROM notification_event WHERE id = :id AND admin_uid = :uid LIMIT 1")
    suspend fun get(id: String, uid: String): NotificationEventEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(event: NotificationEventEntity)

    @Query("SELECT * FROM notification_event WHERE admin_uid = :uid AND synced = 0 ORDER BY occurred_at ASC LIMIT :limit")
    suspend fun pendingSync(uid: String, limit: Int): List<NotificationEventEntity>

    /** عناصر شريط النظام غير المسلّمة؛ تشمل الأحداث المنشورة قبل تسجيل الدخول. */
    @Query("SELECT * FROM notification_event WHERE tray_pending = 1 ORDER BY occurred_at ASC LIMIT :limit")
    suspend fun pendingTray(limit: Int): List<NotificationEventEntity>

    /** لا يُغلق عنصر الطابور إلا بعد قبول Android لعملية notify. */
    @Query("UPDATE notification_event SET tray_pending = 0 WHERE id = :id AND occurred_at = :timestamp AND tray_pending = 1")
    suspend fun markTrayDelivered(id: String, timestamp: Long): Int

    /** يعلّم المزامنة فقط إن بقي الصف على التوقيت المرفوع (حدث مكرَّر تحدّث أثناء الرفع يبقى معلّقاً). */
    @Query("UPDATE notification_event SET synced = 1 WHERE id = :id AND admin_uid = :uid AND occurred_at = :timestamp")
    suspend fun markSynced(id: String, uid: String, timestamp: Long): Int

    @Query("UPDATE notification_event SET is_read = 1 WHERE id = :id AND admin_uid = :uid")
    suspend fun markRead(id: String, uid: String): Int

    @Query("UPDATE notification_event SET is_read = 1 WHERE admin_uid = :uid AND is_read = 0")
    suspend fun markAllRead(uid: String): Int

    @Query("DELETE FROM notification_event WHERE id = :id AND admin_uid = :uid")
    suspend fun delete(id: String, uid: String): Int

    @Query("DELETE FROM notification_event WHERE admin_uid = :uid")
    suspend fun clear(uid: String): Int

    @Query("DELETE FROM notification_event WHERE admin_uid = :uid AND is_read = 1 AND level != 'CRITICAL'")
    suspend fun clearRead(uid: String): Int

    @Query("SELECT COUNT(*) FROM notification_event WHERE admin_uid = :uid")
    suspend fun count(uid: String): Int

    /** السقف: يحذف أقدم [n] حدثاً غير حرج. الحرجة (CRITICAL) لا تُحذف آلياً. */
    @Query(
        "DELETE FROM notification_event WHERE id IN (" +
            "SELECT id FROM notification_event WHERE admin_uid = :uid AND level != 'CRITICAL' " +
            "ORDER BY occurred_at ASC LIMIT :n)"
    )
    suspend fun pruneOldest(uid: String, n: Int): Int

    /** سياسة العمر: يحذف غير الحرج الأقدم من [cutoff]. */
    @Query("DELETE FROM notification_event WHERE admin_uid = :uid AND level != 'CRITICAL' AND occurred_at < :cutoff")
    suspend fun pruneOlderThan(uid: String, cutoff: Long): Int

    /** أحداث نُشرت بلا جلسة (adminUid فارغ) تُنسب للأدمن الحالي؛ تبقى غير مزامَنة فيرفعها [pendingSync]. */
    @Query("UPDATE notification_event SET admin_uid = :uid, synced = 0 WHERE admin_uid = ''")
    suspend fun adoptOrphans(uid: String): Int
}
