package ps.mgtik.hotspot.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ps.mgtik.hotspot.BuildConfig
import ps.mgtik.hotspot.data.dbbackup.ChunkedAead
import ps.mgtik.hotspot.data.dbbackup.FileBackupVault
import ps.mgtik.hotspot.data.dbbackup.VaultKey
import ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase
import ps.mgtik.hotspot.data.local.db.MgtikDatabase
import ps.mgtik.hotspot.dbcenter.*
import ps.mgtik.hotspot.dbcenter.portable.*
import ps.mgtik.hotspot.domain.dbbackup.BackupVault
import ps.mgtik.hotspot.ops.data.MgtikOpsDatabase
import java.io.File
import javax.inject.Singleton

/**
 * (النسخ المحمولة تعتمد على كلمة مرور المستخدم لا على Keystore؛ نسخ User Manager وحدها تُفك بمفتاح الجهاز ثم تُحمل داخل الأرشيف.)
 * ربط مركز قاعدة البيانات المحلية. لا يفتح أي قاعدة عند التركيب: المقابض كسولة (lambda) والـ Room singletons قائمة أصلاً.
 * مخزن النسخ في noBackupFilesDir/db_center (دائم، مستثنى من النسخ السحابي لأن مفتاح Keystore لا ينتقل بين الأجهزة).
 * سجل النشاط ومنحنى النمو خارج قواعد البيانات عمداً حتى لا يضيعا باستعادة القاعدة التي يوثّقانها.
 */
@Module
@InstallIn(SingletonComponent::class)
object DbCenterModule {

    @Provides @Singleton
    fun localDatabaseCenter(
        @ApplicationContext ctx: Context,
        cache: MgtikDatabase, core: MgtikCoreDatabase, ops: MgtikOpsDatabase,
        network: ps.mgtik.hotspot.data.network.MgtikNetworkDatabase,
        tethering: ps.mgtik.hotspot.data.tethering.MgtikTetheringDatabase,
        access: ps.mgtik.hotspot.data.access.MgtikAccessDatabase,
        umVault: BackupVault
    ): LocalDatabaseCenter {
        val root = File(ctx.noBackupFilesDir, "db_center")
        val dbs = ManagedDatabases(listOf(
            ManagedDb(DbId.CACHE, ctx.getDatabasePath(DbId.CACHE.fileName), { cache.openHelper.writableDatabase }, { cache.invalidationTracker.refreshVersionsAsync() }),
            ManagedDb(DbId.CORE, ctx.getDatabasePath(DbId.CORE.fileName), { core.openHelper.writableDatabase }, { core.invalidationTracker.refreshVersionsAsync() }),
            ManagedDb(DbId.OPS, ctx.getDatabasePath(DbId.OPS.fileName), { ops.openHelper.writableDatabase }, { ops.invalidationTracker.refreshVersionsAsync() }),
            ManagedDb(DbId.NETWORK, ctx.getDatabasePath(DbId.NETWORK.fileName), { network.openHelper.writableDatabase }, { network.invalidationTracker.refreshVersionsAsync() }),
            ManagedDb(DbId.TETHERING, ctx.getDatabasePath(DbId.TETHERING.fileName), { tethering.openHelper.writableDatabase }, { tethering.invalidationTracker.refreshVersionsAsync() }),
            ManagedDb(DbId.ACCESS, ctx.getDatabasePath(DbId.ACCESS.fileName), { access.openHelper.writableDatabase }, { access.invalidationTracker.refreshVersionsAsync() })
        ))
        val inspector = SqliteInspector()
        val vault = FileBackupVault(File(root, "backups"), File(root, "tmp"), ChunkedAead(VaultKey.get()))
        val backups = LocalBackupEngine(dbs, inspector, vault, File(root, "manifests"), BuildConfig.VERSION_NAME)
        val retention = PrefsRetentionStore(ctx.getSharedPreferences("db_center_retention", Context.MODE_PRIVATE))
        val cleanup = CleanupEngine(dbs, inspector, retention, safetyBackup = { db, tables -> backups.create(db, BackupKind.SAFETY_BEFORE_CLEANUP, tables, note = "before cleanup").id })
        val analyzer = DbAnalyzer(dbs, inspector, cleanup, GrowthTracker(File(root, "growth.csv")))
        val env = AndroidAppDataEnvironment(ctx, umVault, File(ctx.noBackupFilesDir, "um_backups"),
            { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid?.takeIf { it.isNotBlank() } }, BuildConfig.VERSION_NAME)
        val crypto = PortableCrypto()
        val restore = LocalRestoreEngine(dbs, inspector, backups)
        val portable = PortableBackupEngine(dbs, backups, env, crypto, File(root, "portable"))
        val portableRestore = PortableRestoreEngine(dbs, backups, restore, env, File(root, "restore_safety"))
        return LocalDatabaseCenter(
            dbs, inspector, DbCenterGuard(), ActivityLog(File(root, "activity.jsonl")), cleanup, analyzer, backups,
            restore, ExportEngine(dbs, inspector), OptimizeEngine(dbs, inspector),
            File(ctx.cacheDir, "exports/dbcenter"), LocalBackupPolicyStore(ctx.getSharedPreferences("db_center_policy", Context.MODE_PRIVATE)),
            portable, portableRestore, crypto
        )
    }
}
