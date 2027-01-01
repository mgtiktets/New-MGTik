package ps.mgtik.hotspot.ui.screens.ops

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LeadingIconTab
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.RouterStatus
import ps.mgtik.hotspot.ops.core.OpsLink
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.tasks.TaskLink
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.OpsLinkViewModel
import ps.mgtik.hotspot.ui.viewmodel.RouterStatusViewModel
import ps.mgtik.hotspot.ops.terminal.CommandTemplates
import ps.mgtik.hotspot.ops.terminal.TerminalSchedulesViewModel
import ps.mgtik.hotspot.ops.terminal.TerminalViewModel

/** أدوات التنفيذ المنقولة من مركز العمليات؛ كل شاشة أصلية مستخدمة مرة واحدة. */
@Composable
fun ExecutionToolsScreen(
    routerStatusViewModel: RouterStatusViewModel,
    onBack: () -> Unit,
    onOpenRouterLogs: (Long) -> Unit,
    onOpenTaskOwner: (TaskLink) -> Unit,
    initialTab: Int = 0,
    templateId: String? = null,
    correlationId: String? = null,
    linkVm: OpsLinkViewModel = hiltViewModel(),
    terminalVm: TerminalViewModel = hiltViewModel(),
    schedulesVm: TerminalSchedulesViewModel = hiltViewModel()
) {
    val status by routerStatusViewModel.status.collectAsState()
    val schedules by schedulesVm.schedules.collectAsState()
    var tabIndex by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var showSchedules by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(templateId, correlationId) {
        templateId?.let { id ->
            CommandTemplates.byId(id)?.let { terminalVm.insertTemplate(CommandTemplates.render(it, emptyMap())) }
            tabIndex = 2
        }
        correlationId?.let {
            terminalVm.openByCorrelation(it)
            tabIndex = 2
        }
    }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.drawer_item_execution_tools)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                }
            )
        }
    ) { padding ->
        if (showSchedules) TerminalSchedulesDialog(
            schedules = schedules,
            onToggle = schedulesVm::setEnabled,
            onDelete = schedulesVm::delete,
            onDismiss = { showSchedules = false }
        )
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = tabIndex, edgePadding = Dimens.SpaceSM) {
                val labels = listOf(R.string.ops_tab_jobs, R.string.lib_tab, R.string.ops_tab_terminal)
                val icons = listOf(Icons.Default.Schedule, Icons.Default.Code, Icons.Default.Terminal)
                labels.forEachIndexed { index, label ->
                    LeadingIconTab(
                        selected = tabIndex == index,
                        onClick = { tabIndex = index },
                        text = { Text(stringResource(label), maxLines = 1) },
                        icon = { Icon(icons[index], contentDescription = null) }
                    )
                }
            }
            when (tabIndex) {
                0 -> TasksTab(
                    onOpen = { link ->
                        when (link) {
                            TaskLink.TerminalSchedules -> showSchedules = true
                            TaskLink.Scripts -> tabIndex = 1
                            is TaskLink.RouterTerminal -> {
                                terminalVm.insertTemplate(link.command)
                                tabIndex = 2
                            }
                            else -> onOpenTaskOwner(link)
                        }
                    },
                    onOpenLog = { job ->
                        linkVm.open(OpsLink.Feed(OpsSeverity.DEBUG, OpsSource.APP, query = job.operation))
                    }
                )
                1 -> ScriptsTab()
                else -> TerminalTab(
                    onOpenRouterLogs = onOpenRouterLogs,
                    prompt = if (status.config.host.isBlank()) "[mgtik] >" else "[${status.config.username}@${status.config.host}] >",
                    viewModel = terminalVm,
                    schedulesVm = schedulesVm
                )
            }
        }
    }
}
