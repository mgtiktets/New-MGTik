package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot

/**
 * RouterUserSnapshotEntity - آخر لقطة ناجحة لحساب مستخدم على User Manager (بيانات تشغيلية، كاش محلي فقط).
 * المفتاح = recordUuid. **لا تُخزَّن كلمة المرور** (لا تُكتب في Room): تبقى من الراوتر/السحابة عند الطلب.
 * مصدر الحقيقة هو الراوتر؛ هذا الصف يُعرض فور الفتح ويُستبدل بأول قراءة ناجحة ويُحذف عند ثبوت غياب الحساب عن الراوتر.
 */
@Entity(tableName = "router_user_snapshots")
data class RouterUserSnapshotEntity(
    @PrimaryKey @ColumnInfo(name = "record_uuid") val recordUuid: String,
    @ColumnInfo(name = "profile") val profile: String?,
    @ColumnInfo(name = "comment") val comment: String?,
    @ColumnInfo(name = "disabled") val disabled: Boolean,
    @ColumnInfo(name = "limit_uptime_seconds") val limitUptimeSeconds: Long?,
    @ColumnInfo(name = "limit_transfer_bytes") val limitTransferBytes: Long?,
    @ColumnInfo(name = "limit_download_bytes") val limitDownloadBytes: Long?,
    @ColumnInfo(name = "limit_upload_bytes") val limitUploadBytes: Long?,
    @ColumnInfo(name = "used_download_bytes") val usedDownloadBytes: Long?,
    @ColumnInfo(name = "used_upload_bytes") val usedUploadBytes: Long?,
    @ColumnInfo(name = "used_uptime_seconds") val usedUptimeSeconds: Long?,
    @ColumnInfo(name = "used_bytes") val usedBytes: Long?,
    @ColumnInfo(name = "total_uptime_seconds") val totalUptimeSeconds: Long?,
    @ColumnInfo(name = "total_bytes") val totalBytes: Long?,
    @ColumnInfo(name = "period_end_epoch_seconds") val periodEndEpochSeconds: Long?,
    @ColumnInfo(name = "period_validity_seconds") val periodValiditySeconds: Long?,
    @ColumnInfo(name = "usage_is_all_time") val usageIsAllTime: Boolean,
    /** أسماء الـLimitations مفصولة بسطر جديد (الاسم لا يحوي سطراً جديداً في RouterOS). */
    @ColumnInfo(name = "limitation_names") val limitationNames: String,
    @ColumnInfo(name = "customer") val customer: String?,
    @ColumnInfo(name = "package_resolved") val packageResolved: Boolean,
    /** لحظة القراءة الناجحة من الراوتر (ms). */
    @ColumnInfo(name = "read_at") val readAt: Long
) {
    fun toDomain(): RouterUserSnapshot = RouterUserSnapshot(
        password = null,
        profile = profile, comment = comment, disabled = disabled,
        limitUptimeSeconds = limitUptimeSeconds, limitTransferBytes = limitTransferBytes,
        limitDownloadBytes = limitDownloadBytes, limitUploadBytes = limitUploadBytes,
        usedDownloadBytes = usedDownloadBytes, usedUploadBytes = usedUploadBytes,
        usedUptimeSeconds = usedUptimeSeconds, usedBytes = usedBytes,
        totalUptimeSeconds = totalUptimeSeconds, totalBytes = totalBytes,
        periodEndEpochSeconds = periodEndEpochSeconds, periodValiditySeconds = periodValiditySeconds,
        usageIsAllTime = usageIsAllTime,
        limitationNames = if (limitationNames.isEmpty()) emptyList() else limitationNames.split('\n'),
        customer = customer, packageResolved = packageResolved
    )

    companion object {
        fun fromDomain(recordUuid: String, s: RouterUserSnapshot, readAt: Long) = RouterUserSnapshotEntity(
            recordUuid = recordUuid,
            profile = s.profile, comment = s.comment, disabled = s.disabled,
            limitUptimeSeconds = s.limitUptimeSeconds, limitTransferBytes = s.limitTransferBytes,
            limitDownloadBytes = s.limitDownloadBytes, limitUploadBytes = s.limitUploadBytes,
            usedDownloadBytes = s.usedDownloadBytes, usedUploadBytes = s.usedUploadBytes,
            usedUptimeSeconds = s.usedUptimeSeconds, usedBytes = s.usedBytes,
            totalUptimeSeconds = s.totalUptimeSeconds, totalBytes = s.totalBytes,
            periodEndEpochSeconds = s.periodEndEpochSeconds, periodValiditySeconds = s.periodValiditySeconds,
            usageIsAllTime = s.usageIsAllTime,
            limitationNames = s.limitationNames.joinToString("\n"),
            customer = s.customer, packageResolved = s.packageResolved,
            readAt = readAt
        )
    }
}
