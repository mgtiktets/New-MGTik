package ps.mgtik.hotspot.domain.files

/**
 * مهام ملفات يستطيع RouterOS تنفيذها وحده دون التطبيق. لا حذف ولا استبدال لملفات المستخدم:
 * تنبيه في سجل الراوتر، وتصدير السجل إلى ملف ثابت الاسم يُكتب فوقه كل مرة.
 */
enum class RouterSchedule(val schedulerName: String, val interval: String, val startTime: String) {
    SPACE_ALERT("mgtik-files-space", "1d", "03:00:00"),
    LOG_EXPORT("mgtik-files-log", "1d", "23:50:00");

    fun script(thresholdPercent: Int): String = when (this) {
        SPACE_ALERT -> ":if (([/system resource get free-hdd-space] * 100 / [/system resource get total-hdd-space]) < " +
            "${thresholdPercent.coerceIn(1, 90)}) do={ :log warning \"MGTik: low disk space\" }"
        LOG_EXPORT -> "/log print file=mgtik-log"
    }
}
