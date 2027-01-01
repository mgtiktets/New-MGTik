package ps.mgtik.hotspot.domain.support

/**
 * TemplateSearch - بحث وتصفية مكتبة القوالب (دوال نقية): كل كلمة في الاستعلام يجب أن تُوجد في العنوان أو الموضوع أو التصنيف أو أي صيغة،
 * بنص عربي مطبَّع (تشكيل/همزات/تاء مربوطة). الترتيب: الأقرب مطابقةً، ثم المقترح لهذه التذكرة، ثم المفضل، ثم الأكثر استعمالاً.
 */
object TemplateSearch {
    data class Item(
        val id: String, val title: String, val categoryId: String, val categoryName: String,
        val topics: Set<String>, val favorite: Boolean, val useCount: Int, val bodies: List<String>
    )

    data class Filter(val query: String = "", val topic: String? = null, val categoryId: String? = null, val favoritesOnly: Boolean = false, val suggestedOnly: Boolean = false)

    fun search(items: List<Item>, filter: Filter, suggestedIds: Set<String> = emptySet(), topicLabels: Map<String, String> = emptyMap()): List<Item> {
        val tokens = TopicClassifier.normalize(filter.query).split(' ').filter { it.isNotEmpty() }
        return items.asSequence()
            .filter { !filter.favoritesOnly || it.favorite }
            .filter { !filter.suggestedOnly || it.id in suggestedIds }
            .filter { filter.topic == null || filter.topic in it.topics }
            .filter { filter.categoryId == null || it.categoryId == filter.categoryId }
            .mapNotNull { it to (matchScore(it, tokens, topicLabels) ?: return@mapNotNull null) }
            .sortedWith(
                compareByDescending<Pair<Item, Int>> { it.second }
                    .thenByDescending { it.first.id in suggestedIds }
                    .thenByDescending { it.first.favorite }
                    .thenByDescending { it.first.useCount }
                    .thenBy { it.first.title }
                    .thenBy { it.first.id }
            ).map { it.first }.toList()
    }

    /** مجموع نقاط الكلمات، أو null إن غابت كلمة عن كل الحقول. بلا استعلام = 0 لكل القوالب. */
    private fun matchScore(i: Item, tokens: List<String>, topicLabels: Map<String, String>): Int? {
        if (tokens.isEmpty()) return 0
        val title = TopicClassifier.normalize(i.title)
        val topics = i.topics.mapNotNull { topicLabels[it] }.map(TopicClassifier::normalize)
        val cat = TopicClassifier.normalize(i.categoryName)
        val bodies = i.bodies.map(TopicClassifier::normalize)
        var total = 0
        for (t in tokens) {
            val s = when {
                t in title -> 30
                topics.any { t in it } -> 20
                t in cat -> 15
                bodies.any { t in it } -> 5
                else -> return null
            }
            total += s
        }
        return total
    }
}
