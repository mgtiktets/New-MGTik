package ps.mgtik.hotspot.domain.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.MgtikNotification

/** المرحلة 1: S20 يعرض Room + Firestore مدموجَين بالمعرّف دون تكرار ولا ضياع حالة القراءة. */
class NotificationMergeTest {

    private fun n(id: String, ts: Long, read: Boolean = false, repeat: Int = 1, title: String = id) =
        MgtikNotification(id = id, title = title, timestamp = ts, isRead = read, repeatCount = repeat)

    @Test fun unionSortedNewestFirst() {
        val out = NotificationMerge.merge(listOf(n("a", 10), n("c", 30)), listOf(n("b", 20)))
        assertEquals(listOf("c", "b", "a"), out.map { it.id })
    }

    @Test fun sameIdAppearsOnce_newerCloudFieldsWin() {
        val out = NotificationMerge.merge(listOf(n("a", 10, title = "old")), listOf(n("a", 20, title = "new")))
        assertEquals(1, out.size)
        assertEquals("new", out[0].title)
    }

    @Test fun readInEitherSourceStaysRead() {
        val out = NotificationMerge.merge(listOf(n("a", 10, read = true)), listOf(n("a", 10, read = false)))
        assertTrue(out[0].isRead)
        val out2 = NotificationMerge.merge(listOf(n("a", 10, read = false)), listOf(n("a", 10, read = true)))
        assertTrue(out2[0].isRead)
    }

    @Test fun newerRepeatedOccurrenceIsUnreadEvenIfOlderCopyWasRead() {
        val local = n("a", 200, read = false, repeat = 2)
        val cloud = n("a", 100, read = true, repeat = 1)
        val out = NotificationMerge.merge(listOf(local), listOf(cloud))
        assertEquals(2, out[0].repeatCount)
        assertFalse(out[0].isRead)
    }

    @Test fun localOnlyEventsSurviveWithoutCloud() {
        val out = NotificationMerge.merge(listOf(n("a", 1)), emptyList())
        assertEquals(listOf("a"), out.map { it.id })
    }

    @Test fun limitKeepsNewest() {
        val local = (1..10).map { n("x$it", it.toLong()) }
        val out = NotificationMerge.merge(local, emptyList(), limit = 3)
        assertEquals(listOf("x10", "x9", "x8"), out.map { it.id })
    }

    @Test fun equalTimestampsOrderedByIdForStability() {
        val out = NotificationMerge.merge(listOf(n("b", 5), n("a", 5)), emptyList())
        assertEquals(listOf("a", "b"), out.map { it.id })
    }
}
