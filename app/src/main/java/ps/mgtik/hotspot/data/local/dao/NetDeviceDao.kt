package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import ps.mgtik.hotspot.data.local.entity.NetDeviceEntity
import ps.mgtik.hotspot.data.local.entity.NetEventEntity
import ps.mgtik.hotspot.data.local.entity.NetEvidenceEntity
import ps.mgtik.hotspot.data.local.entity.NetRunEntity

@Dao
interface NetDeviceDao {
    @Query("SELECT * FROM nd_device WHERE router_id = :routerId ORDER BY primary_ip")
    suspend fun devicesOf(routerId: String): List<NetDeviceEntity>

    @Query("SELECT * FROM nd_device WHERE router_id = :routerId ORDER BY last_seen DESC")
    fun observeDevicesOf(routerId: String): kotlinx.coroutines.flow.Flow<List<NetDeviceEntity>>

    @Query("SELECT e.* FROM nd_evidence e INNER JOIN nd_device d ON d.device_key = e.device_key WHERE d.router_id = :routerId")
    fun observeEvidenceOf(routerId: String): kotlinx.coroutines.flow.Flow<List<NetEvidenceEntity>>

    @Query("SELECT * FROM nd_event WHERE router_id = :routerId ORDER BY at DESC LIMIT :limit")
    fun observeRecentEvents(routerId: String, limit: Int): kotlinx.coroutines.flow.Flow<List<NetEventEntity>>

    @Query("SELECT * FROM nd_run WHERE router_id = :routerId ORDER BY started_at DESC LIMIT 1")
    fun observeLastRun(routerId: String): kotlinx.coroutines.flow.Flow<NetRunEntity?>

    @Query("SELECT * FROM nd_device WHERE device_key = :key")
    suspend fun device(key: String): NetDeviceEntity?

    /** هل رُصدت عودة الجهاز بعد اختفاء منذ أول مشاهدة؟ يمنع اعتبار عمر السجل دليلاً على استقرار الحضور. */
    @Query("SELECT EXISTS(SELECT 1 FROM nd_event WHERE device_key = :key AND type = 'REAPPEARED' AND at >= :since)")
    suspend fun hasReappearedSince(key: String, since: Long): Boolean

    /**
     * Upsert without SQLite REPLACE: REPLACE deletes the parent row before inserting it again,
     * which fires ON DELETE CASCADE and silently erases nd_evidence for this device.
     * Updating first preserves all child evidence; only genuinely new devices are inserted.
     */
    @Query("""
        UPDATE nd_device SET
            router_id = :routerId, mac = :mac, mac_class = :macClass, primary_ip = :primaryIp, ips = :ips,
            l3_interface = :l3Interface, port = :port, dhcp_hostname = :dhcpHostname,
            neighbor_identity = :neighborIdentity, client_id = :clientId, sources = :sources,
            ip_conflict = :ipConflict, first_seen = :firstSeen, last_seen = :lastSeen,
            missing_count = :missingCount, presence = :presence, vendor = :vendor, vendor_level = :vendorLevel,
            model = :model, model_level = :modelLevel, kind = :kind, kind_level = :kindLevel,
            has_conflict = :hasConflict, identified_at = :identifiedAt, updated_at = :updatedAt
        WHERE device_key = :deviceKey
    """)
    suspend fun updateDevice(
        deviceKey: String, routerId: String, mac: String, macClass: String, primaryIp: String?, ips: String,
        l3Interface: String?, port: String?, dhcpHostname: String?, neighborIdentity: String?, clientId: String?, sources: String,
        ipConflict: Boolean, firstSeen: Long, lastSeen: Long, missingCount: Int, presence: String,
        vendor: String?, vendorLevel: String, model: String?, modelLevel: String, kind: String?, kindLevel: String,
        hasConflict: Boolean, identifiedAt: Long, updatedAt: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDevice(item: NetDeviceEntity): Long

    @Transaction
    suspend fun upsertDevices(items: List<NetDeviceEntity>) {
        for (item in items) {
            val updated = updateDevice(
                item.deviceKey, item.routerId, item.mac, item.macClass, item.primaryIp, item.ips,
                item.l3Interface, item.port, item.dhcpHostname, item.neighborIdentity, item.clientId, item.sources,
                item.ipConflict, item.firstSeen, item.lastSeen, item.missingCount, item.presence,
                item.vendor, item.vendorLevel, item.model, item.modelLevel, item.kind, item.kindLevel,
                item.hasConflict, item.identifiedAt, item.updatedAt
            )
            if (updated == 0) insertDevice(item)
        }
    }

    @Query("UPDATE nd_device SET user_name = :name, user_kind = :kind, user_note = :note, updated_at = :now WHERE device_key = :key")
    suspend fun setUserFields(key: String, name: String?, kind: String?, note: String?, now: Long): Int

    @Query("SELECT * FROM nd_evidence WHERE device_key = :key ORDER BY field, observed_at DESC")
    suspend fun evidenceOf(key: String): List<NetEvidenceEntity>

    @Query("DELETE FROM nd_evidence WHERE device_key = :key")
    suspend fun clearEvidence(key: String)

    @Insert
    suspend fun insertEvidence(items: List<NetEvidenceEntity>)

    /** يستبدل أدلة الجهاز بنتيجة التعريف الأحدث (لا تراكم نسخ لكل جولة). */
    @Transaction
    suspend fun replaceEvidence(key: String, items: List<NetEvidenceEntity>) { clearEvidence(key); if (items.isNotEmpty()) insertEvidence(items) }

    @Query("DELETE FROM nd_evidence WHERE device_key IN (SELECT device_key FROM nd_device WHERE router_id = :routerId) AND source = 'NEIGHBOR' AND field = 'SERVICES' AND raw IN ('neighbor-interface', 'remote-interface', 'discovered-by', 'neighbor-age', 'neighbor-address6', 'system-caps-enabled')")
    suspend fun clearNeighborTopologyEvidence(routerId: String)

    @Transaction
    suspend fun replaceNeighborTopologyEvidence(routerId: String, items: List<NetEvidenceEntity>) {
        clearNeighborTopologyEvidence(routerId)
        if (items.isNotEmpty()) insertEvidence(items)
    }

    @Query("SELECT EXISTS(SELECT 1 FROM nd_event WHERE device_key = :key AND type = :type AND field = :field)")
    suspend fun hasEvent(key: String, type: String, field: String): Boolean

    /** يمنع إعادة كتابة انتقال الحدث نفسه بعد استئناف عملية المراقبة. */
    @Query("SELECT EXISTS(SELECT 1 FROM nd_event WHERE device_key = :key AND type = :type AND from_value IS :fromValue AND to_value IS :toValue AND at >= :since)")
    suspend fun hasRecentTransition(key: String, type: String, fromValue: String?, toValue: String?, since: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM nd_event WHERE device_key = :key AND type = :type AND at >= :since)")
    suspend fun hasRecentEvent(key: String, type: String, since: Long): Boolean

    @Insert
    suspend fun insertEvents(items: List<NetEventEntity>)

    @Query("SELECT * FROM nd_event WHERE device_key = :key ORDER BY at DESC LIMIT :limit")
    suspend fun eventsOf(key: String, limit: Int): List<NetEventEntity>

    @Query("SELECT * FROM nd_event WHERE router_id = :routerId ORDER BY at DESC LIMIT :limit")
    suspend fun recentEvents(routerId: String, limit: Int): List<NetEventEntity>

    /** سياسة الاحتفاظ: الأحداث الأقدم من الحد تُحذف. */
    @Query("DELETE FROM nd_event WHERE at < :olderThan")
    suspend fun pruneEvents(olderThan: Long): Int

    @Insert
    suspend fun insertRun(run: NetRunEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun updateRun(run: NetRunEntity)

    @Query("SELECT * FROM nd_run WHERE router_id = :routerId ORDER BY started_at DESC LIMIT :limit")
    suspend fun runsOf(routerId: String, limit: Int): List<NetRunEntity>

    /** يحتفظ بآخر [keep] جولة لكل راوتر. */
    @Query("DELETE FROM nd_run WHERE router_id = :routerId AND id NOT IN (SELECT id FROM nd_run WHERE router_id = :routerId ORDER BY started_at DESC LIMIT :keep)")
    suspend fun pruneRuns(routerId: String, keep: Int): Int
}