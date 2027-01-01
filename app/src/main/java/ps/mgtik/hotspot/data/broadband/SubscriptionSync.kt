package ps.mgtik.hotspot.data.broadband

import ps.mgtik.hotspot.domain.broadband.Broadband as B
import ps.mgtik.hotspot.domain.broadband.SubscriptionTag
import ps.mgtik.hotspot.domain.network.Row

/** مطابقة حالة الاشتراك على الراوتر (المرجع) مع سجل التطبيق. لا تكتب على الراوتر؛ تقترح فقط. */
object SubscriptionSync {
    enum class Kind { ROUTER_OLDER, TAG_MISSING, OTHER_ACCOUNT, UNWRITABLE_COMMENT, BROKEN_TAG, DUPLICATE_ID }
    data class Conflict(val name: String, val kind: Kind, val routerEnd: Long?, val appEnd: Long?)
    data class Write(val secretId: String, val name: String, val comment: String, val meta: B.Meta)
    data class Result(val book: Book, val writes: List<Write>, val conflicts: List<Conflict>)

    sealed interface One {
        data class Adopted(val meta: B.Meta) : One
        data class Differs(val kind: Kind) : One
        /** لا وسم ولا تعارض. */
        object Untagged : One
    }

    fun one(tag: SubscriptionTag?, meta: B.Meta?): One {
        if (tag == null) return if (meta != null && meta.rev > 0 && (meta.end != null || meta.suspended))
            One.Differs(Kind.TAG_MISSING) else One.Untagged
        val old = meta ?: B.Meta()
        return when {
            old.uid.isNotEmpty() && old.uid != tag.id -> One.Differs(Kind.OTHER_ACCOUNT)
            tag.rev < old.rev -> One.Differs(Kind.ROUTER_OLDER)
            else -> One.Adopted(old.copy(uid = tag.id, end = tag.end, suspended = tag.hold, rev = tag.rev,
                start = old.start.takeIf { tag.end != null }))
        }
    }

    private fun managed(m: B.Meta) = m.end != null || m.suspended || m.fullName.isNotBlank() || m.phone.isNotBlank() || m.notes.isNotBlank()

    /** إعادة التسمية على الراوتر: الوسم ينتقل مع الحساب فتنتقل بياناته الإدارية إلى اسمه الجديد. */
    private fun relink(secrets: List<Row>, book: Book, time: String): Book {
        val names = secrets.map { it["name"].orEmpty() }.toSet()
        val tags = secrets.mapNotNull { s -> SubscriptionTag.parse(s["comment"].orEmpty())?.let { s["name"].orEmpty() to it.id } }
        val once = tags.groupingBy { it.second }.eachCount()
        var next = book
        for ((name, id) in tags) {
            if (once[id] != 1 || next.subs[name]?.uid == id) continue
            val old = next.subs.entries.firstOrNull { it.value.uid == id && it.key !in names }?.key ?: continue
            if (next.subs[name]?.let(::managed) == true) continue
            val meta = next.subs.getValue(old)
            next = next.copy(subs = next.subs - old + (name to meta),
                counters = next.counters[old]?.let { next.counters - old + (name to it) } ?: next.counters)
                .log(time, name, "account", "أُعيدت تسمية الحساب على الراوتر من $old")
        }
        return next
    }

    /** [write] = المهمة مفعّلة على الراوتر، فتُنقل تواريخ الحسابات القديمة إليه. */
    fun reconcile(secrets: List<Row>, book: Book, write: Boolean, stamp: Long, time: String, newId: () -> String): Result {
        var next = relink(secrets, book, time)
        val subs = next.subs.toMutableMap()
        val writes = mutableListOf<Write>()
        val conflicts = mutableListOf<Conflict>()
        val shared = secrets.mapNotNull { SubscriptionTag.parse(it["comment"].orEmpty())?.id }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        for (secret in secrets.filter(B::isPppoeSecret)) {
            val name = secret["name"].orEmpty()
            val comment = secret["comment"].orEmpty()
            val tag = SubscriptionTag.parse(comment)
            val meta = subs[name]
            if (SubscriptionTag.broken(comment)) {
                conflicts += Conflict(name, Kind.BROKEN_TAG, null, meta?.end)
                continue
            }
            // وسم منسوخ مع حساب (Copy في Winbox): صاحبه من يعرفه التطبيق بهذا المعرّف
            if (tag != null && tag.id in shared && meta?.uid != tag.id) {
                conflicts += Conflict(name, Kind.DUPLICATE_ID, tag.end, meta?.end)
                continue
            }
            when (val result = one(tag, meta)) {
                is One.Adopted -> subs[name] = result.meta
                is One.Differs -> conflicts += Conflict(name, result.kind, tag?.end, meta?.end)
                One.Untagged -> if (write && meta != null && !meta.um && managed(meta)) {
                    if (!SubscriptionTag.writable(comment)) conflicts += Conflict(name, Kind.UNWRITABLE_COMMENT, null, meta.end)
                    else {
                        val new = SubscriptionTag(meta.uid.ifEmpty(newId), meta.end, meta.suspended, stamp)
                        writes += Write(secret.getValue(".id"), name, SubscriptionTag.apply(comment, new),
                            meta.copy(uid = new.id, rev = new.rev))
                    }
                }
            }
        }
        next = next.copy(subs = subs)
        return Result(next, writes, conflicts)
    }
}
