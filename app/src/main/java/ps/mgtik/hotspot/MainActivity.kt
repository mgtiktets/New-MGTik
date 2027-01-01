package ps.mgtik.hotspot

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import ps.mgtik.hotspot.data.notification.NotificationLaunch
import ps.mgtik.hotspot.ui.navigation.navigateToNotificationTarget
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.activity.compose.BackHandler
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.ui.navigation.DrawerHost
import ps.mgtik.hotspot.ui.components.session.LocalSessionActions
import ps.mgtik.hotspot.ui.components.session.SessionActionDialogs
import ps.mgtik.hotspot.ui.components.session.SessionActionsHost
import androidx.lifecycle.lifecycleScope
import ps.mgtik.hotspot.ui.navigation.LocalDrawerHost
import ps.mgtik.hotspot.ui.navigation.MgtikNavigationDrawerContent
import ps.mgtik.hotspot.ui.navigation.navigateFromDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import ps.mgtik.hotspot.ui.components.router.RouterStatusBanner
import ps.mgtik.hotspot.ui.components.router.shouldShowBanner
import ps.mgtik.hotspot.ui.navigation.MgtikBottomNavigationBar
import ps.mgtik.hotspot.ui.navigation.MgtikNavGraph
import ps.mgtik.hotspot.ui.navigation.Screen
import ps.mgtik.hotspot.ui.theme.MgtikTheme
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import ps.mgtik.hotspot.ui.viewmodel.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.data.local.prefs.ThemeMode
import ps.mgtik.hotspot.ui.util.LocalCurrencySymbol
import ps.mgtik.hotspot.ui.util.LocaleHelper
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var appPreferences: AppPreferences
    @Inject lateinit var supportNotifier: ps.mgtik.hotspot.data.notification.SupportNotifier

    override fun attachBaseContext(newBase: Context) {
        // قراءة اللغة المحفوظة (SharedPreferences) قبل إنشاء الواجهة لا مفر منها؛ تُستثنى صراحةً من StrictMode
        // كي لا تخفي تحذيراتٍ حقيقية أخرى في مسار الإقلاع
        val oldPolicy = android.os.StrictMode.allowThreadDiskReads()
        try {
            super.attachBaseContext(LocaleHelper.wrap(newBase))
        } finally {
            android.os.StrictMode.setThreadPolicy(oldPolicy)
        }
    }

    private val authViewModel: AuthViewModel by viewModels()
    private val mgtikViewModel: MgtikViewModel by viewModels()
    @Inject lateinit var connectionStateManager: ps.mgtik.hotspot.data.connection.ConnectionStateManager
    private val routerViewModel: RouterViewModel by viewModels()
    private val routerStatusViewModel: RouterStatusViewModel by viewModels()
    private val profilesViewModel: ProfilesViewModel by viewModels()
    private val usersViewModel: UsersViewModel by viewModels()
    private val generationViewModel: GenerationViewModel by viewModels()
    private val exportViewModel: ExportViewModel by viewModels()
    private val billingViewModel: BillingViewModel by viewModels()
    private val ordersViewModel: OrdersViewModel by viewModels()
    private val ownersViewModel: OwnersViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()
    private val userManViewModel: UserManViewModel by viewModels()
    private val historyViewModel: HistoryViewModel by viewModels()
    private val notificationViewModel: NotificationViewModel by viewModels()
    private val reportsViewModel: ReportsViewModel by viewModels()
    private val subscriptionsViewModel: SubscriptionsViewModel by viewModels()
    private val liveSessionsViewModel: LiveSessionsViewModel by viewModels()
    private val userWorkspaceViewModel: UserWorkspaceViewModel by viewModels()
    private val userDetailViewModel: UserDetailViewModel by viewModels()
    private val sessionActionsViewModel: SessionActionsViewModel by viewModels()

    @Inject lateinit var sessionManager: ps.mgtik.hotspot.domain.repository.ISessionManager

    private companion object {
        const val SYSTEM_SPLASH_MAX_MS = 2_000L
    }

    /** طلب فتح قادم من إشعار نظام (إقلاع بارد أو التطبيق حيّ)؛ يستهلكه MainScreen حين تصير الواجهة جاهزة. */
    private val pendingNotificationLaunch = mutableStateOf<NotificationLaunch?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        NotificationLaunch.from(intent)?.let { pendingNotificationLaunch.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 1. تفعيل Splash API الرسمي قبل onCreate
        val splashScreen = installSplashScreen()
        
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // فتح من إشعار نظام والتطبيق مغلق (إقلاع بارد). عند إعادة الإنشاء (تدوير) لا نعيد التنقل.
        if (savedInstanceState == null) NotificationLaunch.from(intent)?.let { pendingNotificationLaunch.value = it }
        // بعد إغلاق منظَّم قد تبقى العملية حيّة: نعيد بناء حالات الاتصال والمزامنة عند فتح الواجهة (آمن للتكرار)
        // فتح التطبيق بعد «إنهاء التطبيق» من الإشعار يعيد كل ما أُوقف
        ps.mgtik.hotspot.data.notification.ConnectionMonitorService.exitRequested = false
        supportNotifier.start(androidx.lifecycle.ProcessLifecycleOwner.get().lifecycleScope)
        lifecycleScope.launch { runCatching { sessionManager.resumeServices() } }

        // 2. إبقاء شاشة النظام ظاهرة حتى اكتمال الفحص الأولي للجلسة
        // حارس زمني: لا نحبس المستخدم على سبلاش النظام إن تأخر فحص الجلسة
        val launchedAt = SystemClock.elapsedRealtime()
        splashScreen.setKeepOnScreenCondition {
            !authViewModel.uiState.value.isInitialAuthChecked &&
                SystemClock.elapsedRealtime() - launchedAt < SYSTEM_SPLASH_MAX_MS
        }

        setContent {
            val themeMode by appPreferences.themeMode.collectAsState()
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            MgtikTheme(darkTheme = darkTheme) {
                // إذن الإشعارات: نافذة توضيح مرة واحدة قبل طلب النظام (بدل طلب مفاجئ عند الإقلاع)
                CrashReportDialog()
                NotificationPermissionPrompt(appPreferences)
                MainScreen(
                    authViewModel = authViewModel,
                    mgtikViewModel = mgtikViewModel,
                    connectionStates = connectionStateManager.states,
                    routerViewModel = routerViewModel,
                    routerStatusViewModel = routerStatusViewModel,
                    profilesViewModel = profilesViewModel,
                    usersViewModel = usersViewModel,
                    generationViewModel = generationViewModel,
                    exportViewModel = exportViewModel,
                    billingViewModel = billingViewModel,
                    ordersViewModel = ordersViewModel,
                    ownersViewModel = ownersViewModel,
                    settingsViewModel = settingsViewModel,
                    userManViewModel = userManViewModel,
                    historyViewModel = historyViewModel,
                    notificationViewModel = notificationViewModel,
                    reportsViewModel = reportsViewModel,
                    subscriptionsViewModel = subscriptionsViewModel,
                    liveSessionsViewModel = liveSessionsViewModel,
                    userWorkspaceViewModel = userWorkspaceViewModel,
                    userDetailViewModel = userDetailViewModel,
                    sessionActionsViewModel = sessionActionsViewModel,
                    pendingNotificationLaunch = pendingNotificationLaunch.value,
                    onNotificationLaunchHandled = {
                        pendingNotificationLaunch.value = null
                        intent?.action = null // لا يُعاد التنقل عند إعادة إنشاء النشاط
                    }
                )
            }
        }
    }
}

@Composable
fun MainScreen(
    authViewModel: AuthViewModel,
    mgtikViewModel: MgtikViewModel,
    connectionStates: kotlinx.coroutines.flow.StateFlow<ps.mgtik.hotspot.data.connection.ServiceStates>,
    routerViewModel: RouterViewModel,
    routerStatusViewModel: RouterStatusViewModel,
    profilesViewModel: ProfilesViewModel,
    usersViewModel: UsersViewModel,
    generationViewModel: GenerationViewModel,
    exportViewModel: ExportViewModel,
    billingViewModel: BillingViewModel,
    ordersViewModel: OrdersViewModel,
    ownersViewModel: OwnersViewModel,
    settingsViewModel: SettingsViewModel,
    userManViewModel: UserManViewModel,
    historyViewModel: HistoryViewModel,
    notificationViewModel: NotificationViewModel,
    reportsViewModel: ReportsViewModel,
    subscriptionsViewModel: SubscriptionsViewModel,
    liveSessionsViewModel: LiveSessionsViewModel,
    userWorkspaceViewModel: UserWorkspaceViewModel,
    userDetailViewModel: UserDetailViewModel,
    sessionActionsViewModel: SessionActionsViewModel,
    pendingNotificationLaunch: NotificationLaunch? = null,
    onNotificationLaunchHandled: () -> Unit = {}
) {
    val navController = rememberNavController()
    // الشاشة الحالية تُرفق بتقرير الانهيار (مسار الوجهة فقط، بلا قيم الوسائط)
    androidx.compose.runtime.DisposableEffect(navController) {
        val l = androidx.navigation.NavController.OnDestinationChangedListener { _, dest, _ -> ps.mgtik.hotspot.ops.core.OpsContext.screen = dest.route }
        navController.addOnDestinationChangedListener(l)
        onDispose { navController.removeOnDestinationChangedListener(l) }
    }
    val mgtikState by mgtikViewModel.uiState.collectAsState()
    val serviceStates by connectionStates.collectAsState()
    val currentRoute by navController.currentBackStackEntryAsState()
    // الحالة المركزية للراوتر: شريط واحد غير حاجب لكل التطبيق (لا حوارات ولا تنبيه خاص بكل شاشة)
    val routerStatus by routerStatusViewModel.status.collectAsState()
    val route = currentRoute?.let { entry ->
        val pattern = entry.destination.route ?: return@let null
        when {
            pattern.startsWith(Screen.UserWorkspace.route) -> {
                val previous = navController.previousBackStackEntry
                val previousPattern = previous?.destination?.route.orEmpty()
                if (previousPattern.startsWith(Screen.ActiveUsers.route) && previousPattern.contains("{source}")) {
                    "${Screen.ActiveUsers.route}/${previous?.arguments?.getString("source").orEmpty()}"
                } else pattern
            }
            pattern.startsWith(Screen.ActiveUsers.route) && pattern.contains("{source}") ->
                "${Screen.ActiveUsers.route}/${entry.arguments?.getString("source").orEmpty()}"
            pattern.contains("tab={tab}") ->
                "${pattern.substringBefore('?')}?tab=${entry.arguments?.getInt("tab") ?: 0}"
            pattern.contains("scope={scope}") ->
                "${pattern.substringBefore('?')}?scope=${entry.arguments?.getString("scope") ?: "ALL"}"
            else -> pattern
        }
    }
    val routerUiVisibleHere = mgtikState.session.isAuthenticated &&
        route != null &&
        route != Screen.Splash.route && route != Screen.Login.route && route != Screen.RouterSetup.route
    val showBottomBar = routerUiVisibleHere
    val showRouterBanner = routerUiVisibleHere && routerStatus.shouldShowBanner()
    // فتح من إشعار نظام: ننتظر جلسة موثّقة وخروجاً من Splash/Login/RouterSetup، ثم مركز الإشعارات فالوجهة (الرجوع يعود للمركز)
    LaunchedEffect(pendingNotificationLaunch, routerUiVisibleHere) {
        val launch = pendingNotificationLaunch ?: return@LaunchedEffect
        if (!routerUiVisibleHere) return@LaunchedEffect
        navController.navigate(Screen.NotificationCenter.route) { launchSingleTop = true }
        val type = launch.targetType
        if (ps.mgtik.hotspot.ui.navigation.isNotificationTargetOpenable(type, launch.targetId)) {
            navController.navigateToNotificationTarget(type.orEmpty(), launch.targetId.orEmpty(), launch.targetTab, launch.refId)
        }
        onNotificationLaunchHandled()
    }
    val openRouterSettings: () -> Unit = {
        navController.navigate(Screen.RouterSetup.route) { launchSingleTop = true }
    }

    // رسائل عامة من الحالة المركزية (إعادة اتصال الراوتر، مزامنة القوالب، أخطاؤها) تظهر من أي شاشة
    val snackbarHostState = remember { SnackbarHostState() }
    val globalMessageResId = mgtikState.successMessageResId
        ?: mgtikState.messageResId
        ?: mgtikState.errorMessage?.let { ErrorTranslator.resIdOf(it) }
    val globalMessage = globalMessageResId?.let { stringResource(it) }
    LaunchedEffect(globalMessageResId) {
        if (globalMessage != null) {
            snackbarHostState.showSnackbar(globalMessage)
            mgtikViewModel.dismissSnackbar()
            mgtikViewModel.clearSnackbar()
        }
    }

    val currencySymbol = settingsViewModel.uiState.collectAsState().value.companyInfo.currencySymbol.ifBlank { "₪" }

    // القائمة الجانبية: متاحة بعد الدخول وخارج Splash/Login/إعداد الراوتر الأول؛ تُغلق بعد اختيار القسم وبزر الرجوع
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    val drawerEnabled = routerUiVisibleHere
    BackHandler(enabled = drawerState.isOpen) { drawerScope.launch { drawerState.close() } }
    val isRootDestination = route in Screen.bottomNavItems.map { it.route }.toSet() || route in Screen.drawerRootRoutes
    val drawerHost = remember(drawerEnabled, isRootDestination) {
        if (drawerEnabled) DrawerHost(open = { drawerScope.launch { drawerState.open() } }, isRoot = isRootDestination) else null
    }

    // إجراءات الجلسة (خروج سحابي/راوتر/إغلاق): حالة ونوافذ مركزية واحدة تخدم الإعدادات والقائمة الجانبية معاً
    val sessionState by sessionActionsViewModel.state.collectAsState()
    val sessionRouterStatus by sessionActionsViewModel.routerStatus.collectAsState()
    val sessionHost = remember(sessionRouterStatus, drawerEnabled) {
        if (drawerEnabled) SessionActionsHost(sessionRouterStatus, sessionActionsViewModel::request) else null
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val sessionMessageText = sessionState.message?.let { stringResource(it.resId, *it.args.toTypedArray()) }
    LaunchedEffect(sessionState.message) {
        if (sessionMessageText != null) {
            snackbarHostState.showSnackbar(sessionMessageText)
            sessionActionsViewModel.messageShown()
        }
    }
    val exitNoteText = sessionState.exitNote?.let { stringResource(it.resId, *it.args.toTypedArray()) }
    LaunchedEffect(sessionState.exitReady) {
        if (sessionState.exitReady) {
            exitNoteText?.let { android.widget.Toast.makeText(context.applicationContext, it, android.widget.Toast.LENGTH_LONG).show() }
            sessionActionsViewModel.exitHandled()
            // الآلية الرسمية: إنهاء النشاط وإزالة المهمة (لا System.exit ولا قتل عمليات)
            (context as? android.app.Activity)?.finishAndRemoveTask()
        }
    }

    CompositionLocalProvider(
        LocalCurrencySymbol provides currencySymbol,
        LocalDrawerHost provides drawerHost,
        LocalSessionActions provides sessionHost,
        ps.mgtik.hotspot.ui.components.bars.LocalNotificationAction provides { navController.navigate(Screen.NotificationCenter.route) { launchSingleTop = true } }
    ) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerEnabled,
        drawerContent = {
            MgtikNavigationDrawerContent(
                currentRoute = route,
                onNavigate = { target ->
                    drawerScope.launch { drawerState.close() }
                    if (target != route) navController.navigateFromDrawer(target)
                },
                onSessionAction = { drawerScope.launch { drawerState.close() } },
                routerStatus = routerStatus,
                userManAvailability = serviceStates.userMan
            )
        }
    ) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showBottomBar) {
                    MgtikBottomNavigationBar(
                        navController = navController,
                        currentRoute = route
                    )
                }
            }
        ) { innerPadding ->
            // تدفق الشاشات كاملاً داخل NavHost: Splash -> Login/RouterSetup/Home
            Column(modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)) {
            if (showRouterBanner) {
                RouterStatusBanner(
                    status = routerStatus,
                    onRetry = routerStatusViewModel::retry,
                    onConfigure = openRouterSettings,
                    onOpenDiagnostics = { navController.navigate(Screen.ConnectionDiagnostics.route) { launchSingleTop = true } }
                )
            }
            if (routerUiVisibleHere) {
                val services by connectionStates.collectAsState()
                ps.mgtik.hotspot.ui.components.router.CloudStatusStrip(services) {
                    navController.navigate(Screen.OfflineQueue.route) { launchSingleTop = true }
                }
            }
            MgtikNavGraph(
                navController = navController,
                mgtikState = mgtikState,
                authViewModel = authViewModel,
                mgtikViewModel = mgtikViewModel,
                routerViewModel = routerViewModel,
                routerStatusViewModel = routerStatusViewModel,
                profilesViewModel = profilesViewModel,
                usersViewModel = usersViewModel,
                generationViewModel = generationViewModel,
                exportViewModel = exportViewModel,
                billingViewModel = billingViewModel,
                ordersViewModel = ordersViewModel,
                ownersViewModel = ownersViewModel,
                settingsViewModel = settingsViewModel,
                userManViewModel = userManViewModel,
                historyViewModel = historyViewModel,
                notificationViewModel = notificationViewModel,
                reportsViewModel = reportsViewModel,
                subscriptionsViewModel = subscriptionsViewModel,
                liveSessionsViewModel = liveSessionsViewModel,
                userWorkspaceViewModel = userWorkspaceViewModel,
                userDetailViewModel = userDetailViewModel,
                startDestination = Screen.Splash.route,
                // consumeWindowInsets: الشاشات التي تملك Scaffold/TopAppBar خاصاً بها لا تُضيف
                // مسافة شريط الحالة مرة ثانية فوق ما طُبّق هنا (كانت تظهر فجوة مزدوجة في الأعلى)
                // الشريط يتولى مسافة شريط الحالة حين يظهر؛ فلا تكررها الشاشات تحته
                modifier = Modifier.weight(1f).then(
                    if (showRouterBanner) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier
                ),
                onOpenNotifications = {
                    navController.navigate(Screen.NotificationCenter.route) {
                        launchSingleTop = true
                    }
                }
            )
            }
        }
    }
    } // ModalNavigationDrawer

    SessionActionDialogs(
        state = sessionState,
        onConfirm = sessionActionsViewModel::confirm,
        onDismiss = sessionActionsViewModel::dismiss
    )
    }
}

/**
 * نافذة توضيح إذن الإشعارات (Android 13+): تُعرض مرة واحدة ما دام الإذن غير ممنوح، ثم يطلب النظام الإذن عند «السماح».
 * إن رفضه المستخدم فقسم الإشعارات في الإعدادات يشرح الحجب ويفتح إعدادات النظام عند محاولة تفعيل الإشعار الدائم.
 */
@Composable
private fun NotificationPermissionPrompt(prefs: AppPreferences) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var show by remember {
        mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !prefs.notificationPromptShown && !ps.mgtik.hotspot.data.notification.NotificationAccess.permissionGranted(context))
    }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    if (show) {
        ps.mgtik.hotspot.ui.components.PermissionInfoDialog(
            title = androidx.compose.ui.res.stringResource(R.string.notif_perm_title),
            text = androidx.compose.ui.res.stringResource(R.string.notif_perm_body),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.notif_perm_allow),
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.notif_perm_later),
            onConfirm = { prefs.notificationPromptShown = true; show = false; launcher.launch(Manifest.permission.POST_NOTIFICATIONS) },
            onDismiss = { prefs.notificationPromptShown = true; show = false }
        )
    }
}

/** يعرض تقرير آخر انهيار (إن وُجد) مع زر نسخ، ليُرسَل للمطوّر. يُحذف التقرير بالإغلاق. */
@androidx.compose.runtime.Composable
private fun CrashReportDialog() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var report by androidx.compose.runtime.remember { mutableStateOf(ps.mgtik.hotspot.core.stability.CrashReporting.pendingReport(context)) }
    val text = report ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { ps.mgtik.hotspot.core.stability.CrashReporting.clearReport(context); report = null },
        title = { androidx.compose.material3.Text("تقرير آخر انهيار") },
        text = {
            androidx.compose.material3.Text(
                text, style = MaterialTheme.typography.bodySmall,
                modifier = androidx.compose.ui.Modifier.heightIn(max = 360.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }) { androidx.compose.material3.Text("نسخ") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { ps.mgtik.hotspot.core.stability.CrashReporting.clearReport(context); report = null }) { androidx.compose.material3.Text("إغلاق") } }
    )
}