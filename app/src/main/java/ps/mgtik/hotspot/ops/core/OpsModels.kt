package ps.mgtik.hotspot.ops.core

/** مصدر الحدث. نوع نقل الراوتر (REST/API) حقل مستقل في [OpsEvent.transport]، فلا يُفترض أن كل العمليات تمر بنفس البروتوكول. */
enum class OpsSource { ROUTEROS, CLOUD, ANDROID, APP }

enum class OpsKind { REQUEST, ERROR, CRASH, ANR, EVENT }

/** الترتيب مهم: المقارنة بالترتيب تُستعمل في الاحتفاظ والفلاتر. */
enum class OpsSeverity { DEBUG, INFO, WARN, ERROR, CRITICAL }

enum class OpsStatus { NONE, SUCCESS, FAILED, TIMEOUT, CANCELLED }

/**
 * حدث تشغيلي واحد. غير قابل للتعديل بعد الكتابة (السجل التاريخي لا يُحدَّث، بل يُضاف إليه ويُنظَّف بالسياسة فقط).
 * الأجسام تُسجَّل كاملة بحد حجم ([OpsLimits]) بعد تنقية الأسرار.
 */
data class OpsEvent(
    val id: Long = 0,
    val timestampMs: Long,
    val source: OpsSource,
    val kind: OpsKind,
    val severity: OpsSeverity,
    val status: OpsStatus = OpsStatus.NONE,
    /** معرّف ارتباط فعلي يجمع أحداث العملية الواحدة (بدل الاعتماد على تقارب الوقت). */
    val correlationId: String? = null,
    val operation: String,
    /** الوحدة البرمجية/الشاشة التي أطلقت العملية. */
    val module: String? = null,
    /** الوجهة: مضيف:منفذ، أو مسار مستند، إلخ. */
    val target: String? = null,
    val transport: String? = null,
    val durationMs: Long? = null,
    val attempts: Int = 1,
    val requestBody: String? = null,
    val responseBody: String? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val stackTrace: String? = null,
    val appVersion: String? = null,
    /** بصمة تجميع المشكلات المتشابهة (تُحسب في المسجّل بعد التنقية للأخطاء/الانهيارات/ANR؛ null لغير ذلك). */
    val fingerprint: String? = null
)

object OpsLimits {
    /** حد جسم الطلب/الاستجابة (محارف). */
    const val MAX_BODY_CHARS = 64 * 1024
    const val MAX_STACK_CHARS = 32 * 1024
    const val MAX_MESSAGE_CHARS = 4 * 1024
    const val MAX_SHORT_CHARS = 512
    /** قبل التنقية يُقتطع النص عند ضعف الحد حتى لا تُنفَق معالجة على ميغابايتات ستُقتطع. */
    const val PRE_REDACT_FACTOR = 2
    const val QUEUE_CAPACITY = 1024
    const val BATCH_MAX = 50
}

/** سياسة الاحتفاظ: الأخطاء (ERROR فما فوق) تبقى أطول، وسقف إجمالي للصفوف والحجم. */
data class OpsRetentionPolicy(
    val maxRows: Int = 20_000,
    val maxBytes: Long = 50L * 1024 * 1024,
    val normalMaxAgeMs: Long = 7L * 24 * 3600 * 1000,
    val criticalMaxAgeMs: Long = 30L * 24 * 3600 * 1000,
    /** الخطورة التي تُعدّ "حرجة الاحتفاظ" من هذا الحد فما فوق. */
    val keepLongFrom: OpsSeverity = OpsSeverity.ERROR
)

/** واجهة التخزين التي يكتب إليها [OpsRecorder]؛ التنفيذ الفعلي Room. */
interface OpsEventSink {
    suspend fun insert(events: List<OpsEvent>)
    /** يطبّق سياسة الاحتفاظ ويُرجع عدد الصفوف المحذوفة. */
    suspend fun prune(policy: OpsRetentionPolicy, nowMs: Long): Int
}

/** حجم تقريبي للصف (بالبايت) لحساب سقف التخزين. */
fun OpsEvent.approxBytes(): Int =
    (operation.length + (module?.length ?: 0) + (target?.length ?: 0) + (requestBody?.length ?: 0) + (responseBody?.length ?: 0) +
        (errorMessage?.length ?: 0) + (stackTrace?.length ?: 0) + (errorCode?.length ?: 0) + 96)
