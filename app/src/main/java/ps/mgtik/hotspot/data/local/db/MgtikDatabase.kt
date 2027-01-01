package ps.mgtik.hotspot.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import ps.mgtik.hotspot.data.local.dao.*
import ps.mgtik.hotspot.data.local.entity.*

/**
 * MgtikDatabase - قاعدة الكاش المحلية (mgtik_local_cache.db): مرايا قابلة لإعادة البناء من السحابة/الراوتر فقط.
 * المشروع قيد التطوير بلا إصدار منشور ⇒ **لا ترحيلات**: أي تغيير مخطط يرفع الإصدار وتُعاد القاعدة إنشاءً ([fallbackToDestructiveMigration]).
 * البيانات التي لا تُسترجع (دفعات/طابور/قياس/إعلانات) يجري نقلها تباعاً إلى [MgtikCoreDatabase] (انظر DB_DESIGN.md)؛
 * حتى اكتمال النقل ما زالت بعض جداولها هنا، ولذلك لا يُرفع الإصدار بلا داعٍ.
 */
@Database(
    entities = [
        ProfileEntity::class,
        InvoiceEntity::class,
        SubscriptionEntity::class,
        LocalUserEntity::class,
        TemplateEntity::class,
        DiscoveryEntity::class,
        UmBackupEntity::class,
        RouterUserSnapshotEntity::class
    ],
    version = 25,
    exportSchema = true
)
@TypeConverters(DataConverters::class)
abstract class MgtikDatabase : RoomDatabase() {

    abstract fun profileDao(): ProfileDao
    abstract fun invoiceDao(): InvoiceDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun localUserDao(): LocalUserDao
    abstract fun templateDao(): TemplateDao
    abstract fun discoveryDao(): DiscoveryDao
    abstract fun umBackupDao(): UmBackupDao
    abstract fun routerUserSnapshotDao(): RouterUserSnapshotDao

    companion object {
        const val DATABASE_NAME = "mgtik_local_cache.db"

        @Volatile
        private var INSTANCE: MgtikDatabase? = null

        fun getInstance(context: Context): MgtikDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MgtikDatabase::class.java,
                    DATABASE_NAME
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
