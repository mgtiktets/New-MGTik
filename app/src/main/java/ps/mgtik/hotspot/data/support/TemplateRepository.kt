package ps.mgtik.hotspot.data.support

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.local.dao.ReplyTemplateDao
import ps.mgtik.hotspot.data.local.dao.SupportEventDao
import ps.mgtik.hotspot.data.local.entity.ReplyCategoryEntity
import ps.mgtik.hotspot.data.local.entity.ReplyTemplateEntity
import ps.mgtik.hotspot.data.local.entity.ReplyTemplateVariantEntity
import ps.mgtik.hotspot.data.local.entity.SupportTopicEntity
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.domain.support.BundleCategory
import ps.mgtik.hotspot.domain.support.BundleTemplate
import ps.mgtik.hotspot.data.local.dao.SupportTopicDao
import ps.mgtik.hotspot.domain.support.BundleTopic
import ps.mgtik.hotspot.domain.support.TopicCodes
import ps.mgtik.hotspot.domain.support.TopicDef
import ps.mgtik.hotspot.domain.support.TemplateBundle
import ps.mgtik.hotspot.domain.support.TemplateEngine
import ps.mgtik.hotspot.domain.support.TemplateSeedUpgrade
import ps.mgtik.hotspot.domain.support.TemplateBundleCodec
import ps.mgtik.hotspot.domain.support.VariantKind
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class ReplyCategory(val id: String, val name: String, val sortOrder: Int)

data class ReplyTemplate(
    val id: String,
    val categoryId: String,
    val title: String,
    val topics: Set<String>,
    val favorite: Boolean,
    val variants: Map<String, String>,
    val updatedAt: Long
) {
    /** نص الصيغة المطلوبة، ويرجع للأساسية ثم لأي صيغة متاحة. */
    fun body(kind: String = VariantKind.STANDARD): String =
        variants[kind] ?: variants[VariantKind.STANDARD] ?: variants.values.firstOrNull().orEmpty()
}

data class TemplateLibrary(
    val categories: List<ReplyCategory>,
    val templates: List<ReplyTemplate>,
    /** عدد مرات استخدام كل قالب من الأحداث المسجلة. */
    val useCounts: Map<String, Int>,
    /** أنواع المشكلات المعرَّفة (بيانات المستخدم) بترتيبها: المصدر الوحيد لقوائم الاختيار والاقتراح في كل الشاشات. */
    val topics: List<TopicDef> = emptyList()
)

enum class ImportMode { KEEP_EXISTING, OVERWRITE }
data class ImportReport(val added: Int, val replaced: Int, val skipped: Int)

/**
 * TemplateRepository - قوالب الردود: تصنيفات، قوالب متعددة الصيغ، نسخ، مفضلة، استيراد/تصدير، وزرع أولي مرة واحدة.
 * كل شيء محلي في MgtikCoreDatabase؛ لا نصوص ثابتة في الكود (البذور من res/raw وتُحرَّر وتُحذف بحرية).
 */
@Singleton
class TemplateRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: ReplyTemplateDao,
    private val events: SupportEventDao,
    private val topicDao: SupportTopicDao,
    private val topicRepo: TopicRepository,
    private val prefs: AppPreferences
) {
    fun observeLibrary(): Flow<TemplateLibrary> = combine(
        dao.observeCategories(), dao.observeTemplates(), dao.observeVariants(), events.observeUseCounts(), topicDao.observeAll()
    ) { cats, tpls, vars, counts, topicRows ->
        val byTemplate = vars.groupBy { it.templateId }
        TemplateLibrary(
            categories = cats.map { ReplyCategory(it.categoryId, it.name, it.sortOrder) },
            templates = tpls.map { t ->
                ReplyTemplate(
                    t.templateId, t.categoryId, t.title, parseTopics(t.topics), t.favorite,
                    byTemplate[t.templateId].orEmpty().associate { it.kind to it.body }, t.updatedAt
                )
            },
            useCounts = counts.mapNotNull { row -> row.k?.let { it to row.c } }.toMap(),
            topics = topicRows.map(TopicRepository::toDef)
        )
    }

    /** يزرع القوالب الأولية مرة واحدة (إن كانت المكتبة فارغة ولم تُزرع سابقاً)، ويرقّي مرة واحدة النصوص الافتراضية غير المعدَّلة. */
    suspend fun seedIfNeeded(): Boolean {
        topicRepo.seedIfNeeded()
        if (!prefs.supportTemplatesSeeded()) {
            if (dao.templateCount() == 0) {
                val bundle = readBundle(R.raw.support_template_seed) ?: return false
                importBundle(bundle, ImportMode.OVERWRITE)
                prefs.setSupportTemplatesSeeded(true)
                prefs.setSupportTemplatesContentVersion(SEED_CONTENT_VERSION)
                return true
            }
            prefs.setSupportTemplatesSeeded(true)
        }
        upgradeSeedIfNeeded()
        return false
    }

    private suspend fun upgradeSeedIfNeeded() {
        if (prefs.supportTemplatesContentVersion() >= SEED_CONTENT_VERSION) return
        val previous = readBundle(R.raw.support_template_seed_v1) ?: return
        val current = readBundle(R.raw.support_template_seed) ?: return
        val installed = currentTemplates().associate { it.id to it.variants }
        val rows = dao.templates().associateBy { it.templateId }
        val now = System.currentTimeMillis()
        TemplateSeedUpgrade.plan(installed, previous, current).forEach { (id, variants) ->
            val row = rows[id] ?: return@forEach
            dao.saveTemplate(row.copy(updatedAt = now), variants.map { (k, v) -> ReplyTemplateVariantEntity(id, k, v) })
        }
        prefs.setSupportTemplatesContentVersion(SEED_CONTENT_VERSION)
    }

    private fun readBundle(res: Int): TemplateBundle? =
        TemplateBundleCodec.decode(context.resources.openRawResource(res).bufferedReader(Charsets.UTF_8).use { it.readText() }).getOrNull()

    /**
     * يضيف القوالب الافتراضية الناقصة فقط (بمعرّفاتها الثابتة) دون المساس بما عدّله المستخدم أو حذفه من غيرها؛ ما حذفه المستخدم من
     * الافتراضيات يعود. لتحديث تطبيق قديم بقوالب جديدة بلا استيراد يدوي.
     */
    suspend fun restoreDefaults(): ImportReport {
        topicRepo.restoreDefaults()
        val text = context.resources.openRawResource(R.raw.support_template_seed).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val bundle = TemplateBundleCodec.decode(text).getOrThrow()
        return importBundle(bundle, ImportMode.KEEP_EXISTING)
    }

    /** حفظ (إنشاء/تعديل). يفشل بـIllegalArgumentException عند بيانات غير صالحة. */
    suspend fun save(template: ReplyTemplate, now: Long = System.currentTimeMillis()) {
        val title = template.title.trim()
        val vars = template.variants.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
        require(title.isNotEmpty() && title.length <= TemplateBundleCodec.MAX_TITLE) { "invalid title" }
        require(vars.isNotEmpty() && vars.keys.all { it in VariantKind.ALL } && vars.values.all { it.length <= TemplateBundleCodec.MAX_BODY }) { "invalid body" }
        require(vars.values.all { TemplateEngine.validate(it).isEmpty() }) { "invalid template tags" }
        ensureCategory(template.categoryId)
        val existing = dao.template(template.id)
        val knownTopics = topicDao.all().map { it.code }.toSet()
        dao.saveTemplate(
            ReplyTemplateEntity(
                template.id, template.categoryId, title, formatTopics(template.topics.filter { it in knownTopics }.toSet()), template.favorite,
                existing?.sortOrder ?: 0, existing?.createdAt ?: now, now
            ),
            vars.map { (k, v) -> ReplyTemplateVariantEntity(template.id, k, v) }
        )
    }

    fun newId(): String = "t_" + UUID.randomUUID().toString().replace("-", "")

    suspend fun delete(id: String) = dao.deleteTemplate(id)

    suspend fun setFavorite(id: String, favorite: Boolean) = dao.setFavorite(id, favorite, System.currentTimeMillis())

    /** نسخة معدَّلة من قالب موجود (عنوان «(نسخة)») في التصنيف نفسه. */
    suspend fun duplicate(id: String): String? {
        val src = currentTemplates().firstOrNull { it.id == id } ?: return null
        val copy = src.copy(id = newId(), title = (src.title + " (نسخة)").take(TemplateBundleCodec.MAX_TITLE), favorite = false)
        save(copy)
        return copy.id
    }

    // ---- التصنيفات ----
    suspend fun addCategory(name: String): String {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= TemplateBundleCodec.MAX_TITLE) { "invalid category name" }
        val id = "c_" + UUID.randomUUID().toString().replace("-", "")
        dao.putCategory(ReplyCategoryEntity(id, clean, (dao.categories().maxOfOrNull { it.sortOrder } ?: -1) + 1))
        return id
    }

    suspend fun renameCategory(id: String, name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= TemplateBundleCodec.MAX_TITLE) { "invalid category name" }
        val cat = dao.categories().firstOrNull { it.categoryId == id } ?: return
        dao.putCategory(cat.copy(name = clean))
    }

    /** يحذف التصنيف وينقل قوالبه إلى «عام» (لا حذف قوالب بحذف تصنيفها). */
    suspend fun deleteCategory(id: String) {
        if (id == GENERAL_ID) return
        ensureCategory(GENERAL_ID)
        dao.deleteCategory(id, GENERAL_ID)
    }

    /** إعادة ترتيب التصنيفات حسب [orderedIds]. */
    suspend fun reorderCategories(orderedIds: List<String>) = orderedIds.forEachIndexed { i, id -> dao.setCategoryOrder(id, i) }

    // ---- استيراد/تصدير ----
    suspend fun exportJson(): String {
        val cats = dao.categories().map { BundleCategory(it.categoryId, it.name, it.sortOrder) }
        val tpls = currentTemplates().map { BundleTemplate(it.id, it.categoryId, it.title, it.topics.toList().sorted(), it.favorite, it.variants) }
        val tps = topicDao.all().map { BundleTopic(it.code, it.label, TopicCodes.parseKeywords(it.keywords), it.sortOrder) }
        return TemplateBundleCodec.encode(TemplateBundle(categories = cats, templates = tpls, topics = tps))
    }

    /** يستورد نصاً مُصدَّراً. فشل التحقق ⇒ لا يتغير شيء. */
    suspend fun importJson(text: String, mode: ImportMode): Result<ImportReport> =
        TemplateBundleCodec.decode(text).map { importBundle(it, mode) }

    private suspend fun importBundle(bundle: TemplateBundle, mode: ImportMode): ImportReport {
        val now = System.currentTimeMillis()
        val existingIds = dao.templates().map { it.templateId }.toSet()
        val toApply = bundle.templates.filter { mode == ImportMode.OVERWRITE || it.id !in existingIds }
        val existingCategoryIds = dao.categories().map { it.categoryId }.toSet()
        val categoryIds = existingCategoryIds + bundle.categories.map { it.id }
        // الاحتفاظ بالموجود: لا يُعاد كتابة تصنيف موجود (اسمه/ترتيبه قد عدّلهما المستخدم)، فقط تُضاف الناقصة
        val catsToWrite = if (mode == ImportMode.OVERWRITE) bundle.categories else bundle.categories.filter { it.id !in existingCategoryIds }
        val cats = catsToWrite.map { ReplyCategoryEntity(it.id, it.name, it.sortOrder) }.toMutableList()
        if (toApply.any { it.categoryId !in categoryIds }) cats += ReplyCategoryEntity(GENERAL_ID, GENERAL_NAME, Int.MAX_VALUE)
        // أنواع المشكلات: ما يحمله الملف يُضاف (أو يُستبدل عند OVERWRITE)، وروابط القوالب لا تشير إلا لنوع موجود فعلاً
        val existingTopics = topicDao.all()
        val existingTopicCodes = existingTopics.map { it.code }.toSet()
        val topicsToWrite = bundle.topics.filter { mode == ImportMode.OVERWRITE || it.code !in existingTopicCodes }
        val baseOrder = (existingTopics.maxOfOrNull { it.sortOrder } ?: -1) + 1
        topicDao.putAll(topicsToWrite.mapIndexed { i, t ->
            val keep = existingTopics.firstOrNull { it.code == t.code }
            SupportTopicEntity(t.code, t.label.trim(), TopicCodes.formatKeywords(t.keywords), keep?.sortOrder ?: (baseOrder + i), now)
        })
        val knownTopics = existingTopicCodes + bundle.topics.map { it.code }
        val tplRows = toApply.map { t ->
            val cat = if (t.categoryId in categoryIds) t.categoryId else GENERAL_ID
            ReplyTemplateEntity(t.id, cat, t.title.trim(), formatTopics(t.topics.filter { it in knownTopics }.toSet()), t.favorite, 0, now, now)
        }
        val varRows = toApply.flatMap { t -> t.variants.map { (k, v) -> ReplyTemplateVariantEntity(t.id, k, v.trim()) } }
        dao.importAll(cats, tplRows, varRows)
        val replaced = toApply.count { it.id in existingIds }
        return ImportReport(added = toApply.size - replaced, replaced = replaced, skipped = bundle.templates.size - toApply.size)
    }

    private suspend fun currentTemplates(): List<ReplyTemplate> {
        val byTemplate = dao.variants().groupBy { it.templateId }
        return dao.templates().map { t ->
            ReplyTemplate(t.templateId, t.categoryId, t.title, parseTopics(t.topics), t.favorite, byTemplate[t.templateId].orEmpty().associate { it.kind to it.body }, t.updatedAt)
        }
    }

    private suspend fun ensureCategory(id: String) {
        if (dao.categories().any { it.categoryId == id }) return
        if (id == GENERAL_ID) dao.putCategory(ReplyCategoryEntity(GENERAL_ID, GENERAL_NAME, Int.MAX_VALUE))
        else throw IllegalArgumentException("unknown category")
    }

    companion object {
        private const val SEED_CONTENT_VERSION = 2
        const val GENERAL_ID = "general"
        const val GENERAL_NAME = "عام"

        fun parseTopics(raw: String): Set<String> = TopicCodes.parse(raw)
        fun formatTopics(topics: Set<String>): String = TopicCodes.format(topics)
    }
}
