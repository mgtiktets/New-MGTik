package ps.mgtik.hotspot.ops.terminal

enum class TemplateCategory { SYSTEM, NETWORK, HOTSPOT, USER_MANAGER, MAINTENANCE }

data class TemplateParam(
    val key: String,
    val ar: String,
    val en: String,
    val default: String = "",
    val required: Boolean = true,
    val secret: Boolean = false
)

/**
 * قالب أمر جاهز. [body] قد يكون عدة أسطر (دفعة)، والمتغيرات بصيغة `{key}` وتُكتب دائماً بين علامتي اقتباس في النص
 * (`name="{name}"`) ليبقى أي اسم أو كلمة مرور بمسافات سليماً.
 */
data class CommandTemplate(
    val id: String,
    val category: TemplateCategory,
    val ar: String,
    val en: String,
    val body: String,
    val params: List<TemplateParam> = emptyList(),
    /** ملاحظة لإصدار RouterOS أو التبعية (مثل User Manager v6 فقط). */
    val noteAr: String? = null,
    val noteEn: String? = null
) {
    fun title(arabic: Boolean) = if (arabic) ar else en
    fun note(arabic: Boolean) = if (arabic) noteAr else noteEn
    val firstLine: String get() = body.lineSequence().first()
}

object CommandTemplates {

    private fun p(key: String, ar: String, en: String, default: String = "", required: Boolean = true, secret: Boolean = false) =
        TemplateParam(key, ar, en, default, required, secret)

    private val NAME = p("name", "اسم المستخدم", "Username")

    val all: List<CommandTemplate> = listOf(
        // ── النظام ──
        CommandTemplate("sys-health", TemplateCategory.SYSTEM, "فحص صحة سريع (دفعة)", "Quick health check (batch)",
            "/system resource print\n/system identity print\n/system clock print\n/interface print"),
        CommandTemplate("sys-resource", TemplateCategory.SYSTEM, "موارد النظام (CPU/ذاكرة/إصدار)", "System resources", "/system resource print"),
        CommandTemplate("sys-identity", TemplateCategory.SYSTEM, "اسم الراوتر", "Router identity", "/system identity print"),
        CommandTemplate("sys-clock", TemplateCategory.SYSTEM, "الوقت والتاريخ", "Clock", "/system clock print"),
        CommandTemplate("sys-routerboard", TemplateCategory.SYSTEM, "معلومات العتاد", "RouterBOARD info", "/system routerboard print"),
        CommandTemplate("sys-packages", TemplateCategory.SYSTEM, "الحزم المثبتة", "Installed packages", "/system package print"),
        CommandTemplate("sys-log", TemplateCategory.SYSTEM, "سجل النظام", "System log", "/log print"),
        CommandTemplate("sys-users", TemplateCategory.SYSTEM, "مستخدمو الراوتر", "Router users", "/user print"),
        CommandTemplate("sys-set-identity", TemplateCategory.SYSTEM, "تغيير اسم الراوتر", "Set router identity",
            "/system identity set name=\"{name}\"", listOf(p("name", "الاسم الجديد", "New name"))),
        CommandTemplate("sys-reboot", TemplateCategory.SYSTEM, "إعادة تشغيل الراوتر", "Reboot router", "/system reboot",
            noteAr = "يقطع الخدمة؛ يطلب تأكيداً.", noteEn = "Interrupts service; asks for confirmation."),

        // ── الشبكة ──
        CommandTemplate("net-interfaces", TemplateCategory.NETWORK, "الواجهات", "Interfaces", "/interface print"),
        CommandTemplate("net-addresses", TemplateCategory.NETWORK, "عناوين IP", "IP addresses", "/ip address print"),
        CommandTemplate("net-routes", TemplateCategory.NETWORK, "جدول التوجيه", "Routes", "/ip route print"),
        CommandTemplate("net-dns", TemplateCategory.NETWORK, "إعدادات DNS", "DNS settings", "/ip dns print"),
        CommandTemplate("net-services", TemplateCategory.NETWORK, "خدمات الراوتر (API/REST/SSH)", "Router services", "/ip service print"),
        CommandTemplate("net-arp", TemplateCategory.NETWORK, "جدول ARP", "ARP table", "/ip arp print"),
        CommandTemplate("net-dhcp", TemplateCategory.NETWORK, "عقود DHCP", "DHCP leases", "/ip dhcp-server lease print"),
        CommandTemplate("net-fw-filter", TemplateCategory.NETWORK, "قواعد الجدار الناري", "Firewall filter rules", "/ip firewall filter print"),
        CommandTemplate("net-fw-nat", TemplateCategory.NETWORK, "قواعد NAT", "NAT rules", "/ip firewall nat print"),
        CommandTemplate("net-conn-count", TemplateCategory.NETWORK, "عدد الاتصالات الجارية", "Connection count", "/ip firewall connection print count-only"),
        CommandTemplate("net-queues", TemplateCategory.NETWORK, "Queues البسيطة", "Simple queues", "/queue simple print"),

        // ── الهوتسبوت ──
        CommandTemplate("hs-active", TemplateCategory.HOTSPOT, "الجلسات النشطة", "Active sessions", "/ip hotspot active print"),
        CommandTemplate("hs-users", TemplateCategory.HOTSPOT, "كل المستخدمين", "All users", "/ip hotspot user print"),
        CommandTemplate("hs-user-find", TemplateCategory.HOTSPOT, "بحث عن مستخدم", "Find a user",
            "/ip hotspot user print where name=\"{name}\"", listOf(NAME)),
        CommandTemplate("hs-user-add", TemplateCategory.HOTSPOT, "إضافة مستخدم", "Add a user",
            "/ip hotspot user add name=\"{name}\" password=\"{password}\" profile=\"{profile}\"",
            listOf(NAME, p("password", "كلمة المرور", "Password", secret = true), p("profile", "الباقة (بروفايل)", "Profile", default = "default"))),
        CommandTemplate("hs-user-comment", TemplateCategory.HOTSPOT, "تعديل ملاحظة مستخدم", "Set user comment",
            "/ip hotspot user set \"{name}\" comment=\"{comment}\"", listOf(NAME, p("comment", "الملاحظة", "Comment"))),
        CommandTemplate("hs-user-disable", TemplateCategory.HOTSPOT, "تعطيل مستخدم", "Disable a user",
            "/ip hotspot user disable \"{name}\"", listOf(NAME)),
        CommandTemplate("hs-user-enable", TemplateCategory.HOTSPOT, "تفعيل مستخدم", "Enable a user",
            "/ip hotspot user enable \"{name}\"", listOf(NAME)),
        CommandTemplate("hs-user-reset", TemplateCategory.HOTSPOT, "تصفير عدّادات مستخدم", "Reset user counters",
            "/ip hotspot user reset-counters \"{name}\"", listOf(NAME)),
        CommandTemplate("hs-user-remove", TemplateCategory.HOTSPOT, "حذف مستخدم", "Remove a user",
            "/ip hotspot user remove \"{name}\"", listOf(NAME), noteAr = "حذف نهائي؛ يطلب تأكيداً.", noteEn = "Permanent; asks for confirmation."),
        CommandTemplate("hs-kick", TemplateCategory.HOTSPOT, "فصل جلسة نشطة لمستخدم", "Kick an active user",
            "/ip hotspot active remove [find user=\"{name}\"]", listOf(NAME), noteAr = "يقطع جلسة المستخدم الحالية.", noteEn = "Ends the user's current session."),
        CommandTemplate("hs-profiles", TemplateCategory.HOTSPOT, "باقات المستخدمين (بروفايلات)", "User profiles", "/ip hotspot user profile print"),
        CommandTemplate("hs-hosts", TemplateCategory.HOTSPOT, "الأجهزة المتصلة (Hosts)", "Hotspot hosts", "/ip hotspot host print"),
        CommandTemplate("hs-bindings", TemplateCategory.HOTSPOT, "IP Bindings", "IP bindings", "/ip hotspot ip-binding print"),
        CommandTemplate("hs-servers", TemplateCategory.HOTSPOT, "خوادم الهوتسبوت", "Hotspot servers", "/ip hotspot print"),

        // ── User Manager ──
        CommandTemplate("um7-users", TemplateCategory.USER_MANAGER, "مستخدمو يوزر مانجر (v7)", "User Manager users (v7)", "/user-manager/user print",
            noteAr = "نظام مايكروتك v7 فقط.", noteEn = "RouterOS v7 only."),
        CommandTemplate("um7-find", TemplateCategory.USER_MANAGER, "بحث مستخدم في يوزر مانجر (v7)", "Find User Manager user (v7)",
            "/user-manager/user print where name=\"{name}\"", listOf(NAME), noteAr = "نظام مايكروتك v7 فقط.", noteEn = "RouterOS v7 only."),
        CommandTemplate("um7-sessions", TemplateCategory.USER_MANAGER, "جلسات يوزر مانجر (v7)", "User Manager sessions (v7)", "/user-manager/session print",
            noteAr = "نظام مايكروتك v7 فقط.", noteEn = "RouterOS v7 only."),
        CommandTemplate("um6-users", TemplateCategory.USER_MANAGER, "مستخدمو يوزر مانجر (v6)", "User Manager users (v6)", "/tool/user-manager/user print",
            noteAr = "نظام مايكروتك v6 فقط.", noteEn = "RouterOS v6 only."),
        CommandTemplate("um6-sessions", TemplateCategory.USER_MANAGER, "جلسات يوزر مانجر (v6)", "User Manager sessions (v6)", "/tool/user-manager/session print",
            noteAr = "نظام مايكروتك v6 فقط.", noteEn = "RouterOS v6 only."),

        // ── صيانة ──
        CommandTemplate("mt-disabled-users", TemplateCategory.MAINTENANCE, "المستخدمون المعطّلون", "Disabled hotspot users",
            "/ip hotspot user print where disabled=yes"),
        CommandTemplate("mt-user-count", TemplateCategory.MAINTENANCE, "عدد مستخدمي الهوتسبوت", "Hotspot user count", "/ip hotspot user print count-only"),
        CommandTemplate("mt-active-count", TemplateCategory.MAINTENANCE, "عدد الجلسات النشطة", "Active session count", "/ip hotspot active print count-only"),
        CommandTemplate("mt-reset-all", TemplateCategory.MAINTENANCE, "تصفير عدّادات كل المستخدمين", "Reset counters for all users",
            "/ip hotspot user reset-counters [find]", noteAr = "يطال كل المستخدمين؛ يطلب تأكيداً.", noteEn = "Affects every user; asks for confirmation.")
    )

    private val byId = all.associateBy { it.id }
    fun byId(id: String): CommandTemplate? = byId[id]

    /** ملاحظة: `}` يجب تهريبها صراحةً؛ محرك regex في أندرويد (ICU) يرفض `}` المجردة بخلاف JVM فينهار تهيئة الكائن. */
    private val PLACEHOLDER = Regex("""\{([A-Za-z0-9_]+)\}""")

    /** مفاتيح المتغيرات الواردة في النص، للتحقق من اتساق التعريف. */
    fun placeholders(body: String): Set<String> = PLACEHOLDER.findAll(body).map { it.groupValues[1] }.toSet()

    /** المعاملات المطلوبة التي لا قيمة لها (ولا افتراضي). */
    fun missing(t: CommandTemplate, values: Map<String, String>): List<TemplateParam> =
        t.params.filter { it.required && (values[it.key] ?: it.default).isBlank() }

    /**
     * يملأ القالب. القيم تُنظَّف من فواصل الأسطر (حتى لا تحقن قيمة أمراً إضافياً) وتُهرَّب فيها `\` و`"`.
     */
    fun render(t: CommandTemplate, values: Map<String, String>): String {
        val resolved = t.params.associate { it.key to (values[it.key] ?: it.default) }
        return PLACEHOLDER.replace(t.body) { m ->
            val v = resolved[m.groupValues[1]].orEmpty()
            v.replace(Regex("[\\r\\n]+"), " ").trim().replace("\\", "\\\\").replace("\"", "\\\"")
        }
    }

    fun byCategory(c: TemplateCategory) = all.filter { it.category == c }

    /** بحث نصي في العناوين (عربي/إنجليزي) وفي نص الأمر. */
    fun search(query: String): List<CommandTemplate> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return all
        return all.filter { it.ar.lowercase().contains(q) || it.en.lowercase().contains(q) || it.body.lowercase().contains(q) }
    }

    /**
     * اقتراح أثناء الكتابة: قوالب يبدأ أمرها بما كُتب في السطر الأخير (بعد حرفين على الأقل)، دون المطابقة التامة.
     */
    fun suggest(input: String, limit: Int = 4): List<CommandTemplate> {
        val last = input.lineSequence().lastOrNull()?.trim()?.lowercase().orEmpty()
        if (last.length < 2) return emptyList()
        return all.filter { val f = it.firstLine.lowercase(); f.startsWith(last) && f != last }.take(limit)
    }
}
