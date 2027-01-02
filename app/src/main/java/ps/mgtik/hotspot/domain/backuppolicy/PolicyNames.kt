package ps.mgtik.hotspot.domain.backuppolicy

import ps.mgtik.hotspot.domain.routerbackup.RouterBackupRules
import java.time.LocalDateTime
import java.time.ZoneId

/** تسمية ملفات السياسات وقراءة وقت إنشائها من الاسم نفسه (مستقلة عن ساعة الراوتر وعن تاريخ تعديل مزوّد الملفات). */
object PolicyNames {
    /** بادئة النسخ اليدوية السريعة (بلا سياسة): لا يمسّها الاحتفاظ التلقائي. */
    const val MANUAL_PREFIX = "man-"
    private val stamp = Regex("(\\d{8})-(\\d{6})")

    /** بادئة ملفات تنشئها [policyId] أو يدوية سريعة عند null. */
    fun prefix(policyId: String?): String = if (policyId == null) MANUAL_PREFIX else PolicyMath.filePrefix(policyId)

    /** اسم أساسي (بلا امتداد) لملف راوتر: `<بادئة><tag>-<host>-<yyyyMMdd>-<HHmmss>` ≤ 48 حرفاً. */
    fun routerBase(policyId: String?, kind: BackupKind, host: String, at: LocalDateTime): String {
        val h = host.replace('.', '-').filter { it.isLetterOrDigit() || it == '-' }.take(15).trim('-').ifEmpty { "router" }
        return RouterBackupRules.sanitize("%s%s-%s-%04d%02d%02d-%02d%02d%02d".format(java.util.Locale.US, prefix(policyId), kind.tag, h, at.year, at.monthValue, at.dayOfMonth, at.hour, at.minute, at.second))
    }

    /** اسم ملف UM المصدَّر إلى المجلد المحلي: بادئة + اسم السجل + ‎.umb. */
    fun umLocalFile(policyId: String?, recordName: String): String = prefix(policyId) + recordName + ".umb"

    /** هل [fileName] (بلا مجلد) ملف نوع [kind] أنشأته سياسة [policyId] (أو يدوي سريع عند null)؟ */
    fun owns(policyId: String?, kind: BackupKind, fileName: String): Boolean {
        val n = fileName.substringAfterLast('/')
        if (!n.endsWith("." + kind.extension, ignoreCase = true)) return false
        val pre = prefix(policyId)
        return if (kind == BackupKind.UM_DATABASE) n.startsWith(pre, ignoreCase = true)
        else n.startsWith(pre + kind.tag + "-", ignoreCase = true)
    }

    /** آخر طابع yyyyMMdd-HHmmss في الاسم بتوقيت [zone]؛ null إن لم يوجد/غير صالح. */
    fun parseStamp(fileName: String, zone: ZoneId): Long? {
        val m = stamp.findAll(fileName).lastOrNull() ?: return null
        val d = m.groupValues[1]; val t = m.groupValues[2]
        return try {
            LocalDateTime.of(d.substring(0, 4).toInt(), d.substring(4, 6).toInt(), d.substring(6, 8).toInt(), t.substring(0, 2).toInt(), t.substring(2, 4).toInt(), t.substring(4, 6).toInt())
                .atZone(zone).toInstant().toEpochMilli()
        } catch (e: java.time.DateTimeException) { null }
    }

    /** اسم ملف محلي لا يطابق (بلا حساسية أحرف) أي اسم موجود؛ يضيف -2 ثم -3… قبل الامتداد. */
    fun uniqueLocal(name: String, taken: Collection<String>): String {
        val lower = taken.mapTo(HashSet()) { it.lowercase() }
        if (name.lowercase() !in lower) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 2
        while ("$stem-$i$ext".lowercase() in lower) i++
        return "$stem-$i$ext"
    }
}
