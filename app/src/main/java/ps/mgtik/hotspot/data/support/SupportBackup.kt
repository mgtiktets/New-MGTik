package ps.mgtik.hotspot.data.support

import androidx.room.withTransaction
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ps.mgtik.hotspot.data.local.dao.BulkDao
import ps.mgtik.hotspot.data.local.dao.CustomerDao
import ps.mgtik.hotspot.data.local.dao.ReplyTemplateDao
import ps.mgtik.hotspot.data.local.dao.SupportEventDao
import ps.mgtik.hotspot.data.local.dao.SupportTopicDao
import ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase
import ps.mgtik.hotspot.data.local.entity.*
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import javax.inject.Inject
import javax.inject.Singleton

/** نسخة احتياطية كاملة لبيانات الدعم المحلية. تحوي أرقام هواتف وملاحظات: يعامل الملف كبيانات حساسة. لا تحوي كلمات مرور. */
@Serializable
data class SupportBackupFile(
    val version: Int = SupportBackup.VERSION,
    val exportedAt: Long,
    val phoneCountryCode: String,
    val profiles: List<CustomerProfileEntity> = emptyList(),
    val notes: List<CustomerNoteEntity> = emptyList(),
    val tags: List<CustomerTagEntity> = emptyList(),
    val ticketIndex: List<CustomerTicketIndexEntity> = emptyList(),
    val categories: List<ReplyCategoryEntity> = emptyList(),
    val templates: List<ReplyTemplateEntity> = emptyList(),
    val variants: List<ReplyTemplateVariantEntity> = emptyList(),
    val topics: List<SupportTopicEntity> = emptyList(),
    val events: List<SupportEventEntity> = emptyList(),
    val bulkBatches: List<BulkBatchEntity> = emptyList(),
    val bulkItems: List<BulkItemEntity> = emptyList()
)

data class RestoreReport(val profiles: Int, val notes: Int, val templates: Int, val events: Int, val batches: Int)

@Singleton
class SupportBackup @Inject constructor(
    private val db: MgtikCoreDatabase,
    private val customers: CustomerDao,
    private val templates: ReplyTemplateDao,
    private val topicDao: SupportTopicDao,
    private val events: SupportEventDao,
    private val bulk: BulkDao,
    private val prefs: AppPreferences
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun export(now: Long = System.currentTimeMillis()): String {
        val file = db.withTransaction {
            SupportBackupFile(
                exportedAt = now, phoneCountryCode = prefs.phoneCountryCode(),
                profiles = customers.allProfiles(), notes = customers.allNotes(), tags = customers.allTags(), ticketIndex = customers.allTicketIndex(),
                categories = templates.categories(), templates = templates.templates(), variants = templates.variants(), topics = topicDao.all(),
                events = events.all(), bulkBatches = bulk.allBatches(), bulkItems = bulk.allItems()
            )
        }
        return json.encodeToString(SupportBackupFile.serializer(), file)
    }

    /**
     * استعادة بدمج (REPLACE بالمفتاح الأساسي، بلا حذف لما هو موجود) داخل معاملة واحدة: فشل التحقق/الكتابة ⇒ لا تغيير.
     * لا يُستورد إلا ملف بإصدار مدعوم وحجم معقول.
     */
    suspend fun restore(text: String): Result<RestoreReport> = runCatching {
        require(text.length <= MAX_CHARS) { "backup too large" }
        val f = json.decodeFromString(SupportBackupFile.serializer(), text)
        require(f.version in 1..VERSION) { "unsupported backup version ${f.version}" }
        db.withTransaction {
            // المفاتيح الأجنبية: الأب أولاً ثم الأبناء، وتُسقط الأبناء اليتيمة (ملف قديم/تالف) بدل إفشال الاستعادة كلها
            customers.restoreProfiles(f.profiles)
            val customerKeys = customers.allProfiles().map { it.customerKey }.toSet()
            customers.restoreNotes(f.notes.filter { it.customerKey in customerKeys })
            customers.restoreTags(f.tags.filter { it.customerKey in customerKeys })
            customers.restoreTicketIndex(f.ticketIndex)
            topicDao.putAll(f.topics)
            templates.putCategories(f.categories)
            val categoryIds = templates.categories().map { it.categoryId }.toSet()
            templates.putTemplates(f.templates.filter { it.categoryId in categoryIds })
            val templateIds = templates.templates().map { it.templateId }.toSet()
            templates.putVariants(f.variants.filter { it.templateId in templateIds })
            events.putAll(f.events)
            f.bulkBatches.forEach { bulk.putBatch(it) }
            val batchIds = bulk.allBatches().map { it.batchId }.toSet()
            bulk.putItems(f.bulkItems.filter { it.batchId in batchIds })
        }
        prefs.setPhoneCountryCode(f.phoneCountryCode)
        if (f.templates.isNotEmpty()) prefs.setSupportTemplatesSeeded(true)
        if (f.topics.isNotEmpty()) prefs.setSupportTopicsSeeded(true)
        RestoreReport(f.profiles.size, f.notes.size, f.templates.size, f.events.size, f.bulkBatches.size)
    }

    companion object {
        const val VERSION = 1
        const val MAX_CHARS = 40_000_000
    }
}
