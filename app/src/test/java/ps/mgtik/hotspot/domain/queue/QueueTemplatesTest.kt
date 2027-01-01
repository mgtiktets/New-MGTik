package ps.mgtik.hotspot.domain.queue

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueTemplatesTest {
    @Test fun pcqSharesTotalByUsers() {
        val plan = QueueTemplates.build(QueueTemplates.Answers(QueueTemplates.Method.PCQ, "g", target = "10.0.0.0/24", up = "20M", down = "100M", users = 50))
        assertEquals(listOf("400k", "2000k"), plan.take(2).map { it.attrs["pcq-rate"] })
    }
}
