package ps.mgtik.hotspot.domain.umengine

/**
 * User Manager Intelligence Engine — المرحلة 1 (نواة نقية بلا شبكة ولا Android).
 * الحالات الداخلية الموحدة لتعيين Profile. القيمة الخام التي أعادها الراوتر تبقى محفوظة بجانبها دائماً ([UserProfileAssignment.rawState]).
 */
enum class ProfileState { ACTIVE, WAITING, RUNNING, USED, UNKNOWN }

enum class DataCompleteness {
    COMPLETE,
    /** حقل أساسي ناقص (اسم الباقة أو الحالة الخام). */
    PARTIAL,
    /** الحالة الخام لا يعرفها جدول التحويل: تُحفظ خامّاً ولا تُخمَّن. */
    STATE_UNRECOGNIZED
}

/** صف user-profile كما قرأته طبقة البيانات (خام، قبل التفسير). [sourceId] = معرّف الراوتر `.id` عند توفره. */
data class RawAssignmentRow(
    val sourceId: String?,
    val profile: String?,
    val rawState: String?,
    val endTimeEpochSeconds: Long? = null
)

/**
 * تعيين Profile واحد لمستخدم. كل صف راوتر = تعيين واحد؛ لا دمج ولا حذف (المنتهي يبقى، والمتكرر بالاسم نفسه يبقى سجلات مستقلة).
 * [assignmentId] = معرّف الراوتر إن وُجد، وإلا معرّف اصطناعي ثابت (مستخدم#باقة#رقم ظهور) لا يعتمد على الترتيب بين الباقات المختلفة.
 */
data class UserProfileAssignment(
    val assignmentId: String,
    val username: String,
    val profileName: String,
    val state: ProfileState,
    val rawState: String?,
    val endTime: Long?,
    val sourceId: String?,
    val lastUpdated: Long,
    val dataCompleteness: DataCompleteness
)

/**
 * جدول تحويل الحالة الخام ← الداخلية. موثّق لـ RouterOS 7 (user-profile.state: waiting/running/running-active/used/ended).
 * قيم v6.49.23 الفعلية **لم تُثبَت بعد على راوتر**: أي قيمة غير معروفة تعطي UNKNOWN (لا تخمين)، وتُضاف هنا في مكان واحد بعد تقرير التدقيق.
 * «ended» (انتهت فترتها) تُعامل USED لأن الحالات الداخلية لا تحوي ENDED، والخام يبقى محفوظاً.
 */
class ProfileStateMapping(table: Map<String, ProfileState>) {
    private val table = table.mapKeys { it.key.trim().lowercase() }

    fun resolve(raw: String?): ProfileState = table[raw?.trim()?.lowercase()] ?: ProfileState.UNKNOWN

    companion object {
        val DEFAULT = ProfileStateMapping(
            mapOf(
                "running-active" to ProfileState.ACTIVE,
                "running" to ProfileState.RUNNING,
                "waiting" to ProfileState.WAITING,
                "used" to ProfileState.USED,
                "ended" to ProfileState.USED
            )
        )
    }
}

object AssignmentFactory {
    fun build(
        username: String, rows: List<RawAssignmentRow>, nowMs: Long, mapping: ProfileStateMapping = ProfileStateMapping.DEFAULT
    ): List<UserProfileAssignment> {
        val ordinals = HashMap<String, Int>()
        return rows.map { r ->
            val name = r.profile?.trim().orEmpty()
            val ordinal = ordinals.merge(name.lowercase(), 1) { a, b -> a + b }!!
            val state = mapping.resolve(r.rawState)
            val id = r.sourceId?.takeIf { it.isNotBlank() } ?: "$username#$name#$ordinal"
            val completeness = when {
                state == ProfileState.UNKNOWN && !r.rawState.isNullOrBlank() -> DataCompleteness.STATE_UNRECOGNIZED
                name.isEmpty() || r.rawState.isNullOrBlank() -> DataCompleteness.PARTIAL
                else -> DataCompleteness.COMPLETE
            }
            UserProfileAssignment(id, username, name, state, r.rawState, r.endTimeEpochSeconds, r.sourceId?.takeIf { it.isNotBlank() }, nowMs, completeness)
        }
    }
}
