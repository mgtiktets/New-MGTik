package ps.mgtik.hotspot.ops.tasks

import kotlinx.serialization.Serializable
import ps.mgtik.hotspot.data.scripts.RouterScriptNames
import ps.mgtik.hotspot.ops.core.OpsRedactor

/**
 * سطر من `/system scheduler` كما قرأه التطبيق، **بعد تنقية الأسرار** (هو أيضاً ما يُخزَّن مؤقتاً).
 * [scriptName]/[scriptLastStarted] عندما يشغّل `on-event` سكربتاً معروفاً.
 */
@Serializable
data class RouterSchedulerEntry(
    val id: String,
    val name: String,
    val comment: String = "",
    val disabled: Boolean = false,
    val startDate: String = "",
    val startTime: String = "",
    val interval: String = "",
    val nextRun: String = "",
    val runCount: Long? = null,
    val onEvent: String = "",
    val scriptName: String? = null,
    val scriptLastStarted: String? = null,
    val running: Boolean = false
)

object RouterTasks {
    private const val MAX_ACTION = 2000

    fun sanitize(text: String): String = OpsRedactor.cap(OpsRedactor.redact(text), MAX_ACTION)

    /**
     * مهمة واحدة لكل سطر في الراوتر (لا تكرار). المُدارة من التطبيق = اسمها `mgtik-run-<س>` وتشغّل السكربت <س> فعلاً؛
     * إن غُيّر أمرها خارجياً تُعامل كمهمة خارجية.
     * [live] = قراءة حالية؛ false = نسخة مخزَّنة فلا يُعرض منها «قيد التنفيذ».
     */
    fun toTask(e: RouterSchedulerEntry, live: Boolean): UnifiedTask {
        val managedScript = RouterScriptNames.managedScriptOf(e.name, e.onEvent)
        val enabled = !e.disabled
        return UnifiedTask(
            key = "router:${e.id}",
            owner = if (managedScript != null) TaskOwner.ROUTER_SCRIPT else TaskOwner.ROUTER_EXTERNAL,
            title = managedScript ?: e.name,
            detail = e.comment.takeIf { it.isNotBlank() },
            enabled = enabled,
            cadence = Cadence.Router(e.interval, e.startTime, e.startDate),
            nextRun = when {
                !enabled -> NextRun.None
                e.nextRun.isNotBlank() -> NextRun.RouterClock(e.nextRun)
                else -> NextRun.Unavailable
            },
            // RouterOS لا يعيد نتيجة تنفيذ المجدول: غياب النتيجة ليس فشلاً
            state = if (live && e.running) TaskState.RUNNING else TaskState.UNAVAILABLE,
            action = e.onEvent.takeIf { it.isNotBlank() },
            router = RouterTaskInfo(e.runCount, e.scriptName, e.scriptLastStarted),
            link = if (managedScript != null) TaskLink.Scripts else TaskLink.RouterTerminal(printCommand(e.name))
        )
    }

    fun printCommand(name: String): String {
        val safe = name.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
        return "/system scheduler print detail where name=\"$safe\""
    }
}
