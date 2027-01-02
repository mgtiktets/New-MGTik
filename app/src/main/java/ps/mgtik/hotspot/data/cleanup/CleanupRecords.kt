package ps.mgtik.hotspot.data.cleanup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.domain.cleanup.CleanupItem
import ps.mgtik.hotspot.domain.cleanup.ItemOutcome
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** سجلات التنظيف وأرشيفه في مساحة التطبيق الخاصة (لا تُرسل إلى السحابة). */
@Singleton
class CleanupRecords @Inject constructor(@ApplicationContext private val context: Context) {
    private val files by lazy { CleanupRecordFiles(context.filesDir) }
    fun startRun(target: String, header: String): String = files.startRun(target, header, System.currentTimeMillis())
    fun appendRun(name: String, results: List<Pair<CleanupItem, ItemOutcome>>) = files.appendRun(name, results)
    fun appendEvent(name: String, event: String, detail: String) = files.appendEvent(name, event, detail, System.currentTimeMillis())
    fun archiveUmUser(user: UmUser, routerHost: String? = null) = files.archiveUmUser(user, routerHost.orEmpty(), System.currentTimeMillis())
    fun archivedUmUsers(): List<UmUserArchiveRecord> = files.readUmUserArchive()
    fun list(): List<String> = files.list()
    fun read(name: String): String = files.read(name)
}

/** سجل أرشيف حساب User Manager؛ لا يحتوي كلمة مرور أو أسرار اعتماد. */
data class UmUserArchiveRecord(
    val archivedAt: String,
    val routerHost: String,
    val routerId: String,
    val username: String,
    val profile: String,
    val disabled: Boolean,
    val comment: String,
    val extras: String
)

internal class CleanupRecordFiles(root: File) {
    private val records = File(root, "cleanup_records")
    private val logs = File(root, "router_log_archive")

    private fun clean(v: String) = v.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(ms))
    private fun dir(): File = records.also { check(it.isDirectory || it.mkdirs()) { "cannot create records directory" } }

    fun startRun(target: String, header: String, now: Long): String {
        val file = File(dir(), "run-$now-$target.tsv")
        file.writeText(stamp(now) + "\t" + clean(header) + "\n", Charsets.UTF_8)
        records.listFiles { f -> f.name.startsWith("run-") }?.sortedByDescending { it.name }?.drop(KEEP_RUNS)?.forEach { it.delete() }
        return file.name
    }

    fun appendRun(name: String, results: List<Pair<CleanupItem, ItemOutcome>>) {
        File(dir(), name).appendText(
            results.joinToString("") { (item, o) -> "${clean(item.label)}\t${o.kind}\t${clean(o.detail)}\n" }, Charsets.UTF_8
        )
    }

    /** Persist audit gaps in the local cleanup run record. */
    fun appendEvent(name: String, event: String, detail: String, now: Long) {
        File(dir(), name).appendText("${stamp(now)}\tAUDIT_WARNING\t${clean(event)}\t${clean(detail)}\n", Charsets.UTF_8)
    }

    /** بلا كلمة المرور: الأرشيف للمرجعة وإعادة الإنشاء اليدوية، لا استرجاع كامل. يُتحقق من الكتابة وإلا يرمي. */
    fun archiveUmUser(u: UmUser, routerHost: String, now: Long) {
        val extras = u.extras.filterKeys { k -> SECRET_KEYS.none { k.contains(it, ignoreCase = true) } }
            .entries.joinToString(";") { "${it.key}=${it.value}" }
        val line = listOf("UM2", stamp(now), routerHost, u.id, u.name, u.packageName.orEmpty(), u.disabled.toString(), u.comment.orEmpty(), extras)
            .joinToString("\t") { clean(it) }
        val file = File(dir(), "um-users-archive.tsv")
        val identity = listOf(routerHost, u.id, u.name, u.packageName.orEmpty(), u.disabled.toString(), u.comment.orEmpty())
        val alreadyArchived = file.takeIf { it.isFile }?.useLines { lines ->
            lines.any { row -> row.split('\t').drop(2).take(6) == identity }
        } ?: false
        if (!alreadyArchived) file.appendText(line + "\n", Charsets.UTF_8)
        check(file.useLines { lines ->
            lines.any { row -> row.split('\t').drop(2).take(6) == identity }
        }) { "archive verification failed" }
    }

    /** قراءة الأرشيف المخصص كاملاً؛ سجلات التشغيل تبقى منفصلة ولا تُخلط مع الحسابات المحذوفة. */
    fun readUmUserArchive(): List<UmUserArchiveRecord> {
        val file = File(dir(), "um-users-archive.tsv")
        if (!file.isFile) return emptyList()
        return file.useLines(Charsets.UTF_8) { lines ->
            lines.mapNotNull { line ->
                val columns = line.split('\t')
                // دعم السجلات القديمة التي لم تكن تحفظ هوية الراوتر.
                when {
                    columns.firstOrNull() == "UM2" && columns.size >= 8 && columns[4].isNotBlank() -> UmUserArchiveRecord(
                        archivedAt = columns[1], routerHost = columns[2], routerId = columns[3],
                        username = columns[4], profile = columns[5],
                        disabled = columns[6].toBooleanStrictOrNull() ?: false,
                        comment = columns[7], extras = columns.getOrNull(8).orEmpty()
                    )
                    columns.size >= 6 && columns[2].isNotBlank() -> UmUserArchiveRecord(
                        archivedAt = columns[0], routerHost = "", routerId = columns[1],
                        username = columns[2], profile = columns[3],
                        disabled = columns[4].toBooleanStrictOrNull() ?: false,
                        comment = columns[5], extras = columns.getOrNull(6).orEmpty()
                    )
                    else -> null
                }
            }.toList()
        }
    }

    fun list(): List<String> = (records.listFiles().orEmpty().toList() + logs.listFiles().orEmpty())
        .sortedByDescending { it.lastModified() }.map { it.name }

    /** آخر [SHOWN_LINES] سطراً؛ الاسم من [list] فقط. */
    fun read(name: String): String {
        val file = listOf(records, logs).map { File(it, File(name).name) }.firstOrNull { it.isFile } ?: return ""
        return file.readLines(Charsets.UTF_8).takeLast(SHOWN_LINES).joinToString("\n")
    }

    private companion object {
        const val KEEP_RUNS = 100
        const val SHOWN_LINES = 500
        val SECRET_KEYS = listOf("password", "secret", "shared")
    }
}
