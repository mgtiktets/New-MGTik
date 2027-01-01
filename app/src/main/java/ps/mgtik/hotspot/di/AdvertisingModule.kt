package ps.mgtik.hotspot.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ps.mgtik.hotspot.data.advertising.FileAdBackupStore
import ps.mgtik.hotspot.data.advertising.FtpAdPageGateway
import ps.mgtik.hotspot.data.advertising.RoomAdRecordStore
import ps.mgtik.hotspot.data.advertising.RoomAdTemplateStore
import ps.mgtik.hotspot.domain.advertising.AdTemplateStore
import ps.mgtik.hotspot.domain.advertising.AdBackupStore
import ps.mgtik.hotspot.domain.advertising.AdRecordStore
import ps.mgtik.hotspot.domain.advertising.AdvertisingManager
import ps.mgtik.hotspot.domain.advertising.AdPageEngine
import ps.mgtik.hotspot.domain.advertising.AdPageGateway
import java.io.File
import javax.inject.Singleton

/** ربط وحدة الإعلانات. محرك واحد = قفل واحد على ملف Login في التطبيق كله. النسخة الأصلية في noBackupFilesDir كوحدة نسخ UM. */
@Module
@InstallIn(SingletonComponent::class)
object AdvertisingModule {
    @Provides @Singleton fun gateway(impl: FtpAdPageGateway): AdPageGateway = impl

    @Provides @Singleton
    fun backups(@ApplicationContext ctx: Context): AdBackupStore =
        FileAdBackupStore(File(ctx.noBackupFilesDir, "ad_login_backups")) { System.currentTimeMillis() }

    @Provides @Singleton fun engine(gw: AdPageGateway, backups: AdBackupStore): AdPageEngine = AdPageEngine(gw, backups)

    @Provides @Singleton fun records(impl: RoomAdRecordStore): AdRecordStore = impl

    @Provides @Singleton fun templates(impl: RoomAdTemplateStore): AdTemplateStore = impl

    @Provides @Singleton
    fun manager(gw: AdPageGateway, engine: AdPageEngine, store: AdRecordStore, templates: AdTemplateStore): AdvertisingManager =
        AdvertisingManager(gw, engine, store, templates)
}
