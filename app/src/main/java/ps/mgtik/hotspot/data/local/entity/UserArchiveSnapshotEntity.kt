package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import ps.mgtik.hotspot.core.util.toSortableIso
import ps.mgtik.hotspot.domain.model.ArchiveType
import ps.mgtik.hotspot.domain.model.ArchiveUsage
import ps.mgtik.hotspot.domain.model.ArchiveUsageSource
import ps.mgtik.hotspot.domain.model.ArchivedUserSnapshot
import ps.mgtik.hotspot.domain.model.LocalUserRecord
import ps.mgtik.hotspot.domain.model.RouterDisableState
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot

/**
 * UserArchiveSnapshotEntity - لقطة مستخدم مؤرشَف (بيانات السجل + إحصائيات الاستخدام + الحالة التشغيلية وقت الأرشفة).
 *
 * محلية فقط في [ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase] (دائمة، لا تُمسح بتسجيل الخروج ولا تُعاد بناؤها)،
 * ولا تُرفع إلى Firestore ولا أي تخزين سحابي. المفتاح = معرّف السجل الأصلي: إعادة الأرشفة تستبدل اللقطة ولا تُنتج نسخة ثانية.
 * **لا تُخزَّن كلمة المرور.**
 *
 * [finalized] = false بين حفظ اللقطة وتأكّد إزالة السجل النشط من السحابة (تُحفظ اللقطة أولاً كي لا يضيع شيء لو انقطعت
 * العملية بينهما)؛ لا تظهر في قائمة الأرشيف إلا بعد finalized = true.
 * أعمدة usage_* = قراءة User Manager لحظة الأرشفة وكلها null حين [usageSource] = UNAVAILABLE.
 */
@Entity(
    tableName = "user_archive_snapshots",
    indices = [Index(value = ["router_username"]), Index(value = ["finalized", "archived_at"])]
)
data class UserArchiveSnapshotEntity(
    @PrimaryKey @ColumnInfo(name = "archive_id") val archiveId: String,
    @ColumnInfo(name = "original_record_uuid") val originalRecordUuid: String,
    @ColumnInfo(name = "router_username") val routerUsername: String,
    @ColumnInfo(name = "reason") val reason: String,
    @ColumnInfo(name = "archived_by") val archivedBy: String?,
    /** وقت الأرشفة epoch بالملّي ثانية UTC (الدومين يعرضه ISO عبر toSortableIso). */
    @ColumnInfo(name = "archived_at") val archivedAt: Long,
    /** ArchiveType.name */
    @ColumnInfo(name = "archive_type") val archiveType: String,
    @ColumnInfo(name = "finalized") val finalized: Boolean,
    @ColumnInfo(name = "router_host") val routerHost: String?,

    // --- بيانات السجل المُدار وقت الأرشفة ---
    @ColumnInfo(name = "owner_id") val ownerId: String,
    @ColumnInfo(name = "owner_name") val ownerName: String?,
    @ColumnInfo(name = "record_status") val recordStatus: String,
    @ColumnInfo(name = "origin") val origin: String,
    @ColumnInfo(name = "sync_status") val syncStatus: String,
    @ColumnInfo(name = "system_class") val systemClass: String,
    @ColumnInfo(name = "batch_id") val batchId: String?,
    @ColumnInfo(name = "last_action") val lastAction: String?,
    @ColumnInfo(name = "last_action_result") val lastActionResult: String?,
    @ColumnInfo(name = "last_action_at") val lastActionAt: String?,
    @ColumnInfo(name = "record_created_at") val recordCreatedAt: String,
    @ColumnInfo(name = "record_updated_at") val recordUpdatedAt: String,
    @ColumnInfo(name = "record_limit_uptime_seconds") val recordLimitUptimeSeconds: Long?,
    @ColumnInfo(name = "record_limit_transfer_bytes") val recordLimitTransferBytes: Long?,

    // --- إحصائيات الاستخدام والحالة التشغيلية (لقطة الراوتر) ---
    /** ArchiveUsageSource.name */
    @ColumnInfo(name = "usage_source") val usageSource: String,
    @ColumnInfo(name = "usage_captured_at") val usageCapturedAt: Long?,
    @ColumnInfo(name = "usage_profile") val usageProfile: String?,
    @ColumnInfo(name = "usage_comment") val usageComment: String?,
    @ColumnInfo(name = "usage_disabled") val usageDisabled: Boolean?,
    @ColumnInfo(name = "usage_limit_uptime_seconds") val usageLimitUptimeSeconds: Long?,
    @ColumnInfo(name = "usage_limit_transfer_bytes") val usageLimitTransferBytes: Long?,
    @ColumnInfo(name = "usage_limit_download_bytes") val usageLimitDownloadBytes: Long?,
    @ColumnInfo(name = "usage_limit_upload_bytes") val usageLimitUploadBytes: Long?,
    @ColumnInfo(name = "usage_used_download_bytes") val usageUsedDownloadBytes: Long?,
    @ColumnInfo(name = "usage_used_upload_bytes") val usageUsedUploadBytes: Long?,
    @ColumnInfo(name = "usage_used_uptime_seconds") val usageUsedUptimeSeconds: Long?,
    @ColumnInfo(name = "usage_used_bytes") val usageUsedBytes: Long?,
    @ColumnInfo(name = "usage_total_uptime_seconds") val usageTotalUptimeSeconds: Long?,
    @ColumnInfo(name = "usage_total_bytes") val usageTotalBytes: Long?,
    @ColumnInfo(name = "usage_period_end_epoch_seconds") val usagePeriodEndEpochSeconds: Long?,
    @ColumnInfo(name = "usage_period_validity_seconds") val usagePeriodValiditySeconds: Long?,
    @ColumnInfo(name = "usage_is_all_time") val usageIsAllTime: Boolean?,
    /** أسماء الـLimitations مفصولة بسطر جديد. */
    @ColumnInfo(name = "usage_limitation_names") val usageLimitationNames: String?,
    @ColumnInfo(name = "usage_customer") val usageCustomer: String?,
    @ColumnInfo(name = "usage_package_resolved") val usagePackageResolved: Boolean?
) {
    fun toDomain(): ArchivedUserSnapshot {
        val type = ArchiveType.values().firstOrNull { it.name.equals(archiveType, ignoreCase = true) } ?: ArchiveType.DISABLED
        val admin = linkedMapOf<String, String>()
        admin["ownerId"] = ownerId
        ownerName?.takeIf { it.isNotBlank() }?.let { admin["ownerName"] = it }
        admin["status"] = recordStatus
        admin["origin"] = origin
        admin["syncStatus"] = syncStatus
        admin["systemClass"] = systemClass
        batchId?.let { admin["batchId"] = it }
        lastAction?.let { admin["lastAction"] = it }
        lastActionResult?.let { admin["lastActionResult"] = it }
        lastActionAt?.let { admin["lastActionAt"] = it }
        if (recordCreatedAt.isNotBlank()) admin["createdAt"] = recordCreatedAt
        if (recordUpdatedAt.isNotBlank()) admin["updatedAt"] = recordUpdatedAt
        recordLimitUptimeSeconds?.let { admin["limitUptimeSeconds"] = it.toString() }
        recordLimitTransferBytes?.let { admin["limitTransferBytes"] = it.toString() }
        admin["routerState"] = if (type == ArchiveType.MISSING) "absent" else "disabled"
        routerHost?.takeIf { it.isNotBlank() }?.let { admin["routerHost"] = it }
        return ArchivedUserSnapshot(
            archiveId = archiveId,
            originalRecordUuid = originalRecordUuid,
            routerUsername = routerUsername,
            administrativeSnapshot = admin,
            reason = reason,
            archivedBy = archivedBy,
            archivedAt = java.util.Date(archivedAt).toSortableIso(),
            archiveType = type,
            usage = usageToDomain()
        )
    }

    private fun usageToDomain(): ArchiveUsage {
        val source = ArchiveUsageSource.values().firstOrNull { it.name.equals(usageSource, ignoreCase = true) }
            ?: ArchiveUsageSource.UNAVAILABLE
        // لا لقطة راوتر محفوظة (UNAVAILABLE): لا نعرض قيماً افتراضية على أنها فعلية
        if (source == ArchiveUsageSource.UNAVAILABLE || usageDisabled == null) return ArchiveUsage.UNAVAILABLE
        return ArchiveUsage(
            snapshot = RouterUserSnapshot(
                password = null,
                profile = usageProfile, comment = usageComment, disabled = usageDisabled,
                limitUptimeSeconds = usageLimitUptimeSeconds, limitTransferBytes = usageLimitTransferBytes,
                limitDownloadBytes = usageLimitDownloadBytes, limitUploadBytes = usageLimitUploadBytes,
                usedDownloadBytes = usageUsedDownloadBytes, usedUploadBytes = usageUsedUploadBytes,
                usedUptimeSeconds = usageUsedUptimeSeconds, usedBytes = usageUsedBytes,
                totalUptimeSeconds = usageTotalUptimeSeconds, totalBytes = usageTotalBytes,
                periodEndEpochSeconds = usagePeriodEndEpochSeconds, periodValiditySeconds = usagePeriodValiditySeconds,
                usageIsAllTime = usageIsAllTime ?: false,
                limitationNames = usageLimitationNames?.takeIf { it.isNotEmpty() }?.split('\n') ?: emptyList(),
                customer = usageCustomer, packageResolved = usagePackageResolved ?: false
            ),
            capturedAtMillis = usageCapturedAt,
            source = source
        )
    }

    companion object {
        /**
         * يبني لقطة الأرشفة من سجل المستخدم وإحصائيات الراوتر المتاحة وقتها. [finalized] = false عند الحفظ الأول
         * (انظر وصف الكيان). كلمة المرور لا تُنسخ حتى لو حملتها [usage].
         */
        fun create(
            record: LocalUserRecord,
            ownerName: String?,
            reason: String,
            archivedBy: String?,
            archivedAt: Long,
            routerState: RouterDisableState,
            routerHost: String?,
            usage: ArchiveUsage,
            finalized: Boolean = false
        ): UserArchiveSnapshotEntity {
            val s: RouterUserSnapshot? = usage.snapshot?.takeIf { usage.source != ArchiveUsageSource.UNAVAILABLE }
            return UserArchiveSnapshotEntity(
                archiveId = record.recordUuid,
                originalRecordUuid = record.recordUuid,
                routerUsername = record.routerUsername,
                reason = reason,
                archivedBy = archivedBy?.takeIf { it.isNotBlank() },
                archivedAt = archivedAt,
                archiveType = routerState.toArchiveType().name,
                finalized = finalized,
                routerHost = routerHost?.takeIf { it.isNotBlank() },
                ownerId = record.ownerId,
                ownerName = ownerName?.takeIf { it.isNotBlank() },
                // المستخدم عُطِّل على الراوتر قبل الأرشفة (أو غاب عنه): الحالة المسجَّلة disabled دائماً
                recordStatus = "disabled",
                origin = record.origin.name.lowercase(),
                syncStatus = record.syncStatus.name.lowercase(),
                systemClass = record.systemClass.name.lowercase(),
                batchId = record.batchId,
                lastAction = record.lastAction,
                lastActionResult = record.lastActionResult,
                lastActionAt = record.lastActionAt,
                recordCreatedAt = record.createdAt,
                recordUpdatedAt = record.updatedAt,
                recordLimitUptimeSeconds = record.limitUptimeSeconds,
                recordLimitTransferBytes = record.limitTransferBytes,
                usageSource = if (s == null) ArchiveUsageSource.UNAVAILABLE.name else usage.source.name,
                usageCapturedAt = if (s == null) null else usage.capturedAtMillis,
                usageProfile = s?.profile,
                usageComment = s?.comment,
                usageDisabled = s?.disabled,
                usageLimitUptimeSeconds = s?.limitUptimeSeconds,
                usageLimitTransferBytes = s?.limitTransferBytes,
                usageLimitDownloadBytes = s?.limitDownloadBytes,
                usageLimitUploadBytes = s?.limitUploadBytes,
                usageUsedDownloadBytes = s?.usedDownloadBytes,
                usageUsedUploadBytes = s?.usedUploadBytes,
                usageUsedUptimeSeconds = s?.usedUptimeSeconds,
                usageUsedBytes = s?.usedBytes,
                usageTotalUptimeSeconds = s?.totalUptimeSeconds,
                usageTotalBytes = s?.totalBytes,
                usagePeriodEndEpochSeconds = s?.periodEndEpochSeconds,
                usagePeriodValiditySeconds = s?.periodValiditySeconds,
                usageIsAllTime = s?.usageIsAllTime,
                usageLimitationNames = s?.limitationNames?.joinToString("\n"),
                usageCustomer = s?.customer,
                usagePackageResolved = s?.packageResolved
            )
        }
    }
}
