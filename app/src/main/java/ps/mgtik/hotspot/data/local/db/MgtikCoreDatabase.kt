package ps.mgtik.hotspot.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import ps.mgtik.hotspot.data.local.dao.SwitchDao
import ps.mgtik.hotspot.data.local.dao.NetDeviceDao
import ps.mgtik.hotspot.data.local.entity.NetDeviceEntity
import ps.mgtik.hotspot.data.local.entity.NetEventEntity
import ps.mgtik.hotspot.data.local.entity.NetEvidenceEntity
import ps.mgtik.hotspot.data.local.entity.NetRunEntity
import ps.mgtik.hotspot.data.local.dao.NetRegistryDao
import ps.mgtik.hotspot.data.local.entity.NetOutageEntity
import ps.mgtik.hotspot.data.local.entity.NetPresenceEntity
import ps.mgtik.hotspot.data.local.entity.NetRegistryEntity
import ps.mgtik.hotspot.data.local.entity.SwitchEventEntity
import ps.mgtik.hotspot.data.local.entity.SwitchMacEntity
import ps.mgtik.hotspot.data.local.entity.SwitchPortDocEntity
import ps.mgtik.hotspot.data.local.entity.SwitchPortDocHistoryEntity
import ps.mgtik.hotspot.data.local.dao.ArchiveBrowseDao
import ps.mgtik.hotspot.data.local.dao.BatchLogDao
import ps.mgtik.hotspot.data.local.dao.GenerationDao
import ps.mgtik.hotspot.data.local.dao.OfflineCommandDao
import ps.mgtik.hotspot.data.local.dao.NotificationEventDao
import ps.mgtik.hotspot.data.local.dao.UsageDao
import ps.mgtik.hotspot.data.local.dao.AdRecordDao
import ps.mgtik.hotspot.data.local.dao.AdTemplateDao
import ps.mgtik.hotspot.data.local.entity.AdTemplateEntity
import ps.mgtik.hotspot.data.advertising.AdLegacyMigration
import ps.mgtik.hotspot.data.local.dao.UmDbOperationDao
import ps.mgtik.hotspot.data.local.dao.AuditLogDao
import ps.mgtik.hotspot.data.local.entity.OfflineCommandEntity
import ps.mgtik.hotspot.data.local.entity.NotificationEventEntity
import ps.mgtik.hotspot.data.local.entity.UsageCheckpointEntity
import ps.mgtik.hotspot.data.local.entity.UsageBucketEntity
import ps.mgtik.hotspot.data.local.entity.UsageStateEntity
import ps.mgtik.hotspot.data.local.entity.AdRecordEntity
import ps.mgtik.hotspot.data.local.entity.UmDbOperationEntity
import ps.mgtik.hotspot.data.local.entity.AuditLogEntity
import ps.mgtik.hotspot.data.local.dao.BulkDao
import ps.mgtik.hotspot.data.local.dao.CustomerDao
import ps.mgtik.hotspot.data.local.dao.ReplyTemplateDao
import ps.mgtik.hotspot.data.local.dao.SupportEventDao
import ps.mgtik.hotspot.data.local.dao.SupportTopicDao
import ps.mgtik.hotspot.data.local.entity.SupportTopicEntity
import androidx.room.migration.Migration
import ps.mgtik.hotspot.data.local.dao.CleanupHistoryDao
import ps.mgtik.hotspot.data.local.entity.CleanupRunEntity
import ps.mgtik.hotspot.data.local.entity.CleanupRunItemEntity
import ps.mgtik.hotspot.data.local.entity.HsUserEvidenceEntity
import ps.mgtik.hotspot.data.local.dao.RouterLogEventDao
import ps.mgtik.hotspot.data.local.entity.RouterLogEventEntity
import androidx.sqlite.db.SupportSQLiteDatabase
import ps.mgtik.hotspot.data.local.dao.FormFavoriteDao
import ps.mgtik.hotspot.data.local.dao.UserArchiveSnapshotDao
import ps.mgtik.hotspot.data.local.entity.UserArchiveSnapshotEntity
import ps.mgtik.hotspot.data.local.entity.BatchEntity
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity
import ps.mgtik.hotspot.data.local.entity.BatchSagaEntity
import ps.mgtik.hotspot.data.local.entity.BulkBatchEntity
import ps.mgtik.hotspot.data.local.entity.BulkItemEntity
import ps.mgtik.hotspot.data.local.entity.CustomerNoteEntity
import ps.mgtik.hotspot.data.local.entity.ReplyCategoryEntity
import ps.mgtik.hotspot.data.local.entity.ReplyTemplateEntity
import ps.mgtik.hotspot.data.local.entity.ReplyTemplateVariantEntity
import ps.mgtik.hotspot.data.local.entity.SupportEventEntity
import ps.mgtik.hotspot.data.local.entity.CustomerProfileEntity
import ps.mgtik.hotspot.data.local.entity.CustomerTagEntity
import ps.mgtik.hotspot.data.local.entity.CustomerTicketIndexEntity
import ps.mgtik.hotspot.data.local.entity.FormFavoriteEntity
import ps.mgtik.hotspot.data.local.dao.HotspotArchiveDao
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity

/**
 * القاعدة الدائمة (mgtik_core.db): كل ما لا يمكن إعادة بنائه من السحابة أو الراوتر.
 * منفصلة عمداً عن [MgtikDatabase] (كاش يُعاد إنشاؤه). **ممنوع fallbackToDestructiveMigration هنا.**
 *
 * المشروع قيد التطوير ولم يُعتمد إنتاجياً، لذلك المخطط الحالي هو الإصدار 1 النظيف بلا أي ترحيل من الأرشيف القديم (mgtik_archive.db
 * يُترك كما هو ولا يُقرأ). عند أول إصدار منشور: أي تغيير مخطط = رفع الإصدار + Migration صريحة + ملف مخطط في app/schemas.
 *
 * المرحلة 4: الطابور (offline_command) والإشعارات (notification_event) والقياس (usage_*) والإعلانات (ad_record) وعمليات النسخ (um_db_operation) وسجل التدقيق (audit_log).
 * المرحلة 1: جداول الدعم بمفاتيح أجنبية وكتابات Upsert. المرحلة 3: الدفعات في batch (+batch_saga لساغا User Manager) وbatch_item،
 * وحُذفت generation_runs/staged_vouchers/executions/execution_steps/batch_log القديمة. المراحل التالية تنقل الطابور والقياس والإعلانات (DB_DESIGN.md).
 */
@Database(
    entities = [
        HotspotArchiveEntity::class, BatchEntity::class, BatchSagaEntity::class, BatchItemEntity::class, FormFavoriteEntity::class,
        UserArchiveSnapshotEntity::class,
        CustomerProfileEntity::class, CustomerNoteEntity::class, CustomerTagEntity::class, CustomerTicketIndexEntity::class,
        ReplyCategoryEntity::class, ReplyTemplateEntity::class, ReplyTemplateVariantEntity::class, SupportTopicEntity::class,
        SupportEventEntity::class, BulkBatchEntity::class, BulkItemEntity::class,
        OfflineCommandEntity::class, NotificationEventEntity::class,
        UsageCheckpointEntity::class, UsageBucketEntity::class, UsageStateEntity::class,
        AdRecordEntity::class, AdTemplateEntity::class, UmDbOperationEntity::class, AuditLogEntity::class, RouterLogEventEntity::class,
        CleanupRunEntity::class, CleanupRunItemEntity::class, HsUserEvidenceEntity::class,
        NetDeviceEntity::class, NetEvidenceEntity::class, NetEventEntity::class, NetRunEntity::class,
        NetRegistryEntity::class, NetPresenceEntity::class, NetOutageEntity::class,
        SwitchPortDocEntity::class, SwitchPortDocHistoryEntity::class, SwitchEventEntity::class, SwitchMacEntity::class,
        ps.mgtik.hotspot.data.local.entity.RouterScriptEntity::class, ps.mgtik.hotspot.data.local.entity.RouterScriptHistoryEntity::class
    ],
    version = 10, exportSchema = true
)
abstract class MgtikCoreDatabase : RoomDatabase() {
    abstract fun hotspotArchiveDao(): HotspotArchiveDao
    abstract fun archiveBrowseDao(): ArchiveBrowseDao
    abstract fun batchLogDao(): BatchLogDao
    abstract fun generationDao(): GenerationDao
    abstract fun formFavoriteDao(): FormFavoriteDao
    abstract fun userArchiveSnapshotDao(): UserArchiveSnapshotDao
    abstract fun customerDao(): CustomerDao
    abstract fun replyTemplateDao(): ReplyTemplateDao
    abstract fun supportEventDao(): SupportEventDao
    abstract fun supportTopicDao(): SupportTopicDao
    abstract fun bulkDao(): BulkDao
    abstract fun offlineCommandDao(): OfflineCommandDao
    abstract fun notificationEventDao(): NotificationEventDao
    abstract fun usageDao(): UsageDao
    abstract fun adRecordDao(): AdRecordDao
    abstract fun adTemplateDao(): AdTemplateDao
    abstract fun umDbOperationDao(): UmDbOperationDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun routerLogEventDao(): RouterLogEventDao
    abstract fun cleanupHistoryDao(): CleanupHistoryDao
    abstract fun netDeviceDao(): NetDeviceDao
    abstract fun netRegistryDao(): NetRegistryDao
    abstract fun switchDao(): SwitchDao
    abstract fun routerScriptDao(): ps.mgtik.hotspot.data.local.dao.RouterScriptDao

    companion object {
        const val DATABASE_NAME = "mgtik_core.db"

        /** تُفعَّل المفاتيح الأجنبية افتراضياً في Room؛ لا حاجة لـ PRAGMA يدوي. */
        fun create(context: Context): MgtikCoreDatabase =
            Room.databaseBuilder(context.applicationContext, MgtikCoreDatabase::class.java, DATABASE_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                // أدلة الإنشاء تُنقل عند كل فتح، قبل أن تحذف قاعدة تنظيف الدفعات مصدرها
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "INSERT OR IGNORE INTO hs_user_evidence (router_key, username, created_at, first_seen_at, last_seen_at) " +
                                "SELECT b.router_key, i.username, MIN(b.created_at), NULL, NULL FROM batch_item i JOIN batch b ON b.batch_id = i.batch_id " +
                                "WHERE b.source = 'HOTSPOT' AND i.state = 'CREATED' AND b.router_key IS NOT NULL GROUP BY b.router_key, i.username"
                        )
                    }
                })
                .build()

        /** 9→10: طابور تسليم إشعارات شريط Android؛ الصفوف القديمة لا تُعاد لأن العمود يبدأ false. */
        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notification_event` ADD COLUMN `tray_pending` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 8→9: مكتبة سكربتات الراوتر المحلية. إضافة جداول فقط. */
        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `router_script` (`local_id` TEXT NOT NULL, `router_key` TEXT NOT NULL, `router_id` TEXT, `router_name` TEXT NOT NULL, `local_name` TEXT NOT NULL, `description` TEXT NOT NULL, `category` TEXT NOT NULL, `tags` TEXT NOT NULL, `notes` TEXT NOT NULL, `content` TEXT NOT NULL, `base_hash` TEXT, `router_hash` TEXT, `router_content` TEXT, `origin` TEXT NOT NULL, `state` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `checked_at` INTEGER, PRIMARY KEY(`local_id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_router_script_router_key` ON `router_script` (`router_key`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `router_script_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `local_id` TEXT NOT NULL, `at` INTEGER NOT NULL, `action` TEXT NOT NULL, `content` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_router_script_history_local_id` ON `router_script_history` (`local_id`)")
            }
        }

        /** 5→6: اكتشاف الشبكة: الأجهزة والأدلة والأحداث والجولات. إضافة جداول فقط. */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `nd_device` (`device_key` TEXT NOT NULL, `router_id` TEXT NOT NULL, `mac` TEXT NOT NULL, `mac_class` TEXT NOT NULL, `primary_ip` TEXT, `ips` TEXT NOT NULL, `l3_interface` TEXT, `port` TEXT, `dhcp_hostname` TEXT, `neighbor_identity` TEXT, `client_id` TEXT, `sources` TEXT NOT NULL, `ip_conflict` INTEGER NOT NULL, `first_seen` INTEGER NOT NULL, `last_seen` INTEGER NOT NULL, `missing_count` INTEGER NOT NULL, `presence` TEXT NOT NULL, `vendor` TEXT, `vendor_level` TEXT NOT NULL, `model` TEXT, `model_level` TEXT NOT NULL, `kind` TEXT, `kind_level` TEXT NOT NULL, `has_conflict` INTEGER NOT NULL, `identified_at` INTEGER NOT NULL, `user_name` TEXT, `user_kind` TEXT, `user_note` TEXT, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`device_key`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nd_device_router_id` ON `nd_device` (`router_id`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `nd_evidence` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `device_key` TEXT NOT NULL, `field` TEXT NOT NULL, `source` TEXT NOT NULL, `value` TEXT, `status` TEXT NOT NULL, `strength` REAL NOT NULL, `observed_at` INTEGER NOT NULL, `raw` TEXT, FOREIGN KEY(`device_key`) REFERENCES `nd_device`(`device_key`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nd_evidence_device_key` ON `nd_evidence` (`device_key`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `nd_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `router_id` TEXT NOT NULL, `device_key` TEXT NOT NULL, `type` TEXT NOT NULL, `field` TEXT, `from_value` TEXT, `to_value` TEXT, `at` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nd_event_router_id_at` ON `nd_event` (`router_id`, `at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nd_event_device_key_at` ON `nd_event` (`device_key`, `at`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `nd_run` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `router_id` TEXT NOT NULL, `started_at` INTEGER NOT NULL, `finished_at` INTEGER, `status` TEXT NOT NULL, `total` INTEGER NOT NULL, `identified` INTEGER NOT NULL, `partial` INTEGER NOT NULL, `unknown` INTEGER NOT NULL, `failed` INTEGER NOT NULL, `skipped` INTEGER NOT NULL, `sources` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nd_run_router_id_started_at` ON `nd_run` (`router_id`, `started_at`)")
            }
        }

        /** 6→7: تسجيل الأجهزة ومراقبة الحضور والانقطاعات. إضافة جداول فقط. */
        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `nd_registry` (`device_key` TEXT NOT NULL, `router_id` TEXT NOT NULL, `display_name` TEXT, `category` TEXT, `monitored` INTEGER NOT NULL, `critical` INTEGER NOT NULL, `adoption` TEXT NOT NULL, `adopted_at` INTEGER NOT NULL, `user_url` TEXT, `mgmt_ports` TEXT NOT NULL, `notes` TEXT, PRIMARY KEY(`device_key`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nd_registry_router_id` ON `nd_registry` (`router_id`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `nd_presence` (`device_key` TEXT NOT NULL, `state` TEXT NOT NULL, `last_seen` INTEGER NOT NULL, `last_ip` TEXT, `misses` INTEGER NOT NULL, `offline_since` INTEGER, `offline_alert_sent` INTEGER NOT NULL, `last_offline_alert_at` INTEGER NOT NULL, `transitions` TEXT NOT NULL, `unstable_alerted` INTEGER NOT NULL, `ignore_ticks` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`device_key`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `nd_outage` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `device_key` TEXT NOT NULL, `router_id` TEXT NOT NULL, `started_at` INTEGER NOT NULL, `detected_at` INTEGER NOT NULL, `ended_at` INTEGER, `last_ip` TEXT, `alerted` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nd_outage_device_key_started_at` ON `nd_outage` (`device_key`, `started_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nd_outage_router_id_started_at` ON `nd_outage` (`router_id`, `started_at`)")
            }
        }

        /** 7→8: وحدة Switching. إضافة جداول فقط. */
        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `sw_port_doc` (`router_key` TEXT NOT NULL, `port` TEXT NOT NULL, `label` TEXT NOT NULL, `location` TEXT NOT NULL, `device_name` TEXT NOT NULL, `device_type` TEXT NOT NULL, `mac` TEXT NOT NULL, `ip` TEXT NOT NULL, `vlan` TEXT NOT NULL, `cable` TEXT NOT NULL, `notes` TEXT NOT NULL, `last_maintenance` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`router_key`, `port`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `sw_port_doc_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `router_key` TEXT NOT NULL, `port` TEXT NOT NULL, `at` INTEGER NOT NULL, `changes` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sw_port_doc_history_router_key_port` ON `sw_port_doc_history` (`router_key`, `port`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `sw_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `router_key` TEXT NOT NULL, `at` INTEGER NOT NULL, `code` TEXT NOT NULL, `confidence` TEXT NOT NULL, `subject` TEXT NOT NULL, `detail` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sw_event_router_key_at` ON `sw_event` (`router_key`, `at`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `sw_mac` (`router_key` TEXT NOT NULL, `bridge` TEXT NOT NULL, `vid` INTEGER NOT NULL, `mac` TEXT NOT NULL, `port` TEXT NOT NULL, `name` TEXT NOT NULL, `ip` TEXT NOT NULL, `first_seen` INTEGER NOT NULL, `last_seen` INTEGER NOT NULL, PRIMARY KEY(`router_key`, `bridge`, `vid`, `mac`))")
            }
        }

        /** 4→5: سجل عمليات التنظيف وأدلة مستخدمي Hotspot. إضافة جداول فقط. */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `cleanup_run` (`run_id` TEXT NOT NULL, `router_key` TEXT NOT NULL, `target` TEXT NOT NULL, `source` TEXT NOT NULL, `mode` TEXT NOT NULL, `filter` TEXT NOT NULL, `status` TEXT NOT NULL, `started_at` INTEGER NOT NULL, `finished_at` INTEGER, `selected` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `failed` INTEGER NOT NULL, `skipped` INTEGER NOT NULL, `not_attempted` INTEGER NOT NULL, `note` TEXT NOT NULL, PRIMARY KEY(`run_id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cleanup_run_started_at` ON `cleanup_run` (`started_at`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `cleanup_run_item` (`run_id` TEXT NOT NULL, `seq` INTEGER NOT NULL, `label` TEXT NOT NULL, `outcome` TEXT NOT NULL, `detail` TEXT NOT NULL, PRIMARY KEY(`run_id`, `seq`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `hs_user_evidence` (`router_key` TEXT NOT NULL, `username` TEXT NOT NULL, `created_at` INTEGER, `first_seen_at` INTEGER, `last_seen_at` INTEGER, PRIMARY KEY(`router_key`, `username`))")
            }
        }

        /** 3→4: أرشيف دائم لسجل الراوتر (router_log_event). إضافة جدول فقط. */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `router_log_event` (`router_key` TEXT NOT NULL, `time_key` TEXT NOT NULL, `topics` TEXT NOT NULL, `message` TEXT NOT NULL, `seq` INTEGER NOT NULL, `event_at` INTEGER, `time_raw` TEXT NOT NULL, `importance` TEXT NOT NULL, `archived_at` INTEGER NOT NULL, PRIMARY KEY(`router_key`, `time_key`, `topics`, `message`, `seq`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_router_log_event_archived_at` ON `router_log_event` (`archived_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_router_log_event_router_key_importance` ON `router_log_event` (`router_key`, `importance`)")
            }
        }

        /** 1→2: أنواع المشكلات صارت بيانات (support_topic) بدل enum في الكود. تُزرع الافتراضيات عند أول تشغيل فتبقى روابط القوالب القديمة صالحة بالرموز نفسها. */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `support_topic` (`topic_code` TEXT NOT NULL, `label` TEXT NOT NULL, `keywords` TEXT NOT NULL, `sort_order` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`topic_code`))")
            }
        }

        /**
         * 2→3: إعادة تصميم الإعلانات. ad_record يكسب عمود name، وجدول ad_template لقوالب المستخدم،
         * وتُحوَّل سجلات الإعلانات القديمة إلى صيغة AdSpec v2 ([AdLegacyMigration]) دون مسح أي سجل.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `ad_record` ADD COLUMN `name` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE IF NOT EXISTS `ad_template` (`template_id` TEXT NOT NULL, `name` TEXT NOT NULL, `spec_json` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`template_id`))")
                val rows = mutableListOf<Triple<String, String, String>>()
                db.query("SELECT `router_key`, `ad_id`, `config_json` FROM `ad_record`").use { c ->
                    while (c.moveToNext()) rows += Triple(c.getString(0), c.getString(1), c.getString(2))
                }
                for ((router, id, json) in rows) {
                    val plan = AdLegacyMigration.plan(AdLegacyMigration.Row(router, id, json)) ?: continue
                    db.execSQL("UPDATE `ad_record` SET `config_json` = ?, `name` = ? WHERE `router_key` = ? AND `ad_id` = ?", arrayOf<Any>(plan.configJson, plan.name, router, id))
                    for (x in plan.extra) {
                        db.execSQL(
                            "INSERT OR IGNORE INTO `ad_record` (`router_key`, `ad_id`, `signature`, `config_json`, `enabled`, `login_path`, `installed_hash`, `host_hash`, `install_status`, `revision`, `created_at`, `updated_at`, `installed_at`, `last_checked_at`, `name`) " +
                                "SELECT `router_key`, ?, ?, ?, `enabled`, `login_path`, NULL, NULL, 'NOT_INSTALLED', 0, `created_at`, `updated_at`, NULL, NULL, ? FROM `ad_record` WHERE `router_key` = ? AND `ad_id` = ?",
                            arrayOf<Any>(x.adId, x.signature, x.configJson, x.name, router, id)
                        )
                    }
                }
            }
        }
    }
}
