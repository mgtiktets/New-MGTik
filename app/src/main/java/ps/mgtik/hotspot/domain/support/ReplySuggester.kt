package ps.mgtik.hotspot.domain.support

/**
 * ReplySuggester - يقترح قوالب معتمدة فقط (لا يولّد نصوصاً ولا وعوداً من عنده) بحسب موضوع المشكلة المستنتج.
 * ربط القالب بالمواضيع وتعريف المواضيع نفسها بيانات يحررها المستخدم ([TemplateRef.topics] و[TopicDef])، وليسا مدمجين هنا.
 */
object ReplySuggester {
    data class TemplateRef(val id: String, val topics: Set<String>, val favorite: Boolean, val useCount: Int)

    data class Suggestion(
        val topics: List<TopicClassifier.Scored>,
        val templateIds: List<String>,
        /** true إن كان أقوى موضوع هو نفسه موضوع آخر تذكرة سابقة للعميل (مشكلة متكررة). */
        val repeatedTopic: Boolean
    )

    fun suggest(text: String, templates: List<TemplateRef>, lastTopicCode: String? = null, limit: Int = 3, topics: List<TopicDef> = DefaultTopics.all): Suggestion =
        rank(TopicClassifier.classify(text, topics), templates, lastTopicCode, limit)

    /** كما [suggest] لكن من رسائل العميل مرتبةً من الأقدم (الأحدث أثقل وزناً). أول رسالة عادةً وصف التذكرة. */
    fun suggestFromConversation(customerMessagesOldestFirst: List<String>, templates: List<TemplateRef>, lastTopicCode: String? = null, limit: Int = 3, topics: List<TopicDef> = DefaultTopics.all): Suggestion =
        rank(TopicClassifier.classifyConversation(customerMessagesOldestFirst, topics), templates, lastTopicCode, limit)

    private fun rank(topics: List<TopicClassifier.Scored>, templates: List<TemplateRef>, lastTopicCode: String?, limit: Int): Suggestion {
        if (topics.isEmpty()) return Suggestion(emptyList(), emptyList(), false)
        val weight = topics.associate { it.topic.code to it.score }
        val ranked = templates.mapNotNull { t ->
            val match = t.topics.sumOf { weight[it] ?: 0 }
            if (match == 0) null else t to (match * 1000 + (if (t.favorite) 100 else 0) + t.useCount.coerceAtMost(99))
        }.sortedWith(compareByDescending<Pair<TemplateRef, Int>> { it.second }.thenBy { it.first.id })
        return Suggestion(
            topics = topics,
            templateIds = ranked.take(limit).map { it.first.id },
            repeatedTopic = lastTopicCode != null && lastTopicCode == topics.first().topic.code
        )
    }
}
