package ps.mgtik.hotspot.ops.terminal

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

/** يحوّل نتيجة تنفيذ في Terminal إلى حدث تشغيلي (يظهر لاحقاً في Monitor/Diagnostics). */
object TerminalOpsMapper {

    fun severity(s: TerminalStatus): OpsSeverity = when (s) {
        TerminalStatus.SUCCESS -> OpsSeverity.INFO
        TerminalStatus.COMMAND_REJECTED, TerminalStatus.NOT_SENT, TerminalStatus.UNSUPPORTED, TerminalStatus.PARTIAL -> OpsSeverity.WARN
        TerminalStatus.CONNECTION_FAILED, TerminalStatus.TIMEOUT, TerminalStatus.OPERATION_TIMEOUT, TerminalStatus.ERROR -> OpsSeverity.ERROR
    }

    fun status(s: TerminalStatus): OpsStatus = when (s) {
        TerminalStatus.SUCCESS -> OpsStatus.SUCCESS
        TerminalStatus.TIMEOUT, TerminalStatus.OPERATION_TIMEOUT -> OpsStatus.TIMEOUT
        else -> OpsStatus.FAILED
    }

    /** اسم العملية: `terminal:` + الفعل + المسار (بلا قيم) ليبقى قابلاً للتجميع والبحث. */
    fun operationName(cmd: TerminalCommand): String {
        val verb = when (cmd) {
            is TerminalCommand.Print -> "print"; is TerminalCommand.Add -> "add"; is TerminalCommand.Update -> "set"
            is TerminalCommand.Remove -> "remove"; is TerminalCommand.Toggle -> if (cmd.disabled) "disable" else "enable"
            is TerminalCommand.Action -> cmd.action; is TerminalCommand.Generic -> "command"
        }
        return "terminal:$verb ${cmd.path}"
    }

    /**
     * حدث وصفي فقط: العملية والحالة والمدة والرمز والوجهة. نص الأمر ونتيجته لا يُنسخان هنا بل يبقيان في سجل Terminal
     * ([TerminalStore]) ويُربطان بنفس [correlationId]: مالك واحد للبيانات، ولا تخزين ولا عرض مزدوج. [raw] يبقى في التوقيع للتوافق.
     */
    @Suppress("UNUSED_PARAMETER")
    fun toEvent(raw: String, cmd: TerminalCommand, outcome: TerminalOutcome, startedAtMs: Long, correlationId: String, target: String?, appVersion: String?): OpsEvent {
        return OpsEvent(
            timestampMs = startedAtMs, source = OpsSource.ROUTEROS, kind = if (outcome.isSuccess) OpsKind.REQUEST else OpsKind.ERROR,
            severity = severity(outcome.status), status = status(outcome.status), correlationId = correlationId,
            operation = operationName(cmd), module = "terminal", target = target, transport = outcome.transport?.name,
            durationMs = outcome.durationMs,
            errorCode = outcome.errorCode ?: if (outcome.isSuccess) null else outcome.status.name,
            errorMessage = outcome.message, appVersion = appVersion
        )
    }

    /** خطأ في الكتابة (لم يُرسل شيء): يُسجَّل كحدث تحذيري بلا وجهة. */
    fun parseErrorEvent(raw: String, error: ParseError, detail: String, nowMs: Long, correlationId: String, appVersion: String?) = OpsEvent(
        timestampMs = nowMs, source = OpsSource.APP, kind = OpsKind.EVENT, severity = OpsSeverity.WARN, status = OpsStatus.FAILED,
        correlationId = correlationId, operation = "terminal:parse", module = "terminal", requestBody = raw,
        errorCode = error.name, errorMessage = detail.ifEmpty { null }, appVersion = appVersion
    )

    @Suppress("UNUSED_PARAMETER")
    fun cancelledEvent(raw: String, cmd: TerminalCommand, startedAtMs: Long, nowMs: Long, correlationId: String, target: String?) = OpsEvent(
        timestampMs = startedAtMs, source = OpsSource.ROUTEROS, kind = OpsKind.EVENT, severity = OpsSeverity.INFO, status = OpsStatus.CANCELLED,
        correlationId = correlationId, operation = operationName(cmd), module = "terminal", target = target, durationMs = nowMs - startedAtMs
    )

    /** فشل تحقق `@expect` بعد أمر نجح: حدث وصفي بنفس معرّف ارتباط الأمر (لا مشكلة: البوابة أدّت دورها). */
    fun checkFailedEvent(detail: String, nowMs: Long, correlationId: String, target: String?): OpsEvent = OpsEvent(
        timestampMs = nowMs, source = OpsSource.APP, kind = OpsKind.EVENT, severity = OpsSeverity.WARN, status = OpsStatus.FAILED,
        correlationId = correlationId, operation = "terminal:check", module = "terminal", target = target, errorCode = "CHECK_FAILED", errorMessage = detail
    )
}
