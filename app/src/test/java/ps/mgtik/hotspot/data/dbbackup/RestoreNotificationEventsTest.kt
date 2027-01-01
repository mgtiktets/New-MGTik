package ps.mgtik.hotspot.data.dbbackup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import ps.mgtik.hotspot.domain.dbbackup.*

/** المرحلة 5: أحداث الاستعادة تصل لمنفذ الإشعارات: نجاح، فشل عادي، حالة غير مؤكدة (حرج)، وبلا ضجيج لأخطاء المدخلات. */
class RestoreNotificationEventsTest {

    private class Recorder : BackupEventSink {
        val succeeded = ArrayList<String>()
        data class Failure(val name: String, val code: String, val unverified: Boolean)
        val failed = ArrayList<Failure>()
        override suspend fun scheduledFailed(slotKey: String, attempts: Int, code: String) = Unit
        override suspend fun scheduledMissed(slotKey: String) = Unit
        override suspend fun restoreSucceeded(backupName: String) { succeeded += backupName }
        override suspend fun restoreFailed(backupName: String, code: String, detail: String?, unverified: Boolean) {
            failed += Failure(backupName, code, unverified)
        }
    }

    @Before fun tune() {
        DbBackupTuning.pollMs = 1; DbBackupTuning.reconnectPollMs = 1; DbBackupTuning.reconnectAttempts = 5
    }

    private fun restoreWith(e: Env, rec: Recorder) =
        UmRestoreService(e.router, e.transfer, e.vault, e.repo, e.backup, e.guard, e.dbClock, rec)

    @Test fun successfulRestoreEmitsOneSuccessEvent() = runBlocking {
        val e = Env(); val b = (e.backup.create() as CreateResult.Created).record
        val rec = Recorder()
        restoreWith(e, rec).restore(b.id, true)
        assertEquals(listOf(b.name), rec.succeeded)
        assertTrue(rec.failed.isEmpty())
    }

    @Test fun verificationFailureAfterLoadIsReportedAsUnverified() = runBlocking {
        val e = Env(); val b = (e.backup.create() as CreateResult.Created).record
        e.router.wrongDbAfterLoad = true
        val rec = Recorder()
        try { restoreWith(e, rec).restore(b.id, true); error("expected failure") } catch (x: DbBackupException) { assertEquals(DbErr.VERIFY, x.code) }
        assertTrue(rec.succeeded.isEmpty())
        assertEquals(listOf(Recorder.Failure(b.name, DbErr.VERIFY, true)), rec.failed)
    }

    @Test fun inputErrorsDoNotEmitEvents() = runBlocking {
        val e = Env(); val b = (e.backup.create() as CreateResult.Created).record
        val rec = Recorder(); val svc = restoreWith(e, rec)
        try { svc.restore(b.id, false); error("expected failure") } catch (x: DbBackupException) { assertEquals(DbErr.NEEDS_CONFIRM, x.code) }
        try { svc.restore("missing", true); error("expected failure") } catch (x: DbBackupException) { assertEquals(DbErr.NOT_FOUND, x.code) }
        assertTrue(rec.succeeded.isEmpty() && rec.failed.isEmpty())
    }
}
