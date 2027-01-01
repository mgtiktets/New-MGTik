package ps.mgtik.hotspot.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ps.mgtik.hotspot.data.hotspot.HotspotArchiver
import ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase
import ps.mgtik.hotspot.data.local.db.MgtikDatabase
import ps.mgtik.hotspot.data.local.dao.*
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MgtikDatabase {
        return MgtikDatabase.getInstance(context)
    }

    @Provides
    @Singleton
    fun provideCoreDatabase(@ApplicationContext context: Context): MgtikCoreDatabase = MgtikCoreDatabase.create(context)

    @Provides
    @Singleton
    fun provideHotspotArchiver(db: MgtikCoreDatabase): HotspotArchiver = HotspotArchiver(db.hotspotArchiveDao())

    @Provides
    fun provideArchiveBrowseDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.ArchiveBrowseDao = db.archiveBrowseDao()

    @Provides
    fun provideRouterScriptDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.RouterScriptDao = db.routerScriptDao()

    @Provides
    fun provideBatchLogDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.BatchLogDao = db.batchLogDao()

    @Provides
    fun provideFormFavoriteDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.FormFavoriteDao = db.formFavoriteDao()

    /** أرشيف المستخدمين: محلي دائم (Room) بلا سحابة. */
    @Provides
    @Singleton
    fun provideUserArchiveSnapshotDao(db: MgtikCoreDatabase): UserArchiveSnapshotDao = db.userArchiveSnapshotDao()

    /** ملف عميل الدعم الفني: محلي دائم بلا سحابة. */
    @Provides
    @Singleton
    fun provideCustomerDao(db: MgtikCoreDatabase): CustomerDao = db.customerDao()

    @Provides
    @Singleton
    fun provideReplyTemplateDao(db: MgtikCoreDatabase): ReplyTemplateDao = db.replyTemplateDao()

    @Provides
    @Singleton
    fun provideSupportTopicDao(db: MgtikCoreDatabase): SupportTopicDao = db.supportTopicDao()

    @Provides
    @Singleton
    fun provideSupportEventDao(db: MgtikCoreDatabase): SupportEventDao = db.supportEventDao()

    @Provides
    @Singleton
    fun provideBulkDao(db: MgtikCoreDatabase): BulkDao = db.bulkDao()

    @Provides
    fun provideProfileDao(db: MgtikDatabase): ProfileDao = db.profileDao()

    @Provides
    fun provideInvoiceDao(db: MgtikDatabase): InvoiceDao = db.invoiceDao()

    @Provides
    fun provideSubscriptionDao(db: MgtikDatabase): SubscriptionDao = db.subscriptionDao()

    @Provides
    fun provideLocalUserDao(db: MgtikDatabase): LocalUserDao = db.localUserDao()

    @Provides
    fun provideOfflineCommandDao(db: MgtikCoreDatabase): OfflineCommandDao = db.offlineCommandDao()

    @Provides
    fun provideTemplateDao(db: MgtikDatabase): TemplateDao = db.templateDao()

    @Provides
    fun provideNetRegistryDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.NetRegistryDao = db.netRegistryDao()

    @Provides
    fun provideNetDeviceDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.NetDeviceDao = db.netDeviceDao()

    @Provides
    @Singleton
    fun provideSwitchDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.SwitchDao = db.switchDao()

    @Provides
    fun provideCleanupHistoryDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.CleanupHistoryDao = db.cleanupHistoryDao()

    @Provides
    fun provideRouterLogEventDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.RouterLogEventDao = db.routerLogEventDao()

    @Provides
    fun provideAuditLogDao(db: MgtikCoreDatabase): AuditLogDao = db.auditLogDao()

    @Provides
    fun provideGenerationDao(db: MgtikCoreDatabase): GenerationDao = db.generationDao()

    @Provides
    fun provideDiscoveryDao(db: MgtikDatabase): DiscoveryDao = db.discoveryDao()

    @Provides
    fun provideUmBackupDao(db: MgtikDatabase): UmBackupDao = db.umBackupDao()

    @Provides
    fun provideUmDbOperationDao(db: MgtikCoreDatabase): UmDbOperationDao = db.umDbOperationDao()

    @Provides
    fun provideRouterUserSnapshotDao(db: MgtikDatabase): RouterUserSnapshotDao = db.routerUserSnapshotDao()

    @Provides
    fun provideNotificationEventDao(db: MgtikCoreDatabase): NotificationEventDao = db.notificationEventDao()

    @Provides
    fun provideUsageDao(db: MgtikCoreDatabase): UsageDao = db.usageDao()

    @Provides
    fun provideAdRecordDao(db: MgtikCoreDatabase): AdRecordDao = db.adRecordDao()

    @Provides
    fun provideAdTemplateDao(db: MgtikCoreDatabase): ps.mgtik.hotspot.data.local.dao.AdTemplateDao = db.adTemplateDao()
}
