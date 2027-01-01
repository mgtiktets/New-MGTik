package ps.mgtik.hotspot.domain.scripts

/** تكرار تشغيل السكربت كما يفهمه المشغّل؛ [CUSTOM] = جدولة أُعدّت خارج التطبيق ولا تُعدَّل. */
enum class ScriptRepeat(val interval: String?) { NONE(null), HOURLY("1h"), DAILY("1d"), WEEKLY("7d"), CUSTOM(null) }

enum class ScriptFieldKind { INTERFACE, USER, FILE, TEXT }

/** أثر الأمر الذي يجب تنبيه المشغّل إليه قبل الحفظ أو التشغيل. */
enum class ScriptDanger { REBOOT, RESET, DELETE, DISABLE }

enum class ScriptTemplate(
    val field: ScriptFieldKind?,
    val suggestedName: String,
    val suggestedRepeat: ScriptRepeat,
    val suggestedTime: String
) {
    REBOOT(null, "mgtik-reboot", ScriptRepeat.DAILY, "04:00"),
    BACKUP(ScriptFieldKind.FILE, "mgtik-backup", ScriptRepeat.WEEKLY, "03:00"),
    DISCONNECT_ALL(null, "mgtik-disconnect-all", ScriptRepeat.NONE, "02:00"),
    CLEAR_COOKIES(null, "mgtik-clear-cookies", ScriptRepeat.DAILY, "05:00"),
    DISABLE_EXPIRED(null, "mgtik-disable-expired", ScriptRepeat.HOURLY, "00:00"),
    USER_OFF(ScriptFieldKind.USER, "mgtik-user-off", ScriptRepeat.NONE, "00:00"),
    USER_ON(ScriptFieldKind.USER, "mgtik-user-on", ScriptRepeat.NONE, "08:00"),
    INTERFACE_OFF(ScriptFieldKind.INTERFACE, "mgtik-port-off", ScriptRepeat.DAILY, "00:00"),
    INTERFACE_ON(ScriptFieldKind.INTERFACE, "mgtik-port-on", ScriptRepeat.DAILY, "07:00"),
    DNS_FLUSH(null, "mgtik-dns-flush", ScriptRepeat.NONE, "05:00"),
    NOTE(ScriptFieldKind.TEXT, "mgtik-note", ScriptRepeat.DAILY, "09:00");

    /** قيمة افتراضية للحقل الوحيد (اسم ملف النسخة). */
    val defaultValue: String get() = if (this == BACKUP) "mgtik-backup" else ""

    fun build(value: String): String {
        val v = ScriptRules.quote(value.trim())
        return when (this) {
            REBOOT -> "/system reboot"
            BACKUP -> "/system backup save name=$v"
            DISCONNECT_ALL -> "/ip hotspot active remove [find]"
            CLEAR_COOKIES -> "/ip hotspot cookie remove [find]"
            DISABLE_EXPIRED -> """
                :foreach u in=[/ip hotspot user find where disabled=no] do={
                  :local lim [/ip hotspot user get ${'$'}u limit-uptime]
                  :if ([:len ${'$'}lim] > 0) do={
                    :if (${'$'}lim > 0s && [/ip hotspot user get ${'$'}u uptime] >= ${'$'}lim) do={ /ip hotspot user disable ${'$'}u }
                  }
                }
            """.trimIndent()
            USER_OFF -> "/ip hotspot user disable [find name=$v]\n/ip hotspot active remove [find user=$v]"
            USER_ON -> "/ip hotspot user enable [find name=$v]"
            INTERFACE_OFF -> "/interface disable [find name=$v]"
            INTERFACE_ON -> "/interface enable [find name=$v]"
            DNS_FLUSH -> "/ip dns cache flush"
            NOTE -> ":log warning $v"
        }
    }
}

object ScriptRules {
    private val NAME = Regex("[A-Za-z0-9._-]{1,40}")
    private val TIME = Regex("([01]\\d|2[0-3]):[0-5]\\d")

    fun validName(name: String) = NAME.matches(name)
    fun validTime(time: String) = TIME.matches(time)

    /** نص المشغّل داخل علامتي اقتباس في RouterOS: لا يُنفَّذ منه شيء ($ و" و\ مهرَّبة، ولا أسطر جديدة). */
    fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\r", " ").replace("\n", " ") + "\""

    fun dangers(source: String): Set<ScriptDanger> = buildSet {
        val s = source.lowercase()
        if (Regex("\\b(reboot|shutdown)\\b").containsMatchIn(s)) add(ScriptDanger.REBOOT)
        if ("reset-configuration" in s) add(ScriptDanger.RESET)
        if (Regex("\\bremove\\b").containsMatchIn(s)) add(ScriptDanger.DELETE)
        if (Regex("\\bdisable\\b").containsMatchIn(s)) add(ScriptDanger.DISABLE)
    }

    /** يتعرف على سكربت أنشأه قالب (أو طابقه حرفياً) مع قيمة حقله، ليُشرح للمشغّل بلغته. */
    fun recognize(source: String): Pair<ScriptTemplate, String>? {
        val s = source.replace("\r\n", "\n").trim()
        val value = Regex("(?:name=|warning )\"((?:[^\"\\\\]|\\\\.)*)\"").find(s)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")?.replace("\\$", "$")?.replace("\\\\", "\\").orEmpty()
        return ScriptTemplate.entries.firstOrNull { it.build(value).replace("\r\n", "\n").trim() == s }?.let { it to value }
    }
}
