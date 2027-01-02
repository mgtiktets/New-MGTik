package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.util.LocalCurrencySymbol
import androidx.compose.foundation.BorderStroke
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import ps.mgtik.hotspot.domain.overview.ContextualActions
import ps.mgtik.hotspot.domain.overview.DiagnosticsInput
import ps.mgtik.hotspot.domain.overview.FindingAction
import ps.mgtik.hotspot.domain.overview.OverviewDiagnostics
import ps.mgtik.hotspot.domain.overview.QuickAction
import ps.mgtik.hotspot.ui.viewmodel.LiveDataSource
import ps.mgtik.hotspot.ui.viewmodel.OverviewHubUiState
import ps.mgtik.hotspot.ui.viewmodel.UsageStatsUiState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import ps.mgtik.hotspot.domain.model.RouterClockHealth
import ps.mgtik.hotspot.domain.model.RouterLinkState
import ps.mgtik.hotspot.domain.model.RouterOverview
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SubscriptionStatus
import ps.mgtik.hotspot.ui.util.formatIsoDateTime
import ps.mgtik.hotspot.ui.viewmodel.ClockFetch
import ps.mgtik.hotspot.ui.viewmodel.ClockSyncState
import ps.mgtik.hotspot.ui.viewmodel.DataLoad
import ps.mgtik.hotspot.ui.viewmodel.OverviewClockState
import ps.mgtik.hotspot.ui.viewmodel.OverviewInsightsUiState
import androidx.compose.ui.text.style.TextOverflow
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.cards.MgtikKpiCard
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.MgtikUiState
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.rememberIsOnline
import ps.mgtik.hotspot.ui.designsystem.mgtikAdaptiveHorizontalPadding

/**
 * S3_OverviewScreen - لوحة المعلومات المركزية (§3).
 * تم التطهير البرمجي:
 * 1. Resource Bound: ربط كافة النصوص والوحدات (Currency, MB) بـ strings.xml.
 * 2. Layout Consistency: استخدام Dimens الموحدة.
 * 3. حالة الراوتر من اتصال RouterOS المركزي مباشرة ([MgtikUiState.routerOverview])؛ القياسات غير المتاحة تُعرض «غير متاح» لا صفراً.
 * 4. أقسام Firestore (الاشتراكات/المدفوعات/دخل اليوم) لا تُعرض أرقامها إلا بعد تحميل فعلي ناجح؛ وفشلها يظهر صراحةً.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S3_OverviewScreen(
    state: MgtikUiState,
    onRouterShutdown: () -> Unit = {},
    onRouterReboot: () -> Unit = {},
    routerPowerBusy: Boolean = false,
    routerPowerMessage: String? = null,
    onRouterPowerMessageShown: () -> Unit = {},
    onNavigateToRouterSetup: () -> Unit,
    onNavigateToGenerator: () -> Unit,
    onNavigateToProfiles: () -> Unit,
    onNavigateToSearch: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenQueue: () -> Unit = {},
    /** تحديث يدوي: يعيد تشغيل مراقبات السحابة ويجلب المتصلين من الراوتر فوراً. */
    onRefresh: () -> Unit = {},
    // ── المراقبة العامة ──
    onOpenActiveUsers: () -> Unit = {},
    /** حالة المتصلين الآن الحية من RouterOS (LiveSessionsViewModel). */
    liveSessions: ps.mgtik.hotspot.ui.viewmodel.LiveSessionsUiState = ps.mgtik.hotspot.ui.viewmodel.LiveSessionsUiState(),
    /** مؤشرات إضافية فعلية: ساعة الراوتر، عدد Logs، النسخ الاحتياطية (OverviewInsightsViewModel). */
    insights: OverviewInsightsUiState = OverviewInsightsUiState(),
    /** الضغط على مؤشر Logs ← شاشة Logs (S36). */
    onOpenLogs: () -> Unit = {},
    /** ضبط ساعة الراوتر على وقت الهاتف (بعد تأكيد المستخدم) ونتيجته تُعرض مرة واحدة ثم تُستهلك. */
    onSyncRouterClock: () -> Unit = {},
    onOpenNtp: () -> Unit = {},
    onClockSyncShown: () -> Unit = {},
    /** الضغط على مؤشر النسخ الاحتياطي ← نسخ قاعدة User Manager (S38). */
    onOpenUmBackups: () -> Unit = {},
    onSpeedTest: () -> Unit = {},
    onOpenSubscriptionsOverview: () -> Unit = {},
    onOpenFinancials: () -> Unit = {},
    // ── الوصول السريع (وجهات Navigation الموجودة) ──
    onOpenUsersManagement: () -> Unit = {},
    onOpenInvoices: () -> Unit = {},
    onOpenReports: () -> Unit = {},
    /** الزر العائم: يفتح طلبات الدعم الفني (S40). */
    onOpenSupport: () -> Unit = {},
    /** بيانات قائمة الدعم الحية لإظهار أولوية العمل دون استعلام إضافي مستقل. */
    supportTickets: ps.mgtik.hotspot.ui.viewmodel.SupportTicketsUiState = ps.mgtik.hotspot.ui.viewmodel.SupportTicketsUiState(),
    onOpenSupportTicket: (String) -> Unit = {},
    // ── إجراءات سريعة (تفتح نموذج التنفيذ أو تستدعي العملية الفعلية) ──
    onCreateSingleUser: () -> Unit = {},
    onCreateMonthlySubscription: () -> Unit = {},
    onAddProfile: () -> Unit = {},
    onAddCategory: () -> Unit = {},
    onIssueInvoice: () -> Unit = {},
    onSyncUsers: () -> Unit = {},
    /** مزامنة المستخدمين مع MikroTik جارية (تعطّل الزر وتمنع الضغط المتكرر). */
    isSyncingUsers: Boolean = false,
    /** نتيجة آخر مزامنة (نجاح/خطأ) لتُعرض مرة واحدة ثم تُستهلك عبر [onSyncMessageShown]. */
    @androidx.annotation.StringRes syncSuccessResId: Int? = null,
    @androidx.annotation.StringRes syncErrorResId: Int? = null,
    onSyncMessageShown: () -> Unit = {},
    /** حالة مركز التشخيص (تاريخ الحمل وتتابعات الاشتباه وعدّادات Room المحلية). */
    hub: OverviewHubUiState = OverviewHubUiState(),
    /** استهلاك آخر 24 ساعة من خانات Room (محرك الاستهلاك)؛ تاريخي لا حيّ. */
    usage: UsageStatsUiState = UsageStatsUiState(),
    /** يُستدعى مع كل قراءة متصلين حيّة ناجحة (لكاشف هبوط المتصلين). */
    onLiveCount: (Int) -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenGenerationHistory: () -> Unit = {},
    onOpenUsageStats: () -> Unit = {},
    /** عدد الإشعارات غير المقروءة الفعلي (من NotificationViewModel؛ MgtikUiState.notifications لا تُملأ). */
    unreadNotificationsCount: Int
) {
    val snackbarHostState = remember { SnackbarHostState() }
    // العدد = حجم القائمة الموحّدة نفسها التي تعرضها شاشة الجلسات النشطة (Hotspot + User Manager بلا تكرار). بلا نتيجة ناجحة بعد يُعرض
    // «—» لا صفر. المخزَّن أو الجزئي (Hotspot غير مقروء) يُعلَّم في سطر الحالة ولا يُقدَّم كمباشر.
    val liveCountText = liveSessions.activeCount?.toString() ?: "—"
    val liveStatus = ps.mgtik.hotspot.ui.components.live.liveStatusText(liveSessions)
    val liveStatusColor = if (liveSessions.isFullyLive)
        MaterialTheme.colorScheme.primary else if (liveSessions.errorResId != null || liveSessions.hotspotPartial) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant
    // الرسالة تخص مزامنة بدأت من هنا فقط: 0 خامل، 1 طُلبت، 2 رُصد تنفيذها؛ فلا تظهر رسائل عمليات أخرى متبقية
    var syncPhase by remember { mutableIntStateOf(0) }
    val syncSuccessText = syncSuccessResId?.let { stringResource(it) }
    val syncErrorText = syncErrorResId?.let { stringResource(it) }
    LaunchedEffect(isSyncingUsers) {
        if (syncPhase == 1 && isSyncingUsers) syncPhase = 2
    }
    LaunchedEffect(syncPhase, isSyncingUsers, syncSuccessText, syncErrorText) {
        if (syncPhase == 2 && !isSyncingUsers) {
            val text = syncErrorText ?: syncSuccessText
            syncPhase = 0
            if (text != null) {
                snackbarHostState.showSnackbar(text)
                onSyncMessageShown()
            }
        }
    }

    val isOnline by rememberIsOnline()

    // نتيجة ضبط الساعة: رسالة واحدة تُعرض ثم تُستهلك؛ الدقة المقاسة فعلاً لا المفترضة
    val clockSyncState = insights.clockSync
    val clockSyncText: String? = when (clockSyncState) {
        is ClockSyncState.Done -> {
            val r = clockSyncState.result
            val base = when {
                r.residualSeconds == null -> stringResource(R.string.overview_clock_sync_unverified)
                r.isPrecise -> stringResource(R.string.overview_clock_sync_ok, kotlin.math.abs(r.residualSeconds))
                else -> stringResource(R.string.overview_clock_sync_residual, kotlin.math.abs(r.residualSeconds))
            }
            if (r.ntpEnabled == true) base + "\n" + stringResource(R.string.overview_clock_sync_ntp) else base
        }
        is ClockSyncState.Failed -> stringResource(clockSyncState.messageResId)
        else -> null
    }
    LaunchedEffect(clockSyncState) {
        if (clockSyncText != null) {
            snackbarHostState.showSnackbar(clockSyncText)
            onClockSyncShown()
        }
    }

    // نتيجة أمر الطاقة تُستهلك بعد عرضها مرة واحدة؛ لا تبقى رسالة قديمة على اللوحة.
    LaunchedEffect(routerPowerMessage) {
        val message = routerPowerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onRouterPowerMessageShown()
    }

    // ───────── مركز التشخيص: كل الأحكام من دوال نقية على بيانات موجودة؛ لا دليل = لا حكم ─────────
    val link = state.routerOverview.link
    val clockReading = insights.clock.reading
    val clockLive = link == RouterLinkState.CONNECTED && insights.clock.fetch == ClockFetch.OK && clockReading != null
    val failedCloud = listOf(state.subscriptionsLoad, state.financialLoad, state.todayIncomeLoad).count { it == DataLoad.FAILED }
    val findings = OverviewDiagnostics.evaluate(
        DiagnosticsInput(
            link = link,
            unstable = state.routerOverview.unstable,
            reconnectCount = state.routerOverview.reconnectCount,
            cpuHighStreak = hub.cpuHighStreak,
            memLowStreak = hub.memLowStreak,
            freeMemPercent = hub.freeMemPercent,
            clockHealth = if (clockLive) clockReading?.health else null,
            driftSeconds = if (clockLive) clockReading?.driftSeconds else null,
            failedGenerations = hub.failedGenerations,
            exhaustedQueueCommands = hub.exhaustedQueueCommands,
            backupsLoaded = insights.backups.loaded,
            backupFailedAfterLastSuccess = insights.backups.failedAfterLastSuccess,
            lastBackupSuccessMillis = insights.backups.lastSuccessMillis,
            nowMillis = System.currentTimeMillis(),
            failedCloudSections = failedCloud,
            liveReadFailed = liveSessions.errorResId != null,
            hotspotPartial = liveSessions.hotspotPartial,
            logsReadFailed = insights.logCountFailed,
            liveDropFromBaseline = hub.liveDropFrom
        )
    )
    val verdict = OverviewDiagnostics.verdict(link, findings, hub.hasLiveReading)
    // كاشف الهبوط يُغذّى بالقراءات الحيّة وحدها (لا المخزَّنة)
    LaunchedEffect(liveSessions.lastSuccessAt) {
        val c = liveSessions.activeCount
        if (liveSessions.source == LiveDataSource.LIVE && c != null) onLiveCount(c)
    }
    var powerConfirmation by rememberSaveable { mutableStateOf<ps.mgtik.hotspot.ui.viewmodel.RouterPowerAction?>(null) }
    var detailsExpanded by rememberSaveable { mutableStateOf(false) }
    var showAllFindings by rememberSaveable { mutableStateOf(false) }
    var showAllActions by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // بطاقة الساعة تأتي بعد مؤشرات الجلسات والـ WAN واختبار السرعة.
    // ترتيب القائمة: Pulse, Attention, Live, WAN, Shortcuts, Clock؛ يضاف عنصر Offline عند الانقطاع.
    val showClock: () -> Unit = { scope.launch { listState.animateScrollToItem(if (isOnline) 5 else 6) } }
    val onFindingAction: (FindingAction) -> Unit = { a ->
        when (a) {
            FindingAction.OPEN_DIAGNOSTICS -> onOpenDiagnostics()
            FindingAction.OPEN_ROUTER_SETUP -> onNavigateToRouterSetup()
            // ضبط الساعة له حوار تأكيد داخل بطاقة الساعة: ننتقل إليها بدل التنفيذ المباشر
            FindingAction.SYNC_CLOCK -> showClock()
            FindingAction.OPEN_GENERATION_HISTORY -> onOpenGenerationHistory()
            FindingAction.OPEN_QUEUE -> onOpenQueue()
            FindingAction.OPEN_BACKUPS -> onOpenUmBackups()
            FindingAction.RETRY_REFRESH -> onRefresh()
            FindingAction.OPEN_ACTIVE_USERS -> onOpenActiveUsers()
            FindingAction.OPEN_LOGS -> onOpenLogs()
        }
    }
    val quickActions = ContextualActions.pick(findings).map { qa ->
        when (qa) {
            QuickAction.DIAGNOSE_CONNECTION -> QuickActionUi(qa, Icons.Default.Dns, stringResource(R.string.ov_a_diagnose), onOpenDiagnostics)
            QuickAction.SETUP_ROUTER -> QuickActionUi(qa, Icons.Default.Router, stringResource(R.string.ov_a_setup_router), onNavigateToRouterSetup)
            QuickAction.SYNC_CLOCK -> QuickActionUi(qa, Icons.Default.Schedule, stringResource(R.string.ov_a_sync_clock), onClick = showClock)
            QuickAction.RESUME_GENERATION -> QuickActionUi(qa, Icons.Default.History, stringResource(R.string.ov_a_generation_history), onOpenGenerationHistory)
            QuickAction.OPEN_QUEUE -> QuickActionUi(qa, Icons.Default.Sync, stringResource(R.string.ov_a_queue), onOpenQueue)
            QuickAction.BACKUP_NOW -> QuickActionUi(qa, Icons.Default.Backup, stringResource(R.string.ov_a_backups), onOpenUmBackups)
            QuickAction.REFRESH -> QuickActionUi(qa, Icons.Default.Refresh, stringResource(R.string.overview_retry), onRefresh)
            QuickAction.ACTIVE_SESSIONS -> QuickActionUi(qa, Icons.Default.Wifi, stringResource(R.string.ov_a_active), onOpenActiveUsers)
            QuickAction.CREATE_USER -> QuickActionUi(qa, Icons.Default.PersonAdd, stringResource(R.string.overview_act_create_user), onCreateSingleUser)
            QuickAction.GENERATE_CARDS -> QuickActionUi(qa, Icons.Default.Bolt, stringResource(R.string.dashboard_action_generate), onNavigateToGenerator)
            QuickAction.SYNC_USERS -> QuickActionUi(qa, Icons.Default.Sync, stringResource(R.string.overview_act_sync_users), { syncPhase = 1; onSyncUsers() }, loading = isSyncingUsers)
            QuickAction.OPEN_LOGS -> QuickActionUi(qa, Icons.AutoMirrored.Filled.ListAlt, stringResource(R.string.ov_a_logs), onOpenLogs)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onOpenSupport,
                icon = { Icon(Icons.Default.SupportAgent, contentDescription = null) },
                text = { Text(stringResource(R.string.overview_support_fab), fontWeight = FontWeight.Bold) },
                // ينطوي إلى أيقونة عند التمرير فلا يحجب المؤشرات
                expanded = listState.firstVisibleItemIndex == 0
            )
        },
        topBar = {
            MgtikTopAppBar(
                title = {
                    Column {
                        Text(
                            text = state.routerOverview.model ?: stringResource(R.string.app_name)
                        )
                        Text(
                            text = stringResource(R.string.dashboard_app_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (state.pendingCommandsCount > 0) {
                        IconButton(onClick = onOpenQueue) {
                            BadgedBox(badge = { Badge { Text("${state.pendingCommandsCount}") } }) {
                                Icon(
                                    Icons.Default.Sync,
                                    contentDescription = stringResource(R.string.dashboard_pending_sync),
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        }
                    }

                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.overview_refresh))
                    }
                    IconButton(onClick = onNavigateToSearch) {
                        Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search))
                    }
                    IconButton(onClick = onOpenNotifications) {
                        BadgedBox(
                            badge = {
                                if (unreadNotificationsCount > 0) {
                                    Badge { Text("$unreadNotificationsCount") }
                                }
                            }
                        ) {
                            Icon(Icons.Default.Notifications, contentDescription = stringResource(R.string.action_notifications))
                        }
                    }
                }
            )
        }
    ) { padding ->
    powerConfirmation?.let { action ->
        val shutdown = action == ps.mgtik.hotspot.ui.viewmodel.RouterPowerAction.SHUTDOWN
        AlertDialog(
            onDismissRequest = { powerConfirmation = null },
            title = { Text(if (shutdown) "تأكيد إيقاف الراوتر" else "تأكيد إعادة تشغيل الراوتر") },
            text = { Text(if (shutdown) "سيتم إيقاف الراوتر بالكامل، وستنقطع خدمة الإنترنت والاتصالات ولن يعود تلقائياً. هل أنت متأكد؟" else "سيُعاد تشغيل الراوتر، وستنقطع اتصالات الإنترنت والجلسات مؤقتاً حتى يكتمل الإقلاع. هل تريد المتابعة؟") },
            confirmButton = { TextButton(onClick = { powerConfirmation = null; if (shutdown) onRouterShutdown() else onRouterReboot() }) { Text(if (shutdown) "إيقاف الراوتر" else "إعادة التشغيل", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { powerConfirmation = null }) { Text("إلغاء") } }
        )
    }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = mgtikAdaptiveHorizontalPadding()),
            // لا يغطي الزر العائم آخر عنصر في القائمة
            contentPadding = PaddingValues(bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)
        ) {
            item(key = "router-power-controls") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { powerConfirmation = ps.mgtik.hotspot.ui.viewmodel.RouterPowerAction.SHUTDOWN }, enabled = !routerPowerBusy && state.routerOverview.link == RouterLinkState.CONNECTED, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("إيقاف الراوتر")
                    }
                    Button(onClick = { powerConfirmation = ps.mgtik.hotspot.ui.viewmodel.RouterPowerAction.REBOOT }, enabled = !routerPowerBusy && state.routerOverview.link == RouterLinkState.CONNECTED, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("إعادة التشغيل")
                    }
                }
                if (routerPowerBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            if (!isOnline) item(key = "offline") { MgtikOfflineBanner() }

            // 1) النبض: حكم واحد ومؤشرات حيّة؛ تفاصيل الراوتر (وساعته) تنفتح في مكانها
            item(key = "pulse") {
                PulseHeader(
                    verdict = verdict,
                    lead = findings.firstOrNull(),
                    liveCount = liveCountText,
                    cpu = state.routerOverview.cpuLoadPercent,
                    freeMemPercent = hub.freeMemPercent,
                    sourceLine = liveStatus,
                    sourceColor = liveStatusColor,
                    detailsExpanded = detailsExpanded,
                    onToggleDetails = { detailsExpanded = !detailsExpanded },
                    onOpenActiveUsers = onOpenActiveUsers
                ) {
                    RouterStatusCard(state.routerOverview)
                    // Router Health: يُركَّب (وتبدأ قراءته) عند فتح التفاصيل فقط، ولا قراءة بلا اتصال فعلي
                    if (state.routerOverview.link == RouterLinkState.CONNECTED) {
                        Spacer(modifier = Modifier.height(Dimens.SpaceMD))
                        RouterHealthSection()
                    }
                }
            }

            // 2) ما الذي يحتاج انتباهك؟
            item(key = "attention") {
                AttentionSection(verdict, findings, showAllFindings, { showAllFindings = !showAllFindings }, onFindingAction)
            }

            // مساحة عمل الدعم: مؤشرات فعلية من نفس مستمع التذاكر، مع فتح مباشر لأعلى التذاكر أولوية.
            item(key = "support_overview") {
                SupportOverviewSection(
                    state = supportTickets,
                    onOpenAll = onOpenSupport,
                    onOpenTicket = onOpenSupportTicket
                )
            }

            // 3) الآن (حي)
            item(key = "live") {
                LiveSection(liveSessions, liveStatus, liveStatusColor, hub.cpuHistory, onOpenActiveUsers)
            }

            item(key = "wan_traffic") { WanTrafficCard() }

            // 4) اليوم والتاريخ: استهلاك مخزَّن + مالية سحابية + صيانة
            item(key = "shortcuts") {
                SmartShortcuts(onSpeedTest)
            }

            // ساعة الراوتر ظاهرة دائماً (لا داخل التفاصيل المطوية)، ومعها زر الضبط عند اختلافها عن ساعة الهاتف
            item(key = "clock") {
                ps.mgtik.hotspot.ui.designsystem.MgtikCard {
                    RouterClockSection(state.routerOverview.link, insights.clock, insights.clockSync == ClockSyncState.Running, onSyncRouterClock, onOpenNtp)
                }
            }


            item(key = "today") {
                val currency = LocalCurrencySymbol.current
                val neutralColor = MaterialTheme.colorScheme.onSurfaceVariant
                val logsText = insights.logCount?.let { String.format(java.util.Locale.US, "%,d", it) } ?: "—"
                val logsSupport = when {
                    insights.logCount != null && insights.logCountFailed -> stringResource(R.string.overview_monitor_logs_stale)
                    insights.logCount != null -> null
                    insights.logCountFailed -> stringResource(R.string.overview_monitor_logs_failed)
                    link != RouterLinkState.CONNECTED -> stringResource(R.string.overview_monitor_logs_offline)
                    else -> stringResource(R.string.overview_monitor_logs_loading)
                }
                val backups = insights.backups
                val backupTimeFormat = remember { java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm") }
                val backupValue = backups.lastSuccessMillis?.let {
                    backupTimeFormat.format(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()))
                } ?: "—"
                val backupSupport = when {
                    backups.failed -> stringResource(R.string.overview_monitor_um_backup_failed)
                    !backups.loaded -> stringResource(R.string.overview_monitor_logs_loading)
                    backups.lastSuccessMillis == null -> stringResource(R.string.overview_monitor_um_backup_none)
                    else -> stringResource(R.string.overview_monitor_um_backup_count, backups.readyCount)
                }
                val rowMod = Modifier.fillMaxWidth().height(IntrinsicSize.Max)
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
                    SectionHeader(stringResource(R.string.ov_today_title), stringResource(R.string.ov_badge_history), false)
                    UsageMiniChart(usage, onOpenUsageStats)
                    FinanceStrip(
                        items = listOf(
                            Triple(
                                stringResource(R.string.overview_monitor_today_income),
                                if (state.todayIncomeLoad == DataLoad.READY) "${formatMoney(state.todayIncomeMinor)} $currency" else "—",
                                state.todayIncomeLoad == DataLoad.FAILED
                            ),
                            Triple(
                                stringResource(R.string.overview_monitor_total_subs),
                                if (state.subscriptionsLoad == DataLoad.READY) state.subscriptions.count { it.status == SubscriptionStatus.ACTIVE }.toString() else "—",
                                state.subscriptionsLoad == DataLoad.FAILED
                            ),
                            Triple(
                                stringResource(R.string.overview_monitor_total_payments),
                                if (state.financialLoad == DataLoad.READY) "${formatMoney(state.financialDashboard.totalPaidMinor)} $currency" else "—",
                                state.financialLoad == DataLoad.FAILED
                            )
                        ),
                        onOpen = onOpenFinancials
                    )
                    Row(modifier = rowMod, horizontalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
                        MgtikKpiCard(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            label = stringResource(R.string.overview_monitor_logs), value = logsText,
                            icon = Icons.AutoMirrored.Filled.ListAlt, onClick = onOpenLogs,
                            supportingText = logsSupport,
                            supportingColor = if (insights.logCountFailed) MaterialTheme.colorScheme.error else neutralColor
                        )
                        MgtikKpiCard(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            label = stringResource(R.string.overview_monitor_um_backup), value = backupValue,
                            valueStyle = MaterialTheme.typography.titleMedium,
                            icon = Icons.Default.Backup, onClick = onOpenUmBackups,
                            supportingText = backupSupport,
                            supportingColor = if (backups.failed) MaterialTheme.colorScheme.error else neutralColor
                        )
                    }
                    OverviewFreshnessRow(
                        lastCloudUpdateMillis = state.lastCloudUpdateMillis,
                        anyFailed = failedCloud > 0,
                        liveSessions = liveSessions,
                        onRetry = onRefresh
                    )
                }
            }

            // 5) إجراءات سياقية (أربعة كحد أقصى) + «كل الإجراءات» في لوح سفلي بدل 9 بطاقات وزرّين
            item(key = "actions") {
                ContextualActionsRow(quickActions, onMore = { showAllActions = true })
            }

            item {
                Text(
                    text = stringResource(R.string.dashboard_recent_subs_title), 
                    style = MaterialTheme.typography.titleMedium, 
                    fontWeight = FontWeight.Bold
                )
            }

            // المصدر (CloudSubscriptionDataSource) يرتّب من الأحدث حسب تاريخ الإنشاء الفعلي؛ هنا أحدث خمسة فقط
            when (state.subscriptionsLoad) {
                DataLoad.LOADING -> item {
                    Text(text = stringResource(R.string.overview_data_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DataLoad.FAILED -> item {
                    Text(text = stringResource(R.string.overview_data_unavailable), color = MaterialTheme.colorScheme.error)
                }
                DataLoad.READY -> if (state.subscriptions.isEmpty()) {
                    item { Text(text = stringResource(R.string.dashboard_no_subs), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    items(state.subscriptions.take(5), key = { it.id }) { sub ->
                        SubscriptionCard(sub)
                    }
                }
            }
        }
    }

    if (showAllActions) {
        val close: (() -> Unit) -> (() -> Unit) = { f -> { showAllActions = false; f() } }
        ModalBottomSheet(onDismissRequest = { showAllActions = false }) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = mgtikAdaptiveHorizontalPadding()).padding(bottom = Dimens.SpaceXL),
                verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)
            ) {
                OverviewSectionTitle(stringResource(R.string.overview_quick_access_title))
                ActionTileGrid(
                    tiles = listOf(
                        ActionTile(Icons.Default.ManageAccounts, stringResource(R.string.overview_qa_users), onClick = close(onOpenUsersManagement)),
                        ActionTile(Icons.Default.RequestQuote, stringResource(R.string.overview_qa_billing), onClick = close(onOpenInvoices)),
                        ActionTile(Icons.Default.BarChart, stringResource(R.string.overview_qa_reports), onClick = close(onOpenReports)),
                        ActionTile(Icons.Default.Speed, stringResource(R.string.dashboard_action_profiles), onClick = close(onNavigateToProfiles)),
                        ActionTile(Icons.Default.SupportAgent, stringResource(R.string.overview_support_fab), onClick = close(onOpenSupport))
                    )
                )
                OverviewSectionTitle(stringResource(R.string.overview_quick_actions_title))
                ActionTileGrid(
                    tiles = listOf(
                        ActionTile(Icons.Default.PersonAdd, stringResource(R.string.overview_act_create_user), onClick = close(onCreateSingleUser)),
                        ActionTile(Icons.Default.Bolt, stringResource(R.string.dashboard_action_generate), onClick = close(onNavigateToGenerator)),
                        ActionTile(Icons.Default.Autorenew, stringResource(R.string.overview_act_create_subscription), onClick = close(onCreateMonthlySubscription)),
                        ActionTile(Icons.Default.Speed, stringResource(R.string.overview_act_add_profile), onClick = close(onAddProfile)),
                        ActionTile(Icons.Default.Category, stringResource(R.string.overview_act_add_category), onClick = close(onAddCategory)),
                        ActionTile(Icons.Default.Receipt, stringResource(R.string.overview_act_issue_invoice), hint = stringResource(R.string.overview_act_issue_invoice_hint), onClick = close(onIssueInvoice)),
                        ActionTile(
                            Icons.Default.Sync,
                            stringResource(R.string.overview_act_sync_users),
                            hint = if (isSyncingUsers) stringResource(R.string.overview_act_syncing) else null,
                            loading = isSyncingUsers,
                            enabled = !isSyncingUsers,
                            onClick = { showAllActions = false; syncPhase = 1; onSyncUsers() }
                        )
                    )
                )
            }
        }
    }
}

@Composable
private fun RouterStatusCard(overview: RouterOverview) {
    val unavailable = stringResource(R.string.dashboard_value_unavailable)
    val statusText = when (overview.link) {
        RouterLinkState.CONNECTED -> stringResource(R.string.dashboard_router_connected)
        RouterLinkState.CONNECTING -> stringResource(R.string.dashboard_router_connecting)
        RouterLinkState.DISCONNECTED -> stringResource(R.string.dashboard_router_disconnected)
        RouterLinkState.NOT_CONFIGURED -> stringResource(R.string.dashboard_router_not_configured)
    }
    val statusColor = when (overview.link) {
        RouterLinkState.CONNECTED -> MaterialTheme.colorScheme.primary
        RouterLinkState.CONNECTING -> MaterialTheme.colorScheme.tertiary
        RouterLinkState.DISCONNECTED -> MaterialTheme.colorScheme.error
        RouterLinkState.NOT_CONFIGURED -> MaterialTheme.colorScheme.outline
    }
    val mbUnit = stringResource(R.string.profile_limit_unit_mb)
    ps.mgtik.hotspot.ui.designsystem.MgtikCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = statusColor, shape = CircleShape, modifier = Modifier.size(10.dp)) {}
                Spacer(modifier = Modifier.width(Dimens.SpaceMD))
                Text(text = statusText, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(Dimens.SpaceLG))
            // القياسات (CPU/الذاكرة/الإصدار) من اتصال ناجح فقط؛ بلا قياس = «غير متاح» وليس صفراً
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                RouterStatColumn(
                    Modifier.weight(1f), stringResource(R.string.dashboard_cpu_label),
                    overview.cpuLoadPercent?.let { "$it%" } ?: unavailable
                )
                RouterStatColumn(
                    Modifier.weight(1f), stringResource(R.string.dashboard_ram_label),
                    overview.freeMemoryMb?.let { "$it $mbUnit" } ?: unavailable
                )
                RouterStatColumn(
                    Modifier.weight(1f), stringResource(R.string.dashboard_os_label),
                    overview.osVersion ?: unavailable
                )
            }
            Spacer(modifier = Modifier.height(Dimens.SpaceMD))
            // الموديل (من الراوتر) والعنوان (من الإعداد) حقلان مستقلان
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                RouterStatColumn(
                    Modifier.weight(1f), stringResource(R.string.dashboard_model_label),
                    overview.model ?: unavailable
                )
                RouterStatColumn(
                    Modifier.weight(1f), stringResource(R.string.dashboard_ip_label),
                    overview.host.ifBlank { unavailable }
                )
            }
            Spacer(modifier = Modifier.height(Dimens.SpaceMD))
            // مدة تشغيل جهاز الراوتر نفسه (لا مدة الاتصال بالتطبيق)؛ نص الراوتر الأصلي إن تعذّر تحليله
            RouterStatColumn(
                Modifier.fillMaxWidth(), stringResource(R.string.dashboard_uptime_label),
                overview.uptime?.let { raw ->
                    ps.mgtik.hotspot.domain.usecase.LiveSessionRules.parseUptimeSeconds(raw)
                        ?.let { ps.mgtik.hotspot.ui.components.live.formatSessionDuration(it) } ?: raw
                } ?: unavailable
            )
        }
    }
}

/**
 * وقت وتاريخ الراوتر نفسه (`/system/clock`) لا الهاتف. تقدّم الثواني محلي بمؤقّت الجهاز الرتيب ([SystemClock.elapsedRealtime]) بين قراءتين
 * تفصل بينهما دقيقة، فلا تتأثر الساعة بتغيير وقت الهاتف ولا تُرسل طلباً كل ثانية. لا يُعرض شيء كمباشر إلا إذا كان الراوتر متصلاً وآخر جلب نجح؛
 * وإلا تتجمد آخر قراءة وتُعلَّم «قديمة»، وبلا قراءة يظهر «—» (لا وقت الهاتف بديلاً أبداً). المؤقّت هنا فقط فلا تُعاد تركيبة بقية البطاقة كل ثانية.
 */
@Composable
private fun RouterClockSection(link: RouterLinkState, clock: OverviewClockState, syncing: Boolean, onSyncClock: () -> Unit, onOpenNtp: () -> Unit) {
    val reading = clock.reading
    val connected = link == RouterLinkState.CONNECTED
    val live = connected && clock.fetch == ClockFetch.OK && reading != null

    val owner = LocalLifecycleOwner.current
    var nowElapsed by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(live, owner) {
        if (!live) return@LaunchedEffect
        // يتوقف بذهاب الشاشة للخلفية ويستأنف بقراءة المؤقّت فوراً عند العودة
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                nowElapsed = SystemClock.elapsedRealtime()
                delay(1_000L)
            }
        }
    }

    val wallSeconds: Long? = reading?.let {
        if (live) it.wallSeconds + (nowElapsed - clock.readAtElapsedMs).coerceAtLeast(0L) / 1000L else it.wallSeconds
    }
    val wall = wallSeconds?.let { java.time.LocalDateTime.ofEpochSecond(it, 0, java.time.ZoneOffset.UTC) }
    val timeFormat = remember { java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss", java.util.Locale.US) }
    val dateFormat = remember { java.time.format.DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd") }
    val unavailable = stringResource(R.string.dashboard_value_unavailable)

    val (statusText, statusColor) = when {
        live -> stringResource(R.string.overview_clock_live) to MaterialTheme.colorScheme.primary
        !connected -> stringResource(if (reading != null) R.string.overview_clock_disconnected else R.string.overview_clock_disconnected_none) to
            MaterialTheme.colorScheme.error
        clock.fetch == ClockFetch.FAILED -> stringResource(if (reading != null) R.string.overview_clock_failed else R.string.overview_clock_failed_none) to
            MaterialTheme.colorScheme.error
        else -> stringResource(R.string.overview_clock_refreshing) to MaterialTheme.colorScheme.tertiary
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeSmall), tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(Dimens.SpaceSM))
            Text(
                text = stringResource(R.string.overview_clock_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            // مؤشر نجاح الجلب/تعذّر التحديث
            Surface(color = statusColor, shape = CircleShape, modifier = Modifier.size(8.dp)) {}
            Spacer(modifier = Modifier.width(Dimens.SpaceXS))
            Text(text = statusText, style = MaterialTheme.typography.labelSmall, color = statusColor)
        }
        Spacer(modifier = Modifier.height(Dimens.SpaceSM))
        Text(
            text = wall?.format(timeFormat) ?: "—",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            color = if (live) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Text(
            text = wall?.format(dateFormat) ?: unavailable,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val zoneText = reading?.let { r ->
            val offset = r.gmtOffsetSeconds?.let { sec ->
                val abs = kotlin.math.abs(sec)
                String.format(java.util.Locale.US, "UTC%s%02d:%02d", if (sec < 0) "-" else "+", abs / 3600, abs % 3600 / 60)
            }
            listOfNotNull(r.timeZoneName, offset?.let { if (r.timeZoneName != null) "($it)" else it })
                .joinToString(" ").ifBlank { null }
        }
        Text(
            text = "${stringResource(R.string.overview_clock_tz_label)}: ${zoneText ?: unavailable}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // الضبط الدائم للساعة مكانه NTP Client في مركز خدمات الشبكة؛ الزر أدناه تصحيح لمرة واحدة
        TextButton(onClick = onOpenNtp) { Text(stringResource(R.string.netsvc_ntp_setup)) }
        // حالة الضبط تُعرض فقط مع قراءة حيّة؛ لا حكم على بيانات قديمة
        if (live) {
            Spacer(modifier = Modifier.height(Dimens.SpaceSM))
            val (icon, color, text) = when (reading.health) {
                RouterClockHealth.OK -> Triple(Icons.Default.CheckCircle, MaterialTheme.colorScheme.primary, stringResource(R.string.overview_clock_ok))
                RouterClockHealth.DRIFT -> Triple(
                    Icons.Default.Warning, MaterialTheme.colorScheme.tertiary,
                    stringResource(R.string.overview_clock_drift, formatDriftDuration(reading.driftSeconds ?: 0L))
                )
                RouterClockHealth.NOT_SET -> Triple(
                    Icons.Default.Warning, MaterialTheme.colorScheme.error,
                    stringResource(R.string.overview_clock_not_set, reading.year)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(Dimens.IconSizeSmall))
                Spacer(modifier = Modifier.width(Dimens.SpaceSM))
                Text(text = text, style = MaterialTheme.typography.labelMedium, color = color)
            }
            // الزر لا يظهر إلا مع فرق فعلي مقاس (أو ساعة غير مضبوطة) وقراءة حيّة؛ والضبط نفسه يمر بحوار تأكيد يعرض الوقتين
            if (reading.health != RouterClockHealth.OK) {
                var confirm by remember { mutableStateOf(false) }
                Spacer(modifier = Modifier.height(Dimens.SpaceSM))
                FilledTonalButton(onClick = { confirm = true }, enabled = !syncing, modifier = Modifier.fillMaxWidth()) {
                    if (syncing) MgtikSpinner(modifier = Modifier.size(Dimens.IconSizeSmall), strokeWidth = Dimens.SpaceXXS)
                    else Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeSmall))
                    Spacer(modifier = Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(if (syncing) R.string.overview_clock_sync_running else R.string.overview_clock_sync_action))
                }
                if (confirm) {
                    // وقت الهاتف بصيغة الراوتر نفسه (بمنطقة الراوتر إن عُرفت وإلا منطقة الهاتف) ليقارنه المستخدم بعينه قبل الكتابة
                    val phoneOffset = reading.gmtOffsetSeconds ?: java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000
                    val target = java.time.LocalDateTime.ofEpochSecond(System.currentTimeMillis() / 1000 + phoneOffset, 0, java.time.ZoneOffset.UTC)
                    val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    val jump = kotlin.math.abs(reading.driftSeconds ?: 0L)
                    MgtikAlertDialog(
                        onDismissRequest = { confirm = false },
                        title = { Text(stringResource(R.string.overview_clock_sync_title)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                                Text(stringResource(R.string.overview_clock_sync_from, wall?.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)) ?: "—"))
                                Text(stringResource(R.string.overview_clock_sync_to, target.format(fmt)), fontWeight = FontWeight.Bold)
                                if (reading.offsetAssumed) Text(stringResource(R.string.overview_clock_sync_assumed), style = MaterialTheme.typography.bodySmall)
                                if (jump >= 86_400L || reading.health == RouterClockHealth.NOT_SET)
                                    Text(stringResource(R.string.overview_clock_sync_big_jump), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        },
                        confirmButton = { TextButton(onClick = { confirm = false; onSyncClock() }) { Text(stringResource(R.string.overview_clock_sync_confirm)) } },
                        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.action_cancel)) } }
                    )
                }
            }
        }
    }
}

/** «5m» أو «2h 05m» أو «3d 04h»: مدة الفرق مختصرة بلا لغة. */
private fun formatDriftDuration(seconds: Long): String {
    val a = kotlin.math.abs(seconds)
    val d = a / 86_400
    val h = a % 86_400 / 3_600
    val m = a % 3_600 / 60
    return when {
        d > 0 -> String.format(java.util.Locale.US, "%dd %02dh", d, h)
        h > 0 -> String.format(java.util.Locale.US, "%dh %02dm", h, m)
        else -> String.format(java.util.Locale.US, "%dm", maxOf(m, 1L))
    }
}

@Composable
private fun RouterStatColumn(modifier: Modifier, label: String, value: String) {
    Column(modifier = modifier) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SubscriptionCard(sub: Subscription) {
    ps.mgtik.hotspot.ui.designsystem.MgtikCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = sub.customerUsername.ifBlank { sub.customerName },
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = sub.profileName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (sub.createdAt.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.overview_recent_subs_created, formatIsoDateTime(sub.createdAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(Dimens.SpaceMD))
            Column(horizontalAlignment = Alignment.End) {
                // سعر الفترة الفعلي بعد الخصم (لا السعر الأصلي)
                Text(
                    text = "${formatMoney(sub.effectivePriceMinor)} ${LocalCurrencySymbol.current}",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(Dimens.SpaceXS))
                SubscriptionStatusChip(sub.status)
            }
        }
    }
}

@Composable
private fun SubscriptionStatusChip(status: SubscriptionStatus) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (status) {
        SubscriptionStatus.ACTIVE -> scheme.primaryContainer to scheme.onPrimaryContainer
        SubscriptionStatus.SCHEDULED -> scheme.secondaryContainer to scheme.onSecondaryContainer
        SubscriptionStatus.SUSPENDED -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        SubscriptionStatus.EXPIRED, SubscriptionStatus.CANCELLED -> scheme.errorContainer to scheme.onErrorContainer
        SubscriptionStatus.DRAFT -> scheme.surfaceVariant to scheme.onSurfaceVariant
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(Dimens.RadiusFull)) {
        Text(
            text = stringResource(subscriptionStatusRes(status)),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXXS)
        )
    }
}

@Composable
private fun OverviewSectionTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

private data class ActionTile(
    val icon: ImageVector,
    val label: String,
    val hint: String? = null,
    val loading: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

/** شبكة بطاقات إجراء: عمودان على الهاتف وثلاثة على الأجهزة اللوحية؛ كل بطاقة تنفّذ onClick حقيقياً. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionTileGrid(tiles: List<ActionTile>) {
    val columns = if (LocalConfiguration.current.screenWidthDp >= 600) 3 else 2
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
        tiles.chunked(columns).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
                row.forEach { tile ->
                    Card(
                        onClick = tile.onClick,
                        enabled = tile.enabled,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(Dimens.RadiusLG),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(Dimens.SpaceMD),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (tile.loading) {
                                MgtikSpinner(Modifier.size(Dimens.IconSizeLarge), strokeWidth = Dimens.SpaceXXS)
                            } else {
                                Icon(tile.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(Dimens.IconSizeLarge))
                            }
                            Spacer(Modifier.height(Dimens.SpaceSM))
                            Text(tile.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            tile.hint?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
                // صفّ أخير ناقص: نملأه بفراغات لتبقى الأعمدة متساوية العرض
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * سطر حداثة البيانات: متى وصلت آخر بيانات سحابية (الأرقام المالية والاشتراكات لحظية من Firestore) ومتى جُلب المتصلون من الراوتر،
 * مع زر «إعادة المحاولة» عند فشل أي قسم. الفشل لا يبقى صامتاً ولا دائماً بلا مخرج.
 */
@Composable
private fun OverviewFreshnessRow(
    lastCloudUpdateMillis: Long?,
    anyFailed: Boolean,
    liveSessions: ps.mgtik.hotspot.ui.viewmodel.LiveSessionsUiState,
    onRetry: () -> Unit
) {
    val timeFormat = remember { java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss").withZone(java.time.ZoneId.systemDefault()) }
    fun timeOf(ms: Long) = timeFormat.format(java.time.Instant.ofEpochMilli(ms))
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = lastCloudUpdateMillis?.let { stringResource(R.string.overview_cloud_updated_at, timeOf(it)) }
                    ?: stringResource(R.string.overview_cloud_not_updated),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            liveSessions.lastSuccessAt?.let {
                Text(
                    text = stringResource(R.string.overview_live_updated_at, timeOf(it)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (anyFailed) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.overview_retry)) }
        }
    }
}

/** اختصارات تفتح الوظيفة وتنفّذها مباشرة؛ يُضاف كل اختصار جديد بطاقةً هنا. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartShortcuts(onSpeedTest: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
        Text(stringResource(R.string.ov_shortcuts_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        androidx.compose.material3.Card(onClick = onSpeedTest, modifier = Modifier.fillMaxWidth()) {
            androidx.compose.material3.ListItem(
                headlineContent = { Text(stringResource(R.string.ov_shortcut_speed)) },
                supportingContent = { Text(stringResource(R.string.ov_shortcut_speed_desc)) },
                leadingContent = { Icon(Icons.Default.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
            )
        }
    }
}


/** لوحة دعم مختصرة: الأرقام من استعلامات counts، والصفوف من قائمة التذاكر الحية نفسها. */
@Composable
private fun SupportOverviewSection(
    state: ps.mgtik.hotspot.ui.viewmodel.SupportTicketsUiState,
    onOpenAll: () -> Unit,
    onOpenTicket: (String) -> Unit
) {
    val counts = state.counts
    val pending = counts.waitingAdmin
    val recent = state.loaded
        .filter { it.status != ps.mgtik.hotspot.domain.model.TicketStatus.CLOSED && it.status != ps.mgtik.hotspot.domain.model.TicketStatus.RESOLVED }
        .sortedWith(compareByDescending<ps.mgtik.hotspot.domain.model.SupportTicket> { it.unreadByAdmin > 0 }
            .thenByDescending { it.lastMessageAt })
        .take(3)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier.padding(Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.support_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(R.string.support_overview_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (pending > 0) {
                    Badge(containerColor = MaterialTheme.colorScheme.error) { Text(pending.toString()) }
                }
                TextButton(onClick = onOpenAll) { Text(stringResource(R.string.support_overview_all)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                SupportOverviewMetric(Modifier.weight(1f), stringResource(R.string.support_status_new), if (state.countsLoaded) counts.new.toString() else "—", MaterialTheme.colorScheme.primary)
                SupportOverviewMetric(Modifier.weight(1f), stringResource(R.string.support_overview_waiting_admin), if (state.countsLoaded) pending.toString() else "—", MaterialTheme.colorScheme.error)
                SupportOverviewMetric(Modifier.weight(1f), stringResource(R.string.support_status_waiting_customer), if (state.countsLoaded) counts.waitingCustomer.toString() else "—", MaterialTheme.colorScheme.tertiary)
            }
            if (state.countsFailed) {
                Text(stringResource(R.string.support_overview_counts_failed), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            when {
                state.isLoading && state.loaded.isEmpty() -> LinearProgressIndicator(Modifier.fillMaxWidth())
                state.loadErrorResId != null && state.loaded.isEmpty() -> {
                    Text(stringResource(state.loadErrorResId), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onOpenAll) { Text(stringResource(R.string.support_overview_open_queue)) }
                }
                recent.isEmpty() -> Text(stringResource(R.string.support_overview_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                else -> recent.forEach { ticket ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenTicket(ticket.id) }.padding(vertical = Dimens.SpaceXS),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (ticket.unreadByAdmin > 0) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (ticket.unreadByAdmin > 0) Icons.AutoMirrored.Filled.Chat else Icons.Default.SupportAgent,
                                    contentDescription = null,
                                    tint = if (ticket.unreadByAdmin > 0) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                ticket.username.ifBlank { ticket.contact.ifBlank { ticket.shortId } },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                ticket.lastMessagePreview.ifBlank { ticket.description },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(stringResource(ticketStatusRes(ticket.status)), style = MaterialTheme.typography.labelSmall)
                            if (ticket.unreadByAdmin > 0) Badge { Text(ticket.unreadByAdmin.toString()) }
                        }
                    }
                }
            }
            OutlinedButton(onClick = onOpenAll, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Inbox, contentDescription = null)
                Spacer(Modifier.width(Dimens.SpaceSM))
                Text(stringResource(R.string.support_overview_open_queue))
            }
        }
    }
}

@Composable
private fun SupportOverviewMetric(modifier: Modifier, label: String, value: String, tint: Color) {
    Column(
        modifier.background(tint.copy(alpha = 0.09f), RoundedCornerShape(Dimens.RadiusMD)).padding(Dimens.SpaceSM),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tint)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}
