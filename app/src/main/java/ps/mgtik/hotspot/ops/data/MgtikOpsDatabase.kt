package ps.mgtik.hotspot.ops.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * قاعدة مركز العمليات (mgtik_ops.db): أحداث التشخيص + سجل/مقتطفات Terminal + المشكلات المجمَّعة. منفصلة عن [ps.mgtik.hotspot.data.local.db.MgtikDatabase]
 * (كاش) وعن [ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase] (بيانات الأعمال): حمل كتابة مرتفع وسياسة احتفاظ خاصة (OpsLogAdmin).
 * المشروع غير منشور ⇒ **لا ترحيلات**: في نسخ DEBUG يُعاد إنشاؤها عند تغيّر المخطط، وفي RELEASE يُمنع المسح الصامت (أي تغيير مخطط
 * بعد أول إصدار يتطلب رفع الإصدار + Migration صريحة + ملف مخطط في app/schemas).
 */
@Database(
    entities = [
        OpsEventEntity::class, TerminalHistoryEntity::class, TerminalSnippetEntity::class, TerminalScheduleEntity::class,
        IssueEntity::class, IssueVersionEntity::class, IssueTimelineEntity::class
    ],
    version = 4, exportSchema = true
)
abstract class MgtikOpsDatabase : RoomDatabase() {
    abstract fun opsEventDao(): OpsEventDao
    abstract fun writeEvidenceDao(): ps.mgtik.hotspot.data.governance.WriteEvidenceDao
    abstract fun terminalDao(): TerminalDao
    abstract fun terminalScheduleDao(): TerminalScheduleDao
    abstract fun opsIssueDao(): OpsIssueDao

    companion object {
        const val DATABASE_NAME = "mgtik_ops.db"
        fun create(context: Context): MgtikOpsDatabase =
            Room.databaseBuilder(context.applicationContext, MgtikOpsDatabase::class.java, DATABASE_NAME)
                .apply { if (ps.mgtik.hotspot.BuildConfig.DEBUG) fallbackToDestructiveMigration() }
                .build()
    }
}
