package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.BorderStroke
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.rememberLazyListState
import ps.mgtik.hotspot.ui.designsystem.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ps.mgtik.hotspot.domain.model.ActiveSession
import ps.mgtik.hotspot.domain.model.ActiveSessionKind
import ps.mgtik.hotspot.domain.usecase.ActiveSessionRules
import ps.mgtik.hotspot.ui.components.live.formatSessionDuration
import ps.mgtik.hotspot.ui.viewmodel.MgtikUiState
import ps.mgtik.hotspot.R

/**
 * الشاشة 15: البحث المتقدم في المتصلين والجلسات النشطة (§8)
 * تم التدقيق الهندسي الكامل لإزالة النصوص والألوان الصلبة ودعم تعدد اللغات بشكل كامل.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S15_UsersSearchScreen(
    state: MgtikUiState,
    /** المتصلون الآن: القائمة الموحّدة (User Manager + Hotspot) من مصدر شاشة الجلسات النشطة وOverview نفسه. */
    sessions: List<ActiveSession>,
    onBack: () -> Unit,
    onKickSession: (ActiveSession) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var kickTarget by remember { mutableStateOf<ActiveSession?>(null) }
    val listState = rememberLazyListState()
    val headerState = rememberCollapsingHeaderState()
    val isOnline by rememberIsOnline()

    kickTarget?.let { target ->
        MgtikConfirmSheet(
            title = stringResource(R.string.session_kick_confirm_title),
            body = stringResource(R.string.session_kick_confirm_body, target.username),
            confirmLabel = stringResource(R.string.common_confirm),
            destructive = true,
            onConfirm = { onKickSession(target); kickTarget = null },
            onDismiss = { kickTarget = null }
        )
    }
    val filteredSessions = remember(searchQuery, sessions) {
        sessions.filter { ActiveSessionRules.matchesQuery(it, searchQuery) }
    }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.user_search_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        MgtikCollapsingHeaderLayout(
            state = headerState,
            listState = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            header = {
                Column(
                    Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                ) {
                    if (!isOnline) MgtikOfflineBanner()
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(stringResource(R.string.user_search_placeholder)) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.ds_filter_clear_all))
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(Dimens.RadiusMD),
                        singleLine = true
                    )
                    Text(
                        text = stringResource(R.string.user_results_count, filteredSessions.size),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        ) { headerHeight ->
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = Dimens.ScreenHorizontalPadding, end = Dimens.ScreenHorizontalPadding,
                    top = headerHeight + Dimens.SpaceSM, bottom = Dimens.SpaceLG
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)
            ) {
                if (filteredSessions.isEmpty()) {
                    item(key = "empty") {
                        MgtikEmptyStateWithAction(
                            icon = if (searchQuery.isNotEmpty()) Icons.Default.SearchOff else Icons.Default.Inbox,
                            title = stringResource(R.string.user_no_sessions),
                            actionLabel = if (searchQuery.isNotEmpty()) stringResource(R.string.ds_empty_clear_filters) else null,
                            onAction = if (searchQuery.isNotEmpty()) ({ searchQuery = "" }) else null,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    items(filteredSessions, key = { it.key }) { session ->
                        ActiveSessionCard(
                            session = session,
                            enabled = !state.isLoading,
                            onKick = { kickTarget = session }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveSessionCard(
    session: ActiveSession,
    enabled: Boolean,
    onKick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(Dimens.SpaceLG).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(session.username, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                // نوع الاتصال نصاً صريحاً (لا اللون وحده)
                Text(
                    stringResource(if (session.kind == ActiveSessionKind.USER_MANAGER) R.string.active_users_kind_um else R.string.active_users_kind_hotspot),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary
                )
                Text("IP: ${session.address} • MAC: ${session.macAddress}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.user_label_uptime, formatSessionDuration(session.uptimeSeconds)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            IconButton(
                onClick = onKick,
                enabled = enabled,
                colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) {
                Icon(Icons.Default.PowerSettingsNew, contentDescription = stringResource(R.string.user_action_kick))
            }
        }
    }
}
