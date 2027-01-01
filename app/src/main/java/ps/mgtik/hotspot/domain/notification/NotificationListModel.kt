package ps.mgtik.hotspot.domain.notification

import ps.mgtik.hotspot.domain.model.MgtikNotification
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import java.util.Calendar
import java.util.TimeZone

/** مرشّح المستوى في S20: «أخطاء» تضمّ ERROR وCRITICAL معاً (الحرجة خطأ أشدّ، لا يجوز أن تختفي من مرشّح الأخطاء). */
enum class LevelFilter(val levels: Set<NotificationLevel>?) {
    ALL(null),
    ERRORS(setOf(NotificationLevel.ERROR, NotificationLevel.CRITICAL)),
    WARNINGS(setOf(NotificationLevel.WARNING)),
    SUCCESS(setOf(NotificationLevel.SUCCESS)),
    INFO(setOf(NotificationLevel.INFO))
}

enum class TimeGroup { TODAY, YESTERDAY, OLDER }

/** منطق قائمة S20 النقي: ترشيح، تجميع زمني، وانتقاء ما يُمسح. */
object NotificationListModel {

    fun filter(list: List<MgtikNotification>, level: LevelFilter, source: NotificationSource?): List<MgtikNotification> =
        list.filter { n ->
            (level.levels == null || n.level in level.levels) && (source == null || n.source == source)
        }

    /** المصادر الموجودة فعلاً في القائمة (لعرض شرائح المصدر ذات الصلة فقط)، بترتيب ثابت. */
    fun presentSources(list: List<MgtikNotification>): List<NotificationSource> {
        val present = list.map { it.source }.toSet()
        return NotificationSource.values().filter { it in present }
    }

    fun groupOf(timestamp: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): TimeGroup {
        val todayStart = startOfDay(now, zone, 0)
        val yesterdayStart = startOfDay(now, zone, -1)
        return when {
            timestamp >= todayStart -> TimeGroup.TODAY
            timestamp >= yesterdayStart -> TimeGroup.YESTERDAY
            else -> TimeGroup.OLDER
        }
    }

    /** مجموعات بالترتيب اليوم/أمس/أقدم، تُحذف الفارغة؛ داخل المجموعة يُحفظ ترتيب الإدخال. */
    fun group(list: List<MgtikNotification>, now: Long, zone: TimeZone = TimeZone.getDefault()): List<Pair<TimeGroup, List<MgtikNotification>>> {
        val by = list.groupBy { groupOf(it.timestamp, now, zone) }
        return TimeGroup.values().mapNotNull { g -> by[g]?.let { g to it } }
    }

    /** «مسح المقروء فقط»: المقروءة غير الحرجة. الحرجة تبقى حتى لو قُرئت (حذفها بيد المستخدم صراحة). */
    fun clearableRead(list: List<MgtikNotification>): List<MgtikNotification> =
        list.filter { it.isRead && !it.level.isCritical }

    private fun startOfDay(now: Long, zone: TimeZone, dayOffset: Int): Long =
        Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, dayOffset)
        }.timeInMillis
}
