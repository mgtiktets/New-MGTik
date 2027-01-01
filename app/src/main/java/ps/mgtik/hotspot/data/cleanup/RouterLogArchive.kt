package ps.mgtik.hotspot.data.cleanup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.domain.cleanup.RouterLogRow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** نسخة محلية من سجل الراوتر قبل مسحه، في مساحة التطبيق الخاصة. يُحتفظ بآخر [KEEP] ملفاً. */
@Singleton
class RouterLogArchive @Inject constructor(@ApplicationContext private val context: Context) {
    fun save(rows: List<RouterLogRow>): String = RouterLogArchiveFiles.save(File(context.filesDir, "router_log_archive"), rows, System.currentTimeMillis())
}

internal object RouterLogArchiveFiles {
    private const val KEEP = 20

    /** يكتب ثم يعيد القراءة ويقارن؛ أي فشل يرمي فيُلغى المسح. */
    fun save(dir: File, rows: List<RouterLogRow>, nowMillis: Long): String {
        check(dir.isDirectory || dir.mkdirs()) { "cannot create log archive directory" }
        val text = rows.joinToString("\n") { "${it.timeRaw}\t${it.topics}\t${it.message.replace('\n', ' ')}" }
        val file = File(dir, "router-log-$nowMillis.tsv")
        file.writeText(text, Charsets.UTF_8)
        check(file.readText(Charsets.UTF_8) == text) { "log archive verification failed" }
        dir.listFiles()?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        return file.name
    }
}
