package ps.mgtik.hotspot.domain.governance.change

import ps.mgtik.hotspot.domain.governance.config.SectionId

enum class ChangeKind(val label: String) { DISABLE("تعطيل"), ENABLE("تفعيل"), SET_DNS("تغيير خوادم DNS") }
enum class Risk(val label: String) { LOW("منخفض"), MEDIUM("متوسط"), HIGH("مرتفع"), CRITICAL("حرج"), UNKNOWN("غير معروف") }
enum class Link(val label: String) { CONFIRMED("مؤكدة"), POSSIBLE("محتملة") }
enum class RequestStatus(val label: String) { DRAFT("مسودة"), CANCELLED("ملغى") }

data class Dependency(val section: SectionId, val key: String, val link: Link, val why: String)

data class ImpactReport(
    val risk: Risk,
    val reasons: List<String>,
    val affected: List<Dependency>,
    /** ما لا يستطيع التحليل رؤيته. */
    val unknowns: List<String>
)

data class ChangeRequest(
    val id: String,
    val routerId: String,
    val createdAtMs: Long,
    val kind: ChangeKind,
    val section: SectionId,
    val key: String,
    val label: String,
    val before: String,
    val after: String,
    val reason: String,
    val status: RequestStatus,
    /** وقت اللقطة التي بني عليها التحليل. */
    val basedOnMs: Long,
    val impact: ImpactReport
)

/** مسار اتصال التطبيق الحالي بالراوتر، لتقدير خطر قطعه. */
data class ManagementPath(val host: String, val servicePorts: Set<String>, val serviceNames: Set<String>)
