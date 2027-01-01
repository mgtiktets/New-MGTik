package ps.mgtik.hotspot.ops.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.domain.repository.IAuthRepository
import ps.mgtik.hotspot.ops.core.JobRun
import ps.mgtik.hotspot.ops.core.OpsJob

/**
 * عامل دوري (15 دقيقة) يشغّل أوامر القراءة المجدولة المستحقة، ويظهر في لوحة المهام. فشل جدول (أمر مرفوض أو بوابة @expect)
 * يُسجَّل فشلاً للمهمة فيتحول إلى مشكلة ويدخل «يحتاج تدخّلك» والتنبيه الاستباقي؛ غياب الراوتر تخطٍّ لا فشل.
 */
@HiltWorker
class TerminalScheduleWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val runner: TerminalScheduleRunner,
    private val auth: IAuthRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = tracked(OpsJob.TERMINAL_SCHEDULE) { runJob() }

    private suspend fun JobRun.runJob(): Result {
        if (auth.getCurrentUser() == null) { skip("no cloud session"); return Result.success() }
        val s = try {
            runner.runDue()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
            return if (runAttemptCount >= MAX_ATTEMPTS) Result.failure() else Result.retry()
        }
        when {
            s.due == 0 -> skip("nothing due")
            s.failed > 0 -> failWith("SCHEDULE_FAILED", s.firstFailure)
            s.unreachable == s.due -> skip("router unreachable")
            else -> note("ran=${s.ran}")
        }
        return Result.success()
    }

    private companion object { const val MAX_ATTEMPTS = 3 }
}
