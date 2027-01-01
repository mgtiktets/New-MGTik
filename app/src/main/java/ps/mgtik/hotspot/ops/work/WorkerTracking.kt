package ps.mgtik.hotspot.ops.work

import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import ps.mgtik.hotspot.ops.core.JobOutcome
import ps.mgtik.hotspot.ops.core.JobRun
import ps.mgtik.hotspot.ops.core.OpsJob
import ps.mgtik.hotspot.ops.core.OpsJobs

/**
 * يلفّ doWork بتسجيل نتيجة المهمة في OPS. نتيجة WorkManager تُترجم: retry ← RETRY، failure ← FAILED، غير ذلك SUCCESS
 * (ما لم يضبط الجسم تخطياً أو فشلاً فعلياً عبر [JobRun]). لا يغيّر النتيجة ولا الاستثناءات.
 */
suspend fun CoroutineWorker.tracked(job: OpsJob, body: suspend JobRun.() -> ListenableWorker.Result): ListenableWorker.Result =
    OpsJobs.track(job, runAttemptCount, { r ->
        when (r) {
            is ListenableWorker.Result.Retry -> JobOutcome.RETRY
            is ListenableWorker.Result.Failure -> JobOutcome.FAILED
            else -> JobOutcome.SUCCESS
        }
    }, body = body)
