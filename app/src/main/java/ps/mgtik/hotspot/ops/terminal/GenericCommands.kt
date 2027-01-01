package ps.mgtik.hotspot.ops.terminal

/** أوامر الفحص التي تعيد صفوفاً ولا تغيّر شيئاً على الراوتر. */
object GenericCommands {
    private const val PING = "/ping"
    private const val TRACEROUTE = "/tool/traceroute"
    private const val TRAFFIC = "/interface/monitor-traffic"

    fun isReadOnly(path: String): Boolean = path == PING || path == TRACEROUTE || path == TRAFFIC

    /** عبر API تعمل هذه الأوامر بلا توقف ما لم تُحدَّد: تُضاف حدودها إن لم يكتبها المستخدم. */
    fun bounded(path: String, attrs: Map<String, String>): Map<String, String> = when {
        (path == PING || path == TRACEROUTE) && "count" !in attrs -> attrs + ("count" to "4")
        path == TRAFFIC && "once" !in attrs -> attrs + ("once" to "")
        else -> attrs
    }
}
