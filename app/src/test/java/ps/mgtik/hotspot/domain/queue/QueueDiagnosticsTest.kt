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

    @Test fun disabledQueuesAreCountedSeparatelyFromActiveStaticAndDynamic() {
        val report = QueueDiagnostics.analyze(
            simple = listOf(
                q("active", "10.0.0.1/32"),
                q("dynamic", "10.0.0.2/32") + ("dynamic" to "true"),
                q("disabled-static", "10.0.0.3/32") + ("disabled" to "true"),
                q("disabled-dynamic", "10.0.0.4/32") + mapOf("dynamic" to "true", "disabled" to "true")
            ),
            tree = listOf(mapOf("name" to "disabled-tree", "disabled" to "true")),
            types = emptyList(), mangle = emptyList(), filter = emptyList()
        )
        assertEquals(1, report.static)
        assertEquals(1, report.dynamic)
        assertEquals(3, report.disabled)
    }

    @Test fun trimsCommaSeparatedTargetsAndNormalizesFlags() {
        val report = QueueDiagnostics.analyze(
            simple = listOf(
                mapOf("name" to "broad", "target" to "10.0.0.0/24"),
                mapOf("name" to "specific", "target" to " 10.0.0.8/32 ", "disabled" to "no"),
                mapOf("name" to "off", "target" to "10.0.0.9/32", "disabled" to " YES ")
            ),
            tree = emptyList(), types = emptyList(), mangle = emptyList(), filter = emptyList()
        )
        assertEquals(1, report.disabled)
        assertEquals(1, report.static)
        assertEquals(listOf(Code.SHADOWED), report.findings.map { it.code })
    }

    @Test fun duplicateAndFastTrack() = assertEquals(
        listOf(Code.DUPLICATE_TARGET, Code.FASTTRACK),
        codes(listOf(q("a", "10.0.0.5/32"), q("b", "10.0.0.5/32")), listOf(mapOf("action" to "fasttrack-connection")))
    )
}
