package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * وحدة Switching - محلية دائمة في MgtikCoreDatabase، بلا Firestore.
 * router_key = الرقم التسلسلي للراوتر إن قُرئ، وإلا عنوانه.
 */

/** توثيق يكتبه المستخدم يدوياً؛ لا تكتب فيه القراءة الآلية أبداً. */
@Entity(tableName = "sw_port_doc", primaryKeys = ["router_key", "port"])
data class SwitchPortDocEntity(
    @ColumnInfo(name = "router_key") val routerKey: String,
    val port: String,
    val label: String,
    val location: String,
    @ColumnInfo(name = "device_name") val deviceName: String,
    @ColumnInfo(name = "device_type") val deviceType: String,
    val mac: String,
    val ip: String,
    val vlan: String,
    val cable: String,
    val notes: String,
    @ColumnInfo(name = "last_maintenance") val lastMaintenance: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(tableName = "sw_port_doc_history", indices = [Index("router_key", "port")])
data class SwitchPortDocHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "router_key") val routerKey: String,
    val port: String,
    val at: Long,
    val changes: String
)

@Entity(tableName = "sw_event", indices = [Index("router_key", "at")])
data class SwitchEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "router_key") val routerKey: String,
    val at: Long,
    val code: String,
    val confidence: String,
    val subject: String,
    val detail: String
)

/** آخر موضع معروف لكل MAC؛ vid = -1 حين لا يوفّره الراوتر. */
@Entity(tableName = "sw_mac", primaryKeys = ["router_key", "bridge", "vid", "mac"])
data class SwitchMacEntity(
    @ColumnInfo(name = "router_key") val routerKey: String,
    val bridge: String,
    val vid: Int,
    val mac: String,
    val port: String,
    val name: String,
    val ip: String,
    @ColumnInfo(name = "first_seen") val firstSeen: Long,
    @ColumnInfo(name = "last_seen") val lastSeen: Long
)
