package ps.mgtik.hotspot.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** بنية التنقل بعد إعادة التنظيم: الشريط السفلي ≤ 5، الإعدادات في القائمة الجانبية، ومسارات فريدة. */
class NavigationStructureTest {

    @Test
    fun bottomBarHasAtMostFiveItems() {
        assertTrue(Screen.bottomNavItems.size in 3..5)
    }

    @Test
    fun settingsIsNotInBottomBarButHasBackButton() {
        assertFalse(Screen.bottomNavItems.contains(Screen.Settings))
        assertFalse(Screen.Settings.route in Screen.drawerRootRoutes)
    }

    @Test
    fun bottomBarItemsAreLocalizedAndDistinct() {
        assertTrue(Screen.bottomNavItems.all { it.titleRes != null })
        assertEquals(Screen.bottomNavItems.size, Screen.bottomNavItems.map { it.route }.toSet().size)
    }

    @Test
    fun profilesLivesInTheDrawerAndHasBackButton() {
        assertFalse(Screen.bottomNavItems.contains(Screen.Profiles))
        assertFalse(Screen.Profiles.route in Screen.drawerRootRoutes)
    }

    @Test
    fun screenIdsAndRoutesAreUniqueForFormerlyClashingScreens() {
        // S42 كان مكرراً بين Hotspot وأدوات الدعم الفني
        val clashing = listOf(Screen.Hotspot, Screen.HotspotUser, Screen.SupportTools, Screen.SupportTickets, Screen.SupportTicketDetail)
        assertEquals(clashing.size, clashing.map { it.id }.toSet().size)
        assertEquals(clashing.size, clashing.map { it.route }.toSet().size)
    }

    @Test
    fun drawerCatalogKeepsAllMajorDestinationsWithoutDuplicates() {
        val routes = drawerDestinationRoutes
        assertEquals(routes.size, routes.distinct().size)
        val required = listOf(
            Screen.Overview.route, Screen.Subscribers.route,
            Screen.HotspotHome.route, Screen.Broadband.route, Screen.UserManHome.route, Screen.SharedHome.route,
            Screen.NetworkCenter.route, Screen.QueueCenter.route, Screen.NetworkServicesCenter.route,
            Screen.FirewallCenter.route, Screen.RoutingCenter.route, Screen.SwitchManager.route,
            Screen.NetworkDiscovery.route, Screen.OperationsCenter.route, Screen.Logs.route,
            Screen.Governance.route, Screen.ServicesPackages.route, Screen.RouterSetup.route,
            Screen.BackupCenter.route, Screen.FileManager.route, Screen.LocalDatabaseCenter.route,
            Screen.OfflineQueue.route, Screen.FinanceHome.route, Screen.NotificationCenter.route,
            Screen.SupportTickets.route, Screen.Settings.route
        )
        required.forEach { expected ->
            assertTrue("Missing drawer destination: $expected", routes.any { it.substringBefore('?') == expected })
        }
    }

    @Test
    fun startRouteDependsOnSignInOnly() {
        assertEquals(Screen.Login.route, resolveStartRoute(isAuthenticated = false))
        assertEquals(Screen.Overview.route, resolveStartRoute(isAuthenticated = true))
    }
}
