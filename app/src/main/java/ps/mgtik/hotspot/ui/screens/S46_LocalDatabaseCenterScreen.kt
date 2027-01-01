@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.screens.dbcenter.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.DbcMessage
import ps.mgtik.hotspot.ui.viewmodel.LocalDatabaseCenterViewModel

private enum class DbcTab(val label: Int) {
    OVERVIEW(R.string.dbc_tab_overview), CLEANUP(R.string.dbc_tab_cleanup), BACKUP(R.string.dbc_tab_backup),
    EXPORT(R.string.dbc_tab_export), MAINTAIN(R.string.dbc_tab_maintain), ACTIVITY(R.string.dbc_tab_activity)
}

/**
 * S46 - مركز قاعدة البيانات المحلية: مركز قيادة واحد (نظرة عامة ذكية + تنظيف + نسخ/استعادة + تصدير + صيانة + سجل نشاط).
 * التوصيات في «النظرة العامة» تنقل مباشرة إلى الإجراء المناسب (معاينة تنظيف، نسخة، فحص…) بدل أزرار منفصلة متناثرة.
 */
@Composable
fun S46_LocalDatabaseCenterScreen(onBack: () -> Unit, viewModel: LocalDatabaseCenterViewModel = hiltViewModel(key = "local_db_center"), initialTab: String? = null) {
    val s by viewModel.ui.collectAsState()
    val openBackup = remember { ps.mgtik.hotspot.ui.navigation.TaskTabHint.consumeLocalDbBackup() }
    var tab by rememberSaveable { mutableStateOf(DbcTab.entries.firstOrNull { it.name == initialTab } ?: if (openBackup) DbcTab.BACKUP else DbcTab.OVERVIEW) }
    val snack = remember { SnackbarHostState() }
    val busy = s.busy != null

    val msg = s.message
    if (msg != null) {
        val text = messageText(msg)
        LaunchedEffect(msg.id) { snack.showSnackbar(text); viewModel.consumeMessage() }
    }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.dbc_title)) },
                navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.dbc_back), onClick = onBack) },
                actions = { MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = stringResource(R.string.dbc_refresh), onClick = { viewModel.refresh() }, enabled = !busy && !s.loading) }
            )
        },
        snackbarHost = { SnackbarHost(snack) }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (busy || s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            s.busy?.let { b ->
                Text(
                    phaseText(b), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceXS)
                )
            }
            ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = Dimens.SpaceSM) {
                DbcTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(stringResource(t.label)) }) }
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)
            ) {
                when (tab) {
                    DbcTab.OVERVIEW -> OverviewSection(s, busy, onGo = { t -> tab = DbcTab.valueOf(t) }, vm = viewModel)
                    DbcTab.CLEANUP -> CleanupSection(s, busy, viewModel)
                    DbcTab.BACKUP -> BackupSection(s, busy, viewModel)
                    DbcTab.EXPORT -> ExportSection(s, busy, viewModel)
                    DbcTab.MAINTAIN -> MaintainSection(s, busy, viewModel)
                    DbcTab.ACTIVITY -> ActivitySection(s)
                }
                Spacer(Modifier.height(Dimens.Space3XL))
            }
        }
    }
}

@Composable
private fun messageText(m: DbcMessage): String {
    val d = m.detail.orEmpty()
    return when (m.kind) {
        DbcMessage.Kind.WRONG_PASSWORD -> stringResource(R.string.dbc_msg_wrong_password)
        DbcMessage.Kind.ARCHIVE_CORRUPT -> stringResource(R.string.dbc_msg_archive_corrupt)
        DbcMessage.Kind.PORTABLE_CREATED -> stringResource(R.string.dbc_msg_portable_created, d)
        DbcMessage.Kind.PORTABLE_IMPORTED -> stringResource(R.string.dbc_msg_portable_imported)
        DbcMessage.Kind.PORTABLE_VERIFIED -> stringResource(R.string.dbc_msg_portable_verified)
        DbcMessage.Kind.PORTABLE_RESTORED -> stringResource(R.string.dbc_msg_portable_restored)
        DbcMessage.Kind.BAD_ARCHIVE_FILE -> stringResource(R.string.dbc_msg_bad_archive_file)
        DbcMessage.Kind.CLEANUP_DONE -> stringResource(R.string.dbc_msg_cleanup_done, d)
        DbcMessage.Kind.BACKUP_DONE -> stringResource(R.string.dbc_msg_backup_done)
        DbcMessage.Kind.VERIFY_OK -> stringResource(R.string.dbc_msg_verify_ok)
        DbcMessage.Kind.VERIFY_BAD -> stringResource(R.string.dbc_msg_verify_bad)
        DbcMessage.Kind.DELETED -> stringResource(R.string.dbc_msg_deleted)
        DbcMessage.Kind.RESTORE_DONE -> stringResource(R.string.dbc_msg_restore_done)
        DbcMessage.Kind.EXPORT_DONE -> stringResource(R.string.dbc_msg_export_done, d)
        DbcMessage.Kind.MAINT_OK -> stringResource(R.string.dbc_msg_maint_ok)
        DbcMessage.Kind.MAINT_PROBLEM -> stringResource(R.string.dbc_msg_maint_problem, d)
        DbcMessage.Kind.BUSY -> stringResource(R.string.dbc_msg_busy)
        DbcMessage.Kind.BLOCKED -> stringResource(R.string.dbc_msg_blocked, d)
        DbcMessage.Kind.NO_SPACE -> stringResource(R.string.dbc_msg_no_space)
        DbcMessage.Kind.SCHEMA -> stringResource(R.string.dbc_msg_schema)
        DbcMessage.Kind.ROLLED_BACK -> stringResource(R.string.dbc_msg_rolled_back, d)
        DbcMessage.Kind.FAILED -> stringResource(R.string.dbc_msg_failed, d)
        DbcMessage.Kind.NOTHING -> stringResource(R.string.dbc_msg_nothing)
    }
}

@Composable
private fun phaseText(b: ps.mgtik.hotspot.dbcenter.DbProgress): String {
    val base = when {
        b.phase.startsWith("cleanup") -> stringResource(R.string.dbc_phase_cleanup)
        b.phase.startsWith("backup") || b.phase.startsWith("copy") || b.phase == "encrypt" -> stringResource(R.string.dbc_phase_backup)
        b.phase.startsWith("restore") || b.phase == "safety-backup" -> stringResource(R.string.dbc_phase_restore)
        b.phase.startsWith("export") -> stringResource(R.string.dbc_phase_export)
        b.phase.startsWith("verify") -> stringResource(R.string.dbc_phase_verify)
        else -> stringResource(R.string.dbc_phase_maintain)
    }
    return if (b.total > 0) "$base  ${b.done}/${b.total}" else base
}
