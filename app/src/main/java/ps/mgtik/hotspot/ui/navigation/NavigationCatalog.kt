package ps.mgtik.hotspot.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import ps.mgtik.hotspot.R

/**
 * المصدر المشترك لتعريف وجهات المشتركين والمالية والشبكة والمراكز الرئيسية.
 * تستخدم القائمة الجانبية وصفحات المراكز نفس الاسم والمفتاح والمسار والأيقونة من هذا الكتالوج.
 */
internal data class NavigationEntry(
    val key: String,
    val screen: Screen,
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int? = null,
    val route: String = screen.route,
    val icon: ImageVector = screen.icon,
    val childRoutes: List<String> = emptyList(),
    val danger: Boolean = false
)

internal object NavigationCatalog {
    val hotspot = listOf(
        NavigationEntry("accounts", Screen.Hotspot, R.string.module_sec_users, R.string.center_hs_users_desc, "${Screen.Hotspot.route}/tab/0", Icons.Default.People, listOf(Screen.HotspotUser.route)),
        NavigationEntry("connected", Screen.ActiveUsers, R.string.drawer_item_active_users, R.string.center_hs_sessions_desc, "${Screen.ActiveUsers.route}/HOTSPOT", Icons.Default.WifiTethering, listOf(Screen.UserWorkspace.route)),
        NavigationEntry("generation", Screen.Hotspot, R.string.module_sec_generation, R.string.center_hs_generation_desc, "${Screen.Hotspot.route}/tab/2", Icons.Default.ConfirmationNumber),
        NavigationEntry("packages", Screen.Hotspot, R.string.module_sec_profiles, R.string.center_hs_profiles_desc, "${Screen.Hotspot.route}/tab/1", Icons.Default.Speed),
        NavigationEntry("ads", Screen.Advertising, R.string.drawer_item_ads, R.string.center_hs_ads_desc, icon = Icons.Default.Campaign),
        NavigationEntry("device-block", Screen.DeviceAccess, R.string.dac_title, R.string.shc_block_d, icon = Icons.Default.PhonelinkLock),
        NavigationEntry("allowed-apps", Screen.AppAccess, R.string.drw_app_rules, R.string.shc_apps_d, icon = Icons.Default.Apps),
        NavigationEntry("anti-sharing", Screen.AntiTethering, R.string.teth_title, R.string.shc_sharing_d, icon = Icons.Default.WifiTetheringOff),
        NavigationEntry("package-apps", Screen.HotspotAllowedApps, R.string.hs_allowed_apps_title, R.string.hs_allowed_apps_desc, icon = Icons.Default.AppShortcut),
    )

    val broadband = listOf(
        NavigationEntry("SUBSCRIBERS", Screen.Broadband, R.string.bb_subscribers, R.string.bb_subscribers_desc, "${Screen.Broadband.route}/SUBSCRIBERS", Icons.Default.People),
        NavigationEntry("SESSIONS", Screen.Broadband, R.string.bb_nav_sessions, R.string.bb_sessions_desc, "${Screen.Broadband.route}/SESSIONS", Icons.Default.Sensors),
        NavigationEntry("RENEWALS", Screen.Broadband, R.string.bb_renewals, R.string.bb_renewals_desc, "${Screen.Broadband.route}/RENEWALS", Icons.Default.EventRepeat),
        NavigationEntry("PROFILES", Screen.Broadband, R.string.nav_profiles, R.string.bb_profiles_desc, "${Screen.Broadband.route}/PROFILES", Icons.Default.Speed),
        NavigationEntry("STATS", Screen.Broadband, R.string.bb_stats, R.string.bb_stats_desc, "${Screen.Broadband.route}/STATS", Icons.Default.BarChart),
        NavigationEntry("LOG", Screen.Broadband, R.string.bb_log, R.string.bb_log_desc, "${Screen.Broadband.route}/LOG", Icons.Default.History,
            childRoutes = listOf("${Screen.Broadband.route}/ARCHIVE"))
    )

    val userManagerMain = listOf(
        NavigationEntry("monthly", Screen.Subscribers, R.string.subs_title, R.string.center_um_monthly_desc, icon = Icons.Default.Contacts, childRoutes = listOf("${Screen.SubscriptionForm.route}/user-manager", "${Screen.SubscriptionDetail.route}/{subscriptionId}?scope=USER_MANAGER")),
        NavigationEntry("accounts", Screen.UmUsers, R.string.drw_um_users, R.string.center_um_users_desc, icon = Icons.Default.People),
        NavigationEntry("connected", Screen.ActiveUsers, R.string.drawer_item_active_users, R.string.center_um_sessions_desc, "${Screen.ActiveUsers.route}/USER_MANAGER", Icons.Default.WifiTethering, listOf(Screen.UserWorkspace.route)),
        NavigationEntry("generation", Screen.UmGenerate, R.string.nav_generator, R.string.center_um_generation_desc, icon = Icons.Default.ConfirmationNumber),
        NavigationEntry("usage", Screen.UsageStats, R.string.drawer_item_usage_stats, R.string.center_um_usage_desc, "${Screen.UsageStats.route}?scope=USER_MANAGER", Icons.Default.QueryStats),
        NavigationEntry("packages", Screen.UmProfiles, R.string.drw_um_packages, R.string.center_um_profiles_desc, "${Screen.UmProfiles.route}?focus=", Icons.Default.Badge)
    )

    val userManagerPackages = listOf(
        NavigationEntry("limits", Screen.UmLimitations, R.string.module_um_limits, R.string.center_um_limits_desc, "${Screen.UmLimitations.route}?focus=", Icons.Default.DataUsage),
        NavigationEntry("categories", Screen.ProfileCategory, R.string.drawer_item_categories, R.string.center_um_categories_desc, icon = Icons.Default.Category),
        NavigationEntry("classifications", Screen.ProfileClassification, R.string.drawer_item_classifications, R.string.center_um_classes_desc, icon = Icons.Default.Class),
        NavigationEntry("settings", Screen.UserManSetup, R.string.module_um_setup, R.string.center_um_db_desc, icon = Icons.Default.SettingsEthernet)
    )

    val userManagerMaintenance = listOf(
        NavigationEntry("archive", Screen.UmArchive, R.string.drawer_item_archive, R.string.center_um_archive_desc, icon = Icons.Default.Inventory2),
        NavigationEntry("maintenance", Screen.UmCleanup, R.string.more_cleanup, R.string.center_um_maintenance_desc,
            childRoutes = listOf("${Screen.BackupCenter.route}/UM_DATABASE"), icon = Icons.Default.DeleteSweep)
    )

    val sharedServices = listOf(
        NavigationEntry("connected", Screen.ActiveUsers, R.string.drawer_item_active_users, null, "${Screen.ActiveUsers.route}/ALL", Icons.Default.WifiTethering, listOf(Screen.UserWorkspace.route)),
        NavigationEntry("generation-log", Screen.HistoryBatches, R.string.drw_gen_log, null, icon = Icons.Default.HistoryEdu),
        NavigationEntry("templates", Screen.TemplatePicker, R.string.drawer_item_templates, null, icon = Icons.Default.ViewQuilt),
        NavigationEntry("archive", Screen.HistoricalUsersArchive, R.string.drawer_item_archive, null, icon = Icons.Default.Archive)
    )

    val finance = listOf(
        NavigationEntry("dashboard", Screen.BillingDashboard, R.string.nav_billing, null, childRoutes = listOf("${Screen.SubscriptionDetail.route}/{subscriptionId}?scope=FINANCE", "${Screen.SubscriptionForm.route}/finance"), icon = Icons.Default.Payments),
        NavigationEntry("invoices", Screen.InvoicesList, R.string.drawer_item_invoices, null, childRoutes = listOf(Screen.InvoiceDetail.route), icon = Icons.Default.ReceiptLong),
        NavigationEntry("orders", Screen.OrdersList, R.string.drawer_item_orders, null, childRoutes = listOf(Screen.OrderDetail.route), icon = Icons.Default.Receipt),
        NavigationEntry("distributors", Screen.OwnerDirectory, R.string.drw_distributors, null, childRoutes = listOf(Screen.OwnerForm.route, Screen.OwnerDetail.route), icon = Icons.Default.Groups),
        NavigationEntry("reports", Screen.Reports, R.string.nav_reports, null, icon = Icons.Default.Assessment),
        NavigationEntry("usage", Screen.UsageStats, R.string.drawer_item_usage_stats, null, "${Screen.UsageStats.route}?scope=FINANCE", Icons.Default.QueryStats)
    )

    val network = listOf(
        NavigationEntry("center", Screen.NetworkCenter, R.string.net_title, null, icon = Icons.Default.WifiTethering),
        NavigationEntry("switches", Screen.SwitchManager, R.string.more_switching, null, icon = Icons.Default.SettingsEthernet),
        NavigationEntry("interfaces", Screen.NetworkCenter, R.string.drawer_item_interfaces, null, "${Screen.NetworkCenter.route}/interfaces", Icons.Default.Lan),
        NavigationEntry("services", Screen.NetworkServicesCenter, R.string.netsvc_title, null, icon = Icons.Default.Hub),
        NavigationEntry("queues", Screen.QueueCenter, R.string.drawer_item_speed_queues, null, icon = Icons.Default.Speed)
    )
    val advanced = listOf(
        NavigationEntry("firewall", Screen.FirewallCenter, R.string.drw_firewall, null, icon = Icons.Default.Security),
        NavigationEntry("routing", Screen.RoutingCenter, R.string.routing_center_title, null, icon = Icons.Default.Route),
        NavigationEntry("discovery", Screen.NetworkDiscovery, R.string.drawer_item_network_discovery, null, icon = Icons.Default.TravelExplore)
    )

    val operations = listOf(
        NavigationEntry("operations", Screen.OperationsCenter, R.string.drawer_item_ops_center, null, childRoutes = listOf(Screen.ConnectionDiagnostics.route), icon = Icons.Default.MonitorHeart),
        NavigationEntry("smart-logs", Screen.Logs, R.string.more_smart_logs, null, icon = Icons.Default.ManageSearch),
        NavigationEntry("governance", Screen.Governance, R.string.gov_title, null, icon = Icons.Default.Gavel),
        NavigationEntry("routeros-packages", Screen.ServicesPackages, R.string.drawer_item_services_packages, null, icon = Icons.Default.Extension),
        NavigationEntry("execution-tools", Screen.ExecutionTools, R.string.drawer_item_execution_tools, null, icon = Icons.Default.Terminal)
    )

    val files = listOf(
        NavigationEntry("backup", Screen.BackupCenter, R.string.more_backup, null, icon = Icons.Default.Backup),
        NavigationEntry("file-manager", Screen.FileManager, R.string.drw_files, null, icon = Icons.Default.FolderOpen),
        NavigationEntry("local-database", Screen.LocalDatabaseCenter, R.string.drawer_item_local_db_center, null, icon = Icons.Default.Storage),
        NavigationEntry("pending-sync", Screen.OfflineQueue, R.string.drawer_item_queue, null, icon = Icons.Default.Sync),
        NavigationEntry("cleanup", Screen.UmCleanup, R.string.more_cleanup, null, icon = Icons.Default.DeleteSweep, danger = true)
    )

    val settings = listOf(
        NavigationEntry("router-settings", Screen.RouterSetup, R.string.drawer_item_router, null, icon = Icons.Default.Router),
        NavigationEntry("app-settings", Screen.Settings, R.string.drw_app_settings, null, icon = Icons.Default.Settings)
    )

    val support = listOf(
        NavigationEntry("tickets", Screen.SupportTickets, R.string.drawer_item_support, null, childRoutes = listOf(Screen.SupportTicketDetail.route), icon = Icons.Default.SupportAgent),
        NavigationEntry("templates", Screen.SupportTools, R.string.drawer_item_templates, null, "${Screen.SupportTools.route}?tab=0", Icons.Default.Quickreply),
        NavigationEntry("customer-logs", Screen.SupportTools, R.string.drawer_item_customer_logs, null, "${Screen.SupportTools.route}?tab=1", Icons.Default.ReceiptLong)
    )

    fun allEntries(): List<NavigationEntry> =
        hotspot + broadband + userManagerMain + userManagerPackages + userManagerMaintenance + sharedServices +
            finance + network + advanced + operations + files + settings + support
}
