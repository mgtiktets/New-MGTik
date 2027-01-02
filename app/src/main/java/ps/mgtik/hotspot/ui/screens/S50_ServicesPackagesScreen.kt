package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import ps.mgtik.hotspot.ui.screens.modules.CenterHomeScreen
import ps.mgtik.hotspot.ui.screens.modules.CenterGroup
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterBanner
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.OpenableColumns
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.servicespackages.ChangeResult
import ps.mgtik.hotspot.data.servicespackages.PackageAction
import ps.mgtik.hotspot.domain.servicespackages.*
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikConfirmSheet
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.ServicesPackagesUiState
import ps.mgtik.hotspot.ui.viewmodel.ServicesPackagesViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val NO_SECTION = -1
private val TABS = listOf(R.string.sp_tab_overview, R.string.sp_tab_packages, R.string.sp_tab_services, R.string.sp_tab_deployment, R.string.sp_tab_activity)

@Composable
fun S50_ServicesPackagesScreen(onBack: () -> Unit, onOpenCenter: (String) -> Unit = {}, viewModel: ServicesPackagesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val activity by viewModel.activity.collectAsState()
    // NO_SECTION = لوحة البطاقات، وإلا رقم القسم المفتوح في TABS
    var tab by rememberSaveable { mutableIntStateOf(NO_SECTION) }
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<RouterService?>(null) }
    var openEvent by remember { mutableStateOf<OpsEvent?>(null) }
    val deployment by viewModel.deployment.collectAsState()
    var selected by remember(deployment.catalog) { mutableStateOf(emptySet<String>()) }
    var confirmTransfer by remember { mutableStateOf(false) }
    var confirmReboot by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var pendingPackageAction by remember { mutableStateOf<Pair<String, PackageAction>?>(null) }
    var localPackageFile by remember { mutableStateOf<File?>(null) }
    var localPackageError by remember { mutableStateOf<String?>(null) }
    var confirmLocalUpload by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val localPackagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val displayName = withContext(Dispatchers.IO) {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                } ?: "package.npk"
                val safeName = displayName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
                val target = File(context.cacheDir, safeName)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= 200L * 1024 * 1024) { "حجم الحزمة يتجاوز 200 MiB" }
                                output.write(buffer, 0, count)
                            }
                        }
                    } ?: throw IllegalStateException("تعذر قراءة الملف المحدد")
                }
                localPackageFile = target
                localPackageError = null
                confirmLocalUpload = true
            } catch (e: Exception) {
                localPackageError = e.message ?: "تعذر قراءة الملف"
            }
        }
    }
    // بعد انتهاء نقل أو تثبيت تُقرأ حالة الراوتر من جديد
    LaunchedEffect(deployment.busy) {
        if (!deployment.busy && (deployment.stage != null || deployment.install != null)) viewModel.refresh()
    }
    val busy = state.busy || deployment.busy

    BackHandler(enabled = tab != NO_SECTION) { tab = NO_SECTION }

    if (tab == NO_SECTION) {
        ServicesPackagesHome(state, activity.size, onBack) { tab = it }
    } else Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(TABS.getOrElse(tab) { R.string.drawer_item_services_packages })) },
            navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.umdb_back), onClick = { tab = NO_SECTION }) },
            actions = {
                MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = stringResource(R.string.net_refresh), onClick = viewModel::refresh, enabled = !busy)
            }
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)
            ) {
                state.errorResId?.let { error ->
                    item { Text(stringResource(error), color = MaterialTheme.colorScheme.error) }
                }
                state.packageNotice?.let { notice -> item { Muted(notice) } }
                if (tab == 4) activityTab(activity) { openEvent = it }
                else if (tab == 3) deploymentTab(
                    deployment, selected,
                    onToggle = { selected = if (it in selected) selected - it else selected + it },
                    onLoad = viewModel::loadCatalog,
                    onTransfer = { confirmTransfer = true },
                    onReboot = { confirmReboot = true },
                    onCancel = viewModel::cancelDeployment,
                    onDelete = { deleting = it },
                    onPickLocal = { localPackagePicker.launch(arrayOf("application/octet-stream", "application/x-binary", "*/*")) },
                    onOpenOfficialUrl = { uriHandler.openUri(it) }
                )
                else state.inventory?.let { inv ->
                    item { Muted(stringResource(R.string.sp_read_at, time(inv.readAtMs))) }
                    when (tab) {
                        0 -> overviewTab(state, inv, viewModel)
                        1 -> packagesTab(inv, query, { query = it }, busy, viewModel, onOpenCenter)
                        else -> servicesTab(inv, busy, viewModel) { editing = it }
                    }
                }
            }
        }
    }

    editing?.let { s -> EditServiceDialog(s, onDismiss = { editing = null }, onSubmit = { editing = null; viewModel.request(it) }) }
    state.pending?.let { ChangeSheet(it, viewModel) }
    state.lastResult?.let { ResultDialog(it, viewModel::dismissResult) }
    openEvent?.let { EventDialog(it) { openEvent = null } }

    val archive = deployment.catalog
    if (confirmLocalUpload && localPackageFile != null) {
        val ftpOff = state.inventory?.services?.any { it.kind == ServiceKind.FTP && it.disabled } == true
        MgtikConfirmSheet(
            title = "رفع الحزمة من الهاتف",
            body = "سيتم التحقق من ترويسة NPK ومطابقة اسم الملف لإصدار الراوتر ومعماريته ثم رفعه. بعد ذلك يلزم تأكيد إعادة التشغيل. استخدم ملفاً رسمياً موثوقاً؛ لا يجري التطبيق تحقق SHA-256 لهذا الملف. FTP غير مشفّر؛ استخدمه على شبكة موثوقة فقط." + if (ftpOff) "\nسيُفعّل FTP مؤقتاً للنقل ثم يحاول التطبيق إعادته إلى حالته السابقة. FTP غير مشفّر؛ استخدمه على شبكة موثوقة فقط." else "",
            summary = listOf("الملف" to (localPackageFile?.name ?: ""), "الحجم" to "${(localPackageFile?.length() ?: 0L) / 1024} KiB"),
            confirmLabel = "رفع الحزمة",
            onConfirm = { localPackageFile?.let { viewModel.uploadLocalPackage(it, allowEnableFtp = ftpOff) }; confirmLocalUpload = false },
            onDismiss = { confirmLocalUpload = false }
        )
    }
    localPackageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (confirmTransfer && archive != null) {
        val chosen = archive.packages.filter { it.name in selected }
        val ftpOff = state.inventory?.services?.any { it.kind == ServiceKind.FTP && it.disabled } == true
        MgtikConfirmSheet(
            title = stringResource(R.string.sp_dep_transfer),
            body = stringResource(R.string.sp_dep_ftp_plain) +
                (if (ftpOff) "\n" + stringResource(R.string.sp_dep_ftp_temp) else "") +
                (if (!archive.checksumVerified) "\n" + stringResource(R.string.sp_dep_checksum_missing) else ""),
            summary = chosen.map { it.name to "${it.sizeBytes / 1024} KiB" } +
                (stringResource(R.string.sp_storage) to (pair(deployment.freeBytes, state.inventory?.system?.totalStorageBytes) ?: "?")),
            confirmLabel = stringResource(R.string.sp_apply),
            onConfirm = { viewModel.transfer(chosen.map { it.fileName }.toSet(), allowEnableFtp = ftpOff) },
            onDismiss = { confirmTransfer = false }
        )
    }
    if (confirmReboot) {
        // كل ملفات npk في الجذر تُعالَج عند الإقلاع، لا المختارة وحدها؛ فتُعرض كلها
        MgtikConfirmSheet(
            title = stringResource(R.string.sp_dep_reboot),
            body = stringResource(R.string.sp_dep_reboot_body),
            summary = deployment.pendingFiles.map { it.key to "${it.value / 1024} KiB" },
            confirmLabel = stringResource(R.string.sp_dep_reboot),
            destructive = true,
            onConfirm = viewModel::rebootAndInstall,
            onDismiss = { confirmReboot = false }
        )
    }
    pendingPackageAction?.let { pending ->
        val name = pending.first
        val action = pending.second
        val dependencyAction = when (action) {
            PackageAction.ENABLE -> RouterFeatureDependencies.ChangeAction.ENABLE
            PackageAction.DISABLE -> RouterFeatureDependencies.ChangeAction.DISABLE
            PackageAction.UNINSTALL -> RouterFeatureDependencies.ChangeAction.UNINSTALL
            PackageAction.UNSCHEDULE -> RouterFeatureDependencies.ChangeAction.UNSCHEDULE
        }
        val assessment = RouterFeatureDependencies.assessChange(
            name, dependencyAction, state.inventory?.packages, state.inventory?.system?.version
        )
        val impact = if (assessment.impacts.isEmpty()) {
            "لم يُعرّف التطبيق ارتباطاً مباشراً لهذه الحزمة بمركز محدد؛ قد توجد تبعيات إضافية على الراوتر."
        } else {
            val states = assessment.impacts.joinToString("؛ ") { item ->
                fun stateLabel(value: RouterFeatureDependencies.State) = when (value) {
                    RouterFeatureDependencies.State.READY -> "جاهز"
                    RouterFeatureDependencies.State.DISABLED -> "معطّل"
                    RouterFeatureDependencies.State.PENDING_REBOOT -> "بانتظار إعادة التشغيل"
                    RouterFeatureDependencies.State.AVAILABLE_NOT_INSTALLED -> "متاح لكنه غير مثبت"
                    RouterFeatureDependencies.State.MISSING -> "غير مثبت"
                    RouterFeatureDependencies.State.VERSION_MISMATCH -> "اختلاف إصدار"
                    RouterFeatureDependencies.State.VERSION_UNKNOWN -> "تعذر التحقق من الإصدار"
                    RouterFeatureDependencies.State.UNKNOWN -> "حالة غير معروفة"
                }
                "${item.feature.title}: الآن ${item.readiness.detail}؛ مباشرة بعد الأمر: ${stateLabel(item.projectedState)}؛ بعد إعادة التشغيل: ${stateLabel(item.postRebootState)}"
            }
            buildString {
                append("المراكز المعتمدة: ${assessment.affectedCenters.joinToString("، ")}. $states. ")
                if (assessment.uncertain.isNotEmpty()) append("تعذر التحقق من بعض الحالات؛ سيمنع المحرك التنفيذ.")
                if (assessment.currentlyReady.isNotEmpty() && assessment.destructive) append(" قد تتوقف وظائف جاهزة بعد إعادة التشغيل.")
            }
        }
        val verb = when (action) {
            PackageAction.ENABLE -> "تفعيل"
            PackageAction.DISABLE -> "تعطيل"
            PackageAction.UNINSTALL -> "إلغاء تثبيت"
            PackageAction.UNSCHEDULE -> "إلغاء الإجراء المجدول"
        }
        MgtikConfirmSheet(
            title = "$verb الحزمة $name",
            body = "سيُرسل الأمر إلى RouterOS ويُجدول تطبيقه عند إعادة التشغيل.\\n$impact",
            confirmLabel = verb,
            destructive = action == PackageAction.DISABLE || action == PackageAction.UNINSTALL,
            onConfirm = { viewModel.managePackage(name, action, assessment); pendingPackageAction = null },
            onDismiss = { pendingPackageAction = null }
        )
    }
    deleting?.let { name ->
        MgtikConfirmSheet(
            title = stringResource(R.string.sp_dep_delete),
            body = name,
            confirmLabel = stringResource(R.string.sp_dep_delete),
            destructive = true,
            onConfirm = { viewModel.deleteRouterFile(name) },
            onDismiss = { deleting = null }
        )
    }
}

// ---------- Home ----------

/** المؤشرات من قراءة الراوتر الأخيرة فقط؛ قبل القراءة لا يُعرض رقم. */
@Composable
private fun ServicesPackagesHome(state: ServicesPackagesUiState, events: Int, onBack: () -> Unit, onSection: (Int) -> Unit) {
    val inv = state.inventory
    fun card(i: Int, desc: Int, icon: ImageVector, metric: String? = null) = CenterCard(TABS[i], desc, icon, i.toString(), metric)
    val banner = state.errorResId?.let { stringResource(it) }
        ?: if (state.busy) stringResource(R.string.center_loading) else null
    CenterHomeScreen(
        title = R.string.sp_title,
        onOpen = { onSection(it.toInt()) },
        onBack = onBack,
        banner = banner?.let { text -> { CenterBanner(text) } },
        main = listOf(
            card(0, R.string.sp_card_overview_desc, Icons.Default.Dashboard, inv?.let { state.findings.size.toString() }),
            card(1, R.string.sp_card_packages_desc, Icons.Default.Inventory2, inv?.packages?.count { !it.availableOnly }?.toString()),
            card(2, R.string.sp_card_services_desc, Icons.Default.Tune, inv?.services?.let { l -> "${l.count { it.enabled }}/${l.size}" }),
            card(3, R.string.sp_card_deployment_desc, Icons.Default.CloudUpload)
        ),
        more = listOf(CenterGroup(R.string.center_group_more, listOf(
            card(4, R.string.sp_card_activity_desc, Icons.Default.History, events.toString())
        )))
    )
}

// ---------- Overview ----------

private fun LazyListScope.overviewTab(state: ServicesPackagesUiState, inv: Inventory, vm: ServicesPackagesViewModel) {
    item {
        SectionCard(R.string.sp_system) {
            val sys = inv.system
            if (sys == null) Muted(sectionError(inv, ps.mgtik.hotspot.domain.servicespackages.Section.SYSTEM))
            else {
                Line(R.string.sp_model, sys.model ?: sys.boardName)
                Line(R.string.sp_version, sys.version)
                Line(R.string.sp_arch, sys.architecture)
                Line(R.string.sp_storage, pair(sys.freeStorageBytes, sys.totalStorageBytes))
                Line(R.string.sp_memory, pair(sys.freeMemoryBytes, sys.totalMemoryBytes))
                Line(R.string.sp_cpu, sys.cpuLoadPercent?.let { "$it%" })
                Line(R.string.sp_uptime, sys.uptime)
            }
        }
    }
    item {
        SectionCard(R.string.sp_summary) {
            val packages = inv.packages
            Line(R.string.sp_installed_count, packages?.count { !it.availableOnly }?.toString())
            packages?.count { it.availableOnly }?.takeIf { it > 0 }?.let { Line(R.string.sp_available_count, it.toString()) }
            Line(R.string.sp_services_enabled, inv.services?.let { l -> "${l.count { it.enabled }} / ${l.size}" })
        }
    }
    item {
        SectionCard(R.string.sp_updates) {
            state.update?.let { u ->
                Line(R.string.sp_channel, u.channel)
                Line(R.string.sp_latest, u.latest)
                Line(R.string.sp_status, u.status)
                if (u.updateAvailable == false) Muted(stringResource(R.string.sp_no_newer))
            } ?: Muted(stringResource(R.string.sp_updates_not_checked))
            ps.mgtik.hotspot.ui.designsystem.MgtikButton(stringResource(R.string.sp_check_updates), onClick = vm::checkUpdates, enabled = !state.busy, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Secondary)
        }
    }
    item { Text(stringResource(R.string.sp_recommendations), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
    if (state.findings.isEmpty()) item { Muted(stringResource(R.string.sp_no_findings)) }
    items(state.findings) { f ->
        ps.mgtik.hotspot.ui.designsystem.MgtikCard {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Text(stringResource(findingTitle(f.code), f.subject), color = levelColor(f.level), fontWeight = FontWeight.Bold)
                Text(stringResource(findingHint(f.code)), style = MaterialTheme.typography.bodySmall)
                f.suggested?.let { change ->
                    ps.mgtik.hotspot.ui.designsystem.MgtikButton(stringResource(R.string.sp_review_disable), onClick = { vm.request(change) }, enabled = !state.busy, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text)
                }
            }
        }
    }
}

// ---------- Packages ----------

private fun LazyListScope.packagesTab(inv: Inventory, query: String, onQuery: (String) -> Unit, busy: Boolean, vm: ServicesPackagesViewModel, onOpenCenter: (String) -> Unit) {
    val packages = inv.packages
    if (packages == null) {
        item { Muted(sectionError(inv, ps.mgtik.hotspot.domain.servicespackages.Section.PACKAGES)) }
        return
    }
    item {
        ps.mgtik.hotspot.ui.designsystem.MgtikSearchField(
            query = query,
            onQueryChange = onQuery,
            placeholder = stringResource(R.string.sp_search_packages)
        )
    }
    item { Muted("إدارة الحزم مرتبطة مباشرة بحالة RouterOS؛ الأوامر تُجدول وتحتاج إعادة تشغيل الراوتر.") }
    item {
        ps.mgtik.hotspot.ui.designsystem.MgtikCard {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Text("ارتباط الحزم بالمراكز", fontWeight = FontWeight.Bold)
                inv.featureReadiness.forEach { readiness ->
                    val status = when (readiness.state) {
                        ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.READY -> "جاهزة"
                        ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.DISABLED -> "مثبتة لكنها معطّلة"
                        ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.PENDING_REBOOT -> "بانتظار إعادة التشغيل"
                        ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.AVAILABLE_NOT_INSTALLED -> "متاحة وغير مثبتة"
                        ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.MISSING -> "غير موجودة"
                        ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.VERSION_MISMATCH -> "إصدار غير متوافق"
                        ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.VERSION_UNKNOWN -> "تعذر التحقق من الإصدار"
                        ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.UNKNOWN -> "غير معروفة"
                    }
                    Text(readiness.feature.title + " · " + status, fontWeight = FontWeight.SemiBold)
                    Muted("الحزمة: " + readiness.feature.packageName + " · " + readiness.detail)
                    Muted("المراكز: " + readiness.feature.centers.joinToString("، "))
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        when (readiness.feature) {
                            RouterFeatureDependencies.Feature.USER_MANAGER -> {
                                OutlinedButton(onClick = { onOpenCenter(ps.mgtik.hotspot.ui.navigation.Screen.UserManHome.route) }) { Text("فتح User Manager") }
                                OutlinedButton(onClick = { onOpenCenter(ps.mgtik.hotspot.ui.navigation.Screen.Broadband.route) }) { Text("فتح البرودباند") }
                            }
                            RouterFeatureDependencies.Feature.BROADBAND_PPP -> {
                                OutlinedButton(onClick = { onOpenCenter(ps.mgtik.hotspot.ui.navigation.Screen.Broadband.route) }) { Text("فتح البرودباند") }
                                OutlinedButton(onClick = { onOpenCenter(ps.mgtik.hotspot.ui.navigation.Screen.NetworkServicesCenter.route) }) { Text("خدمات الشبكة") }
                            }
                            RouterFeatureDependencies.Feature.HOTSPOT -> OutlinedButton(
                                onClick = { onOpenCenter(ps.mgtik.hotspot.ui.navigation.Screen.NetworkServicesCenter.route + "/HOTSPOT") }
                            ) { Text("فتح Hotspot") }
                        }
                    }
                }
            }
        }
    }
    items(packages.filter { it.name.contains(query.trim(), ignoreCase = true) }, key = { "${it.name}-${it.availableOnly}" }) { p ->
        ps.mgtik.hotspot.ui.designsystem.MgtikCard {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, fontWeight = FontWeight.Bold)
                    val (label, color) = when {
                        p.availableOnly -> R.string.sp_pkg_available to MaterialTheme.colorScheme.tertiary
                        p.disabled -> R.string.sp_disabled to MaterialTheme.colorScheme.outline
                        else -> R.string.sp_pkg_installed to MaterialTheme.colorScheme.primary
                    }
                    Badge(stringResource(label), color)
                }
                Line(R.string.sp_version, p.version)
                p.buildTime?.let { Line(R.string.sp_build_time, it) }
                p.scheduled?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (!p.name.equals("routeros", ignoreCase = true)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        if (!p.scheduled.isNullOrBlank()) {
                            OutlinedButton(enabled = !busy, onClick = { vm.managePackage(p.name, PackageAction.UNSCHEDULE) }) { Text("إلغاء الجدولة") }
                        } else if (p.availableOnly) {
                            Muted("غير مثبتة: ارفع ملف NPK المطابق من قسم النشر ثم أعد تشغيل الراوتر.")
                        } else if (p.disabled) {
                            OutlinedButton(enabled = !busy, onClick = { pendingPackageAction = p.name to PackageAction.ENABLE }) { Text("تفعيل") }
                        } else {
                            OutlinedButton(enabled = !busy, onClick = { pendingPackageAction = p.name to PackageAction.DISABLE }) { Text("تعطيل") }
                        }
                        if (!p.availableOnly) {
                            OutlinedButton(enabled = !busy && p.scheduled.isNullOrBlank(), onClick = { pendingPackageAction = p.name to PackageAction.UNINSTALL }) { Text("إلغاء تثبيت") }
                        }
                    }
                } else {
                    Muted("حزمة النظام الأساسية محمية من إجراءات التعطيل والإزالة.")
                }
            }
        }
    }
}

// ---------- Services ----------

private fun LazyListScope.servicesTab(inv: Inventory, busy: Boolean, vm: ServicesPackagesViewModel, onEdit: (RouterService) -> Unit) {
    val services = inv.services
    if (services == null) {
        item { Muted(sectionError(inv, ps.mgtik.hotspot.domain.servicespackages.Section.SERVICES)) }
        return
    }
    items(services, key = { it.ref }) { s ->
        ps.mgtik.hotspot.ui.designsystem.MgtikCard {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(s.name, fontWeight = FontWeight.Bold)
                    Badge(
                        stringResource(if (s.enabled) R.string.sp_enabled else R.string.sp_disabled),
                        if (s.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )
                }
                Muted(stringResource(serviceDescription(s.kind)))
                Line(R.string.sp_port, s.port?.toString())
                Line(R.string.sp_allowed_from, s.allowedFrom.joinToString().ifEmpty { stringResource(R.string.sp_any_address) })
                s.certificate?.let { Line(R.string.sp_certificate, it) }
                s.tlsVersion?.let { Line(R.string.sp_tls, it) }
                s.vrf?.let { Line(R.string.sp_vrf, it) }
                val risk = ServiceRules.risk(s)
                Text(stringResource(riskLabel(risk)), color = riskColor(risk), style = MaterialTheme.typography.bodySmall)
                if (s.invalid) Text(stringResource(R.string.sp_invalid), color = MaterialTheme.colorScheme.error)
                if (s.name == inv.link.serviceName) Muted(stringResource(R.string.sp_app_uses_this))
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    // خدمة التطبيق المفعّلة لا تعرض زر تعطيل
                    if (s.name != inv.link.serviceName || s.disabled) {
                        ps.mgtik.hotspot.ui.designsystem.MgtikButton(
                            stringResource(if (s.disabled) R.string.sp_enable else R.string.sp_disable),
                            onClick = { vm.request(ServiceChange(s.name, disabled = !s.disabled)) },
                            enabled = !busy,
                            style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Secondary
                        )
                    }
                    if (s.name != inv.link.serviceName) ps.mgtik.hotspot.ui.designsystem.MgtikButton(stringResource(R.string.sp_edit), onClick = { onEdit(s) }, enabled = !busy, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text)
                }
            }
        }
    }
}

@Composable
private fun EditServiceDialog(s: RouterService, onDismiss: () -> Unit, onSubmit: (ServiceChange) -> Unit) {
    var port by remember(s) { mutableStateOf(s.port?.toString().orEmpty()) }
    var from by remember(s) { mutableStateOf(s.allowedFrom.joinToString(",")) }
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                ps.mgtik.hotspot.ui.designsystem.MgtikTextField(port, { port = it.filter(Char::isDigit).take(5) }, stringResource(R.string.sp_port))
                ps.mgtik.hotspot.ui.designsystem.MgtikTextField(from, { from = it }, stringResource(R.string.sp_allowed_from), hint = stringResource(R.string.sp_allowed_hint))
            }
        },
        confirmButton = {
            ps.mgtik.hotspot.ui.designsystem.MgtikButton(
                text = stringResource(R.string.sp_review),
                enabled = port.toIntOrNull() != null,
                onClick = { onSubmit(ServiceChange(s.name, port = port.toInt(), allowedFrom = InventoryParser.splitList(from))) }
            )
        },
        dismissButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton(stringResource(R.string.sp_cancel), onClick = onDismiss, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text) }
    )
}

@Composable
private fun ChangeSheet(plan: ChangePlan, vm: ServicesPackagesViewModel) {
    if (!plan.allowed) {
        val reasons = plan.blocks.map { stringResource(blockText(it)) }.joinToString("\n")
        ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
            onDismissRequest = vm::dismissPending,
            title = { Text(stringResource(R.string.sp_blocked_title, plan.change.serviceName)) },
            text = { Text(reasons) },
            confirmButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton(stringResource(R.string.sp_close), onClick = vm::dismissPending, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text) }
        )
        return
    }
    val summary = buildList {
        plan.change.disabled?.let { add(stringResource(R.string.sp_status) to stringResource(if (it) R.string.sp_disabled else R.string.sp_enabled)) }
        plan.change.port?.let { add(stringResource(R.string.sp_port) to "${plan.before?.port ?: "?"} → $it") }
        plan.change.allowedFrom?.let { add(stringResource(R.string.sp_allowed_from) to it.joinToString().ifEmpty { stringResource(R.string.sp_any_address) }) }
    }
    val impact = plan.warnings.map { "• " + stringResource(warningText(it)) }.joinToString("\n")
    MgtikConfirmSheet(
        title = stringResource(R.string.sp_confirm_title, plan.change.serviceName),
        body = impact.ifEmpty { null },
        summary = summary,
        confirmLabel = stringResource(R.string.sp_apply),
        destructive = plan.change.disabled == true,
        onConfirm = vm::confirm,
        onDismiss = vm::dismissPending
    )
}

@Composable
private fun ResultDialog(result: ChangeResult, onDismiss: () -> Unit) {
    val text = when (result) {
        is ChangeResult.Verified -> stringResource(R.string.sp_result_verified)
        is ChangeResult.Rejected -> stringResource(R.string.sp_result_rejected, result.message)
        is ChangeResult.NotApplied -> stringResource(R.string.sp_result_not_applied)
        is ChangeResult.Unknown -> stringResource(R.string.sp_result_unknown)
        is ChangeResult.Failed -> stringResource(ps.mgtik.hotspot.ui.util.ErrorTranslator.resIdOf(result.error))
        is ChangeResult.Blocked -> result.plan.blocks.map { stringResource(blockText(it)) }.joinToString("\n")
        is ChangeResult.NeedsReconfirm -> return
    }
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton(stringResource(R.string.sp_close), onClick = onDismiss, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text) }
    )
}

// ---------- Activity ----------

private fun LazyListScope.activityTab(events: List<OpsEvent>, onOpen: (OpsEvent) -> Unit) {
    if (events.isEmpty()) item { Muted(stringResource(R.string.sp_no_activity)) }
    items(events, key = { it.id }) { e ->
        ps.mgtik.hotspot.ui.designsystem.MgtikCard(
            onClick = { onOpen(e) }
        ) {
            Column {
                Text(
                    listOfNotNull(e.operation.removePrefix("svcpkg:"), e.target).joinToString(" · "),
                    fontWeight = FontWeight.Bold,
                    color = if (e.status == OpsStatus.SUCCESS) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                Muted(time(e.timestampMs))
                e.responseBody?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2) }
            }
        }
    }
}

@Composable
private fun EventDialog(e: OpsEvent, onDismiss: () -> Unit) {
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(e.operation.removePrefix("svcpkg:")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text(listOfNotNull(e.target, time(e.timestampMs), e.durationMs?.let { "$it ms" }).joinToString(" · "))
                e.requestBody?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                e.responseBody?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                e.errorMessage?.takeIf { it != e.responseBody }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { ps.mgtik.hotspot.ui.designsystem.MgtikButton(stringResource(R.string.sp_close), onClick = onDismiss, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text) }
    )
}

// ---------- shared ----------

@Composable
private fun SectionCard(@StringRes title: Int, content: @Composable () -> Unit) {
    ps.mgtik.hotspot.ui.designsystem.MgtikCard {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun Line(@StringRes label: Int, value: String?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Muted(stringResource(label))
        Text(value ?: stringResource(R.string.sp_unavailable), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Badge(text: String, color: Color) =
    AssistChip(onClick = {}, enabled = false, label = { Text(text) }, colors = AssistChipDefaults.assistChipColors(disabledLabelColor = color))

@Composable
private fun sectionError(inv: Inventory, section: ps.mgtik.hotspot.domain.servicespackages.Section): String =
    stringResource(R.string.sp_section_failed, inv.errors[section].orEmpty())

private fun time(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))

private fun pair(free: Long?, total: Long?): String? =
    if (free == null || total == null) null else String.format(Locale.US, "%.1f / %.1f MiB", free / 1048576.0, total / 1048576.0)

@Composable
private fun levelColor(level: FindingLevel): Color = when (level) {
    FindingLevel.CRITICAL -> MaterialTheme.colorScheme.error
    FindingLevel.WARNING -> MaterialTheme.colorScheme.tertiary
    FindingLevel.INFO -> MaterialTheme.colorScheme.primary
}

@Composable
private fun riskColor(risk: RiskLevel): Color = when (risk) {
    RiskLevel.HIGH -> MaterialTheme.colorScheme.error
    RiskLevel.MEDIUM -> MaterialTheme.colorScheme.tertiary
    RiskLevel.LOW -> MaterialTheme.colorScheme.primary
    RiskLevel.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
}

@StringRes
private fun riskLabel(value: RiskLevel): Int = when (value) {
    RiskLevel.LOW -> R.string.sp_risk_low
    RiskLevel.MEDIUM -> R.string.sp_risk_medium
    RiskLevel.HIGH -> R.string.sp_risk_high
    RiskLevel.UNKNOWN -> R.string.sp_risk_unknown
}

@StringRes
private fun serviceDescription(value: ServiceKind): Int = when (value) {
    ServiceKind.SSH -> R.string.sp_svc_ssh
    ServiceKind.TELNET -> R.string.sp_svc_telnet
    ServiceKind.WINBOX -> R.string.sp_svc_winbox
    ServiceKind.API -> R.string.sp_svc_api
    ServiceKind.API_SSL -> R.string.sp_svc_apissl
    ServiceKind.WWW -> R.string.sp_svc_www
    ServiceKind.WWW_SSL -> R.string.sp_svc_wwwssl
    ServiceKind.FTP -> R.string.sp_svc_ftp
    ServiceKind.REVERSE_PROXY -> R.string.sp_svc_proxy
    ServiceKind.UNKNOWN -> R.string.sp_svc_unknown
}

@StringRes
private fun blockText(value: ChangeBlock): Int = when (value) {
    ChangeBlock.SERVICE_NOT_FOUND -> R.string.sp_block_missing
    ChangeBlock.NOTHING_TO_CHANGE -> R.string.sp_block_nothing
    ChangeBlock.INVALID_PORT -> R.string.sp_block_port
    ChangeBlock.PORT_IN_USE -> R.string.sp_block_port_used
    ChangeBlock.INVALID_ADDRESS -> R.string.sp_block_address
    ChangeBlock.CUTS_APP_CONNECTION -> R.string.sp_block_self
}

@StringRes
private fun warningText(value: ChangeWarning): Int = when (value) {
    ChangeWarning.ENABLES_PLAINTEXT -> R.string.sp_warn_plain
    ChangeWarning.NEEDS_CERTIFICATE -> R.string.sp_warn_cert
    ChangeWarning.OPEN_TO_ANY_ADDRESS -> R.string.sp_warn_open
    ChangeWarning.ADDRESS_MAY_LOCK_OUT -> R.string.sp_warn_lockout
    ChangeWarning.CLIENTS_MUST_USE_NEW_PORT -> R.string.sp_warn_newport
    ChangeWarning.DISABLES_REMOTE_MANAGEMENT -> R.string.sp_warn_mgmt
    ChangeWarning.DISABLES_SERVICE -> R.string.sp_warn_disable
    ChangeWarning.LAST_REMOTE_MANAGEMENT -> R.string.sp_warn_last
}

@StringRes
private fun findingTitle(value: FindingCode): Int = when (value) {
    FindingCode.PLAINTEXT_SERVICE -> R.string.sp_find_plain
    FindingCode.UNRESTRICTED_SERVICE -> R.string.sp_find_open
    FindingCode.MISSING_CERTIFICATE -> R.string.sp_find_cert
    FindingCode.LOW_STORAGE -> R.string.sp_find_storage
    FindingCode.LOW_MEMORY -> R.string.sp_find_memory
    FindingCode.PACKAGE_VERSION_MISMATCH -> R.string.sp_find_mismatch
    FindingCode.PACKAGE_CHANGE_PENDING -> R.string.sp_find_pending
    FindingCode.DISABLED_PACKAGES -> R.string.sp_find_disabledpk
    FindingCode.UPDATE_AVAILABLE -> R.string.sp_find_update
}

@StringRes
private fun findingHint(value: FindingCode): Int = when (value) {
    FindingCode.PLAINTEXT_SERVICE -> R.string.sp_hint_plain
    FindingCode.UNRESTRICTED_SERVICE -> R.string.sp_hint_open
    FindingCode.MISSING_CERTIFICATE -> R.string.sp_hint_cert
    FindingCode.LOW_STORAGE -> R.string.sp_hint_storage
    FindingCode.LOW_MEMORY -> R.string.sp_hint_memory
    FindingCode.PACKAGE_VERSION_MISMATCH -> R.string.sp_hint_mismatch
    FindingCode.PACKAGE_CHANGE_PENDING -> R.string.sp_hint_pending
    FindingCode.DISABLED_PACKAGES -> R.string.sp_hint_disabledpk
    FindingCode.UPDATE_AVAILABLE -> R.string.sp_hint_update
}