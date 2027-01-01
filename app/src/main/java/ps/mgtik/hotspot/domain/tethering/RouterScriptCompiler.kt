package ps.mgtik.hotspot.domain.tethering

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * يحوّل السياسات إلى سكربت RouterOS يعمل على الراوتر وحده (مجدول كل 30 ثانية)، فيستمر المنع والتطبيق مغلق.
 * أول قاعدة منطبقة تغلب بنفس ترتيب [PolicyResolver]. عناوين القوائم مؤقتة (RAM) وتنتهي إن توقف السكربت.
 * لم يُختبر بعد على RouterOS 6.49.23. يفترض أن كل جلسة RADIUS هي User Manager v6، وأن مطابقة الأسماء حساسة لحالة الأحرف.
 */
object RouterScriptCompiler {
    const val NAME = "mgtik-tether"
    private const val BLOCK = EnforcementPlanner.BLOCK_LIST
    private const val WATCH = EnforcementPlanner.WATCH_LIST
    private const val HIT = EnforcementPlanner.TTL_HIT_LIST
    private const val DIRECT = EnforcementPlanner.DIRECT_HIT_LIST
    private const val S1 = EnforcementPlanner.STRIKE1_LIST
    private const val S2 = EnforcementPlanner.STRIKE2_LIST
    private const val AUTO = EnforcementPlanner.AUTO_LIST
    private const val EVENT = EnforcementPlanner.EVENT_LIST

    private fun menu(path: String) = "/" + path.removePrefix("/").replace('/', ' ')

    /** يزيل كل ما أضفناه ولا شيء غيره. */
    val uninstall: String = buildString {
        appendLine("/system scheduler remove [find name=\"$NAME\"]")
        appendLine("/system script remove [find name=\"$NAME\"]")
        listOf(EnforcementPlanner.MANGLE, EnforcementPlanner.RAW, EnforcementPlanner.FILTER).forEach {
            appendLine("${menu(it)} remove [find comment~\"^${EnforcementPlanner.TAG}:\"]")
        }
        EnforcementPlanner.allLists.forEach { appendLine("/ip firewall address-list remove [find list=\"$it\"]") }
    }

    private fun add(rule: TetherRule) =
        menu(rule.path) + " add" + rule.attrs.entries.joinToString("") { " ${it.key}=\"${it.value}\"" }

    fun install(policies: List<TetherPolicy>, settings: TetherSettings, nowMs: Long, zone: TimeZone): String {
        if (!settings.enabled) return uninstall
        return buildString {
            append(uninstall)
            val rules = EnforcementPlanner.rules(settings.hops)
            listOf(EnforcementPlanner.RAW, EnforcementPlanner.MANGLE).forEach { path ->
                rules.filter { it.path == path }.asReversed().forEach { appendLine(add(it) + " place-before=0") }
            }
            appendLine("/system script add name=\"$NAME\" policy=read,write source={")
            append(scriptBody(policies, settings, nowMs, zone))
            appendLine("}")
            appendLine("/system scheduler add name=\"$NAME\" interval=30s policy=read,write on-event=\"/system script run $NAME\"")
            appendLine("/system script run $NAME")
        }
    }

    fun scriptBody(policies: List<TetherPolicy>, settings: TetherSettings, nowMs: Long, zone: TimeZone): String {
        val rules = policies.filter { it.enabled && !it.isExpired(nowMs) }.sortedWith(PolicyResolver.precedence)
        val profileSources = rules.flatMap { profilesOf(it.target) }.map { it.source }.toSet()
        return buildString {
            if (rules.any { it.expiresAtMs != null }) {
                // التاريخ على v6 بصيغة dec/26/2026 وعلى v7 الأحدث 2026-12-26
                appendLine(":local d [/system clock get date]")
                appendLine(":local t [/system clock get time]")
                appendLine(":local y; :local m; :local dd")
                appendLine(":if ([:pick \$d 4 5] = \"-\") do={")
                appendLine(":set y [:pick \$d 0 4]; :set m [:pick \$d 5 7]; :set dd [:pick \$d 8 10]")
                appendLine("} else={")
                appendLine(":set y [:pick \$d 7 11]; :set dd [:pick \$d 4 6]")
                appendLine(":set m (([:find \"janfebmaraprmayjunjulaugsepoctnovdec\" [:pick \$d 0 3]] / 3) + 1)")
                appendLine(":if (\$m < 10) do={ :set m (\"0\" . \$m) }")
                appendLine("}")
                appendLine(":local now [:tonum (\$y . \$m . \$dd . [:pick \$t 0 2] . [:pick \$t 3 5])]")
            }
            if (AccountSource.USER_MANAGER in profileSources) {
                // :parse يؤجل تحليل المسار للتشغيل: المسار غير الموجود على هذا الإصدار لا يُسقط السكربت
                appendLine(":local um6; :do { :set um6 [:parse \":return [/tool user-manager user get [find username=\\\$u] actual-profile]\"] } on-error={}")
                appendLine(":local um7; :do { :set um7 [:parse \":return [/user-manager user-profile get [find user=\\\$u state=\\\"running-active\\\"] profile]\"] } on-error={}")
                appendLine(":local um7r; :do { :set um7r [:parse \":return [/user-manager user-profile get [find user=\\\$u state=\\\"running\\\"] profile]\"] } on-error={}")
            }
            appendLine(":local total [:len [/ip hotspot active find]]")
            appendLine(":local suspects [:len [/ip firewall address-list find list=\"$S2\"]]")
            appendLine(":local wantB \";\"")
            appendLine(":local wantW \";\"")
            appendLine(":foreach a in=[/ip hotspot active find] do={")
            appendLine(":local u [/ip hotspot active get \$a user]")
            appendLine(":local ip [:tostr [/ip hotspot active get \$a address]]")
            appendLine(":local src \"H\"")
            appendLine(":if ([/ip hotspot active get \$a radius]) do={ :set src \"U\" }")
            appendLine(":local p \"\"")
            if (AccountSource.HOTSPOT in profileSources) appendLine(
                ":if (\$src = \"H\") do={ :do { :set p [/ip hotspot user get [find name=\$u] profile] } on-error={} }"
            )
            if (AccountSource.USER_MANAGER in profileSources) appendLine(
                ":if (\$src = \"U\") do={\n:do { :set p [\$um6 u=\$u] } on-error={}\n:if ([:len \$p] = 0) do={ :do { :set p [\$um7 u=\$u] } on-error={} }\n:if ([:len \$p] = 0) do={ :do { :set p [\$um7r u=\$u] } on-error={} }\n}"
            )
            appendLine(":local act \"\"")
            appendLine(":local rank 0")
            rules.forEach { rule ->
                val expiry = rule.expiresAtMs?.let { " && (\$now < ${stamp(it, zone)})" }.orEmpty()
                appendLine(":if ((\$act = \"\") && ${condition(rule.target)}$expiry) do={ :set act \"${code(rule.action)}\"; :set rank ${rule.target.level.rank} }")
            }
            appendLine(":if (\$act = \"\") do={ :set act \"${code(settings.defaultAction)}\"; :set rank 0 }")
            // Fail safe: do not enforce a less-specific block when profile policies exist but profile is unknown.
            if (AccountSource.HOTSPOT in profileSources) appendLine(
                ":if ((\$src = \"H\") && ([:len \$p] = 0) && (\$rank <= ${ScopeLevel.PROFILE.rank})) do={ :set act \"M\" }"
            )
            if (AccountSource.USER_MANAGER in profileSources) appendLine(
                ":if ((\$src = \"U\") && ([:len \$p] = 0) && (\$rank <= ${ScopeLevel.PROFILE.rank})) do={ :set act \"M\" }"
            )
            appendLine(":local block (\$act = \"B\")")
            appendLine(":if (\$act != \"E\") do={")
            appendLine(":set wantW (\$wantW . \$ip . \";\")")
            // ثلاث دورات متتالية مع رصد حديث (مهلته دقيقة) = مشاركة مستمرة لا حزمة شاردة
            appendLine(":if ([:len [/ip firewall address-list find list=\"$HIT\" address=\$ip]] > 0) do={")
            appendLine(":if ([:len [/ip firewall address-list find list=\"$S2\" address=\$ip]] > 0) do={")
            appendLine(":local e [/ip firewall address-list find list=\"$S2\" address=\$ip]")
            appendLine("/ip firewall address-list set \$e timeout=2m")
            appendLine(":if (\$act != \"A\") do={")
            appendLine(":local eventKey (\$src . \"|\" . \$u . \"|\" . \$p . \"|\" . \$act)")
            appendLine(":if ([:len [/ip firewall address-list find list=\"$EVENT\" address=\$ip comment=\$eventKey]] = 0) do={ /ip firewall address-list add list=\"$EVENT\" address=\$ip timeout=1d comment=\$eventKey }")
            appendLine("}")
            if (settings.autoBlock) {
                // إن ظهر أكثر من نصف المتصلين كمشاركين فالأرجح راوتر وسيط: لا منع تلقائي
                appendLine(":if ((\$act = \"M\") && ([:len [/ip firewall address-list find list=\"$DIRECT\" address=\$ip]] > 0) && !(\$total >= 5 && (\$suspects * 2) > \$total)) do={")
                appendLine(":local x [/ip firewall address-list find list=\"$AUTO\" address=\$ip]")
                appendLine(":if ([:len \$x] = 0) do={ /ip firewall address-list add list=\"$AUTO\" address=\$ip timeout=15m comment=(\$src . \"|\" . \$u) } else={ /ip firewall address-list set \$x timeout=15m }")
                appendLine("}")
            }
            appendLine("} else={")
            appendLine(":local next \"$S1\"")
            appendLine(":if ([:len [/ip firewall address-list find list=\"$S1\" address=\$ip]] > 0) do={ :set next \"$S2\" }")
            appendLine(":do { /ip firewall address-list add list=\$next address=\$ip timeout=2m } on-error={}")
            appendLine("}")
            appendLine("}")
            appendLine("}")
            if (settings.autoBlock) appendLine(
                ":if ((\$act = \"M\") && ([:len [/ip firewall address-list find list=\"$AUTO\" address=\$ip comment=(\$src . \"|\" . \$u)]] > 0)) do={ :set block true }"
            )
            appendLine(":if (\$block) do={ :set wantB (\$wantB . \$ip . \";\") }")
            appendLine("}")
            sync(BLOCK, "wantB")
            sync(WATCH, "wantW")
        }
    }

    /** يحذف ما لم يعد مطلوباً، ويجدد مهلة الموجود، ويضيف الناقص. */
    private fun StringBuilder.sync(list: String, want: String) {
        appendLine(":foreach e in=[/ip firewall address-list find list=\"$list\"] do={")
        appendLine(":local x [/ip firewall address-list get \$e address]")
        appendLine(":if ([:typeof [:find \$$want (\";\" . \$x . \";\")]] != \"num\") do={ /ip firewall address-list remove \$e }")
        appendLine("}")
        appendLine(":foreach a in=[/ip hotspot active find] do={")
        appendLine(":local ip [:tostr [/ip hotspot active get \$a address]]")
        appendLine(":if ([:typeof [:find \$$want (\";\" . \$ip . \";\")]] = \"num\") do={")
        appendLine(":local e [/ip firewall address-list find list=\"$list\" address=\$ip]")
        val cut = if (list == BLOCK) "; :do { /ip firewall connection remove [find src-address~(\"^\" . \$ip . \":\")] } on-error={}" else ""
        appendLine(":if ([:len \$e] = 0) do={ /ip firewall address-list add list=\"$list\" address=\$ip timeout=5m$cut } else={ /ip firewall address-list set \$e timeout=5m }")
        appendLine("}")
        appendLine("}")
    }

    private fun code(a: TetherAction) = when (a) {
        TetherAction.BLOCK -> "B"
        TetherAction.ALLOW -> "A"
        TetherAction.EXCLUDE -> "E"
        TetherAction.MONITOR -> "M"
    }

    private fun src(s: AccountSource) = if (s == AccountSource.HOTSPOT) "H" else "U"

    private fun condition(t: PolicyTarget): String = when (t) {
        PolicyTarget.Everyone -> "true"
        is PolicyTarget.Source -> "(\$src = \"${src(t.source)}\")"
        is PolicyTarget.User -> anyOf("u", listOf(t.user.source to t.user.name))
        is PolicyTarget.UserGroup -> anyOf("u", t.users.map { it.source to it.name })
        is PolicyTarget.Profile -> anyOf("p", listOf(t.profile.source to t.profile.name))
        is PolicyTarget.ProfileGroup -> anyOf("p", t.profiles.map { it.source to it.name })
    }

    private fun anyOf(variable: String, refs: List<Pair<AccountSource, String>>) =
        if (refs.isEmpty()) "false" else refs.joinToString(" || ", "(", ")") { (source, name) ->
            "((\$src = \"${src(source)}\") && (\$$variable = \"${escape(name)}\"))"
        }

    private fun profilesOf(t: PolicyTarget) = when (t) {
        is PolicyTarget.Profile -> listOf(t.profile)
        is PolicyTarget.ProfileGroup -> t.profiles
        else -> emptyList()
    }

    /** منطقة الراوتر من ساعته المحلية (yyyyMMddHHmm) ولحظة UTC، مقربة لربع ساعة. */
    fun routerZone(localStamp: Long, nowMs: Long): TimeZone {
        val local = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set((localStamp / 100_000_000).toInt(), (localStamp / 1_000_000 % 100).toInt() - 1,
                (localStamp / 10_000 % 100).toInt(), (localStamp / 100 % 100).toInt(), (localStamp % 100).toInt())
        }.timeInMillis
        val quarter = 900_000L
        val offset = Math.floorDiv(local - nowMs + quarter / 2, quarter) * quarter
        return java.util.SimpleTimeZone(offset.toInt(), "router")
    }

    /** يمنع خروج الاسم من النص المقتبس إلى أوامر. */
    fun escape(value: String): String = buildString {
        value.forEach { c ->
            if (c == '\\' || c == '"' || c == '$' || c == '?') append('\\')
            if (c >= ' ') append(c)
        }
    }

    private fun stamp(ms: Long, zone: TimeZone): Long {
        val c = GregorianCalendar(zone).apply { timeInMillis = ms }
        return c.get(Calendar.YEAR) * 100_000_000L + (c.get(Calendar.MONTH) + 1) * 1_000_000L +
            c.get(Calendar.DAY_OF_MONTH) * 10_000L + c.get(Calendar.HOUR_OF_DAY) * 100L + c.get(Calendar.MINUTE)
    }
}
