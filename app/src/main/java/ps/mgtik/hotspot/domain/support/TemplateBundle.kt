package ps.mgtik.hotspot.domain.support

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** صيغ نص القالب. STANDARD أساسية وتوجد دائماً؛ الباقي اختياري. */
object VariantKind {
    const val STANDARD = "STANDARD"
    const val SHORT = "SHORT"
    const val DETAILED = "DETAILED"
    const val FORMAL = "FORMAL"
    val ALL: List<String> = listOf(STANDARD, FORMAL, SHORT, DETAILED)
    fun label(kind: String): String = when (kind) {
        STANDARD -> "عادي"; SHORT -> "مختصر"; DETAILED -> "تفصيلي"; FORMAL -> "رسمي"; else -> kind
    }
}

/** صيغة الاستيراد/التصدير (وملف البذور الأولي) لقوالب الردود. لا تحمل أي بيانات عملاء. */
@Serializable
data class TemplateBundle(
    val version: Int = TemplateBundleCodec.CURRENT_VERSION,
    val categories: List<BundleCategory> = emptyList(),
    val templates: List<BundleTemplate> = emptyList(),
    /** تعريفات المواضيع المستعملة (الاسم والكلمات المفتاحية) لتنتقل مع القوالب بين الأجهزة. */
    val topics: List<BundleTopic> = emptyList()
)

@Serializable
data class BundleTopic(val code: String, val label: String, val keywords: List<String> = emptyList(), val sortOrder: Int = 0)

@Serializable
data class BundleCategory(val id: String, val name: String, val sortOrder: Int = 0)

@Serializable
data class BundleTemplate(
    val id: String,
    val categoryId: String,
    val title: String,
    val topics: List<String> = emptyList(),
    val favorite: Boolean = false,
    val variants: Map<String, String>
)

object TemplateBundleCodec {
    const val CURRENT_VERSION = 2
    const val MAX_TEMPLATES = 2000
    const val MAX_TITLE = 120
    const val MAX_BODY = 4000
    const val MAX_ID = 80

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun encode(bundle: TemplateBundle): String = json.encodeToString(TemplateBundle.serializer(), bundle)

    /** يفكّ النص ويتحقق منه؛ أي مخالفة ⇒ فشل كامل (لا استيراد جزئي مشوَّه). رموز المواضيع بصيغة غير صالحة تُحذف بصمت، وتطابقها مع المواضيع الموجودة يفرضه المستورِد. */
    fun decode(text: String): Result<TemplateBundle> = runCatching {
        val b = json.decodeFromString(TemplateBundle.serializer(), text)
        require(b.version in 1..CURRENT_VERSION) { "unsupported version ${b.version}" }
        require(b.templates.size <= MAX_TEMPLATES) { "too many templates" }
        b.categories.forEach {
            require(it.id.isNotBlank() && it.id.length <= MAX_ID) { "bad category id" }
            require(it.name.isNotBlank() && it.name.length <= MAX_TITLE) { "bad category name" }
        }
        val topicCodes = HashSet<String>()
        b.topics.forEach {
            require(TopicCodes.isValid(it.code)) { "bad topic code" }
            require(topicCodes.add(it.code)) { "duplicate topic ${it.code}" }
            require(it.label.isNotBlank() && it.label.length <= TopicCodes.MAX_LABEL) { "bad topic label" }
            require(it.keywords.size <= TopicCodes.MAX_KEYWORDS && it.keywords.all { k -> k.isNotBlank() && k.length <= TopicCodes.MAX_KEYWORD_LEN }) { "bad topic keywords" }
        }
        val ids = HashSet<String>()
        val cleaned = b.templates.map { t ->
            require(t.id.isNotBlank() && t.id.length <= MAX_ID) { "bad template id" }
            require(ids.add(t.id)) { "duplicate template id ${t.id}" }
            require(t.categoryId.isNotBlank() && t.categoryId.length <= MAX_ID) { "bad category ref" }
            require(t.title.isNotBlank() && t.title.length <= MAX_TITLE) { "bad title" }
            require(t.variants.isNotEmpty()) { "no variants" }
            t.variants.forEach { (k, v) ->
                require(k in VariantKind.ALL) { "unknown variant $k" }
                require(v.isNotBlank() && v.length <= MAX_BODY) { "bad body" }
                require(TemplateEngine.validate(v).isEmpty()) { "bad template tags in ${t.id}" }
            }
            t.copy(topics = t.topics.filter(TopicCodes::isValid).distinct())
        }
        b.copy(templates = cleaned)
    }
}
