@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.backuppolicy.BackupKind
import ps.mgtik.hotspot.domain.backuppolicy.CatalogItem
import ps.mgtik.hotspot.domain.backuppolicy.CopyLocation
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterGroup
import ps.mgtik.hotspot.ui.screens.modules.CenterHomeScreen
import ps.mgtik.hotspot.ui.screens.modules.CenterAction
import ps.mgtik.hotspot.ui.screens.modules.CenterBanner
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.BackupCenterViewModel
import ps.mgtik.hotspot.ui.viewmodel.CenterUiState

/** شاشات مركز النسخ؛ لكل منها مسار مستقل `s38_backup_center/{page}`. */
enum class BackupPage(@androidx.annotation.StringRes val title: Int) {
    OVERVIEW(R.string.center_bk_overview), LIBRARY(R.string.center_bk_library), POLICIES(R.string.center_bk_policies),
    UM_DATABASE(R.string.rb_tab_um), ROUTER_FILES(R.string.rb_tab_router), WEB_LOGIN(R.string.wl_tab), ACTIVITY(R.string.center_bk_activity)
}

/**
 * S38 - مركز النسخ الاحتياطي. [page] = null: لوحة البطاقات؛ وإلا شاشة الوظيفة. بيانات التطبيق المحلية (مركز قاعدة البيانات)
 * مجموعة منفصلة عن نسخ مايكروتك (User Manager وإعدادات الراوتر وصفحة الدخول).
 */
@Composable
fun S38_BackupHubScreen(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    page: BackupPage? = null,
    viewModel: BackupCenterViewModel = hiltViewModel(key = "backup_center")
) {
    val s by viewModel.ui.collectAsState()
    fun open(p: BackupPage) = onOpen("${ps.mgtik.hotspot.ui.navigation.Screen.BackupCenter.route}/${p.name}")
    // الـ ViewModel يعيش مع النشاط: تُعاد قراءة المخزون عند كل دخول إن لم تكن هناك عملية جارية
    LaunchedEffect(Unit) { if (!s.busy && !s.loading) viewModel.refresh() }
    // فتح من إشعار: التلميح يُستهلك مرة واحدة على لوحة البطاقات ويفتح الشاشة المقصودة
    if (page == null) LaunchedEffect(Unit) {
        when (ps.mgtik.hotspot.ui.navigation.NotificationTabHint.consumeBackupTab()) {
            0 -> open(BackupPage.UM_DATABASE)
            1 -> open(BackupPage.ROUTER_FILES)
            3 -> open(BackupPage.POLICIES)
        }
    }
    var showTemplates by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    val noticeText = s.notice?.let { bkcNoticeText(it) }
    LaunchedEffect(s.notice) { if (noticeText != null) { snackbar.showSnackbar(noticeText); viewModel.consumeNotice() } }

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) viewModel.onFolderPicked(uri) }
    var exportKey by rememberSaveable { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = s.inventory.items.firstOrNull { it.key == exportKey }
        if (uri != null && item != null) { if (item.kind == BackupKind.UM_DATABASE) viewModel.exportUmTo(item, uri) else viewModel.downloadRouterTo(item, uri) }
        exportKey = null
    }
    val pickFolder: () -> Unit = { folderLauncher.launch(null) }
    val connected = s.connection == RouterConnectionState.CONNECTED
    val units = s.inventory.routerInfo?.storage.orEmpty()

    if (page == null) {
        BackupCardsHome(s, onOpen, ::open, onBack)
    }

    if (page != null) Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(page?.title ?: R.string.rb_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.umdb_back), onClick = onBack) },
                actions = { MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = stringResource(R.string.umdb_refresh), onClick = viewModel::refresh, enabled = !s.loading) }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (s.loading || s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            s.progress?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding)) }
            Box(Modifier.weight(1f)) {
                when (page) {
                    BackupPage.OVERVIEW -> BackupHomeTab(s, onQuick = viewModel::openQuick, onNewPolicy = { showTemplates = true }, onPickFolder = pickFolder, onOpenPolicies = { open(BackupPage.POLICIES) }, onRunPolicy = viewModel::runPolicyNow)
                    BackupPage.LIBRARY -> BackupLibraryTab(
                        s, canCopyToPhone = s.defaultFolder.treeUri.isNotBlank(),
                        onRestore = viewModel::requestRestore, onCopyToPhone = viewModel::copyToDefaultFolder,
                        onExport = { item: CatalogItem -> exportKey = item.key; exportLauncher.launch(exportName(item)) }, onDelete = viewModel::requestDelete
                    )
                    BackupPage.POLICIES -> BackupPoliciesTab(s, onNew = { showTemplates = true }, onEdit = viewModel::editPolicy, onToggle = viewModel::setPolicyEnabled, onRun = viewModel::runPolicyNow, onDeleteTemplate = viewModel::deleteTemplate)
                    BackupPage.UM_DATABASE -> S38_UmDatabaseScreen(onBack = onBack, embedded = true)
                    BackupPage.ROUTER_FILES -> RouterBackupTab()
                    BackupPage.WEB_LOGIN -> WebLoginBackupTab()
                    BackupPage.ACTIVITY -> BackupActivityContent(s.runs)
                }
            }
        }
    }

    if (showTemplates) TemplatePickerSheet(s.userTemplates, onPick = { id -> showTemplates = false; viewModel.newPolicyFrom(id) }, onDismiss = { showTemplates = false })

    s.policyDraft?.let { d ->
        PolicyEditorSheet(d, units, s.inventory.folders, s.defaultFolder, onChange = viewModel::updateDraft, onTemplateName = viewModel::setTemplateName, onPickFolder = pickFolder,
            onSave = viewModel::savePolicy, onDelete = { viewModel.deletePolicy(d.policy.id) }, onDismiss = viewModel::dismissDialogs)
    }
    s.quickDraft?.let { q ->
        QuickBackupSheet(q, s.userTemplates, units, s.inventory.folders, s.defaultFolder, canRun = connected && !s.busy, onChange = viewModel::updateQuick, onPickFolder = pickFolder,
            onConfirm = viewModel::confirmQuick, onDismiss = viewModel::dismissDialogs)
    }
    s.restorePlan?.let { RestoreDialog(it, viewModel::setRestorePassword, viewModel::confirmRestore, viewModel::dismissDialogs) }
    s.deleteTarget?.let { DeleteDialog(it, viewModel::confirmDelete, viewModel::dismissDialogs) }
}

/** اسم الملف المقترح عند التصدير: اسم النسخة بامتدادها الصحيح. */
private fun exportName(i: CatalogItem): String =
    i.copy(CopyLocation.ROUTER)?.displayName?.substringAfterLast('/') ?: (i.baseName + "." + i.kind.extension)

/** لوحة البطاقات: نطاق مايكروتك ونطاق بيانات التطبيق المحلية منفصلان. */
@Composable
private fun BackupCardsHome(s: CenterUiState, onOpen: (String) -> Unit, open: (BackupPage) -> Unit, onBack: () -> Unit) {
    val base = ps.mgtik.hotspot.ui.navigation.Screen.BackupCenter.route
    val local = ps.mgtik.hotspot.ui.navigation.Screen.LocalDatabaseCenter.route
    fun card(p: BackupPage, desc: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, metric: String? = null) =
        CenterCard(p.title, desc, icon, "$base/${p.name}", metric)
    val status = when {
        s.loading -> stringResource(R.string.center_loading)
        s.connection != RouterConnectionState.CONNECTED -> stringResource(R.string.center_offline)
        s.alerts.isNotEmpty() -> stringResource(R.string.center_bk_alerts_fmt, s.alerts.size)
        else -> null
    }
    CenterHomeScreen(
        title = R.string.rb_title,
        onOpen = onOpen,
        onBack = onBack,
        banner = status?.let { text -> { CenterBanner(text) } },
        primary = CenterAction(R.string.center_bk_quick, Icons.Default.Backup) { open(BackupPage.OVERVIEW) },
        main = listOf(
            card(BackupPage.LIBRARY, R.string.center_bk_library_desc, Icons.Default.FolderCopy, if (s.loading) null else s.inventory.items.size.toString()),
            card(BackupPage.POLICIES, R.string.center_bk_policies_desc, Icons.Default.Schedule, s.policies.size.toString()),
            card(BackupPage.UM_DATABASE, R.string.rb_desc_um, Icons.Default.Storage),
            card(BackupPage.ROUTER_FILES, R.string.center_bk_router_desc, Icons.Default.Router)
        ),
        more = listOf(
            CenterGroup(R.string.center_group_more, listOf(
                card(BackupPage.WEB_LOGIN, R.string.center_bk_web_desc, Icons.Default.Web),
                card(BackupPage.ACTIVITY, R.string.center_bk_activity_desc, Icons.Default.History)
            )),
            CenterGroup(R.string.center_bk_group_local, listOf(
                CenterCard(R.string.center_bk_local, R.string.center_bk_local_desc, Icons.Default.PhoneAndroid, "$local/BACKUP"),
                CenterCard(R.string.center_bk_local_log, R.string.center_bk_local_log_desc, Icons.Default.History, "$local/ACTIVITY")
            ))
        )
    )
}
