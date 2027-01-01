package ps.mgtik.hotspot.domain.queue

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.queue.QueueDiagnostics.Code

class QueueDiagnosticsTest {
    private fun q(name: String, target: String) = mapOf("name" to name, "target" to target)
    private fun codes(simple: List<Map<String, String>>, filter: List<Map<String, String>> = emptyList()) =
        QueueDiagnostics.analyze(simple, emptyList(), emptyList(), emptyList(), filter).findings.map { it.code }

    @Test fun broadQueueShadowsLaterOne() =
        assertEquals(listOf(Code.SHADOWED), codes(listOf(q("all", "10.0.0.0/24"), q("one", "10.0.0.5/32"))))

    @Test fun specificBeforeBroadIsFine() =
        assertEquals(emptyList<Code>(), codes(listOf(q("one", "10.0.0.5/32"), q("all", "10.0.0.0/24"))))

    @Test fun duplicateAndFastTrack() = assertEquals(
        listOf(Code.DUPLICATE_TARGET, Code.FASTTRACK),
        codes(listOf(q("a", "10.0.0.5/32"), q("b", "10.0.0.5/32")), listOf(mapOf("action" to "fasttrack-connection")))
    )
}
