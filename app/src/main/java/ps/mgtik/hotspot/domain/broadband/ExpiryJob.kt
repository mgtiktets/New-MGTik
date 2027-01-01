package ps.mgtik.hotspot.domain.broadband

import ps.mgtik.hotspot.domain.network.Row
import java.time.LocalDate

/**
 * انتهاء اشتراكات PPP على الراوتر نفسه: سكربت ومجدول يعملان والتطبيق مغلق والهاتف منقطع. RouterOS 6.49 و7.
 * يقرأ وسم [SubscriptionTag] فقط، فلا يمس حساباً لا يديره المركز. آمن للتكرار: كل تشغيل يعطل المنتهي ويقطع جلسته.
 */
object ExpiryJob {
    const val NAME = "mgtik-ppp-expiry"
    const val VERSION = 1
    const val INTERVAL = "10m"
    const val POLICY = "read,write"
    const val EVENT = "/system script run $NAME"

    enum class State { NOT_INSTALLED, ACTIVE, DISABLED, OUTDATED, UNKNOWN }
    data class Status(val state: State, val clockProblem: String? = null, val runs: String = "") {
        val active get() = state == State.ACTIVE
    }

    /** [floor] أقدم تاريخ مقبول لساعة الراوتر (YYYYMMDD): ساعة أُعيد ضبطها للوراء لا تنفذ شيئاً. */
    fun source(floor: Long): String = """
# $NAME v$VERSION
:local d [/system clock get date]
:local y; :local m; :local dd
:if ([:pick ${'$'}d 4 5] = "-") do={
  :set y [:pick ${'$'}d 0 4]; :set m [:pick ${'$'}d 5 7]; :set dd [:pick ${'$'}d 8 10]
} else={
  :set y [:pick ${'$'}d 7 11]; :set dd [:pick ${'$'}d 4 6]
  :set m (([:find "janfebmaraprmayjunjulaugsepoctnovdec" [:pick ${'$'}d 0 3] -1] / 3) + 1)
  :if (${'$'}m < 10) do={ :set m ("0" . ${'$'}m) }
}
:local now [:tonum (${'$'}y . ${'$'}m . ${'$'}dd)]
:if (${'$'}now < $floor) do={
  :log error "$NAME: router clock is behind, nothing done"
} else={
  :foreach i in=[/ppp secret find where comment~"mgtik id="] do={
    :do {
      :local c [/ppp secret get ${'$'}i comment]
      :local s [:find ${'$'}c "{mgtik " -1]
      :local q [:find ${'$'}c "{mgtik " ${'$'}s]
      :while ([:typeof ${'$'}q] != "nil") do={
        :set s ${'$'}q
        :set q [:find ${'$'}c "{mgtik " ${'$'}s]
      }
      :local z [:find ${'$'}c "}" ${'$'}s]
      :local p [:find ${'$'}c " exp=" ${'$'}s]
      :local ok false
      :if (([:typeof ${'$'}p] != "nil") && ([:typeof ${'$'}z] != "nil")) do={
        :if ((${'$'}p < ${'$'}z) && ([:pick ${'$'}c (${'$'}p + 9) (${'$'}p + 10)] = "-") && ([:pick ${'$'}c (${'$'}p + 12) (${'$'}p + 13)] = "-")) do={ :set ok true }
      }
      :if (${'$'}ok) do={
        :local e [:tonum ([:pick ${'$'}c (${'$'}p + 5) (${'$'}p + 9)] . [:pick ${'$'}c (${'$'}p + 10) (${'$'}p + 12)] . [:pick ${'$'}c (${'$'}p + 13) (${'$'}p + 15)])]
        :if ((${'$'}e > 20000000) && (${'$'}e <= ${'$'}now)) do={
          :local n [/ppp secret get ${'$'}i name]
          :if ([/ppp secret get ${'$'}i disabled] = false) do={
            /ppp secret disable ${'$'}i
            :log warning ("$NAME: expired " . ${'$'}n)
          }
          :foreach a in=[/ppp active find where name=${'$'}n and service=pppoe] do={ /ppp active remove ${'$'}a }
        }
      }
    } on-error={ :log error "$NAME: failed on one account" }
  }
}
""".trimStart()

    fun version(source: String) = Regex("# $NAME v(\\d+)").find(source)?.groupValues?.get(1)?.toIntOrNull()

    /** تاريخ الراوتر بصيغتي v6 ‏(jan/31/2027) وv7 ‏(2027-01-31). */
    fun day(text: String): Long? = runCatching {
        if (text.length == 10 && text[4] == '-') LocalDate.parse(text).toEpochDay()
        else {
            val (m, d, y) = text.lowercase().split('/')
            val month = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec").indexOf(m) + 1
            LocalDate.of(y.toInt(), month, d.toInt()).toEpochDay()
        }
    }.getOrNull()

    fun floorOf(day: Long): Long = LocalDate.ofEpochDay(day).let { it.year * 10_000L + it.monthValue * 100 + it.dayOfMonth }

    fun clockProblem(clock: Row?, today: Long): String? {
        val routerDay = clock?.get("date")?.let(::day) ?: return "تعذرت قراءة ساعة الراوتر"
        return if (kotlin.math.abs(routerDay - today) > 1)
            "تاريخ الراوتر ${LocalDate.ofEpochDay(routerDay)} يخالف تاريخ الهاتف؛ اضبط NTP في الراوتر" else null
    }

    fun status(scripts: List<Row>, schedulers: List<Row>, clock: Row?, today: Long): Status {
        val script = scripts.firstOrNull { it["name"] == NAME }
        val job = schedulers.firstOrNull { it["name"] == NAME }
        val state = when {
            script == null || job == null -> State.NOT_INSTALLED
            job["disabled"] == "true" || script["invalid"] == "true" -> State.DISABLED
            (version(script["source"].orEmpty()) ?: 0) < VERSION || job["on-event"] != EVENT -> State.OUTDATED
            else -> State.ACTIVE
        }
        return Status(state, clockProblem(clock, today), job?.get("run-count").orEmpty())
    }
}
