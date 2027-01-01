package ps.mgtik.hotspot.ops.terminal

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import javax.inject.Inject
import javax.inject.Singleton

/** نتيجة تنفيذ أمر؛ الفروق بين فشل الأمر وفشل الاتصال وانتهاء المهلة صريحة ولا تُدمج. */
enum class TerminalStatus {
    SUCCESS,
    /** الأمر وصل للراوتر فرفضه (قيمة/عنصر/صلاحية): الاتصال سليم. */
    COMMAND_REJECTED,
    /** تعذر الوصول للراوتر أو المصادقة أو الخدمة: الأمر لم يُعرف مصيره. */
    CONNECTION_FAILED,
    /** مهلة اتصال/استجابة. */
    TIMEOUT,
    /** تجاوز العملية سقفها الزمني الكلي والاتصال حي. */
    OPERATION_TIMEOUT,
    /** رُفض قبل الإرسال (الراوتر غير متصل أو غير مهيأ): لم يصل شيء للراوتر. */
    NOT_SENT,
    /** النقل الحالي لا يدعم هذا الأمر. */
    UNSUPPORTED,
    /** نجح جزء من العناصر ورُفض الباقي (التقرير لكل عنصر في [TerminalOutcome.failures]). */
    PARTIAL,
    ERROR
}

/** عنصر رفضه الراوتر في عملية جماعية: [ref] معرّفه (`*ID`) كما وصل من الراوتر أو كما كُتب في الأمر. */
data class ItemFailure(val ref: String, val message: String)

data class TerminalOutcome(
    val status: TerminalStatus,
    /** الصفوف كما أعادها الراوتر (نصوص). */
    val rows: List<Map<String, String>> = emptyList(),
    val message: String? = null,
    val errorCode: String? = null,
    /** وسيلة النقل الفعلية (REST/API) عند توفرها. */
    val transport: RouterConnectionType? = null,
    val affected: Int? = null,
    val durationMs: Long = 0L,
    /** العناصر المرفوضة في عملية جماعية (فارغة لغيرها). */
    val failures: List<ItemFailure> = emptyList(),
    /** عدد العناصر التي استُهدفت في عملية جماعية (null لغيرها). */
    val total: Int? = null
) {
    val isSuccess: Boolean get() = status == TerminalStatus.SUCCESS
}

/**
 * ينفّذ [TerminalCommand] عبر [RouterConnectionManager] نفسه (لا اتصال مستقل): نفس البوابة والمهل وإسقاط الاتصال المعطوب.
 */
@Singleton
class TerminalExecutor @Inject constructor(private val connectionManager: RouterConnectionManager) {

    private class Payload(
        val rows: List<Map<String, String>> = emptyList(),
        val affected: Int? = null,
        val transport: RouterConnectionType,
        val partialMessage: String? = null,
        val unsupported: Boolean = false,
        val failures: List<ItemFailure> = emptyList(),
        val total: Int? = null
    )

    suspend fun execute(config: RouterConfig, cmd: TerminalCommand, clock: () -> Long = System::currentTimeMillis): TerminalOutcome {
        val started = clock()
        val kind = if (cmd.isBulk()) RouterOpKind.BULK else RouterOpKind.STANDARD
        val result = connectionManager.execute(config, kind = kind) { api -> run(api, cmd) }
        val took = clock() - started
        return when (result) {
            is AppResult.Success -> {
                val p = result.data
                when {
                    p.unsupported -> TerminalOutcome(TerminalStatus.UNSUPPORTED, transport = p.transport, message = p.partialMessage, durationMs = took)
                    // لم يُنفَّذ أي عنصر وكلها رُفضت: رفض للأمر (لا «جزئي»)، مع بقاء قائمة العناصر
                    p.failures.isNotEmpty() && (p.affected ?: 0) == 0 ->
                        TerminalOutcome(TerminalStatus.COMMAND_REJECTED, p.rows, p.partialMessage, ApiError.CODE_ROUTER_REJECTED, p.transport, 0, took, p.failures, p.total)
                    p.partialMessage != null -> TerminalOutcome(TerminalStatus.PARTIAL, p.rows, p.partialMessage, ApiError.CODE_ROUTER_REJECTED, p.transport, p.affected, took, p.failures, p.total)
                    else -> TerminalOutcome(TerminalStatus.SUCCESS, p.rows, null, null, p.transport, p.affected, took, total = p.total)
                }
            }
            is AppResult.Error -> TerminalOutcome(classify(result.error), message = result.error.message, errorCode = result.error.code, durationMs = took)
            is AppResult.Loading -> TerminalOutcome(TerminalStatus.ERROR, durationMs = took)
        }
    }

    /**
     * عدد العناصر التي سيطالها أمر ذو أهداف متعددة، لعرضه في حوار التأكيد قبل التنفيذ.
     * أهداف `[find ...]` تُعدّ بقراءة `.id` فقط (لا يُعدَّل شيء)، والأهداف الصريحة تُعدّ من الأمر نفسه دون اتصال.
     * null = لا أهداف متعددة في الأمر، أو تعذّر العدّ (الراوتر غير متاح مثلاً): الواجهة تعرض التأكيد دون رقم ولا تختلق عدداً.
     */
    suspend fun countTargets(config: RouterConfig, cmd: TerminalCommand): Int? {
        val target = when (cmd) {
            is TerminalCommand.Update -> cmd.target
            is TerminalCommand.Remove -> cmd.target
            is TerminalCommand.Toggle -> cmd.target
            is TerminalCommand.Action -> cmd.target
            else -> null
        } ?: return null
        return when (target) {
            is Target.Refs -> target.values.size
            is Target.Find -> when (val r = connectionManager.execute(config, kind = RouterOpKind.STANDARD) { api -> api.print(cmd.path, target.query, listOf(".id")).size }) {
                is AppResult.Success -> r.data
                else -> null
            }
        }
    }

    private fun TerminalCommand.isBulk(): Boolean = when (this) {
        is TerminalCommand.Update -> target is Target.Find
        is TerminalCommand.Remove -> target is Target.Find
        is TerminalCommand.Toggle -> target is Target.Find
        is TerminalCommand.Action -> target is Target.Find
        else -> false
    }

    private suspend fun run(api: RouterApi, cmd: TerminalCommand): Payload {
        val transport = api.kind
        return when (cmd) {
            is TerminalCommand.Print -> {
                val rows = api.print(cmd.path, cmd.query, cmd.props).map { it.toStringMap() }
                // count-only: العدد وحده كما في RouterOS، لا الصفوف كلها
                Payload(rows = if (cmd.countOnly) listOf(mapOf("count" to rows.size.toString())) else rows, affected = rows.size, transport = transport)
            }
            is TerminalCommand.Add -> { api.add(cmd.path, cmd.attrs); Payload(affected = 1, transport = transport) }
            is TerminalCommand.Update -> {
                if (cmd.target == null) {
                    try { api.setSingle(cmd.path, cmd.attrs); Payload(affected = 1, transport = transport) }
                    catch (e: UnsupportedOperationException) { Payload(transport = transport, unsupported = true, partialMessage = e.message) }
                } else forEachTarget(api, cmd.path, cmd.target, transport) { ref -> api.set(cmd.path, ref, cmd.attrs) }
            }
            is TerminalCommand.Remove -> forEachTarget(api, cmd.path, cmd.target, transport) { ref ->
                if (!api.remove(cmd.path, ref)) throw RouterCommandRejected("no such item")
            }
            is TerminalCommand.Toggle -> forEachTarget(api, cmd.path, cmd.target, transport) { ref ->
                api.set(cmd.path, ref, mapOf("disabled" to if (cmd.disabled) "yes" else "no"))
            }
            is TerminalCommand.Action -> {
                if (cmd.target == null) { api.action(cmd.path, cmd.action, null); Payload(affected = 1, transport = transport) }
                else forEachTarget(api, cmd.path, cmd.target, transport) { ref -> api.action(cmd.path, cmd.action, ref) }
            }
            is TerminalCommand.Generic -> {
                // export عبر API/REST لا يعيد نصاً؛ «ناجح» بلا مخرجات كان مضللاً
                if (cmd.path.endsWith("/export") && "file" !in cmd.attrs) {
                    Payload(transport = transport, unsupported = true, partialMessage = "export does not return text over API/REST; add file=<name>")
                } else {
                    val rows = api.commandRows(cmd.path, GenericCommands.bounded(cmd.path, cmd.attrs)).map { it.toStringMap() }
                    Payload(rows = rows, transport = transport)
                }
            }
        }
    }

    /**
     * يطبّق العملية على كل هدف بالتسلسل ويكمل بعد رفض عنصر (رفض العنصر مستقل عن غيره): يُبلَّغ كل عنصر مرفوض مع رسالة الراوتر.
     * عنصر وحيد مرفوض = رفض عادي للأمر. أخطاء الاتصال والإلغاء تُمرَّر كما هي إلى المدير المركزي (ما نُفّذ قبلها غير معروف هنا).
     */
    private suspend fun forEachTarget(api: RouterApi, path: String, target: Target, transport: RouterConnectionType, op: suspend (String) -> Unit): Payload {
        val refs: List<String> = when (target) {
            is Target.Refs -> target.values
            is Target.Find -> api.print(path, target.query, listOf(".id")).mapNotNull { (it[".id"] as? JsonPrimitive)?.content }
        }
        var done = 0
        val failures = ArrayList<ItemFailure>()
        for (ref in refs) {
            try { op(ref); done++ }
            catch (e: CancellationException) { throw e }
            catch (e: RouterCommandRejected) {
                if (refs.size == 1) throw e
                failures += ItemFailure(ref, e.routerMessage)
            }
        }
        if (failures.isEmpty()) return Payload(affected = done, transport = transport, total = refs.size)
        return Payload(affected = done, transport = transport, partialMessage = "$done/${refs.size}: ${failures.first().message}", failures = failures, total = refs.size)
    }

    companion object {
        fun classify(e: ApiError): TerminalStatus = when (e.code) {
            ApiError.CODE_ROUTER_REJECTED, ApiError.CODE_ROUTER_PERMISSION_DENIED -> TerminalStatus.COMMAND_REJECTED
            ApiError.CODE_OPERATION_TIMEOUT -> TerminalStatus.OPERATION_TIMEOUT
            ApiError.CODE_TIMEOUT -> TerminalStatus.TIMEOUT
            ApiError.CODE_ROUTER_OFFLINE, ApiError.CODE_ROUTER_NOT_CONFIGURED -> TerminalStatus.NOT_SENT
            else -> if (ApiError.isRouterConnectivityCode(e.code)) TerminalStatus.CONNECTION_FAILED else TerminalStatus.ERROR
        }
    }
}

private fun JsonObject.toStringMap(): Map<String, String> =
    entries.associate { (k, v) -> k to ((v as? JsonPrimitive)?.content ?: v.toString()) }

/** نص خام مشابه لإخراج RouterOS: سطر لكل صف بصيغة `# k=v k="قيمة بمسافة"`. */
fun formatRowsAsText(rows: List<Map<String, String>>): String = buildString {
    rows.forEachIndexed { i, row ->
        append(i).append(' ')
        row.entries.joinTo(this, " ") { (k, v) -> if (v.any { it.isWhitespace() } || v.isEmpty()) "$k=\"$v\"" else "$k=$v" }
        append('\n')
    }
}.trimEnd()
