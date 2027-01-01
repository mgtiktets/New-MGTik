package ps.mgtik.hotspot.ops.diagnostics

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsStatus
import java.security.MessageDigest

/**
 * بصمة تجميع: حدثان لهما نفس البصمة يُعدّان نفس المشكلة.
 *  - لو وُجد stack: نوع الحدث + صنف الاستثناء + صنف السبب الجذري + أعلى 3 إطارات (بلا أرقام الأسطر حتى لا تتفرع المشكلة بين الإصدارات).
 *    الإطارات تُفضَّل من حزمة التطبيق، وإلا أعلى الإطارات عموماً.
 *  - بلا stack: المصدر + العملية + رمز الخطأ + الرسالة بعد تطبيع الأجزاء المتغيرة (أرقام، عناوين، معرّفات، نصوص مقتبسة).
 * البصمة لا تعتمد على الوقت ولا على معرّف الارتباط ولا على جسم الطلب (قد يحمل بيانات متغيرة).
 */
object IssueFingerprint {

    const val APP_PACKAGE_PREFIX = "ps.mgtik."
    private const val TOP_FRAMES = 3

    /** هل يستحق الحدث أن يتحول إلى مشكلة؟ أخطاء وانهيارات وANR وطلبات فاشلة/منتهية المهلة. */
    fun isIssueCandidate(e: OpsEvent): Boolean = when (e.kind) {
        OpsKind.ERROR, OpsKind.CRASH, OpsKind.ANR -> true
        OpsKind.REQUEST -> e.status == OpsStatus.FAILED || e.status == OpsStatus.TIMEOUT
        OpsKind.EVENT -> false
    }

    fun of(e: OpsEvent): String? = if (isIssueCandidate(e)) hash(material(e)) else null

    internal fun material(e: OpsEvent): String {
        val stack = e.stackTrace
        if (!stack.isNullOrBlank()) {
            val lines = stack.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val head = exceptionClass(lines.firstOrNull { !it.startsWith("at ") && !it.startsWith("Caused by") && !it.startsWith("...") } ?: lines.first())
            val root = lines.lastOrNull { it.startsWith("Caused by:") }?.removePrefix("Caused by:")?.trim()?.let(::exceptionClass).orEmpty()
            val frames = topFrames(lines)
            return listOf(e.kind.name, head, root, frames.joinToString(">")).joinToString("|")
        }
        return listOf(e.kind.name, e.source.name, e.operation, e.errorCode.orEmpty(), normalizeMessage(e.errorMessage.orEmpty())).joinToString("|")
    }

    /** يستخرج اسم الصنف من سطر مثل `java.io.IOException: boom`. */
    internal fun exceptionClass(line: String): String = line.substringBefore(':').trim().take(200)

    internal fun topFrames(lines: List<String>): List<String> {
        val frames = lines.filter { it.startsWith("at ") }.map(::normalizeFrame)
        val app = frames.filter { it.startsWith(APP_PACKAGE_PREFIX) }
        return (if (app.isNotEmpty()) app else frames).take(TOP_FRAMES)
    }

    /** `at pkg.Cls.method(File.kt:123)` → `pkg.Cls.method(File.kt)`. وإطارات lambda/المولّدة تُطبَّع (`$1`, `$$ExternalSyntheticLambda3`). */
    internal fun normalizeFrame(frame: String): String {
        val f = frame.removePrefix("at ").trim()
        return f.replace(Regex(":\\d+\\)"), ")")
            .replace(Regex("\\\$\\\$ExternalSyntheticLambda\\d+"), "\$\$Lambda")
            .replace(Regex("\\\$\\d+"), "\$N")
    }

    private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val IPV4 = Regex("\\b\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d+)?\\b")
    private val HEX = Regex("\\b0x[0-9a-fA-F]+\\b|\\b[0-9a-fA-F]{16,}\\b")
    private val QUOTED = Regex("\"[^\"]*\"|'[^']*'")
    private val NUMBER = Regex("\\d+")
    private val SPACES = Regex("\\s+")

    /** يُزيل الأجزاء المتغيرة من الرسالة حتى تتجمع الأخطاء المتشابهة. */
    fun normalizeMessage(msg: String): String =
        msg.take(500).replace(UUID, "<id>").replace(IPV4, "<ip>").replace(HEX, "<hex>")
            .replace(QUOTED, "<s>").replace(NUMBER, "<n>").replace(SPACES, " ").trim().lowercase()

    internal fun hash(s: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }.take(16)
    }
}
