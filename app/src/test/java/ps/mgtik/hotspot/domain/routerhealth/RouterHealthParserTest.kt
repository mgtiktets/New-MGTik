package ps.mgtik.hotspot.domain.routerhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterHealthParserTest {
    @Test fun resources_parse_real_values_and_reject_nonsense() {
        val r = RouterHealthParser.resources(mapOf(
            "cpu-load" to "7", "cpu-count" to "4", "total-memory" to "268435456", "free-memory" to "134217728",
            "total-hdd-space" to "16777216", "free-hdd-space" to "10000000"
        ))
        assertEquals(7, r.cpuLoadPercent); assertEquals(50, r.memory?.usedPercent); assertEquals(40, r.storage?.usedPercent)
        val bad = RouterHealthParser.resources(mapOf("cpu-load" to "250", "total-memory" to "0", "free-memory" to "0", "total-hdd-space" to "10", "free-hdd-space" to "99"))
        assertNull(bad.cpuLoadPercent); assertNull(bad.memory); assertNull(bad.storage)
    }

    @Test fun health_v6_flat_keys() {
        val (t, v) = RouterHealthParser.health(listOf(mapOf("voltage" to "24.1", "temperature" to "46")))
        assertEquals(46.0, t.value!!, 0.0); assertEquals(24.1, v.value!!, 0.0)
    }

    @Test fun health_v7_name_value_rows_with_units() {
        val (t, v) = RouterHealthParser.health(listOf(mapOf("name" to "voltage", "value" to "24.1", "type" to "V"), mapOf("name" to "cpu-temperature", "value" to "51C")))
        assertEquals(51.0, t.value!!, 0.0); assertEquals(24.1, v.value!!, 0.0)
    }

    @Test fun empty_health_means_device_has_no_sensor_not_zero() {
        val (t, v) = RouterHealthParser.health(emptyList())
        assertEquals(ReadState.UNSUPPORTED_BY_DEVICE, t.state); assertEquals(ReadState.UNSUPPORTED_BY_DEVICE, v.state)
        assertNull(t.value); assertNull(v.value)
        val (t2, v2) = RouterHealthParser.health(listOf(mapOf("temperature" to "46")))
        assertTrue(t2.available); assertEquals(ReadState.UNSUPPORTED_BY_DEVICE, v2.state)
    }

    @Test fun implausible_sensor_values_are_failed_not_displayed() {
        val (t, v) = RouterHealthParser.health(listOf(mapOf("temperature" to "0xFF", "voltage" to "0")))
        assertEquals(ReadState.FAILED, t.state); assertEquals(ReadState.FAILED, v.state)
        val (t3, _) = RouterHealthParser.health(listOf(mapOf("temperature" to "900")))
        assertEquals(ReadState.FAILED, t3.state)
    }

    @Test fun interfaces_summary_separates_disabled_from_down() {
        val s = RouterHealthParser.interfaces(listOf(
            mapOf("name" to "ether1", "running" to "true", "disabled" to "false"),
            mapOf("name" to "ether2", "running" to "false", "disabled" to "false"),
            mapOf("name" to "ether3", "running" to "false", "disabled" to "true")
        ))
        assertEquals(3, s.total); assertEquals(1, s.running); assertEquals(1, s.disabled); assertEquals(listOf("ether2"), s.downEnabledNames)
        assertEquals(Level.WARN, RouterHealthRules.interfaces(s))
    }

    @Test fun table_services_count_only_enabled_valid_items() {
        val s = RouterHealthParser.tableService(listOf(mapOf("disabled" to "false"), mapOf("disabled" to "true"), mapOf("disabled" to "false", "invalid" to "true")))
        assertEquals(3, s.configured); assertEquals(1, s.active); assertTrue(s.isOn)
        assertTrue(!RouterHealthParser.tableService(emptyList()).isOn)
    }

    @Test fun dns_configured_only_with_a_server() {
        assertTrue(RouterHealthParser.dns(mapOf("servers" to "8.8.8.8,1.1.1.1")).isOn)
        assertTrue(RouterHealthParser.dns(mapOf("dynamic-servers" to "10.0.0.1")).isOn)
        assertTrue(!RouterHealthParser.dns(mapOf("servers" to "")).isOn)
    }

    @Test fun hardware_absent_is_unsupported_and_levels_and_boot_time() {
        assertEquals(ReadState.UNSUPPORTED_BY_DEVICE, RouterHealthParser.hardware(emptyMap()).state)
        assertEquals("RB760iGS", RouterHealthParser.hardware(mapOf("model" to "RB760iGS", "serial-number" to "X")).value?.model)
        assertEquals(Level.CRIT, RouterHealthRules.cpu(96)); assertEquals(Level.OK, RouterHealthRules.cpu(10)); assertEquals(Level.NEUTRAL, RouterHealthRules.cpu(null))
        assertEquals(Level.WARN, RouterHealthRules.temperature(72.0)); assertEquals(Level.NEUTRAL, RouterHealthRules.temperature(null))
        assertEquals(1_000_000L - 3_600_000L, RouterHealthRules.bootTimeMs(1_000_000L, 3600))
        assertNull(RouterHealthRules.bootTimeMs(1L, null))
    }

    @Test fun system_info_parses_uptime_seconds() {
        val s = RouterHealthParser.system(mapOf("version" to "6.49.23 (long-term)", "architecture-name" to "mmips", "board-name" to "hEX S", "uptime" to "1d2h3m4s"))
        assertEquals("mmips", s.architecture); assertEquals(93784L, s.uptimeSeconds)
    }
}
