package ps.mgtik.hotspot.data.support

import ps.mgtik.hotspot.domain.support.SupportContext

/**
 * SupportVariables - يبني خريطة قيم متغيرات القوالب من بيانات متاحة (نصوص جاهزة التنسيق).
 * القيمة الغائبة/الفارغة لا تُدرَج فتظهر حقلاً ناقصاً يدخله الموظف؛ لا قيم افتراضية مخمَّنة.
 * كلمة المرور لا تدخل إلا من الواجهة الفردية ([includePassword]) وليس في المسار الجماعي إطلاقاً.
 */
object SupportVariables {
    data class Source(
        val customerName: String? = null,
        val phoneDisplay: String? = null,
        val username: String? = null,
        val password: String? = null,
        val packageName: String? = null,
        val packageSize: String? = null,
        val usage: String? = null,
        val expiryDate: String? = null,
        val usageDuration: String? = null,
        val outageTime: String? = null,
        val agentName: String? = null,
        // سياق المحادثة (يُحسب من التذكرة لا من الراوتر)
        val greeting: String? = null,
        val today: String? = null,
        val ticketNumber: String? = null,
        val issueTopic: String? = null,
        val ticketStatus: String? = null,
        val daysLeft: String? = null,
        val repeatedIssue: Boolean = false,
        val firstReply: Boolean = false,
        val followUp: Boolean = false
    )

    fun build(src: Source, includePassword: Boolean): Map<String, String> = buildMap {
        // اسم مختلف عن Map.put: المحلية كانت تستدعي نفسها (تكرار لا نهائي ⇒ StackOverflowError)
        fun addTrimmed(k: String, v: String?) { v?.trim()?.takeIf { it.isNotEmpty() }?.let { put(k, it) } }
        addTrimmed("customer_name", src.customerName); addTrimmed("phone", src.phoneDisplay); addTrimmed("username", src.username)
        if (includePassword) addTrimmed("password", src.password)
        addTrimmed("package_name", src.packageName); addTrimmed("package_size", src.packageSize); addTrimmed("usage", src.usage)
        addTrimmed("expiry_date", src.expiryDate); addTrimmed("usage_duration", src.usageDuration); addTrimmed("outage_time", src.outageTime)
        addTrimmed("agent_name", src.agentName)
        addTrimmed("first_name", SupportContext.firstName(src.customerName))
        addTrimmed("greeting", src.greeting); addTrimmed("today", src.today); addTrimmed("ticket_number", src.ticketNumber)
        addTrimmed("issue_topic", src.issueTopic); addTrimmed("ticket_status", src.ticketStatus); addTrimmed("days_left", src.daysLeft)
        // أعلام الشروط: تُعرَّف بـ«نعم» عند تحققها وتغيب وإلا
        if (src.repeatedIssue) put("repeated_issue", "نعم")
        if (src.firstReply) put("first_reply", "نعم")
        if (src.followUp) put("follow_up", "نعم")
    }

    /** قيم الإرسال الجماعي: ما هو معروف محلياً فقط (اسم العميل، الهاتف، اسم المستخدم، اسم الموظف)، بلا كلمة مرور. */
    fun forBulk(customerName: String?, phone: String?, username: String?, agentName: String?, greeting: String? = null, today: String? = null): Map<String, String> =
        build(Source(customerName = customerName, phoneDisplay = phone, username = username, agentName = agentName, greeting = greeting, today = today), includePassword = false)
}
