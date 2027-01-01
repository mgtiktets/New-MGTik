package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.*

data class KeyCount(val k: String?, val c: Int)

@Dao
interface ReplyTemplateDao {
    @Query("SELECT * FROM reply_category ORDER BY sort_order, name")
    fun observeCategories(): Flow<List<ReplyCategoryEntity>>

    @Query("SELECT * FROM reply_template ORDER BY sort_order, title")
    fun observeTemplates(): Flow<List<ReplyTemplateEntity>>

    @Query("SELECT * FROM reply_template_variant")
    fun observeVariants(): Flow<List<ReplyTemplateVariantEntity>>

    @Query("SELECT * FROM reply_category ORDER BY sort_order, name")
    suspend fun categories(): List<ReplyCategoryEntity>

    @Query("SELECT * FROM reply_template ORDER BY sort_order, title")
    suspend fun templates(): List<ReplyTemplateEntity>

    @Query("SELECT * FROM reply_template_variant")
    suspend fun variants(): List<ReplyTemplateVariantEntity>

    @Query("SELECT * FROM reply_template WHERE template_id = :id")
    suspend fun template(id: String): ReplyTemplateEntity?

    @Query("SELECT COUNT(*) FROM reply_template")
    suspend fun templateCount(): Int

    @Upsert
    suspend fun putCategory(item: ReplyCategoryEntity)

    @Upsert
    suspend fun putCategories(items: List<ReplyCategoryEntity>)

    @Upsert
    suspend fun putTemplate(item: ReplyTemplateEntity)

    @Upsert
    suspend fun putTemplates(items: List<ReplyTemplateEntity>)

    @Upsert
    suspend fun putVariants(items: List<ReplyTemplateVariantEntity>)

    @Query("DELETE FROM reply_template_variant WHERE template_id = :id")
    suspend fun deleteVariantsOf(id: String)

    @Query("DELETE FROM reply_template WHERE template_id = :id")
    suspend fun deleteTemplateRow(id: String)

    @Query("UPDATE reply_template SET topics = :topics, updated_at = :at WHERE template_id = :id")
    suspend fun setTopics(id: String, topics: String, at: Long)

    @Query("UPDATE reply_template SET favorite = :fav, updated_at = :at WHERE template_id = :id")
    suspend fun setFavorite(id: String, fav: Boolean, at: Long)

    @Query("UPDATE reply_template SET category_id = :to WHERE category_id = :from")
    suspend fun moveTemplates(from: String, to: String)

    @Query("DELETE FROM reply_category WHERE category_id = :id")
    suspend fun deleteCategoryRow(id: String)

    @Query("UPDATE reply_category SET sort_order = :order WHERE category_id = :id")
    suspend fun setCategoryOrder(id: String, order: Int)

    /** يحفظ القالب وصيغه معاً (استبدال كامل للصيغ). */
    @Transaction
    suspend fun saveTemplate(template: ReplyTemplateEntity, variants: List<ReplyTemplateVariantEntity>) {
        putTemplate(template)
        deleteVariantsOf(template.templateId)
        putVariants(variants)
    }

    @Transaction
    suspend fun deleteTemplate(id: String) {
        deleteVariantsOf(id)
        deleteTemplateRow(id)
    }

    /** يحذف تصنيفاً بعد نقل قوالبه إلى [moveTo] (لا يُحذف قالب بحذف تصنيفه). */
    @Transaction
    suspend fun deleteCategory(id: String, moveTo: String) {
        moveTemplates(id, moveTo)
        deleteCategoryRow(id)
    }

    @Transaction
    suspend fun importAll(categories: List<ReplyCategoryEntity>, templates: List<ReplyTemplateEntity>, variants: List<ReplyTemplateVariantEntity>) {
        putCategories(categories)
        templates.forEach { deleteVariantsOf(it.templateId) }
        putTemplates(templates)
        putVariants(variants)
    }
}

@Dao
interface SupportTopicDao {
    @Query("SELECT * FROM support_topic ORDER BY sort_order, label")
    fun observeAll(): Flow<List<SupportTopicEntity>>

    @Query("SELECT * FROM support_topic ORDER BY sort_order, label")
    suspend fun all(): List<SupportTopicEntity>

    @Query("SELECT * FROM support_topic WHERE topic_code = :code")
    suspend fun get(code: String): SupportTopicEntity?

    @Query("SELECT COUNT(*) FROM support_topic")
    suspend fun count(): Int

    @Upsert
    suspend fun put(item: SupportTopicEntity)

    @Upsert
    suspend fun putAll(items: List<SupportTopicEntity>)

    @Query("DELETE FROM support_topic WHERE topic_code = :code")
    suspend fun delete(code: String)

    @Query("UPDATE support_topic SET sort_order = :order WHERE topic_code = :code")
    suspend fun setOrder(code: String, order: Int)
}

@Dao
interface SupportEventDao {
    /** IGNORE: الحدث نفسه (معرّف حتمي) لا يُسجَّل مرتين. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOnce(item: SupportEventEntity): Long

    /** REPLACE: آخر قيمة تحل محل السابقة (مثل تصنيف تذكرة). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SupportEventEntity)

    @Query("SELECT type AS k, COUNT(*) AS c FROM support_event WHERE at >= :since GROUP BY type")
    suspend fun countsByType(since: Long): List<KeyCount>

    @Query("SELECT template_id AS k, COUNT(*) AS c FROM support_event WHERE type IN ('REPLY_SENT','BULK_ITEM_SENT') AND template_id IS NOT NULL AND at >= :since GROUP BY template_id ORDER BY c DESC LIMIT :limit")
    suspend fun topTemplates(since: Long, limit: Int): List<KeyCount>

    @Query("SELECT topic AS k, COUNT(*) AS c FROM support_event WHERE type = 'TOPIC_SET' AND topic IS NOT NULL AND at >= :since GROUP BY topic ORDER BY c DESC LIMIT :limit")
    suspend fun topTopics(since: Long, limit: Int): List<KeyCount>

    @Query("SELECT AVG(response_ms) FROM support_event WHERE type = 'REPLY_SENT' AND response_ms IS NOT NULL AND at >= :since")
    suspend fun avgResponseMs(since: Long): Double?

    @Query("SELECT COUNT(DISTINCT ticket_id) FROM support_event WHERE type IN ('REPLY_SENT','BULK_ITEM_SENT') AND ticket_id IS NOT NULL AND at >= :since")
    suspend fun handledTickets(since: Long): Int

    @Query("SELECT template_id AS k, COUNT(*) AS c FROM support_event WHERE type IN ('REPLY_SENT','BULK_ITEM_SENT') AND template_id IS NOT NULL GROUP BY template_id")
    fun observeUseCounts(): Flow<List<KeyCount>>

    @Query("SELECT * FROM support_event ORDER BY at")
    suspend fun all(): List<SupportEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(items: List<SupportEventEntity>)
}

@Dao
interface BulkDao {
    @Upsert
    suspend fun putBatch(item: BulkBatchEntity)

    @Upsert
    suspend fun putItems(items: List<BulkItemEntity>)

    @Transaction
    suspend fun create(batch: BulkBatchEntity, items: List<BulkItemEntity>) {
        putBatch(batch)
        putItems(items)
    }

    @Query("UPDATE bulk_item SET state = :state, reason = :reason, error = :error, updated_at = :at WHERE batch_id = :batchId AND ticket_id = :ticketId")
    suspend fun setItem(batchId: String, ticketId: String, state: String, reason: String?, error: String?, at: Long)

    @Query("SELECT * FROM bulk_batch WHERE batch_id = :id")
    suspend fun batch(id: String): BulkBatchEntity?

    @Query("SELECT * FROM bulk_item WHERE batch_id = :id ORDER BY ticket_id")
    suspend fun items(id: String): List<BulkItemEntity>

    @Query("SELECT * FROM bulk_item WHERE batch_id = :id ORDER BY ticket_id")
    fun observeItems(id: String): Flow<List<BulkItemEntity>>

    @Query("SELECT * FROM bulk_batch ORDER BY created_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<BulkBatchEntity>>

    @Query("SELECT * FROM bulk_batch ORDER BY created_at")
    suspend fun allBatches(): List<BulkBatchEntity>

    @Query("SELECT * FROM bulk_item ORDER BY batch_id, ticket_id")
    suspend fun allItems(): List<BulkItemEntity>
}
