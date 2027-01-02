package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.delay
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.broadband.Archived
import ps.mgtik.hotspot.data.broadband.SubscriptionSync
import ps.mgtik.hotspot.domain.broadband.ExpiryJob
import ps.mgtik.hotspot.data.broadband.BroadbandData
import ps.mgtik.hotspot.data.broadband.Op
import ps.mgtik.hotspot.domain.broadband.Broadband as B
import ps.mgtik.hotspot.domain.network.Row as RouterRow
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikSearchField
import ps.mgtik.hotspot.ui.components.indicators.MgtikProgressIndicator
import java.time.LocalDate

private enum class Section { SUBSCRIBERS, SESSIONS, RENEWALS, PROFILES, STATS, ARCHIVE, LOG;
    private val entry get() = ps.mgtik.hotspot.ui.navigation.NavigationCatalog.broadband.first {
        it.key == if (this == ARCHIVE) "LOG" else name
    }
    val title: Int get() = if (this == ARCHIVE) R.string.bb_archive else entry.titleRes
    val description: Int get() = if (this == ARCHIVE) R.string.bb_archive_desc else entry.descriptionRes!!
    val icon: ImageVector get() = if (this == ARCHIVE) Icons.Default.Archive else entry.icon
}

private fun size(bytes: Long): String {
    var v = bytes.toDouble()
    var unit = 0
    val units = listOf("B", "KB", "MB", "GB", "TB")
    while (v >= 1024 && unit < units.lastIndex) { v /= 1024; unit++ }
    return String.format(java.util.Locale.US, "%.1f %s", v, units[unit])
}

private fun speed(bits: Long?) = bits?.let { String.format(java.util.Locale.US, "%.1f Mbps", it / 1_000_000.0) } ?: "—"
private fun date(day: Long?) = day?.let { LocalDate.ofEpochDay(it).toString() } ?: "—"
private fun today() = LocalDate.now().toEpochDay()

/** "20M" ← "20 Mbps". القيمة كما في rate-limit؛ غير المعروفة تُعرض كما هي. */
private fun rate(text: String): String {
    val m = Regex("([0-9]+)([kKmMgG]?)").matchEntire(text) ?: return text
    val unit = when (m.groupValues[2].lowercase()) { "k" -> "Kbps"; "m" -> "Mbps"; "g" -> "Gbps"; else -> "bps" }
    return "${m.groupValues[1]} $unit"
}

private fun kbps(v: Int) = when {
    v <= 0 -> "غير محددة"
    v % 1000 == 0 -> "${v / 1000} Mbps"
    else -> "$v Kbps"
}

/** سرعة تنزيل باقة الحساب إن كانت محددة، وإلا null. */
private fun BroadbandData.downSpeed(a: B.Account): String? =
    if (a.source == B.Source.USER_MANAGER) umPackages.firstOrNull { it.name == a.profile }?.txKbps?.takeIf { it > 0 }?.let(::kbps)
    else profiles.firstOrNull { it["name"] == a.profile }?.let { B.speeds(it["rate-limit"].orEmpty()).second }
        ?.takeIf { it.isNotBlank() }?.let(::rate)

private fun statusLabel(st: B.Status) = when (st) {
    B.Status.ACTIVE -> "اشتراك فعال"
    B.Status.EXPIRING -> "قارب على الانتهاء"
    B.Status.EXPIRED -> "منتهي"
    B.Status.SUSPENDED -> "موقوف"
}

private fun statusTone(st: B.Status) = when (st) {
    B.Status.ACTIVE -> BbTone.SUCCESS
    B.Status.EXPIRING -> BbTone.WARNING
    B.Status.EXPIRED -> BbTone.DANGER
    B.Status.SUSPENDED -> BbTone.NEUTRAL
}

/** مرشحات قائمة المشتركين. */
private enum class ListFilter(val label: String, val tone: BbTone) {
    ALL("الكل", BbTone.INFO), ONLINE("متصل", BbTone.SUCCESS), OFFLINE("غير متصل", BbTone.NEUTRAL),
    EXPIRING("قارب على الانتهاء", BbTone.WARNING), EXPIRED("منتهي", BbTone.DANGER),
    SUSPENDED("موقوف", BbTone.NEUTRAL), PROBLEMS("مشكلات", BbTone.DANGER)
}

private enum class DetailTab(val label: String, val icon: ImageVector) {
    DATA("البيانات", Icons.Outlined.Person), SUBSCRIPTION("الاشتراك", Icons.Outlined.Inventory2),
    CONNECTION("الاتصال", Icons.Outlined.SettingsInputAntenna), USAGE("الاستخدام", Icons.Outlined.BarChart),
    HISTORY("السجل", Icons.Outlined.History), ACTIONS("الإجراءات", Icons.Outlined.Settings)
}

/** عملية من «إدارة الاشتراكات»: يُختار المشترك أولاً ثم يُفتح على القسم المناسب. */
private enum class SubscriptionTask(val title: String, val note: String, val icon: ImageVector, val tab: DetailTab, val filter: ListFilter) {
    RENEW("تجديد الاشتراك", "تجديد المدة وفق الباقة", Icons.Outlined.Autorenew, DetailTab.SUBSCRIPTION, ListFilter.ALL),
    EXTEND("تمديد الاشتراك", "ضبط تاريخ النهاية لحساب محلي غير مرتبط باشتراك", Icons.Outlined.EditCalendar, DetailTab.SUBSCRIPTION, ListFilter.ALL),
    CHANGE("تغيير الباقة", "الانتقال إلى باقة أخرى (لغير المرتبط باشتراك)", Icons.Outlined.SwapHoriz, DetailTab.SUBSCRIPTION, ListFilter.ALL),
    SUSPEND("إيقاف الاشتراك", "تعطيل الحساب وفصله", Icons.Outlined.PauseCircle, DetailTab.ACTIONS, ListFilter.ALL),
    RESUME("إعادة التفعيل", "تفعيل حساب موقوف", Icons.Outlined.PlayCircle, DetailTab.ACTIONS, ListFilter.SUSPENDED)
}

/** أسماء تحتاج مراجعة: تعارض تاريخ، منتهٍ ما زال مفعّلاً، اسم مكرر، أو عملية اشتراك لم تكتمل. */
private fun problems(data: BroadbandData, state: BroadbandState, vm: BroadbandViewModel): Set<String> {
    val known = data.conflicts.map { it.name }.toSet() + lateAccounts(data)
    return data.accounts.filter {
        it.name in known || it.duplicate || (state.subscriptions != null && vm.linked(it.name)?.pendingOp != null)
    }.map { it.name }.toSet()
}

private fun BroadbandData.status(a: B.Account) = B.status(a, book.subs[a.name], today())

@Composable
fun BroadbandScreen(
    onBack: () -> Unit, onOpenUmProfiles: () -> Unit, initialSection: String? = null,
    onOpenSubscription: (String) -> Unit = {},
    /** بيع اشتراك (بفاتورة) لحساب موجود: اسم المستخدم، من User Manager؟، اسم المشترك، الهاتف. */
    onSellSubscription: (String, Boolean, String, String) -> Unit = { _, _, _, _ -> },
    onOpenPackages: () -> Unit = {},
    viewModel: BroadbandViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var selected by rememberSaveable { mutableStateOf(initialSection) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    // تعبئة نموذج الإضافة من الأرشيف
    var prefill by remember { mutableStateOf<Archived?>(null) }
    var importing by remember { mutableStateOf<List<Op>?>(null) }
    var filter by rememberSaveable { mutableStateOf(ListFilter.ALL.name) }
    var task by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(DetailTab.DATA.name) }
    val section = selected?.let(Section::valueOf)
    val context = LocalContext.current

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val csv = viewModel.state.value.export
        val ok = uri != null && csv != null && runCatching {
            context.contentResolver.openOutputStream(uri)!!.use { it.write(("\uFEFF$csv").toByteArray()) }
        }.isSuccess
        viewModel.exported(ok)
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        }.onSuccess { importing = viewModel.parseImport(it).ifEmpty { null } }
    }
    LaunchedEffect(state.export) { if (state.export != null) saver.launch("pppoe-subscribers.csv") }
    LaunchedEffect(Unit) { viewModel.refresh() }
    LaunchedEffect(selected) {
        while (selected == Section.SESSIONS.name) { delay(10_000); viewModel.poll() }
    }

    val back: () -> Unit = {
        when {
            adding -> { adding = false; prefill = null }
            detail != null -> detail = null
            task != null -> { task = null; selected = Section.RENEWALS.name }
            initialSection != null && selected == initialSection -> onBack()
            else -> selected = null
        }
    }
    BackHandler(enabled = adding || detail != null || selected != null, onBack = back)

    val data = state.data
    importing?.let { ops ->
        Confirm("استيراد ${ops.size} حساب كـ PPP Secret؟ الأسماء الموجودة تُرفض ولا تُستبدل.", { viewModel.run(ops) }) { importing = null }
    }
    val refresh = { viewModel.refresh(); Unit }
    fun openList(f: ListFilter) { filter = f.name; task = null; selected = Section.SUBSCRIBERS.name }
    fun open(name: String, on: DetailTab = DetailTab.DATA) { tab = on.name; detail = name }
    val name = detail

    BbScreen(back, state.busy, refresh) {
        if (state.busy) MgtikProgressIndicator.Linear(Modifier.fillMaxWidth())
        state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (section == null && !adding && name == null) {
            Home(data, state, viewModel, add = { adding = true }, go = { selected = it.name }, list = ::openList, onOpenPackages = onOpenPackages)
            return@BbScreen
        }
        if (name == null) BbHeading(
            when {
                adding -> stringResource(R.string.bb_add)
                section == Section.SUBSCRIBERS -> "مشتركو البرودباند"
                section == Section.PROFILES -> "باقات البرودباند"
                section == Section.SESSIONS -> "جلسات PPPoE"
                section == Section.RENEWALS -> "إدارة الاشتراكات"
                else -> stringResource(section?.title ?: R.string.bb_title)
            },
            when {
                adding -> null
                section == Section.SUBSCRIBERS -> "PPPoE"
                section == Section.SESSIONS -> "مراقبة"
                else -> null
            }
        )
        if (data == null) {
            state.stale?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            MgtikButton(text = "إعادة المحاولة", onClick = { viewModel.refresh() }, enabled = !state.busy, style = MgtikButtonStyle.Secondary)
            return@BbScreen
        }
        Notices(data, state, onOpenPackages)
        when {
            adding -> AddForm(data, state.busy, viewModel, prefill) { adding = false; prefill = null }
            name != null -> Detail(data, name, state, viewModel, DetailTab.valueOf(tab), { tab = it.name },
                onOpenSubscription, onSellSubscription) { detail = null }
            else -> when (section) {
                Section.SUBSCRIBERS -> Subscribers(data, state, viewModel, ListFilter.valueOf(filter), { filter = it.name },
                    task?.let(SubscriptionTask::valueOf), { open(it, task?.let(SubscriptionTask::valueOf)?.tab ?: DetailTab.DATA) },
                    { adding = true }, { opener.launch(arrayOf("text/*", "application/octet-stream")) })
                Section.PROFILES -> Profiles(data, state.busy, viewModel, onOpenUmProfiles)
                Section.SESSIONS -> Sessions(data, state.busy, viewModel) { n, on -> open(n, on) }
                Section.RENEWALS -> Renewals(data, state, viewModel, { open(it, DetailTab.SUBSCRIPTION) }, ::openList) {
                    task = it.name; filter = it.filter.name; selected = Section.SUBSCRIBERS.name
                }
                Section.STATS -> Stats(data) { open(it) }
                Section.ARCHIVE -> Archive(data) { prefill = it; adding = true }
                Section.LOG -> Log(data)
                null -> Unit
            }
        }
    }
}

@Composable
private fun Home(data: BroadbandData?, state: BroadbandState, vm: BroadbandViewModel,
                 add: () -> Unit, go: (Section) -> Unit, list: (ListFilter) -> Unit, onOpenPackages: () -> Unit) {
    val statuses = data?.accounts?.map { data.status(it) }
    val names = data?.accounts?.map { it.name }?.toSet().orEmpty()
    val online = data?.sessions?.map { it.name }?.distinct()?.count { it in names }
    val troubled = data?.let { problems(it, state, vm).size }
    Lines {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.bb_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Broadband Management", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.padding(12.dp))
                }
            }
        }
        item { Text("إدارة مشتركي PPPoE والباقات والاشتراكات والجلسات.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("حالة خدمة البرودباند", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        when {
                            state.stale != null -> BbPill("تعذر الاتصال", BbTone.DANGER)
                            data != null -> BbPill("متصل", BbTone.SUCCESS)
                            state.busy -> BbPill("جارٍ القراءة", BbTone.INFO)
                            else -> BbPill("—", BbTone.NEUTRAL)
                        }
                    }
                    Text(state.stale?.let { if (data != null) "$it\nالأرقام من آخر قراءة ناجحة." else it }
                        ?: "حالة اتصال الراوتر ومصادر بيانات المشتركين.", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Row {
                        BbMetric("إجمالي المشتركين", data?.accounts?.size?.toString(), Modifier.weight(1f))
                        BbMetric("المتصلون الآن", online?.toString(), Modifier.weight(1f))
                    }
                    Row {
                        BbMetric("اشتراكات فعالة", statuses?.count { it == B.Status.ACTIVE || it == B.Status.EXPIRING }?.toString(), Modifier.weight(1f))
                        BbMetric("اشتراكات منتهية", statuses?.count { it == B.Status.EXPIRED }?.toString(), Modifier.weight(1f))
                    }
                }
            }
        }
        if (data != null) item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Notices(data, state, onOpenPackages)
                ExpiryCard(data, state.busy, vm)
            }
        }
        item { BbSectionTitle("اختصارات العمليات") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BbActionTile("إضافة مشترك", Icons.Outlined.PersonAdd, Modifier.weight(1f)) { if (data != null) add() }
                BbActionTile("تجديد اشتراك", Icons.Outlined.Autorenew, Modifier.weight(1f)) { go(Section.RENEWALS) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BbActionTile("المشتركون", Icons.Outlined.People, Modifier.weight(1f)) { list(ListFilter.ALL) }
                BbActionTile("الباقات", Icons.Outlined.Inventory2, Modifier.weight(1f)) { go(Section.PROFILES) }
            }
        }
        item { BbSectionTitle("متابعة الاشتراكات") }
        item {
            BbNavRow("اشتراكات قاربت على الانتهاء", "تحتاج إلى متابعة أو تجديد", Icons.Outlined.Schedule,
                statuses?.count { it == B.Status.EXPIRING }?.toString()) { list(ListFilter.EXPIRING) }
        }
        item {
            BbNavRow("اشتراكات منتهية", "تحتاج إلى مراجعة الحالة", Icons.Outlined.EventBusy,
                statuses?.count { it == B.Status.EXPIRED }?.toString()) { list(ListFilter.EXPIRED) }
        }
        item {
            BbNavRow("مشتركون لديهم مشكلات", "تحتاج إلى تشخيص", Icons.Outlined.ReportProblem, troubled?.toString()) { list(ListFilter.PROBLEMS) }
        }
        item { BbSectionTitle("المشتركون والجلسات") }
        items(listOf(Section.SUBSCRIBERS, Section.SESSIONS)) { s ->
            BbNavRow(stringResource(s.title), stringResource(s.description), s.icon) { go(s) }
        }
        item { BbSectionTitle("الباقات") }
        item {
            val s = Section.PROFILES
            BbNavRow(stringResource(s.title), stringResource(s.description), s.icon) { go(s) }
        }
        item { BbSectionTitle("التجديدات والإحصائيات") }
        items(listOf(Section.RENEWALS, Section.STATS)) { s ->
            BbNavRow(if (s == Section.RENEWALS) "إدارة الاشتراكات" else stringResource(s.title),
                stringResource(s.description), s.icon) { go(s) }
        }
        item { BbSectionTitle("الأرشيف والسجل") }
        items(listOf(Section.ARCHIVE, Section.LOG)) { s ->
            BbNavRow(stringResource(s.title), stringResource(s.description), s.icon) { go(s) }
        }
    }
}

@Composable
private fun Notices(data: BroadbandData, state: BroadbandState, onOpenPackages: () -> Unit) {
    state.stale?.let { Text("$it\nالمعروض من آخر قراءة ناجحة.", color = MaterialTheme.colorScheme.error) }
    if (data.expiredNow.isNotEmpty()) Text(
        "عُطّل الآن ${data.expiredNow.size} حساب لانتهاء مدته: ${data.expiredNow.take(5).joinToString()}",
        color = MaterialTheme.colorScheme.error)
    if (data.conflicts.isNotEmpty())
        Text("${data.conflicts.size} حساب تاريخه على الراوتر لا يطابق التطبيق؛ حله من «إدارة الاشتراكات».",
            color = MaterialTheme.colorScheme.error)
    val late = lateAccounts(data)
    if (data.expiry.active && late.isNotEmpty())
        Text("${late.size} حساب منتهٍ ما زال مفعّلاً رغم المهمة (تعمل كل 10 دقائق): ${late.take(5).joinToString()}. إن استمر فراجع سجل الراوتر.",
            color = MaterialTheme.colorScheme.error)
    data.umIssue?.let {
        Text("$it. بيانات مشتركي User Manager قد تكون غير مكتملة حتى نجاح القراءة.",
            color = MaterialTheme.colorScheme.error)
    }
    data.packageReadiness.filter { it.feature == ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.USER_MANAGER ||
        it.feature == ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies.Feature.BROADBAND_PPP }.forEach { readiness ->
        if (!readiness.ready) Text(
            "اعتماد ${readiness.feature.title}: ${readiness.detail}. راجع مركز خدمات والحزم قبل تشغيل وظائف هذا المركز.",
            color = MaterialTheme.colorScheme.error
        )
        if (!readiness.ready) TextButton(onClick = onOpenPackages) { Text("فتح مركز خدمات والحزم") }
    }
    if (data.expiryErrors.isNotEmpty())
        Text("تعذر إنهاء ${data.expiryErrors.size} اشتراك تلقائياً: ${data.expiryErrors.take(3).joinToString()}",
            color = MaterialTheme.colorScheme.error)
}

private fun lateAccounts(data: BroadbandData) = data.accounts
    .filter { a -> a.source == B.Source.SECRET && !a.disabled && data.book.subs[a.name]?.end?.let { it <= today() } == true }
    .map { it.name }

@Composable
private fun ExpiryCard(data: BroadbandData, busy: Boolean, vm: BroadbandViewModel) {
    var confirm by remember { mutableStateOf<Pair<String, Op>?>(null) }
    val job = data.expiry
    val overdue = lateAccounts(data).size
    val dated = data.accounts.count { it.source == B.Source.SECRET && data.book.subs[it.name]?.end != null }
    val label = when (job.state) {
        ExpiryJob.State.ACTIVE -> "الانتهاء التلقائي مفعّل على الراوتر: يعمل كل 10 دقائق والتطبيق مغلق."
        ExpiryJob.State.NOT_INSTALLED -> "الانتهاء التلقائي غير مفعّل: الحساب المنتهي يبقى يعمل حتى تفتح هذا المركز."
        ExpiryJob.State.DISABLED -> "مهمة الانتهاء على الراوتر معطّلة."
        ExpiryJob.State.OUTDATED -> "مهمة الانتهاء على الراوتر تحتاج تحديثاً."
        ExpiryJob.State.UNKNOWN -> "تعذر فحص مهمة الانتهاء (تأكد من صلاحيات مستخدم الراوتر)."
    }
    Text(label, color = if (job.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
    job.clockProblem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!job.active) MgtikButton(text = if (job.state == ExpiryJob.State.NOT_INSTALLED) "تفعيل الانتهاء التلقائي" else "إصلاح المهمة", enabled = !busy && job.state != ExpiryJob.State.UNKNOWN && job.clockProblem == null, onClick = {
            confirm = ("يضيف التطبيق إلى الراوتر سكربتاً ومجدولاً باسم ${ExpiryJob.NAME}، ويكتب تاريخ الانتهاء في تعليق كل حساب PPP محلي له مدة ($dated حساب) دون حذف تعليقك. " +
                "بعدها يعطّل الراوتر المنتهي ويفصله بنفسه" + (if (overdue > 0) "، ومنها $overdue حساب منتهٍ الآن." else ".")) to Op.EnableExpiry()
        })
        if (job.state != ExpiryJob.State.NOT_INSTALLED && job.state != ExpiryJob.State.UNKNOWN) MgtikButton(text = "إيقاف", style = MgtikButtonStyle.Text, enabled = !busy, onClick = {
            confirm = "إيقاف الانتهاء التلقائي؟ لن يعطّل الراوتر الحسابات المنتهية. تبقى التواريخ محفوظة." to Op.DisableExpiry()
        })
    }
    confirm?.let { (text, op) -> Confirm(text, { vm.run(op) }) { confirm = null } }
}

@Composable
private fun ConflictRow(c: SubscriptionSync.Conflict, busy: Boolean, vm: BroadbandViewModel) {
    var confirm by remember { mutableStateOf<Pair<String, Op>?>(null) }
    val why = when (c.kind) {
        SubscriptionSync.Kind.ROUTER_OLDER -> "بيانات الراوتر أقدم من التطبيق (ربما استُعيدت نسخة قديمة للراوتر)"
        SubscriptionSync.Kind.TAG_MISSING -> "حُذف تاريخ الاشتراك من تعليق الحساب على الراوتر"
        SubscriptionSync.Kind.OTHER_ACCOUNT -> "الحساب بهذا الاسم ليس الذي يعرفه التطبيق (أُعيد إنشاؤه)"
        SubscriptionSync.Kind.UNWRITABLE_COMMENT -> "تعليق الحساب بترميز لا يمكن تعديله؛ صححه في Winbox"
        SubscriptionSync.Kind.BROKEN_TAG -> "وسم الاشتراك في تعليق الحساب عُدّل يدوياً أو تكرر"
        SubscriptionSync.Kind.DUPLICATE_ID -> "وسم الاشتراك منسوخ من حساب آخر (Copy)، والراوتر سيطبق تاريخه"
    }
    Info(c.name, "$why\nعلى الراوتر: ${date(c.routerEnd)} · في التطبيق: ${date(c.appEnd)}")
    if (c.kind != SubscriptionSync.Kind.UNWRITABLE_COMMENT) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (c.kind != SubscriptionSync.Kind.BROKEN_TAG) MgtikButton(text = "اعتمد الراوتر", style = MgtikButtonStyle.Secondary, enabled = !busy, onClick = {
            confirm = "اعتماد ما على الراوتر للحساب ${c.name}؟ يُستبدل تاريخ التطبيق ${date(c.appEnd)} بـ ${date(c.routerEnd)}." to Op.Resolve(c.name, false)
        })
        MgtikButton(text = "اعتمد التطبيق", style = MgtikButtonStyle.Secondary, enabled = !busy, onClick = {
            val off = if (c.appEnd != null && c.appEnd <= today()) " التاريخ منتهٍ فسيُعطَّل الحساب." else ""
            confirm = "كتابة تاريخ التطبيق ${date(c.appEnd)} للحساب ${c.name} على الراوتر؟$off" to Op.Resolve(c.name, true)
        })
    }
    confirm?.let { (text, op) -> Confirm(text, { vm.run(op) }) { confirm = null } }
}

@Composable
private fun Empty(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Archive(data: BroadbandData, recreate: (Archived) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    BbField("بحث في الأرشيف", query) { query = it }
    val shown = data.book.archive.filter { a ->
        query.isBlank() || listOf(a.name, a.meta.fullName, a.meta.phone).any { it.contains(query.trim(), true) }
    }
    Lines {
        if (shown.isEmpty()) item { Empty(if (query.isBlank()) "لا حسابات محذوفة بعد. ما تحذفه من المركز يظهر هنا." else "لا نتائج") }
        items(shown) { a ->
            Info("${a.name} · ${a.source}", "${a.meta.fullName} ${a.meta.phone}\n${a.profile} · انتهاء ${date(a.meta.end)}\nحُذف ${a.time}")
            if (data.accounts.none { it.name == a.name }) MgtikButton(text = "إعادة إنشاء ${a.name}", onClick = { recreate(a) }, style = MgtikButtonStyle.Text)
        }
        // بيانات إدارية لا حساب لها على الراوتر (بعد استعادة أو حذف من Winbox): لا تضيع
        val orphans = data.book.subs.filter { (name, m) ->
            (!m.um || data.umAvailable) && data.accounts.none { it.name == name } &&
                (m.fullName.isNotBlank() || m.phone.isNotBlank()) &&
                (query.isBlank() || listOf(name, m.fullName, m.phone).any { it.contains(query.trim(), true) })
        }.toList()
        if (orphans.isNotEmpty()) item { Text("محفوظة بلا حساب على الراوتر (${orphans.size})", style = MaterialTheme.typography.titleSmall) }
        items(orphans) { (name, m) ->
            val source = if (m.um) B.Source.USER_MANAGER.label else B.Source.SECRET.label
            Info(name, "${m.fullName} ${m.phone}\nانتهاء ${date(m.end)}")
            MgtikButton(text = "إنشاء الحساب $name", onClick = { recreate(Archived("", name, source, "", m)) }, style = MgtikButtonStyle.Text)
        }
    }
}

@Composable
private fun Log(data: BroadbandData) {
    var query by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("") }
    BbField("بحث باسم المستخدم أو النص", query) { query = it }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("" to "الكل") + B.EVENT_TYPES).forEach { (key, label) ->
            MgtikFilterChip(selected = type == key, onClick = { type = key }, label = label)
        }
    }
    val matched = data.book.events.filter { e ->
        (type.isEmpty() || e.type == type) && (query.isBlank() || e.user.contains(query.trim(), true) || e.text.contains(query.trim(), true))
    }
    Lines {
        item { Empty(if (matched.size > 500) "أحدث 500 من ${matched.size}" else "${matched.size} حدث") }
        items(matched.take(500)) { e -> Info("${e.user} ${e.text}", e.time.replace('T', ' ')) }
    }
}

@Composable
private fun Lines(content: LazyListScope.() -> Unit) =
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

@Composable
private fun Info(title: String, body: String, onClick: (() -> Unit)? = null) {
    BbPanel(onClick) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        if (body.isNotBlank()) Text(body, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BbField(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    MgtikTextField(value, onChange, label, visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
private fun Pick(label: String, options: List<String>, value: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        MgtikButton(text = "$label: ${value.ifBlank { "اختر" }}", onClick = { open = true }, style = MgtikButtonStyle.Secondary)
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { onPick(o); open = false }) }
        }
    }
}

@Composable
private fun Confirm(text: String, onYes: () -> Unit, onNo: () -> Unit) {
    MgtikAlertDialog(onDismissRequest = onNo, title = { Text("تأكيد") }, text = { Text(text) },
        confirmButton = { MgtikButton(text = "تنفيذ", onClick = { onYes(); onNo() }) },
        dismissButton = { MgtikButton(text = "إلغاء", onClick = onNo, style = MgtikButtonStyle.Text) }
    )
}

@Composable
private fun Subscribers(data: BroadbandData, state: BroadbandState, vm: BroadbandViewModel, filter: ListFilter,
                        pick: (ListFilter) -> Unit, task: SubscriptionTask?, open: (String) -> Unit, add: () -> Unit, import: () -> Unit) {
    val busy = state.busy
    var query by rememberSaveable { mutableStateOf("") }
    var tools by rememberSaveable { mutableStateOf(false) }
    var profile by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf<Pair<String, List<Op>>?>(null) }
    var days by rememberSaveable { mutableStateOf("30") }
    var withPasswords by remember { mutableStateOf(false) }
    var exportWarning by remember { mutableStateOf(false) }
    val online = data.sessions.map { it.name }.toSet()
    val troubled = if (filter == ListFilter.PROBLEMS) problems(data, state, vm) else emptySet()
    val shown = data.accounts.filter { a ->
        val m = data.book.subs[a.name]
        (query.isBlank() || listOf(a.name, m?.fullName.orEmpty(), m?.phone.orEmpty()).any { it.contains(query.trim(), true) }) &&
            when (filter) {
                ListFilter.ALL -> true
                ListFilter.ONLINE -> a.name in online
                ListFilter.OFFLINE -> a.name !in online
                ListFilter.EXPIRING -> data.status(a) == B.Status.EXPIRING
                ListFilter.EXPIRED -> data.status(a) == B.Status.EXPIRED
                ListFilter.SUSPENDED -> data.status(a) == B.Status.SUSPENDED
                ListFilter.PROBLEMS -> a.name in troubled
            }
    }
    // العمليات الجماعية على الظاهر المحدد فقط
    val chosen = shown.map { it.name }.filter { it in selected }
    fun ask(label: String, targets: List<String> = chosen, note: String = "", op: (String) -> Op) {
        confirm = "$label لعدد ${targets.size} مشترك؟$note" to targets.map(op)
    }
    val accounts = data.accounts.associateBy { it.name }
    val chosenLocal = chosen.filter { accounts[it]?.source == B.Source.SECRET }
    val chosenOnline = chosen.filter { it in online }
    val umChosen = chosen.size - chosenLocal.size

    Lines {
        if (task != null) item { Text("${task.title}: اختر المشترك", color = MaterialTheme.colorScheme.primary) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ps.mgtik.hotspot.ui.designsystem.MgtikSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "بحث بالاسم أو اليوزر أو الهاتف…",
                    modifier = Modifier.weight(1f)
                )
                if (task == null) IconButton(onClick = { tools = !tools; selected = emptySet() }) {
                    Icon(Icons.Outlined.Tune, "الإجراءات الجماعية والاستيراد",
                        tint = if (tools) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ListFilter.values().forEach { f -> ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip(selected = filter == f, onClick = { pick(f) }, label = f.label) }
            }
        }
        if (tools) item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    ps.mgtik.hotspot.ui.designsystem.MgtikButton("إضافة", add, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text)
                    ps.mgtik.hotspot.ui.designsystem.MgtikButton("تحديد الكل", { selected = if (chosen.size == shown.size) emptySet() else shown.map { it.name }.toSet() }, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text)
                    ps.mgtik.hotspot.ui.designsystem.MgtikButton("استيراد CSV", import, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text, enabled = !busy)
                    ps.mgtik.hotspot.ui.designsystem.MgtikButton("تصدير CSV", { if (withPasswords) exportWarning = true else vm.export(false) }, style = ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle.Text, enabled = !busy)
                    Checkbox(withPasswords, { withPasswords = it })
                    Text("مع كلمات المرور", Modifier.align(Alignment.CenterVertically))
                }
                if (chosen.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        Text("${chosen.size}:", Modifier.align(Alignment.CenterVertically))
                        MgtikButton(text = "تفعيل", onClick = { ask("تفعيل") { Op.Enable(it, true) } }, enabled = !busy, style = MgtikButtonStyle.Text)
                        MgtikButton(text = "تعليق", onClick = { ask("تعليق", note = "\nيُفصل المتصلون منهم فوراً.") { Op.Enable(it, false) } }, enabled = !busy, style = MgtikButtonStyle.Text)
                        MgtikButton(text = "فصل", onClick = { ask("فصل", chosenOnline) { Op.Disconnect(it) } }, enabled = !busy && chosenOnline.isNotEmpty(), style = MgtikButtonStyle.Danger)
                        val d = days.toLongOrNull()
                        MgtikButton(text = "تجديد", enabled = !busy && B.validDays(d), style = MgtikButtonStyle.Text, onClick = { ask("تجديد $d يوماً", note = "\nالمرتبطون باشتراك يُجددون بمدة اشتراكهم وتصدر لهم فاتورة." + if (umChosen > 0) "\nمنهم $umChosen من User Manager يُجددون بمدة باقتهم لا بهذا العدد." else "") { Op.Renew(it, d!!) } })
                        MgtikButton(text = "حذف", enabled = !busy, style = MgtikButtonStyle.Danger, onClick = { ask("حذف وأرشفة", note = "\nتُحذف الحسابات من الراوتر ولا تُستعاد كلمات مرورها.") { Op.Delete(it) } })
                    }
                    BbField("مدة التجديد الجماعي (يوم)", days) { days = it }
                    if (chosenLocal.isNotEmpty()) Pick("تغيير الباقة المحلية", data.profiles.mapNotNull { it["name"] }, profile) { p ->
                        ask("تغيير الباقة إلى $p", chosenLocal, "\nتُفصل جلساتهم ليتصلوا بالسرعة الجديدة." +
                            if (umChosen > 0) " حسابات User Manager ($umChosen) لا تتغير." else "") { Op.ChangeProfile(it, p) }
                    }
                }
            }
        }
        item { HorizontalDivider() }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { BbSectionTitle("قائمة الحسابات") }
                Text("${shown.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (shown.isEmpty()) item {
            Empty(if (data.accounts.isEmpty()) "لا مشتركين بعد. افتح أدوات القائمة للإضافة أو استيراد CSV." else "لا مشترك يطابق البحث أو المرشح")
        }
        items(shown, key = { it.name }) { a ->
            val m = data.book.subs[a.name]
            val left = m?.end?.let { it - today() }
            val status = data.status(a)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (tools) Checkbox(a.name in selected, { on -> selected = if (on) selected + a.name else selected - a.name })
                BbPanel({ open(a.name) }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(a.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            m?.fullName?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            Text(
                                "باقة ${a.profile.ifBlank { "غير محددة" }}" +
                                    (if (a.source == B.Source.USER_MANAGER) " · User Manager" else "") +
                                    (if (a.duplicate) " (مكرر)" else "") +
                                    (if (left != null && left > 0) " · $left يوماً متبقية" else ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        when {
                            status != B.Status.ACTIVE -> BbPill(if (status == B.Status.EXPIRING) "قارب على الانتهاء" else statusLabel(status), statusTone(status))
                            a.name in online -> BbPill("متصل", BbTone.SUCCESS)
                            else -> BbPill("غير متصل", BbTone.NEUTRAL)
                        }
                        BbChevron()
                    }
                }
            }
        }
    }
    confirm?.let { (text, ops) -> Confirm(text, { vm.run(ops) { selected = emptySet() } }) { confirm = null } }
    if (exportWarning) Confirm("الملف سيحوي كلمات المرور نصاً مقروءاً. احفظه في مكان آمن.", { vm.export(true) }) { exportWarning = false }
}

@Composable
private fun AddForm(data: BroadbandData, busy: Boolean, vm: BroadbandViewModel, from: Archived?, done: () -> Unit) {
    var fullName by rememberSaveable { mutableStateOf(from?.meta?.fullName.orEmpty()) }
    var phone by rememberSaveable { mutableStateOf(from?.meta?.phone.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(from?.name.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var um by rememberSaveable { mutableStateOf(from?.source == B.Source.USER_MANAGER.label && data.umAvailable) }
    val oldProfile = from?.takeIf { it.source == B.Source.SECRET.label }?.profile
        ?.takeIf { p -> data.profiles.any { it["name"] == p } }.orEmpty()
    var profile by rememberSaveable { mutableStateOf(oldProfile) }
    // تاريخ محفوظ لحساب يُعاد إنشاؤه: يبقى ما لم يكتب المشغل مدة
    val storedEnd = data.book.subs[name.trim()]?.end
    var days by rememberSaveable { mutableStateOf(data.book.planDays[oldProfile]?.toString().orEmpty()) }
    var link by rememberSaveable { mutableStateOf("") }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BbField("اسم المشترك", fullName) { fullName = it }
        BbField("رقم الهاتف", phone) { phone = it }
        BbField("اسم المستخدم", name) { name = it }
        BbField("كلمة المرور", password, secret = true) { password = it }
        if (data.umAvailable) Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(um, { um = it; profile = ""; days = "" })
            Text(if (um) " User Manager" else " PPP Secret محلي")
        }
        val choices = if (um) data.umPackages.map { it.name } else data.profiles.mapNotNull { it["name"] }
        if (choices.isEmpty()) Empty("لا باقات بعد. أنشئ باقة من قسم «الباقات» أولاً.")
        Pick("الباقة", choices, profile) {
            profile = it
            if (!um) if (storedEnd == null) days = data.book.planDays[it]?.toString().orEmpty()
        }
        if (!um) BbField("مدة الاشتراك بالأيام (فارغ = بلا انتهاء)", days) { days = it }
        val d = days.toLongOrNull()
        if (!um && storedEnd != null) Text("له تاريخ انتهاء محفوظ ${date(storedEnd)}؛ اترك المدة فارغة للإبقاء عليه.",
            style = MaterialTheme.typography.bodySmall)
        val missing = listOfNotNull("اسم المستخدم".takeIf { name.isBlank() }, "كلمة المرور".takeIf { password.isEmpty() },
            "الباقة".takeIf { profile.isBlank() }, "مدة بين 1 و3650".takeIf { !um && days.isNotBlank() && !B.validDays(d) })
        if (missing.isNotEmpty()) Text("المطلوب: ${missing.joinToString("، ")}", style = MaterialTheme.typography.bodySmall)
        MgtikButton(text = "إنشاء الحساب", enabled = !busy && missing.isEmpty(), onClick = { vm.run(Op.Add(name.trim(), password, profile, if (um) B.Source.USER_MANAGER else B.Source.SECRET, fullName.trim(), phone.trim(), if (um) null else d, notes = from?.meta?.notes.orEmpty()), done) })
        if (data.umUnlinked.isNotEmpty()) {
            HorizontalDivider()
            Text("أو ربط حساب User Manager موجود. تأكد أنه ليس حساب هوتسبوت.")
            BbField("ابحث باسم الحساب", link) { link = it }
            if (link.isNotBlank()) data.umUnlinked.filter { it.contains(link, true) }.take(10).forEach { u ->
                MgtikButton(text = "ربط $u", onClick = { vm.run(Op.Adopt(u), done) }, enabled = !busy, style = MgtikButtonStyle.Secondary)
            }
        }
    }
}

@Composable
private fun Detail(data: BroadbandData, name: String, state: BroadbandState, vm: BroadbandViewModel,
                   tab: DetailTab, onTab: (DetailTab) -> Unit,
                   openSubscription: (String) -> Unit, sell: (String, Boolean, String, String) -> Unit, closed: () -> Unit) {
    val a = data.accounts.firstOrNull { it.name == name }
    if (a == null) { Text("الحساب غير موجود"); return }
    val m = data.book.subs[name] ?: B.Meta()
    val local = a.source == B.Source.SECRET
    var fullName by rememberSaveable(name, m.fullName) { mutableStateOf(m.fullName) }
    var phone by rememberSaveable(name, m.phone) { mutableStateOf(m.phone) }
    var notes by rememberSaveable(name, m.notes) { mutableStateOf(m.notes) }
    var password by remember(name) { mutableStateOf("") }
    var days by rememberSaveable(name) { mutableStateOf(data.book.planDays[a.profile]?.toString() ?: "30") }
    // المفتاح يشمل المدة المحفوظة: بعد التجديد لا تبقى الحقول على التاريخ القديم
    var start by rememberSaveable(name, m.start) { mutableStateOf(date(m.start ?: today())) }
    var end by rememberSaveable(name, m.end) { mutableStateOf(date(m.end ?: (today() + 30))) }
    var confirm by remember { mutableStateOf<Pair<String, Op>?>(null) }
    val sessions = data.sessions.filter { it.name == name }
    // حساب يملكه اشتراك: المدة والباقة والحذف من الاشتراك، حتى لا يتجدد بلا فاتورة
    val linked = if (state.subscriptions == null) null else vm.linked(name)
    val manual = state.subscriptions != null && linked == null

    val status = data.status(a)
    val expiry = linked?.expiresAt?.take(10)?.ifBlank { null }
        ?: if (local) m.end?.let { date(it) } else a.umDaysLeft?.let { "بعد $it يوماً" }
    Lines {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    BbPill(statusLabel(status), statusTone(status))
                }
                Text("اسم المشترك: ${m.fullName.ifBlank { "—" }}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("حالة الاتصال: ${if (sessions.isEmpty()) "غير متصل" else "متصل"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BbValueTile("الباقة", data.downSpeed(a) ?: a.profile.ifBlank { null }, Modifier.weight(1f))
                    BbValueTile("الانتهاء", expiry, Modifier.weight(1f))
                }
                HorizontalDivider()
                DetailTab.values().toList().chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { t -> BbActionTile(t.label, t.icon, Modifier.weight(1f), selected = t == tab) { onTab(t) } }
                    }
                }
            }
        }
        when (tab) {
            DetailTab.DATA -> {
                item { BbSectionTitle("ملخص بيانات المشترك") }
                item {
                    BbPanel {
                        BbInfoRow("اسم المستخدم", a.name)
                        BbInfoRow("اسم المشترك", m.fullName)
                        BbInfoRow("الهاتف", m.phone)
                        BbInfoRow("الباقة الحالية", a.profile)
                        BbInfoRow("تاريخ التفعيل", if (local) m.start?.let { date(it) }.orEmpty() else "")
                        BbInfoRow("تاريخ الانتهاء", expiry.orEmpty())
                        BbInfoRow("حالة الحساب", if (a.disabled) "معطّل" else "مفعّل")
                        BbInfoRow("المصدر", a.source.label + if (a.duplicate) " (الاسم مكرر في UM؛ الأولوية للمحلي)" else "")
                    }
                }
                item { BbSectionTitle("تعديل البيانات") }
                item {
                    BbField("اسم المشترك", fullName) { fullName = it }
                    BbField("الهاتف", phone) { phone = it }
                    BbField("ملاحظات إدارية", notes) { notes = it }
                    BbField("كلمة مرور جديدة (اختياري)", password, secret = true) { password = it }
                    MgtikButton(text = "حفظ البيانات", enabled = !state.busy, onClick = { vm.run(Op.Edit(name, password, fullName, phone, notes)) { password = "" } })
                }
            }
            DetailTab.SUBSCRIPTION -> {
                item {
                    if (linked != null) {
                        Info("الاشتراك: ${linked.profileName} · ${stringResource(subscriptionStatusRes(linked.status))}",
                            "ينتهي ${linked.expiresAt.take(10)} · المتبقي عليه ${formatMoney((linked.totalInvoicedMinor - linked.totalPaidMinor).coerceAtLeast(0))}")
                        Row {
                            MgtikButton(text = "تجديد الاشتراك", enabled = !state.busy, onClick = { confirm = "تجديد الاشتراك بمدته وسعره؟ تصدر فاتورة جديدة." to Op.Renew(name, 0) })
                            MgtikButton(text = "الفواتير والدفعات", onClick = { openSubscription(linked.id) }, style = MgtikButtonStyle.Text)
                        }
                    } else if (state.subscriptions != null) {
                        MgtikButton(text = "إنشاء اشتراك بفاتورة لهذا الحساب", onClick = { sell(name, !local, m.fullName, m.phone) }, style = MgtikButtonStyle.Secondary)
                    } else Text("جارٍ قراءة الاشتراكات…")
                }
                if (local) item {
                    Info("مدة الحساب", if (m.end == null) "بلا تاريخ انتهاء" else "من ${date(m.start)} إلى ${date(m.end)} (يُقطع ببداية يوم الانتهاء)")
                }
                if (manual && !local) item {
                    MgtikButton(text = "تجديد الاشتراك", enabled = !state.busy && a.profile.isNotBlank(), onClick = { confirm = "تجديد باقة ${a.profile}؟" to Op.Renew(name, 0) })
                }
                if (manual && local) item {
                    BbField("مدة التجديد (يوم)", days) { days = it }
                    MgtikButton(text = "تجديد الاشتراك", enabled = !state.busy && B.validDays(days.toLongOrNull()), onClick = { confirm = "تجديد $days يوماً؟" to Op.Renew(name, days.toLong()) })
                    BbField("البداية YYYY-MM-DD", start) { start = it }
                    BbField("النهاية YYYY-MM-DD", end) { end = it }
                    val s = runCatching { LocalDate.parse(start).toEpochDay() }.getOrNull()
                    val e = runCatching { LocalDate.parse(end).toEpochDay() }.getOrNull()
                    MgtikButton(text = "حفظ التاريخين", style = MgtikButtonStyle.Secondary, enabled = !state.busy && s != null && e != null && e > s, onClick = {
                        val past = if (e!! <= today()) "\nالتاريخ منتهٍ: سيُعطَّل الحساب ويُفصل الآن." else ""
                        confirm = "ضبط المدة حتى $end؟$past" to Op.Dates(name, s!!, e)
                    })
                }
                if (manual) item {
                    Pick(if (local) "تغيير الباقة (ترقية/تخفيض)" else "تفعيل باقة UM",
                        if (local) data.profiles.mapNotNull { it["name"] } else data.umPackages.map { it.name }, "") {
                        confirm = (if (local) "تطبيق الباقة $it؟ تُفصل الجلسة ليتصل بالسرعة الجديدة." else "تفعيل باقة $it؟") to Op.ChangeProfile(name, it)
                    }
                }
            }
            DetailTab.CONNECTION -> item {
                BbPanel {
                    if (sessions.isEmpty()) {
                        BbInfoRow("الحالة", "غير متصل")
                        BbInfoRow("آخر IP", m.lastIp)
                        BbInfoRow("آخر MAC", m.lastMac)
                        BbInfoRow("آخر خروج", a.lastLoggedOut)
                    } else sessions.forEach {
                        BbInfoRow("IP", it.ip)
                        BbInfoRow("MAC", it.mac)
                        BbInfoRow("مدة الاتصال", it.uptime)
                    }
                }
            }
            DetailTab.USAGE -> {
                item {
                    if (local) Info("الاستهلاك المرصود بالتطبيق", "تنزيل ${size(m.totalDown)} · رفع ${size(m.totalUp)}")
                    else Info("الاستهلاك من User Manager", "تنزيل ${size(a.umDown)} · رفع ${size(a.umUp)}")
                }
                data.traffic[name]?.let { t ->
                    item {
                        Info("الجلسة الحالية", "تنزيل ${size(t.down)} · رفع ${size(t.up)}\nالسرعة: تنزيل ${speed(t.downRate)} · رفع ${speed(t.upRate)}")
                    }
                }
            }
            DetailTab.HISTORY -> {
                val history = data.umSessions[name.lowercase()].orEmpty().takeLast(50).reversed()
                val events = data.book.events.filter { it.user == name }
                if (history.isEmpty() && events.isEmpty()) item { Empty("لا سجل لهذا الحساب بعد") }
                if (history.isNotEmpty()) {
                    item { BbSectionTitle("جلسات User Manager") }
                    items(history) { r ->
                        Info("${r.startedRaw.orEmpty()} ← ${r.endedRaw.orEmpty()}",
                            "${r.address} · ${r.macAddress} · تنزيل ${size(r.downloadBytes)} · رفع ${size(r.uploadBytes)}")
                    }
                }
                listOf("renew" to "سجل التجديدات", "profile" to "سجل تغيير الباقات", "session" to "الفصل وإعادة الاتصال",
                    "change" to "التعليق والتفعيل", "account" to "سجل الحساب").forEach { (type, title) ->
                    val list = events.filter { it.type == type }.take(30)
                    if (list.isNotEmpty()) {
                        item { BbSectionTitle(title) }
                        items(list) { Info(it.text, it.time) }
                    }
                }
            }
            DetailTab.ACTIONS -> item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MgtikButton(text = if (a.disabled) "إعادة التفعيل" else "إيقاف الاشتراك", modifier = Modifier.fillMaxWidth(), enabled = !state.busy, style = MgtikButtonStyle.Secondary, onClick = { confirm = (if (a.disabled) "إعادة التفعيل؟" else "تعليق الاشتراك؟ يُعطَّل الحساب ويُفصل فوراً، ولا يعيده التجديد وحده.") to Op.Enable(name, a.disabled) })
                    MgtikButton(text = "فصل الجلسة", modifier = Modifier.fillMaxWidth(), enabled = !state.busy && sessions.isNotEmpty(), style = MgtikButtonStyle.Danger, onClick = { confirm = "فصل الاتصال؟" to Op.Disconnect(name) })
                    if (manual) MgtikButton(text = "حذف الحساب", enabled = !state.busy, style = MgtikButtonStyle.Danger, onClick = { confirm = "حذف $name من الراوتر؟ تبقى بياناته في الأرشيف، ولا تُستعاد كلمة المرور." to Op.Delete(name) })
                    else if (linked != null) Text("الحساب مرتبط باشتراك؛ حذفه يتم من الاشتراك.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    confirm?.let { (text, op) -> Confirm(text, { vm.run(op) { if (op is Op.Delete) closed() } }) { confirm = null } }
}

@Composable
private fun Profiles(data: BroadbandData, busy: Boolean, vm: BroadbandViewModel, openUm: () -> Unit) {
    var editing by remember { mutableStateOf<RouterRow?>(null) }
    var delete by remember { mutableStateOf<String?>(null) }
    var pool by rememberSaveable { mutableStateOf("") }
    var ranges by rememberSaveable { mutableStateOf("") }
    Lines {
        item { MgtikButton(text = "بروفايل PPP جديد", onClick = { editing = emptyMap() }) }
        if (data.umAvailable) {
            item { MgtikButton(text = "إدارة باقات User Manager", onClick = openUm, style = MgtikButtonStyle.Secondary) }
            items(data.umPackages) { p ->
                val count = data.accounts.count { it.source == B.Source.USER_MANAGER && it.profile == p.name }
                PackageCard(p.name, "User Manager", kbps(p.txKbps), "رفع ${kbps(p.rxKbps)}",
                    p.validitySeconds?.let { "${it / 86_400} يوماً" }, count,
                    listOf("الأجهزة المتزامنة" to if (p.sharedUnlimited) "بلا حد" else p.sharedUsers.toString(),
                        "الحصة" to (p.transferBytes?.takeIf { it > 0 }?.let(::size) ?: "—")))
            }
        }
        items(data.profiles) { p ->
            val n = p["name"].orEmpty()
            val (up, down) = B.speeds(p["rate-limit"].orEmpty())
            val count = data.accounts.count { it.source == B.Source.SECRET && it.profile == n }
            PackageCard(n, "PPP", down.ifBlank { null }?.let(::rate) ?: "غير محددة",
                "رفع ${up.ifBlank { null }?.let(::rate) ?: "غير محدد"}",
                data.book.planDays[n]?.let { "$it يوماً" }, count,
                listOf("IP Pool" to p["remote-address"].orEmpty()), edit = { editing = p }) {
                if (n !in B.PROTECTED_PROFILES) MgtikButton(text = "حذف", style = MgtikButtonStyle.Danger, enabled = !busy, onClick = { delete = n })
            }
        }
        item {
            Text("IP Pools: " + data.pools.joinToString { "${it["name"]} (${it["ranges"]})" }, style = MaterialTheme.typography.bodySmall)
            BbField("اسم Pool جديد", pool) { pool = it }
            BbField("العناوين مثل 10.10.0.10-10.10.0.200", ranges) { ranges = it }
            MgtikButton(text = "إضافة Pool", style = MgtikButtonStyle.Secondary, enabled = !busy && pool.isNotBlank() && ranges.isNotBlank(), onClick = { vm.run(Op.AddPool(pool.trim(), ranges)) })
        }
    }
    editing?.let { p -> ProfileDialog(p, data, busy, { op -> vm.run(op) { editing = null } }) { editing = null } }
    delete?.let { n -> Confirm("حذف البروفايل $n؟", { vm.run(Op.DeleteProfile(n)) }) { delete = null } }
}

@Composable
private fun PackageCard(name: String, source: String, down: String, up: String, duration: String?, subscribers: Int,
                        extra: List<Pair<String, String>>, edit: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    BbPanel(edit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            BbPill(source, BbTone.NEUTRAL)
        }
        Text(down, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("سرعة التنزيل · $up", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        BbInfoRow("مدة الاشتراك", duration.orEmpty())
        BbInfoRow("السعر", "يُحدد عند إنشاء الاشتراك")
        extra.forEach { (label, value) -> BbInfoRow(label, value) }
        BbInfoRow("المشتركون", subscribers.toString())
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (edit != null) MgtikButton(text = "تعديل", onClick = edit, style = MgtikButtonStyle.Text)
            actions()
        }
    }
}

@Composable
private fun ProfileDialog(p: RouterRow, data: BroadbandData, busy: Boolean, save: (Op) -> Unit, cancel: () -> Unit) {
    val id = p[".id"]
    val rate = B.speeds(p["rate-limit"].orEmpty())
    var name by remember { mutableStateOf(p["name"].orEmpty()) }
    var up by remember { mutableStateOf(rate.first) }
    var down by remember { mutableStateOf(rate.second) }
    var local by remember { mutableStateOf(p["local-address"].orEmpty()) }
    var remote by remember { mutableStateOf(p["remote-address"].orEmpty()) }
    var dns by remember { mutableStateOf(p["dns-server"].orEmpty()) }
    var onlyOne by remember { mutableStateOf(p["only-one"] == "yes") }
    var days by remember { mutableStateOf(data.book.planDays[p["name"]]?.toString().orEmpty()) }
    MgtikAlertDialog(
        onDismissRequest = cancel,
        title = { Text(if (id == null) "بروفايل جديد" else "تعديل ${p["name"]}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (id == null) BbField("الاسم", name) { name = it }
                BbField("سرعة التنزيل (مثل 20M)", down) { down = it }
                BbField("سرعة الرفع (مثل 5M)", up) { up = it }
                BbField("مدة الاشتراك بالأيام", days) { days = it }
                BbField("العنوان المحلي", local) { local = it }
                BbField("IP Pool أو عنوان المشترك", remote) { remote = it }
                BbField("DNS", dns) { dns = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(onlyOne, { onlyOne = it }); Text("اتصال واحد فقط (only-one)")
                }
                Text("تعديل السرعة يسري على الاتصال التالي. المدة تُحفظ في التطبيق.", style = MaterialTheme.typography.bodySmall)
                B.profileError(name.trim(), up.trim(), down.trim(), if (days.isBlank()) 0 else days.toIntOrNull())
                    ?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            val invalid = B.profileError(name.trim(), up.trim(), down.trim(), if (days.isBlank()) 0 else days.toIntOrNull())
            MgtikButton(text = "حفظ", enabled = !busy && invalid == null, onClick = { save(Op.SaveProfile(name.trim(), id, up.trim(), down.trim(), local, remote, onlyOne, dns, days.toIntOrNull() ?: 0)) })
        },
        dismissButton = { MgtikButton(text = "إلغاء", onClick = cancel, style = MgtikButtonStyle.Text) }
    )
}

@Composable
private fun Sessions(data: BroadbandData, busy: Boolean, vm: BroadbandViewModel, open: (String, DetailTab) -> Unit) {
    var confirm by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = data.sessions.filter { s -> query.isBlank() || listOf(s.name, s.ip, s.mac).any { it.contains(query.trim(), true) } }
    val accounts = data.accounts.map { it.name }.toSet()
    Lines {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BbValueTile("الجلسات النشطة", data.sessions.size.toString(), Modifier.weight(1f))
                BbValueTile("المشتركون المتصلون", data.sessions.map { it.name }.distinct().size.toString(), Modifier.weight(1f))
            }
        }
        item { BbField("بحث بالاسم أو IP أو MAC", query) { query = it } }
        item { BbSectionTitle("تفاصيل الجلسات") }
        item { Text("تتحدث كل 10 ثوانٍ", style = MaterialTheme.typography.bodySmall) }
        if (data.externalSessions > 0) item { Empty("${data.externalSessions} جلسة RADIUS لحسابات لا يديرها المركز غير معروضة.") }
        if (shown.isEmpty()) item { Empty(if (data.sessions.isEmpty()) "لا أحد متصل الآن" else "لا نتائج") }
        items(shown, key = { it.id }) { s ->
            val t = data.traffic[s.name]
            BbPanel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    BbPill("متصل", BbTone.SUCCESS)
                }
                BbInfoRow("IP", s.ip)
                BbInfoRow("MAC", s.mac)
                BbInfoRow("مدة الاتصال", s.uptime)
                if (t != null) {
                    BbInfoRow("التنزيل", "${size(t.down)} (${speed(t.downRate)})")
                    BbInfoRow("الرفع", "${size(t.up)} (${speed(t.upRate)})")
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    MgtikButton(text = "فصل الجلسة", enabled = !busy, onClick = { confirm = s.name }, style = MgtikButtonStyle.Danger)
                    if (s.name in accounts) {
                        MgtikButton(text = "ملف المشترك", onClick = { open(s.name, DetailTab.DATA) }, style = MgtikButtonStyle.Text)
                        MgtikButton(text = "سجل الاتصال", onClick = { open(s.name, DetailTab.HISTORY) }, style = MgtikButtonStyle.Text)
                    }
                }
            }
        }
    }
    confirm?.let { n -> Confirm("فصل $n؟ يعيد الاتصال تلقائياً إن كان حسابه مفعّلاً.", { vm.run(Op.Disconnect(n)) }) { confirm = null } }
}

@Composable
private fun Renewals(data: BroadbandData, state: BroadbandState, vm: BroadbandViewModel, open: (String) -> Unit,
                     list: (ListFilter) -> Unit, start: (SubscriptionTask) -> Unit) {
    val busy = state.busy
    val statuses = data.accounts.map { data.status(it) }
    val due = data.accounts.filter { data.status(it) in listOf(B.Status.EXPIRING, B.Status.EXPIRED) }
        .sortedBy { data.book.subs[it.name]?.end }
    Lines {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BbValueTile("اشتراكات فعالة", statuses.count { it == B.Status.ACTIVE || it == B.Status.EXPIRING }.toString(), Modifier.weight(1f)) { list(ListFilter.ALL) }
                    BbValueTile("قريبة الانتهاء", statuses.count { it == B.Status.EXPIRING }.toString(), Modifier.weight(1f)) { list(ListFilter.EXPIRING) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BbValueTile("اشتراكات منتهية", statuses.count { it == B.Status.EXPIRED }.toString(), Modifier.weight(1f)) { list(ListFilter.EXPIRED) }
                    BbValueTile("تحتاج مراجعة", problems(data, state, vm).size.toString(), Modifier.weight(1f)) { list(ListFilter.PROBLEMS) }
                }
            }
        }
        item { BbSectionTitle("عمليات الاشتراك") }
        items(SubscriptionTask.values().toList()) { t -> BbNavRow(t.title, t.note, t.icon) { start(t) } }
        item { ExpiryCard(data, busy, vm) }
        if (data.conflicts.isNotEmpty()) item { Text("تعارضات تحتاج قرارك", style = MaterialTheme.typography.titleSmall) }
        items(data.conflicts) { c -> ConflictRow(c, busy, vm) }
        item { Text("منتهية أو تنتهي خلال ${B.EXPIRING_DAYS} أيام: ${due.size}. اضغط على المشترك لتجديده.") }
        if (due.isEmpty()) item { Empty("لا تجديدات مستحقة") }
        items(due) { a ->
            val m = data.book.subs[a.name]
            val until = if (a.source == B.Source.USER_MANAGER) a.umDaysLeft?.let { "باقٍ $it يوماً" } ?: "حسب User Manager"
                else "ينتهي ${date(m?.end)}"
            Info("${m?.fullName?.ifBlank { null } ?: a.name} — ${data.status(a).label}",
                "${a.name} · ${a.profile} · $until${m?.phone?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}") { open(a.name) }
        }
        item { Text("سجل التجديدات", style = MaterialTheme.typography.titleSmall) }
        items(data.book.events.filter { it.type == "renew" }.take(200)) { Info("${it.user}: ${it.text}", it.time.replace('T', ' ')) }
    }
}

@Composable
private fun Bar(label: String, value: Long, max: Long, shown: String) {
    Column {
        Text("$label · $shown", style = MaterialTheme.typography.bodySmall)
        Box(Modifier.fillMaxWidth(if (max > 0) (value.toFloat() / max).coerceIn(0f, 1f) else 0f)
            .height(8.dp).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun Stats(data: BroadbandData, open: (String) -> Unit) {
    var period by rememberSaveable { mutableStateOf(1) }
    fun used(a: B.Account) = if (a.source == B.Source.USER_MANAGER) a.umUp + a.umDown
        else data.book.subs[a.name]?.let { it.totalUp + it.totalDown } ?: 0L
    val from = today() - period + 1
    val window = data.book.daily.filterKeys { it >= from }
    val days = (13 downTo 0).map { today() - it }
    val maxBytes = days.maxOf { d -> data.book.daily[d]?.let { it.up + it.down } ?: 0L }
    val maxPeak = days.maxOf { data.book.daily[it]?.peakOnline ?: 0 }
    val top = data.accounts.sortedByDescending(::used).take(10).filter { used(it) > 0 }
    val byProfile = data.accounts.groupingBy { it.profile.ifBlank { "بلا باقة" } }.eachCount().entries.sortedByDescending { it.value }
    Lines {
        item { Text("الأرقام مما رصده التطبيق أثناء فتحه فقط، وليست قياساً متواصلاً.", style = MaterialTheme.typography.bodySmall) }
        item {
            val statuses = data.accounts.map { data.status(it) }
            Info("المشتركون ${data.accounts.size} · المتصلون ${data.sessions.map { it.name }.distinct().size}",
                B.Status.values().joinToString(" · ") { s -> "${s.label} ${statuses.count { it == s }}" })
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1 to "اليوم", 7 to "آخر 7 أيام", 30 to "آخر 30 يوماً").forEach { (n, t) ->
                    MgtikFilterChip(selected = period == n, onClick = { period = n }, label = t)
                }
            }
            Info("تنزيل ${size(window.values.sumOf { it.down })} · رفع ${size(window.values.sumOf { it.up })}",
                "ذروة المتصلين ${window.values.maxOfOrNull { it.peakOnline } ?: 0}")
        }
        item { Text("الاستهلاك — 14 يوماً", style = MaterialTheme.typography.titleSmall) }
        items(days) { d ->
            val v = data.book.daily[d]?.let { it.up + it.down } ?: 0L
            Bar(date(d), v, maxBytes, size(v))
        }
        item { Text("ذروة المتصلين — 14 يوماً", style = MaterialTheme.typography.titleSmall) }
        items(days) { d ->
            val v = data.book.daily[d]?.peakOnline ?: 0
            Bar(date(d), v.toLong(), maxPeak.toLong(), v.toString())
        }
        item { Text("الأكثر استهلاكاً (الإجمالي المسجل، لا الفترة المختارة)", style = MaterialTheme.typography.titleSmall) }
        if (top.isEmpty()) item { Empty("لا استهلاك مرصوداً بعد") }
        items(top) { Info(it.name, size(used(it))) { open(it.name) } }
        item { Text("التوزيع حسب البروفايل", style = MaterialTheme.typography.titleSmall) }
        items(byProfile) { Bar(it.key, it.value.toLong(), data.accounts.size.toLong(), it.value.toString()) }
    }
}