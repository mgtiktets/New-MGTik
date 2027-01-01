package ps.mgtik.hotspot.ops.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.BuildConfig
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsRecorder
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.diagnostics.CrashFile
import ps.mgtik.hotspot.ops.diagnostics.ExitImportPlanner
import ps.mgtik.hotspot.ops.diagnostics.ExitRecord
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * عند الإقلاع: (1) يستورد ملفات الانهيار التي التقطها [CrashCapture]، (2) يقرأ أسباب خروج العملية من النظام (API 30+)،
 * (3) يسجّل "سبب مجهول" إن كان الإغلاق السابق غير نظيف بلا أي تفسير. لا يرمي أبداً.
 * على API < 30 لا يوجد سجل خروج من النظام: ANR وقتل النظام لا يمكن معرفتهما، وتظهر الواجهة ذلك صراحة.
 */
@Singleton
class OpsCrashImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recorder: OpsRecorder
) {
    private val prefs by lazy { context.getSharedPreferences("mgtik_ops_import", Context.MODE_PRIVATE) }

    suspend fun importAll(previousWasUnclean: Boolean): Unit = withContext(Dispatchers.IO) {
        try {
            val captured = importCrashFiles()
            val plan = ExitImportPlanner.plan(
                records = readExitRecords(), lastProcessedMs = prefs.getLong(KEY_LAST_EXIT, 0L), capturedCrashMs = captured,
                previousWasUnclean = previousWasUnclean, apiLevel = Build.VERSION.SDK_INT, nowMs = System.currentTimeMillis(), appVersion = BuildConfig.VERSION_NAME
            )
            plan.events.forEach(recorder::record)
            recorder.flush()
            prefs.edit().putLong(KEY_LAST_EXIT, plan.newLastProcessedMs).apply()
        } catch (_: Throwable) { /* الاستيراد لا يجوز أن يعطّل الإقلاع */ }
    }

    /** يرجع طابع آخر انهيار مستورد (أو null). الملفات لا تُحذف إلا بعد التأكد من كتابة الأحداث في القاعدة. */
    private suspend fun importCrashFiles(): Long? {
        val dir = File(context.filesDir, CrashFile.DIR)
        val files = dir.listFiles { f -> CrashFile.isCrashFile(f.name) }?.sortedBy { it.name }.orEmpty()
        if (files.isEmpty()) return null
        var last: Long? = null
        for (f in files.takeLast(CrashFile.MAX_PENDING)) {
            val rec = runCatching { CrashFile.decode(f.readText()) }.getOrNull()
            if (rec == null) {
                recorder.record(OpsEvent(
                    timestampMs = System.currentTimeMillis(), source = OpsSource.APP, kind = OpsKind.EVENT, severity = OpsSeverity.WARN, status = OpsStatus.FAILED,
                    operation = "crash-file-unreadable", module = "app-lifecycle", errorCode = "CRASH_FILE_CORRUPT", errorMessage = f.name, appVersion = BuildConfig.VERSION_NAME
                ))
            } else {
                recorder.record(CrashFile.toEvent(rec))
                last = maxOf(last ?: 0L, rec.timestampMs)
            }
        }
        recorder.flush()
        files.forEach { runCatching { it.delete() } }
        dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { runCatching { it.delete() } }
        return last
    }

    private fun readExitRecords(): List<ExitRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return emptyList()
        val infos = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXIT_RECORDS) }.getOrNull().orEmpty()
        return infos.map { i ->
            ExitRecord(
                reason = i.reason, status = i.status, importance = i.importance, timestampMs = i.timestamp, description = i.description,
                pssKb = i.pss, rssKb = i.rss, trace = if (i.reason == ApplicationExitInfo.REASON_ANR) readTrace(i) else null
            )
        }
    }

    private fun readTrace(i: ApplicationExitInfo): String? = runCatching {
        i.traceInputStream?.bufferedReader()?.use { r ->
            val buf = CharArray(MAX_TRACE_CHARS); val n = r.read(buf); if (n > 0) String(buf, 0, n) else null
        }
    }.getOrNull()

    private companion object { const val KEY_LAST_EXIT = "last_exit_ts"; const val MAX_EXIT_RECORDS = 20; const val MAX_TRACE_CHARS = 32 * 1024 }
}
