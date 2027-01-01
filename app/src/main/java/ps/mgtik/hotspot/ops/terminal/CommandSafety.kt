package ps.mgtik.hotspot.ops.terminal

/** مستوى أثر الأمر؛ يُطلب تأكيد صريح من [SENSITIVE] فما فوق. */
enum class SafetyLevel { READ, WRITE, SENSITIVE, DESTRUCTIVE }

enum class SafetyReason {
    REMOVE,
    BULK_SELECTION,
    DISRUPTIVE_COMMAND,
    SENSITIVE_PATH
}

data class Safety(val level: SafetyLevel, val reasons: Set<SafetyReason> = emptySet()) {
    val needsConfirmation: Boolean get() = level >= SafetyLevel.SENSITIVE
}

/** تصنيف أثر الأمر قبل التنفيذ. دالة نقية؛ التصنيف تحذيري ولا يمنع التنفيذ بعد التأكيد. */
object CommandSafety {

    /** كلمات أوامر تقطع الخدمة أو تمسح الإعدادات. */
    private val DISRUPTIVE = setOf("reboot", "shutdown", "reset-configuration", "reset", "upgrade", "downgrade", "format-drive", "factory-reset", "import", "run")

    /** مسارات حساسة: المصادقة، الخدمات، الجدار الناري، العناوين والتوجيه، الشهادات، الحزم والسكربتات. */
    private val SENSITIVE_PREFIXES = listOf(
        "/user", "/password", "/ip/service", "/ip/firewall", "/ip/address", "/ip/route", "/ip/dns", "/ip/ssh",
        "/certificate", "/system/package", "/system/script", "/system/scheduler", "/system/identity", "/system/ntp",
        "/interface", "/ppp", "/radius", "/tool/user-manager", "/user-manager", "/file", "/ip/hotspot/profile"
    )

    fun classify(cmd: TerminalCommand): Safety {
        val reasons = LinkedHashSet<SafetyReason>()
        var level = SafetyLevel.READ
        fun raise(l: SafetyLevel) { if (l > level) level = l }

        when (cmd) {
            is TerminalCommand.Print -> Unit
            is TerminalCommand.Add -> raise(SafetyLevel.WRITE)
            is TerminalCommand.Update -> raise(SafetyLevel.WRITE)
            is TerminalCommand.Toggle -> raise(SafetyLevel.WRITE)
            is TerminalCommand.Action -> raise(SafetyLevel.WRITE)
            is TerminalCommand.Remove -> { raise(SafetyLevel.DESTRUCTIVE); reasons += SafetyReason.REMOVE }
            is TerminalCommand.Generic -> if (!GenericCommands.isReadOnly(cmd.path)) {
                raise(SafetyLevel.WRITE)
                if (cmd.path.substringAfterLast('/').lowercase() in DISRUPTIVE) { raise(SafetyLevel.DESTRUCTIVE); reasons += SafetyReason.DISRUPTIVE_COMMAND }
            }
        }
        if (level > SafetyLevel.READ) {
            val target = when (cmd) {
                is TerminalCommand.Update -> cmd.target
                is TerminalCommand.Remove -> cmd.target
                is TerminalCommand.Toggle -> cmd.target
                is TerminalCommand.Action -> cmd.target
                else -> null
            }
            // اختيار بلا شروط يطال كل عناصر الجدول؛ واختيار شرطي (`[find k=v]`) أو عدة عناصر صريحة يطال عدداً لا يعرفه المستخدم مسبقاً،
            // فيُطلب تأكيده (SENSITIVE) مع عرض العدد المتوقع في الواجهة.
            if (target is Target.Find && target.query.isEmpty()) { raise(SafetyLevel.DESTRUCTIVE); reasons += SafetyReason.BULK_SELECTION }
            else if (target is Target.Find || (target as? Target.Refs)?.values?.size?.let { it > 1 } == true) { raise(SafetyLevel.SENSITIVE); reasons += SafetyReason.BULK_SELECTION }
            if (SENSITIVE_PREFIXES.any { cmd.path == it || cmd.path.startsWith("$it/") }) { raise(SafetyLevel.SENSITIVE); reasons += SafetyReason.SENSITIVE_PATH }
        }
        return Safety(level, reasons)
    }
}

/**
 * يخفي قيم الحقول السرية في نص الأمر قبل عرضه في السجل أو تسجيله. يعمل على النص الخام فلا يعتمد على نجاح التحليل.
 */
object CommandRedactor {
    private val PATTERN = Regex("""(?<![\w.-])([A-Za-z0-9._-]+)=("(?:[^"\\]|\\.)*"|\S*)""")
    const val MASK = "***"

    fun redact(command: String): String = PATTERN.replace(command) { m ->
        val key = m.groupValues[1]
        if (ps.mgtik.hotspot.ops.core.SecretKeys.isSecret(key)) "$key=$MASK" else m.value
    }
}
