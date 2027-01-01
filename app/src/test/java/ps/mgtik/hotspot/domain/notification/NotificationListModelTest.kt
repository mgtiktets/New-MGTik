package ps.mgtik.hotspot.domain.notification

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.model.MgtikNotification
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import java.util.Calendar
import java.util.TimeZone

class NotificationListModelTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(day: Int, hour: Int): Long = Calendar.getInstance(utc).apply {
        clear(); set(2026, Calendar.DECEMBER, day, hour, 0, 0)
    }.timeInMillis
    private val now = at(8, 15)

    private fun n(id: String, level: NotificationLevel = NotificationLevel.INFO, src: NotificationSource = NotificationSource.APP,
                  ts: Long = now, read: Boolean = false) =
        MgtikNotification(id = id, level = level, source = src, timestamp = ts, isRead = read)

    @Test fun errorsFilterIncludesCritical() {
        val list = listOf(n("e", NotificationLevel.ERROR), n("c", NotificationLevel.CRITICAL), n("w", NotificationLevel.WARNING))
        assertEquals(listOf("e", "c"), NotificationListModel.filter(list, LevelFilter.ERRORS, null).map { it.id })
    }

    @Test fun allFilterKeepsEverythingAndSourceNarrows() {
        val list = listOf(n("a", src = NotificationSource.BACKUP), n("b", src = NotificationSource.CLEANUP))
        assertEquals(2, NotificationListModel.filter(list, LevelFilter.ALL, null).size)
        assertEquals(listOf("a"), NotificationListModel.filter(list, LevelFilter.ALL, NotificationSource.BACKUP).map { it.id })
    }

    @Test fun levelAndSourceFiltersCombine() {
        val list = listOf(n("a", NotificationLevel.ERROR, NotificationSource.BACKUP), n("b", NotificationLevel.SUCCESS, NotificationSource.BACKUP))
        assertEquals(listOf("b"), NotificationListModel.filter(list, LevelFilter.SUCCESS, NotificationSource.BACKUP).map { it.id })
    }

    @Test fun presentSourcesOnlyListsExistingOnesInStableOrder() {
        val list = listOf(n("a", src = NotificationSource.CLEANUP), n("b", src = NotificationSource.APP), n("c", src = NotificationSource.CLEANUP))
        assertEquals(listOf(NotificationSource.APP, NotificationSource.CLEANUP), NotificationListModel.presentSources(list))
    }

    @Test fun groupsByCalendarDay() {
        assertEquals(TimeGroup.TODAY, NotificationListModel.groupOf(at(8, 0), now, utc))
        assertEquals(TimeGroup.YESTERDAY, NotificationListModel.groupOf(at(7, 23), now, utc))
        assertEquals(TimeGroup.OLDER, NotificationListModel.groupOf(at(6, 23), now, utc))
    }

    @Test fun groupOrderIsTodayYesterdayOlderAndEmptyOnesAreDropped() {
        val list = listOf(n("old", ts = at(1, 10)), n("today", ts = at(8, 9)))
        val g = NotificationListModel.group(list, now, utc)
        assertEquals(listOf(TimeGroup.TODAY, TimeGroup.OLDER), g.map { it.first })
        assertEquals(listOf("today"), g[0].second.map { it.id })
    }

    @Test fun clearableReadKeepsUnreadAndCritical() {
        val list = listOf(
            n("r", read = true), n("u", read = false),
            n("rc", NotificationLevel.CRITICAL, read = true)
        )
        assertEquals(listOf("r"), NotificationListModel.clearableRead(list).map { it.id })
    }
}
