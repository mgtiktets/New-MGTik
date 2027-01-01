package ps.mgtik.hotspot.ops.terminal

/** هدف أمر تعديل/حذف: أسماء أو معرّفات صريحة، أو اختيار بشروط `[find k=v]` (شروط المساواة فقط). */
sealed interface Target {
    /** أسماء أو معرّفات (`*1D`) مفصولة بفاصلة في الأمر الأصلي. */
    data class Refs(val values: List<String>) : Target
    /** `[find ...]`: شروط مساواة؛ خريطة فارغة = كل العناصر (يُعامل كخطر). */
    data class Find(val query: Map<String, String>) : Target
}

/** أمر RouterOS بعد التحليل، مترجماً إلى عمليات [ps.mgtik.hotspot.core.network.RouterApi] المدعومة فعلاً. */
sealed interface TerminalCommand {
    /** المسار بصيغة `/ip/hotspot/user`. */
    val path: String

    data class Print(override val path: String, val query: Map<String, String>, val props: List<String>, val countOnly: Boolean) : TerminalCommand
    data class Add(override val path: String, val attrs: Map<String, String>) : TerminalCommand
    /** target = null: مسار مفرد (`/system/identity set name=x`). */
    data class Update(override val path: String, val target: Target?, val attrs: Map<String, String>) : TerminalCommand
    data class Remove(override val path: String, val target: Target) : TerminalCommand
    data class Toggle(override val path: String, val target: Target, val disabled: Boolean) : TerminalCommand
    data class Action(override val path: String, val action: String, val target: Target?) : TerminalCommand
    /** أمر على المسار نفسه (مثل `/system/reboot`)؛ [path] يشمل كلمة الأمر. */
    data class Generic(override val path: String, val attrs: Map<String, String>) : TerminalCommand
}

/** الأمر نفسه على أهداف أخرى (إعادة محاولة العناصر الفاشلة)؛ null للأوامر التي لا هدف لها. */
fun TerminalCommand.withTarget(t: Target): TerminalCommand? = when (this) {
    is TerminalCommand.Update -> copy(target = t)
    is TerminalCommand.Remove -> copy(target = t)
    is TerminalCommand.Toggle -> copy(target = t)
    is TerminalCommand.Action -> copy(target = t)
    else -> null
}

enum class ParseError {
    EMPTY,
    /** سكربت RouterOS (`:foreach`، متغيرات، كتل، `;`، `|`...) غير مدعوم عبر REST/API. */
    UNSUPPORTED_SCRIPTING,
    /** شروط where غير المساواة (`~ > < != and or`) غير مدعومة: الراوتر عبر API/REST يقبل مساواة فقط. */
    UNSUPPORTED_WHERE_OPERATOR,
    /** أرقام العناصر (`remove 3`) نسبية لجلسة CLI؛ استعمل الاسم أو `*ID` أو `[find ...]`. */
    NUMBERS_NOT_SUPPORTED,
    UNBALANCED_QUOTE,
    UNBALANCED_BRACKET,
    MISSING_PATH,
    MISSING_TARGET,
    MISSING_ATTRS,
    BAD_ARGUMENT,
    /** سطر يبدأ بـ `@` غير صالح: تعليمة مجهولة، فارغة، أو `@expect` بلا أمر يسبقه. */
    BAD_DIRECTIVE, MASKED_SECRET
}

sealed interface ParseResult {
    data class Ok(val command: TerminalCommand) : ParseResult
    data class Err(val error: ParseError, val detail: String = "") : ParseResult
}
