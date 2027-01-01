package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** الهوية المحلية لسكربت: تبقى مهما تغيّر الاسم أو المحتوى على الراوتر أو حُذف منه. */
@Entity(tableName = "router_script", indices = [Index("router_key")])
data class RouterScriptEntity(
    @PrimaryKey @ColumnInfo(name = "local_id") val localId: String,
    /** فارغ = مسودة لم تُنشر على أي راوتر. */
    @ColumnInfo(name = "router_key") val routerKey: String,
    @ColumnInfo(name = "router_id") val routerId: String?,
    @ColumnInfo(name = "router_name") val routerName: String,
    @ColumnInfo(name = "local_name") val localName: String,
    val description: String,
    val category: String,
    val tags: String,
    val notes: String,
    val content: String,
    /** بصمة المحتوى عند آخر تطابق مع الراوتر. */
    @ColumnInfo(name = "base_hash") val baseHash: String?,
    @ColumnInfo(name = "router_hash") val routerHash: String?,
    @ColumnInfo(name = "router_content") val routerContent: String?,
    val origin: String,
    val state: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "checked_at") val checkedAt: Long?
)

/** [content] = المحتوى المحلي قبل التغيير. */
@Entity(tableName = "router_script_history", indices = [Index("local_id")])
data class RouterScriptHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "local_id") val localId: String,
    val at: Long,
    val action: String,
    val content: String
)
