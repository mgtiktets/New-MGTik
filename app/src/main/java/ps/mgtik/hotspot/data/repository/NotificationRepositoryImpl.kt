package ps.mgtik.hotspot.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.cloud.source.CloudNotificationDataSource
import ps.mgtik.hotspot.data.local.dao.NotificationEventDao
import ps.mgtik.hotspot.data.local.entity.NotificationEventEntity
import ps.mgtik.hotspot.domain.model.MgtikNotification
import ps.mgtik.hotspot.domain.notification.NotificationMerge
import ps.mgtik.hotspot.domain.notification.NotificationRetention
import ps.mgtik.hotspot.domain.repository.INotificationRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * NotificationRepositoryImpl - مستودع مركز الإشعارات: Room مصدر العرض المحلي والكتابة الأولى، وFirestore للمزامنة (§4.2).
 *
 *  - الكتابة: Room أولاً (لا يضيع الحدث دون شبكة/جلسة) ثم محاولة رفع؛ الفشل يترك الصف synced=false فيُعاد عند الحدث التالي/الإقلاع.
 *  - العرض: دمج Room + Firestore بالمعرّف ([NotificationMerge]). فشل تدفق Firestore (صلاحيات/شبكة) لا يخفي السجل المحلي.
 *  - dedupKey: الحدث المكرَّر يحدّث الصف نفسه (الوقت + repeatCount + غير مقروء) ولا ينشئ آخر.
 *  - الحذف/المسح: السحابة أولاً ثم Room؛ فشل السحابة يبقي السجل المحلي حتى لا يعود المحذوف من التدفق السحابي.
 */
@Singleton
class NotificationRepositoryImpl @Inject constructor(
    private val cloudDataSource: CloudNotificationDataSource,
    private val dao: NotificationEventDao
) : INotificationRepository {

    private val syncMutex = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun getNotifications(): Flow<List<MgtikNotification>> =
        cloudDataSource.uidFlow().flatMapLatest { uid ->
            if (uid == null) {
                flowOf(emptyList<MgtikNotification>())
            } else {
                val local = dao.observe(uid, NotificationRetention.MAX_EVENTS).map { rows -> rows.map { it.toDomain() } }
                val cloud = cloudDataSource.getNotificationsFlow().catch { emit(emptyList()) }
                combine(local, cloud) { l, c -> NotificationMerge.merge(l, c) }
            }
        }

    override fun getUnreadCount(): Flow<Int> =
        getNotifications().map { list -> list.count { !it.isRead } }

    override suspend fun markAsRead(notificationId: String): AppResult<Unit> {
        val uid = cloudDataSource.currentUidOrNull() ?: return noSession()
        val localRows = dao.markRead(notificationId, uid)
        return keepLocalSuccess(cloudDataSource.markAsRead(notificationId), localRows > 0)
    }

    override suspend fun markAllAsRead(): AppResult<Unit> {
        val uid = cloudDataSource.currentUidOrNull() ?: return noSession()
        val localRows = dao.markAllRead(uid)
        return keepLocalSuccess(cloudDataSource.markAllAsRead(), localRows > 0)
    }

    override suspend fun deleteNotification(notificationId: String): AppResult<Unit> {
        val uid = cloudDataSource.currentUidOrNull() ?: return noSession()
        val cloud = cloudDataSource.deleteNotification(notificationId)
        if (cloud is AppResult.Success) dao.delete(notificationId, uid)
        return cloud
    }

    override suspend fun clearAllNotifications(): AppResult<Unit> {
        val uid = cloudDataSource.currentUidOrNull() ?: return noSession()
        val cloud = cloudDataSource.clearAll()
        if (cloud is AppResult.Success) dao.clear(uid)
        return cloud
    }

    override suspend fun clearReadNotifications(): AppResult<Unit> {
        val uid = cloudDataSource.currentUidOrNull() ?: return noSession()
        val cloud = cloudDataSource.clearRead()
        if (cloud is AppResult.Success) dao.clearRead(uid)
        return cloud
    }

    override suspend fun addNotification(notification: MgtikNotification, trayPending: Boolean): AppResult<Unit> {
        return try {
            // بلا جلسة: يُحفظ بـ adminUid فارغ ويُتبنّى عند أول جلسة (syncPending)؛ الحدث لا يضيع
            val uid = cloudDataSource.currentUidOrNull().orEmpty()
            val toStore = resolveDedup(notification, uid)
            dao.upsert(NotificationEventEntity.fromDomain(toStore, uid, synced = false, trayPending = trayPending))
            // الرفع والتبنّي والسقف في مسار واحد؛ فشله لا يغيّر نجاح الحفظ المحلي
            if (uid.isNotEmpty()) syncPending()
            AppResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Error(ApiError(code = ApiError.CODE_UNEXPECTED_CLIENT, message = e.message ?: "notification local write failed"))
        }
    }

    override suspend fun pendingTrayNotifications(): List<MgtikNotification> =
        dao.pendingTray(TRAY_BATCH).map { it.toDomain() }

    override suspend fun markTrayDelivered(notificationId: String, timestamp: Long): Boolean =
        dao.markTrayDelivered(notificationId, timestamp) > 0

    override suspend fun syncPending() {
        val uid = cloudDataSource.currentUidOrNull() ?: return
        try {
            syncMutex.withLock {
                dao.adoptOrphans(uid)
                // دفعات صغيرة متتابعة؛ السجل المحلي محدود بـ 500، لذلك تكفي عشر دفعات كحد أقصى.
                for (round in 0 until MAX_SYNC_ROUNDS) {
                    val pending = dao.pendingSync(uid, SYNC_BATCH)
                    if (pending.isEmpty()) break
                    var synced = 0
                    pending.forEach { row -> if (pushOne(row.toDomain(), uid, row.timestamp)) synced++ }
                    // لا نكرر دورة فاشلة بلا تقدم؛ تبقى الصفوف معلقة للمحاولة التالية.
                    if (synced == 0) break
                }
                pruneLocal(uid)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // المزامنة ثانوية؛ تُعاد عند الحدث التالي أو الإقلاع
        }
    }

    /** dedupKey موجود محلياً ⇒ نحدّث الصف: وقت جديد، تكرار +1، غير مقروء؛ بقية الحقول من الحدث الجديد. */
    private suspend fun resolveDedup(n: MgtikNotification, uid: String): MgtikNotification {
        if (n.dedupKey.isNullOrBlank()) return n
        val existing = dao.get(n.id, uid)?.toDomain() ?: return n
        return n.copy(repeatCount = existing.repeatCount + 1, isRead = false)
    }

    private suspend fun pushOne(n: MgtikNotification, uid: String, timestamp: Long = n.timestamp): Boolean {
        val result = cloudDataSource.addNotification(n)
        // addNotification ينتهي بنجاح أيضاً عند مهلة التأكيد (الكتابة في طابور Firestore المحلي)؛ يكفي هذا للمزامنة
        return if (result is AppResult.Success) dao.markSynced(n.id, uid, timestamp) > 0 else false
    }

    private suspend fun pruneLocal(uid: String) {
        dao.pruneOlderThan(uid, NotificationRetention.ageCutoff(System.currentTimeMillis()))
        val excess = NotificationRetention.excess(dao.count(uid))
        if (excess > 0) dao.pruneOldest(uid, excess)
    }

    /** محلياً نجح (أو لا شيء محلي) والسحابة فشلت: نجاح للمستدعي ما دام الأثر المحلي حدث؛ وإلا خطأ السحابة. */
    private fun keepLocalSuccess(cloud: AppResult<Unit>, localChanged: Boolean): AppResult<Unit> =
        if (cloud is AppResult.Error && localChanged) AppResult.Success(Unit) else cloud

    private fun noSession(): AppResult<Unit> =
        AppResult.Error(ApiError(code = ApiError.CODE_UNEXPECTED_CLIENT, message = "No authenticated admin session"))

    private companion object {
        const val TRAY_BATCH = NotificationRetention.MAX_EVENTS
        const val SYNC_BATCH = 50
        const val MAX_SYNC_ROUNDS = NotificationRetention.MAX_EVENTS / SYNC_BATCH
    }
}
