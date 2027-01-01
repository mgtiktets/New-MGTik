@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ps.mgtik.hotspot.ui.screens.ops

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikErrorState
import ps.mgtik.hotspot.ui.designsystem.MgtikLoadingState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ops.history.ChangeState
import ps.mgtik.hotspot.ops.history.RouterChange
import ps.mgtik.hotspot.ops.history.SystemHistoryParser
import ps.mgtik.hotspot.ops.history.SystemHistoryViewModel
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** تبويب «تغييرات الراوتر»: محتوى `/system/history` لكل المصادر (WinBox وCLI وWebFig وAPI). */
@Composable
internal fun SystemHistoryTab(routerKey: String, vm: SystemHistoryViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val ctx = LocalContext.current
    LaunchedEffect(routerKey) { vm.refresh() }
    val shown = ui.shown
    // مفتاح التوسيع من محتوى السطر لا من موضعه، فلا ينتقل إلى سطر آخر بعد التحديث
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Dimens.ScreenHorizontalPadding, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = "head") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.ops_syshist_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row {
                    TextButton(onClick = vm::refresh, enabled = !ui.loading) { Text(stringResource(R.string.ops_syshist_refresh)) }
                    TextButton(onClick = { shareText(ctx, SystemHistoryParser.report(shown)) }, enabled = shown.isNotEmpty()) { Text(stringResource(R.string.ops_syshist_share)) }
                }
                if (ui.loading && ui.items.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                ui.loadedAtMs?.let {
                    Text(stringResource(R.string.ops_syshist_loaded_fmt, SimpleDateFormat("HH:mm:ss", Locale.ENGLISH).format(Date(it)), shown.size, ui.items.size),
                        style = MaterialTheme.typography.labelMedium)
                }
                ui.error?.takeIf { ui.items.isNotEmpty() }?.let { Text(stringResource(R.string.ops_syshist_error_fmt, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        }
        if (ui.items.isNotEmpty()) item(key = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(value = ui.filter.query, onValueChange = { q -> vm.setFilter { it.copy(query = q) } }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.ops_syshist_search)) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = ui.filter.user == null, onClick = { vm.setFilter { it.copy(user = null) } }, label = { Text(stringResource(R.string.ops_syshist_all_users)) })
                    ui.users.forEach { u ->
                        FilterChip(selected = ui.filter.user == u, onClick = { vm.setFilter { it.copy(user = if (it.user == u) null else u) } },
                            label = { Text(if (u == ui.account) stringResource(R.string.ops_syshist_app_account_fmt, u) else u) })
                    }
                    listOf(ChangeState.UNDOABLE, ChangeState.REDOABLE, ChangeState.FLOATING).filter { s -> ui.items.any { it.state == s } }.forEach { s ->
                        FilterChip(selected = ui.filter.state == s, onClick = { vm.setFilter { it.copy(state = if (it.state == s) null else s) } },
                            label = { Text(stringResource(changeStateRes(s))) })
                    }
                }
            }
        }
        val error = ui.error
        when {
            ui.notConfigured -> item(key = "nocfg") { MgtikEmptyStateWithAction(Icons.Default.History, stringResource(R.string.ops_router_not_configured), Modifier.fillMaxWidth()) }
            ui.loading && ui.items.isEmpty() -> item(key = "loading") { MgtikLoadingState(stringResource(R.string.ops_router_connecting), Modifier.fillMaxWidth()) }
            error != null && ui.items.isEmpty() -> item(key = "error") {
                MgtikErrorState(stringResource(R.string.ops_syshist_failed), Modifier.fillMaxWidth(), message = error, onRetry = vm::refresh)
            }
            shown.isEmpty() && !ui.loading -> item(key = "empty") {
                MgtikEmptyStateWithAction(Icons.Default.History, stringResource(if (ui.items.isEmpty()) R.string.ops_syshist_empty else R.string.ops_mon_empty), Modifier.fillMaxWidth())
            }
        }
        items(shown) { c ->
            val key = "${c.time}|${c.by}|${c.action}|${c.redo}"
            ChangeRow(c, expanded == key) { expanded = if (expanded == key) null else key }
        }
    }
}

@Composable
private fun ChangeRow(c: RouterChange, expanded: Boolean, onToggle: () -> Unit) {
    val copy = rememberCopier()
    Surface(onClick = onToggle, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(c.action.ifEmpty { "—" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(listOf(c.time, c.by).filter { it.isNotEmpty() }.joinToString(" · "), fontFamily = MgtikMono, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (c.state != ChangeState.UNKNOWN) Text(stringResource(changeStateRes(c.state)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
            if (expanded) {
                if (c.redo.isNotEmpty()) CommandBlock(R.string.ops_syshist_redo, c.redo)
                if (c.undo.isNotEmpty()) CommandBlock(R.string.ops_syshist_undo, c.undo)
                listOf(c.policy, c.trace).filter { it.isNotEmpty() }.forEach { Text(it, fontFamily = MgtikMono, fontSize = 11.sp) }
                TextButton(onClick = { copy(SystemHistoryParser.report(listOf(c))) }) { Text(stringResource(R.string.ops_syshist_copy)) }
            }
        }
    }
}

@Composable
private fun CommandBlock(@StringRes title: Int, command: String) {
    Text(stringResource(title), style = MaterialTheme.typography.labelMedium)
    SelectionContainer { Text(command, style = TextStyle(fontFamily = MgtikMono, fontSize = 12.sp, textDirection = TextDirection.Ltr), modifier = Modifier.fillMaxWidth()) }
}

@StringRes
private fun changeStateRes(s: ChangeState) = when (s) {
    ChangeState.UNDOABLE -> R.string.ops_syshist_state_undoable
    ChangeState.REDOABLE -> R.string.ops_syshist_state_undone
    ChangeState.FLOATING -> R.string.ops_syshist_state_safe
    ChangeState.UNKNOWN -> R.string.ops_syshist_state_unknown
}
