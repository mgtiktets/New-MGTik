package ps.mgtik.hotspot.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.Wifi
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import ps.mgtik.hotspot.R

/**
 * تعريف كل وجهات التطبيق (SSOT للمعرّفات والمسارات). المعرّف [id] فريد لكل وجهة.
 * الشريط السفلي: 4 وجهات + «المزيد» (5 عناصر كحد أقصى حسب إرشاد Material 3)؛ بقية الوحدات في القائمة الجانبية المجمّعة حسب الوظيفة
 * (انظر MgtikNavigationDrawer). تفاصيل/إنشاء/تعديل تُفتح من شاشتها الأم ولا تظهر في القائمة.
 */
sealed class Screen(
    val id: String,
    val route: String,
    val titleAr: String,
    val icon: ImageVector,
    val isPhase2: Boolean = false,
    /** عنوان قابل للترجمة لعناصر الشريط السفلي (titleAr يبقى للتوثيق الداخلي فقط). */
    @StringRes val titleRes: Int? = null,
    /** نسخة مخطّطة للأيقونة تُعرض في الشريط السفلي لغير المحدد (اختيارية). */
    val iconOutlined: ImageVector? = null
) {
    object Splash : Screen("S0", "s0_splash", "شاشة البدء", Icons.Default.RocketLaunch)
    object Login : Screen("S1", "s1_login", "تسجيل الدخول", Icons.Default.Lock)
    object RouterSetup : Screen("S2", "s2_router_setup", "إعدادات الراوتر", Icons.Default.Router)
    object Overview : Screen("S3", "s3_overview", "نظرة عامة", Icons.Default.Dashboard, titleRes = R.string.nav_overview, iconOutlined = Icons.Outlined.Dashboard)
    object GeneratorWizard : Screen("S4", "s4_generator_wizard", "معالج التوليد", Icons.Default.ConfirmationNumber, titleRes = R.string.nav_generator, iconOutlined = Icons.Outlined.ConfirmationNumber)
    object ExecutionProgress : Screen("S5", "s5_execution_progress", "تقدم التنفيذ", Icons.Default.HourglassTop)
    object GenerationResult : Screen("S6", "s6_generation_result", "نتائج التوليد", Icons.Default.CheckCircle)
    object BillingDashboard : Screen("S7", "s7_billing_dashboard", "المالية والفوترة", Icons.Default.Payments, titleRes = R.string.nav_billing, iconOutlined = Icons.Outlined.AccountBalanceWallet)
    object OrdersList : Screen("S8", "s8_orders_list", "قائمة الطلبات", Icons.Default.Receipt)
    object OrderDetail : Screen("S9", "s9_order_detail", "تفاصيل الطلب", Icons.Default.Receipt)
    object InvoicesList : Screen("S10", "s10_invoices_list", "قائمة الفواتير", Icons.AutoMirrored.Filled.ReceiptLong)
    object InvoiceDetail : Screen("S11", "s11_invoice_detail", "تفاصيل الفاتورة", Icons.Default.Description)
    
    // تصحيح المسميات حسب التكليف (البند 3-19)
    object OwnerDirectory : Screen("S12", "s12_owner_directory", "دليل الملاك والموزعين", Icons.Default.Groups)
    object OwnerForm : Screen("S13", "s13_owner_form", "إضافة مالك جديد", Icons.Default.PersonAdd)
    object OwnerDetail : Screen("S14", "s14_owner_detail", "ملف المالك المالي", Icons.Default.Badge)
    
    object UsersSearch : Screen("S15", "s15_users_search", "البحث في المتصلين", Icons.Default.Search)
    object UserManagement : Screen("S16", "s16_user_management", "إدارة المستخدمين", Icons.Default.ManageAccounts, titleRes = R.string.nav_users, iconOutlined = Icons.Outlined.ManageAccounts)
    object UserDetail : Screen("S16D", "s16_user_detail", "تفاصيل المستخدم", Icons.Default.Person)
    object UserEdit : Screen("S16E", "s16_user_edit", "تعديل مستخدم", Icons.Default.Edit)
    object UserCreate : Screen("S16C", "s16_user_create", "إنشاء مستخدم", Icons.Default.Add)
    object Profiles : Screen("S17", "s17_profiles", "باقات السرعة", Icons.Default.Speed, titleRes = R.string.nav_profiles, iconOutlined = Icons.Outlined.Speed)
    object ProfileDetail : Screen("S17D", "s17_profile_detail", "تفاصيل الباقة", Icons.Default.Speed)
    object ProfileCategory : Screen("S18", "s18_profile_category", "فئات الباقات", Icons.Default.Category)
    object ProfileClassification : Screen("S19", "s19_profile_classification", "تصنيف الباقات", Icons.Default.Class)
    object UmProfiles : Screen("S34", "s34_um_profiles", "ملفات يوزر مانجر", Icons.Default.Badge)
    object UmUsers : Screen("S4UM_USERS", "s4_um_users", "مستخدمو يوزر مانجر", Icons.Default.People)
    object UmArchive : Screen("S4UM_ARCHIVE", "s4_um_archive", "أرشيف يوزر مانجر", Icons.Default.Inventory2)
    object UmGenerate : Screen("S4UM_GENERATE", "s4_um_generate", "توليد يوزر مانجر", Icons.Default.ConfirmationNumber)
    object Logs : Screen("S36", "s36_logs", "السجلات", Icons.AutoMirrored.Filled.ManageSearch)
    object UmCleanup : Screen("S37", "s37_um_cleanup", "تنظيف المستخدمين والسجلات", Icons.Default.DeleteSweep)
    object BackupCenter : Screen("S38", "s38_backup_center", "النسخ الاحتياطي والاستعادة", Icons.Default.Backup)
    object UmLimitations : Screen("S33", "s33_um_limitations", "قيود الاستخدام", Icons.Default.DataUsage)
    object UsageStats : Screen("S43", "s43_usage_stats", "إحصائيات الاستهلاك", Icons.Default.QueryStats)
    object Advertising : Screen("S44", "s44_advertising", "الإعلانات", Icons.Default.Campaign)
    object NetworkCenter : Screen("S47", "s47_network_center", "مركز الشبكة", Icons.Default.WifiTethering, titleRes = R.string.net_title)
    object NetworkServicesCenter : Screen("S53", "s53_network_services", "خدمات الشبكة", Icons.Default.Hub)
    object Subscribers : Screen("S57", "s55_subscribers", "المشتركون", Icons.Default.People)
    object Broadband : Screen("S54", "s54_broadband", "البرودباند PPPoE", Icons.Default.Router)
    object AntiTethering : Screen("S52", "s52_anti_tethering", "مكافحة مشاركة الإنترنت", Icons.Default.WifiTetheringOff)
    object DeviceAccess : Screen("S55", "s55_device_access", "حظر الأجهزة", Icons.Default.PhonelinkLock)
    object AppAccess : Screen("S56", "s56_app_access", "تطبيقات دون تسجيل دخول", Icons.Default.Apps)

    /** مدير ملفات الراوتر. */
    object FileManager : Screen("S48", "s48_file_manager", "مدير الملفات", Icons.Default.FolderOpen)

    object Governance : Screen("S49", "s49_governance", "حوكمة الراوتر", Icons.Default.Gavel)

    object ServicesPackages : Screen("S50", "s50_services_packages", "حزم RouterOS", Icons.Default.Extension)

    object SwitchManager : Screen("S51", "s51_switch_manager", "السويتشات والمنافذ", Icons.Default.SettingsEthernet)

    object QueueCenter : Screen("QMC", "queue_center", "مركز الطوابير", Icons.Default.Speed)
    object FirewallCenter : Screen("FWC", "firewall_center", "مركز الحماية المتقدم", Icons.Default.Security)
    object RoutingCenter : Screen("RTC", "routing_center", "مركز التوجيه المتقدم", Icons.Default.Route)
    object BridgeVlanWizard : Screen("BVW", "bridge_vlan_wizard", "معالج الجسور وVLAN وPVID", Icons.Default.Layers)
    /** Smart Network Discovery. */
    object NetworkDiscovery : Screen("NDI", "network_discovery", "اكتشاف الشبكة الذكي", Icons.Default.TravelExplore)
    object NotificationCenter : Screen("S20", "s20_notification_center", "مركز الإشعارات", Icons.Default.Notifications, isPhase2 = true)
    object HistoryBatches : Screen("S21", "s21_history_batches", "سجل الدفعات", Icons.Default.HistoryEdu, isPhase2 = true)
    object HistoricalUsersArchive : Screen("S22", "s22_historical_users_archive", "أرشيف المستخدمين", Icons.Default.Archive, isPhase2 = true)
    object TemplatePicker : Screen("S23", "s23_template_picker", "قوالب الكروت", Icons.AutoMirrored.Filled.ViewQuilt, isPhase2 = true)
    object Settings : Screen("S24", "s24_settings", "الإعدادات", Icons.Default.Settings, isPhase2 = true, titleRes = R.string.nav_settings, iconOutlined = Icons.Outlined.Settings)
    object Reports : Screen("S25", "s25_reports", "التقارير", Icons.Default.Assessment, titleRes = R.string.nav_reports, iconOutlined = Icons.Outlined.BarChart)

    object SubscriptionForm : Screen("S27", "s27_subscription_form", "اشتراك جديد", Icons.Default.PersonAdd)
    object SubscriptionDetail : Screen("S28", "s28_subscription_detail", "تفاصيل الاشتراك", Icons.Default.Badge)

    /** شاشة Hotspot المستقلة: Users / Profiles / Sessions / Generation (منفصلة عن User Manager). */
    object Hotspot : Screen("S42", "s42_hotspot", "Hotspot", Icons.Default.Wifi)

    /** شاشة Hotspot نفسها (S42) مفتوحة على تبويب Users وعلى تفاصيل مستخدم محدد: `s42_hotspot_user/{username}`. */
    object HotspotUser : Screen("S42U", "s42_hotspot_user", "Hotspot", Icons.Default.Wifi)
    object HotspotAllowedApps : Screen("S58", "s58_hotspot_allowed_apps", "بروفايلات التطبيقات المسموحة", Icons.Default.AppShortcut)

    /** الواجهتان الرئيسيتان لوحدتي Hotspot وUser Manager. */
    object HotspotHome : Screen("M_HS", "module_hotspot", "Hotspot", Icons.Default.Wifi, titleRes = R.string.drawer_item_hotspot, iconOutlined = Icons.Outlined.Wifi)
    object UserManHome : Screen("M_UM", "module_userman", "User Manager", Icons.Default.ManageAccounts, titleRes = R.string.module_um, iconOutlined = Icons.Outlined.ManageAccounts)

    object SharedHome : Screen("M_SH", "module_shared", "الخدمات المشتركة", Icons.Default.Widgets, titleRes = R.string.module_shared_short, iconOutlined = Icons.Outlined.Widgets)
    object FinanceHome : Screen("M_FIN", "module_finance", "المالية", Icons.Default.AccountBalanceWallet, titleRes = R.string.nav_finance, iconOutlined = Icons.Outlined.AccountBalanceWallet)
    object ActiveUsers : Screen("S30", "s30_active_users", "المتصلون الآن", Icons.Default.WifiTethering)
    object UserWorkspace : Screen("S31", "s31_user_workspace", "مساحة عمل المستخدم", Icons.Default.Person)

    object OfflineQueue : Screen("S29", "s29_offline_queue", "طابور المزامنة", Icons.Default.Sync)

    /** الدعم الفني: تذاكر صفحة الهوتسبوت (قائمة S40 وتفاصيل/محادثة S41). */
    object SupportTickets : Screen("S40", "s40_support_tickets", "الدعم الفني", Icons.Default.SupportAgent)
    object SupportTicketDetail : Screen("S41", "s41_support_ticket_detail", "تفاصيل طلب الدعم", Icons.Default.SupportAgent)
    object SupportTools : Screen("S45", "s45_support_tools", "أدوات الدعم الفني", Icons.Default.Quickreply)

    /** مركز قاعدة البيانات المحلية: تحليل وتنظيف ونسخ واستعادة وتصدير وصيانة لقواعد Room الثلاث. */
    object LocalDatabaseCenter : Screen("S46", "s46_local_database_center", "مركز قاعدة البيانات المحلية", Icons.Default.Storage)

    /** إعداد واتصال User Manager (يُفتح من الإعدادات ← الاتصال والخدمات / البيانات والصيانة). */
    object UserManSetup : Screen("S32", "s32_userman_setup", "إعداد يوزر مانجر", Icons.Default.Dns)

    /** تشخيص الاتصال: الحالة الحالية وسجل آخر 50 حدثاً مع تصدير. */
    object ConnectionDiagnostics : Screen("S35", "s35_connection_diagnostics", "تشخيص الاتصال", Icons.Default.Dns)

    /** مركز العمليات: Terminal / Diagnostics / Monitor. */
    object OperationsCenter : Screen("OPS", "ops_center", "مركز العمليات", Icons.Default.MonitorHeart)

    /** أدوات التنفيذ المنقولة من مركز العمليات. */
    object ExecutionTools : Screen("OPS_TOOLS", "execution_tools", "أدوات التنفيذ", Icons.Default.Terminal)

    object VoucherPrintStudio : Screen("S26", "s26_voucher_export", "تصدير الدفعة", Icons.Default.Print)

    companion object {
        // lazy: عناصر sealed object قد لا تكون مهيّأة بعد عند تهيئة الـ companion
        val bottomNavItems by lazy { listOf(Overview, HotspotHome, UserManHome, NetworkCenter) }

        /**
         * وجهات جذرية خارج الشريط السفلي (زر القائمة بدل الرجوع). «الباقات» كانت في الشريط السفلي ونُقلت إلى القائمة الجانبية
         * فتبقى جذرية كما كانت؛ الإعدادات كذلك. بقية شاشات القائمة تُفتح أيضاً من شاشات أخرى فتحتفظ بزر الرجوع.
         */
        val drawerRootRoutes: Set<String> = emptySet()
    }
}