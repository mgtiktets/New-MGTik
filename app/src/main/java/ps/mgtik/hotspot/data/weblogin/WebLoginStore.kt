package ps.mgtik.hotspot.data.weblogin

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ps.mgtik.hotspot.domain.weblogin.WebLoginRules
import ps.mgtik.hotspot.domain.weblogin.WlTimelineEntry
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * التخزين المحلي لنسخ Web Login: ملفات ZIP داخل مجلد التطبيق الخاص (`files/weblogin_backups`) + سجل Timeline نصي في المجلد نفسه + مسار
 * مجلد الصفحات على الراوتر (SharedPreferences). لا جدول Room ولا مكتبة جديدة. الكتابة ذرّية (ملف مؤقت ثم إعادة تسمية).
 */
@Singleton
class WebLoginStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val root = File(context.filesDir, "weblogin_backups")
    private val timelineFile = File(root, "timeline.tsv")
    private val prefs = context.getSharedPreferences("weblogin_backup", Context.MODE_PRIVATE)
    private val _timeline = MutableStateFlow(load())
    val timeline: StateFlow<List<WlTimelineEntry>> = _timeline.asStateFlow()

    init { runCatching { sweepTemp() } }   // عملية قُتلت وسط نسخ: لا بقايا مؤقتة

    var routerDir: String
        get() = prefs.getString(KEY_DIR, null) ?: WebLoginRules.DEFAULT_DIR
        set(v) { prefs.edit().putString(KEY_DIR, v).apply() }

    fun freeBytes(): Long { root.mkdirs(); return root.usableSpace }

    /** ملف ZIP بالاسم؛ يرمي IllegalArgumentException لاسم غير بسيط (لا مسارات خارج المجلد). */
    fun zipFile(name: String): File {
        require(WebLoginRules.isSafeZipName(name)) { "unsafe file name" }
        root.mkdirs()
        return File(root, name)
    }

    fun exists(name: String): Boolean = runCatching { zipFile(name).isFile }.getOrDefault(false)

    /** مجلد عمل مؤقت جديد (يُحذف في finally لدى المنفِّذ؛ ويُكنس عند بدء التطبيق إن قُتلت العملية). */
    fun newWorkDir(stamp: Long): File = File(context.cacheDir, "$TEMP_PREFIX$stamp").also { it.deleteRecursively(); it.mkdirs() }

    fun sweepTemp() { context.cacheDir.listFiles()?.filter { it.name.startsWith(TEMP_PREFIX) }?.forEach { it.deleteRecursively() } }

    @Synchronized
    fun append(entry: WlTimelineEntry) { save(WebLoginRules.append(_timeline.value, entry)) }

    /** يحذف الملف وسطر نسخته من Timeline (سجلات الاستعادة التي ذكرته تبقى بالاسم). */
    @Synchronized
    fun deleteCopy(entry: WlTimelineEntry): Boolean {
        val f = runCatching { zipFile(entry.fileName) }.getOrNull()
        if (f != null && f.exists() && !f.delete()) return false
        save(_timeline.value.filter { it.id != entry.id })
        return true
    }

    private fun load(): List<WlTimelineEntry> = runCatching { if (timelineFile.isFile) WebLoginRules.decodeTimeline(timelineFile.readText()) else emptyList() }.getOrDefault(emptyList())

    private fun save(list: List<WlTimelineEntry>) {
        root.mkdirs()
        val tmp = File(root, "timeline.tsv.tmp")
        tmp.writeText(WebLoginRules.encodeTimeline(list))
        if (!tmp.renameTo(timelineFile)) { timelineFile.delete(); if (!tmp.renameTo(timelineFile)) throw java.io.IOException("cannot save timeline") }
        _timeline.value = list
    }

    private companion object { const val KEY_DIR = "router_dir"; const val TEMP_PREFIX = "wl_work_" }
}
