package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * أرشيف دائم لسطور `/log` التي مُسحت من الراوتر. المفتاح يمنع تكرار السطر بين قراءتين:
 * [timeKey] = وقت الحدث المحلول (ثوانٍ على محور الراوتر) أو النص الخام إن لم يُفهم، و[seq] ترتيب السطور المتطابقة.
 */
@Entity(
    tableName = "router_log_event",
    primaryKeys = ["router_key", "time_key", "topics", "message", "seq"],
    indices = [Index(value = ["archived_at"]), Index(value = ["router_key", "importance"])]
)
data class RouterLogEventEntity(
    @ColumnInfo(name = "router_key") val routerKey: String,
    @ColumnInfo(name = "time_key") val timeKey: String,
    val topics: String,
    val message: String,
    val seq: Int,
    @ColumnInfo(name = "event_at") val eventAt: Long?,
    @ColumnInfo(name = "time_raw") val timeRaw: String,
    /** RouterLogImportance.name */
    val importance: String,
    @ColumnInfo(name = "archived_at") val archivedAt: Long
)
