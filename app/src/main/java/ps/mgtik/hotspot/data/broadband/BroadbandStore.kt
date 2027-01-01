package ps.mgtik.hotspot.data.broadband

import kotlinx.serialization.json.*
import ps.mgtik.hotspot.domain.broadband.Broadband.Meta
import java.io.File

data class Event(val time: String, val user: String, val type: String, val text: String)
data class Day(val up: Long = 0, val down: Long = 0, val peakOnline: Int = 0)
data class UsageCounter(val session: String, val up: Long, val down: Long)
data class Archived(val time: String, val name: String, val source: String, val profile: String, val meta: Meta)

/** سجل المركز لراوتر واحد، منفصل تماماً عن بيانات الهوتسبوت. */
data class Book(
    val subs: Map<String, Meta> = emptyMap(),
    val planDays: Map<String, Int> = emptyMap(),
    val events: List<Event> = emptyList(),
    val daily: Map<Long, Day> = emptyMap(),
    val counters: Map<String, UsageCounter> = emptyMap(),
    /** null = لم تُرصد الجلسات بعد، فلا تُسجل أحداث اتصال وهمية عند أول قراءة. */
    val online: Set<String>? = null,
    val archive: List<Archived> = emptyList(),
    /** الرقم التسلسلي للراوتر: يربط السجل به مهما تغير عنوان الاتصال. */
    val routerId: String = ""
) {
    fun log(time: String, user: String, type: String, text: String) =
        copy(events = (listOf(Event(time, user, type, text)) + events).take(MAX_EVENTS))

    private companion object { const val MAX_EVENTS = 5000 }
}

/**
 * ملف JSON لكل راوتر داخل `files/broadband/` (المجلد الذي تنسخه النسخة المحمولة)، يُكتب ذرياً.
 * المفتاح الرقم التسلسلي للراوتر، وإن تعذرت قراءته فعنوان الاتصال. ملف تالف يرمي خطأ بدل أن يُستبدل بسجل فارغ.
 */
class BroadbandStore(filesDir: File) {
    private val root = filesDir
    val dir = File(filesDir, DIR)

    private fun safe(text: String) = text.replace(Regex("[^A-Za-z0-9._-]"), "_")
    private fun idFile(id: String) = File(dir, "r_${safe(id)}.json")
    private fun hostFile(host: String) = File(dir, "h_${safe(host)}.json")

    /** ملفات الإصدارات السابقة (في جذر التطبيق) تُنقل إلى المجلد الجديد. */
    fun migrateLegacy() {
        root.listFiles { f -> f.isFile && f.name.startsWith("broadband_") && f.name.endsWith(".json") }?.forEach { old ->
            dir.mkdirs()
            val target = File(dir, "h_" + old.name.removePrefix("broadband_"))
            if (!target.exists()) old.renameTo(target)
        }
    }

    fun load(host: String, routerId: String = "", names: Set<String> = emptySet()): Book {
        migrateLegacy()
        val byHost = hostFile(host)
        if (routerId.isEmpty()) return read(byHost) ?: Book()
        val mine = read(idFile(routerId))
        var source = byHost
        var old = read(byHost)
        // نسخة قديمة أُخذت عبر عنوان آخر: نتعرف عليها بأسماء الحسابات (أغلبها على هذا الراوتر)
        if (old == null && mine == null && names.isNotEmpty()) {
            dir.listFiles { f -> f.name.startsWith("h_") && f.name.endsWith(".json") }.orEmpty().forEach { file ->
                val other = read(file)
                if (old == null && other != null && other.routerId.isEmpty() && other.subs.isNotEmpty() &&
                    other.subs.keys.count { it in names } * 2 > other.subs.size) { source = file; old = other }
            }
        }
        // سجل مفتاحه العنوان يُضم مرة واحدة، إن ثبت أنه لهذا الراوتر
        val found = old
        val belongs = found != null && (found.routerId == routerId ||
            found.routerId.isEmpty() && (found.subs.isEmpty() || found.subs.keys.any { it in names }))
        if (!belongs) return mine ?: Book(routerId = routerId)
        val merged = (mine?.let { BookMerge.merge(it, found!!) } ?: found!!).copy(routerId = routerId)
        write(idFile(routerId), merged)
        source.renameTo(File(dir, source.name + ".migrated"))
        return merged
    }

    fun save(host: String, book: Book) = write(if (book.routerId.isEmpty()) hostFile(host) else idFile(book.routerId), book)

    /** استعادة نسخة: يدمج سجلات [current] داخل [staged] قبل أن يحل محله، فلا يضيع ما على هذا الجهاز. */
    fun mergeInto(current: File, staged: File) {
        fun books(folder: File) = folder.listFiles { f -> f.name.endsWith(".json") }.orEmpty().associateWith { read(it)!! }
        val incoming = books(staged)
        for ((file, mine) in books(current)) {
            val match = incoming.entries.firstOrNull { it.key.name == file.name }
                ?: incoming.entries.firstOrNull { mine.routerId.isNotEmpty() && it.value.routerId == mine.routerId }
            if (match == null) write(File(staged, file.name), mine)
            else write(match.key, BookMerge.merge(mine, match.value))
        }
        current.listFiles { f -> !f.name.endsWith(".json") }.orEmpty().forEach { it.copyTo(File(staged, it.name), overwrite = true) }
    }

    private fun read(f: File): Book? = if (f.exists()) decode(Json.parseToJsonElement(f.readText()).jsonObject) else null

    private fun write(f: File, book: Book) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(encode(book).toString())
        if (!tmp.renameTo(f)) {
            // لا نكتب فوق آخر نسخة سليمة عند فشل الاستبدال الذري.
            tmp.delete()
            throw java.io.IOException("تعذر حفظ سجل البرودباند ذرياً؛ بقيت النسخة السابقة دون تغيير")
        }
    }

    private fun meta(m: Meta) = buildJsonObject {
        put("fullName", m.fullName); put("phone", m.phone); put("notes", m.notes)
        m.start?.let { put("start", it) }; m.end?.let { put("end", it) }
        put("suspended", m.suspended); put("um", m.um); put("umPackage", m.umPackage); put("up", m.totalUp); put("down", m.totalDown)
        put("lastIp", m.lastIp); put("lastMac", m.lastMac); put("lastSeen", m.lastSeen)
        put("uid", m.uid); put("rev", m.rev); put("edited", m.edited)
    }

    private fun meta(o: JsonObject) = Meta(o.s("fullName"), o.s("phone"), o.s("notes"), o.l("start"), o.l("end"),
        o.s("suspended") == "true", o.s("um") == "true", o.s("umPackage"), o.l("up") ?: 0, o.l("down") ?: 0,
        o.s("lastIp"), o.s("lastMac"), o.s("lastSeen"), o.s("uid"), o.l("rev") ?: 0, o.l("edited") ?: 0)

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonPrimitive?.longOrNull
    private fun JsonObject.o(k: String) = this[k]?.jsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.a(k: String) = this[k]?.jsonArray?.map { it.jsonObject }.orEmpty()

    private fun encode(b: Book) = buildJsonObject {
        put("subs", JsonObject(b.subs.mapValues { meta(it.value) }))
        put("plans", JsonObject(b.planDays.mapValues { JsonPrimitive(it.value) }))
        put("events", JsonArray(b.events.map { e -> buildJsonObject { put("t", e.time); put("u", e.user); put("k", e.type); put("x", e.text) } }))
        put("daily", JsonObject(b.daily.entries.associate { (d, v) ->
            d.toString() to buildJsonObject { put("up", v.up); put("down", v.down); put("peak", v.peakOnline) } }))
        put("counters", JsonObject(b.counters.mapValues { (_, c) -> buildJsonObject { put("s", c.session); put("up", c.up); put("down", c.down) } }))
        put("router", b.routerId)
        b.online?.let { set -> put("online", JsonArray(set.map(::JsonPrimitive))) }
        put("archive", JsonArray(b.archive.map { a -> buildJsonObject {
            put("t", a.time); put("n", a.name); put("src", a.source); put("p", a.profile); put("meta", meta(a.meta)) } }))
    }

    private fun decode(o: JsonObject) = Book(
        subs = o.o("subs").mapValues { meta(it.value.jsonObject) },
        planDays = o.o("plans").mapValues { it.value.jsonPrimitive.int },
        events = o.a("events").map { Event(it.s("t"), it.s("u"), it.s("k"), it.s("x")) },
        daily = o.o("daily").entries.associate { (k, v) ->
            val d = v.jsonObject
            k.toLong() to Day(d.l("up") ?: 0, d.l("down") ?: 0, (d.l("peak") ?: 0).toInt())
        },
        counters = o.o("counters").mapValues { val c = it.value.jsonObject; UsageCounter(c.s("s"), c.l("up") ?: 0, c.l("down") ?: 0) },
        online = o["online"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet(),
        archive = o.a("archive").map { Archived(it.s("t"), it.s("n"), it.s("src"), it.s("p"), meta(it.o("meta"))) },
        routerId = o.s("router")
    )

    companion object { const val DIR = "broadband" }
}
