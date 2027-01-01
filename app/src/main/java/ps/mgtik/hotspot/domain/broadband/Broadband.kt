package ps.mgtik.hotspot.domain.broadband

import ps.mgtik.hotspot.domain.network.Row

/**
 * مركز مشتركي PPPoE: نماذج وقواعد بلا اتصال. RouterOS 6.49.23.
 * PPP Secret بلا تاريخ انتهاء، فالتواريخ تُحفظ في التطبيق. حسابات User Manager صلاحيتها من UM نفسه.
 * اتجاه العدادات من الراوتر: rx على واجهة المشترك = رفع المشترك، tx = تنزيله.
 */
object Broadband {
    const val SECRET = "/ppp/secret"
    const val PROFILE = "/ppp/profile"
    const val ACTIVE = "/ppp/active"
    const val POOL = "/ip/pool"
    const val INTERFACE = "/interface"

    const val EXPIRING_DAYS = 3L
    /** وسم حسابات User Manager المنشأة من هذا المركز (يختلف عن وسم دفعات الكروت "MGTik:"). */
    const val UM_TAG = "MGTik-PPPoE"
    val PROTECTED_PROFILES = setOf("default", "default-encryption")

    enum class Source(val label: String) { SECRET("PPP Secret"), USER_MANAGER("User Manager") }
    enum class Status(val label: String) { ACTIVE("نشط"), EXPIRING("قريب الانتهاء"), EXPIRED("منتهي"), SUSPENDED("موقوف") }

    /** بيانات المشترك المحفوظة في التطبيق. لا كلمات مرور. التواريخ أيام epoch. */
    data class Meta(
        val fullName: String = "", val phone: String = "", val notes: String = "",
        val start: Long? = null, val end: Long? = null, val suspended: Boolean = false,
        val um: Boolean = false, val umPackage: String = "", val totalUp: Long = 0, val totalDown: Long = 0,
        val lastIp: String = "", val lastMac: String = "", val lastSeen: String = "",
        /** معرّف ثابت مطابق لوسم الحساب على الراوتر. */
        val uid: String = "",
        /** مراجعة حالة الاشتراك التي رآها التطبيق على الراوتر (0 = لم تُكتب عليه). */
        val rev: Long = 0,
        /** آخر تعديل للبيانات الإدارية (ثوانٍ)، لدمج النسخ. */
        val edited: Long = 0
    )

    data class Account(
        val name: String, val source: Source, val id: String, val profile: String, val disabled: Boolean,
        val duplicate: Boolean = false, val lastLoggedOut: String = "", val umUp: Long = 0, val umDown: Long = 0,
        val umExpired: Boolean = false, val umDaysLeft: Long? = null
    )

    /** ما يلزم المركز من مستخدم User Manager، تعبئه طبقة البيانات من خدمة UM الموجودة. */
    data class UmRow(
        val id: String, val name: String, val disabled: Boolean, val profile: String, val comment: String,
        val up: Long = 0, val down: Long = 0, val expired: Boolean = false, val daysLeft: Long? = null
    )

    data class Session(val id: String, val name: String, val ip: String, val mac: String, val uptime: String, val radius: Boolean)
    data class Traffic(val up: Long, val down: Long, val upRate: Long? = null, val downRate: Long? = null)

    fun sessions(active: List<Row>): List<Session> = active.filter { it["service"] == "pppoe" }.map {
        Session(it[".id"].orEmpty(), it["name"].orEmpty(), it["address"].orEmpty(), it["caller-id"].orEmpty(),
            it["uptime"].orEmpty(), it["radius"] == "true")
    }

    fun isPppoeSecret(row: Row) = row["service"].orEmpty().let { it == "" || it == "any" || it == "pppoe" }

    /**
     * دمج المصدرين دون تكرار. الراوتر يفحص الـ Secret المحلي قبل RADIUS فله الأولوية.
     * UM مشترك مع الهوتسبوت: لا يدخل هنا إلا الموسوم أو المربوط بالمركز أو المتصل الآن عبر PPPoE بـ RADIUS.
     */
    fun merge(secrets: List<Row>, umUsers: List<UmRow>, sessions: List<Session>, metas: Map<String, Meta>): List<Account> {
        val um = umUsers.associateBy { it.name }
        val local = secrets.filter(::isPppoeSecret).map {
            val name = it["name"].orEmpty()
            Account(name, Source.SECRET, it[".id"].orEmpty(), it["profile"].orEmpty(), it["disabled"] == "true",
                duplicate = name in um, lastLoggedOut = it["last-logged-out"].orEmpty())
        }
        val taken = secrets.map { it["name"].orEmpty() }.toSet()
        val radius = sessions.filter { it.radius }.map { it.name }.toSet()
        val remote = um.values.filter { u ->
            u.name !in taken && (u.comment.startsWith(UM_TAG) || metas[u.name]?.um == true || u.name in radius)
        }.map { u ->
            Account(u.name, Source.USER_MANAGER, u.id, u.profile.ifBlank { metas[u.name]?.umPackage.orEmpty() }, u.disabled,
                umUp = u.up, umDown = u.down, umExpired = u.expired, umDaysLeft = u.daysLeft)
        }
        return (local + remote).sortedBy { it.name.lowercase() }
    }

    fun bytes(text: String?) = text?.filter(Char::isDigit)?.toLongOrNull() ?: 0L

    fun status(account: Account, meta: Meta?, today: Long): Status {
        if (account.source == Source.USER_MANAGER) return when {
            account.disabled -> Status.SUSPENDED
            account.umExpired -> Status.EXPIRED
            account.umDaysLeft != null && account.umDaysLeft <= EXPIRING_DAYS -> Status.EXPIRING
            else -> Status.ACTIVE
        }
        val end = meta?.end
        return when {
            end != null && today >= end -> Status.EXPIRED
            account.disabled -> Status.SUSPENDED
            end != null && end - today <= EXPIRING_DAYS -> Status.EXPIRING
            else -> Status.ACTIVE
        }
    }

    /** التجديد قبل الانتهاء يضاف على النهاية الحالية، وبعده يبدأ من اليوم. */
    fun renew(meta: Meta, today: Long, days: Long): Meta {
        require(days in 1..3650) { "المدة بين 1 و3650 يوماً" }
        val running = meta.end != null && meta.end > today
        return meta.copy(start = if (running) meta.start ?: today else today, end = (if (running) meta.end!! else today) + days)
    }

    /** rate-limit بصيغة rx/tx من جهة الراوتر، أي رفع/تنزيل المشترك. */
    fun speeds(rateLimit: String): Pair<String, String> {
        val first = rateLimit.trim().substringBefore(' ')
        if (first.isEmpty()) return "" to ""
        return first.substringBefore('/') to first.substringAfter('/')
    }

    fun validSpeed(text: String) = Regex("[1-9][0-9]*[kKmMgG]?").matches(text)

    /** سبب رفض مدخلات البروفايل، أو null. يُستعمل في النافذة وفي التنفيذ معاً. */
    fun profileError(name: String, up: String, down: String, days: Int?): String? = when {
        name.isBlank() -> "اسم البروفايل مطلوب"
        up.isBlank() != down.isBlank() -> "حدد الرفع والتنزيل معاً"
        up.isNotBlank() && !(validSpeed(up) && validSpeed(down)) -> "السرعة مثل 5M أو 512k"
        days == null || days !in 0..3650 -> "المدة بين 0 و3650 يوماً"
        else -> null
    }

    fun validDays(days: Long?) = days != null && days in 1..3650

    /** أنواع أحداث السجل وأسماؤها المعروضة. */
    val EVENT_TYPES = listOf("renew" to "التجديدات", "profile" to "الباقات", "session" to "الاتصال",
        "change" to "التعليق والتفعيل", "account" to "الحسابات")

    /** أسماء واجهات PPPoE الديناميكية للمشترك (اللاحقة -n عند تعدد الجلسات). */
    fun interfacesOf(name: String, interfaces: List<String>, accounts: Set<String>): List<String> = interfaces.filter { i ->
        if (!i.startsWith("<pppoe-") || !i.endsWith(">")) return@filter false
        val body = i.removePrefix("<pppoe-").removeSuffix(">")
        body == name || (body !in accounts && body.startsWith("$name-") && body.removePrefix("$name-").toIntOrNull() != null)
    }

    // ---------- CSV ----------
    data class CsvLine(val username: String, val password: String, val profile: String, val fullName: String,
                       val phone: String, val end: String)

    private val HEADER = listOf("username", "password", "profile", "full_name", "phone", "end_date")

    fun toCsv(lines: List<CsvLine>): String = (listOf(HEADER) + lines.map {
        listOf(it.username, it.password, it.profile, it.fullName, it.phone, it.end)
    }).joinToString("\n") { row ->
        row.joinToString(",") { v -> if (v.any { it in ",\"\n\r" }) "\"${v.replace("\"", "\"\"")}\"" else v }
    }

    fun parseCsv(text: String): List<CsvLine> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var closedQuote = false
        var i = 0
        val s = text.removePrefix("\uFEFF")
        while (i < s.length) {
            val c = s[i]
            if (quoted) {
                if (c == '"' && s.getOrNull(i + 1) == '"') { cell.append('"'); i++ }
                else if (c == '"') { quoted = false; closedQuote = true }
                else cell.append(c)
            } else {
                if (closedQuote && c !in charArrayOf(',', '\n', '\r'))
                    throw IllegalArgumentException("محرف غير متوقع بعد إغلاق الحقل المقتبس")
                when (c) {
                    '"' -> {
                        require(cell.isEmpty() && !closedQuote) { "علامة اقتباس في موضع غير صالح" }
                        quoted = true
                    }
                    ',' -> { row.add(cell.toString()); cell.clear(); closedQuote = false }
                    '\n' -> {
                        row.add(cell.toString()); cell.clear(); rows.add(row)
                        row = mutableListOf(); closedQuote = false
                    }
                    '\r' -> Unit
                    else -> cell.append(c)
                }
            }
            i++
        }
        require(!quoted) { "حقل مقتبس غير مكتمل في نهاية الملف" }
        if (cell.isNotEmpty() || row.isNotEmpty() || closedQuote) {
            row.add(cell.toString()); rows.add(row)
        }
        val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: return emptyList()
        require(head.isNotEmpty() && "username" in head) { "الملف بلا عمود username" }
        require(head.distinct().size == head.size) { "أسماء أعمدة مكررة في الملف" }
        val parsed = rows.drop(1).mapIndexedNotNull { index, r ->
            require(r.size <= head.size) { "عدد أعمدة غير صحيح في السطر ${index + 2}" }
            fun col(n: String) = r.getOrNull(head.indexOf(n)).orEmpty().trim()
            val line = CsvLine(col("username"), col("password"), col("profile"), col("full_name"), col("phone"), col("end_date"))
            line.takeIf { it.username.isNotEmpty() }
        }
        require(parsed.map { it.username }.distinct().size == parsed.size) { "اسم مستخدم مكرر داخل ملف الاستيراد" }
        return parsed
    }
}
