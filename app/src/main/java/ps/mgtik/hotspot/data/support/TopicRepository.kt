package ps.mgtik.hotspot.data.support

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.data.local.dao.CustomerDao
import ps.mgtik.hotspot.data.local.dao.ReplyTemplateDao
import ps.mgtik.hotspot.data.local.dao.SupportTopicDao
import ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase
import ps.mgtik.hotspot.data.local.entity.SupportTopicEntity
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.domain.support.DefaultTopics
import ps.mgtik.hotspot.domain.support.TopicCodes
import ps.mgtik.hotspot.domain.support.TopicDef
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TopicRepository - أنواع المشكلات كبيانات يحررها المستخدم (إضافة/تعديل الاسم والكلمات المفتاحية/ترتيب/حذف) بلا أي تعديل برمجي.
 * المصدر الوحيد لقواعد الاقتراح التلقائي وقوائم اختيار الموضوع في كل الشاشات؛ التعديل ينعكس فوراً عبر [observeTopics].
 * الرمز ثابت بعد الإنشاء لأن القوالب وفهرس التذاكر والإحصائيات ترتبط به؛ حذف نوع يفك ارتباطه من القوالب والتذاكر في معاملة واحدة.
 */
@Singleton
class TopicRepository @Inject constructor(
    private val db: MgtikCoreDatabase,
    private val dao: SupportTopicDao,
    private val templates: ReplyTemplateDao,
    private val customers: CustomerDao,
    private val prefs: AppPreferences
) {
    fun observeTopics(): Flow<List<TopicDef>> = dao.observeAll().map { rows -> rows.map(::toDef) }

    suspend fun topics(): List<TopicDef> = dao.all().map(::toDef)

    /** يزرع الأنواع الأولية مرة واحدة (إن كان الجدول فارغاً ولم تُزرع سابقاً). */
    suspend fun seedIfNeeded(): Boolean {
        if (prefs.supportTopicsSeeded()) return false
        if (dao.count() > 0) { prefs.setSupportTopicsSeeded(true); return false }
        dao.putAll(DefaultTopics.all.map { toEntity(it, System.currentTimeMillis()) })
        prefs.setSupportTopicsSeeded(true)
        return true
    }

    /** يعيد الأنواع الأولية الناقصة فقط (بالرموز نفسها) دون المساس بما عدّله المستخدم. يعيد عدد ما أُضيف. */
    suspend fun restoreDefaults(): Int {
        val have = dao.all().map { it.code }.toSet()
        val base = (dao.all().maxOfOrNull { it.sortOrder } ?: -1) + 1
        val missing = DefaultTopics.all.filter { it.code !in have }
        val now = System.currentTimeMillis()
        dao.putAll(missing.mapIndexed { i, t -> toEntity(t.copy(sortOrder = base + i), now) })
        prefs.setSupportTopicsSeeded(true)
        return missing.size
    }

    /** نوع جديد برمز يولَّد تلقائياً. يفشل بـIllegalArgumentException عند اسم/كلمات غير صالحة. */
    suspend fun create(label: String, keywordsRaw: String): String {
        val l = cleanLabel(label)
        val kw = cleanKeywords(keywordsRaw)
        val code = "k_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val order = (dao.all().maxOfOrNull { it.sortOrder } ?: -1) + 1
        dao.put(SupportTopicEntity(code, l, TopicCodes.formatKeywords(kw), order, System.currentTimeMillis()))
        return code
    }

    suspend fun update(code: String, label: String, keywordsRaw: String) {
        val old = dao.get(code) ?: throw IllegalArgumentException("unknown topic")
        dao.put(old.copy(label = cleanLabel(label), keywords = TopicCodes.formatKeywords(cleanKeywords(keywordsRaw)), updatedAt = System.currentTimeMillis()))
    }

    /** يحذف النوع ويفك ارتباطه من كل القوالب وفهرس التذاكر في معاملة واحدة (لا رموز يتيمة). */
    suspend fun delete(code: String) {
        db.withTransaction {
            val now = System.currentTimeMillis()
            templates.templates().filter { code in TopicCodes.parse(it.topics) }.forEach { t ->
                templates.setTopics(t.templateId, TopicCodes.format(TopicCodes.parse(t.topics) - code), now)
            }
            customers.clearTopic(code)
            dao.delete(code)
        }
    }

    /** إعادة ترتيب الأنواع حسب [orderedCodes]. */
    suspend fun reorder(orderedCodes: List<String>) {
        db.withTransaction { orderedCodes.forEachIndexed { i, c -> dao.setOrder(c, i) } }
    }

    private fun cleanLabel(label: String): String {
        val l = label.trim()
        require(l.isNotEmpty() && l.length <= TopicCodes.MAX_LABEL) { "invalid topic label" }
        return l
    }

    private fun cleanKeywords(raw: String): List<String> = TopicCodes.parseKeywords(raw)

    companion object {
        fun toDef(e: SupportTopicEntity) = TopicDef(e.code, e.label, TopicCodes.parseKeywords(e.keywords), e.sortOrder)
        fun toEntity(t: TopicDef, now: Long) = SupportTopicEntity(t.code, t.label, TopicCodes.formatKeywords(t.keywords), t.sortOrder, now)
    }
}
