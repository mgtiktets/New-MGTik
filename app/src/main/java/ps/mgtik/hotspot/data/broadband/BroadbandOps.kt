package ps.mgtik.hotspot.data.broadband

import ps.mgtik.hotspot.domain.broadband.Broadband as B
import ps.mgtik.hotspot.domain.broadband.ExpiryJob
import ps.mgtik.hotspot.domain.broadband.SubscriptionTag
import ps.mgtik.hotspot.domain.network.Row
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CancellationException

sealed interface Op {
    val target: String
    data class Add(override val target: String, val password: String, val profile: String, val source: B.Source,
                   val fullName: String, val phone: String, val days: Long?, val end: Long? = null,
                   val notes: String = "") : Op
    /** ربط حساب User Manager موجود بمركز PPPoE دون تغييره على الراوتر. */
    data class Adopt(override val target: String) : Op
    data class Edit(override val target: String, val password: String, val fullName: String, val phone: String, val notes: String) : Op
    data class Enable(override val target: String, val enabled: Boolean) : Op
    /** تعطيل بسبب انتهاء المدة، وليس تعليقاً يدوياً. */
    data class Expire(override val target: String) : Op
    data class Renew(override val target: String, val days: Long) : Op
    data class Dates(override val target: String, val start: Long, val end: Long) : Op
    data class ChangeProfile(override val target: String, val profile: String) : Op
    data class Disconnect(override val target: String) : Op
    data class Delete(override val target: String) : Op
    data class SaveProfile(override val target: String, val id: String?, val upload: String, val download: String,
                           val local: String, val remote: String, val onlyOne: Boolean, val dns: String, val days: Int) : Op
    data class DeleteProfile(override val target: String) : Op
    data class AddPool(override val target: String, val ranges: String) : Op
    /** تثبيت مهمة الانتهاء على الراوتر أو تحديثها. */
    data class EnableExpiry(override val target: String = "الانتهاء التلقائي") : Op
    data class DisableExpiry(override val target: String = "الانتهاء التلقائي") : Op
    /** حل تعارض: [useApp] يكتب تاريخ التطبيق على الراوتر، وإلا يُعتمد ما على الراوتر. */
    data class Resolve(override val target: String, val useApp: Boolean) : Op
}

/** أوامر PPP على الراوتر؛ يسمح بالاختبار دون راوتر. */
interface RouterIo {
    suspend fun print(path: String): List<Row>
    suspend fun add(path: String, values: Map<String, String>)
    suspend fun set(path: String, id: String, values: Map<String, String>)
    suspend fun remove(path: String, id: String)
    suspend fun command(path: String, values: Map<String, String>)
}

/** عمليات User Manager، تنفذها خدمة UM الموجودة في المشروع (v6/v7). الفشل يرمي [OpFailed]. */
interface UmPort {
    /** null إن لم يوجد الحساب أو لم يكن User Manager مثبتاً. */
    suspend fun find(name: String): B.UmRow?
    suspend fun create(name: String, password: String, profile: String?)
    suspend fun setPassword(name: String, password: String)
    suspend fun setDisabled(name: String, disabled: Boolean)
    suspend fun delete(name: String)
    suspend fun activate(name: String, profile: String, renew: Boolean)
}

/** [notes] تنبيهات لعمليات نجحت لكن أثرها يحتاج توضيحاً للمشغل. */
data class OpsResult(val done: Int, val errors: List<String>, val notes: List<String> = emptyList())

class OpFailed(message: String) : Exception(message)

/** ينفذ العمليات واحدة واحدة. يُحفظ السجل بعد كل نجاح حتى لا يضيع إن انقطع الاتصال في منتصف دفعة. */
class BroadbandOps(
    private val io: RouterIo,
    private val um: UmPort,
    private val load: () -> Book,
    private val save: (Book) -> Unit,
    private val today: () -> Long = { LocalDate.now().toEpochDay() },
    private val now: () -> String = { LocalDateTime.now().withNano(0).toString() },
    private val audit: suspend (List<Event>) -> Unit = {},
    private val stamp: () -> Long = { System.currentTimeMillis() / 1000 },
    private val newId: () -> String = { java.util.UUID.randomUUID().toString().take(8) }
) {
    private var book = Book()
    private val notes = mutableListOf<String>()

    suspend fun run(ops: List<Op>): OpsResult {
        book = load()
        var done = 0
        val errors = mutableListOf<String>()
        notes.clear()
        for ((index, op) in ops.withIndex()) {
            val last = book.events.firstOrNull()
            try {
                apply(op)
                save(book)
                done++
            } catch (e: CancellationException) {
                throw e
            } catch (e: OpFailed) {
                errors += "${op.target}: ${e.message}"
            } catch (e: IllegalArgumentException) {
                errors += "${op.target}: ${e.message}"
            } catch (e: Exception) {
                // انقطاع الاتصال: نتوقف، ونبقي عدد ما نجح صحيحاً
                errors.add(0, "انقطع التنفيذ عند ${op.target}. لم تكتمل ${ops.size - index} عملية؛ حدّث وراجع قبل الإعادة. ${e.message.orEmpty()}")
                audit(book.events.takeWhile { it !== last })
                break
            }
            audit(book.events.takeWhile { it !== last })
        }
        return OpsResult(done, errors, notes.toList())
    }

    private fun fail(message: String): Nothing = throw OpFailed(message)
    private fun log(user: String, type: String, text: String) { book = book.log(now(), user, type, text) }
    private fun put(name: String, meta: B.Meta) { book = book.copy(subs = book.subs + (name to meta)) }
    private fun edited(meta: B.Meta) = meta.copy(edited = stamp())
    private fun meta(name: String) = book.subs[name] ?: B.Meta()

    private suspend fun secret(name: String) = io.print(B.SECRET).firstOrNull { it["name"] == name }
    private class Found(val source: B.Source, val id: String, val profile: String, val disabled: Boolean, val comment: String = "")

    private suspend fun find(name: String): Found {
        secret(name)?.let {
            if (!B.isPppoeSecret(it)) fail("الحساب يخص خدمة ${it["service"]} وليس PPPoE")
            return Found(B.Source.SECRET, it.getValue(".id"), it["profile"].orEmpty(), it["disabled"] == "true",
                it["comment"].orEmpty())
        }
        val user = um.find(name) ?: fail("الحساب لم يعد موجوداً على الراوتر")
        return Found(B.Source.USER_MANAGER, user.id, user.profile.ifBlank { meta(name).umPackage }, user.disabled)
    }

    private suspend fun disconnect(name: String): Int {
        val own = io.print(B.ACTIVE).filter { it["service"] == "pppoe" && it["name"] == name }
        own.forEach { io.remove(B.ACTIVE, it.getValue(".id")) }
        val remaining = io.print(B.ACTIVE).any { it["service"] == "pppoe" && it["name"] == name }
        if (remaining) fail("أرسل الراوتر أمر الفصل لكن الجلسة ما زالت نشطة؛ حدّث الحالة قبل إعادة المحاولة")
        return own.size
    }

    private suspend fun setDisabled(name: String, found: Found, disabled: Boolean) {
        if (found.source == B.Source.SECRET) {
            io.set(B.SECRET, found.id, mapOf("disabled" to if (disabled) "yes" else "no"))
            val actual = secret(name) ?: fail("الحساب اختفى بعد تعديل حالته")
            if ((actual["disabled"] == "true") != disabled) fail("لم يؤكد الراوتر حالة الحساب المطلوبة")
        } else {
            um.setDisabled(name, disabled)
            val actual = um.find(name) ?: fail("الحساب اختفى بعد تعديل حالته في User Manager")
            if (actual.disabled != disabled) fail("لم يؤكد User Manager حالة الحساب المطلوبة")
        }
    }

    private suspend fun requirePppProfile(name: String) {
        if (io.print(B.PROFILE).none { it["name"] == name }) fail("البروفايل $name غير موجود")
    }

    /** بيانات الحساب بعد اعتماد أحدث ما على الراوتر (قد يكون جهاز آخر غيّره). التعارض يوقف العملية. */
    private suspend fun current(name: String, found: Found): B.Meta {
        val meta = meta(name)
        if (found.source != B.Source.SECRET) return meta
        val tag = SubscriptionTag.parse(found.comment)
        if (SubscriptionTag.broken(found.comment) || (tag != null && meta.uid != tag.id && shared(tag.id)))
            fail("وسم الاشتراك على الراوتر تالف أو منسوخ؛ حل التعارض أولاً")
        return when (val r = SubscriptionSync.one(SubscriptionTag.parse(found.comment), meta)) {
            is SubscriptionSync.One.Adopted -> r.meta
            is SubscriptionSync.One.Differs -> fail("تاريخ الراوتر لا يطابق التطبيق؛ حل التعارض أولاً")
            SubscriptionSync.One.Untagged -> meta
        }
    }

    /**
     * يكتب حالة الاشتراك والتعطيل في أمر واحد، فلا يبقى الحساب بنصف تغيير. يُعطَّل إن كان معلقاً أو منتهياً.
     */
    private suspend fun writeState(name: String, found: Found, meta: B.Meta) {
        val old = SubscriptionTag.parse(found.comment)
        val off = meta.suspended || (meta.end != null && meta.end <= today())
        if (!SubscriptionTag.writable(found.comment)) {
            if (old != null) fail("تعليق الحساب بترميز لا يمكن حفظه؛ صححه في Winbox أولاً")
            // لا نتلف تعليق المشغل: يُطبق الآن ويُحفظ في التطبيق فقط، مع تنبيه صريح
            io.set(B.SECRET, found.id, mapOf("disabled" to if (off) "yes" else "no"))
            val actual = secret(name) ?: fail("الحساب اختفى بعد تحديث الاشتراك")
            if ((actual["disabled"] == "true") != off) fail("لم يؤكد الراوتر حالة الاشتراك")
            put(name, meta)
            if (off) disconnect(name)
            notes += "$name: تعليقه بترميز لا يمكن تعديله، فلن ينتهي تلقائياً على الراوتر. امسح التعليق أو اكتبه بالإنجليزية"
            return
        }
        val previous = old?.rev ?: 0
        val tag = SubscriptionTag(meta.uid.ifEmpty(newId), meta.end, meta.suspended, maxOf(stamp(), previous + 1, meta.rev + 1))
        io.set(B.SECRET, found.id, mapOf("comment" to SubscriptionTag.apply(found.comment, tag),
            "disabled" to if (off) "yes" else "no"))
        val actual = secret(name) ?: fail("الحساب اختفى بعد تحديث الاشتراك")
        val actualTag = SubscriptionTag.parse(actual["comment"].orEmpty())
        if ((actual["disabled"] == "true") != off ||
            actualTag?.let { it.id == tag.id && it.rev == tag.rev } != true)
            fail("لم يؤكد الراوتر حفظ تاريخ الاشتراك وحالته")
        put(name, meta.copy(uid = tag.id, rev = tag.rev))
        if (off) disconnect(name)
    }

    private suspend fun apply(op: Op) {
        val name = op.target
        when (op) {
            is Op.Add -> add(op)
            is Op.Adopt -> {
                if (secret(name) != null) fail("يوجد Secret محلي بالاسم نفسه")
                val user = um.find(name) ?: fail("غير موجود في User Manager")
                put(name, meta(name).copy(um = true, umPackage = user.profile))
                log(name, "account", "ربط حساب User Manager")
            }
            is Op.Edit -> {
                val found = find(name)
                if (op.password.isNotEmpty()) {
                    if (found.source == B.Source.SECRET) io.set(B.SECRET, found.id, mapOf("password" to op.password))
                    else um.setPassword(name, op.password)
                }
                put(name, edited(meta(name).copy(fullName = op.fullName, phone = op.phone, notes = op.notes,
                    um = found.source == B.Source.USER_MANAGER)))
                log(name, "account", if (op.password.isEmpty()) "تعديل البيانات" else "تعديل البيانات وكلمة المرور")
                if (op.password.isNotEmpty()) notes += "$name: كلمة المرور الجديدة تسري على الاتصال التالي"
            }
            is Op.Enable -> {
                val found = find(name)
                val m = current(name, found)
                if (found.source == B.Source.SECRET) {
                    if (op.enabled && m.end != null && m.end <= today()) fail("الاشتراك منتهٍ؛ جدده أولاً")
                    writeState(name, found, m.copy(suspended = !op.enabled, um = false))
                } else {
                    um.setDisabled(name, !op.enabled)
                    if (!op.enabled) disconnect(name)
                    put(name, m.copy(suspended = !op.enabled, um = true))
                }
                log(name, "change", if (op.enabled) "إعادة تفعيل" else "تعليق")
            }
            // يُستعمل فقط ما دامت مهمة الراوتر غير مفعّلة
            is Op.Expire -> {
                val found = find(name)
                setDisabled(name, found, true)
                disconnect(name)
                log(name, "change", "انتهى الاشتراك فعُطّل الحساب")
            }
            is Op.Renew -> {
                val found = find(name)
                if (found.source == B.Source.USER_MANAGER) {
                    // مدة UM من الباقة نفسها؛ التجديد = إسناد فترة جديدة من الباقة الحالية
                    if (found.profile.isBlank()) fail("لا باقة معروفة للحساب؛ اختر «تغيير الباقة»")
                    um.activate(name, found.profile, renew = true)
                    put(name, meta(name).copy(um = true, umPackage = found.profile))
                    log(name, "renew", "تجديد باقة ${found.profile}")
                    return
                }
                val next = B.renew(current(name, found), today(), op.days)
                writeState(name, found, next)
                log(name, "renew", "تجديد ${op.days} يوماً حتى ${LocalDate.ofEpochDay(next.end!!)}")
                if (next.suspended) notes += "$name: جُدد لكنه ما زال معلّقاً؛ اضغط «تفعيل» ليتصل"
            }
            is Op.Dates -> {
                val found = find(name)
                if (found.source == B.Source.USER_MANAGER) fail("صلاحية حساب UM يحددها User Manager")
                require(op.end > op.start) { "النهاية يجب أن تكون بعد البداية" }
                writeState(name, found, current(name, found).copy(start = op.start, end = op.end))
                log(name, "renew", "تحديد المدة ${LocalDate.ofEpochDay(op.start)} ← ${LocalDate.ofEpochDay(op.end)}")
            }
            is Op.ChangeProfile -> {
                val found = find(name)
                if (found.source == B.Source.SECRET) {
                    requirePppProfile(op.profile)
                    io.set(B.SECRET, found.id, mapOf("profile" to op.profile))
                    disconnect(name)
                    log(name, "profile", "${found.profile} ← ${op.profile}")
                } else {
                    um.activate(name, op.profile, renew = false)
                    put(name, meta(name).copy(um = true, umPackage = op.profile))
                    log(name, "profile", "تفعيل باقة UM: ${op.profile}")
                }
            }
            is Op.Disconnect -> {
                if (disconnect(name) == 0) fail("لا توجد جلسة نشطة")
                log(name, "session", "فصل من التطبيق")
            }
            is Op.Delete -> {
                val found = find(name)
                val profile = found.profile
                if (found.source == B.Source.SECRET) {
                    io.remove(B.SECRET, found.id)
                    if (secret(name) != null) fail("لم يؤكد الراوتر حذف الحساب؛ لم يُنقل إلى الأرشيف")
                } else {
                    um.delete(name)
                    if (um.find(name) != null) fail("لم يؤكد User Manager حذف الحساب؛ لم يُنقل إلى الأرشيف")
                }
                book = book.copy(subs = book.subs - name, counters = book.counters - name,
                    archive = listOf(Archived(now(), name, found.source.label, profile, meta(name))) + book.archive)
                log(name, "account", "حذف وأرشفة")
                save(book)
                disconnect(name)
            }
            is Op.SaveProfile -> saveProfile(op)
            is Op.EnableExpiry -> enableExpiry()
            is Op.DisableExpiry -> {
                removeNamed("/system/scheduler")
                removeNamed("/system/script")
                log("", "change", "إيقاف الانتهاء التلقائي على الراوتر")
            }
            is Op.Resolve -> resolve(name, op.useApp)
            is Op.DeleteProfile -> {
                if (name in B.PROTECTED_PROFILES) fail("بروفايل افتراضي لا يُحذف")
                val users = io.print(B.SECRET).count { it["profile"] == name }
                if (users > 0) fail("مستخدم من $users حساب")
                val row = io.print(B.PROFILE).firstOrNull { it["name"] == name } ?: fail("غير موجود")
                io.remove(B.PROFILE, row.getValue(".id"))
                book = book.copy(planDays = book.planDays - name)
                log("", "profile", "حذف البروفايل $name")
            }
            is Op.AddPool -> {
                require(name.isNotBlank() && op.ranges.isNotBlank()) { "اسم النطاق وعناوينه مطلوبة" }
                if (io.print(B.POOL).any { it["name"] == name }) fail("الاسم مستعمل")
                io.add(B.POOL, mapOf("name" to name, "ranges" to op.ranges.trim()))
                log("", "profile", "إضافة IP Pool $name")
            }
        }
    }

    private suspend fun add(op: Op.Add) {
        val name = op.target
        require(name.isNotBlank() && name == name.trim()) { "اسم المستخدم غير صحيح" }
        require(op.password.isNotEmpty()) { "كلمة المرور مطلوبة" }
        if (secret(name) != null) fail("الاسم موجود في PPP Secrets")
        if (um.find(name) != null) fail("الاسم موجود في User Manager")
        if (io.print("/ip/hotspot/user").any { it["name"] == name }) fail("الاسم موجود في مستخدمي Hotspot")
        // اسم له بيانات محفوظة (حساب حُذف من الراوتر أو استُعيد من نسخة): لا يمحو الفارغ ما هو محفوظ
        val kept = book.subs[name] ?: B.Meta()
        var m = kept.copy(fullName = op.fullName.ifBlank { kept.fullName }, phone = op.phone.ifBlank { kept.phone },
            notes = op.notes.ifBlank { kept.notes }, um = op.source == B.Source.USER_MANAGER,
            start = null, end = null, suspended = false, rev = 0, uid = "",
            edited = if ((op.fullName + op.phone + op.notes).isBlank()) kept.edited else stamp())
        // لم تُحدد مدة لحساب له تاريخ محفوظ: يبقى تاريخه وتعليقه
        if (op.days == null && op.end == null && op.source == B.Source.SECRET)
            m = m.copy(start = kept.start, end = kept.end, suspended = kept.suspended)
        if (op.source == B.Source.SECRET) {
            requirePppProfile(op.profile)
            if (op.end != null) m = m.copy(start = today(), end = op.end)
            else if (op.days != null) m = B.renew(m, today(), op.days)
            val tag = SubscriptionTag(newId(), m.end, m.suspended, stamp())
            m = m.copy(uid = tag.id, rev = tag.rev)
            io.add(B.SECRET, mapOf("name" to name, "password" to op.password, "profile" to op.profile,
                "service" to "pppoe", "comment" to tag.text(),
                "disabled" to if (m.suspended || (m.end != null && m.end!! <= today())) "yes" else "no"))
            val actual = secret(name) ?: fail("لم يظهر الحساب على الراوتر بعد الإنشاء؛ حدّث قبل إعادة المحاولة")
            if (actual["profile"] != op.profile || !B.isPppoeSecret(actual) ||
                (actual["disabled"] == "true") != (m.suspended || (m.end != null && m.end!! <= today())))
                fail("الحساب موجود لكن بياناته لا تطابق الإعداد المطلوب؛ راجع الراوتر قبل إعادة المحاولة")
            put(name, m)
        } else {
            um.create(name, op.password, op.profile.ifBlank { null })
            val actual = um.find(name) ?: fail("لم يظهر الحساب في User Manager بعد الإنشاء؛ راجع الراوتر قبل إعادة المحاولة")
            if (op.profile.isNotBlank() && actual.profile != op.profile)
                fail("الحساب موجود في User Manager لكن باقته لا تطابق الطلب؛ راجع الحساب قبل إعادة المحاولة")
            put(name, m.copy(umPackage = op.profile))
        }
        log(name, "account", "إنشاء (${op.source.label}) بالباقة ${op.profile}")
    }

    private suspend fun shared(id: String) =
        io.print(B.SECRET).count { SubscriptionTag.parse(it["comment"].orEmpty())?.id == id } > 1

    private suspend fun removeNamed(path: String) {
        io.print(path).filter { it["name"] == ExpiryJob.NAME }.forEach { io.remove(path, it.getValue(".id")) }
    }

    private suspend fun upsert(path: String, values: Map<String, String>) {
        val row = io.print(path).firstOrNull { it["name"] == ExpiryJob.NAME }
        if (row == null) io.add(path, mapOf("name" to ExpiryJob.NAME) + values) else io.set(path, row.getValue(".id"), values)
    }

    private suspend fun enableExpiry() {
        ExpiryJob.clockProblem(io.print("/system/clock").firstOrNull(), today())?.let { fail(it) }
        val installed = io.print("/system/script").firstOrNull { it["name"] == ExpiryJob.NAME }
        if ((ExpiryJob.version(installed?.get("source").orEmpty()) ?: 0) > ExpiryJob.VERSION)
            fail("على الراوتر إصدار أحدث من المهمة؛ حدّث التطبيق")
        upsert("/system/script", mapOf("policy" to ExpiryJob.POLICY, "source" to ExpiryJob.source(ExpiryJob.floorOf(today() - 1))))
        upsert("/system/scheduler", mapOf("interval" to ExpiryJob.INTERVAL, "policy" to ExpiryJob.POLICY,
            "on-event" to ExpiryJob.EVENT, "disabled" to "no"))

        // التواريخ المحفوظة في التطبيق فقط تُنقل إلى الراوتر قبل أول تشغيل
        val plan = SubscriptionSync.reconcile(io.print(B.SECRET), book, true, stamp(), now(), newId)
        book = plan.book
        for (w in plan.writes) {
            io.set(B.SECRET, w.secretId, mapOf("comment" to w.comment))
            put(w.name, w.meta)
            save(book)
        }
        if (plan.conflicts.isNotEmpty()) notes += "${plan.conflicts.size} حساب فيه تعارض ولم يُنقل تاريخه؛ راجعه"

        val script = io.print("/system/script").first { it["name"] == ExpiryJob.NAME }
        io.command("/system/script/run", mapOf(".id" to script.getValue(".id")))
        // تحقق فعلي: لا يبقى حساب موسوم منتهٍ ومفعّلاً بعد التشغيل
        val left = io.print(B.SECRET).filter { row ->
            row["disabled"] != "true" && SubscriptionTag.parse(row["comment"].orEmpty())?.end?.let { it <= today() } == true
        }
        if (left.isNotEmpty()) fail("ثُبتت المهمة لكنها لم تعطل ${left.size} حساباً منتهياً؛ راجع سجل الراوتر")
        log("", "change", "تفعيل الانتهاء التلقائي على الراوتر")
    }

    private suspend fun resolve(name: String, useApp: Boolean) {
        val found = find(name)
        if (found.source != B.Source.SECRET) fail("حسابات User Manager ينتهي أمرها في User Manager")
        val tag = SubscriptionTag.parse(found.comment)
        val meta = meta(name)
        val copied = tag != null && meta.uid != tag.id && shared(tag.id)
        if (!useApp && SubscriptionTag.broken(found.comment)) fail("الوسم على الراوتر تالف؛ اعتمد تاريخ التطبيق أو صححه في Winbox")
        if (copied) {
            // الحساب المنسوخ يأخذ معرّفاً مستقلاً
            val base = if (useApp) meta else meta.copy(end = tag!!.end, suspended = tag.hold, rev = tag.rev)
            writeState(name, found, base.copy(uid = newId()))
        } else if (useApp) writeState(name, found, meta.copy(uid = tag?.id ?: meta.uid))
        else put(name, meta.copy(uid = tag?.id.orEmpty(), rev = tag?.rev ?: 0, end = tag?.end,
            start = meta.start.takeIf { tag?.end != null }, suspended = tag?.hold ?: found.disabled))
        log(name, "change", if (useApp) "حل تعارض: اعتُمد تاريخ التطبيق" else "حل تعارض: اعتُمد ما على الراوتر")
    }

    private suspend fun saveProfile(op: Op.SaveProfile) {
        val name = op.target
        B.profileError(name, op.upload, op.download, op.days)?.let { fail(it) }
        val old = op.id?.let { id -> io.print(B.PROFILE).firstOrNull { it[".id"] == id } ?: fail("لم يعد موجوداً") }
        val values = linkedMapOf<String, String>()
        // لا نلمس only-one إلا إن غيّره المشغل (قد تكون قيمته على الراوتر no)
        if (op.onlyOne != (old?.get("only-one") == "yes")) values["only-one"] = if (op.onlyOne) "yes" else "default"
        // نحافظ على جزء burst وغيره إن وُجد ولم تتغير السرعة الأساسية
        val oldRate = old?.get("rate-limit").orEmpty()
        if (B.speeds(oldRate) != (op.upload to op.download))
            values["rate-limit"] = if (op.upload.isBlank()) "" else "${op.upload}/${op.download}"
        listOf("local-address" to op.local, "remote-address" to op.remote, "dns-server" to op.dns).forEach { (k, v) ->
            if (v.isNotBlank()) values[k] = v.trim()
        }
        if (op.id == null) {
            if (io.print(B.PROFILE).any { it["name"] == name }) fail("الاسم مستعمل")
            io.add(B.PROFILE, mapOf("name" to name) + values.filterValues { it.isNotEmpty() })
        } else {
            if (values.isNotEmpty()) io.set(B.PROFILE, op.id, values)
            // الحقول المفرغة تُزال بـ unset
            listOf("local-address" to op.local, "remote-address" to op.remote, "dns-server" to op.dns)
                .filter { (k, v) -> v.isBlank() && !old?.get(k).isNullOrEmpty() }
                .forEach { (k, _) -> io.command("${B.PROFILE}/unset", mapOf("numbers" to op.id, "value-name" to k)) }
        }
        book = book.copy(planDays = if (op.days > 0) book.planDays + (name to op.days) else book.planDays - name)
        log("", "profile", "حفظ البروفايل $name")
    }
}
