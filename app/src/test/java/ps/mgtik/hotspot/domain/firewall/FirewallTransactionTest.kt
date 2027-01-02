package ps.mgtik.hotspot.domain.firewall

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class FirewallTransactionTest {
    private val snapshot = mapOf(
        ".id" to "*A",
        "chain" to "input",
        "action" to "drop",
        "comment" to "operator rule",
        "disabled" to "false",
        "bytes" to "120",
        "packets" to "4",
        "dynamic" to "false"
    )

    @Test fun restoreScriptRestoresOnlyWritableFields() {
        val script = FirewallTransaction.restoreEvent("filter", "*A", snapshot, "mgtik-fwtx012345abcdef")
        assertTrue(script.contains("chain=\"input\""))
        assertTrue(script.contains("action=\"drop\""))
        assertTrue(script.contains("comment=\"operator rule\""))
        assertFalse(script.contains("bytes="))
        assertFalse(script.contains("packets="))
        assertFalse(script.contains("dynamic="))
        assertTrue(script.contains("else={ /ip firewall filter add"))
        assertTrue(script.contains("/system scheduler remove"))
    }

    @Test fun quoteEscapesRouterOsStringDelimiters() {
        val quoted = FirewallTransaction.quote("a\"b\\c\$d")
        assertTrue(quoted.startsWith("\""))
        assertTrue(quoted.endsWith("\""))
        assertTrue(quoted.contains("\\\""))
        assertTrue(quoted.contains("\\\\"))
        assertTrue(quoted.contains("\\\$"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedTable() {
        FirewallTransaction.restoreEvent("address-list", "*A", snapshot, "mgtik-fwtx012345abcdef")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUntrustedRouterId() {
        FirewallTransaction.restoreEvent("filter", "*A; /system reboot", snapshot, "mgtik-fwtx012345abcdef")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUntrustedSchedulerName() {
        FirewallTransaction.restoreEvent("filter", "*A", snapshot, "mgtik-fwtxbad")
    }
}
