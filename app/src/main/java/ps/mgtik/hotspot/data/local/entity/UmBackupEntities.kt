package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import ps.mgtik.hotspot.domain.dbbackup.*

/**
 * فهرس النسخ الاحتياطية المحلية لقاعدة User Manager. الفهرس الفريد على slot_key يمنع نسختين لنفس الموعد المجدول (NULL مسموح متعدداً).
 * الملفات نفسها (مشفّرة) وملفات manifest في مجلد دائم؛ إن أُعيد إنشاء هذه القاعدة تُبنى الصفوف من manifest (UmBackupService.reindexFromDisk).
 */
@Entity(
    tableName = "um_backups",
    indices = [Index(value = ["slot_key"], unique = true), Index(value = ["created_at"])]
)
data class UmBackupEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val type: String,
    val status: String,
    val integrity: String,
    val sha256: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "router_os") val routerOs: String,
    val generation: String?,
    @ColumnInfo(name = "device_host") val deviceHost: String,
    @ColumnInfo(name = "user_count") val userCount: Int?,
    @ColumnInfo(name = "slot_key") val slotKey: String?,
    val error: String?
) {
    /** null عند قيمة تعداد مجهولة (نسخة أحدث): يُتجاوز الصف ولا تُخترع قيمة. */
    fun toDomainOrNull(): BackupRecord? = runCatching {
        BackupRecord(
            id = id, name = name, createdAtMillis = createdAt, type = BackupType.valueOf(type), status = BackupStatus.valueOf(status),
            integrity = IntegrityState.valueOf(integrity), sha256 = sha256, sizeBytes = sizeBytes, routerOsVersion = routerOs,
            generation = generation?.let { UmGen.valueOf(it) }, deviceHost = deviceHost, userCount = userCount, slotKey = slotKey, error = error
        )
    }.getOrNull()

    companion object {
        fun from(r: BackupRecord) = UmBackupEntity(
            r.id, r.name, r.createdAtMillis, r.type.name, r.status.name, r.integrity.name, r.sha256, r.sizeBytes,
            r.routerOsVersion, r.generation?.name, r.deviceHost, r.userCount, r.slotKey, r.error
        )
    }
}

@Entity(tableName = "um_db_operation", indices = [Index(value = ["started_at"])])
data class UmDbOperationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "backup_name") val backupName: String?,
    @ColumnInfo(name = "device_host") val deviceHost: String,
    val result: String,
    val error: String?
) {
    fun toDomainOrNull(): DbOperation? = runCatching {
        DbOperation(id, OpType.valueOf(type), startedAt, durationMs, backupName, deviceHost, OpResult.valueOf(result), error)
    }.getOrNull()
}
