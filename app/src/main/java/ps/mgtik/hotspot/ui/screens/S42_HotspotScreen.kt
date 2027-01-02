package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.OutlinedTextField
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.hotspot.HotspotSession
import ps.mgtik.hotspot.data.hotspot.HotspotUser
import ps.mgtik.hotspot.data.hotspot.HotspotUserStats
import ps.mgtik.hotspot.ui.components.stats.UserStatusPanel
import ps.mgtik.hotspot.data.hotspot.HotspotUserProfile
import ps.mgtik.hotspot.domain.generation.GenerationRules
import ps.mgtik.hotspot.domain.generation.HotspotGeneration
import ps.mgtik.hotspot.domain.generation.PasswordType
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.ShareFiles
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.domain.usecase.FormEditEngine
import ps.mgtik.hotspot.domain.usecase.HotspotUserCopyText
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules
import ps.mgtik.hotspot.ui.util.formatLimitDuration
import ps.mgtik.hotspot.domain.usecase.HotspotEditSpecs
import ps.mgtik.hotspot.ui.components.form.ChoiceField
import ps.mgtik.hotspot.ui.components.form.EditSheet
import ps.mgtik.hotspot.ui.components.form.SmartTextField
import ps.mgtik.hotspot.ui.components.form.fieldProblemText
import ps.mgtik.hotspot.ui.components.form.routerFieldErrorText
import ps.mgtik.hotspot.ui.viewmodel.FormSaveState
import ps.mgtik.hotspot.ui.viewmodel.HotspotProfileForm
import ps.mgtik.hotspot.ui.viewmodel.HotspotSection
import ps.mgtik.hotspot.ui.viewmodel.HotspotUserForm
import ps.mgtik.hotspot.ui.viewmodel.HotspotUiState
import ps.mgtik.hotspot.ui.viewmodel.HotspotViewModel
import java.io.File
import androidx.compose.ui.text.style.TextOverflow
import ps.mgtik.hotspot.domain.usecase.ConnectionStatus as HsConnection
import ps.mgtik.hotspot.domain.usecase.UserStatus as HsUserStatus
import ps.mgtik.hotspot.domain.usecase.HotspotInsights
import ps.mgtik.hotspot.domain.usecase.InsightProfile
import ps.mgtik.hotspot.domain.usecase.InsightType
import ps.mgtik.hotspot.domain.usecase.InsightUser
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.components.stats.ConnectionBadge
import ps.mgtik.hotspot.ui.components.stats.UserStatusBadge
import ps.mgtik.hotspot.ui.components.stats.userStatusColor
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors

/**
 * S42 - شاشة Hotspot المستقلة: أربعة تبويبات (Users / Profiles / Generation / Archive) بنفس لغة بقية التطبيق.
 * Users وProfiles: رأس يطوي مع التمرير (مؤشرات قابلة للنقر ← بحث وفلاتر ← شرائح نشطة)، سحب للتحديث، زر إنشاء عائم، وورقة تفاصيل
 * بإجراءات سريعة وأقسام قابلة للطيّ ومنطقة حسّاسة منفصلة. Generation يخطّط الدفعة ويعاينها مباشرة ولا يكتب على الراوتر إلا بتأكيد صريح.
 * منفصلة عن User Manager: مصدرها HotspotSource فوق الاتصال المركزي الحالي.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S42_HotspotScreen(viewModel: HotspotViewModel, onBack: () -> Unit, initialUser: String? = null, initialTab: Int = 0) {
    val state by viewModel.uiState.collectAsState()
    // تبويب Users هو الصفر دائماً؛ initialUser (من شاشة الجلسات النشطة) يفتح تفاصيل ذلك المستخدم مرة واحدة بعد تحميل القائمة
    var tab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 3)) }
    var pendingUser by rememberSaveable { mutableStateOf(initialUser) }
    val snackbar = remember { SnackbarHostState() }
    // يحدّدهما تبويب القائمة الحالي: توسيع/طي الزر العائم مع الرأس، وإخفاؤه أثناء التحديد الجماعي
    var fabExpanded by remember { mutableStateOf(true) }
    var selecting by remember { mutableStateOf(false) }

    LaunchedEffect(tab) {
        fabExpanded = true
        when (tab) {
            0 -> viewModel.loadUsers()
            1 -> viewModel.loadProfiles()
            2 -> viewModel.loadForGeneration()
            else -> Unit
        }
    }
    val msg = state.messageText ?: state.messageResId?.let { stringResource(it, *state.messageArgs.toTypedArray()) }
    LaunchedEffect(msg) {
        if (msg != null) { snackbar.showSnackbar(msg); viewModel.clearMessage() }
    }

    // نماذج الإنشاء/التعديل تُرسم هنا كي يفتحها الزر العائم وأوراق مساحات العمل معاً
    var userFormOpen by remember { mutableStateOf(false) }
    var userFormTarget by remember { mutableStateOf<HotspotUser?>(null) }
    var profileFormOpen by remember { mutableStateOf(false) }
    var profileFormTarget by remember { mutableStateOf<HotspotUserProfile?>(null) }
    // النموذج يبقى مفتوحاً أثناء الحفظ وعند الفشل (فلا تضيع المدخلات ويرى المستخدم السبب داخله)، ويُغلق عند النجاح فقط
    LaunchedEffect(state.formSave) {
        if (state.formSave == FormSaveState.Succeeded) { userFormOpen = false; profileFormOpen = false }
    }
    // فتح أو إغلاق أي نموذج يمسح حالة حفظ سابقة كي لا يظهر فشل قديم في نموذج جديد
    LaunchedEffect(userFormOpen, profileFormOpen) { viewModel.resetFormSave() }
    LaunchedEffect(userFormOpen) { if (userFormOpen) viewModel.loadProfiles() }

    // نتيجة توليد فعلية من الراوتر: شاشة نتائج مستقلة بدل تكديسها في تبويب الإعدادات
    state.genRun?.takeIf { it.outcome != null }?.let { run ->
        HotspotResultsScreen(run, viewModel, onClose = { viewModel.clearGenerationRun() })
        return
    }

    val titles = listOf(R.string.hotspot_tab_users, R.string.hotspot_tab_profiles, R.string.hotspot_tab_generation, R.string.hotspot_tab_archive)
    val refreshing = when (tab) { 0 -> state.users.loading; 1 -> state.profiles.loading; else -> false }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if ((tab == 0 || tab == 1) && !selecting && state.bulk == null) ExtendedFloatingActionButton(
                onClick = {
                    if (tab == 0) { userFormTarget = null; userFormOpen = true } else { profileFormTarget = null; profileFormOpen = true }
                },
                expanded = fabExpanded,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(if (tab == 0) R.string.hotspot_action_add_user else R.string.hotspot_action_add_profile), fontWeight = FontWeight.Bold) }
            )
        },
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(titles[tab])) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // شريط تقدم بارتفاع ثابت: لا يقفز التخطيط عند بدء/انتهاء القراءة أو إجراء على عنصر
            Box(Modifier.fillMaxWidth().height(Dimens.SpaceXS)) {
                if (refreshing || state.busyId != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> UsersTab(
                        state, viewModel, pendingUser, onPendingUserHandled = { pendingUser = null },
                        onFabExpanded = { fabExpanded = it }, onSelecting = { selecting = it }
                    ) { userFormTarget = it; userFormOpen = true }
                    1 -> ProfilesTab(state, viewModel, onFabExpanded = { fabExpanded = it }, onSelecting = { selecting = it }) { profileFormTarget = it; profileFormOpen = true }
                    2 -> GenerationTab(state, viewModel)
                    else -> ArchiveTab()
                }
            }
        }
    }

    if (userFormOpen && userFormTarget == null) {
        UserCreateSheet(
            profiles = state.profiles.items.map { it.name }, existingNames = state.users.items.map { it.name }.toSet(),
            busy = state.busyId != null, save = state.formSave,
            onSingle = { viewModel.saveUser(null, it) },
            onBatch = { options, plan ->
                userFormOpen = false; tab = 2
                viewModel.runBatch(options, plan, ps.mgtik.hotspot.data.hotspot.BatchLogRecorder.KIND_CREATE_FORM)
            },
            onDismiss = { userFormOpen = false }
        )
    }
    userFormTarget?.takeIf { userFormOpen }?.let { target ->
        UserFormSheet(
            initial = target, profiles = state.profiles.items.map { it.name }, save = state.formSave,
            onSubmit = { viewModel.saveUser(target, it) },
            onDismiss = { userFormOpen = false }
        )
    }
    if (profileFormOpen) {
        ProfileFormSheet(
            initial = profileFormTarget, existingNames = state.profiles.items.map { it.name }.toSet(), save = state.formSave,
            onSubmit = { viewModel.saveProfile(profileFormTarget, it) },
            onDismiss = { profileFormOpen = false }
        )
    }
}

// ───────────────────────── مفاتيح الفلاتر والمساعدات ─────────────────────────

private const val G_STATUS = "status"
private const val G_PROFILE = "profile"
private const val G_INSIGHT = "insight"
private const val G_USE = "use"
private const val K_ACTIVE = "ACTIVE"
private const val K_DISABLED = "DISABLED"
private const val K_EXPIRED = "EXPIRED"
private const val K_ONLINE = "ONLINE"
private const val K_OFFLINE = "OFFLINE"
private const val K_USED = "USED"
private const val K_UNUSED = "UNUSED"

/** يضبط مجموعة بقيمة واحدة (أو يمسحها عند null): نقر مؤشر يختار حالته وحدها، ونقره ثانيةً يلغيها. */
private fun FilterSelection.withOnly(groupId: String, key: String?): FilterSelection =
    FilterSelection(if (key == null) selected - groupId else selected + (groupId to setOf(key)))

private val ACTIVE_LIKE = setOf(HsUserStatus.ACTIVE, HsUserStatus.EXPIRING_SOON, HsUserStatus.NEW)

/**
 * مطابقة مفتاح حالة لمستخدم: مصدر واحد للمؤشرات وللتصفية كي يطابق رقم المؤشر عدد عناصر القائمة بعد نقره.
 * الاتصال من جلسات Hotspot المقروءة فقط ([sessions] = null ⇒ لا يُحكم بمتصل ولا بغير متصل).
 */
private fun userMatchesStatus(u: HotspotUser, key: String, c: UserCtx): Boolean = when (key) {
    K_ACTIVE -> HotspotUserStats.status(u) in ACTIVE_LIKE
    K_DISABLED -> u.disabled
    K_EXPIRED -> HotspotUserStats.status(u) == HsUserStatus.EXPIRED
    K_ONLINE -> c.sessions != null && HotspotUserStats.connection(u, c.sessions) == HsConnection.ONLINE
    K_OFFLINE -> c.sessions != null && HotspotUserStats.connection(u, c.sessions) == HsConnection.OFFLINE
    else -> userMatchesTemplate(u, key, c) ?: true
}

private const val NOT_READ = "–"

private fun usersTxt(users: List<HotspotUser>): String =
    "Hotspot users - count: ${users.size}\nusername\tpassword\tprofile\tcomment\n" +
        users.joinToString("\n") { listOf(it.name, it.password, it.profile, it.comment).joinToString("\t") { v -> v.replace('\t', ' ').replace('\n', ' ') } }

private fun profilesTxt(profiles: List<HotspotUserProfile>, counts: Map<String, Int>?): String =
    "Hotspot profiles - count: ${profiles.size}\nname\trate-limit\tshared-users\tsession-timeout\tusers\n" +
        profiles.joinToString("\n") { p -> listOf(p.name, p.rateLimit, p.sharedUsers, p.sessionTimeout, counts?.get(p.name)?.toString() ?: "").joinToString("\t") }

// ───────────────────────── Users ─────────────────────────


@Composable
private fun UsersTab(
    state: HotspotUiState, vm: HotspotViewModel, openUser: String?, onPendingUserHandled: () -> Unit,
    onFabExpanded: (Boolean) -> Unit, onSelecting: (Boolean) -> Unit, onEdit: (HotspotUser) -> Unit
) {
    var selected by remember { mutableStateOf<HotspotUser?>(null) }
    var moreFor by remember { mutableStateOf<HotspotUser?>(null) }
    // فتح تفاصيل مستخدم طُلب من خارج الشاشة: ينتظر نجاح تحميل القائمة (فشل التحميل يبقي الطلب لإعادة المحاولة)؛ غير موجود ⇒ رسالة صريحة
    LaunchedEffect(openUser, state.users.loaded, state.users.items) {
        if (openUser != null && state.users.loaded) {
            val match = state.users.items.firstOrNull { it.name.equals(openUser, ignoreCase = true) }
            if (match != null) selected = match else vm.notifyUserNotFound(openUser)
            onPendingUserHandled()
        }
    }
    var confirmRemove by remember { mutableStateOf<HotspotUser?>(null) }
    var confirmReset by remember { mutableStateOf<HotspotUser?>(null) }
    var confirmBlock by remember { mutableStateOf<HotspotUser?>(null) }
    var showPassword by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val copyLabels = HotspotUserCopyText.Labels(
        username = stringResource(R.string.ws_share_username), password = stringResource(R.string.hotspot_field_password),
        time = stringResource(R.string.hotspot_copy_time), total = stringResource(R.string.hotspot_copy_total),
        comment = stringResource(R.string.hotspot_field_comment)
    )
    val copyUser: (HotspotUser) -> Unit = { u ->
        // الوقت = مدة الاتصال التراكمية؛ إن تعذّر تحليلها يُنسخ النص كما قرأه الراوتر بدل تخمينه
        val uptimeText = LiveSessionRules.parseUptimeSeconds(u.uptime)?.let { formatLimitDuration(context, it) } ?: u.uptime.takeIf { it.isNotBlank() }
        clipboard.setText(AnnotatedString(HotspotUserCopyText.build(
            copyLabels, u.name, u.password, uptimeText, formatLimitBytes(context, HotspotUserStats.totalBytes(u)), u.comment
        )))
        vm.notifyInfo(R.string.ud_user_data_copied)
    }
    // بحث وفلاتر (الحالة تُحسب من عدّادات المستخدم نفسها لا حالة مختلقة) وتحديد جماعي
    var query by rememberSaveable { mutableStateOf("") }
    var selection by rememberFilterSelection()
    var showFilters by remember { mutableStateOf(false) }
    var checked by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })) { mutableStateOf(setOf<String>()) }
    var pickProfile by remember { mutableStateOf(false) }
    // عملية جماعية: إدخال القيم → خطة/معاينة (مؤهلون ومستبعدون) → تنفيذ → تقرير
    var inputOp by remember { mutableStateOf<UserOp?>(null) }
    var plan by remember { mutableStateOf<OpPlan?>(null) }
    var planParams by remember { mutableStateOf(OpParams()) }
    var showSmart by remember { mutableStateOf(false) }
    val saveText = rememberTextSaver()
    LaunchedEffect(Unit) { vm.loadSessions(); vm.loadProfiles() }
    LaunchedEffect(state.users.items) { val ids = state.users.items.map { it.id }.toSet(); checked = checked.filter { it in ids }.toSet() }
    LaunchedEffect(checked.isNotEmpty()) { onSelecting(checked.isNotEmpty()) }
    DisposableEffect(Unit) { onDispose { onSelecting(false) } }

    val ext = LocalMgtikExtendedColors.current
    val users = state.users.items
    val usersLoaded = state.users.loaded
    val sessionList = state.sessions.takeIf { it.loaded }?.items
    val profileOptions = remember(users) { users.map { it.profile }.filter { it.isNotBlank() }.distinct().sorted().map { FilterOption(it, it) } }
    // رؤى حقيقية من بيانات الراوتر المحمّلة فقط؛ اختيار رؤية يصفّي القائمة إلى المستخدمين المعنيين
    val insights = remember(state.users, state.profiles) {
        HotspotInsights.compute(
            users = state.users.takeIf { it.loaded }?.items?.map { u ->
                val st = HotspotUserStats.status(u)
                InsightUser(u.name, u.profile, u.macAddress, u.address, st == HsUserStatus.EXPIRED)
            },
            profiles = state.profiles.takeIf { it.loaded }?.items?.map { InsightProfile(it.name, listOf(it.rateLimit, it.sharedUsers, it.sessionTimeout, it.idleTimeout, it.addressPool, it.keepaliveTimeout, it.statusAutorefresh, it.macCookieTimeout, it.addMacCookie, it.transparentProxy, it.onLogin, it.onLogout)) }
        ).filter { it.type in setOf(InsightType.UNKNOWN_PROFILE, InsightType.LIMIT_REACHED, InsightType.SHARED_MAC, InsightType.SHARED_ADDRESS) }
    }
    // سياق القوالب: مشاكل (الرؤى الفعلية) وجلسات متعددة (من الجلسات المقروءة)
    val ctx = remember(insights, sessionList) {
        UserCtx(
            sessionList,
            insights.flatMap { it.subjects }.map { it.lowercase() }.toSet(),
            sessionList?.groupingBy { it.user.lowercase() }?.eachCount()?.filterValues { it > 1 }?.keys.orEmpty()
        )
    }
    val tplKeys = listOf(K_ACTIVE, K_ONLINE, K_OFFLINE, K_DISABLED, K_EXPIRED, T_NEW, T_NEAR_EXPIRY, T_NEAR_DATA, T_IDLE, T_MULTI, T_PROBLEM)
    val needsSessions = setOf(K_ONLINE, K_OFFLINE, T_IDLE, T_MULTI)
    val counts = remember(users, ctx) { tplKeys.associateWith { k -> users.count { userMatchesStatus(it, k, ctx) } } }
    val tplLabel = mapOf(
        K_ACTIVE to R.string.hfilt_active, K_ONLINE to R.string.hfilt_online, K_OFFLINE to R.string.hfilt_offline, K_DISABLED to R.string.hfilt_disabled,
        K_EXPIRED to R.string.hfilt_expired, T_NEW to R.string.hui_tpl_new, T_NEAR_EXPIRY to R.string.hui_tpl_near_expiry, T_NEAR_DATA to R.string.hui_tpl_near_data,
        T_IDLE to R.string.hui_tpl_idle, T_MULTI to R.string.hui_tpl_multi, T_PROBLEM to R.string.hui_tpl_problem
    )
    // خيار واحد لكل حالة/قالب جاهز (بلا تكرار) مع عدده الفعلي؛ ما يحتاج الجلسات لا يظهر قبل قراءتها
    val statusOptions = tplKeys.filter { sessionList != null || it !in needsSessions }
        .map { k -> FilterOption(k, stringResource(tplLabel.getValue(k)) + if (usersLoaded) " (${counts.getValue(k)})" else "") }
    val insightOptions = insights.map { i ->
        FilterOption("${i.type}:${i.detail}", stringResource(when (i.type) {
            InsightType.UNKNOWN_PROFILE -> R.string.hins_unknown_profile
            InsightType.LIMIT_REACHED -> R.string.hins_limit_reached
            InsightType.SHARED_MAC -> R.string.hins_shared_mac
            else -> R.string.hins_shared_address
        }) + " (${i.subjects.size})")
    }
    val groups = buildList {
        add(FilterGroup(G_STATUS, stringResource(R.string.hui_filter_status_templates), statusOptions))
        if (profileOptions.size > 1) add(FilterGroup(G_PROFILE, stringResource(R.string.hfilt_profile), profileOptions, searchable = profileOptions.size > 8))
        if (insightOptions.isNotEmpty()) add(FilterGroup(G_INSIGHT, stringResource(R.string.hins_title), insightOptions, mode = FilterMode.Single))
    }
    val chips = activeFilters(groups, selection)
    // مفاتيح قديمة لخيار لم يعد متاحاً (كاتصال قبل قراءة الجلسات) لا تُطبَّق: كل تصفية فعّالة لها شريحة ظاهرة
    val statusSet = selection.keys(G_STATUS).intersect(statusOptions.map { it.key }.toSet())
    val profileSet = selection.keys(G_PROFILE).intersect(profileOptions.map { it.key }.toSet())
    val insightNames: Set<String>? = selection.keys(G_INSIGHT).firstOrNull()?.let { k ->
        insights.firstOrNull { "${it.type}:${it.detail}" == k }?.subjects?.map { it.lowercase() }?.toSet()
    }
    val visible = remember(users, query, statusSet, profileSet, insightNames, ctx) {
        val q = query.trim()
        users.filter { u ->
            (q.isEmpty() || u.name.contains(q, true) || u.profile.contains(q, true) || u.comment.contains(q, true)) &&
                (profileSet.isEmpty() || u.profile in profileSet) &&
                (statusSet.isEmpty() || statusSet.any { userMatchesStatus(u, it, ctx) }) &&
                (insightNames == null || u.name.lowercase() in insightNames)
        }
    }
    val chosenUsers = users.filter { it.id in checked }
    // أهداف الإجراءات الذكية من البيانات المقروءة فقط (لا تُحسب قبل نجاح قراءة المستخدمين)
    val expiredUsers = if (usersLoaded) users.filter { !it.disabled && userMatchesStatus(it, K_EXPIRED, ctx) } else emptyList()
    val disabledUsers = if (usersLoaded) users.filter { it.disabled } else emptyList()
    val copyRows: (List<HotspotUser>) -> Unit = { list ->
        clipboard.setText(AnnotatedString(list.joinToString("\n") { "${it.name}\t${it.password}" }))
        vm.notifyInfo(R.string.ud_user_data_copied)
    }

    // يبدأ عملية: العمليات ذات القيم تطلبها أولاً، وغيرها تذهب مباشرة إلى المعاينة؛ لا تنفيذ دون تأكيد المعاينة
    fun startOp(op: UserOp, list: List<HotspotUser>, params: OpParams = OpParams()) {
        if (op == UserOp.LIMITS || op == UserOp.EXTEND || op == UserOp.COMMENT) { checked = list.map { it.id }.toSet(); inputOp = op }
        else { checked = list.map { it.id }.toSet(); planParams = params; plan = buildOpPlan(context, op, list, sessionList, params) }
    }
    HotspotListScaffold(
        section = state.users, visible = visible, itemKey = { it.id },
        emptyIcon = Icons.Default.People, emptyTitle = stringResource(R.string.hotspot_empty_users), emptyHint = stringResource(R.string.hui_empty_users_hint),
        filtered = query.isNotBlank() || chips.isNotEmpty(),
        onClearAll = { query = ""; selection = FilterSelection() },
        onRefresh = { vm.loadUsers(true) },
        onFabExpanded = onFabExpanded,
        extraAction = { HotspotSmartButton { showSmart = true } },
        kpis = {
            fun toggle(k: String) { selection = selection.withOnly(G_STATUS, if (statusSet == setOf(k)) null else k) }
            @Composable fun tile(k: String, color: androidx.compose.ui.graphics.Color) {
                val shown = if (!usersLoaded || (k in needsSessions && sessionList == null)) NOT_READ else counts.getValue(k).toString()
                HotspotKpiTile(stringResource(tplLabel.getValue(k)), shown, color, statusSet == setOf(k), onClick = if (k in needsSessions && sessionList == null) null else ({ toggle(k) }))
            }
            HotspotKpiTile(stringResource(R.string.hfilt_all), if (usersLoaded) users.size.toString() else NOT_READ, MaterialTheme.colorScheme.primary, statusSet.isEmpty()) { selection = selection.withOnly(G_STATUS, null) }
            tile(K_ACTIVE, ext.success); tile(K_ONLINE, ext.info); tile(K_OFFLINE, ext.offline)
            tile(K_EXPIRED, MaterialTheme.colorScheme.error); tile(K_DISABLED, ext.orange)
            tile(T_NEW, MaterialTheme.colorScheme.primary); tile(T_NEAR_DATA, ext.warning); tile(T_NEAR_EXPIRY, ext.warning)
        },
        query = query, onQuery = { query = it }, searchHint = stringResource(R.string.hui_search_users),
        filterCount = chips.size, onOpenFilters = { showFilters = true },
        chips = chips, onRemoveChip = { f -> selection = selection.remove(f.groupId, f.key) }, onClearChips = { selection = FilterSelection() },
        footer = {
            if (checked.isNotEmpty() || state.bulk != null) BulkBar(
                selectedCount = checked.size, visibleCount = visible.size, progress = state.bulk,
                onSelectAll = { checked = visible.map { it.id }.toSet() }, onClear = { checked = emptySet() },
                actions = listOf(
                    MgtikAction(stringResource(R.string.hbulk_enable), Icons.Default.CheckCircle, { startOp(UserOp.ENABLE, chosenUsers) }),
                    MgtikAction(stringResource(R.string.hbulk_disable), Icons.Default.Block, { startOp(UserOp.DISABLE, chosenUsers) }),
                    MgtikAction(stringResource(R.string.hbulk_change_profile), Icons.Default.SwapHoriz, { pickProfile = true }, enabled = state.profiles.items.isNotEmpty()),
                    MgtikAction(stringResource(R.string.hui_op_limits), Icons.Default.Speed, { startOp(UserOp.LIMITS, chosenUsers) }),
                    MgtikAction(stringResource(R.string.hui_op_extend), Icons.Default.MoreTime, { startOp(UserOp.EXTEND, chosenUsers) }),
                    MgtikAction(stringResource(R.string.hui_op_comment), Icons.Default.EditNote, { startOp(UserOp.COMMENT, chosenUsers) }),
                    MgtikAction(stringResource(R.string.hui_op_disconnect), Icons.Default.LinkOff, { startOp(UserOp.DISCONNECT, chosenUsers) }, enabled = sessionList != null),
                    MgtikAction(stringResource(R.string.hui_export_selected), Icons.Default.Save, { saveText(hotspotTxtName("hotspot_users"), usersTxt(chosenUsers)) }),
                    MgtikAction(stringResource(R.string.hui_copy_selected), Icons.Default.ContentCopy, { copyRows(chosenUsers) }),
                    MgtikAction(stringResource(R.string.hbulk_delete), Icons.Default.Delete, { startOp(UserOp.REMOVE, chosenUsers) }, destructive = true)
                )
            )
        }
    ) { u ->
        val st = HotspotUserStats.status(u)
        val conn = HotspotUserStats.connection(u, sessionList)
        val total = u.bytesIn + u.bytesOut
        MgtikListItem(
            title = u.name,
            onClick = { if (checked.isNotEmpty()) checked = if (u.id in checked) checked - u.id else checked + u.id else selected = u },
            onLongClick = { checked = if (u.id in checked) checked - u.id else checked + u.id },
            selectionMode = checked.isNotEmpty(), selected = u.id in checked,
            avatarColor = st?.let { userStatusColor(it) } ?: MaterialTheme.colorScheme.primary,
            overline = u.profile.takeIf { it.isNotBlank() },
            supportingLines = listOfNotNull(
                u.comment.takeIf { it.isNotBlank() },
                if (total > 0) stringResource(R.string.hui_used_fmt, formatLimitBytes(total)) else null
            ),
            badges = {
                if (st != null) UserStatusBadge(st)
                if (conn == HsConnection.ONLINE) ConnectionBadge(conn)
                // شارات استباقية لكل مستخدم، بنفس قواعد العدّ والفلاتر في رأس الشاشة.
                if (userMatchesStatus(u, T_NEW, ctx)) MgtikStatusChip(stringResource(R.string.hui_tpl_new), StatusTone.INFO)
                if (userMatchesStatus(u, T_NEAR_EXPIRY, ctx)) MgtikStatusChip(stringResource(R.string.hui_tpl_near_expiry), StatusTone.WARNING)
                if (userMatchesStatus(u, T_NEAR_DATA, ctx)) MgtikStatusChip(stringResource(R.string.hui_tpl_near_data), StatusTone.WARNING)
            },
            quickActions = { IconButton(onClick = { moreFor = u }) { Icon(Icons.Default.MoreVert, stringResource(R.string.hui_more_actions)) } }
        )
    }

    if (showFilters) MgtikFilterSheet(groups = groups, initial = selection, onApply = { selection = it }, onDismiss = { showFilters = false })
    if (showSmart) MgtikActionSheet(
        title = stringResource(R.string.hui_smart_actions), subtitle = null,
        actions = listOf(
            MgtikAction(stringResource(R.string.hui_smart_disable_expired_fmt, expiredUsers.size), Icons.Default.Block, { startOp(UserOp.DISABLE, expiredUsers) }, enabled = expiredUsers.isNotEmpty()),
            MgtikAction(stringResource(R.string.hui_smart_enable_disabled_fmt, disabledUsers.size), Icons.Default.CheckCircle, { startOp(UserOp.ENABLE, disabledUsers) }, enabled = disabledUsers.isNotEmpty()),
            MgtikAction(stringResource(R.string.hui_smart_select_visible_fmt, visible.size), Icons.Default.SelectAll, { checked = visible.map { it.id }.toSet() }, enabled = visible.isNotEmpty()),
            MgtikAction(stringResource(R.string.hui_export_visible_fmt, visible.size), Icons.Default.Save, { saveText(hotspotTxtName("hotspot_users"), usersTxt(visible)) }, enabled = visible.isNotEmpty()),
            MgtikAction(stringResource(R.string.hui_smart_refresh), Icons.Default.Refresh, { vm.loadUsers(true); vm.loadSessions(force = true); vm.loadProfiles(true) }),
            MgtikAction(stringResource(R.string.hui_smart_remove_expired_fmt, expiredUsers.size), Icons.Default.Delete, { startOp(UserOp.REMOVE, expiredUsers) }, destructive = true, enabled = expiredUsers.isNotEmpty())
        ),
        onDismiss = { showSmart = false }
    )
    if (pickProfile) ProfilePickerSheet(
        profiles = state.profiles.items.map { it.name },
        onPick = { pickProfile = false; startOp(UserOp.PROFILE, chosenUsers, OpParams(profile = it)) }, onDismiss = { pickProfile = false }
    )
    inputOp?.let { op ->
        BulkInputSheet(op, onSubmit = { prm -> inputOp = null; planParams = prm; plan = buildOpPlan(context, op, chosenUsers, sessionList, prm) }, onDismiss = { inputOp = null })
    }
    plan?.let { pl ->
        BulkPreviewSheet(
            pl,
            onConfirm = {
                plan = null
                when (pl.op) {
                    UserOp.ENABLE -> vm.bulkSetUsersDisabled(pl.eligible, false)
                    UserOp.DISABLE -> vm.bulkSetUsersDisabled(pl.eligible, true)
                    UserOp.REMOVE -> vm.bulkRemoveUsers(pl.eligible)
                    UserOp.PROFILE -> vm.bulkSetUsersProfile(pl.eligible, planParams.profile.orEmpty())
                    UserOp.LIMITS, UserOp.EXTEND, UserOp.COMMENT -> vm.bulkUpdateUsers(
                        when (pl.op) { UserOp.LIMITS -> R.string.hui_op_limits; UserOp.EXTEND -> R.string.hui_op_extend; else -> R.string.hui_op_comment }, pl.eligible, pl.attrsById
                    )
                    UserOp.DISCONNECT -> vm.bulkDisconnectSessions(pl.sessions)
                }
                checked = emptySet()
            },
            onDismiss = { plan = null }
        )
    }
    state.bulkReport?.let { rep -> BulkReportSheet(rep, busy = state.busyId != null, onRetry = { vm.retryBulkFailed() }, onDismiss = { vm.dismissBulkReport() }) }
    // قائمة «المزيد» من صف المستخدم: كل الإجراءات دون فتح التفاصيل
    moreFor?.let { u ->
        MgtikActionSheet(
            title = u.name, subtitle = u.profile.takeIf { it.isNotBlank() },
            actions = listOf(
                MgtikAction(stringResource(R.string.hotspot_action_edit), Icons.Default.Edit, { onEdit(u) }),
                MgtikAction(stringResource(R.string.ud_copy_user_data), Icons.Default.ContentCopy, { copyUser(u) }),
                MgtikAction(
                    stringResource(if (u.disabled) R.string.hotspot_action_enable else R.string.hotspot_action_disable),
                    if (u.disabled) Icons.Default.CheckCircle else Icons.Default.Block, { vm.setUserDisabled(u, !u.disabled) }
                ),
                MgtikAction(stringResource(R.string.hotspot_action_reset_counters), Icons.Default.RestartAlt, { confirmReset = u }, destructive = true),
                MgtikAction(stringResource(R.string.hotspot_action_remove), Icons.Default.Delete, { confirmRemove = u }, destructive = true)
            ),
            onDismiss = { moreFor = null }
        )
    }
    // يُقرأ المحدَّد من القائمة الحالية كي تنعكس نتيجة التعطيل/التفعيل بعد التحديث
    val current = selected?.let { s -> users.firstOrNull { it.id == s.id } }
    LaunchedEffect(current == null) { if (current == null) selected = null }
    // حالة الاتصال تحتاج قراءة الجلسات: مرة عند فتح المستخدم (لا استطلاع دوري)
    LaunchedEffect(current?.id) { if (current != null) vm.loadSessions(force = true) }
    current?.let { u ->
        val sessions = state.sessions.takeIf { it.loaded }?.items
        val st = HotspotUserStats.status(u)
        val mine = sessions?.filter { it.user.equals(u.name, ignoreCase = true) }.orEmpty()
        HotspotDetailSheet(
            title = u.name, subtitle = u.profile.takeIf { it.isNotBlank() },
            avatarColor = st?.let { userStatusColor(it) } ?: MaterialTheme.colorScheme.primary,
            header = {
                // الحالة والإحصائيات من النظام الموحّد؛ وهي مستقلة عن حالة الاتصال. Hotspot بلا وقت بدء ولا صلاحية بتاريخ
                UserStatusPanel(
                    status = st,
                    connection = HotspotUserStats.connection(u, sessions),
                    snapshot = HotspotUserStats.snapshot(u),
                    footnote = stringResource(R.string.us_hotspot_footnote)
                )
            },
            quick = listOf(
                MgtikAction(stringResource(R.string.hotspot_action_edit), Icons.Default.Edit, { onEdit(u); selected = null; showPassword = false }),
                MgtikAction(stringResource(R.string.ud_copy_user_data), Icons.Default.ContentCopy, { copyUser(u) }),
                MgtikAction(
                    stringResource(if (u.disabled) R.string.hotspot_action_enable else R.string.hotspot_action_disable),
                    if (u.disabled) Icons.Default.CheckCircle else Icons.Default.Block, { vm.setUserDisabled(u, !u.disabled) }
                ),
                // إجراءات الجلسات: تحتاج جلسات مقروءة؛ القطع وإعادة الاتصال لا معنى لهما دون جلسة قائمة
                MgtikAction(stringResource(R.string.hui_act_disconnect), Icons.Default.LinkOff, { vm.userSessionAction(u, mine, null, R.string.hui_msg_disconnected) }, enabled = mine.isNotEmpty()),
                MgtikAction(stringResource(R.string.hui_act_reconnect), Icons.Default.Sync, { vm.userSessionAction(u, mine, if (u.disabled) false else null, R.string.hui_msg_reconnect) }, enabled = mine.isNotEmpty() || u.disabled),
                MgtikAction(stringResource(R.string.hui_act_block), Icons.Default.PauseCircle, { confirmBlock = u }, enabled = !u.disabled && sessions != null)
            ),
            sections = listOf(
                HotspotDetailSection(
                    stringResource(R.string.hui_sec_sessions_fmt, mine.size),
                    mine.flatMapIndexed { i, ss ->
                        listOfNotNull(
                            HotspotDetailRow(stringResource(R.string.hui_sess_n_fmt, i + 1), ss.address, mono = true),
                            optRow(stringResource(R.string.hotspot_field_mac), ss.macAddress, mono = true),
                            optRow(stringResource(R.string.hui_sess_uptime), ss.uptime),
                            optRow(stringResource(R.string.hui_sess_idle), ss.idleTime),
                            optRow(stringResource(R.string.hui_sess_left), ss.sessionTimeLeft),
                            optRow(stringResource(R.string.hui_sess_server), ss.server),
                            optRow(stringResource(R.string.hui_sess_login_by), ss.loginBy),
                            HotspotDetailRow(stringResource(R.string.hotspot_field_upload) + " / " + stringResource(R.string.hotspot_field_download), formatLimitBytes(ss.bytesIn) + " / " + formatLimitBytes(ss.bytesOut))
                        )
                    },
                    initiallyExpanded = mine.isNotEmpty()
                ),
                HotspotDetailSection(
                    stringResource(R.string.hui_sec_account),
                    listOfNotNull(
                        HotspotDetailRow(stringResource(R.string.hotspot_field_profile), u.profile),
                        HotspotDetailRow(
                            stringResource(R.string.hotspot_field_password), if (showPassword) u.password.ifBlank { "-" } else "••••••", mono = true,
                            trailing = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        stringResource(if (showPassword) R.string.hotspot_action_hide_password else R.string.hotspot_action_show_password)
                                    )
                                }
                            }
                        ),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_comment), u.comment),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_server), u.server)
                    )
                ),
                HotspotDetailSection(
                    stringResource(R.string.hui_sec_usage),
                    listOfNotNull(
                        HotspotDetailRow(stringResource(R.string.hotspot_field_upload), formatLimitBytes(u.bytesIn)),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_download), formatLimitBytes(u.bytesOut)),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_limit_uptime), u.limitUptime),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_limit_bytes), if (u.limitBytesTotal > 0) formatLimitBytes(u.limitBytesTotal) else ""),
                        optRow(stringResource(R.string.hotspot_field_limit_bytes_in), if (u.limitBytesIn > 0) formatLimitBytes(u.limitBytesIn) else ""),
                        optRow(stringResource(R.string.hotspot_field_limit_bytes_out), if (u.limitBytesOut > 0) formatLimitBytes(u.limitBytesOut) else "")
                    )
                ),
                HotspotDetailSection(
                    stringResource(R.string.hui_sec_network),
                    listOfNotNull(
                        optRow(stringResource(R.string.hotspot_field_ip), u.address, mono = true),
                        optRow(stringResource(R.string.hotspot_field_mac), u.macAddress, mono = true),
                        optRow(stringResource(R.string.hotspot_field_email), u.email)
                    )
                )
            ),
            danger = listOf(
                MgtikAction(stringResource(R.string.hotspot_action_reset_counters), Icons.Default.RestartAlt, { confirmReset = u; selected = null; showPassword = false }, destructive = true),
                MgtikAction(stringResource(R.string.hotspot_action_remove), Icons.Default.Delete, { confirmRemove = u; selected = null; showPassword = false }, destructive = true)
            ),
            busy = state.busyId == u.id, onDismiss = { selected = null; showPassword = false }
        )
    }
    confirmBlock?.let { u ->
        val mine = state.sessions.takeIf { it.loaded }?.items?.filter { it.user.equals(u.name, ignoreCase = true) }.orEmpty()
        MgtikConfirmSheet(
            title = stringResource(R.string.hui_block_title_fmt, u.name), body = stringResource(R.string.hui_block_body_fmt, mine.size),
            confirmLabel = stringResource(R.string.hui_act_block), destructive = true,
            onConfirm = { confirmBlock = null; vm.userSessionAction(u, mine, true, R.string.hui_msg_blocked) }, onDismiss = { confirmBlock = null }
        )
    }
    confirmReset?.let { u ->
        MgtikConfirmSheet(
            title = stringResource(R.string.hotspot_reset_counters_title, u.name),
            body = stringResource(R.string.hotspot_reset_counters_body),
            confirmLabel = stringResource(R.string.hotspot_action_reset_counters), destructive = true,
            onConfirm = { confirmReset = null; vm.resetUserCounters(u) }, onDismiss = { confirmReset = null }
        )
    }
    confirmRemove?.let { u ->
        MgtikConfirmSheet(
            title = stringResource(R.string.hotspot_remove_title, u.name),
            body = stringResource(R.string.hotspot_remove_body),
            confirmLabel = stringResource(R.string.hotspot_action_remove), destructive = true,
            onConfirm = { confirmRemove = null; vm.removeUser(u) }, onDismiss = { confirmRemove = null }
        )
    }
}

// ───────────────────────── Profiles ─────────────────────────

@Composable
private fun ProfilesTab(
    state: HotspotUiState, vm: HotspotViewModel,
    onFabExpanded: (Boolean) -> Unit, onSelecting: (Boolean) -> Unit, onEdit: (HotspotUserProfile) -> Unit
) {
    var selected by remember { mutableStateOf<HotspotUserProfile?>(null) }
    var moreFor by remember { mutableStateOf<HotspotUserProfile?>(null) }
    var confirmRemove by remember { mutableStateOf<HotspotUserProfile?>(null) }
    // (الملف، true = تعطيل / false = تفعيل) لمستخدمي هذا الـ Profile
    var confirmToggle by remember { mutableStateOf<Pair<HotspotUserProfile, Boolean>?>(null) }
    LaunchedEffect(Unit) { vm.loadUsers() }
    var query by rememberSaveable { mutableStateOf("") }
    var selection by rememberFilterSelection()
    var showFilters by remember { mutableStateOf(false) }
    // تحديد جماعي يبقى عبر تدوير الشاشة/التنقل (معرّفات محفوظة)، ويُنقّى من المحذوف بعد كل تحديث
    var checkedIds by rememberSaveable { mutableStateOf(listOf<String>()) }
    val checked = checkedIds.toSet()
    fun setChecked(s: Set<String>) { checkedIds = s.toList() }
    var bulkConfirm by remember { mutableStateOf<String?>(null) }   // "ENABLE" | "DISABLE" | "REMOVE"
    var showSmart by remember { mutableStateOf(false) }
    val saveText = rememberTextSaver()
    LaunchedEffect(state.profiles.items) { val ids = state.profiles.items.map { it.id }.toSet(); if (state.profiles.loaded) setChecked(checked.filter { it in ids }.toSet()) }
    LaunchedEffect(checked.isNotEmpty()) { onSelecting(checked.isNotEmpty()) }
    DisposableEffect(Unit) { onDispose { onSelecting(false) } }

    val profiles = state.profiles.items
    val usersLoaded = state.users.loaded
    // عدد مستخدمي كل Profile من القائمة المقروءة فعلاً؛ لا أرقام قبل قراءتها
    val userCounts = remember(state.users.items, usersLoaded) {
        if (usersLoaded) state.users.items.groupingBy { it.profile }.eachCount() else emptyMap()
    }
    val usedCount = if (usersLoaded) profiles.count { (userCounts[it.name] ?: 0) > 0 } else 0
    val groups = buildList {
        if (usersLoaded) add(FilterGroup(G_USE, stringResource(R.string.hui_filter_use), listOf(FilterOption(K_USED, stringResource(R.string.hui_kpi_used)), FilterOption(K_UNUSED, stringResource(R.string.hui_kpi_unused)))))
    }
    val chips = activeFilters(groups, selection)
    val useSet = if (usersLoaded) selection.keys(G_USE) else emptySet()
    val visible = remember(profiles, query, useSet, userCounts) {
        val q = query.trim()
        profiles.filter { p ->
            (q.isEmpty() || p.name.contains(q, true) || p.rateLimit.contains(q, true)) &&
                (useSet.isEmpty() || useSet.any { k -> val n = userCounts[p.name] ?: 0; if (k == K_USED) n > 0 else n == 0 })
        }
    }
    val chosen = profiles.filter { it.id in checked }
    val chosenNames = chosen.map { it.name }.toSet()
    val chosenUsers = if (usersLoaded) state.users.items.filter { it.profile in chosenNames } else emptyList()
    val inUse = if (usersLoaded) chosen.filter { p -> state.users.items.any { it.profile == p.name } } else emptyList()
    val unusedProfiles = if (usersLoaded) profiles.filter { (userCounts[it.name] ?: 0) == 0 } else emptyList()

    HotspotListScaffold(
        section = state.profiles, visible = visible, itemKey = { it.id },
        emptyIcon = Icons.Default.Layers, emptyTitle = stringResource(R.string.hotspot_empty_profiles), emptyHint = stringResource(R.string.hui_empty_profiles_hint),
        filtered = query.isNotBlank() || chips.isNotEmpty(),
        onClearAll = { query = ""; selection = FilterSelection() },
        onRefresh = { vm.loadProfiles(true) },
        onFabExpanded = onFabExpanded,
        extraAction = { HotspotSmartButton { showSmart = true } },
        kpis = {
            val sel = selection.keys(G_USE)
            HotspotKpiTile(stringResource(R.string.hui_kpi_profiles), if (state.profiles.loaded) profiles.size.toString() else NOT_READ, MaterialTheme.colorScheme.primary, sel.isEmpty()) { selection = selection.withOnly(G_USE, null) }
            HotspotKpiTile(stringResource(R.string.hui_kpi_used), if (usersLoaded) usedCount.toString() else NOT_READ, LocalMgtikExtendedColors.current.success, usersLoaded && sel == setOf(K_USED),
                onClick = if (usersLoaded) ({ selection = selection.withOnly(G_USE, if (sel == setOf(K_USED)) null else K_USED) }) else null)
            HotspotKpiTile(stringResource(R.string.hui_kpi_unused), if (usersLoaded) (profiles.size - usedCount).toString() else NOT_READ, LocalMgtikExtendedColors.current.warning, usersLoaded && sel == setOf(K_UNUSED),
                onClick = if (usersLoaded) ({ selection = selection.withOnly(G_USE, if (sel == setOf(K_UNUSED)) null else K_UNUSED) }) else null)
        },
        query = query, onQuery = { query = it }, searchHint = stringResource(R.string.hui_search_profiles),
        filterCount = chips.size, onOpenFilters = if (groups.isNotEmpty()) ({ showFilters = true }) else null,
        chips = chips, onRemoveChip = { f -> selection = selection.remove(f.groupId, f.key) }, onClearChips = { selection = FilterSelection() },
        footer = {
            if (checked.isNotEmpty() || state.bulk != null) BulkBar(
                selectedCount = checked.size, visibleCount = visible.size, progress = state.bulk,
                onSelectAll = { setChecked(visible.map { it.id }.toSet()) }, onClear = { setChecked(emptySet()) },
                actions = listOf(
                    MgtikAction(stringResource(R.string.hprofbulk_enable_users), Icons.Default.CheckCircle, { bulkConfirm = "ENABLE" }, enabled = chosenUsers.isNotEmpty()),
                    MgtikAction(stringResource(R.string.hprofbulk_disable_users), Icons.Default.Block, { bulkConfirm = "DISABLE" }, enabled = chosenUsers.isNotEmpty()),
                    MgtikAction(stringResource(R.string.hui_export_selected), Icons.Default.Save, { saveText(hotspotTxtName("hotspot_profiles"), profilesTxt(chosen, userCounts.takeIf { usersLoaded })) }),
                    // الحذف لا يُتاح إلا بعد قراءة المستخدمين ومع عدم وجود ملف مستعمل ضمن المحدد
                    MgtikAction(stringResource(R.string.hbulk_delete), Icons.Default.Delete, { bulkConfirm = "REMOVE" }, enabled = usersLoaded && inUse.isEmpty(), destructive = true)
                )
            )
        }
    ) { p ->
        val n = userCounts[p.name] ?: 0
        MgtikListItem(
            title = p.name,
            onClick = { if (checked.isNotEmpty()) setChecked(if (p.id in checked) checked - p.id else checked + p.id) else selected = p },
            onLongClick = { setChecked(if (p.id in checked) checked - p.id else checked + p.id) },
            selectionMode = checked.isNotEmpty(), selected = p.id in checked,
            overline = p.rateLimit.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_rate_limit) + ": " + it },
            supportingLines = listOfNotNull(
                p.sharedUsers.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_shared_users) + ": " + it },
                p.sessionTimeout.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_session_timeout) + ": " + it }
            ),
            badges = {
                if (usersLoaded) MgtikStatusChip(stringResource(R.string.hprof_users_count_fmt, n), if (n > 0) StatusTone.INFO else StatusTone.NEUTRAL)
            },
            quickActions = { IconButton(onClick = { moreFor = p }) { Icon(Icons.Default.MoreVert, stringResource(R.string.hui_more_actions)) } }
        )
    }
    if (showFilters) MgtikFilterSheet(groups = groups, initial = selection, onApply = { selection = it }, onDismiss = { showFilters = false })
    if (showSmart) MgtikActionSheet(
        title = stringResource(R.string.hui_smart_actions), subtitle = null,
        actions = listOf(
            MgtikAction(stringResource(R.string.hui_smart_select_visible_fmt, visible.size), Icons.Default.SelectAll, { setChecked(visible.map { it.id }.toSet()) }, enabled = visible.isNotEmpty()),
            MgtikAction(stringResource(R.string.hui_export_visible_fmt, visible.size), Icons.Default.Save, { saveText(hotspotTxtName("hotspot_profiles"), profilesTxt(visible, userCounts.takeIf { usersLoaded })) }, enabled = visible.isNotEmpty()),
            MgtikAction(stringResource(R.string.hui_smart_refresh), Icons.Default.Refresh, { vm.loadProfiles(true); vm.loadUsers(true) }),
            MgtikAction(stringResource(R.string.hui_smart_remove_unused_fmt, unusedProfiles.size), Icons.Default.Delete, { setChecked(unusedProfiles.map { it.id }.toSet()); bulkConfirm = "REMOVE" }, destructive = true, enabled = unusedProfiles.isNotEmpty())
        ),
        onDismiss = { showSmart = false }
    )
    bulkConfirm?.let { kind ->
        val remove = kind == "REMOVE"
        MgtikConfirmSheet(
            title = if (remove) stringResource(R.string.hprofbulk_confirm_remove_fmt, chosen.size)
                    else stringResource(if (kind == "ENABLE") R.string.hprofbulk_confirm_enable_fmt else R.string.hprofbulk_confirm_disable_fmt, chosenUsers.size, chosen.size),
            body = stringResource(if (remove) R.string.hprofbulk_remove_body else R.string.hprofbulk_users_body),
            confirmLabel = stringResource(when (kind) { "ENABLE" -> R.string.hbulk_enable; "DISABLE" -> R.string.hbulk_disable; else -> R.string.hbulk_delete }),
            destructive = kind != "ENABLE",
            onConfirm = {
                bulkConfirm = null
                when (kind) {
                    "ENABLE" -> vm.bulkSetUsersDisabled(chosenUsers, false)
                    "DISABLE" -> vm.bulkSetUsersDisabled(chosenUsers, true)
                    else -> vm.bulkRemoveProfiles(chosen)
                }
                setChecked(emptySet())
            },
            onDismiss = { bulkConfirm = null }
        )
    }
    moreFor?.let { p ->
        MgtikActionSheet(
            title = p.name, subtitle = p.rateLimit.takeIf { it.isNotBlank() },
            actions = listOf(
                MgtikAction(stringResource(R.string.hotspot_action_edit), Icons.Default.Edit, { onEdit(p) }),
                MgtikAction(stringResource(R.string.hotspot_action_enable_profile_users), Icons.Default.CheckCircle, { confirmToggle = p to false }),
                MgtikAction(stringResource(R.string.hotspot_action_disable_profile_users), Icons.Default.Block, { confirmToggle = p to true }),
                MgtikAction(stringResource(R.string.hotspot_action_remove_profile), Icons.Default.Delete, { confirmRemove = p }, destructive = true)
            ),
            onDismiss = { moreFor = null }
        )
    }
    selected?.let { p ->
        HotspotDetailSheet(
            title = p.name, subtitle = p.rateLimit.takeIf { it.isNotBlank() },
            avatarColor = MaterialTheme.colorScheme.primary,
            quick = listOf(
                MgtikAction(stringResource(R.string.hotspot_action_edit), Icons.Default.Edit, { onEdit(p); selected = null }),
                MgtikAction(stringResource(R.string.hotspot_action_enable_profile_users), Icons.Default.CheckCircle, { confirmToggle = p to false; selected = null }),
                MgtikAction(stringResource(R.string.hotspot_action_disable_profile_users), Icons.Default.Block, { confirmToggle = p to true; selected = null })
            ),
            sections = listOf(
                HotspotDetailSection(
                    stringResource(R.string.hui_sec_limits),
                    listOfNotNull(
                        if (usersLoaded) HotspotDetailRow(stringResource(R.string.hui_users_in_profile), (userCounts[p.name] ?: 0).toString()) else null,
                        HotspotDetailRow(stringResource(R.string.hotspot_field_rate_limit), p.rateLimit),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_shared_users), p.sharedUsers),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_session_timeout), p.sessionTimeout),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_idle_timeout), p.idleTimeout),
                        HotspotDetailRow(stringResource(R.string.hotspot_field_address_pool), p.addressPool)
                    )
                ),
                HotspotDetailSection(
                    stringResource(R.string.hui_sec_advanced),
                    listOfNotNull(
                        optRow(stringResource(R.string.hotspot_field_keepalive_timeout), p.keepaliveTimeout),
                        optRow(stringResource(R.string.hotspot_field_status_autorefresh), p.statusAutorefresh),
                        optRow(stringResource(R.string.hotspot_field_mac_cookie_timeout), p.macCookieTimeout),
                        optRow(stringResource(R.string.hotspot_field_add_mac_cookie), p.addMacCookie),
                        optRow(stringResource(R.string.hotspot_field_transparent_proxy), p.transparentProxy),
                        optRow(stringResource(R.string.hotspot_field_on_login), p.onLogin, mono = true),
                        optRow(stringResource(R.string.hotspot_field_on_logout), p.onLogout, mono = true)
                    ),
                    initiallyExpanded = false
                )
            ),
            danger = listOf(
                MgtikAction(stringResource(R.string.hotspot_action_remove_profile), Icons.Default.Delete, { confirmRemove = p; selected = null }, destructive = true)
            ),
            busy = state.busyId == p.id, onDismiss = { selected = null }
        )
    }
    confirmToggle?.let { (p, disable) ->
        MgtikConfirmSheet(
            title = stringResource(if (disable) R.string.hotspot_disable_profile_users_title else R.string.hotspot_enable_profile_users_title, p.name),
            body = stringResource(if (disable) R.string.hotspot_disable_profile_users_body else R.string.hotspot_enable_profile_users_body),
            confirmLabel = stringResource(if (disable) R.string.hotspot_action_disable_profile_users else R.string.hotspot_action_enable_profile_users),
            destructive = disable,
            onConfirm = { confirmToggle = null; vm.setProfileUsersDisabled(p, disable) }, onDismiss = { confirmToggle = null }
        )
    }
    confirmRemove?.let { p ->
        MgtikConfirmSheet(
            title = stringResource(R.string.hotspot_remove_profile_title, p.name),
            body = stringResource(R.string.hotspot_remove_profile_body) + state.users.items.count { it.profile == p.name }.takeIf { state.users.loaded && it > 0 }
                ?.let { "\n" + stringResource(R.string.hprof_remove_in_use_fmt, it) }.orEmpty(),
            confirmLabel = stringResource(R.string.hotspot_action_remove_profile), destructive = true,
            onConfirm = { confirmRemove = null; vm.removeProfile(p) }, onDismiss = { confirmRemove = null }
        )
    }
}

// ───────────────────────── نماذج الإنشاء والتعديل ─────────────────────────

/** سياق حقول نموذج واحد: القيم الحالية والأصلية والمتغيّر والأخطاء، كي تُرسم الحقول بسطر واحد لكل حقل. */
private class FieldCtx(
    val cur: Map<String, String>, val orig: Map<String, String>, val changed: Set<String>,
    val error: (String) -> String?, val set: (String, String) -> Unit, val enabled: Boolean
)

@Composable
private fun FieldCtx.InputField(
    id: String, label: String, hint: String? = null, numeric: Boolean = false, singleLine: Boolean = true,
    secret: Boolean = false, readOnly: Boolean = false, filter: (String) -> String = { it }
) {
    SmartTextField(
        label = label, value = cur[id].orEmpty(), onChange = { set(id, filter(it)) },
        changed = id in changed, was = orig[id], onRevert = { set(id, orig[id].orEmpty()) },
        error = error(id), hint = hint, enabled = enabled && !readOnly, singleLine = singleLine, numeric = numeric, showWas = !secret
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserFormSheet(
    initial: HotspotUser, profiles: List<String>, save: FormSaveState, onSubmit: (HotspotUserForm) -> Unit, onDismiss: () -> Unit
) {
    val specs = HotspotEditSpecs.USER
    val original = remember(initial) { HotspotUserForm.from(initial) }
    var f by remember(initial) { mutableStateOf(original) }
    val origV = remember(original) { original.values() }
    val curV = f.values()
    val changed = FormEditEngine.changedIds(specs, origV, curV)
    val problems = FormEditEngine.validate(specs, origV, curV, FormEditEngine.Context(knownProfiles = profiles.toSet()))
    val problemTexts = problems.mapValues { (_, p) -> fieldProblemText(p) }
    // رفض الراوتر يبقى بجانب حقله ما دامت قيمته كما أُرسلت؛ أول تعديل عليه يزيله
    val failed = save as? FormSaveState.Failed
    val snapshot = remember(save) { failed?.fieldId?.let { it to curV[it].orEmpty() } }
    val routerText = failed?.let { routerFieldErrorText(it) }
    val U = HotspotEditSpecs.U
    val labels = mapOf(
        U.PASSWORD to stringResource(R.string.hotspot_field_password), U.PROFILE to stringResource(R.string.hotspot_field_profile),
        U.COMMENT to stringResource(R.string.hotspot_field_comment), U.LIMIT_UPTIME to stringResource(R.string.hotspot_field_limit_uptime),
        U.LIMIT_TOTAL to stringResource(R.string.hotspot_field_limit_bytes_hint), U.LIMIT_IN to stringResource(R.string.hotspot_field_limit_bytes_in),
        U.LIMIT_OUT to stringResource(R.string.hotspot_field_limit_bytes_out), U.SERVER to stringResource(R.string.hotspot_field_server),
        U.EMAIL to stringResource(R.string.hotspot_field_email), U.ADDRESS to stringResource(R.string.hotspot_field_ip), U.MAC to stringResource(R.string.hotspot_field_mac)
    )
    val blocked = when {
        problems.isNotEmpty() -> stringResource(R.string.hform_blocked_fix_errors)
        changed.isEmpty() -> stringResource(R.string.hform_blocked_no_changes)
        else -> null
    }
    EditSheet(
        title = stringResource(R.string.hotspot_action_edit) + " · " + initial.name,
        changedCount = changed.size, showChangeBar = true, blockedReason = blocked, save = save,
        failedFieldLabel = failed?.fieldId?.let { labels[it] },
        onSave = { onSubmit(f) }, onRevertAll = { f = original }, onDismiss = onDismiss
    ) { enabled ->
        val ctx = FieldCtx(
            cur = curV, orig = origV, changed = changed, enabled = enabled, set = { id, v -> f = f.with(id, v) },
            error = { id -> problemTexts[id] ?: if (snapshot != null && snapshot.first == id && snapshot.second == curV[id].orEmpty()) routerText else null }
        )
        ctx.InputField(U.NAME, stringResource(R.string.hotspot_field_name), readOnly = true)
        ctx.InputField(U.PASSWORD, labels.getValue(U.PASSWORD), secret = true)
        ctx.InputField(U.PROFILE, labels.getValue(U.PROFILE))
        if (profiles.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            profiles.forEach { n -> FilterChip(selected = f.profile == n, enabled = enabled, onClick = { f = f.copy(profile = n) }, label = { Text(n) }) }
        }
        ctx.InputField(U.COMMENT, labels.getValue(U.COMMENT))
        ctx.InputField(U.LIMIT_UPTIME, labels.getValue(U.LIMIT_UPTIME), hint = stringResource(R.string.hform_hint_uptime))
        ctx.InputField(U.LIMIT_TOTAL, labels.getValue(U.LIMIT_TOTAL), numeric = true, filter = { it.filter(Char::isDigit) })
        ctx.InputField(U.LIMIT_IN, labels.getValue(U.LIMIT_IN), hint = stringResource(R.string.hform_hint_bytes), numeric = true, filter = { it.filter(Char::isDigit) })
        ctx.InputField(U.LIMIT_OUT, labels.getValue(U.LIMIT_OUT), hint = stringResource(R.string.hform_hint_bytes), numeric = true, filter = { it.filter(Char::isDigit) })
        ctx.InputField(U.SERVER, labels.getValue(U.SERVER), hint = stringResource(R.string.hform_hint_server))
        ctx.InputField(U.EMAIL, labels.getValue(U.EMAIL))
        ctx.InputField(U.ADDRESS, labels.getValue(U.ADDRESS), hint = stringResource(R.string.hform_hint_clear_ip))
        ctx.InputField(U.MAC, labels.getValue(U.MAC), hint = stringResource(R.string.hform_hint_clear_mac))
    }
}

@Composable
private fun ProfileFormSheet(
    initial: HotspotUserProfile?, existingNames: Set<String>, save: FormSaveState, onSubmit: (HotspotProfileForm) -> Unit, onDismiss: () -> Unit
) {
    val isNew = initial == null
    val specs = HotspotEditSpecs.PROFILE
    val original = remember(initial) { initial?.let { HotspotProfileForm.from(it) } ?: HotspotProfileForm() }
    var f by remember(initial) { mutableStateOf(original) }
    val origV = remember(original) { original.values() }
    val curV = f.values()
    val changed = FormEditEngine.changedIds(specs, origV, curV)
    val problems = FormEditEngine.validate(specs, origV, curV, FormEditEngine.Context(isNew = isNew, existingNames = existingNames))
    // اسم فارغ في نموذج جديد لم يُلمس بعد: لا خطأ أحمر مبكر، لكن الحفظ معطّل بسببه
    val visible = problems.filterKeys { !(it == HotspotEditSpecs.P.NAME && f.name.isEmpty()) }
    val problemTexts = visible.mapValues { (_, p) -> fieldProblemText(p) }
    val failed = save as? FormSaveState.Failed
    val snapshot = remember(save) { failed?.fieldId?.let { it to curV[it].orEmpty() } }
    val routerText = failed?.let { routerFieldErrorText(it) }
    val P = HotspotEditSpecs.P
    val labels = mapOf(
        P.NAME to stringResource(R.string.hotspot_field_name), P.RATE to stringResource(R.string.hotspot_field_rate_limit_hint),
        P.SHARED to stringResource(R.string.hotspot_field_shared_users), P.SESSION to stringResource(R.string.hotspot_field_session_timeout),
        P.IDLE to stringResource(R.string.hotspot_field_idle_timeout), P.KEEPALIVE to stringResource(R.string.hotspot_field_keepalive_timeout),
        P.POOL to stringResource(R.string.hotspot_field_address_pool), P.AUTOREFRESH to stringResource(R.string.hotspot_field_status_autorefresh),
        P.MAC_COOKIE_TIMEOUT to stringResource(R.string.hotspot_field_mac_cookie_timeout), P.ADD_MAC_COOKIE to stringResource(R.string.hotspot_field_add_mac_cookie),
        P.PROXY to stringResource(R.string.hotspot_field_transparent_proxy), P.ON_LOGIN to stringResource(R.string.hotspot_field_on_login),
        P.ON_LOGOUT to stringResource(R.string.hotspot_field_on_logout)
    )
    val blocked = when {
        isNew && f.name.isBlank() -> stringResource(R.string.hprof_err_required)
        visible.isNotEmpty() -> stringResource(R.string.hform_blocked_fix_errors)
        !isNew && changed.isEmpty() -> stringResource(R.string.hform_blocked_no_changes)
        else -> null
    }
    val unset = stringResource(R.string.hprof_unset)
    EditSheet(
        title = if (isNew) stringResource(R.string.hotspot_action_add_profile) else stringResource(R.string.hotspot_action_edit) + " · " + initial?.name.orEmpty(),
        changedCount = changed.size, showChangeBar = !isNew, blockedReason = blocked, save = save,
        failedFieldLabel = failed?.fieldId?.let { labels[it] },
        onSave = { onSubmit(f) }, onRevertAll = { f = original }, onDismiss = onDismiss
    ) { enabled ->
        val ctx = FieldCtx(
            cur = curV, orig = origV, changed = changed, enabled = enabled, set = { id, v -> f = f.with(id, v) },
            error = { id -> problemTexts[id] ?: if (snapshot != null && snapshot.first == id && snapshot.second == curV[id].orEmpty()) routerText else null }
        )
        @Composable fun YesNo(id: String) {
            // «غير محدد» خيار فقط حين لا قيمة على الراوتر؛ المضبوط لا يُمسح (RouterOS لا يقبل فارغاً له)
            val options = buildList { if (origV[id].isNullOrBlank()) add("" to unset); add("yes" to "yes"); add("no" to "no") }
            ChoiceField(
                label = labels.getValue(id), options = options, value = curV[id].orEmpty(), onChange = { f = f.with(id, it) },
                changed = id in changed, onRevert = { f = f.with(id, origV[id].orEmpty()) }, error = ctx.error(id), enabled = enabled
            )
        }
        ctx.InputField(P.NAME, labels.getValue(P.NAME), readOnly = !isNew)
        ctx.InputField(P.RATE, labels.getValue(P.RATE), hint = stringResource(R.string.hprof_hint_rate))
        ctx.InputField(P.SHARED, labels.getValue(P.SHARED), hint = stringResource(R.string.hprof_hint_shared), filter = { it.filter { c -> c.isLetterOrDigit() } })
        ctx.InputField(P.SESSION, labels.getValue(P.SESSION), hint = stringResource(R.string.hprof_hint_time))
        ctx.InputField(P.IDLE, labels.getValue(P.IDLE), hint = stringResource(R.string.hprof_hint_time_none))
        ctx.InputField(P.KEEPALIVE, labels.getValue(P.KEEPALIVE), hint = stringResource(R.string.hprof_hint_time_none))
        ctx.InputField(P.POOL, labels.getValue(P.POOL), hint = stringResource(R.string.hprof_hint_pool))
        ctx.InputField(P.AUTOREFRESH, labels.getValue(P.AUTOREFRESH), hint = stringResource(R.string.hprof_hint_time))
        ctx.InputField(P.MAC_COOKIE_TIMEOUT, labels.getValue(P.MAC_COOKIE_TIMEOUT), hint = stringResource(R.string.hprof_hint_time))
        YesNo(P.ADD_MAC_COOKIE)
        YesNo(P.PROXY)
        ctx.InputField(P.ON_LOGIN, labels.getValue(P.ON_LOGIN), singleLine = false)
        ctx.InputField(P.ON_LOGOUT, labels.getValue(P.ON_LOGOUT), singleLine = false)
    }
}
