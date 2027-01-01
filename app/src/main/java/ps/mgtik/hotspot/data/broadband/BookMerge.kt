package ps.mgtik.hotspot.data.broadband

import ps.mgtik.hotspot.domain.broadband.Broadband as B
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * دمج سجلين لراوتر واحد (عند الاستعادة أو ضم ملف قديم). لا يُحذف شيء، ولا يُعاد ما حُذف بعد أخذ النسخة،
 * وتكرار الدمج لا يغير النتيجة. [current] يفوز عند التساوي.
 */
object BookMerge {
    fun merge(current: Book, incoming: Book): Book {
        val subs = LinkedHashMap(current.subs)
        // ما أزيح لأن الاسم صار لحساب آخر يُحفظ في الأرشيف
        val replaced = mutableListOf<Archived>()
        for ((name, other) in incoming.subs) {
            // الاسم أولاً؛ وبالمعرّف فقط إن أعيدت تسمية الحساب (اسمه القديم ليس في النسخة الأخرى)
            val key = if (name in subs || other.uid.isEmpty()) name
                else subs.entries.firstOrNull { it.value.uid == other.uid && it.key !in incoming.subs }?.key ?: name
            val mine = subs[key]
            if (mine == null) {
                if (!deletedSince(current, name, other)) subs[key] = other
            } else if (mine.uid.isNotEmpty() && other.uid.isNotEmpty() && mine.uid != other.uid) {
                val (kept, dropped) = if (other.edited > mine.edited) other to mine else mine to other
                subs[key] = kept
                replaced += Archived(
                    LocalDateTime.ofInstant(Instant.ofEpochSecond(dropped.edited), ZoneId.systemDefault()).toString(),
                    key, "استعادة", "", dropped)
            } else subs[key] = meta(mine, other)
        }
        val archive = (current.archive + incoming.archive + replaced)
            .distinctBy { it.time to it.name }.sortedByDescending { it.time }
        val events = (current.events + incoming.events).distinct().sortedByDescending { it.time }.take(5000)
        val daily = (current.daily.keys + incoming.daily.keys).associateWith { day ->
            val a = current.daily[day] ?: Day()
            val b = incoming.daily[day] ?: Day()
            // أقصى القيمتين لا مجموعهما: اليوم نفسه قد يكون في السجلين
            Day(maxOf(a.up, b.up), maxOf(a.down, b.down), maxOf(a.peakOnline, b.peakOnline))
        }
        return current.copy(
            subs = subs, planDays = incoming.planDays + current.planDays, events = events, daily = daily, archive = archive,
            routerId = current.routerId.ifEmpty { incoming.routerId }
        )
    }

    private fun meta(a: B.Meta, b: B.Meta): B.Meta {
        val (first, second) = if (b.edited > a.edited) b to a else a to b
        // الأحدث تعديلاً يفوز، لكن الفارغ لا يمحو غير الفارغ أبداً
        fun text(f: (B.Meta) -> String) = f(first).ifBlank { f(second) }
        // حالة الاشتراك: الأحدث مراجعة؛ وعند التساوي لا يغلب سجلٌ خالٍ سجلاً فيه تاريخ أو تعليق
        fun has(m: B.Meta) = m.end != null || m.suspended
        val state = if (b.rev > a.rev || (b.rev == a.rev && !has(a) && has(b))) b else a
        return first.copy(
            fullName = text { it.fullName }, phone = text { it.phone }, notes = text { it.notes },
            start = state.start, end = state.end, suspended = state.suspended, rev = state.rev,
            uid = state.uid.ifEmpty { a.uid.ifEmpty { b.uid } },
            um = a.um || b.um, umPackage = a.umPackage.ifBlank { b.umPackage },
            totalUp = maxOf(a.totalUp, b.totalUp), totalDown = maxOf(a.totalDown, b.totalDown),
            lastSeen = maxOf(a.lastSeen, b.lastSeen),
            lastIp = if (b.lastSeen > a.lastSeen) b.lastIp else a.lastIp,
            lastMac = if (b.lastSeen > a.lastSeen) b.lastMac else a.lastMac
        )
    }

    private fun deletedSince(current: Book, name: String, incoming: B.Meta) = current.archive.any { a ->
        val same = if (incoming.uid.isNotEmpty() && a.meta.uid.isNotEmpty()) a.meta.uid == incoming.uid else a.name == name
        same && incoming.edited <= seconds(a.time)
    }

    private fun seconds(time: String) =
        runCatching { LocalDateTime.parse(time).atZone(ZoneId.systemDefault()).toEpochSecond() }.getOrDefault(Long.MAX_VALUE)
}
