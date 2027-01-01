package ps.mgtik.hotspot.data.broadband

import ps.mgtik.hotspot.domain.broadband.Broadband as B

/** يدمج قراءة حية في السجل: أحداث الاتصال، آخر عنوان، والاستهلاك اليومي المرصود. */
object BroadbandSync {
    fun observe(
        book: Book, accounts: List<B.Account>, sessions: List<B.Session>, traffic: Map<String, B.Traffic>,
        today: Long, now: String
    ): Book {
        val names = accounts.map { it.name }.toSet()
        val bySession = sessions.filter { it.name in names }.groupBy { it.name }
        var next = book
        val subs = book.subs.toMutableMap()
        val counters = book.counters.toMutableMap()
        var up = 0L
        var down = 0L
        bySession.forEach { (name, list) ->
            var meta = subs[name] ?: B.Meta()
            val first = list.first()
            meta = meta.copy(lastIp = first.ip, lastMac = first.mac, lastSeen = now,
                um = meta.um || accounts.any { it.name == name && it.source == B.Source.USER_MANAGER })
            traffic[name]?.let { t ->
                val id = list.map { it.id }.sorted().joinToString(",")
                val old = counters[name]
                // أول رصد = خط أساس؛ جلسة جديدة = كل عدادها جديد
                val du = when { old == null -> 0L; old.session == id && t.up >= old.up -> t.up - old.up; else -> t.up }
                val dd = when { old == null -> 0L; old.session == id && t.down >= old.down -> t.down - old.down; else -> t.down }
                counters[name] = UsageCounter(id, t.up, t.down)
                meta = meta.copy(totalUp = meta.totalUp + du, totalDown = meta.totalDown + dd)
                up += du
                down += dd
            }
            subs[name] = meta
        }
        val online = bySession.keys
        book.online?.let { before ->
            (online - before).forEach { next = next.log(now, it, "session", "اتصل") }
            (before - online).filter { it in names }.forEach { next = next.log(now, it, "session", "انقطع") }
        }
        val day = book.daily[today] ?: Day()
        val daily = book.daily.filterKeys { it > today - 366 } +
            (today to Day(day.up + up, day.down + down, maxOf(day.peakOnline, online.size)))
        return next.copy(subs = subs, counters = counters, online = online, daily = daily)
    }

    /** الحسابات المحلية المنتهية التي ما زالت مفعّلة. */
    fun overdue(accounts: List<B.Account>, book: Book, today: Long) = accounts.filter { a ->
        a.source == B.Source.SECRET && !a.disabled && book.subs[a.name]?.end?.let { today >= it } == true
    }
}
