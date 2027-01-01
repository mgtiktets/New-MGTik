package ps.mgtik.hotspot.ops.android

import android.content.Context
import android.os.Build
import ps.mgtik.hotspot.ops.core.OpsBreadcrumbs
import ps.mgtik.hotspot.ops.core.OpsContext
import ps.mgtik.hotspot.ops.diagnostics.CrashFile
import ps.mgtik.hotspot.ops.diagnostics.CrashRecord
import java.io.File

/**
 * يلتقط الاستثناءات غير الممسوكة إلى ملف محلي بشكل متزامن (java.io فقط: لا Room ولا coroutines في عملية تحتضر)،
 * ثم يسلّم الاستثناء دائماً للمعالج السابق (CrashReporting ثم Crashlytics ثم النظام). فشل الالتقاط لا يمنع الانهيار الطبيعي
 * ولا يولّد انهياراً جديداً. يُستورد الملف إلى قاعدة الأحداث عند الإقلاع التالي ([OpsCrashImporter]).
 */
object CrashCapture {

    @Volatile private var installed = false

    fun install(context: Context, appVersion: String) {
        if (installed) return
        installed = true
        val dir = File(context.applicationContext.filesDir, CrashFile.DIR)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { write(dir, thread, error, appVersion) } catch (_: Throwable) { }
            if (previous != null) previous.uncaughtException(thread, error)
            else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10) }
        }
    }

    private fun write(dir: File, thread: Thread, error: Throwable, appVersion: String) {
        dir.mkdirs()
        val now = System.currentTimeMillis()
        val rt = Runtime.getRuntime()
        val record = CrashRecord(
            timestampMs = now, thread = thread.name, stackTrace = android.util.Log.getStackTraceString(error), appVersion = appVersion,
            screen = OpsContext.screen, usedHeapMb = (rt.totalMemory() - rt.freeMemory()) shr 20, maxHeapMb = rt.maxMemory() shr 20,
            sdkInt = Build.VERSION.SDK_INT, device = "${Build.MANUFACTURER} ${Build.MODEL}".take(80), breadcrumbs = OpsBreadcrumbs.snapshot(30)
        )
        // كتابة إلى ملف مؤقت ثم إعادة تسمية: ملف نصف مكتوب (قتل العملية أثناء الكتابة) لا يظهر باسمه النهائي
        val tmp = File(dir, CrashFile.fileName(now) + ".tmp")
        tmp.writeText(CrashFile.encode(record))
        tmp.renameTo(File(dir, CrashFile.fileName(now)))
    }
}
