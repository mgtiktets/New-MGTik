package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.screens.modules.CenterBanner
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterGroup
import ps.mgtik.hotspot.ui.screens.modules.CenterHomeScreen
import ps.mgtik.hotspot.ui.screens.modules.CenterTone
import ps.mgtik.hotspot.domain.network.NetworkChangeLog
import ps.mgtik.hotspot.domain.network.NetworkDetails
import ps.mgtik.hotspot.domain.network.NetworkPlans
import ps.mgtik.hotspot.domain.network.NetworkPlans.Request
import ps.mgtik.hotspot.domain.network.NetworkServices
import ps.mgtik.hotspot.domain.network.NetworkServices.Service
import ps.mgtik.hotspot.domain.network.ServiceAlerts
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.domain.network.Row as RouterRow

internal fun serviceTitle(s: Service) = when (s) {
    Service.PPPOE -> "PPPoE Server"
    Service.HOTSPOT -> "Hotspot Server"
    Service.DHCP -> "DHCP Server"
    Service.RADIUS -> "RADIUS (عميل)"
    Service.DNS -> "DNS"
    Service.NTP -> "NTP Client"
}

private fun title(s: Service) = serviceTitle(s)

private fun about(s: Service) = when (s) {
    Service.PPPOE -> "يستقبل اتصال المشتركين باسم مستخدم وكلمة مرور ويعطيهم عناوين."
    Service.HOTSPOT -> "يعرض صفحة دخول للأجهزة قبل السماح لها بالإنترنت."
    Service.DHCP -> "يوزع العناوين والبوابة وDNS على الأجهزة تلقائياً."
    Service.RADIUS -> "يسأل الراوترُ خادماً خارجياً أو User Manager عن حسابات المستخدمين."
    Service.DNS -> "يحوّل أسماء المواقع إلى عناوين ويحتفظ بها مؤقتاً."
    Service.NTP -> "يضبط ساعة الراوتر من خوادم الوقت."
}

private fun label(s: NetworkServices.State) = when (s) {
    NetworkServices.State.ENABLED -> "مفعّلة"
    NetworkServices.State.STOPPED -> "متوقفة"
    NetworkServices.State.NEEDS_SETUP -> "تحتاج إعداداً"
    NetworkServices.State.PROBLEM -> "بها مشكلة"
    NetworkServices.State.REVIEW -> "تحتاج مراجعة"
    NetworkServices.State.UNAVAILABLE -> "غير متاحة"
}

/** وصف النشاط المرصود؛ لا نخلط غياب الجلسات بتوقف الخدمة. */
private fun runtimeLabel(s: NetworkServices.RuntimeState) = when (s) {
    NetworkServices.RuntimeState.HAS_ACTIVE_SESSIONS -> "نشاط فعلي: توجد جلسات"
    NetworkServices.RuntimeState.CONFIGURED_IDLE -> "الإعداد مفعّل، ولا توجد جلسات حالياً"
    NetworkServices.RuntimeState.STOPPED -> "لا يوجد نشاط: الخدمة متوقفة"
    NetworkServices.RuntimeState.NOT_CONFIGURED -> "لا يوجد نشاط: الخدمة غير معدّة"
    NetworkServices.RuntimeState.UNKNOWN -> "النشاط الفعلي غير قابل للتحقق"
}

private fun icon(s: Service) = when (s) {
    Service.PPPOE -> Icons.Default.Lan
    Service.HOTSPOT -> Icons.Default.Wifi
    Service.DHCP -> Icons.Default.Hub
    Service.RADIUS -> Icons.Default.VerifiedUser
    Service.DNS -> Icons.Default.Language
    Service.NTP -> Icons.Default.Schedule
}

private fun cardTitle(s: Service) = when (s) {
    Service.PPPOE -> R.string.netsvc_pppoe to R.string.netsvc_pppoe_desc
    Service.HOTSPOT -> R.string.netsvc_hotspot to R.string.netsvc_hotspot_desc
    Service.DHCP -> R.string.netsvc_dhcp to R.string.netsvc_dhcp_desc
    Service.RADIUS -> R.string.netsvc_radius to R.string.netsvc_radius_desc
    Service.DNS -> R.string.netsvc_dns to R.string.netsvc_dns_desc
    Service.NTP -> R.string.netsvc_ntp to R.string.netsvc_ntp_desc
}

private const val LOG = "LOG"
private const val ACCESS = "ACCESS"

private fun pathTitle(path: String) = when (path) {
    NetworkServices.PPP_PROFILE -> "بروفايلات PPP"
    NetworkServices.HOTSPOT_PROFILE -> "ملفات Hotspot"
    NetworkServices.POOL -> "نطاقات العناوين"
    NetworkServices.DHCP_NETWORK -> "شبكات DHCP"
    NetworkPlans.DNS_STATIC -> "السجلات الثابتة"
    else -> path
}

private fun itemTitle(path: String, r: RouterRow) =
    if (path == NetworkPlans.DNS_STATIC) NetworkDetails.dnsRecord(r)
    else listOfNotNull(r["name"] ?: r["service-name"] ?: r["address"], r["interface"] ?: r["service"] ?: r["ranges"])
        .joinToString(" — ")

private fun time(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    .toLocalDateTime().withNano(0).toString().replace('T', ' ')

private fun status(e: NetworkChangeLog.Entry) = when (e.status) {
    NetworkChangeLog.Status.OK -> "✓ نجحت"
    NetworkChangeLog.Status.FAILED -> "✗ فشلت"
    NetworkChangeLog.Status.PENDING -> "؟ لم تُعرف نتيجتها"
    NetworkChangeLog.Status.INFO -> "• معلومة"
}

private fun text(e: NetworkChangeLog.Entry) = buildString {
    appendLine("${time(e.atMs)}  ${status(e)}  ${e.title}")
    if (e.host.isNotBlank()) appendLine("الراوتر: ${e.host}  RouterOS ${e.version.ifBlank { "؟" }}  المستخدم: ${e.operator}")
    e.lines.forEach { appendLine("  $it") }
    if (e.message.isNotBlank()) appendLine("  النتيجة: ${e.message}")
    if (e.rollbackFailed.isNotEmpty()) appendLine("  تعذر التراجع عن: ${e.rollbackFailed.joinToString()}")
    if (e.undo == NetworkChangeLog.Undo.DONE) appendLine("  تم التراجع عنها لاحقاً")
}

@Composable
fun NetworkServicesScreen(
    onBack: () -> Unit,
    onOpenPppoeSessions: () -> Unit,
    onOpenHotspotSessions: () -> Unit,
    onOpenPppProfiles: () -> Unit,
    initialSection: String? = null,
    onOpenPackages: () -> Unit = {},
    viewModel: NetworkServicesViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refresh(force = true)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var selected by rememberSaveable { mutableStateOf(initialSection) }
    val service = selected?.takeIf { it != LOG && it != ACCESS }?.let { runCatching { Service.valueOf(it) }.getOrNull() }
    LaunchedEffect(Unit) { viewModel.refresh(force = false) }
    val back = { viewModel.clearTest(); if (initialSection != null) onBack() else selected = null }
    BackHandler(enabled = selected != null, onBack = back)

    val data = state.data
    var wizard by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.closeWizard) {
        if (state.closeWizard) { wizard = null; viewModel.wizardClosed() }
    }
    if (selected == LOG) {
        LogScreen(state, viewModel, back)
    } else if (selected == ACCESS) {
        RouterAccessScreen(data, state.busy, viewModel, back)
    } else if (service == null) {
        CenterHomeScreen(
            title = R.string.netsvc_title,
            main = Service.values().map { s ->
                val status = data?.report?.statuses?.get(s)
                CenterCard(
                    title = cardTitle(s).first, description = cardTitle(s).second, icon = icon(s), route = s.name,
                    metric = (if (s == Service.DHCP) status?.boundLeases else status?.activeSessions)?.toString(),
                    status = status?.let { current ->
                        label(current.state) + " · " + runtimeLabel(current.runtimeState) +
                            if (s == Service.DHCP && current.boundLeases != null) " · ${current.boundLeases} عقدة bound (لا تثبت حضور الجهاز)" else ""
                    },
                    tone = if (status?.state == NetworkServices.State.PROBLEM) CenterTone.DANGER else CenterTone.NORMAL
                )
            },
            more = listOf(CenterGroup(R.string.netsvc_more, listOf(
                CenterCard(R.string.center_netsvc_access, R.string.center_netsvc_access_desc, Icons.Default.Security, ACCESS,
                    metric = data?.tables?.get(NetworkServices.ROUTER_SERVICE)?.count { it["disabled"] != "true" }?.toString()),
                CenterCard(R.string.netsvc_log, R.string.netsvc_log_desc, Icons.Default.History, LOG,
                    metric = state.log.size.takeIf { it > 0 }?.toString())
            ))),
            onOpen = { selected = it },
            onBack = onBack,
            banner = {
                val issues = data?.report?.issues?.filter { it.severity != NetworkServices.Severity.INFO }.orEmpty()
                CenterBanner(state.message ?: when {
                    state.busy -> "جارٍ قراءة الراوتر…"
                    data == null -> "لم تُقرأ الإعدادات"
                    issues.isEmpty() -> "لا ملاحظات على الإعدادات"
                    else -> "ملاحظات تحتاج انتباهك: ${issues.size}"
                }) {
                    issues.forEach { issue ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                            Text("• ${title(issue.service)}: ${issue.message}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { selected = issue.service.name }) { Text("فتح") }
                        }
                    }
                    data?.let { d -> ServiceAlerts.capacity(d.tables).filter { it.nearlyFull }.forEach {
                        Text("• نطاق ${it.pool} قارب على النفاد (${it.used}/${it.total})", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    } }
                    NetSwitchRow("تنبيهات دورية", "فحص في الخلفية كل ≈15 دقيقة وإشعار عند ظهور مشكلة", state.monitoring, viewModel::setMonitoring)
                    data?.packageReadiness?.forEach { readiness ->
                        val stateText = when (readiness.state) {
                            ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.READY -> "جاهزة"
                            ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.DISABLED -> "الحزمة معطّلة"
                            ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.PENDING_REBOOT -> "بانتظار إعادة التشغيل"
                            ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.AVAILABLE_NOT_INSTALLED -> "متاحة وغير مثبتة"
                            ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.MISSING -> "الحزمة غير موجودة"
                            ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.VERSION_MISMATCH -> "إصدار الحزمة غير متوافق"
                            ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.VERSION_UNKNOWN -> "تعذر التحقق من توافق الإصدار"
                            ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.State.UNKNOWN -> "الحالة غير معروفة"
                        }
                        Text("اعتماد ${readiness.feature.title}: $stateText · ${readiness.detail}", style = MaterialTheme.typography.bodySmall,
                            color = if (readiness.ready) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                        if (!readiness.ready) TextButton(onClick = onOpenPackages) { Text("إدارة الحزمة في مركز خدمات والحزم") }
                    }
                    state.log.take(3).forEach {
                        Text("${status(it)} ${it.title}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    TextButton(onClick = { viewModel.refresh() }, enabled = !state.busy) { Text("تحديث") }
                }
            }
        )
    } else {
        Scaffold(topBar = {
            MgtikTopAppBar(
                title = { Text(title(service)) },
                navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
                actions = { IconButton(onClick = { viewModel.refresh() }, enabled = !state.busy) { Icon(Icons.Default.Refresh, "تحديث") } }
            )
        }) { padding ->
            Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.SpaceLG),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                if (state.busy) ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress(Modifier.fillMaxWidth())
                state.message?.let { CenterBanner(it) }
                if (data == null) OutlinedButton(onClick = { viewModel.refresh() }, enabled = !state.busy) { Text("إعادة القراءة") }
                state.log.firstOrNull { it.id == state.lastUndoable && it.undo != NetworkChangeLog.Undo.DONE }?.let { entry ->
                    OutlinedButton(onClick = { viewModel.undo(entry) }, enabled = !state.busy) { Text("تراجع عن: ${entry.title}") }
                }
                if (data != null) {
                    val status = data.report.statuses.getValue(service)
                    Header(service, status, state.busy, onWizard = { viewModel.clearMessage(); wizard = service.name }, onTest = { viewModel.test(service) })
                    if (state.testService == service && state.testLines.isNotEmpty()) ps.mgtik.hotspot.ui.designsystem.MgtikCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                            Text("نتيجة الاختبار", style = MaterialTheme.typography.titleSmall)
                            state.testLines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    Issues(data.report.issues.filter { it.service == service })
                    val deps = data.report.dependencies.filter { it.from == service || it.to == service }.distinct()
                    if (deps.isNotEmpty()) {
                        Text("الترابط", style = MaterialTheme.typography.titleSmall)
                        deps.forEach {
                            Text("${title(it.from)} يعتمد على ${title(it.to)} (${it.via})", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    key(service) {
                        ServiceBody(service, data.tables, state.busy, viewModel, onOpenPppoeSessions, onOpenHotspotSessions, onOpenPppProfiles)
                    }
                }
            }
        }
        if (data != null && wizard == service.name) {
            NetworkWizard(service, data.tables, state.busy, state.message, onPreview = viewModel::preview, onClose = { wizard = null })
        }
    }

    state.pending?.let { Preview(it, viewModel::confirm, viewModel::cancel) }
}

@Composable
private fun stateColor(s: NetworkServices.State) = when (s) {
    NetworkServices.State.ENABLED -> MaterialTheme.colorScheme.primary
    NetworkServices.State.PROBLEM -> MaterialTheme.colorScheme.error
    NetworkServices.State.REVIEW -> MaterialTheme.colorScheme.tertiary
    NetworkServices.State.NEEDS_SETUP -> MaterialTheme.colorScheme.secondary
    NetworkServices.State.STOPPED, NetworkServices.State.UNAVAILABLE -> MaterialTheme.colorScheme.outline
}

/** بطاقة الحالة: ما الخدمة، وما حالها، وماذا أفعل. */
@Composable
private fun Header(service: Service, status: NetworkServices.Status, busy: Boolean, onWizard: () -> Unit, onTest: () -> Unit) {
    val tint = stateColor(status.state)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = tint.copy(alpha = 0.10f))) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Icon(icon(service), null, tint = tint)
                Text(label(status.state), style = MaterialTheme.typography.titleLarge, color = tint, modifier = Modifier.weight(1f))
                if (service == Service.DHCP) {
                status.boundLeases?.let { Text("$it عقدة DHCP بحالة bound", style = MaterialTheme.typography.titleMedium, color = tint) }
                Text("حالة bound تعني أن الراوتر خصّص العنوان؛ ولا تثبت أن الجهاز متصل الآن.", style = MaterialTheme.typography.bodySmall)
            } else {
                status.activeSessions?.let { Text("$it جلسة نشطة", style = MaterialTheme.typography.titleMedium, color = tint) }
            }
            }
            Text(about(service), style = MaterialTheme.typography.bodyMedium)
            if (service != Service.DNS && service != Service.NTP && status.total > 0)
                Text("المفعّل ${status.enabled} من ${status.total}", style = MaterialTheme.typography.labelMedium)
            if (status.state != NetworkServices.State.UNAVAILABLE || service == Service.PPPOE) Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Button(onClick = onWizard, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.AutoFixHigh, null)
                    Spacer(Modifier.width(Dimens.SpaceXS))
                    Text(if (service == Service.PPPOE) "معالج إعداد البرودباند" else "معالج الإعداد")
                }
                OutlinedButton(onClick = onTest, enabled = !busy, modifier = Modifier.weight(1f)) { Text("اختبار وتشخيص") }
            }
        }
    }
}

@Composable
private fun Issues(list: List<NetworkServices.Issue>) {
    list.sortedBy { it.severity }.forEach { i ->
        val (container, content, mark) = when (i.severity) {
            NetworkServices.Severity.ERROR -> Triple(MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer, Icons.Default.Error)
            NetworkServices.Severity.WARNING -> Triple(MaterialTheme.colorScheme.tertiaryContainer,
                MaterialTheme.colorScheme.onTertiaryContainer, Icons.Default.Warning)
            NetworkServices.Severity.INFO -> Triple(MaterialTheme.colorScheme.surfaceContainerHigh,
                MaterialTheme.colorScheme.onSurface, Icons.Default.Info)
        }
        Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(Dimens.SpaceMD), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Icon(mark, null)
                Column {
                    Text(i.message, style = MaterialTheme.typography.bodyMedium)
                    i.fix?.let { Text("الحل: $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

@Composable
private fun Preview(pending: PendingChange, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val plan = pending.plan
    var acknowledged by remember(pending) { mutableStateOf(false) }
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = onCancel,
        title = { Text("معاينة: ${pending.title}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                plan.critical?.let {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(it, color = MaterialTheme.colorScheme.onErrorContainer)
                            if (plan.executable) NetCheck("فهمت الأثر وأريد المتابعة", acknowledged) { v -> acknowledged = v }
                        }
                    }
                }
                if (plan.flow.isNotBlank()) NetFlowDiagram(plan.flow)
                plan.errors.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
                plan.warnings.forEach { Text("⚠ $it") }
                plan.details.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (plan.executable) {
                    Text("الأوامر", style = MaterialTheme.typography.labelLarge)
                    plan.preview().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (!plan.undoable && pending.revertOf == null)
                        Text("لا يمكن التراجع عن هذه العملية", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = plan.executable && (plan.critical == null || acknowledged)) { Text("تنفيذ") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("إلغاء") } }
    )
}

@Composable
private fun LogScreen(state: NetServicesState, viewModel: NetworkServicesViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("الكل") }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var exported by remember { mutableStateOf<String?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) exported = if (runCatching {
                context.contentResolver.openOutputStream(uri)!!.use { out ->
                    out.write(("\uFEFF" + viewModel.state.value.log.joinToString("\n") { text(it) }).toByteArray())
                }
            }.isSuccess) "تم تصدير السجل" else "تعذر التصدير"
    }
    val shown = state.log.filter { e ->
        when (filter) {
            "فاشلة" -> e.status == NetworkChangeLog.Status.FAILED || e.status == NetworkChangeLog.Status.PENDING
            "قابلة للتراجع" -> e.undo == NetworkChangeLog.Undo.AVAILABLE || e.undo == NetworkChangeLog.Undo.SESSION
            else -> true
        } && (query.isBlank() || text(e).contains(query.trim(), ignoreCase = true))
    }
    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(R.string.netsvc_log)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = {
                IconButton(onClick = { saver.launch("network-services-log.txt") }, enabled = state.log.isNotEmpty()) {
                    Icon(Icons.Default.Share, "تصدير")
                }
            }
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.busy) ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress(Modifier.fillMaxWidth())
                    (state.message ?: exported)?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    NetField("بحث", query) { query = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("الكل", "فاشلة", "قابلة للتراجع").forEach {
                            ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip(selected = filter == it, onClick = { filter = it }, label = it)
                        }
                    }
                    if (shown.isEmpty()) Text("لا عمليات")
                }
            }
            items(shown, key = { it.id }) { e ->
                ps.mgtik.hotspot.ui.designsystem.MgtikCard(onClick = { open = if (open == e.id) null else e.id }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${status(e)} · ${e.title}", style = MaterialTheme.typography.titleSmall)
                        Text("${time(e.atMs)} · ${e.host}" + if (e.undo == NetworkChangeLog.Undo.DONE) " · تم التراجع" else "",
                            style = MaterialTheme.typography.labelSmall)
                        if (open == e.id) Text(text(e), style = MaterialTheme.typography.bodySmall)
                        if (e.undo == NetworkChangeLog.Undo.AVAILABLE || e.undo == NetworkChangeLog.Undo.SESSION)
                            TextButton(onClick = { viewModel.undo(e) }, enabled = !state.busy) { Text("معاينة التراجع") }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouterAccessScreen(data: ps.mgtik.hotspot.data.network.NetServicesData?, busy: Boolean, vm: NetworkServicesViewModel, onBack: () -> Unit) {
    val rows = data?.tables?.get(NetworkServices.ROUTER_SERVICE).orEmpty()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(topBar = {
        MgtikTopAppBar(title = { Text("خدمات الوصول والإدارة") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { IconButton(onClick = { vm.refresh() }, enabled = !busy) { Icon(Icons.Default.Refresh, "تحديث") } })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Text("هذه خدمات إدارة الراوتر نفسه، وليست خوادم استضافة عامة. FTP هنا يتيح نقل ملفات الراوتر بحساب RouterOS، ولا ينشئ خادم ملفات للمشتركين.", style = MaterialTheme.typography.bodyMedium)
            CenterBanner("لا تفتح خدمات الإدارة على الإنترنت. عند تشغيل خدمة يجب تحديد شبكة خاصة مسموح لها.")
            if (rows.isEmpty()) Text(if (data == null) "اقرأ إعدادات الراوتر أولاً." else "لم تُقرأ خدمات /ip/service أو أنها غير متاحة.", style = MaterialTheme.typography.bodySmall)
            rows.sortedBy { it["name"].orEmpty() }.forEach { row ->
                val name = row["name"].orEmpty()
                val id = row[".id"]
                val disabled = row["disabled"] == "true"
                val protectedService = name !in setOf("ftp", "ssh", "telnet", "www", "www-ssl", "winbox")
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(serviceAccessTitle(name), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Text(if (disabled) "متوقفة" else "مفعّلة", color = if (disabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                        }
                        Text("المنفذ: " + row["port"].orEmpty() + " · السماح من: " + row["address"].orEmpty().ifBlank { "أي عنوان (غير مقيّد)" }, style = MaterialTheme.typography.bodySmall)
                        if (name == "ftp") Text("FTP غير مشفر؛ بيانات الدخول والملفات قد تُقرأ على الشبكة. استعمل SFTP عبر SSH أو احصر FTP في LAN/VPN.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (name == "telnet" || name == "www") Text("هذا البروتوكول غير مشفر؛ لا تفعّله. استعمل SSH أو HTTPS.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (protectedService) Text("محمي: لا يسمح المعالج بتعديل API حتى لا يقطع اتصال MGTik بالراوتر.", style = MaterialTheme.typography.bodySmall)
                        else OutlinedButton(onClick = { editing = id }, enabled = !busy && id != null) { Text(if (disabled) "معالج تشغيل آمن" else "إدارة الوصول") }
                    }
                }
            }
            Text("تُدار الخدمات المدمجة الموجودة فقط. خادم FTP عام للمشتركين يحتاج خدمة استضافة منفصلة؛ RouterOS /ip/service ليس منصة استضافة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val row = rows.firstOrNull { it[".id"] == editing }
    if (row != null) {
        var enabled by rememberSaveable(editing) { mutableStateOf(row["disabled"] != "true") }
        var port by rememberSaveable(editing) { mutableStateOf(row["port"].orEmpty()) }
        var address by rememberSaveable(editing) { mutableStateOf(row["address"].orEmpty()) }
        val name = row["name"].orEmpty()
        val suggestedNetwork = remember(editing, data?.tables) { suggestedPrivateNetwork(data?.tables.orEmpty()) }
        ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(onDismissRequest = { editing = null }, title = { Text("معالج " + name.uppercase()) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Text(if (name == "ftp") "FTP لإدارة ملفات الراوتر فقط. لا تستخدمه عبر الإنترنت؛ الأفضل SFTP عبر SSH. شغّله فقط داخل شبكة خاصة أو VPN." else if (name == "winbox") "Winbox يمنح صلاحية إدارة واسعة. احصر الوصول في شبكة الإدارة أو VPN." else if (name == "ssh") "SSH اتصال مشفر. اسمح فقط لشبكة الإدارة، واستخدم بيانات دخول قوية." else "حدد المنفذ وشبكة الإدارة المسموح لها. لن يضيف المعالج قاعدة Firewall أو يفتح الخدمة على الإنترنت.", style = MaterialTheme.typography.bodySmall)
                    NetSwitchRow("تشغيل الخدمة", "إلغاء التحديد يوقف الخدمة دون حذف إعدادها", enabled) { enabled = it }
                    NetField("رقم المنفذ", port, support = "من 1 إلى 65535") { port = it }
                    NetField("شبكة الإدارة المسموح لها", address, support = "مثال 172.16.1.0/24 أو شبكة VPN خاصة") { address = it }
                    if (suggestedNetwork != null) SuggestionChip(onClick = { address = suggestedNetwork }, label = { Text("استخدم شبكة الراوتر: " + suggestedNetwork) })
                    if (name == "ftp") Text("لا يوجد مستخدم FTP منفصل؛ الدخول يخضع لحسابات RouterOS وصلاحياتها.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(enabled = !busy && port.toIntOrNull() in 1..65535 && (!enabled || address.isNotBlank()), onClick = { editing = null; vm.preview(Request.RouterServiceAccess(row[".id"].orEmpty(), enabled, port.trim(), address.trim())) }) { Text("معاينة التغيير") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("إلغاء") } })
    }
}

private fun suggestedPrivateNetwork(tables: Map<String, List<RouterRow>>): String? {
    val privateRanges = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16").flatMap(NetworkServices::parseRanges)
    return tables[NetworkServices.ADDRESS].orEmpty().firstNotNullOfOrNull { row ->
        val address = row["address"].orEmpty()
        val range = NetworkServices.parseRanges(address).singleOrNull() ?: return@firstNotNullOfOrNull null
        if (privateRanges.none { it.first <= range.first && range.last <= it.last }) return@firstNotNullOfOrNull null
        val ip = range.first
        val base = listOf(24, 16, 8, 0).joinToString(".") { shift -> ((ip shr shift) and 255L).toString() }
        base + "/" + address.substringAfter("/", "24")
    }
}
private fun serviceAccessTitle(name: String) = when (name) {
    "ftp" -> "FTP · نقل ملفات الراوتر"
    "ssh" -> "SSH · إدارة مشفرة"
    "www-ssl" -> "HTTPS · واجهة الويب الآمنة"
    "www" -> "HTTP · واجهة غير مشفرة"
    "winbox" -> "Winbox · إدارة الراوتر"
    "telnet" -> "Telnet · غير مشفر"
    "api", "api-ssl" -> "API · اتصال التطبيق"
    else -> name.uppercase()
}
@Composable
private fun ServiceBody(
    service: Service, tables: Map<String, List<RouterRow>>, busy: Boolean, vm: NetworkServicesViewModel,
    onOpenPppoeSessions: () -> Unit, onOpenHotspotSessions: () -> Unit, onOpenPppProfiles: () -> Unit
) {
    fun rows(path: String) = tables[path].orEmpty()
    var query by rememberSaveable(service) { mutableStateOf("") }
    fun visibleRows(path: String) = NetworkServices.filterRows(rows(path), query)
    val searchableCount = when (service) {
        Service.DNS -> rows(NetworkPlans.DNS_STATIC).size + rows(NetworkServices.DNS).size
        Service.NTP -> rows(NetworkServices.NTP_CLIENT).size
        else -> rows(NetworkPlans.pathOf(service)).size + when (service) {
            Service.PPPOE -> rows(NetworkServices.PPP_PROFILE).size
            Service.HOTSPOT -> rows(NetworkServices.HOTSPOT_PROFILE).size
            Service.DHCP -> rows(NetworkServices.DHCP_NETWORK).size + rows(NetworkServices.POOL).size
            else -> 0
        }
    }
    if (searchableCount > 0) NetField("بحث في إعدادات الخدمة", query, support = "اسم، واجهة، عنوان، أو أي قيمة") { query = it }
    when (service) {
        Service.PPPOE -> {
            SessionsLink("جلسات PPPoE النشطة: " +
                rows(NetworkServices.PPP_ACTIVE).count { it["service"] == "pppoe" }, "فتح جلسات البرودباند", onOpenPppoeSessions)
            SessionsLink("البروفايلات والسرعات وحسابات المشتركين مكانها مركز البرودباند.", "إدارة البروفايلات", onOpenPppProfiles)
        }
        Service.HOTSPOT -> {
            SessionsLink("متصلو Hotspot: " + rows(NetworkServices.HOTSPOT_ACTIVE).size,
                "فتح المتصلين الآن", onOpenHotspotSessions)
            HotspotServerProfiles(rows(NetworkServices.HOTSPOT_PROFILE), rows(NetworkServices.HOTSPOT), rows(NetworkServices.HOTSPOT_ACTIVE), tables, busy, vm)
        }
        else -> Unit
    }

    Text("الإعدادات الحالية", style = MaterialTheme.typography.titleMedium)
    when (service) {
        Service.DNS -> {
            val dnsRows = visibleRows(NetworkServices.DNS)
            if (dnsRows.isEmpty()) Text("لا توجد إعدادات DNS تطابق البحث.", style = MaterialTheme.typography.bodySmall)
            else dnsRows.firstOrNull()?.let { r -> NetInfoCard(NetworkDetails.group("الإعدادات", NetworkServices.DNS, r).fields) }
        }
        Service.NTP -> NtpBody(tables, busy, vm, query)
        else -> {
            val path = NetworkPlans.pathOf(service)
            val items = visibleRows(path)
            if (rows(path).isEmpty()) Text("لا يوجد بعد. ابدأ بمعالج الإعداد.", style = MaterialTheme.typography.bodySmall)
            else if (items.isEmpty()) Text("لا توجد إعدادات تطابق البحث.", style = MaterialTheme.typography.bodySmall)
            items.forEach { Item(path, it, service, tables, busy, vm) }
        }
    }

    if (service == Service.DHCP) PoolFill(tables)

    val related = when (service) {
        Service.PPPOE -> listOf(NetworkServices.PPP_PROFILE, NetworkServices.POOL)
        Service.HOTSPOT -> listOf(NetworkServices.POOL)
        Service.DHCP -> listOf(NetworkServices.DHCP_NETWORK, NetworkServices.POOL)
        Service.DNS -> listOf(NetworkPlans.DNS_STATIC)
        Service.RADIUS, Service.NTP -> emptyList()
    }
    related.forEach { path ->
        var expanded by rememberSaveable(path) { mutableStateOf(false) }
        val filtered = visibleRows(path)
        TextButton(onClick = { expanded = !expanded }) {
            Text("${if (expanded) "▾" else "◂"} ${pathTitle(path)} (${rows(path).size})")
        }
        if (expanded) {
            if (filtered.isEmpty() && query.isNotBlank()) Text("لا توجد نتائج في ${pathTitle(path)}.", style = MaterialTheme.typography.bodySmall)
            filtered.take(200).forEach { Item(path, it, null, tables, busy, vm) }
            if (filtered.size > 200) Text("تُعرض 200 من ${filtered.size}؛ استخدم البحث لتضييق النتائج.", style = MaterialTheme.typography.labelSmall)
        }
    }

    if (service == Service.DHCP) {
        Reservation(tables, busy, vm)
        Leases(rows(NetworkServices.DHCP_LEASE), busy, vm)
    }
    if (service == Service.DNS) DnsTools(tables, busy, vm)
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HotspotServerProfiles(profiles: List<RouterRow>, servers: List<RouterRow>, sessions: List<RouterRow>,
    tables: Map<String, List<RouterRow>>, busy: Boolean, vm: NetworkServicesViewModel) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var creatingServer by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Text("بروفايلات خادم الهوتسبوت", style = MaterialTheme.typography.titleMedium)
    Text("تتحكم هذه البروفايلات بصفحة الدخول والمصادقة؛ وهي منفصلة عن بروفايلات اشتراك المستخدم.", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        OutlinedButton(onClick = { creating = true }, enabled = !busy) { Text("＋ إنشاء بروفايل خادم") }
        Button(onClick = { creatingServer = true }, enabled = !busy) { Text("＋ إنشاء خادم على منفذ") }
    }
    profiles.sortedBy { it["name"].orEmpty() }.forEach { profile ->
        val name = profile["name"].orEmpty()
        val attached = servers.filter { it["profile"] == name }
        val enabled = attached.count { it["disabled"] != "true" }
        val activeNames = attached.mapNotNull { it["name"] }.toSet()
        val activeSessions = sessions.count { it["server"] in activeNames }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(if (attached.isEmpty()) "غير مرتبط" else enabled.toString() + "/" + attached.size + " خادم يعمل",
                        color = if (enabled > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("صفحات الدخول: " + profile["html-directory"].orEmpty() + " · RADIUS: " +
                    if (profile["use-radius"] in setOf("true", "yes")) "مفعّل" else "محلي", style = MaterialTheme.typography.bodySmall)
                Text("الجلسات النشطة: " + activeSessions, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    TextButton(onClick = { editing = profile[".id"] }, enabled = !busy && profile[".id"] != null) { Text("تعديل") }
                    TextButton(onClick = { vm.preview(Request.HotspotProfileServers(name, true)) },
                        enabled = !busy && attached.isNotEmpty() && enabled > 0) { Text("إيقاف الخوادم") }
                    TextButton(onClick = { vm.preview(Request.HotspotProfileServers(name, false)) },
                        enabled = !busy && attached.isNotEmpty() && enabled < attached.size) { Text("تشغيل الخوادم") }
                    TextButton(onClick = { profile[".id"]?.let { vm.preview(Request.Delete(NetworkServices.HOTSPOT_PROFILE, it)) } },
                        enabled = !busy && profile[".id"] != null && name != "default",
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("حذف") }
                }
            }
        }
    }
    if (creating) HotspotServerProfileDialog(null, busy, { creating = false }) { req -> creating = false; vm.preview(req) }
    if (creatingServer) HotspotServerCreateDialog(tables, busy, { creatingServer = false }) { req ->
        creatingServer = false
        vm.preview(req)
    }
    val selected = profiles.firstOrNull { it[".id"] == editing }
    if (selected != null) HotspotServerProfileDialog(selected, busy, { editing = null }) { req -> editing = null; vm.preview(req) }
}

@Composable
private fun HotspotServerCreateDialog(
    tables: Map<String, List<RouterRow>>, busy: Boolean, onDismiss: () -> Unit,
    onPreview: (NetworkPlans.Request) -> Unit
) {
    val suggested = remember(tables) { NetworkPlans.suggestSubnet(tables) }
    val interfaces = remember(tables) { tables["/interface"].orEmpty().mapNotNull { it["name"] }.distinct().sorted() }
    var name by rememberSaveable { mutableStateOf("hotspot-${interfaces.firstOrNull() ?: "lan"}") }
    var iface by rememberSaveable { mutableStateOf(interfaces.firstOrNull().orEmpty()) }
    var gateway by rememberSaveable { mutableStateOf(suggested.first) }
    var range by rememberSaveable { mutableStateOf(suggested.second) }
    var dns by rememberSaveable { mutableStateOf(gateway.substringBefore('/')) }
    var dnsName by rememberSaveable { mutableStateOf("") }
    var html by rememberSaveable { mutableStateOf("hotspot") }
    var withDhcp by rememberSaveable { mutableStateOf(true) }
    var radius by rememberSaveable { mutableStateOf(false) }
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إنشاء خادم Hotspot مستقل") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text("ينشئ هذا المعالج خادماً فعلياً على واجهة الراوتر، مع بروفايل مستقل ونطاق عناوين. لا يمكن تشغيل خادمين Hotspot على الواجهة نفسها.", style = MaterialTheme.typography.bodySmall)
                NetField("اسم الخادم", name, support = "مثال: hotspot-guest") { name = it }
                if (interfaces.isNotEmpty()) NetPick("واجهة الراوتر", interfaces, iface) { iface = it }
                else NetField("واجهة الراوتر", iface, support = "اكتب اسم ether أو bridge أو VLAN كما يظهر في الراوتر") { iface = it }
                NetField("عنوان البوابة مع القناع", gateway, support = "مثال: 172.16.2.1/24") {
                    val previousGateway = gateway.substringBefore('/')
                    gateway = it
                    if (dns == previousGateway) dns = it.substringBefore('/')
                }
                NetField("نطاق عناوين المشتركين", range, support = "مثال: 172.16.2.10-172.16.2.250") { range = it }
                NetField("DNS للأجهزة", dns, support = "غالباً عنوان البوابة") { dns = it }
                NetField("اسم DNS لصفحة الدخول (اختياري)", dnsName, support = "مثال: guest.wifi.ps") { dnsName = it }
                NetField("مجلد صفحة الدخول", html, support = "مثال: hotspot") { html = it }
                NetSwitchRow("إنشاء DHCP تلقائياً", "ينشئ خادم DHCP إذا لم يكن موجوداً على الواجهة", withDhcp) { withDhcp = it }
                NetSwitchRow("استخدام User Manager / RADIUS", "يتطلب إعداد RADIUS لخدمة Hotspot مسبقاً", radius) { radius = it }
                Text("سيُعرض التكوين كاملاً قبل التنفيذ. إذا كانت الواجهة عضواً في Bridge فاختر الـBridge بدلاً من المنفذ التابع له.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
        },
        confirmButton = {
            Button(enabled = !busy && name.isNotBlank() && iface.isNotBlank() && gateway.isNotBlank() && range.isNotBlank() && dns.isNotBlank() && html.isNotBlank(),
                onClick = {
                    onPreview(NetworkPlans.Request.Hotspot(name.trim(), iface.trim(), gateway.trim(), range.trim(), dns.trim(),
                        dnsName.trim(), withDhcp, radius, html.trim()))
                }) { Text("مراجعة التكوين") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
private fun HotspotServerProfileDialog(initial: RouterRow?, busy: Boolean, onDismiss: () -> Unit,
    onPreview: (NetworkPlans.Request) -> Unit) {
    val isNew = initial == null
    var name by rememberSaveable(initial?.get(".id")) { mutableStateOf(initial?.get("name").orEmpty()) }
    var address by rememberSaveable(initial?.get(".id")) { mutableStateOf(initial?.get("hotspot-address").orEmpty()) }
    var dns by rememberSaveable(initial?.get(".id")) { mutableStateOf(initial?.get("dns-name").orEmpty()) }
    var html by rememberSaveable(initial?.get(".id")) { mutableStateOf(initial?.get("html-directory").orEmpty().ifBlank { "hotspot" }) }
    var radius by rememberSaveable(initial?.get(".id")) { mutableStateOf(initial?.get("use-radius") in setOf("true", "yes")) }
    var loginBy by rememberSaveable(initial?.get(".id")) { mutableStateOf(initial?.get("login-by").orEmpty().ifBlank { "http-chap,http-pap,cookie" }) }
    var https by rememberSaveable(initial?.get(".id")) { mutableStateOf(initial?.get("https-redirect") in setOf("true", "yes")) }
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(onDismissRequest = onDismiss, title = { Text(if (isNew) "بروفايل خادم جديد" else "تعديل بروفايل " + initial?.get("name").orEmpty()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                if (isNew) NetField("اسم البروفايل", name, support = "مثال: hotspot-main") { name = it }
                NetField("عنوان خادم الهوتسبوت (اختياري)", address, support = "IPv4؛ اتركه فارغاً للإعداد الافتراضي") { address = it }
                NetField("اسم DNS (اختياري)", dns, support = "مثال: wifi.example.com") { dns = it }
                NetField("مجلد صفحة الدخول", html, support = "مثال: hotspot") { html = it }
                NetPick("طرق تسجيل الدخول", listOf("http-chap,http-pap,cookie", "http-chap", "http-pap", "https", "mac", "mac-cookie", "trial"), loginBy) { loginBy = it }
                NetSwitchRow("استخدام User Manager / RADIUS", "يتطلب إعداد RADIUS لخدمة hotspot أولاً", radius) { radius = it }
                NetSwitchRow("فرض HTTPS لصفحة الدخول", "يحتاج شهادة SSL صالحة ومهيأة على الراوتر", https) { https = it }
                if (https) Text("تأكد من إعداد شهادة SSL قبل تفعيل إعادة التوجيه إلى HTTPS.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
        },
        confirmButton = {
            Button(enabled = !busy && html.isNotBlank() && (!isNew || name.isNotBlank()), onClick = {
                onPreview(if (isNew) NetworkPlans.Request.CreateHotspotProfile(name.trim(), address.trim(), dns.trim(), html.trim(), radius, loginBy, https)
                    else NetworkPlans.Request.UpdateHotspotProfile(initial?.get(".id").orEmpty(), address.trim(), dns.trim(), html.trim(), radius, loginBy, https))
            }) { Text("معاينة وحفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}

@Composable
private fun NtpBody(tables: Map<String, List<RouterRow>>, busy: Boolean, vm: NetworkServicesViewModel, query: String) {
    val ntp = NetworkServices.filterRows(tables[NetworkServices.NTP_CLIENT].orEmpty(), query).firstOrNull()
    val clock = tables[NetworkServices.CLOCK].orEmpty().firstOrNull().orEmpty()
    if (ntp == null) {
        Text(if (query.isBlank()) "NTP Client غير متاح على هذا الراوتر." else "لا توجد إعدادات NTP تطابق البحث.", style = MaterialTheme.typography.bodySmall)
        return
    }
    val on = ntp["enabled"] == "true"
    NetInfoCard(listOf(
        "وقت الراوتر" to "${clock["date"].orEmpty()} ${clock["time"].orEmpty()}".trim().ifEmpty { "غير مقروء" },
        "المنطقة الزمنية" to clock["time-zone-name"].orEmpty().ifBlank { "غير مقروءة" },
        "الخوادم" to NetworkServices.ntpServers(ntp).joinToString().ifEmpty { "لا شيء" },
        "المزامنة" to if (!on) "متوقفة" else if (NetworkServices.ntpSynced(ntp)) "تمت" else "لم تتم بعد"
    ))
    OutlinedButton(onClick = { vm.preview(Request.NtpEnabled(!on)) }, enabled = !busy) {
        Text(if (on) "إيقاف NTP Client" else "تشغيل NTP Client")
    }
}

/** امتلاء نطاقات DHCP المفعّلة. */
@Composable
private fun PoolFill(tables: Map<String, List<RouterRow>>) {
    val pools = ServiceAlerts.capacity(tables)
    if (pools.isEmpty()) return
    Text("امتلاء النطاقات", style = MaterialTheme.typography.titleSmall)
    pools.forEach { p ->
        val used = p.used
        Text("${p.pool}: " + if (used == null) "المستعمل غير متاح (السعة ${p.total})" else "$used من ${p.total}",
            style = MaterialTheme.typography.bodySmall)
        if (used != null && p.total > 0) LinearProgressIndicator(
            progress = { (used.toFloat() / p.total).coerceIn(0f, 1f) },
            color = if (p.nearlyFull) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun Reservation(tables: Map<String, List<RouterRow>>, busy: Boolean, vm: NetworkServicesViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    var server by rememberSaveable { mutableStateOf("") }
    var mac by rememberSaveable { mutableStateOf("") }
    var ip by rememberSaveable { mutableStateOf("") }
    OutlinedButton(onClick = { open = true }, enabled = !busy) { Text("تثبيت عنوان لجهاز") }
    if (!open) return
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = { open = false },
        title = { Text("تثبيت عنوان لجهاز") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                NetPick("الخادم", tables[NetworkServices.DHCP].orEmpty().mapNotNull { it["name"] }, server) { server = it }
                NetField("MAC", mac, support = "مثل AA:BB:CC:DD:EE:FF") { mac = it }
                NetField("IP", ip) { ip = it }
            }
        },
        confirmButton = {
            Button(enabled = server.isNotBlank() && mac.isNotBlank() && ip.isNotBlank(),
                onClick = { open = false; vm.preview(Request.Reserve(server, mac.trim(), ip.trim())) }) { Text("معاينة") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("إلغاء") } }
    )
}

@Composable
private fun DnsTools(tables: Map<String, List<RouterRow>>, busy: Boolean, vm: NetworkServicesViewModel) {
    var dialog by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var wan by rememberSaveable { mutableStateOf("") }
    OutlinedButton(onClick = { dialog = "record" }, enabled = !busy) { Text("إضافة سجل ثابت") }
    OutlinedButton(onClick = { dialog = "protect" }, enabled = !busy) { Text("حماية DNS من جهة الإنترنت") }
    OutlinedButton(onClick = vm::flushDns, enabled = !busy) { Text("تفريغ الذاكرة المؤقتة") }
    if (dialog.isEmpty()) return
    val record = dialog == "record"
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = { dialog = "" },
        title = { Text(if (record) "سجل DNS ثابت" else "حماية DNS") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                if (record) {
                    NetField("اسم النطاق", name, support = "مثل printer.lan") { name = it }
                    NetField("العنوان", address) { address = it }
                } else {
                    Text("تُضاف قاعدتان تمنعان طلبات DNS (المنفذ 53) القادمة من منفذ الإنترنت. أجهزة شبكتك لا تتأثر.")
                    NetPick("منفذ الإنترنت", tables["/interface"].orEmpty().mapNotNull { it["name"] }, wan) { wan = it }
                }
            }
        },
        confirmButton = {
            Button(enabled = if (record) name.isNotBlank() && address.isNotBlank() else wan.isNotBlank(), onClick = {
                dialog = ""
                vm.preview(if (record) Request.StaticDns(name.trim(), address.trim()) else Request.ProtectDns(wan))
            }) { Text("معاينة") }
        },
        dismissButton = { TextButton(onClick = { dialog = "" }) { Text("إلغاء") } }
    )
}

@Composable
private fun SessionsLink(summary: String, action: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(summary)
            TextButton(onClick = onClick) { Text(action) }
        }
    }
}

@Composable
private fun Fields(group: NetworkDetails.Group) {
    group.fields.forEach { (label, value) -> Text("$label: $value", style = MaterialTheme.typography.bodySmall) }
}

/** سطر واحد بأزراره: [service] غير null للخوادم فيظهر التعطيل وإعادة التشغيل. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Item(
    path: String, row: RouterRow, service: Service?, tables: Map<String, List<RouterRow>>, busy: Boolean,
    vm: NetworkServicesViewModel
) {
    val id = row[".id"] ?: return
    var expanded by rememberSaveable(path, id) { mutableStateOf(false) }
    var editing by rememberSaveable(path, id) { mutableStateOf(false) }
    val disabled = row["disabled"] == "true"
    val dynamic = row["dynamic"] == "true"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(itemTitle(path, row) + (if (disabled) " · معطل" else "") + (if (dynamic) " · ديناميكي" else ""))
            FlowRow {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "إخفاء" else "التفاصيل") }
                if (service != null) {
                    TextButton(enabled = !busy, onClick = { vm.preview(Request.Toggle(service, id, !disabled)) }) {
                        Text(if (disabled) "تشغيل" else "تعطيل")
                    }
                    if (!disabled) TextButton(enabled = !busy, onClick = { vm.preview(Request.Restart(service, id)) }) { Text("إعادة تشغيل") }
                }
                if (!dynamic && path in NetworkPlans.EDITABLE) TextButton(enabled = !busy, onClick = { editing = true }) { Text("تعديل") }
                if (!dynamic && path in NetworkPlans.DELETABLE) TextButton(enabled = !busy, onClick = { vm.preview(Request.Delete(path, id)) }) {
                    Text("حذف", color = MaterialTheme.colorScheme.error)
                }
            }
            if (expanded) NetworkDetails.of(path, row, tables).forEachIndexed { i, group ->
                if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(group.title, style = MaterialTheme.typography.titleSmall)
                Fields(group)
            }
        }
    }
    if (editing) EditDialog(path, row, tables, { editing = false }) { field, value ->
        editing = false
        vm.preview(Request.Edit(path, id, field, value))
    }
}

@Composable
private fun EditDialog(
    path: String, row: RouterRow, tables: Map<String, List<RouterRow>>, onCancel: () -> Unit,
    onPreview: (String, String) -> Unit
) {
    var field by remember { mutableStateOf("") }
    // السر لا يُحفظ في حالة النشاط
    var value by remember { mutableStateOf("") }
    fun names(table: String) = tables[table].orEmpty().mapNotNull { it["name"] }
    val choices = when (field) {
        "address-pool" -> names(NetworkServices.POOL) +
            if (path == NetworkServices.DHCP) listOf("static-only") else listOf("none")
        "profile" -> names(NetworkServices.HOTSPOT_PROFILE)
        "default-profile" -> names(NetworkServices.PPP_PROFILE)
        "use-radius", "one-session-per-host" -> listOf("yes", "no")
        else -> emptyList()
    }
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = onCancel,
        title = { Text("تعديل ${itemTitle(path, row)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NetPick("الحقل", NetworkPlans.EDITABLE[path].orEmpty(), field) {
                    field = it
                    value = if (it == "secret") "" else row[it].orEmpty()
                }
                if (field.isNotBlank()) {
                    if (field != "secret") Text("الحالي: ${row[field].orEmpty().ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall)
                    if (choices.isNotEmpty()) NetPick("القيمة الجديدة", choices, value) { value = it }
                    else NetField("القيمة الجديدة", value, secret = field == "secret") { value = it }
                }
            }
        },
        confirmButton = { Button(enabled = field.isNotBlank(), onClick = { onPreview(field, value) }) { Text("معاينة") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("إلغاء") } }
    )
}

@Composable
private fun Leases(leases: List<RouterRow>, busy: Boolean, vm: NetworkServicesViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    TextButton(onClick = { expanded = !expanded }) { Text("${if (expanded) "▾" else "◂"} عقود DHCP (${leases.size})") }
    if (!expanded) return
    NetField("بحث بالعنوان أو MAC أو اسم الجهاز", query) { query = it }
    val needle = query.trim()
    val shown = leases.filter { l ->
        needle.isEmpty() || listOf("address", "mac-address", "host-name", "comment").any { l[it].orEmpty().contains(needle, ignoreCase = true) }
    }
    if (shown.isEmpty()) Text("لا نتائج", style = MaterialTheme.typography.bodySmall)
    else if (shown.size > 200) Text("تُعرض 200 من ${shown.size}؛ استعمل البحث", style = MaterialTheme.typography.labelSmall)
    shown.take(200).forEach { l ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${l["address"]} · ${l["mac-address"]} · ${l["host-name"].orEmpty()} · ${l["status"].orEmpty()}",
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            val server = l["server"].orEmpty()
            val mac = l["mac-address"].orEmpty()
            val address = l["address"].orEmpty()
            if (l["dynamic"] == "true" && server.isNotBlank() && mac.isNotBlank())
                TextButton(enabled = !busy, onClick = { vm.preview(Request.Reserve(server, mac, address)) }) { Text("تثبيت") }
            l[".id"]?.let { id -> TextButton(enabled = !busy, onClick = { vm.preview(Request.ReleaseLease(id)) }) { Text("تحرير") } }
        }
    }
}
