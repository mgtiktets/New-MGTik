package ps.mgtik.hotspot.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ps.mgtik.hotspot.data.dbbackup.*
import ps.mgtik.hotspot.domain.dbbackup.*
import java.io.File
import javax.inject.Singleton

/**
 * ربط وحدة النسخ الاحتياطي لقاعدة User Manager. التخزين في noBackupFilesDir: دائم (لا يُمسح كالكاش) ومستثنى من النسخ السحابي
 * التلقائي لأندرويد (الملفات مشفّرة بمفتاح Keystore لا ينتقل مع النسخ).
 */
@Module
@InstallIn(SingletonComponent::class)
object DbBackupModule {

    @Provides @Singleton fun clock(): DbClock = DbClock { System.currentTimeMillis() }

    @Provides @Singleton
    fun vault(@ApplicationContext ctx: Context): BackupVault = FileBackupVault(
        root = File(ctx.noBackupFilesDir, "um_backups"),
        tmpRoot = File(ctx.noBackupFilesDir, "um_tmp"),
        aead = ChunkedAead(VaultKey.get())
    )

    @Provides @Singleton fun router(impl: UmRouterPortImpl): UmRouterPort = impl
    @Provides @Singleton fun transfer(impl: ps.mgtik.hotspot.data.files.TrackedTransferPort): FileTransferPort = impl
    @Provides @Singleton fun repo(impl: RoomBackupRepo): BackupRepo = impl
    @Provides @Singleton fun opLog(impl: RoomOperationLog): OperationLog = impl
    @Provides @Singleton fun settings(store: BackupSettingsStore): SettingsPort = store
}
