package ps.mgtik.hotspot.ui.navigation

import ps.mgtik.hotspot.ui.screens.modules.HotspotHomeScreen
import ps.mgtik.hotspot.ui.screens.modules.UserManHomeScreen
import ps.mgtik.hotspot.ui.screens.modules.SharedServicesHomeScreen

import ps.mgtik.hotspot.domain.model.NotificationTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.model.ProfileStatus
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SubscriptionStatus
import ps.mgtik.hotspot.ui.screens.*
import ps.mgtik.hotspot.ui.screens.splash.MgtikSplashScreen
import ps.mgtik.hotspot.ui.viewmodel.*

/** أقصى انتظار بعد نجاح الدخول لوصول إعداد الراوتر قبل الانتقال للرئيسية. */
private const val POST_LOGIN_TIMEOUT_MS = 8_000L
/** أقصى انتظار لقراءة الجلسة الحيّة الأولى قبل بدء إحصاءات مساحة المستخدم المؤجَّلة (لا تتأخر الإحصاءات إلى ما لا نهاية إن تعذّر الراوتر). */
private const val DEFERRED_STATS_MAX_WAIT_MS = 6_000L

/**
 * وجهة ما بعد السبلاش: غير مسجّل ← S1، وإلا الرئيسية دائماً.
 * حالة الراوتر وUser Manager وFirestore لا تحجب فتح التطبيق؛ تُعرض داخله.
 */
internal fun resolveStartRoute(isAuthenticated: Boolean): String =
    if (isAuthenticated) Screen.Overview.route else Screen.Login.route

/**
 * MgtikNavGraph - مخطط التوجيه المحدث لدعم دورة حياة الملاك والموزعين (§4.18) والإعدادات (§24).
 * تم الربط الكامل لكافة شاشات التكليف (S7-S11) وشاشة الإعدادات (S24).
 */
@Composable
fun MgtikNavGraph(
    navController: NavHostController,
    mgtikState: MgtikUiState,
    authViewModel: AuthViewModel,
    mgtikViewModel: MgtikViewModel,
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
    userWorkspaceViewModel: ps.mgtik.hotspot.ui.viewmodel.UserWorkspaceViewModel,
    userDetailViewModel: UserDetailViewModel,
    modifier: Modifier = Modifier,
    startDestination: String = Screen.Splash.route,
    onOpenNotifications: () -> Unit = {}
) {
    val authState by authViewModel.uiState.collectAsState()
    val billingState by billingViewModel.uiState.collectAsState()
    val ordersState by ordersViewModel.uiState.collectAsState()
    val notificationState by notificationViewModel.uiState.collectAsState()
    val subscriptionsState by subscriptionsViewModel.uiState.collectAsState()

    // انتهاء الجلسة (تسجيل خروج/انتهاء صلاحية): العودة لشاشة الدخول وتفريغ المكدّس؛ لا تنقّل أثناء الإقلاع (Splash يقرّر)
    val sessionAuthenticated = mgtikState.session.isAuthenticated
    LaunchedEffect(sessionAuthenticated, mgtikState.isInitialAuthChecked) {
        val current = navController.currentBackStackEntry?.destination?.route
        if (mgtikState.isInitialAuthChecked && !sessionAuthenticated &&
            current != null && current != Screen.Login.route && current != Screen.Splash.route
        ) {
            navController.navigate(Screen.Login.route) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier
    ) {
        // S0: شاشة البدء
        composable(Screen.Splash.route) {
            MgtikSplashScreen(
                isAuthChecked = mgtikState.isInitialAuthChecked,
                isRouterChecked = mgtikState.isInitialRouterChecked,
                isSyncChecked = mgtikState.isInitialSyncChecked,
                onSplashFinished = {
                    val startRoute = resolveStartRoute(mgtikState.session.isAuthenticated)
                    navController.navigate(startRoute) {
                        popUpTo(Screen.Splash.route) { inclusive = true }
                    }
                }
            )
        }

        // S1: تسجيل الدخول
        composable(Screen.Login.route) {
            val isAuthenticated = mgtikState.session.isAuthenticated
            // جاهز = مصادَق + وصل إعداد الراوتر (لتحديد S2 أو الرئيسية)
            val isReady = isAuthenticated && mgtikState.isInitialRouterChecked

            LaunchedEffect(isAuthenticated, isReady) {
                if (!isAuthenticated) return@LaunchedEffect
                if (!isReady) delay(POST_LOGIN_TIMEOUT_MS) // شبكة بطيئة: لا نحبس المستخدم على شاشة الدخول
                val route = resolveStartRoute(isAuthenticated = true)
                navController.navigate(route) {
                    popUpTo(Screen.Login.route) { inclusive = true }
                }
            }

            S1_LoginScreen(
                // أثناء الانتظار بين نجاح المصادقة والانتقال نُبقي حالة التحميل ظاهرة
                state = authState.copy(isLoading = authState.isLoading || isAuthenticated),
                onLogin = authViewModel::signIn,
                onInputChanged = authViewModel::clearError,
                onResetPassword = authViewModel::resetPassword,
                onResetDialogClosed = authViewModel::clearPasswordMessages
            )
        }

        // S12: دليل الملاك والموزعين
        composable(Screen.OwnerDirectory.route) {
            val ownerState by ownersViewModel.uiState.collectAsState()
            S12_OwnerDirectoryScreen(
                state = ownerState,
                onSearchQueryChanged = { ownersViewModel.onSearchQueryChanged(it) },
                onFilterChanged = ownersViewModel::setFilter,
                onSortChanged = ownersViewModel::setSort,
                onSelectOwner = { owner ->
                    navController.navigateSingle("${Screen.OwnerDetail.route}/${owner.ownerId}")
                },
                onOpenCreateOwner = { navController.navigateSingle(Screen.OwnerForm.route) },
                onMessageShown = ownersViewModel::clearMessages,
                onBack = { navController.popBackStack() }
            )
        }

        // S13: نموذج إضافة مالك
        composable(Screen.OwnerForm.route) {
            val ownerState by ownersViewModel.uiState.collectAsState()
            S13_OwnerFormSheet(
                isSaving = ownerState.isSaving,
                validationErrors = ownerState.validationErrors,
                errorMessageResId = ownerState.errorMessageResId,
                onFieldEdited = ownersViewModel::clearFieldError,
                onMessageShown = ownersViewModel::clearMessages,
                onSave = { name, phone -> ownersViewModel.createOwner(name, phone) },
                onBack = { navController.popBackStack() }
            )

            // الإنشاء الناجح حدث لمرة واحدة (لا يُعاد عند فتح النموذج ثانية كما كانت تفعل رسالة النجاح الدائمة)
            LaunchedEffect(Unit) {
                ownersViewModel.events.collect { event ->
                    if (event is OwnersEvent.OwnerCreated) navController.popBackStack()
                }
            }
        }

        // S13 (تعديل): نفس النموذج بقيم المالك الحالية؛ الحفظ الناجح يعيد لملفه
        composable(
            route = "${Screen.OwnerForm.route}/{ownerId}",
            arguments = listOf(navArgument("ownerId") { type = NavType.StringType })
        ) { backStackEntry ->
            val ownerId = backStackEntry.arguments?.getString("ownerId") ?: ""
            val ownerState by ownersViewModel.uiState.collectAsState()
            val owner = ownerState.ownersSummary.firstOrNull { it.ownerId == ownerId }
            if (owner != null) {
                S13_OwnerFormSheet(
                    isSaving = ownerState.isSaving,
                    validationErrors = ownerState.validationErrors,
                    errorMessageResId = ownerState.errorMessageResId,
                    onFieldEdited = ownersViewModel::clearFieldError,
                    onMessageShown = ownersViewModel::clearMessages,
                    onSave = { name, phone -> ownersViewModel.updateOwner(ownerId, name, phone) },
                    onBack = { navController.popBackStack() },
                    isEdit = true,
                    initialName = owner.name,
                    initialPhone = owner.phone
                )
            }
            LaunchedEffect(Unit) {
                ownersViewModel.events.collect { event ->
                    if (event is OwnersEvent.OwnerUpdated) navController.popBackStack()
                }
            }
        }

        // S14: ملف المالك المالي
        composable(
            route = "${Screen.OwnerDetail.route}/{ownerId}",
            arguments = listOf(navArgument("ownerId") { type = NavType.StringType })
        ) { backStackEntry ->
            val ownerId = backStackEntry.arguments?.getString("ownerId") ?: ""
            val ownerState by ownersViewModel.uiState.collectAsState()

            LaunchedEffect(ownerId) {
                ownersViewModel.selectOwner(ownerId)
            }

            if (ownerState.isLoading && ownerState.selectedOwnerWorkspace == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                ownerState.selectedOwnerWorkspace?.let { workspace ->
                    S14_OwnerDetailScreen(
                        workspace = workspace,
                        priceBook = ownerState.selectedOwnerPriceBook,
                        isSaving = ownerState.isSaving,
                        successMessageResId = ownerState.successMessageResId,
                        errorMessageResId = ownerState.errorMessageResId,
                        onMessageShown = ownersViewModel::clearMessages,
                        onSetOpeningBalance = { ownersViewModel.setOpeningBalance(workspace.ownerId, it) },
                        onRecordAdvance = { amount, notes -> ownersViewModel.recordAdvance(workspace.ownerId, amount, notes) },
                        onRefund = { amount -> ownersViewModel.refundFromCredit(workspace.ownerId, amount) },
                        onSettleFromCredit = ownersViewModel::settleDuesFromCredit,
                        onCollect = { amount, method -> ownersViewModel.collectPayment(amount, method) },
                        onVoidPayment = ownersViewModel::voidPayment,
                        onSetStatus = { status -> ownersViewModel.setStatus(workspace.ownerId, status) },
                        onEdit = { navController.navigateSingle("${Screen.OwnerForm.route}/${workspace.ownerId}") },
                        onGenerate = {
                            generationViewModel.preselectOwner(workspace.ownerId)
                            navController.navigateSingle(Screen.GeneratorWizard.route)
                        },
                        onOpenInvoice = { invoiceId -> navController.navigateSingle("${Screen.InvoiceDetail.route}/$invoiceId") },
                        onArchive = { ownersViewModel.archiveOwner(workspace.ownerId) },
                        onBack = { navController.popBackStack() }
                    )
                } ?: Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.owner_load_failed))
                }

            }

            // بعد الأرشفة يعود المستخدم للدليل (يختفي منه المالك المؤرشف) وتظهر رسالة النجاح هناك.
            // خارج الشرط أعلاه كي لا يتوقف المُجمِّع أثناء حالة التحميل فيضيع الحدث.
            LaunchedEffect(Unit) {
                ownersViewModel.events.collect { event ->
                    if (event is OwnersEvent.OwnerArchived) navController.popBackStack()
                }
            }
        }

        // S2: إعدادات الراوتر
        composable(Screen.RouterSetup.route) {
            // أول تشغيل: S2 هي الوجهة الوحيدة في المكدّس فلا رجوع، وبعد الحفظ نتقدّم للرئيسية.
            // من الإعدادات (S24): رجوع عادي بعد الحفظ.
            val canNavigateBack = navController.previousBackStackEntry != null
            S2_RouterSetupScreen(
                viewModel = routerViewModel,
                canNavigateBack = canNavigateBack,
                onBack = { navController.popBackStack() },
                onSaved = {
                    if (canNavigateBack) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(Screen.Overview.route) {
                            popUpTo(navController.graph.id) { inclusive = true }
                        }
                    }
                }
            )
        }

        // S35: تشخيص الاتصال
        composable(Screen.ConnectionDiagnostics.route) {
            S35_ConnectionDiagnosticsScreen(
                viewModel = routerStatusViewModel,
                onBack = { navController.popBackStack() }
            )
        }

        // مركز العمليات: المراقبة والتشخيص فقط؛ أدوات التنفيذ وجهة مستقلة.
        composable(Screen.OperationsCenter.route) {
            ps.mgtik.hotspot.ui.screens.ops.OperationsCenterScreen(
                routerStatusViewModel = routerStatusViewModel,
                onBack = { navController.popBackStack() },
                onOpenConnectionDiagnostics = { navController.navigate(Screen.ConnectionDiagnostics.route) { launchSingleTop = true } },
                onOpenExecutionTools = { templateId, correlationId ->
                    val route = buildString {
                        append(Screen.ExecutionTools.route).append("?tab=").append(if (templateId == null && correlationId == null) 0 else 2)
                        templateId?.let { append("&templateId=").append(android.net.Uri.encode(it)) }
                        correlationId?.let { append("&correlationId=").append(android.net.Uri.encode(it)) }
                    }
                    navController.navigate(route) { launchSingleTop = true }
                }
            )
        }

        // توافق مع الروابط القديمة إلى Terminal: تُحوَّل إلى الشاشة المنقولة دون نسخها.
        composable("${Screen.OperationsCenter.route}/terminal") {
            ps.mgtik.hotspot.ui.screens.ops.ExecutionToolsScreen(
                routerStatusViewModel = routerStatusViewModel,
                initialTab = 2,
                onBack = { navController.popBackStack() },
                onOpenRouterLogs = { startedAtMs ->
                    SmartLogsHint.requestAround(startedAtMs)
                    navController.navigate(Screen.Logs.route) { launchSingleTop = true }
                },
                onOpenTaskOwner = { link -> navController.navigateToTaskOwner(link) }
            )
        }

        // أدوات التنفيذ: المهام والسكربتات والطرفية، كل واحدة تستخدم الشاشة الحالية نفسها.
        composable(
            route = "${Screen.ExecutionTools.route}?tab={tab}&templateId={templateId}&correlationId={correlationId}",
            arguments = listOf(
                navArgument("tab") { type = NavType.IntType; defaultValue = 0 },
                navArgument("templateId") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("correlationId") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { entry ->
            ps.mgtik.hotspot.ui.screens.ops.ExecutionToolsScreen(
                routerStatusViewModel = routerStatusViewModel,
                initialTab = entry.arguments?.getInt("tab") ?: 0,
                templateId = entry.arguments?.getString("templateId"),
                correlationId = entry.arguments?.getString("correlationId"),
                onBack = { navController.popBackStack() },
                onOpenRouterLogs = { startedAtMs ->
                    SmartLogsHint.requestAround(startedAtMs)
                    navController.navigate(Screen.Logs.route) { launchSingleTop = true }
                },
                onOpenTaskOwner = { link -> navController.navigateToTaskOwner(link) }
            )
        }

        // S32: إعداد واتصال User Manager
        composable(Screen.UserManSetup.route) {
            // مسار الإقلاع (S32 أول وجهة): عند ثبوت جاهزية User Manager نعيد حسم الوجهة عبر بوابة الإقلاع
            S32_UserManSetupScreen(
                viewModel = userManViewModel,
                onBack = { navController.popBackStack() },
                onOpenRouterSetup = { navController.navigate(Screen.RouterSetup.route) { launchSingleTop = true } }
            )
        }

        // S24: الإعدادات العامة
        composable(Screen.Settings.route) {
            S24_SettingsScreen(
                onBack = { navController.popBackStack() },
                viewModel = settingsViewModel,
                userManViewModel = userManViewModel,
                onNavigateToRouterSetup = { navController.navigate(Screen.RouterSetup.route) { launchSingleTop = true } },
                onOpenUserManSetup = { navController.navigate(Screen.UserManSetup.route) { launchSingleTop = true } },
                authState = authState,
                onChangePassword = authViewModel::changePassword,
                onPasswordDialogClosed = authViewModel::clearPasswordMessages
            )
        }
        
        // S17: باقات السرعة
        composable(Screen.Profiles.route) {
            S17_ProfilesScreen(
                viewModel = profilesViewModel,
                onBack = { navController.popBackStack() },
                onOpenCategories = { navController.navigateSingle(Screen.ProfileCategory.route) },
                onOpenClassifications = { navController.navigateSingle(Screen.ProfileClassification.route) },
                onOpenUmProfiles = { navController.navigate("${Screen.UmProfiles.route}?focus=") { launchSingleTop = true } },
                onOpenUmLimitations = { navController.navigate("${Screen.UmLimitations.route}?focus=") { launchSingleTop = true } },
                onOpenProfile = { id -> navController.navigate("${Screen.ProfileDetail.route}/$id") { launchSingleTop = true } }
            )
        }

        // S34: User Manager Profiles كمكوّن مستقل (§5)
        composable(
            route = "${Screen.UmProfiles.route}?focus={focus}",
            arguments = listOf(navArgument("focus") { type = NavType.StringType; defaultValue = "" })
        ) { entry ->
            val vm = androidx.hilt.navigation.compose.hiltViewModel<ps.mgtik.hotspot.ui.viewmodel.UmComponentsViewModel>()
            S34_UmProfilesScreen(
                viewModel = vm,
                initialQuery = android.net.Uri.decode(entry.arguments?.getString("focus") ?: ""),
                onBack = { navController.popBackStack() },
                onOpenLimitation = { n -> navController.navigate("${Screen.UmLimitations.route}?focus=${android.net.Uri.encode(n)}") { launchSingleTop = true } }
            )
        }

        // S33: User Manager Limitations كمكوّن مستقل (§6)
        composable(
            route = "${Screen.UmLimitations.route}?focus={focus}",
            arguments = listOf(navArgument("focus") { type = NavType.StringType; defaultValue = "" })
        ) { entry ->
            val vm = androidx.hilt.navigation.compose.hiltViewModel<ps.mgtik.hotspot.ui.viewmodel.UmComponentsViewModel>()
            S33_UmLimitationsScreen(
                viewModel = vm,
                initialQuery = android.net.Uri.decode(entry.arguments?.getString("focus") ?: ""),
                onBack = { navController.popBackStack() },
                onOpenProfile = { n -> navController.navigate("${Screen.UmProfiles.route}?focus=${android.net.Uri.encode(n)}") { launchSingleTop = true } }
            )
        }

        // S17D: صفحة تفاصيل الباقة (بيانات إدارية + تشغيلية + تجارية، وكل إجراءات الباقة)
        composable(
            route = "${Screen.ProfileDetail.route}/{profileId}",
            arguments = listOf(navArgument("profileId") { type = NavType.StringType })
        ) { backStackEntry ->
            S17b_ProfileDetailScreen(
                profileId = backStackEntry.arguments?.getString("profileId") ?: "",
                viewModel = profilesViewModel,
                onBack = { navController.popBackStack() },
                onOpenUmProfile = { n -> navController.navigate("${Screen.UmProfiles.route}?focus=${android.net.Uri.encode(n)}") { launchSingleTop = true } },
                onOpenUmLimitation = { n -> navController.navigate("${Screen.UmLimitations.route}?focus=${android.net.Uri.encode(n)}") { launchSingleTop = true } }
            )
        }

        // S18: فئات الباقات (كان معرّفاً في Screen.kt لكن غير مسجَّل هنا، فلم تكن الشاشة قابلة للوصول إطلاقاً)
        composable(Screen.ProfileCategory.route) {
            S18_ProfileCategoryScreen(
                viewModel = profilesViewModel,
                onBack = { navController.popBackStack() }
            )
        }

        // S19: تصنيف الباقات (نفس حالة S18 — غير مسجَّلة سابقاً)
        composable(Screen.ProfileClassification.route) {
            S19_ProfileClassificationScreen(
                viewModel = profilesViewModel,
                onBack = { navController.popBackStack() }
            )
        }

        // S7: لوحة الفوترة (الاشتراكات: البطاقة تفتح التفاصيل؛ الإنشاء والعمليات في S27/S28)
        composable(Screen.BillingDashboard.route) {
            S7_BillingDashboardScreen(
                onBack = { navController.popBackStack() },
                state = mgtikState,
                onRouterShutdown = { powerViewModel.execute(ps.mgtik.hotspot.ui.viewmodel.RouterPowerAction.SHUTDOWN) },
                onRouterReboot = { powerViewModel.execute(ps.mgtik.hotspot.ui.viewmodel.RouterPowerAction.REBOOT) },
                routerPowerBusy = powerState.busy,
                routerPowerMessage = powerState.message,
                onRouterPowerMessageShown = powerViewModel::consumeMessage,
                successMessageResId = subscriptionsState.successMessageResId ?: subscriptionsState.warningMessageResId,
                errorMessageResId = subscriptionsState.errorMessageResId,
                onMessageShown = subscriptionsViewModel::clearMessages,
                onOpenCreateSubscription = { navController.navigateSingle(Screen.SubscriptionForm.route + "/finance") },
                onSelectSubscription = { sub -> navController.navigateSingle("${Screen.SubscriptionDetail.route}/${sub.id}?scope=FINANCE") },
                onSelectInvoice = { inv -> navController.navigateSingle("${Screen.InvoiceDetail.route}/${inv.id}") },
                onSelectOrder = { ord -> navController.navigateSingle("${Screen.OrderDetail.route}/${ord.id}") },
                onPeriodSelected = mgtikViewModel::selectBillingPeriod
            )
        }

        // S27: اشتراك جديد
        // المسار الثاني: بيع اشتراك لحساب موجود على الراوتر (النموذج معبأ)
        listOf(Screen.SubscriptionForm.route, "${Screen.SubscriptionForm.route}/finance", "${Screen.SubscriptionForm.route}/user-manager", "${Screen.SubscriptionForm.route}/link?user={user}&source={source}&name={name}&phone={phone}").forEach { formRoute ->
        composable(
            route = formRoute,
            arguments = listOf("user", "source", "name", "phone").map { key ->
                navArgument(key) { type = NavType.StringType; nullable = true; defaultValue = null }
            }
        ) { entry ->
            val managerOnly = formRoute.endsWith("/user-manager")
            val routerViewModel: ps.mgtik.hotspot.ui.screens.SubscribersViewModel = androidx.hilt.navigation.compose.hiltViewModel()
            val directory by routerViewModel.directory.collectAsState()
            if (!managerOnly) LaunchedEffect(Unit) { routerViewModel.refresh() }
            val prefill = entry.arguments?.getString("user")?.takeIf { it.isNotBlank() }?.let { user ->
                ps.mgtik.hotspot.ui.screens.SubscriptionPrefill(
                    username = user,
                    source = ps.mgtik.hotspot.domain.model.AccountSource.fromWire(entry.arguments?.getString("source")),
                    customerName = entry.arguments?.getString("name").orEmpty(),
                    phone = entry.arguments?.getString("phone").orEmpty()
                )
            }
            val profilesState by profilesViewModel.uiState.collectAsState()
            // الاشتراك لا يُنشأ إلا على باقة فئتها مصنّفة SUBSCRIPTION (الباقة ترث تصنيف فئتها)
            val activeProfiles = profilesState.profiles.map { it.profile }.filter {
                it.status == ProfileStatus.ACTIVE && it.id.isNotBlank() &&
                    ps.mgtik.hotspot.domain.usecase.SystemClassRules.classOf(it, profilesState.categories) == ps.mgtik.hotspot.domain.model.SystemClass.SUBSCRIPTION
            }
            // بعد نجاح الإنشاء: افتح تفاصيل الاشتراك واستبدل النموذج بها (لا عودة إلى نموذج مملوء)
            LaunchedEffect(subscriptionsState.createdId) {
                val createdId = subscriptionsState.createdId
                if (createdId != null) {
                    subscriptionsViewModel.consumeCreated()
                    navController.navigate("${Screen.SubscriptionDetail.route}/$createdId?scope=${subscriptionsState.createdSource?.name ?: "ALL"}") {
                        popUpTo(formRoute) { inclusive = true }
                    }
                }
            }
            S27_SubscriptionFormScreen(
                profiles = activeProfiles,
                retailPrices = ps.mgtik.hotspot.domain.usecase.CategoryRules.retailPrices(activeProfiles, profilesState.categories),
                isCreating = subscriptionsState.isCreating,
                errorResId = subscriptionsState.createErrorResId,
                onSubmit = { draft, subscriptionId -> subscriptionsViewModel.create(draft, subscriptionId) },
                onBack = { navController.popBackStack() },
                directory = directory.takeUnless { managerOnly },
                prefill = prefill,
                chooseSource = !managerOnly
            )
        }
        }

        // دليل المشتركين الموحد: يعرض اشتراكات UM وPPPoE وHotspot المحفوظة في سجل الاشتراكات.
        composable(Screen.Subscribers.route) {
            val subscribersViewModel: ps.mgtik.hotspot.ui.screens.SubscribersViewModel = androidx.hilt.navigation.compose.hiltViewModel()
            val routerDirectory by subscribersViewModel.directory.collectAsState()
            val routerReadFailed by subscribersViewModel.directoryReadFailed.collectAsState()
            LaunchedEffect(Unit) { subscribersViewModel.refresh() }
            ps.mgtik.hotspot.ui.screens.S55_SubscribersScreen(
                subscriptions = mgtikState.subscriptions,
                phoneKey = subscribersViewModel::phoneKey,
                onOpenSubscription = { id ->
                    val source = mgtikState.subscriptions.firstOrNull { it.id == id }?.source?.name ?: "ALL"
                    navController.navigateSingle("${Screen.SubscriptionDetail.route}/$id?scope=$source")
                },
                onNew = { navController.navigateSingle(Screen.SubscriptionForm.route) },
                onBack = { navController.popBackStack() },
                routerDirectory = routerDirectory,
                routerReadFailed = routerReadFailed,
                onLinkAccount = { account ->
                    val route = "${Screen.SubscriptionForm.route}/link?user=${android.net.Uri.encode(account.name)}&source=${account.source.wire}&name=&phone="
                    navController.navigateSingle(route)
                }
            )
        }

        // S28: تفاصيل الاشتراك
        composable(
            route = "${Screen.SubscriptionDetail.route}/{subscriptionId}?scope={scope}",
            arguments = listOf(navArgument("subscriptionId") { type = NavType.StringType }, navArgument("scope") { type = NavType.StringType; defaultValue = "ALL" })
        ) { backStackEntry ->
            val subscriptionId = backStackEntry.arguments?.getString("subscriptionId") ?: ""
            LaunchedEffect(subscriptionId) { subscriptionsViewModel.select(subscriptionId) }
            DisposableEffect(subscriptionId) { onDispose { subscriptionsViewModel.clearSelection() } }
            S27_SubscriptionDetailScreen(
                subscription = mgtikState.subscriptions.firstOrNull { it.id == subscriptionId },
                state = subscriptionsState,
                onRenew = { subscriptionsViewModel.renew(subscriptionId) },
                onSuspend = { subscriptionsViewModel.suspend(subscriptionId) },
                onResume = { subscriptionsViewModel.resume(subscriptionId) },
                onCancel = { subscriptionsViewModel.cancel(subscriptionId) },
                onRetrySync = { subscriptionsViewModel.retrySync(subscriptionId) },
                onRefreshRouter = { subscriptionsViewModel.refreshFromRouter(subscriptionId) },
                onRecordPayment = { invoiceId, amount, method -> subscriptionsViewModel.recordPayment(subscriptionId, invoiceId, amount, method) },
                onVoidPayment = { paymentId -> subscriptionsViewModel.voidPayment(subscriptionId, paymentId) },
                onMessageShown = subscriptionsViewModel::clearMessages,
                onBack = { navController.popBackStack() }
            )
        }

        // S8: قائمة الطلبات
        composable(Screen.OrdersList.route) {
            S8_OrdersListScreen(
                orders = mgtikState.orders,
                onSelectOrder = { ord -> navController.navigateSingle("${Screen.OrderDetail.route}/${ord.id}") },
                onBack = { navController.popBackStack() }
            )
        }

        // S9: تفاصيل الطلب
        composable(
            route = "${Screen.OrderDetail.route}/{orderId}",
            arguments = listOf(navArgument("orderId") { type = NavType.StringType })
        ) { backStackEntry ->
            val orderId = backStackEntry.arguments?.getString("orderId") ?: ""
            
            LaunchedEffect(orderId) {
                ordersViewModel.selectOrder(orderId)
            }

            // لا نعرض إلا الطلب المطابق للمعرّف الحالي (لا بقايا طلب سابق)
            val order = ordersState.selectedOrder?.takeIf { it.id == orderId }
            if (order != null) {
                // الفاتورة المرتبطة بالطلب من الحالة المركزية الحية (لا null ثابتة)
                val orderInvoice = mgtikState.invoices.firstOrNull { it.id == order.invoiceId || it.orderId == orderId }
                S9_OrderDetailScreen(
                    order = order,
                    batches = ordersState.selectedOrderBatches,
                    invoice = orderInvoice,
                    owners = mgtikState.owners,
                    isProcessing = ordersState.isProcessing,
                    successMessageResId = ordersState.successMessageResId,
                    errorMessageResId = ordersState.errorMessageResId,
                    onMessageShown = ordersViewModel::clearMessages,
                    onBack = { navController.popBackStack() },
                    // إصدار الفاتورة يتم بإغلاق الطلب (المسار المعتمد في CloseOrderUseCase)
                    onIssueInvoice = { ordersViewModel.closeOrder(it) },
                    onCancelOrder = ordersViewModel::cancelDraftOrder,
                    onReopenOrder = ordersViewModel::reopenOrder,
                    onRetryBilling = ordersViewModel::retryBilling,
                    onCorrectOwner = ordersViewModel::correctOwner,
                    onOpenInvoice = { inv -> navController.navigateSingle("${Screen.InvoiceDetail.route}/${inv.id}") },
                    onOpenBatch = { batch -> navController.navigateSingle("${Screen.GenerationResult.route}/${batch.id}") }
                )
            } else if (ordersState.isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                MissingDestinationContent(
                    messageResId = R.string.order_not_found,
                    onBack = { navController.popBackStack() }
                )
            }
        }

        // S10: قائمة الفواتير
        composable(Screen.InvoicesList.route) {
            S10_InvoicesListScreen(
                invoices = mgtikState.invoices,
                isLoading = !mgtikState.isInitialSyncChecked,
                onSelectInvoice = { inv -> navController.navigateSingle("${Screen.InvoiceDetail.route}/${inv.id}") },
                onBack = { navController.popBackStack() }
            )
        }

        // S11: تفاصيل الفاتورة
        composable(
            route = "${Screen.InvoiceDetail.route}/{invoiceId}",
            arguments = listOf(navArgument("invoiceId") { type = NavType.StringType })
        ) { backStackEntry ->
            val invoiceId = backStackEntry.arguments?.getString("invoiceId") ?: ""
            val invoice = mgtikState.invoices.find { it.id == invoiceId }

            // ننظّف رسائل عملية سابقة عند فتح فاتورة جديدة
            if (invoice != null) {
                // الدفعات ودفعات الطلب تُتابَع لهذه الفاتورة فتنعكس أي عملية فوراً على التفاصيل وملف PDF
                LaunchedEffect(invoice.id) { billingViewModel.observeInvoice(invoice); billingViewModel.loadInvoiceEvents(invoice.id) }
                S11_InvoiceDetailScreen(
                    invoice = invoice,
                    payments = billingState.invoicePayments,
                    events = billingState.selectedInvoiceEvents,
                    pdf = billingState.pdf,
                    isProcessing = billingState.isLoading,
                    successMessageResId = billingState.successMessageResId,
                    errorMessageResId = billingState.errorMessageResId,
                    onMessageShown = billingViewModel::clearMessages,
                    onRecordPayment = { amount, method -> billingViewModel.recordPayment(invoiceId, amount, method) },
                    onApplyCredit = { amount -> billingViewModel.applyCredit(invoiceId, amount) },
                    onApplyDiscount = { type, value -> billingViewModel.applyDiscount(invoiceId, type, value) },
                    onCancelInvoice = { force, res -> billingViewModel.cancelInvoice(invoiceId, force, res) },
                    onReopen = { billingViewModel.reopenInvoice(invoiceId) },
                    onVoidPayment = { p, reason -> billingViewModel.voidPayment(p.id, reason) },
                    onRefundPayment = { p, amount -> billingViewModel.refundPayment(p.id, amount) },
                    onSetDueDate = { millis -> billingViewModel.setDueDate(invoiceId, millis) },
                    onPreparePdf = { billingViewModel.preparePdf(invoice) },
                    onClearPdf = billingViewModel::clearPdf,
                    onBack = { navController.popBackStack() }
                )
            } else if (!mgtikState.isInitialSyncChecked) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                // كانت الشاشة تبقى فارغة تماماً عند فاتورة غير موجودة
                MissingDestinationContent(
                    messageResId = R.string.invoice_not_found,
                    onBack = { navController.popBackStack() }
                )
            }
        }

        // S3: نظرة عامة — كانت إحدى تبويبات الشريط السفلي الخمسة، وكانت غير مسجَّلة إطلاقاً
        // (الضغط عليها كان يعطّل التطبيق بخطأ "destination not found").
        composable(Screen.Overview.route) {
            val usersState by usersViewModel.uiState.collectAsState()
            val liveState by liveSessionsViewModel.uiState.collectAsState()
            // نفس ViewModel قائمة الدعم: مستمع واحد فقط يغذي القائمة والمؤشرات في لوحة Overview.
            val supportTicketsViewModel: ps.mgtik.hotspot.ui.viewmodel.SupportTicketsViewModel = androidx.hilt.navigation.compose.hiltViewModel()
            val supportTicketsState by supportTicketsViewModel.uiState.collectAsState()
            // تحديث دوري للمتصلين ما دامت نظرة عامة مرئية فقط
            ps.mgtik.hotspot.ui.components.live.LiveSessionsPolling(liveSessionsViewModel)
            // ساعة الراوتر وعدد Logs والنسخ الاحتياطية: قراءات فعلية بالاتصال المركزي، وتتوقف بإخفاء الشاشة
            val insightsViewModel: ps.mgtik.hotspot.ui.viewmodel.OverviewInsightsViewModel = androidx.hilt.navigation.compose.hiltViewModel()
            val insightsState by insightsViewModel.uiState.collectAsState()
            ps.mgtik.hotspot.ui.components.live.OverviewInsightsPolling(insightsViewModel)
            // مركز التشخيص: مستمعات على تدفقات موجودة (RouterStatus وRoom) بلا طلبات جديدة للراوتر
            val hubViewModel: ps.mgtik.hotspot.ui.viewmodel.OverviewHubViewModel = androidx.hilt.navigation.compose.hiltViewModel()
            val hubState by hubViewModel.uiState.collectAsState()
            val powerViewModel: ps.mgtik.hotspot.ui.viewmodel.OverviewPowerViewModel = androidx.hilt.navigation.compose.hiltViewModel()
            val powerState by powerViewModel.state.collectAsState()
            // استهلاك آخر 24 ساعة من خانات Room المخزَّنة (محرك الاستهلاك نفسه الذي تعرضه S43)
            val usageViewModel: ps.mgtik.hotspot.ui.viewmodel.UsageStatsViewModel = androidx.hilt.navigation.compose.hiltViewModel()
            val usageState by usageViewModel.state.collectAsState()
            S3_OverviewScreen(
                state = mgtikState,
                onNavigateToRouterSetup = { navController.navigateSingle(Screen.RouterSetup.route) },
                onNavigateToGenerator = { navController.navigateToRoot(Screen.GeneratorWizard.route) },
                onNavigateToProfiles = { navController.navigateToRoot(Screen.Profiles.route) },
                onNavigateToSearch = { navController.navigateSingle(Screen.UsersSearch.route) },
                onOpenNotifications = onOpenNotifications,
                onOpenQueue = { navController.navigate(Screen.OfflineQueue.route) { launchSingleTop = true } },
                onRefresh = { mgtikViewModel.refreshCloudData(); liveSessionsViewModel.refresh(); insightsViewModel.refresh(); supportTicketsViewModel.retry() },
                // المراقبة العامة: المتصلون ← بحث المتصلين (S15)، والاشتراكات/المدفوعات/الدخل ← المالية والفوترة (S7)
                onOpenActiveUsers = { navController.navigate(Screen.ActiveUsers.route) { launchSingleTop = true } },
                liveSessions = liveState,
                insights = insightsState,
                hub = hubState,
                usage = usageState,
                onLiveCount = hubViewModel::onLiveCount,
                onOpenDiagnostics = { navController.navigate(Screen.ConnectionDiagnostics.route) { launchSingleTop = true } },
                onOpenGenerationHistory = { navController.navigate(Screen.HistoryBatches.route) { launchSingleTop = true } },
                onOpenUsageStats = { navController.navigate(Screen.UsageStats.route) { launchSingleTop = true } },
                onSyncRouterClock = { insightsViewModel.syncClock() },
                onOpenNtp = { navController.navigate("${Screen.NetworkServicesCenter.route}/NTP") { launchSingleTop = true } },
                onClockSyncShown = { insightsViewModel.consumeClockSync() },
                onOpenLogs = { navController.navigate(Screen.Logs.route) { launchSingleTop = true } },
                onOpenUmBackups = { navController.navigate("${Screen.BackupCenter.route}/UM_DATABASE") { launchSingleTop = true } },
                onSpeedTest = { navController.navigate("${Screen.NetworkCenter.route}/speed") { launchSingleTop = true } },
                onOpenSubscriptionsOverview = { navController.navigate(Screen.BillingDashboard.route) { launchSingleTop = true } },
                onOpenFinancials = { navController.navigate(Screen.BillingDashboard.route) { launchSingleTop = true } },
                // الوصول السريع: وجهات مسجَّلة فعلاً في هذا المخطط
                onOpenUsersManagement = { navController.navigateToRoot(Screen.UserManagement.route) },
                onOpenInvoices = { navController.navigate(Screen.InvoicesList.route) { launchSingleTop = true } },
                onOpenReports = { navController.navigate(Screen.Reports.route) { launchSingleTop = true } },
                onOpenSupport = { navController.navigate(Screen.SupportTickets.route) { launchSingleTop = true } },
                supportTickets = supportTicketsState,
                onOpenSupportTicket = { id -> navController.navigateSingle("${Screen.SupportTicketDetail.route}/${android.net.Uri.encode(id)}") },
                // إجراءات سريعة: نماذج التنفيذ الموجودة نفسها (لا منطق مكرر)
                onCreateSingleUser = { navController.navigate(Screen.UserCreate.route) { launchSingleTop = true } },
                onCreateMonthlySubscription = { navController.navigate(Screen.SubscriptionForm.route + "/user-manager") { launchSingleTop = true } },
                onAddProfile = {
                    profilesViewModel.openCreateDialog() // يفتح حوار الإنشاء نفسه في S17
                    navController.navigate(Screen.Profiles.route) { launchSingleTop = true }
                },
                onAddCategory = {
                    profilesViewModel.openCreateCategoryDialog() // يفتح حوار الإنشاء نفسه في S18
                    navController.navigate(Screen.ProfileCategory.route) { launchSingleTop = true }
                },
                // الفاتورة تُصدَر بإغلاق طلب مسودة (S9 ← CloseOrderUseCase)؛ لا مسار إصدار مستقل خارج الطلب
                onIssueInvoice = { navController.navigate(Screen.OrdersList.route) { launchSingleTop = true } },
                onSyncUsers = usersViewModel::syncWithRouter,
                isSyncingUsers = usersState.isSyncing,
                syncSuccessResId = usersState.successMessageResId,
                syncErrorResId = usersState.errorMessageResId,
                onSyncMessageShown = usersViewModel::clearMessages,
                unreadNotificationsCount = notificationState.unreadCount
            )
        }

        // S4 → S5 → S6 → التصدير. التنفيذ يعمل في الخلفية (WorkManager) ويُستأنف بعد إغلاق التطبيق،
        // لذا S5 وS6 تُفتحان بمعرّف (تنفيذ/دفعة) وتقرآن حالتهما من Room.
        composable(Screen.GeneratorWizard.route) {
            val genState by generationViewModel.uiState.collectAsState()
            // مالك مُختار مسبقاً من ملفه (يُستهلك مرة واحدة)
            val initialOwnerId = remember { generationViewModel.consumePreselectedOwner() }
            S4_GeneratorWizardScreen(
                onBack = { navController.popBackStack() },
                state = mgtikState,
                generationState = genState,
                initialOwnerId = initialOwnerId,
                onStartGeneration = { profile, input -> generationViewModel.startGeneration(profile, input) },
                onFieldEdited = generationViewModel::clearFieldError,
                onProfileSelected = generationViewModel::observePricing,
                defaultsFor = generationViewModel::defaultsFor
            )
            // التسجيل المحلي نجح (معرّف حقيقي) ⇒ انتقل لشاشة التقدم، حدث لمرة واحدة
            LaunchedEffect(Unit) {
                generationViewModel.events.collect { event ->
                    if (event is GenerationEvent.Started) navController.navigateSingle("${Screen.ExecutionProgress.route}/${event.executionId}")
                }
            }
        }

        composable(
            route = "${Screen.ExecutionProgress.route}/{executionId}",
            arguments = listOf(navArgument("executionId") { type = NavType.StringType })
        ) { backStackEntry ->
            val executionId = backStackEntry.arguments?.getString("executionId") ?: ""
            val genState by generationViewModel.uiState.collectAsState()
            LaunchedEffect(executionId) { generationViewModel.observeExecution(executionId) }

            val execution = genState.activeExecution?.takeIf { it.executionId == executionId }
            if (execution != null) {
                S5_ExecutionProgressScreen(
                    execution = execution,
                    batch = genState.activeBatch?.takeIf { it.id == execution.contextId },
                    failureReasons = genState.failureReasons,
                    onCancel = { generationViewModel.cancel(executionId) },
                    onRetry = { generationViewModel.retry(executionId) },
                    onBackToOverview = {
                        navController.returnToOverview()
                    }
                )
                // اكتمل ⇒ النتيجة (يستبدل التقدم في المكدّس فلا يعود إليه المستخدم بزر الرجوع)
                LaunchedEffect(execution.status) {
                    if (execution.status == ExecutionStatus.COMPLETED && !execution.contextId.isNullOrBlank()) {
                        navController.navigate("${Screen.GenerationResult.route}/${execution.contextId}") {
                            popUpTo("${Screen.ExecutionProgress.route}/{executionId}") { inclusive = true }
                        }
                    }
                }
            } else if (genState.executionResolved) {
                MissingDestinationContent(R.string.execution_not_found) { navController.popBackStack() }
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            GenerationErrorHost(genState.errorMessageResId, generationViewModel::consumeError)
        }

        composable(
            route = "${Screen.GenerationResult.route}/{batchId}",
            arguments = listOf(navArgument("batchId") { type = NavType.StringType })
        ) { backStackEntry ->
            val batchId = backStackEntry.arguments?.getString("batchId") ?: ""
            val genState by generationViewModel.uiState.collectAsState()
            LaunchedEffect(batchId) { generationViewModel.observeBatch(batchId) }

            val batch = genState.activeBatch?.takeIf { it.id == batchId }
            if (batch != null) {
                S6_GenerationResultScreen(
                    batch = batch,
                    failureReasons = genState.failureReasons,
                    onExport = { navController.navigateSingle("${Screen.VoucherPrintStudio.route}/${batch.id}") },
                    onOpenOrderDetail = { navController.navigateSingle("${Screen.OrderDetail.route}/${batch.orderId}") },
                    onDone = {
                        generationViewModel.resetState()
                        navController.returnToOverview()
                    }
                )
            } else if (genState.batchResolved) {
                MissingDestinationContent(R.string.batch_not_found) { navController.popBackStack() }
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            GenerationErrorHost(genState.errorMessageResId, generationViewModel::consumeError)
        }

        // تصدير دفعة كاملة (PDF / TXT)
        composable(
            route = "${Screen.VoucherPrintStudio.route}/{batchId}",
            arguments = listOf(navArgument("batchId") { type = NavType.StringType })
        ) { backStackEntry ->
            VoucherExportScreen(
                viewModel = exportViewModel,
                batchId = backStackEntry.arguments?.getString("batchId") ?: "",
                onBack = { navController.popBackStack() }
            )
        }

        // S15: البحث في المتصلين — كانت غير مسجَّلة
        composable(Screen.UsersSearch.route) {
            // المتصلون الآن من الراوتر (User Manager + Hotspot) عبر نفس مصدر شاشة الجلسات الحية وOverview، لا من Firestore
            val liveState by liveSessionsViewModel.uiState.collectAsState()
            ps.mgtik.hotspot.ui.components.live.LiveSessionsPolling(liveSessionsViewModel)
            S15_UsersSearchScreen(
                state = mgtikState,
                sessions = liveState.active,
                onBack = { navController.popBackStack() },
                onKickSession = liveSessionsViewModel::disconnectActive
            )
        }

        // S16: إدارة المشتركين — كانت غير مسجَّلة (التبويب الوحيد من شاشات المستخدمين القابل للوصول كان S12 الملاك)
        composable(Screen.UmGenerate.route) {
            UmLocalGenerationScreen(
                onBack = { navController.popBackStack() },
                onStarted = { executionId ->
                    navController.navigate("${Screen.ExecutionProgress.route}/$executionId") { launchSingleTop = true }
                }
            )
        }

        composable(Screen.UmUsers.route) {
            UmUsersScreen(
                onBack = { navController.popBackStack() },
                onOpenCleanup = { navController.navigate(Screen.UmCleanup.route) { launchSingleTop = true } }
            )
        }

        composable(Screen.UmArchive.route) {
            UmArchiveScreen(onBack = { navController.popBackStack() })
        }

        composable(Screen.UserManagement.route) {
            val profilesState by profilesViewModel.uiState.collectAsState()
            S16_UsersManagementScreen(
                viewModel = usersViewModel,
                owners = mgtikState.owners,
                ownerNameIndex = mgtikState.allOwners,
                onOpenArchive = { navController.navigate(Screen.HistoricalUsersArchive.route) { launchSingleTop = true } },
                onEditUser = { uuid -> navController.navigate("${Screen.UserEdit.route}/$uuid") { launchSingleTop = true } },
                onOpenUser = { uuid -> navController.navigate("${Screen.UserDetail.route}/$uuid") { launchSingleTop = true } },
                onCreateUser = { navController.navigate(Screen.UserCreate.route) { launchSingleTop = true } },
                onOpenQueue = { navController.navigate(Screen.OfflineQueue.route) { launchSingleTop = true } },
                subscriptions = mgtikState.subscriptions,
                subscriptionsLoaded = mgtikState.isInitialSyncChecked,
                onOpenSubscription = { id -> navController.navigate("${Screen.SubscriptionDetail.route}/$id?scope=USER_MANAGER") { launchSingleTop = true } },
                normalProfiles = profilesState.profiles.map { it.profile }.filter {
                    it.status == ProfileStatus.ACTIVE && it.id.isNotBlank() &&
                        ps.mgtik.hotspot.domain.usecase.SystemClassRules.classOf(it, profilesState.categories) == ps.mgtik.hotspot.domain.model.SystemClass.NORMAL
                },
                onBack = { navController.popBackStack() }
            )
        }

        // S16D: صفحة تفاصيل المستخدم (إدارية + تشغيلية)؛ تُفتح بالضغط على المستخدم في S16، وتحتفظ بكل إجراءاته
        composable(
            route = "${Screen.UserDetail.route}/{recordUuid}",
            arguments = listOf(navArgument("recordUuid") { type = NavType.StringType })
        ) { backStackEntry ->
            val liveState by liveSessionsViewModel.uiState.collectAsState()
            val profilesState by profilesViewModel.uiState.collectAsState()
            // الجلسة الحية من المصدر المشترك نفسه (تحديث دوري ما دامت الصفحة مرئية)
            ps.mgtik.hotspot.ui.components.live.LiveSessionsPolling(liveSessionsViewModel)
            val activityVm = androidx.hilt.navigation.compose.hiltViewModel<ps.mgtik.hotspot.ui.viewmodel.UserActivityViewModel>()
            val activityState by activityVm.state.collectAsState()
            val detailRecordUuid = backStackEntry.arguments?.getString("recordUuid") ?: ""
            S16_UserDetailScreen(
                recordUuid = detailRecordUuid,
                usersViewModel = usersViewModel,
                detailViewModel = userDetailViewModel,
                liveSessions = liveState,
                owners = mgtikState.owners,
                ownerNameIndex = mgtikState.allOwners,
                subscriptions = mgtikState.subscriptions,
                subscriptionsLoaded = mgtikState.isInitialSyncChecked,
                profiles = profilesState.profiles.map { it.profile },
                categories = profilesState.categories,
                classifications = profilesState.classifications,
                onEdit = { uuid -> navController.navigate("${Screen.UserEdit.route}/$uuid") { launchSingleTop = true } },
                onOpenSubscription = { id -> navController.navigate("${Screen.SubscriptionDetail.route}/$id?scope=USER_MANAGER") { launchSingleTop = true } },
                onOpenQueue = { navController.navigate(Screen.OfflineQueue.route) { launchSingleTop = true } },
                ws = userWorkspaceViewModel.uiState.collectAsState().value,
                onLoadHistory = userWorkspaceViewModel::loadHistory,
                activity = activityState,
                // السجل متوفر في S16D أصلاً: لا نجلب الحساب/الاشتراك/المالك ثانية (إحصائيات وسجل ونشاط فقط)
                onLoadActivity = { u -> activityVm.open(u); userWorkspaceViewModel.open(u, recordUuid = detailRecordUuid, withAccount = false); userWorkspaceViewModel.loadStats() },
                onRetryActivity = { activityVm.refresh(); userWorkspaceViewModel.refresh() },
                // تغيّر حالة السجل (تفعيل/تعطيل/مزامنة): تحديث سجل النشاط والجلسات الحية فوراً
                onRecordChanged = { userWorkspaceViewModel.reloadActivity(); liveSessionsViewModel.refresh() },
                onDisconnect = liveSessionsViewModel::disconnect,
                onLiveMessageShown = liveSessionsViewModel::clearMessage,
                onBack = { navController.popBackStack() }
            )
        }

        // S16 (إنشاء): مستخدم فردي NORMAL أو مشترك شهري SUBSCRIPTION من إدارة المستخدمين
        composable(Screen.UserCreate.route) {
            val profilesState by profilesViewModel.uiState.collectAsState()
            // الباقة ترث تصنيف فئتها: NORMAL للمستخدم العادي، SUBSCRIPTION للمشترك الشهري (لا تخمين لباقات بلا فئة مصنّفة)
            val activeProfiles = profilesState.profiles.map { it.profile }.filter {
                it.status == ProfileStatus.ACTIVE && it.id.isNotBlank()
            }
            fun profilesOf(c: ps.mgtik.hotspot.domain.model.SystemClass) = activeProfiles.filter {
                ps.mgtik.hotspot.domain.usecase.SystemClassRules.classOf(it, profilesState.categories) == c
            }
            S16_UserCreateScreen(
                viewModel = usersViewModel,
                normalProfiles = profilesOf(ps.mgtik.hotspot.domain.model.SystemClass.NORMAL),
                subscriptionProfiles = profilesOf(ps.mgtik.hotspot.domain.model.SystemClass.SUBSCRIPTION),
                retailPrices = ps.mgtik.hotspot.domain.usecase.CategoryRules.retailPrices(activeProfiles, profilesState.categories),
                onDone = { navController.popBackStack() },
                onBack = { navController.popBackStack() }
            )
        }

        // S16 (تعديل): تعديل الحقول المسموحة لمستخدم مُدار
        composable(
            route = "${Screen.UserEdit.route}/{recordUuid}",
            arguments = listOf(navArgument("recordUuid") { type = NavType.StringType })
        ) { backStackEntry ->
            S16_UserEditScreen(
                viewModel = usersViewModel,
                recordUuid = backStackEntry.arguments?.getString("recordUuid") ?: "",
                owners = mgtikState.owners,
                onDone = { navController.popBackStack() },
                onBack = { navController.popBackStack() }
            )
        }

        // S20: مركز الإشعارات — كانت غير مسجَّلة
        composable(Screen.NotificationCenter.route) {
            S20_NotificationCenterScreen(
                viewModel = notificationViewModel,
                onOpenTarget = { type, id, tab, ref -> navController.navigateToNotificationTarget(type, id, tab, ref) },
                onBack = { navController.popBackStack() }
            )
        }

        // S40/S41: الدعم الفني (تذاكر صفحة الهوتسبوت). كل شاشة تملك مستمعها عبر ViewModel الخاص بها فيُلغى بمغادرتها.
        composable(Screen.SupportTickets.route) {
            ps.mgtik.hotspot.ui.screens.S40_SupportTicketsScreen(
                viewModel = androidx.hilt.navigation.compose.hiltViewModel(),
                bulk = androidx.hilt.navigation.compose.hiltViewModel(),
                onOpenTicket = { id -> navController.navigateSingle("${Screen.SupportTicketDetail.route}/${android.net.Uri.encode(id)}") },
                onOpenTools = { navController.navigateSingle(Screen.SupportTools.route) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(
            route = "${Screen.SupportTools.route}?tab={tab}",
            arguments = listOf(navArgument("tab") { type = NavType.IntType; defaultValue = 0 })
        ) { entry ->
            ps.mgtik.hotspot.ui.screens.S42_SupportToolsScreen(
                viewModel = androidx.hilt.navigation.compose.hiltViewModel(),
                onBack = { navController.popBackStack() },
                onOpenFiles = { navController.navigate(Screen.FileManager.route) { launchSingleTop = true } },
                initialTab = entry.arguments?.getInt("tab") ?: 0
            )
        }
        composable(
            route = "${Screen.SupportTicketDetail.route}/{ticketId}",
            arguments = listOf(navArgument("ticketId") { type = NavType.StringType })
        ) {
            ps.mgtik.hotspot.ui.screens.S41_SupportTicketDetailScreen(
                viewModel = androidx.hilt.navigation.compose.hiltViewModel(),
                workspace = androidx.hilt.navigation.compose.hiltViewModel(),
                onOpenTicket = { id -> navController.navigateSingle("${Screen.SupportTicketDetail.route}/${android.net.Uri.encode(id)}") },
                onOpenUser = { username ->
                    // User Manager (باختيار الموظف): مُدار ⇒ تفاصيل S16D، وغير المُدار ⇒ مساحة عمل S31
                    val managed = usersViewModel.uiState.value.managedUsers.firstOrNull { it.routerUsername.equals(username, ignoreCase = true) }
                    if (managed != null) navController.navigate("${Screen.UserDetail.route}/${managed.recordUuid}") { launchSingleTop = true }
                    else navController.navigate("${Screen.UserWorkspace.route}/${android.net.Uri.encode(username)}") { launchSingleTop = true }
                },
                // Hotspot: شاشة S42 نفسها على تبويب Users مع فتح ورقة المستخدم (نفس مسار الجلسات النشطة)
                onOpenHotspotUser = { username ->
                    navController.navigate("${Screen.HotspotUser.route}/${android.net.Uri.encode(username)}") { launchSingleTop = true }
                },
                onBack = { navController.popBackStack() }
            )
        }

        // S25: التقارير — كانت التبويب الثالث المعطَّل من شريط التنقل السفلي
        composable(Screen.Reports.route) {
            S25_ReportsScreen(
                viewModel = reportsViewModel,
                onBack = { navController.popBackStack() }
            )
        }

        // S42: شاشة Hotspot المستقلة (مصدرها HotspotSource على الاتصال المركزي؛ لا علاقة لها بـ User Manager)
        composable(Screen.Hotspot.route) {
            HotspotHomeScreen(onOpen = { navController.navigateSingle(it) })
        }
        composable(Screen.HotspotAllowedApps.route) {
            S58_HotspotAllowedAppsScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.FinanceHome.route) {
            ps.mgtik.hotspot.ui.screens.modules.FinanceHomeScreen(state = mgtikState, onOpen = { navController.navigateSingle(it) })
        }
        composable(Screen.SharedHome.route) {
            SharedServicesHomeScreen(onOpen = { navController.navigateSingle(it) }, onBack = { navController.popBackStack() })
        }
        composable(
            route = "${Screen.HotspotUser.route}/{username}",
            arguments = listOf(navArgument("username") { type = NavType.StringType })
        ) { backStackEntry ->
            val hotspotViewModel = androidx.hilt.navigation.compose.hiltViewModel<ps.mgtik.hotspot.ui.viewmodel.HotspotViewModel>()
            ps.mgtik.hotspot.ui.screens.S42_HotspotScreen(
                viewModel = hotspotViewModel,
                onBack = { navController.popBackStack() },
                initialUser = backStackEntry.arguments?.getString("username")?.takeIf { it.isNotBlank() }
            )
        }

        // واجهات الوحدات
        composable(Screen.HotspotHome.route) {
            HotspotHomeScreen(onOpen = { navController.navigateSingle(it) })
        }
        composable(Screen.UserManHome.route) {
            UserManHomeScreen(onOpen = { navController.navigateSingle(it) })
        }
        // مسار مستقل لكل قسم كي تميّز القائمة الجانبية القسم المفتوح
        (0..3).forEach { section ->
            composable("${Screen.Hotspot.route}/tab/$section") {
                val hotspotViewModel = androidx.hilt.navigation.compose.hiltViewModel<ps.mgtik.hotspot.ui.viewmodel.HotspotViewModel>()
                ps.mgtik.hotspot.ui.screens.S42_HotspotScreen(
                    viewModel = hotspotViewModel,
                    onBack = { navController.popBackStack() },
                    initialTab = section
                )
            }
        }

        // S30: المستخدمون النشطون (الجلسات الحية من RouterOS)
        listOf(null, "HOTSPOT", "USER_MANAGER").forEach { kind ->
        composable(if (kind == null) Screen.ActiveUsers.route else "${Screen.ActiveUsers.route}/$kind") {
            val liveState by liveSessionsViewModel.uiState.collectAsState()
            ps.mgtik.hotspot.ui.components.live.LiveSessionsPolling(liveSessionsViewModel)
            S30_ActiveUsersScreen(
                state = liveState,
                onRefresh = liveSessionsViewModel::refresh,
                onDisconnect = liveSessionsViewModel::disconnectActive,
                onOpenUser = { session ->
                    when (session.kind) {
                        // Hotspot: شاشة Hotspot الحالية على تبويب Users مع فتح تفاصيل المستخدم؛ بلا اسم ⇒ التبويب فقط
                        ps.mgtik.hotspot.domain.model.ActiveSessionKind.HOTSPOT ->
                            if (session.username.isBlank()) navController.navigateToRoot(Screen.HotspotHome.route)
                            else navController.navigate("${Screen.HotspotUser.route}/${android.net.Uri.encode(session.username)}") { launchSingleTop = true }
                        // User Manager: مستخدم مُدار ⇒ نفس صفحة تفاصيل S16D بمعرّف سجله، وغير المُدار ⇒ مساحة عمل S31 باسمه
                        ps.mgtik.hotspot.domain.model.ActiveSessionKind.USER_MANAGER -> {
                            val managed = usersViewModel.uiState.value.managedUsers.firstOrNull { it.routerUsername.equals(session.username, ignoreCase = true) }
                            if (managed != null) navController.navigate("${Screen.UserDetail.route}/${managed.recordUuid}") { launchSingleTop = true }
                            else navController.navigate("${Screen.UserWorkspace.route}/${android.net.Uri.encode(session.username)}") { launchSingleTop = true }
                        }
                    }
                },
                onMessageShown = liveSessionsViewModel::clearMessage,
                onBack = { navController.popBackStack() },
                initialKind = kind?.let { ps.mgtik.hotspot.domain.usecase.ActiveSessionRules.KindFilter.valueOf(it) }
                    ?: ps.mgtik.hotspot.domain.usecase.ActiveSessionRules.KindFilter.ALL
            )
        }
        }

        // S31: مساحة عمل المستخدم. كل ما فيها خاص بهذا المستخدم وحده: جلسته الحيّة (قراءات مرشَّحة على الراوتر)، سجله واشتراكه، ونشاطه.
        // الترتيب: الأساسيات أولاً (الجلسة الحيّة + الحساب + نشاطه المحلي)، ثم الإحصاءات (الجلسات المغلقة وتحليل النشاط) بعد اكتمالها.
        composable(
            route = "${Screen.UserWorkspace.route}/{username}",
            arguments = listOf(navArgument("username") { type = NavType.StringType })
        ) { backStackEntry ->
            val username = backStackEntry.arguments?.getString("username").orEmpty()
            val workspaceViewModel = userWorkspaceViewModel
            // جلسة هذا المستخدم فقط (لا مصدر المتصلين كلهم المشترك): مثيل خاص بمدخل التنقل
            val userLiveVm = androidx.hilt.navigation.compose.hiltViewModel<ps.mgtik.hotspot.ui.viewmodel.UserLiveSessionsViewModel>()
            val liveState by userLiveVm.uiState.collectAsState()
            // الحالة مشتركة بين S16D وS31: لا تُعرض حالة مستخدم آخر قبل اكتمال open()
            val wsRaw by workspaceViewModel.uiState.collectAsState()
            val wsState = wsRaw.forUser(username)
            LaunchedEffect(username) { userLiveVm.open(username) }
            ps.mgtik.hotspot.ui.components.live.UserLiveSessionsPolling(userLiveVm)
            LaunchedEffect(username) { workspaceViewModel.open(username) }
            val activityVm = androidx.hilt.navigation.compose.hiltViewModel<ps.mgtik.hotspot.ui.viewmodel.UserActivityViewModel>()
            val activityState by activityVm.state.collectAsState()
            // الإحصاءات مؤجَّلة: تبدأ بعد أول قراءة للجلسة الحيّة (نجحت أو فشلت)، أو بعد مهلة قصوى إن لم تكتمل
            val liveSettled = rememberUpdatedState(
                liveState.source != ps.mgtik.hotspot.ui.viewmodel.LiveDataSource.NONE || liveState.errorResId != null
            )
            LaunchedEffect(username) {
                kotlinx.coroutines.withTimeoutOrNull(DEFERRED_STATS_MAX_WAIT_MS) {
                    androidx.compose.runtime.snapshotFlow { liveSettled.value }.first { it }
                }
                activityVm.open(username)
                workspaceViewModel.loadStats()
            }
            // بعد فصل/تعطيل/تفعيل: تحديث الجلسة الحيّة فوراً ليختفي المستخدم أو يظهر دون انتظار الدورة
            var wasBusy by remember { mutableStateOf(false) }
            LaunchedEffect(wsState.busy) {
                if (wsState.busy != null) wasBusy = true
                else if (wasBusy) { wasBusy = false; userLiveVm.refresh() }
            }
            S31_UserWorkspaceScreen(
                username = username,
                live = liveState,
                ws = wsState,
                activity = activityState,
                profiles = profilesViewModel.uiState.collectAsState().value.profiles.map { it.profile },
                onRetryActivity = activityVm::refresh,
                onRefresh = { workspaceViewModel.refresh(); userLiveVm.refresh(); activityVm.refresh() },
                onDisconnect = userLiveVm::disconnect,
                onDisable = workspaceViewModel::disable,
                onEnable = workspaceViewModel::enable,
                onLoadHistory = workspaceViewModel::loadHistory,
                onResolvePassword = workspaceViewModel::resolvePassword,
                onOpenFullProfile = { uuid -> navController.navigate("${Screen.UserEdit.route}/$uuid") { launchSingleTop = true } },
                onOpenSubscription = { id -> navController.navigate("${Screen.SubscriptionDetail.route}/$id") { launchSingleTop = true } },
                onLiveMessageShown = userLiveVm::clearMessage,
                onWorkspaceMessageShown = workspaceViewModel::clearMessage,
                onBack = { navController.popBackStack() }
            )
        }

        // S29: طابور المزامنة (الأوامر المعلّقة والفاشلة)
        composable(Screen.OfflineQueue.route) {
            val commands by mgtikViewModel.pendingCommands.collectAsState()
            S29_OfflineQueueScreen(
                commands = commands,
                onRetry = mgtikViewModel::retryCommand,
                onDiscard = mgtikViewModel::discardCommand,
                onBack = { navController.popBackStack() }
            )
        }

        // S21/S22/S23: شاشات مكتملة لكنها لم تكن مسجَّلة في المخطط فلا يمكن الوصول إليها (تُفتح من S24)
        composable(Screen.HistoryBatches.route) {
            S21_HistoryScreen(
                viewModel = historyViewModel,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Logs.route) {
            ps.mgtik.hotspot.ui.screens.S36_SmartLogsScreen(
                onBack = { navController.popBackStack() },
                onOpenUser = { username ->
                    // نفس توجيه بقية الشاشات: مُدار ⇒ تفاصيل S16D، وغير المُدار ⇒ مساحة عمل S31
                    val managed = usersViewModel.uiState.value.managedUsers.firstOrNull { it.routerUsername.equals(username, ignoreCase = true) }
                    if (managed != null) navController.navigate("${Screen.UserDetail.route}/${managed.recordUuid}") { launchSingleTop = true }
                    else navController.navigate("${Screen.UserWorkspace.route}/${android.net.Uri.encode(username)}") { launchSingleTop = true }
                },
                // أحداث سجل النظام ذات اسم المستخدم مصدرها Hotspot: تفتح شاشة Hotspot لا مساحة عمل UM
                onOpenHotspotUser = { username ->
                    navController.navigate("${Screen.HotspotUser.route}/${android.net.Uri.encode(username)}") { launchSingleTop = true }
                }
            )
        }
        composable(Screen.AntiTethering.route) {
            ps.mgtik.hotspot.ui.screens.S52_AntiTetheringScreen(
                onBack = { navController.popBackStack() },
                onOpenDevice = { navController.navigate(Screen.DeviceAccess.route) }
            )
        }
        composable(Screen.DeviceAccess.route) {
            ps.mgtik.hotspot.ui.screens.S55_DeviceAccessScreen(
                onBack = { navController.popBackStack() },
                onOpenUser = { navController.navigate(Screen.AntiTethering.route) }
            )
        }
        composable(Screen.AppAccess.route) {
            ps.mgtik.hotspot.ui.screens.S56_AppAccessScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.Advertising.route) {
            ps.mgtik.hotspot.ui.screens.S44_AdvertisingScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.FileManager.route) {
            ps.mgtik.hotspot.ui.screens.S48_FileManagerScreen(
                onBack = { navController.popBackStack() },
                onOpenBackups = {
                    ps.mgtik.hotspot.ui.navigation.NotificationTabHint.setBackupTab(ps.mgtik.hotspot.ui.navigation.NotificationTabs.BACKUP_ROUTER)
                    navController.navigate(Screen.BackupCenter.route) { launchSingleTop = true }
                }
            )
        }
        composable(Screen.Governance.route) {
            ps.mgtik.hotspot.ui.screens.S49_GovernanceScreen(
                onBack = { navController.popBackStack() },
                onOpenBackup = { navController.navigate(Screen.BackupCenter.route) { launchSingleTop = true } }
            )
        }
        composable(Screen.ServicesPackages.route) {
            ps.mgtik.hotspot.ui.screens.S50_ServicesPackagesScreen(
                onBack = { navController.popBackStack() },
                onOpenCenter = { route ->
                    navController.navigate(route) { launchSingleTop = true }
                }
            )
        }
        composable(Screen.SwitchManager.route) {
            ps.mgtik.hotspot.ui.screens.S51_SwitchManagerScreen(
                onBack = { navController.popBackStack() },
                onOpenRouting = { navController.navigate(Screen.RoutingCenter.route) { launchSingleTop = true } },
                onOpenBridgeVlan = { navController.navigate(Screen.BridgeVlanWizard.route) { launchSingleTop = true } }
            )
        }
        composable(Screen.Broadband.route) {
            ps.mgtik.hotspot.ui.screens.BroadbandScreen(
                onBack = { navController.popBackStack() },
                onOpenUmProfiles = { navController.navigate("${Screen.UmProfiles.route}?focus=") { launchSingleTop = true } },
                onOpenPackages = { navController.navigate(Screen.ServicesPackages.route) { launchSingleTop = true } },
                onOpenSubscription = { id -> navController.navigateSingle("${Screen.SubscriptionDetail.route}/$id") },
                onSellSubscription = { user, um, name, phone ->
                    navController.navigateSingle(sellRoute(user, if (um) ps.mgtik.hotspot.domain.model.AccountSource.USER_MANAGER else ps.mgtik.hotspot.domain.model.AccountSource.PPP, name, phone))
                }
            )
        }
        // أقسام البرودباند من القائمة الجانبية: مسار ثابت لكل قسم حتى يُميَّز عنصره
        listOf("SUBSCRIBERS", "PROFILES", "SESSIONS", "RENEWALS", "STATS", "ARCHIVE", "LOG").forEach { section ->
            composable("${Screen.Broadband.route}/$section") {
                ps.mgtik.hotspot.ui.screens.BroadbandScreen(
                    onBack = { navController.popBackStack() },
                    onOpenUmProfiles = { navController.navigate("${Screen.UmProfiles.route}?focus=") { launchSingleTop = true } },
                    onOpenPackages = { navController.navigate(Screen.ServicesPackages.route) { launchSingleTop = true } },
                    initialSection = section,
                    onOpenSubscription = { id -> navController.navigateSingle("${Screen.SubscriptionDetail.route}/$id") },
                    onSellSubscription = { user, um, name, phone ->
                        navController.navigateSingle(sellRoute(user, if (um) ps.mgtik.hotspot.domain.model.AccountSource.USER_MANAGER else ps.mgtik.hotspot.domain.model.AccountSource.PPP, name, phone))
                    }
                )
            }
        }
        composable(Screen.FirewallCenter.route) {
            ps.mgtik.hotspot.ui.screens.FirewallCenterScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.RoutingCenter.route) {
            ps.mgtik.hotspot.ui.screens.RoutingCenterScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.BridgeVlanWizard.route) {
            ps.mgtik.hotspot.ui.screens.BridgeVlanWizardScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.QueueCenter.route) {
            ps.mgtik.hotspot.ui.screens.QueueCenterScreen(onBack = { navController.popBackStack() })
        }
        listOf(null, "HOTSPOT", "DHCP", "NTP").forEach { section ->
        composable(Screen.NetworkServicesCenter.route + section?.let { "/$it" }.orEmpty()) {
            ps.mgtik.hotspot.ui.screens.NetworkServicesScreen(
                initialSection = section,
                onBack = { navController.popBackStack() },
                onOpenPppoeSessions = { navController.navigate("${Screen.Broadband.route}/SESSIONS") { launchSingleTop = true } },
                onOpenHotspotSessions = { navController.navigate("${Screen.ActiveUsers.route}/HOTSPOT") { launchSingleTop = true } },
                onOpenPppProfiles = { navController.navigate("${Screen.Broadband.route}/PROFILES") { launchSingleTop = true } },
                onOpenPackages = { navController.navigate(Screen.ServicesPackages.route) { launchSingleTop = true } }
            )
        }
        }
        composable(
            Screen.NetworkDiscovery.route + "?device={device}",
            arguments = listOf(androidx.navigation.navArgument("device") { type = androidx.navigation.NavType.StringType; nullable = true; defaultValue = null })
        ) { entry ->
            ps.mgtik.hotspot.ui.screens.discovery.SmartDiscoveryScreen(
                onBack = { navController.popBackStack() },
                initialDeviceKey = entry.arguments?.getString("device"),
                onOpenDiagnostics = { navController.navigate(Screen.ConnectionDiagnostics.route) { launchSingleTop = true } }
            )
        }
        composable("${Screen.NetworkCenter.route}/interfaces") {
            ps.mgtik.hotspot.ui.screens.S47_NetworkCenterScreen(
                onBack = { navController.popBackStack() },
                initialTab = 1,
                onOpenSwitching = { navController.navigate(Screen.SwitchManager.route) { launchSingleTop = true } },
                onOpenInterfaces = { navController.navigate("${Screen.NetworkCenter.route}/interfaces") { launchSingleTop = true } },
                onOpenNetworkServices = { navController.navigate(Screen.NetworkServicesCenter.route) { launchSingleTop = true } },
                onOpenQueueCenter = { navController.navigate(Screen.QueueCenter.route) { launchSingleTop = true } },
                onOpenDiscovery = { navController.navigate(Screen.NetworkDiscovery.route) { launchSingleTop = true } },
                onOpenServices = { section -> navController.navigate("${Screen.NetworkServicesCenter.route}/$section") { launchSingleTop = true } },
                onOpenActiveUsers = { navController.navigate(Screen.ActiveUsers.route) { launchSingleTop = true } },
                onOpenHotspot = { navController.navigateToRoot(Screen.HotspotHome.route) },
                onOpenLogs = { navController.navigate(Screen.Logs.route) { launchSingleTop = true } },
                onOpenHotspotUser = { user -> navController.navigate("${Screen.HotspotUser.route}/${android.net.Uri.encode(user)}") { launchSingleTop = true } },
                onOpenDeviceLogs = { ip ->
                    SmartLogsHint.requestIp(ip)
                    navController.navigate(Screen.Logs.route) { launchSingleTop = true }
                }
            )
        }
        listOf(false, true).forEach { speed ->
        composable(if (speed) "${Screen.NetworkCenter.route}/speed" else Screen.NetworkCenter.route) {
            ps.mgtik.hotspot.ui.screens.S47_NetworkCenterScreen(
                onBack = { navController.popBackStack() },
                startSpeedTest = speed,
                onOpenSwitching = { navController.navigate(Screen.SwitchManager.route) { launchSingleTop = true } },
                onOpenInterfaces = { navController.navigate("${Screen.NetworkCenter.route}/interfaces") { launchSingleTop = true } },
                onOpenNetworkServices = { navController.navigate(Screen.NetworkServicesCenter.route) { launchSingleTop = true } },
                onOpenQueueCenter = { navController.navigate(Screen.QueueCenter.route) { launchSingleTop = true } },
                onOpenDiscovery = { navController.navigate(Screen.NetworkDiscovery.route) { launchSingleTop = true } },
                onOpenServices = { section -> navController.navigate("${Screen.NetworkServicesCenter.route}/$section") { launchSingleTop = true } },
                onOpenActiveUsers = { navController.navigate(Screen.ActiveUsers.route) { launchSingleTop = true } },
                onOpenHotspot = { navController.navigateToRoot(Screen.HotspotHome.route) },
                onOpenLogs = { navController.navigate(Screen.Logs.route) { launchSingleTop = true } },
                onOpenHotspotUser = { user -> navController.navigate("${Screen.HotspotUser.route}/${android.net.Uri.encode(user)}") { launchSingleTop = true } },
                onOpenDeviceLogs = { ip ->
                    SmartLogsHint.requestIp(ip)
                    navController.navigate(Screen.Logs.route) { launchSingleTop = true }
                }
            )
        }
        }
        composable(Screen.UmCleanup.route) {
            ps.mgtik.hotspot.ui.screens.S37_UserManCleanupScreen(onBack = { navController.popBackStack() },
                onOpenFiles = { ps.mgtik.hotspot.ui.navigation.FilesTabHint.cleanup(); navController.navigate(Screen.FileManager.route) { launchSingleTop = true } })
        }
        composable(
            route = "${Screen.UsageStats.route}?scope={scope}",
            arguments = listOf(navArgument("scope") { type = NavType.StringType; defaultValue = "ALL" })
        ) {
            ps.mgtik.hotspot.ui.screens.S43_UsageStatsScreen(onBack = { navController.popBackStack() })
        }

        composable(Screen.LocalDatabaseCenter.route) {
            ps.mgtik.hotspot.ui.screens.S46_LocalDatabaseCenterScreen(onBack = { navController.popBackStack() })
        }

        composable(Screen.BackupCenter.route) {
            ActivityScoped {
            ps.mgtik.hotspot.ui.screens.S38_BackupHubScreen(
                onBack = { navController.popBackStack() }, onOpen = { navController.navigateSingle(it) }
            )
            }
        }
        composable("${Screen.BackupCenter.route}/{page}") { entry ->
            ActivityScoped {
            ps.mgtik.hotspot.ui.screens.S38_BackupHubScreen(
                onBack = { navController.popBackStack() }, onOpen = { navController.navigateSingle(it) },
                page = ps.mgtik.hotspot.ui.screens.BackupPage.entries.firstOrNull { it.name == entry.arguments?.getString("page") }
            )
            }
        }
        composable("${Screen.LocalDatabaseCenter.route}/{tab}") { entry ->
            ps.mgtik.hotspot.ui.screens.S46_LocalDatabaseCenterScreen(
                onBack = { navController.popBackStack() }, initialTab = entry.arguments?.getString("tab")
            )
        }

        composable(Screen.HistoricalUsersArchive.route) {
            S22_HistoricalUsersArchiveScreen(
                viewModel = usersViewModel,
                owners = mgtikState.owners,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.TemplatePicker.route) {
            S23_TemplatePickerScreen(
                viewModel = mgtikViewModel,
                onBack = { navController.popBackStack() }
            )
        }
    }
}

/** أخطاء التحكم بالتوليد (إلغاء/إعادة/مراقبة) كانت تُخزَّن في الحالة دون أن تُعرض في S5/S6. */
@Composable
private fun GenerationErrorHost(@androidx.annotation.StringRes resId: Int?, onShown: () -> Unit) {
    val hostState = remember { androidx.compose.material3.SnackbarHostState() }
    val text = resId?.let { stringResource(it) }
    LaunchedEffect(resId) {
        if (text != null) {
            hostState.showSnackbar(text)
            onShown()
        }
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        androidx.compose.material3.SnackbarHost(hostState)
    }
}

/** وجهة بياناتها غير متاحة (محذوفة/غير موجودة): رسالة واضحة وزر رجوع بدل شاشة فارغة. */
@Composable
private fun MissingDestinationContent(@androidx.annotation.StringRes messageResId: Int, onBack: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(messageResId))
            androidx.compose.material3.TextButton(onClick = onBack) {
                Text(stringResource(R.string.common_back))
            }
        }
    }
}

/** تنقل إلى وجهة واحدة: يمنع تكرار الشاشة عند النقر المزدوج. */
private fun NavHostController.navigateSingle(route: String) {
    navigate(route) { launchSingleTop = true }
}

/** انتقال إلى وجهة جذرية (تبويب) بنفس نمط الشريط السفلي: حفظ/استعادة الحالة دون تكديس. */
private fun NavHostController.navigateToRoot(route: String) {
    navigate(route) {
        popUpTo(Screen.Overview.route) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** عودة إلى نظرة عامة دون تكرارها في المكدّس (تُسقط المولّد والتنفيذ والنتيجة). */
private fun NavHostController.returnToOverview() {
    if (!popBackStack(Screen.Overview.route, false)) {
        navigate(Screen.Overview.route) { launchSingleTop = true }
    }
}

/**
 * يربط ViewModels المحتوى بالنشاط لا بمدخل التنقل: شاشات مركز النسخ مسارات مستقلة، ولولا ذلك لأُلغيت
 * عملية نسخ/استعادة جارية بمجرد الرجوع إلى لوحة البطاقات.
 */
@Composable
private fun ActivityScoped(content: @Composable () -> Unit) {
    var context = androidx.compose.ui.platform.LocalContext.current
    while (context !is androidx.activity.ComponentActivity && context is android.content.ContextWrapper) context = context.baseContext
    val owner = context as androidx.activity.ComponentActivity
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides owner, content = content
    )
}

private fun sellRoute(user: String, source: ps.mgtik.hotspot.domain.model.AccountSource, name: String, phone: String): String =
    "${Screen.SubscriptionForm.route}/link?user=${android.net.Uri.encode(user)}&source=${source.wire}" +
        "&name=${android.net.Uri.encode(name)}&phone=${android.net.Uri.encode(phone)}"