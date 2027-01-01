package ps.mgtik.hotspot.domain.support

/**
 * TopicDef - تعريف نوع مشكلة (موضوع) كبيانات: الرمز ثابت بعد الإنشاء (تُربط به القوالب والتذاكر)، والاسم والكلمات المفتاحية
 * قابلة للتعديل بحرية من شاشة أدوات الدعم. لا يوجد أي موضوع مدمج في منطق التصنيف: المصدر قاعدة البيانات ([DefaultTopics] بذور أولية فقط).
 */
data class TopicDef(val code: String, val label: String, val keywords: List<String> = emptyList(), val sortOrder: Int = 0)

/** قواعد صحة رموز المواضيع وكلماتها، وتحويل التخزين النصي (دوال نقية). */
object TopicCodes {
    const val MAX_LABEL = 60
    const val MAX_KEYWORDS = 100
    const val MAX_KEYWORD_LEN = 60
    private val VALID = Regex("^[A-Za-z0-9_]{1,60}$")

    fun isValid(code: String): Boolean = VALID.matches(code)

    /** رموز مفصولة بفاصلة (حقل reply_template.topics): ما لا يطابق صيغة الرمز يُسقط. */
    fun parse(raw: String): Set<String> = raw.split(',').map { it.trim() }.filter(::isValid).toSet()
    fun format(topics: Set<String>): String = topics.filter(::isValid).sorted().joinToString(",")

    /** كلمات مفتاحية مفصولة بسطر جديد أو فاصلة (عربية أو لاتينية)؛ تُنظَّف وتُزال المكررة والفارغة. */
    fun parseKeywords(raw: String): List<String> =
        raw.split('\n', ',', '،').map { it.trim().take(MAX_KEYWORD_LEN) }.filter { it.isNotEmpty() }.distinct().take(MAX_KEYWORDS)

    fun formatKeywords(list: List<String>): String = list.joinToString("\n")
}

/** بذور المواضيع الأولية (تُزرع مرة واحدة في قاعدة البيانات ثم يحررها المستخدم أو يحذفها). */
object DefaultTopics {
    val all: List<TopicDef> = listOf(
        TopicDef("SLOW", "ضعف السرعة", listOf("بطيء", "بطئ", "ضعف", "ضعيف", "بطي"), 0),
        TopicDef("OUTAGE", "انقطاع الخدمة", listOf("انقطاع", "انقطع", "منقطع", "مقطوع", "فاصل", "ما في نت", "مافي نت", "لا يوجد نت", "لا يوجد انترنت", "بدون انترنت", "الشبكه واقعه", "واقع"), 1),
        TopicDef("UNSTABLE", "عدم استقرار الشبكة", listOf("تقطع", "يقطع", "بتقطع", "غير مستقر", "مش مستقر", "يفصل", "بفصل", "ريسيت"), 2),
        TopicDef("LOGIN", "مشكلة تسجيل الدخول", listOf("تسجيل الدخول", "كلمه السر", "كلمه المرور", "باسورد", "باسوورد", "password", "login", "لا يفتح", "ما بفتح", "ما بدخل", "خطا في الدخول", "يرفض"), 3),
        TopicDef("ACTIVATE_CARD", "تفعيل بطاقة", listOf("تفعيل البطاقه", "تفعيل الكرت", "تفعيل كرت", "فعلوا", "فعلو", "فعل لي", "بطاقه جديده", "اشتريت"), 4),
        TopicDef("EXPIRED", "انتهاء الصلاحية", listOf("انتهت الصلاحيه", "انتهت المده", "انتهى الاشتراك", "منتهيه", "خلصت المده", "انتهت الباقه", "خلصت الباقه"), 5),
        TopicDef("DATA_FINISHED", "استهلاك كامل الحجم", listOf("خلص الحجم", "انتهى الحجم", "نفذ الحجم", "استهلكت", "استهلاك الحجم", "انتهت الباقه", "خلصت الباقه"), 6),
        TopicDef("REACTIVATE", "طلب إعادة تفعيل", listOf("اعاده تفعيل", "رجعوا التفعيل", "تعويض", "عوضوني", "عوضونا"), 7),
        TopicDef("PAYMENT", "الدفع والأسعار", listOf("سعر", "اسعار", "كم ثمن", "كم سعر", "تسديد", "سددت", "دفعت", "دفع", "تحويل", "رصيد", "فاتوره"), 8),
        TopicDef("COVERAGE", "التغطية وقوة الإشارة", listOf("تغطيه", "الاشاره", "اشاره ضعيفه", "ما بوصل", "بعيد عن", "الراوتر بعيد", "شبكه ضعيفه"), 9),
        TopicDef("DEVICE", "مشكلة في الجهاز", listOf("جهازي", "لا يتصل بالواي فاي", "ما بتصل بالواي", "ما بشوف الشبكه", "لا يظهر الشبكه"), 10),
        TopicDef("THANKS", "شكر وإغلاق", listOf("شكرا", "مشكور", "يعطيك العافيه", "تم الحل", "انحلت"), 11)
    )
}

object TopicClassifier {
    data class Scored(val topic: TopicDef, val score: Int)

    private class Prepared(val topic: TopicDef, val words: List<String>)

    private fun prepare(topics: List<TopicDef>): List<Prepared> =
        topics.map { t -> Prepared(t, t.keywords.map(::normalize).filter { it.isNotEmpty() }) }

    /** تطبيع نص عربي للمطابقة: حذف التشكيل والتطويل، توحيد الألف والياء والتاء المربوطة، أحرف لاتينية صغيرة. */
    fun normalize(s: String): String = buildString(s.length) {
        for (c in s.lowercase()) {
            when (c) {
                in '\u064B'..'\u065F', '\u0640' -> Unit
                'أ', 'إ', 'آ' -> append('ا')
                'ى' -> append('ي')
                'ة' -> append('ه')
                else -> append(c)
            }
        }
    }.replace(Regex("\\s+"), " ").trim()

    private val ORDER = compareByDescending<Scored> { it.score }.thenBy { it.topic.sortOrder }.thenBy { it.topic.code }

    /**
     * تصنيف المحادثة: رسائل العميل من الأقدم إلى الأحدث، وكل رسالة أثقل ممن قبلها (وزنها مربع ترتيبها)، فالمشكلة الأحدث تتقدم على ما انحلّ
     * سابقاً في الحديث نفسه. موضوع بلا مطابقة لا يظهر.
     */
    fun classifyConversation(messagesOldestFirst: List<String>, topics: List<TopicDef> = DefaultTopics.all): List<Scored> {
        val prepared = prepare(topics)
        val total = HashMap<String, Int>()
        val byCode = topics.associateBy { it.code }
        messagesOldestFirst.forEachIndexed { i, m ->
            match(normalize(m), prepared).forEach { total.merge(it.topic.code, it.score * (i + 1) * (i + 1), Int::plus) }
        }
        return total.mapNotNull { (code, v) -> byCode[code]?.let { Scored(it, v) } }.sortedWith(ORDER)
    }

    /** المواضيع المطابقة مرتبةً بعدد الكلمات المطابقة تنازلياً (الأعلى أولاً)، ولا شيء عند غياب المطابقة. */
    fun classify(text: String, topics: List<TopicDef> = DefaultTopics.all): List<Scored> =
        match(normalize(text), prepare(topics)).sortedWith(ORDER)

    private fun match(n: String, prepared: List<Prepared>): List<Scored> {
        if (n.isEmpty()) return emptyList()
        return prepared.mapNotNull { p ->
            val hits = p.words.count { it in n }
            if (hits > 0) Scored(p.topic, hits) else null
        }
    }
}
