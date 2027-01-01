package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import ps.mgtik.hotspot.domain.generation.StagedVoucher
import ps.mgtik.hotspot.domain.generation.VoucherState

/**
 * دفعة (عملية جماعية) أُنشئت من التطبيق: السجل المشترك لمساري Hotspot وUser Manager. null = غير متوفر لهذا المصدر.
 * ساغا توليد User Manager تُكمل هذا الصف بصف واحد في [BatchSagaEntity] (نفس batch_id)؛ دفعات Hotspot بلا صف ساغا.
 */
@Entity(tableName = "batch", indices = [Index("created_at")])
data class BatchEntity(
    @PrimaryKey @ColumnInfo(name = "batch_id") val batchId: String,
    /** [SOURCE_HOTSPOT] أو [SOURCE_UM] */
    val source: String,
    /** Hotspot: GENERATION / CREATE_FORM. User Manager: نمط التوليد. */
    val kind: String,
    val profile: String,
    val comment: String,
    @ColumnInfo(name = "owner_name") val ownerName: String?,
    @ColumnInfo(name = "router_key") val routerKey: String?,
    val server: String?,
    @ColumnInfo(name = "limit_uptime") val limitUptime: String?,
    @ColumnInfo(name = "limit_bytes") val limitBytes: Long?,
    @ColumnInfo(name = "unit_price_minor") val unitPriceMinor: Long?,
    val requested: Int,
    /** QUEUED / RUNNING / RETRYING / COMPLETED / FAILED / CANCELLED: حالة العملية نفسها (RunStatus). */
    @ColumnInfo(name = "run_status") val runStatus: String,
    val error: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
) {
    companion object {
        const val SOURCE_HOTSPOT = "HOTSPOT"
        const val SOURCE_UM = "USER_MANAGER"
    }
}

/**
 * عنصر (اسم/كلمة مرور) ضمن دفعة. مفردات الحالة واحدة للمسارين وهي مفردات [VoucherState]:
 * PENDING / ROUTER_OK / CLOUD_OK / ROUTER_FAILED (Hotspot يستخدم PENDING وROUTER_OK وROUTER_FAILED فقط).
 */
@Entity(
    tableName = "batch_item",
    primaryKeys = ["batch_id", "seq"],
    foreignKeys = [ForeignKey(entity = BatchEntity::class, parentColumns = ["batch_id"], childColumns = ["batch_id"], onDelete = ForeignKey.CASCADE)]
)
data class BatchItemEntity(
    @ColumnInfo(name = "batch_id") val batchId: String,
    val seq: Int,
    val username: String,
    val password: String,
    val state: String,
    val error: String?
) {
    /** كلمة التصدير الثابتة (PENDING/CREATED/FAILED) لنسخ الجدول؛ مستقلة عن مفردات الحالة الداخلية. */
    val exportState: String
        get() = when (state) {
            VoucherState.ROUTER_OK.name, VoucherState.CLOUD_OK.name -> "CREATED"
            VoucherState.ROUTER_FAILED.name -> "FAILED"
            else -> "PENDING"
        }

    fun toStaged(): StagedVoucher = StagedVoucher(
        executionId = batchId, seq = seq, username = username, password = password,
        state = runCatching { VoucherState.valueOf(state) }.getOrDefault(VoucherState.PENDING), error = error
    )

    companion object {
        val PENDING = VoucherState.PENDING.name
        /** أُنشئ على الراوتر (قد يصير CLOUD_OK بعد مزامنة السحابة في User Manager). */
        val CREATED = VoucherState.ROUTER_OK.name
        val FAILED = VoucherState.ROUTER_FAILED.name

        fun fromStaged(v: StagedVoucher) = BatchItemEntity(v.executionId, v.seq, v.username, v.password, v.state.name, v.error)
    }
}

/** إعداد مفضل لنموذج إنشاء المستخدم. [payload] خيارات التوليد بترميز GenerationFavoriteCodec. */
@Entity(tableName = "form_favorites")
data class FormFavoriteEntity(
    @PrimaryKey val id: String,
    val name: String,
    val payload: String,
    @ColumnInfo(name = "group_mode") val groupMode: Boolean,
    @ColumnInfo(name = "limit_bytes_in") val limitBytesIn: String,
    @ColumnInfo(name = "limit_bytes_out") val limitBytesOut: String,
    @ColumnInfo(name = "is_default") val isDefault: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)
