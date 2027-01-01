package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.governance.config.*

class ConfigEngineTest {
    private val normalizer = ConfigNormalizer { "h${it.hashCode()}" }

    private fun snapshot(id: SectionId, vararg rows: Map<String, String>, status: SectionStatus = SectionStatus.CAPTURED, version: String = "6.49.23") =
        ConfigSnapshot("SN1", version, 0, CaptureReason.MANUAL, setOf(id),
            mapOf(id to ConfigSection(id, status, normalizer.normalize(id, rows.toList()))))

    private fun diff(a: ConfigSnapshot, b: ConfigSnapshot) = ConfigDiffEngine.diff(a, b).sections.single()

    private val eth1 = mapOf(".id" to "*1", "name" to "ether1", "disabled" to "false", "rx-byte" to "10")
    private val eth2 = mapOf(".id" to "*2", "name" to "ether2", "disabled" to "false")

    @Test fun orderIdsCountersAndBooleanSpellingAreNotChanges() {
        val d = diff(snapshot(SectionId.INTERFACES, eth1, eth2),
            snapshot(SectionId.INTERFACES, eth2 + (".id" to "*9"), eth1 + ("rx-byte" to "999") + ("disabled" to "no")))
        assertTrue(d.changes.isEmpty())
        assertEquals(2, d.unchanged)
    }

    @Test fun detectsAddRemoveModify() {
        val d = diff(snapshot(SectionId.INTERFACES, eth1, eth2),
            snapshot(SectionId.INTERFACES, eth1 + ("disabled" to "true"), mapOf("name" to "ether3")))
        assertEquals(listOf(ChangeType.MODIFIED, ChangeType.REMOVED, ChangeType.ADDED), d.changes.map { it.type })
        assertEquals(FieldChange("disabled", "false", "true"), d.changes[0].fields.single())
    }

    @Test fun failedSectionIsIncompleteNotRemoved() {
        val d = diff(snapshot(SectionId.INTERFACES, eth1), snapshot(SectionId.INTERFACES, status = SectionStatus.FAILED))
        assertNotNull(d.incompleteReason)
        assertTrue(d.changes.isEmpty())
        assertEquals(Completeness.PARTIAL, snapshot(SectionId.INTERFACES, status = SectionStatus.FAILED).completeness)
    }

    @Test fun movedRuleIsOnePositionChange() {
        val a = mapOf("chain" to "input", "action" to "accept", "comment" to "a")
        val b = mapOf("chain" to "input", "action" to "drop", "comment" to "b")
        val c = mapOf("chain" to "input", "action" to "log", "comment" to "c")
        val d = diff(snapshot(SectionId.FIREWALL_FILTER, a, b, c), snapshot(SectionId.FIREWALL_FILTER, c, a, b))
        assertEquals(1, d.changes.size)
        assertEquals(ConfigDiffEngine.FIELD_POSITION, d.changes.single().fields.single().field)
    }

    @Test fun duplicateKeysAreUnknown() {
        val x = mapOf("topics" to "info", "action" to "memory", "prefix" to "1")
        val d = diff(snapshot(SectionId.LOGGING, x, x + ("prefix" to "2")), snapshot(SectionId.LOGGING, x, x + ("prefix" to "3")))
        assertTrue(d.changes.isNotEmpty())
        assertTrue(d.changes.all { it.type == ChangeType.UNKNOWN })
    }

    @Test fun secretsAreNeverStoredButChangesAreSeen() {
        val a = snapshot(SectionId.PPP_SECRETS, mapOf("name" to "u", "password" to "first-pass"))
        val b = snapshot(SectionId.PPP_SECRETS, mapOf("name" to "u", "password" to "second-pass"))
        assertFalse(a.sections.values.single().items.toString().contains("first-pass"))
        assertEquals("password", diff(a, b).changes.single().fields.single().field)
    }

    @Test fun majorVersionDifferenceLowersConfidence() {
        val d = diff(snapshot(SectionId.INTERFACES, eth1), snapshot(SectionId.INTERFACES, eth1, eth2, version = "7.16"))
        assertEquals(Confidence.LIKELY, d.changes.single().confidence)
    }
}
