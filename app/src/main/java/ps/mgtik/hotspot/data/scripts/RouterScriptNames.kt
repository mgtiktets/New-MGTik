package ps.mgtik.hotspot.data.scripts

/** قواعد أسماء وربط السكربتات بالمجدول (نقية). مصدر واحد يستعمله قسم السكربتات ومركز المهام لمنع التكرار. */
object RouterScriptNames {
    private const val PREFIX = "mgtik-run-"

    fun managedName(script: String) = "$PREFIX$script"

    /** المجدول يشغّل السكربت إن كان on-event هو اسمه أو أمر `script run` عليه. */
    fun runsScript(onEvent: String, name: String): Boolean {
        val e = onEvent.trim()
        return e == name || Regex("script\\s+run\\s+\"?" + Regex.escape(name) + "\"?(\\s|;|$)").containsMatchIn(e)
    }

    /** اسم السكربت إن كانت هذه الجدولة من إنشاء التطبيق ولم يتغيّر هدفها؛ وإلا null. */
    fun managedScriptOf(schedulerName: String, onEvent: String): String? =
        schedulerName.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.takeIf { it.isNotEmpty() && runsScript(onEvent, it) }
}
