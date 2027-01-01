package ps.mgtik.hotspot.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import ps.mgtik.hotspot.ops.core.OpsEventSink
import ps.mgtik.hotspot.ops.core.OpsRecorder
import ps.mgtik.hotspot.ops.data.MgtikOpsDatabase
import androidx.room.withTransaction
import ps.mgtik.hotspot.ops.data.OpsEventDao
import ps.mgtik.hotspot.ops.data.OpsLogAdmin
import ps.mgtik.hotspot.ops.data.OpsIssueDao
import ps.mgtik.hotspot.ops.data.RoomIssueStore
import ps.mgtik.hotspot.ops.data.TxRunner
import ps.mgtik.hotspot.ops.data.RoomOpsEventSink
import ps.mgtik.hotspot.ops.data.RoomTerminalStore
import ps.mgtik.hotspot.ops.data.TerminalDao
import ps.mgtik.hotspot.ops.terminal.TerminalStore
import javax.inject.Singleton

/** مركز العمليات: قاعدة مستقلة + مسجّل أحداث + تخزين Terminal. */
@Module
@InstallIn(SingletonComponent::class)
object OpsModule {

    @Provides @Singleton
    fun provideOpsDatabase(@ApplicationContext context: Context): MgtikOpsDatabase = MgtikOpsDatabase.create(context)

    @Provides fun provideOpsEventDao(db: MgtikOpsDatabase): OpsEventDao = db.opsEventDao()
    @Provides fun provideTerminalDao(db: MgtikOpsDatabase): TerminalDao = db.terminalDao()
    @Provides fun provideTerminalScheduleDao(db: MgtikOpsDatabase): ps.mgtik.hotspot.ops.data.TerminalScheduleDao = db.terminalScheduleDao()

    @Provides fun provideOpsIssueDao(db: MgtikOpsDatabase): OpsIssueDao = db.opsIssueDao()

    @Provides @Singleton
    fun provideTxRunner(db: MgtikOpsDatabase): TxRunner = object : TxRunner {
        override suspend fun <T> run(block: suspend () -> T): T = db.withTransaction { block() }
    }

    @Provides @Singleton
    fun provideIssueStore(issueDao: OpsIssueDao, eventDao: OpsEventDao, tx: TxRunner): RoomIssueStore = RoomIssueStore(issueDao, eventDao, tx)

    @Provides @Singleton
    fun provideOpsEventSink(dao: OpsEventDao, issues: RoomIssueStore, tx: TxRunner): OpsEventSink = RoomOpsEventSink(dao, issues, tx)

    @Provides @Singleton
    fun provideOpsLogAdmin(events: OpsEventDao, issues: OpsIssueDao, sink: OpsEventSink, tx: TxRunner): OpsLogAdmin = OpsLogAdmin(events, issues, sink, tx)

    /** نطاق التسجيل مستقل بـ SupervisorJob ويعمل على IO: لا يتأثر بإلغاء أي شاشة ولا يحجب الواجهة. */
    @Provides @Singleton
    fun provideOpsRecorder(sink: OpsEventSink): OpsRecorder =
        OpsRecorder(sink, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    @Provides @Singleton
    fun provideTerminalStore(dao: TerminalDao): TerminalStore = RoomTerminalStore(dao)

    @Provides
    @Singleton
    fun provideScheduleStore(dao: ps.mgtik.hotspot.ops.data.TerminalScheduleDao): ps.mgtik.hotspot.ops.terminal.ScheduleStore = ps.mgtik.hotspot.ops.data.RoomScheduleStore(dao)
}
