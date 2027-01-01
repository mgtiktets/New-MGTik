package ps.mgtik.hotspot.core.stability

import android.content.Context
import com.google.firebase.crashlytics.FirebaseCrashlytics
import java.io.File

/**
 * تقارير الأعطال (Crashlytics) دون تعطيل المعالج الافتراضي للنظام.
 * Crashlytics يثبّت معالجه عند تهيئته (قبل Application.onCreate)، ونحن نلفّه بمعالج يضيف سياقاً غير حساس
 * ثم يسلّم الاستثناء دائماً للمعالج السابق (Crashlytics ثم النظام): لا يُبتلع أي استثناء ولا يُمنع إغلاق العملية.
 */
object CrashReporting {

    @Volatile private var installed = false

    private const val REPORT_FILE = "last_crash.txt"
    private const val MAX_REPORT_CHARS = 8_000

    /** آخر انهيار محفوظ محلياً (للعرض في التطبيق عند الفتح التالي)؛ null إن لم يوجد. */
    fun pendingReport(context: Context): String? =
        try { File(context.filesDir, REPORT_FILE).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() } } catch (_: Throwable) { null }

    fun clearReport(context: Context) { try { File(context.filesDir, REPORT_FILE).delete() } catch (_: Throwable) { } }

    fun install(context: Context? = null) {
        if (installed) return
        installed = true
        val reportFile = context?.let { File(it.applicationContext.filesDir, REPORT_FILE) }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                // نسخة محلية كاملة من الـ stack ليراها صاحب الجهاز عند الفتح التالي (لا تُرسل لأي جهة)
                reportFile?.writeText((thread.name + "\n" + android.util.Log.getStackTraceString(error)).take(MAX_REPORT_CHARS))
            } catch (_: Throwable) { }
            try {
                // اسم الخيط ونوع الاستثناء فقط: لا رسائل الاستثناء (قد تحمل بيانات مستخدم أو كلمات مرور)
                FirebaseCrashlytics.getInstance().apply {
                    setCustomKey("crash_thread", thread.name)
                    log("uncaught:" + error.javaClass.name)
                }
            } catch (_: Throwable) {
                // فشل التقرير لا يجوز أن يمنع تسليم الاستثناء للنظام
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(10)
            }
        }
    }

    /** سياق غير حساس يُرفق بأي بلاغ لاحق. */
    fun setKey(key: String, value: String) {
        try { FirebaseCrashlytics.getInstance().setCustomKey(key, value) } catch (_: Throwable) { }
    }

    fun log(message: String) {
        try { FirebaseCrashlytics.getInstance().log(message) } catch (_: Throwable) { }
    }

    /** للاختبار في نسخة Debug فقط: انهيار متعمَّد ليظهر في لوحة Crashlytics. */
    fun testCrash(): Nothing = throw RuntimeException("MGTik test crash (debug only)")
}
