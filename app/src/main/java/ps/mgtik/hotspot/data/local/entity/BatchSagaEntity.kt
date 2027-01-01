package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import ps.mgtik.hotspot.domain.generation.GenerationSpec
import ps.mgtik.hotspot.domain.generation.RunState
import ps.mgtik.hotspot.domain.generation.RunStatus
import ps.mgtik.hotspot.domain.generation.SagaStep
import ps.mgtik.hotspot.domain.generation.StepState
import ps.mgtik.hotspot.domain.generation.UserLimits

/**
 * امتداد 1:1 لصف [BatchEntity] يخصّ ساغا توليد User Manager (مصدر الحقيقة المحلي الذي يُستأنف منه بعد إغلاق التطبيق).
 * الحقول المشتركة (الحالة، العدد، الأسعار، الأوقات...) في [BatchEntity]؛ هنا ما تحتاجه الساغا وحدها.
 * idempotency_key فريد: executionId = "EXEC-<key>" فلا يتكرر.
 */
@Entity(
    tableName = "batch_saga",
    foreignKeys = [ForeignKey(entity = BatchEntity::class, parentColumns = ["batch_id"], childColumns = ["batch_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["idempotency_key"], unique = true), Index("cloud_batch_id")]
)
data class BatchSagaEntity(
    @PrimaryKey @ColumnInfo(name = "batch_id") val batchId: String,
    @ColumnInfo(name = "idempotency_key") val idempotencyKey: String,
    @ColumnInfo(name = "cloud_batch_id") val cloudBatchId: String,
    @ColumnInfo(name = "order_id") val orderId: String,
    @ColumnInfo(name = "batch_number") val batchNumber: String,
    @ColumnInfo(name = "owner_id") val ownerId: String,
    @ColumnInfo(name = "profile_id") val profileId: String,
    val format: String,
    val prefix: String,
    @ColumnInfo(name = "code_length") val codeLength: Int,
    val mode: String,
    @ColumnInfo(name = "password_type") val passwordType: String,
    @ColumnInfo(name = "password_length") val passwordLength: Int,
    /** SagaStep=StepState مفصولة بفواصل (انظر encodeSteps). */
    val steps: String,
    val attempt: Int,
    val successful: Int,
    val failed: Int,
    @ColumnInfo(name = "progress_done") val progressDone: Int,
    @ColumnInfo(name = "progress_total") val progressTotal: Int,
    @ColumnInfo(name = "error_code") val errorCode: String?,
    @ColumnInfo(name = "cancel_requested") val cancelRequested: Boolean,
    @ColumnInfo(name = "invoice_id") val invoiceId: String?,
    @ColumnInfo(name = "total_amount_minor") val totalAmountMinor: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
    @ColumnInfo(name = "limit_uptime_seconds") val limitUptimeSeconds: Long?
) {
    companion object {
        fun encodeSteps(steps: Map<SagaStep, StepState>): String =
            SagaStep.values().joinToString(",") { "${it.name}=${(steps[it] ?: StepState.PENDING).name}" }

        fun decodeSteps(raw: String): Map<SagaStep, StepState> {
            val parsed = raw.split(',').mapNotNull { part ->
                val kv = part.split('=')
                val step = SagaStep.values().firstOrNull { it.name == kv.getOrNull(0) } ?: return@mapNotNull null
                val state = StepState.values().firstOrNull { it.name == kv.getOrNull(1) } ?: StepState.PENDING
                step to state
            }.toMap()
            return SagaStep.values().associateWith { parsed[it] ?: StepState.PENDING }
        }
    }
}

/** تشغيلة ساغا كاملة: الامتداد + صفّها المشترك. الكتابة عبر [fromState] والقراءة عبر [toState]. */
data class RunRows(
    @Embedded val saga: BatchSagaEntity,
    @Relation(parentColumn = "batch_id", entityColumn = "batch_id") val batch: BatchEntity
) {
    fun toState(): RunState = RunState(
        executionId = saga.batchId,
        idempotencyKey = saga.idempotencyKey,
        spec = GenerationSpec(
            saga.profileId, batch.profile, saga.ownerId, batch.requested, saga.format, saga.prefix, saga.codeLength,
            saga.mode, saga.passwordType, saga.passwordLength, batch.comment
        ),
        orderId = saga.orderId,
        batchId = saga.cloudBatchId,
        batchNumber = saga.batchNumber,
        ownerName = batch.ownerName.orEmpty(),
        pricePerVoucherMinor = batch.unitPriceMinor ?: 0L,
        status = runCatching { RunStatus.valueOf(batch.runStatus) }.getOrDefault(RunStatus.FAILED),
        steps = BatchSagaEntity.decodeSteps(saga.steps),
        attempt = saga.attempt,
        successful = saga.successful,
        failed = saga.failed,
        progressDone = saga.progressDone,
        progressTotal = saga.progressTotal,
        errorCode = saga.errorCode,
        errorMessage = batch.error,
        cancelRequested = saga.cancelRequested,
        invoiceId = saga.invoiceId,
        totalAmountMinor = saga.totalAmountMinor,
        createdAtMillis = batch.createdAt,
        completedAtMillis = saga.completedAt,
        limits = UserLimits(saga.limitUptimeSeconds, batch.limitBytes)
    )

    companion object {
        fun fromState(s: RunState, now: Long): RunRows = RunRows(
            saga = BatchSagaEntity(
                batchId = s.executionId, idempotencyKey = s.idempotencyKey, cloudBatchId = s.batchId, orderId = s.orderId,
                batchNumber = s.batchNumber, ownerId = s.spec.ownerId, profileId = s.spec.profileId, format = s.spec.format,
                prefix = s.spec.prefix, codeLength = s.spec.codeLength, mode = s.spec.mode, passwordType = s.spec.passwordType,
                passwordLength = s.spec.passwordLength, steps = BatchSagaEntity.encodeSteps(s.steps), attempt = s.attempt,
                successful = s.successful, failed = s.failed, progressDone = s.progressDone, progressTotal = s.progressTotal,
                errorCode = s.errorCode, cancelRequested = s.cancelRequested, invoiceId = s.invoiceId,
                totalAmountMinor = s.totalAmountMinor, completedAt = s.completedAtMillis, limitUptimeSeconds = s.limits.uptimeSeconds
            ),
            batch = BatchEntity(
                batchId = s.executionId, source = BatchEntity.SOURCE_UM, kind = s.spec.mode, profile = s.spec.profileName,
                comment = s.spec.comment, ownerName = s.ownerName.ifBlank { null }, routerKey = null, server = null,
                limitUptime = s.limits.uptimeSeconds?.let { "${it}s" }, limitBytes = s.limits.transferBytes,
                unitPriceMinor = s.pricePerVoucherMinor.takeIf { it > 0 }, requested = s.requested,
                runStatus = s.status.name, error = s.errorMessage,
                createdAt = s.createdAtMillis.takeIf { it > 0 } ?: now, updatedAt = now
            )
        )
    }
}
