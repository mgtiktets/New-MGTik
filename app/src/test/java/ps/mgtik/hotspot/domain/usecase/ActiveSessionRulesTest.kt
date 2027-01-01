package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.hotspot.HotspotSession
import ps.mgtik.hotspot.data.hotspot.toActiveSession
import ps.mgtik.hotspot.domain.model.ActiveSession
import ps.mgtik.hotspot.domain.model.ActiveSessionKind
import ps.mgtik.hotspot.domain.model.LiveSession
import ps.mgtik.hotspot.domain.usecase.ActiveSessionRules.KindFilter
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules.SortBy

class ActiveSessionRulesTest {

    private fun um(user: String, ip: String = "10.0.0.1", mac: String = "AA:00:00:00:00:01", profile: String? = "gold", uptime: Long? = 60, id: String = "*$user") =
        LiveSession(id, user, ip, mac, profile, uptime, 0, 0)

    private fun hs(user: String, ip: String = "10.0.0.1", mac: String = "AA:00:00:00:00:01", id: String = "*h$user", uptime: String = "1m", bytesIn: Long = 0, bytesOut: Long = 0) =
        HotspotSession(id, user, ip, mac, uptime, bytesIn, bytesOut, "hs1", "http-chap", "", "", "", "").toActiveSession()

    @Test fun hotspot_row_matching_a_user_manager_session_is_one_connection() {
        val out = ActiveSessionRules.merge(listOf(um("ali")), listOf(hs("ali")))
        assertEquals(1, out.size)
        assertEquals(ActiveSessionKind.USER_MANAGER, out.single().kind)
    }

    @Test fun unmatched_hotspot_rows_are_added_as_hotspot() {
        val out = ActiveSessionRules.merge(listOf(um("ali")), listOf(hs("ali"), hs("sara", mac = "BB:00:00:00:00:02", ip = "10.0.0.2")))
        assertEquals(2, out.size)
        assertEquals(listOf(ActiveSessionKind.USER_MANAGER, ActiveSessionKind.HOTSPOT), out.map { it.kind })
        assertEquals("sara", out[1].username)
    }

    @Test fun total_is_sum_of_both_kinds_without_exception_or_duplication() {
        val umList = listOf(um("a"), um("b", mac = "AA:00:00:00:00:02"), um("c", mac = "AA:00:00:00:00:03"))
        val hsList = listOf(hs("b", mac = "AA:00:00:00:00:02"), hs("x", mac = "CC:00:00:00:00:09"), hs("y", mac = "CC:00:00:00:00:10"))
        val out = ActiveSessionRules.merge(umList, hsList)
        assertEquals(5, out.size)
        assertEquals(3, ActiveSessionRules.count(out, ActiveSessionKind.USER_MANAGER))
        assertEquals(2, ActiveSessionRules.count(out, ActiveSessionKind.HOTSPOT))
        assertEquals(out.size, out.map { it.key }.toSet().size)
    }

    @Test fun matching_ignores_user_case_and_mac_case() {
        val out = ActiveSessionRules.merge(listOf(um("Ali", mac = "aa:bb:cc:00:00:01")), listOf(hs("ALI", mac = "AA:BB:CC:00:00:01")))
        assertEquals(1, out.size)
    }

    @Test fun same_user_on_two_devices_counts_two_connections() {
        val out = ActiveSessionRules.merge(
            listOf(um("ali", mac = "AA:00:00:00:00:01")),
            listOf(hs("ali", mac = "AA:00:00:00:00:01"), hs("ali", mac = "DD:00:00:00:00:04", ip = "10.0.0.4"))
        )
        assertEquals(2, out.size)
        assertEquals(1, ActiveSessionRules.count(out, ActiveSessionKind.HOTSPOT))
    }

    @Test fun one_hotspot_row_absorbs_only_one_user_manager_session() {
        // جلستان UM لمستخدم واحد بلا MAC/IP؛ صف Hotspot واحد لا يغطي إلا واحدة، ولا يُنشأ صف إضافي منه
        val out = ActiveSessionRules.merge(
            listOf(um("ali", ip = "", mac = "", id = "*1"), um("ali", ip = "", mac = "", id = "*2")),
            listOf(hs("ali", ip = "", mac = ""))
        )
        assertEquals(2, out.size)
        assertTrue(out.all { it.kind == ActiveSessionKind.USER_MANAGER })
    }

    @Test fun same_ip_different_mac_is_not_the_same_connection() {
        val out = ActiveSessionRules.merge(listOf(um("ali", mac = "AA:00:00:00:00:01")), listOf(hs("ali", mac = "EE:00:00:00:00:05")))
        assertEquals(2, out.size)
    }

    @Test fun mac_missing_falls_back_to_address() {
        assertEquals(1, ActiveSessionRules.merge(listOf(um("ali", mac = "")), listOf(hs("ali", mac = "", ip = "10.0.0.1"))).size)
        assertEquals(2, ActiveSessionRules.merge(listOf(um("ali", mac = "")), listOf(hs("ali", mac = "", ip = "10.0.0.9"))).size)
    }

    @Test fun hotspot_unavailable_returns_user_manager_only() {
        val out = ActiveSessionRules.merge(listOf(um("a"), um("b", mac = "AA:00:00:00:00:02")), null)
        assertEquals(2, out.size)
        assertTrue(out.all { it.kind == ActiveSessionKind.USER_MANAGER })
    }

    @Test fun empty_hotspot_read_is_a_real_zero_not_unavailable() {
        assertEquals(1, ActiveSessionRules.merge(listOf(um("a")), emptyList()).size)
        assertTrue(ActiveSessionRules.merge(emptyList(), emptyList()).isEmpty())
    }

    @Test fun keys_are_unique_even_when_source_ids_collide() {
        val out = ActiveSessionRules.merge(listOf(um("a", id = "*1")), listOf(hs("z", mac = "FF:00:00:00:00:06", id = "*1")))
        assertEquals(setOf("um:*1", "hs:*1"), out.map { it.key }.toSet())
    }

    @Test fun kind_filter_switches_between_all_hotspot_and_user_manager() {
        val all = ActiveSessionRules.merge(listOf(um("a"), um("b", mac = "AA:00:00:00:00:02")), listOf(hs("h", mac = "CC:00:00:00:00:09")))
        assertEquals(3, ActiveSessionRules.apply(all, KindFilter.ALL).size)
        assertEquals(listOf("h"), ActiveSessionRules.apply(all, KindFilter.HOTSPOT).map { it.username })
        assertEquals(listOf("a", "b"), ActiveSessionRules.apply(all, KindFilter.USER_MANAGER, sortBy = SortBy.NAME).map { it.username })
    }

    @Test fun overview_total_equals_screen_item_count_with_default_filters() {
        val all = ActiveSessionRules.merge(listOf(um("a"), um("b", mac = "AA:00:00:00:00:02")), listOf(hs("a"), hs("h", mac = "CC:00:00:00:00:09")))
        assertEquals(all.size, ActiveSessionRules.apply(all).size)
    }

    @Test fun search_applies_to_both_kinds_and_profile_unknown_matches_no_profile() {
        val all = ActiveSessionRules.merge(listOf(um("ali", profile = "gold")), listOf(hs("alex", mac = "CC:00:00:00:00:09", ip = "10.9.9.9")))
        assertEquals(listOf("alex", "ali"), ActiveSessionRules.apply(all, query = "al", sortBy = SortBy.NAME).map { it.username })
        assertEquals(listOf("alex"), ActiveSessionRules.apply(all, query = "10.9.9").map { it.username })
        assertEquals(listOf("ali"), ActiveSessionRules.apply(all, profile = "gold").map { it.username })
    }

    @Test fun hotspot_mapping_direction_and_uptime() {
        val a: ActiveSession = hs("h", uptime = "1h2m3s", bytesIn = 100, bytesOut = 900)
        assertEquals(3_723L, a.uptimeSeconds)
        assertEquals(100L, a.uploadBytes)
        assertEquals(900L, a.downloadBytes)
        assertEquals(null, a.startedEpochSeconds)
        assertEquals(null, a.profile)
        assertEquals("hs1", a.server)
    }

    @Test fun unreadable_hotspot_uptime_is_unknown_not_zero() {
        assertEquals(null, hs("h", uptime = "").uptimeSeconds)
    }
}
