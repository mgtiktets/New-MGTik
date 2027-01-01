package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * نسخة تاريخية من مستخدم Hotspot أُخذت قبل حذفه. null = الراوتر لم يُعد الحقل (غير متوفر)، لا صفر ولا قيمة مستنتجة.
 * [userJson] و[profileJson] صفّا الراوتر كما وصلا (يشملان أي خاصية بلا عمود مستقل).
 */
@Entity(tableName = "hotspot_archive", indices = [Index("router_key", "username"), Index("archived_at")])
data class HotspotArchiveEntity(
    @PrimaryKey @ColumnInfo(name = "archive_id") val archiveId: String,
    @ColumnInfo(name = "router_key") val routerKey: String,
    @ColumnInfo(name = "router_row_id") val routerRowId: String,
    val username: String,
    val password: String?,
    val profile: String?,
    val comment: String?,
    val disabled: Boolean?,
    val server: String?,
    val uptime: String?,
    @ColumnInfo(name = "bytes_in") val bytesIn: Long?,
    @ColumnInfo(name = "bytes_out") val bytesOut: Long?,
    @ColumnInfo(name = "limit_uptime") val limitUptime: String?,
    @ColumnInfo(name = "limit_bytes_total") val limitBytesTotal: Long?,
    @ColumnInfo(name = "user_json") val userJson: String,
    @ColumnInfo(name = "profile_json") val profileJson: String?,
    /** ArchiveReason.name */
    val reason: String,
    /** [PENDING] حُفظت النسخة ولم يتأكد الحذف، [DELETED] تأكد الحذف. */
    @ColumnInfo(name = "delete_state") val deleteState: String,
    @ColumnInfo(name = "archived_at") val archivedAt: Long,
    /** قيم المستخدم مجمّعة للبحث (بلا كلمة المرور). */
    @ColumnInfo(name = "search_text", defaultValue = "''") val searchText: String = "",
    /** آخر استرجاع ناجح إلى الراوتر؛ السجل التاريخي نفسه يبقى. */
    @ColumnInfo(name = "restored_at") val restoredAt: Long? = null
) {
    companion object {
        const val PENDING = "PENDING"
        const val DELETED = "DELETED"
    }
}
