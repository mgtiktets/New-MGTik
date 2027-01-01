package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ListItem
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.ui.screens.modules.CenterPanel
import ps.mgtik.hotspot.ui.screens.modules.CenterStat
import ps.mgtik.hotspot.ui.screens.modules.CenterBadge
import ps.mgtik.hotspot.ui.screens.modules.CenterRow
import androidx.compose.material3.Surface
import androidx.compose.material3.ExperimentalMaterial3Api
import ps.mgtik.hotspot.domain.tethering.*
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.navigation.AccessHandoff
import ps.mgtik.hotspot.ui.viewmodel.TetheringViewModel
import ps.mgtik.hotspot.data.tethering.LiveUser
import ps.mgtik.hotspot.data.tethering.RouterRules
import ps.mgtik.hotspot.data.tethering.TetheringRepository
import ps.mgtik.hotspot.ui.viewmodel.TetherRouterState
import androidx.compose.material3.LinearProgressIndicator
import java.util.TimeZone
import java.util.UUID

private const val DAY_MS = 86_400_000L

/** أقسام المركز بترتيب التكليف. */
private enum class TetherSection(val title: Int, val description: Int, val icon: ImageVector) {
    OVERVIEW(R.string.teth_s_overview, R.string.teth_s_overview_d, Icons.Default.Insights),
    POLICIES(R.string.teth_s_policies, R.string.teth_s_policies_d, Icons.Default.VerifiedUser),
    USERS(R.string.teth_s_users, R.string.teth_s_users_d, Icons.Default.Group),
    PROFILES(R.string.teth_s_profiles, R.string.teth_s_profiles_d, Icons.Default.Layers),
    EXCEPTIONS(R.string.teth_s_exceptions, R.string.teth_s_exceptions_d, Icons.Default.HowToReg),
    ALERTS(R.string.teth_s_alerts, R.string.teth_s_alerts_d, Icons.Default.Notifications),
    LOG(R.string.teth_log, R.string.teth_s_log_d, Icons.Default.History),
    SETTINGS(R.string.teth_s_settings, R.string.teth_s_settings_d, Icons.Default.Settings);

    /** السياسات التي يعرضها القسم؛ null = القسم ليس قائمة سياسات. */
    fun filter(): ((TetherPolicy) -> Boolean)? = when (this) {
        POLICIES -> { _ -> true }
        USERS -> { p -> p.target.level == ScopeLevel.USER || p.target.level == ScopeLevel.USER_GROUP }
        PROFILES -> { p -> p.target.level == ScopeLevel.PROFILE || p.target.level == ScopeLevel.PROFILE_GROUP }
        EXCEPTIONS -> { p -> p.action == TetherAction.EXCLUDE }
        else -> null
    }
}

/** S52 - سياسات مشاركة الإنترنت. التطبيق يولّد سكربت الراوتر، والتنفيذ كله على الراوتر. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S52_AntiTetheringScreen(onBack: () -> Unit, onOpenDevice: () -> Unit, viewModel: TetheringViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsState()
    val policies by viewModel.policies.collectAsState()
    val log by viewModel.log.collectAsState()
    val openUser = remember { AccessHandoff.takeUser() }
    var section by rememberSaveable { mutableStateOf<TetherSection?>(if (openUser == null) null else TetherSection.USERS) }
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TetherPolicy?>(null) }
    var deleting by remember { mutableStateOf<TetherPolicy?>(null) }
    val router by viewModel.state.collectAsState()
    val alerts by viewModel.alerts.collectAsState()
    var query by rememberSaveable { mutableStateOf(openUser.orEmpty()) }
    var sourceFilter by remember { mutableStateOf<AccountSource?>(null) }
    var actionFilter by remember { mutableStateOf<TetherAction?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deciding by remember { mutableStateOf<List<UserRef>?>(null) }
    var disconnecting by remember { mutableStateOf<List<LiveUser>?>(null) }
    var history by remember { mutableStateOf<UserRef?>(null) }
    val suspects = router.live?.count {
        PolicyResolver.resolve(TetherSubject(it.user, it.profile), policies, settings, System.currentTimeMillis()).detects &&
            SuspicionScorer.score(it.evidence).level >= SuspicionLevel.MEDIUM
    }
    val openAlerts = if (router.live == null) null else alerts.count { !it.handled }
    val now = System.currentTimeMillis()
    val current = section
    val shareReason = stringResource(R.string.dac_share_reason)
    BackHandler(enabled = current != null) { section = null }

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(current?.title ?: R.string.teth_title)) },
            navigationIcon = {
                MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.teth_back), onClick = { if (current == null) onBack() else section = null })
            },
            actions = {
                if (current == null) MgtikIconButton(icon = Icons.Default.Settings, contentDescription = stringResource(R.string.teth_s_settings), onClick = { section = TetherSection.SETTINGS })
            }
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (router.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            router.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            if (current != TetherSection.SETTINGS && current != TetherSection.LOG) item {
                TextButton(onClick = { viewModel.scan() }, enabled = !router.busy) { Text(stringResource(R.string.teth_scan)) }
            }
            val idle = run {
                    // مثبتة لكن لا أحد من المفحوصين في قائمة المراقبة = السكربت لا يعمل على هذا الإصدار
                    router.status?.rules == RouterRules.IN_SYNC && router.live.orEmpty().let { live ->
                        val inspected = live.filter {
                            PolicyResolver.resolve(TetherSubject(it.user, it.profile), policies, settings, now).detects
                        }
                        inspected.isNotEmpty() && inspected.all { it.evidence.decrementedTtl == null }
                    }
            }
            if (current == null) {
                val needsAction = !settings.enabled || idle ||
                    router.status?.rules.let { it == RouterRules.ABSENT || it == RouterRules.OUT_OF_SYNC }
                item {
                    Surface(onClick = { section = TetherSection.OVERVIEW }, modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.shc_protection), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                CenterBadge(stringResource(if (settings.enabled) R.string.shc_protection_on else R.string.shc_protection_off), settings.enabled)
                            }
                            Text(stringResource(R.string.shc_watch), style = MaterialTheme.typography.headlineMedium)
                            Text(stringResource(R.string.shc_watch_d))
                        }
                    }
                }
                if (needsAction) item { ProtectionStatus(settings, router, idle, onStart = { viewModel.publish() }) }
                item {
                    val exceptions = policies.count { it.enabled && !it.isExpired(now) && it.action == TetherAction.EXCLUDE }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Counter(suspects?.toString() ?: "—", R.string.teth_c_suspects, Modifier.weight(1f))
                        Counter(exceptions.toString(), R.string.teth_c_excluded, Modifier.weight(1f))
                    }
                }
                item { Text(stringResource(R.string.shc_controls), style = MaterialTheme.typography.titleLarge) }
                items(TetherSection.entries.filter { it != TetherSection.OVERVIEW && it != TetherSection.SETTINGS }) { entry ->
                    CenterRow(entry.icon, stringResource(entry.title), stringResource(entry.description), false) { section = entry }
                }
            }
            when (current) {
                TetherSection.OVERVIEW -> {
                    item { ProtectionStatus(settings, router, idle, onStart = { viewModel.publish() }) }
                    item { HowItWorks() }
                    item { Summary(policies, settings, now, suspects, openAlerts) }
                    item { DecisionChecker(policies, settings) }
                }
                TetherSection.ALERTS -> {
                    item { Text(stringResource(R.string.teth_scan_note), style = MaterialTheme.typography.bodySmall) }
                    if (alerts.isEmpty()) item { Text(stringResource(R.string.teth_empty)) }
                    items(alerts, key = { it.id }) { a ->
                        AlertCard(a, onAction = { deciding = listOf(UserRef(AccountSource.valueOf(a.source), a.username)) },
                            onHandled = { viewModel.markHandled(a.id) },
                            onDevice = { AccessHandoff.openDevice(a.ip, shareReason); onOpenDevice() })
                    }
                }
                TetherSection.LOG -> {
                    if (log.isEmpty()) item { Text(stringResource(R.string.teth_empty)) }
                    items(log, key = { it.id }) { LogLine(it) }
                }
                TetherSection.SETTINGS -> item { SettingsPanel(policies, settings, router, viewModel) }
                TetherSection.USERS -> {
                    item {
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.teth_search)) }, singleLine = true)
                        Chips(listOf<AccountSource?>(null) + AccountSource.entries, sourceFilter, {
                            if (it == null) stringResource(R.string.teth_all) else sourceLabel(it)
                        }) { sourceFilter = it }
                        Chips(listOf<TetherAction?>(null) + TetherAction.entries, actionFilter, {
                            if (it == null) stringResource(R.string.teth_all) else actionLabel(it)
                        }) { actionFilter = it }
                    }
                    val rows = router.live.orEmpty().map {
                        it to PolicyResolver.resolve(TetherSubject(it.user, it.profile), policies, settings, now)
                    }.filter { (u, d) ->
                        (sourceFilter == null || u.user.source == sourceFilter) &&
                            (actionFilter == null || d.action == actionFilter) &&
                            (query.isBlank() || listOfNotNull(u.user.name, u.ip, u.profile).any { it.contains(query.trim(), ignoreCase = true) })
                    }
                    val chosen = rows.map { it.first }.filter { it.sessionId in selected }
                    if (chosen.isNotEmpty()) item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.teth_selected, chosen.size), Modifier.weight(1f))
                            TextButton(onClick = { deciding = chosen.map { it.user }.distinct() }) { Text(stringResource(R.string.teth_action)) }
                            TextButton(onClick = { disconnecting = chosen }) { Text(stringResource(R.string.teth_disconnect)) }
                        }
                    }
                    if (router.live != null && rows.isEmpty()) item { Text(stringResource(R.string.teth_empty)) }
                    items(rows, key = { "live-" + it.first.sessionId }) { (u, d) ->
                        LiveUserCard(u, d, u.sessionId in selected,
                            onSelect = { on -> selected = if (on) selected + u.sessionId else selected - u.sessionId },
                            onAction = { deciding = listOf(u.user) },
                            onDisconnect = { disconnecting = listOf(u) },
                            onHistory = { history = u.user },
                            onDevice = { AccessHandoff.openDevice(u.mac.ifBlank { u.ip }, shareReason); onOpenDevice() })
                    }
                    item { Text(stringResource(R.string.teth_user_policies), style = MaterialTheme.typography.titleMedium) }
                }
                else -> Unit
            }
            current?.filter()?.let { shows ->
                val visible = policies.filter(shows)
                item { Button(onClick = { creating = true }) { Text(stringResource(R.string.teth_add)) } }
                if (visible.isEmpty()) item { Text(stringResource(R.string.teth_empty)) }
                items(visible, key = { it.id }) { p ->
                    PolicyCard(p, now, onToggle = { viewModel.save(p.copy(enabled = it), isNew = false) },
                        onEdit = { editing = p }, onDelete = { deleting = p })
                }
            }
        }
    }

    if (creating || editing != null) {
        val close = { creating = false; editing = null }
        val level = if (current == TetherSection.PROFILES) ScopeLevel.PROFILE else ScopeLevel.USER
        val action = if (current == TetherSection.EXCEPTIONS) TetherAction.EXCLUDE else TetherAction.MONITOR
        PolicyDialog(editing, level, action, router.names, viewModel::loadNames, close) { viewModel.save(it, isNew = editing == null); close() }
    }
    deciding?.let { users ->
        DecideDialog(users, { deciding = null }) { action, days, note ->
            viewModel.decide(users, action, days, note)
            deciding = null
            selected = emptySet()
        }
    }
    disconnecting?.let { sessions ->
        ConfirmDialog(stringResource(R.string.teth_disconnect), sessions.joinToString("، ") { it.user.name }, { disconnecting = null }) {
            viewModel.disconnect(sessions)
            disconnecting = null
            selected = emptySet()
        }
    }
    history?.let { user ->
        val mine = log.filter { TetheringRepository.key(listOf(user)) in it.target }
        AlertDialog(
            onDismissRequest = { history = null },
            title = { Text(user.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (mine.isEmpty()) Text(stringResource(R.string.teth_empty))
                    mine.forEach { LogLine(it) }
                }
            },
            confirmButton = { TextButton(onClick = { history = null }) { Text(stringResource(R.string.teth_back)) } }
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.teth_delete)) },
            text = { Text(p.name) },
            confirmButton = { TextButton(onClick = { viewModel.delete(p); deleting = null }) { Text(stringResource(R.string.teth_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.teth_cancel)) } }
        )
    }
}

/** الأعداد التي لا مصدر لها بعد (الكشف والتنبيهات) تُعرض «—» لا صفراً. */
@Composable
private fun Summary(policies: List<TetherPolicy>, settings: TetherSettings, now: Long, suspects: Int?, openAlerts: Int?) {
    val live = policies.filter { it.enabled && !it.isExpired(now) }
    val excluded = live.filter { it.action == TetherAction.EXCLUDE }.flatMap {
        when (val t = it.target) {
            is PolicyTarget.User -> listOf(t.user)
            is PolicyTarget.UserGroup -> t.users
            else -> emptyList()
        }
    }.distinct().size
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Counter(suspects?.toString() ?: "—", R.string.teth_c_suspects, Modifier.weight(1f))
            Counter(openAlerts?.toString() ?: "—", R.string.teth_c_alerts, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Counter(excluded.toString(), R.string.teth_c_excluded, Modifier.weight(1f))
            Counter(live.count { it.target.level != ScopeLevel.GLOBAL }.toString(), R.string.teth_c_custom, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Counter(value: String, label: Int, modifier: Modifier) {
    CenterPanel(modifier) {
        CenterStat(value, stringResource(label))
    }
}

/** أول ما يحتاجه المشغل: هل الحماية تعمل على الراوتر الآن؟ */
@Composable
private fun ProtectionStatus(settings: TetherSettings, router: TetherRouterState, idle: Boolean, onStart: () -> Unit) {
    val rules = router.status?.rules
    var confirm by remember { mutableStateOf(false) }
    CenterCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(when {
                    !settings.enabled -> R.string.teth_st_off
                    rules == RouterRules.IN_SYNC -> R.string.teth_st_on
                    rules == RouterRules.OUT_OF_SYNC -> R.string.teth_st_stale
                    rules == RouterRules.ABSENT -> R.string.teth_st_absent
                    else -> R.string.teth_r_unknown
                }),
                style = MaterialTheme.typography.titleMedium,
                color = if (settings.enabled && rules == RouterRules.IN_SYNC) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            if (settings.enabled && (rules == RouterRules.ABSENT || rules == RouterRules.OUT_OF_SYNC)) {
                Button(onClick = { confirm = true }, enabled = !router.busy) { Text(stringResource(R.string.teth_publish)) }
            }
            if (idle) Text(stringResource(R.string.teth_idle), color = MaterialTheme.colorScheme.error)
            router.status?.takeIf { it.rules != RouterRules.ABSENT }?.let { s ->
                Text(stringResource(R.string.teth_proof, s.seenPackets, s.droppedPackets, s.limitedPackets), style = MaterialTheme.typography.bodySmall)
            }
            val live = router.live.orEmpty()
            if (live.size >= 5 && live.count { it.evidence.decrementedTtl == true } * 2 > live.size) {
                Text(stringResource(R.string.teth_mass_warning), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirm) ConfirmDialog(stringResource(R.string.teth_publish), stringResource(R.string.teth_not_enforced), { confirm = false }) {
        onStart()
        confirm = false
    }
}

@Composable
private fun HowItWorks() {
    var open by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(onClick = { open = !open }) { Text(stringResource(R.string.teth_how)) }
        if (open) Text(stringResource(R.string.teth_how_text), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SettingsPanel(policies: List<TetherPolicy>, settings: TetherSettings, router: TetherRouterState, viewModel: TetheringViewModel) {
    val clipboard = LocalClipboardManager.current
    var confirm by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.teth_enabled), Modifier.weight(1f))
            Switch(settings.enabled, { viewModel.saveSettings(settings.copy(enabled = it)) })
        }
        Text(stringResource(R.string.teth_default))
        Chips(TetherAction.entries, settings.defaultAction, { actionLabel(it) }) { viewModel.saveSettings(settings.copy(defaultAction = it)) }
        Text(actionHelp(settings.defaultAction), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.teth_auto), Modifier.weight(1f))
            Switch(settings.autoBlock, { viewModel.saveSettings(settings.copy(autoBlock = it)) })
        }
        Text(stringResource(R.string.teth_auto_help), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.teth_hops))
        Chips(listOf(0, 1, 2), settings.hops, { it.toString() }) { viewModel.saveSettings(settings.copy(hops = it)) }
        Text(stringResource(R.string.teth_hops_help), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(when (router.status?.rules) {
            RouterRules.IN_SYNC -> R.string.teth_r_sync
            RouterRules.OUT_OF_SYNC -> R.string.teth_r_stale
            RouterRules.ABSENT -> R.string.teth_r_absent
            null -> R.string.teth_r_unknown
        }))
        if (router.status?.fastTrack == true) Text(stringResource(R.string.teth_fasttrack), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.teth_not_enforced), color = MaterialTheme.colorScheme.error)
        Button(onClick = { confirm = "publish" }, enabled = !router.busy) { Text(stringResource(R.string.teth_publish)) }
        TextButton(onClick = { confirm = "remove" }, enabled = !router.busy) { Text(stringResource(R.string.teth_unpublish)) }
        TextButton(onClick = {
            val script = RouterScriptCompiler.install(policies, settings, System.currentTimeMillis(), TimeZone.getDefault())
            clipboard.setText(AnnotatedString(script))
        }) { Text(stringResource(R.string.teth_copy_install)) }
        TextButton(onClick = { clipboard.setText(AnnotatedString(RouterScriptCompiler.uninstall)) }) {
            Text(stringResource(R.string.teth_copy_remove))
        }
    }
    confirm?.let { what ->
        val title = stringResource(if (what == "publish") R.string.teth_publish else R.string.teth_unpublish)
        ConfirmDialog(title, stringResource(R.string.teth_not_enforced), { confirm = null }) {
            if (what == "publish") viewModel.publish() else viewModel.unpublish()
            confirm = null
        }
    }
}

@Composable
private fun ConfirmDialog(title: String, text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(title) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.teth_cancel)) } }
    )
}

@Composable
private fun PolicyCard(p: TetherPolicy, now: Long, onToggle: (Boolean) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    CenterCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(p.enabled, onToggle)
            }
            Text(actionLabel(p.action) + " · " + levelLabel(p.target.level) + " · " + targetNames(p.target))
            if (p.isExpired(now)) Text(stringResource(R.string.teth_expired), color = MaterialTheme.colorScheme.error)
            if (p.note.isNotBlank()) Text(p.note, style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.teth_edit)) }
                TextButton(onClick = onDelete) { Text(stringResource(R.string.teth_delete)) }
            }
        }
    }
}

/** «ما السياسة الفعلية لهذا المشترك ولماذا؟» بإدخال يدوي إلى أن تُربط الجلسات. */
@Composable
private fun DecisionChecker(policies: List<TetherPolicy>, settings: TetherSettings) {
    var source by remember { mutableStateOf(AccountSource.HOTSPOT) }
    var user by remember { mutableStateOf("") }
    var profile by remember { mutableStateOf("") }
    CenterCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.teth_check), style = MaterialTheme.typography.titleMedium)
            Chips(AccountSource.entries, source, { sourceLabel(it) }) { source = it }
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.teth_user)) }, singleLine = true)
            OutlinedTextField(profile, { profile = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.teth_profile)) }, singleLine = true)
            if (user.isNotBlank()) {
                val d = PolicyResolver.resolve(
                    TetherSubject(UserRef(source, user.trim()), profile.trim().ifEmpty { null }),
                    policies, settings, System.currentTimeMillis()
                )
                if (d.featureDisabled) Text(stringResource(R.string.teth_disabled))
                else {
                    Text(actionLabel(d.action), style = MaterialTheme.typography.titleLarge)
                    val w = d.winner
                    Text(
                        if (w == null) stringResource(R.string.teth_why_default)
                        else stringResource(R.string.teth_why_policy, w.name, levelLabel(w.target.level))
                    )
                    if (d.overridden.isNotEmpty()) Text(stringResource(R.string.teth_overrode, d.overridden.joinToString { it.name }))
                    if (d.profileUnknown) Text(stringResource(R.string.teth_profile_unknown), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun PolicyDialog(initial: TetherPolicy?, newLevel: ScopeLevel, newAction: TetherAction, routerNames: List<String>,
    onLoadNames: (AccountSource, Boolean) -> Unit, onDismiss: () -> Unit, onSave: (TetherPolicy) -> Unit) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var action by remember { mutableStateOf(initial?.action ?: newAction) }
    var level by remember { mutableStateOf(initial?.target?.level ?: newLevel) }
    var source by remember { mutableStateOf(initial?.let { sourceOf(it.target) } ?: AccountSource.HOTSPOT) }
    var names by remember { mutableStateOf(initial?.let { namesOf(it.target).joinToString("\n") }.orEmpty()) }
    var order by remember { mutableStateOf((initial?.order ?: 0).toString()) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    // -1: أبقِ الانتهاء الحالي، 0: دائمة
    var days by remember { mutableStateOf(if (initial == null) 0 else -1) }
    var until by remember { mutableStateOf("") }
    var find by remember { mutableStateOf("") }
    // نهاية اليوم المكتوب؛ null = فارغ أو غير صالح
    val untilMs: Long? = runCatching {
        val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply { isLenient = false }
        format.parse("${until.trim()} 23:59")?.time
    }.getOrNull()?.takeIf { it > System.currentTimeMillis() }

    val autoName = actionLabel(action) + " · " + levelLabel(level)
    val list = names.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val target: PolicyTarget? = when (level) {
        ScopeLevel.GLOBAL -> PolicyTarget.Everyone
        ScopeLevel.SOURCE -> PolicyTarget.Source(source)
        ScopeLevel.PROFILE -> list.singleOrNull()?.let { PolicyTarget.Profile(ProfileRef(source, it)) }
        ScopeLevel.USER -> list.singleOrNull()?.let { PolicyTarget.User(UserRef(source, it)) }
        ScopeLevel.PROFILE_GROUP -> if (list.isEmpty()) null else PolicyTarget.ProfileGroup(list.map { ProfileRef(source, it) })
        ScopeLevel.USER_GROUP -> if (list.isEmpty()) null else PolicyTarget.UserGroup(list.map { UserRef(source, it) })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.teth_add else R.string.teth_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.teth_name)) }, singleLine = true)
                Chips(TetherAction.entries, action, { actionLabel(it) }) { action = it }
                Text(actionHelp(action), style = MaterialTheme.typography.bodySmall)
                Chips(ScopeLevel.entries, level, { levelLabel(it) }) { level = it }
                if (level != ScopeLevel.GLOBAL) Chips(AccountSource.entries, source, { sourceLabel(it) }) { source = it }
                if (level != ScopeLevel.GLOBAL && level != ScopeLevel.SOURCE) {
                    OutlinedTextField(names, { names = it }, label = { Text(stringResource(R.string.teth_names)) })
                    val profiles = level == ScopeLevel.PROFILE || level == ScopeLevel.PROFILE_GROUP
                    TextButton(onClick = { onLoadNames(source, profiles) }) { Text(stringResource(R.string.teth_pick)) }
                    if (routerNames.isNotEmpty()) {
                        OutlinedTextField(find, { find = it }, label = { Text(stringResource(R.string.teth_search)) }, singleLine = true)
                        routerNames.filter { it.contains(find.trim(), ignoreCase = true) }.take(8).forEach { n ->
                            TextButton(onClick = {
                                names = if (level == ScopeLevel.PROFILE || level == ScopeLevel.USER) n else (list + n).distinct().joinToString("\n")
                            }) { Text(n) }
                        }
                    }
                }
                if (target == null) Text(stringResource(if (level == ScopeLevel.USER || level == ScopeLevel.PROFILE) R.string.teth_need_one else R.string.teth_need_some), color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.teth_duration))
                val options = if (initial == null) listOf(0, 1, 7, 30) else listOf(-1, 0, 1, 7, 30)
                Chips(options, days, {
                    when (it) {
                        -1 -> stringResource(R.string.teth_keep)
                        0 -> stringResource(R.string.teth_permanent)
                        else -> stringResource(R.string.teth_days, it)
                    }
                }) { days = it }
                OutlinedTextField(until, { until = it }, label = { Text(stringResource(R.string.teth_until)) }, singleLine = true)
                OutlinedTextField(order, { order = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.teth_order)) }, singleLine = true)
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.teth_note)) })
            }
        },
        confirmButton = {
            TextButton(enabled = target != null && (until.isBlank() || untilMs != null), onClick = {
                val now = System.currentTimeMillis()
                onSave(TetherPolicy(
                    id = initial?.id ?: UUID.randomUUID().toString(),
                    name = name.trim().ifEmpty { list.firstOrNull() ?: autoName }, target = target!!, action = action,
                    order = order.toIntOrNull() ?: 0, enabled = initial?.enabled ?: true,
                    createdAtMs = initial?.createdAtMs ?: now,
                    expiresAtMs = untilMs ?: when (days) { -1 -> initial?.expiresAtMs; 0 -> null; else -> now + days * DAY_MS },
                    note = note.trim()
                ))
            }) { Text(stringResource(R.string.teth_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.teth_cancel)) } }
    )
}

@Composable
internal fun <T> Chips(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}

@Composable
internal fun actionHelp(a: TetherAction) = stringResource(when (a) {
    TetherAction.BLOCK -> R.string.teth_h_block
    TetherAction.ALLOW -> R.string.teth_h_allow
    TetherAction.EXCLUDE -> R.string.teth_h_exclude
    TetherAction.MONITOR -> R.string.teth_h_monitor
})

@Composable
internal fun actionLabel(a: TetherAction) = stringResource(when (a) {
    TetherAction.BLOCK -> R.string.teth_block
    TetherAction.ALLOW -> R.string.teth_allow
    TetherAction.EXCLUDE -> R.string.teth_exclude
    TetherAction.MONITOR -> R.string.teth_monitor
})

@Composable
internal fun levelLabel(l: ScopeLevel) = stringResource(when (l) {
    ScopeLevel.GLOBAL -> R.string.teth_level_global
    ScopeLevel.SOURCE -> R.string.teth_level_source
    ScopeLevel.PROFILE -> R.string.teth_level_profile
    ScopeLevel.PROFILE_GROUP -> R.string.teth_level_profiles
    ScopeLevel.USER -> R.string.teth_level_user
    ScopeLevel.USER_GROUP -> R.string.teth_level_users
})

@Composable
internal fun sourceLabel(s: AccountSource) = if (s == AccountSource.HOTSPOT) "Hotspot" else "User Manager"

private fun sourceOf(t: PolicyTarget): AccountSource? = when (t) {
    PolicyTarget.Everyone -> null
    is PolicyTarget.Source -> t.source
    is PolicyTarget.Profile -> t.profile.source
    is PolicyTarget.ProfileGroup -> t.profiles.firstOrNull()?.source
    is PolicyTarget.User -> t.user.source
    is PolicyTarget.UserGroup -> t.users.firstOrNull()?.source
}

private fun namesOf(t: PolicyTarget): List<String> = when (t) {
    PolicyTarget.Everyone, is PolicyTarget.Source -> emptyList()
    is PolicyTarget.Profile -> listOf(t.profile.name)
    is PolicyTarget.ProfileGroup -> t.profiles.map { it.name }
    is PolicyTarget.User -> listOf(t.user.name)
    is PolicyTarget.UserGroup -> t.users.map { it.name }
}

@Composable
private fun targetNames(t: PolicyTarget): String {
    val source = sourceOf(t)?.let { sourceLabel(it) }.orEmpty()
    return (listOf(source) + namesOf(t)).filter { it.isNotEmpty() }.joinToString("، ")
}
