package ps.mgtik.hotspot.ui.screens.modules

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.ui.designsystem.MgtikPanel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.navigation.Screen
import ps.mgtik.hotspot.ui.navigation.NavigationCatalog
import ps.mgtik.hotspot.ui.viewmodel.HotspotSection
import ps.mgtik.hotspot.ui.viewmodel.HotspotViewModel

/** مركز الهوتسبوت: يُفتح دائماً؛ المؤشرات من آخر قراءة ناجحة فقط. */
@Composable
fun HotspotHomeScreen(onOpen: (String) -> Unit, viewModel: HotspotViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsState()
    LaunchedEffect(Unit) { viewModel.loadUsers(); viewModel.loadProfiles(); viewModel.loadSessions() }
    fun <T> HotspotSection<T>.metric() = if (loaded) items.size.toString() else null
    val usersStatus = when {
        state.users.loading -> stringResource(R.string.center_loading)
        state.users.errorResId != null -> null
        state.users.loaded && state.users.items.isEmpty() -> stringResource(R.string.center_empty)
        else -> null
    }
    val sessionsStatus = when {
        state.sessions.loading -> stringResource(R.string.center_loading)
        state.sessions.errorResId != null -> null
        state.sessions.loaded && state.sessions.items.isEmpty() -> stringResource(R.string.center_empty)
        else -> null
    }
    val profilesStatus = when {
        state.profiles.loading -> stringResource(R.string.center_loading)
        state.profiles.errorResId != null -> null
        state.profiles.loaded && state.profiles.items.isEmpty() -> stringResource(R.string.center_empty)
        else -> null
    }
    fun tab(i: Int) = "${Screen.Hotspot.route}/tab/$i"
    val errors = listOfNotNull(state.users.errorResId, state.sessions.errorResId, state.profiles.errorResId)
        .distinct().map { stringResource(it) }
    CenterHomeScreen(
        title = R.string.drawer_item_hotspot,
        onOpen = onOpen,
        header = {
            MgtikPanel(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.center_hs_users_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HotspotMetric(R.string.module_sec_users, state.users.items.size.toString().takeIf { state.users.loaded }, state.users.loading, Modifier.weight(1f))
                    HotspotMetric(R.string.drawer_item_active_users, state.sessions.items.size.toString().takeIf { state.sessions.loaded }, state.sessions.loading, Modifier.weight(1f))
                    HotspotMetric(R.string.module_sec_profiles, state.profiles.items.size.toString().takeIf { state.profiles.loaded }, state.profiles.loading, Modifier.weight(1f))
                }
            }
        },
        banner = errors.takeIf { it.isNotEmpty() }?.let { messages -> { CenterBanner(messages.joinToString("\n")) } },
        primary = NavigationCatalog.hotspot.first { it.key == "generation" }.let { entry ->
            CenterAction(entry.titleRes, entry.icon) { onOpen(entry.route) }
        },
        secondary = CenterAction(R.string.hotspot_refresh, Icons.Default.Refresh) { viewModel.refreshOverview() },
        main = NavigationCatalog.hotspot.map { entry ->
            when (entry.key) {
                "accounts" -> CenterCard(entry.titleRes, entry.descriptionRes!!, entry.icon, entry.route, state.users.metric(), usersStatus)
                "connected" -> CenterCard(entry.titleRes, entry.descriptionRes!!, entry.icon, entry.route, state.sessions.metric(), sessionsStatus)
                "packages" -> CenterCard(entry.titleRes, entry.descriptionRes!!, entry.icon, entry.route, state.profiles.metric(), profilesStatus)
                else -> CenterCard(entry.titleRes, entry.descriptionRes!!, entry.icon, entry.route)
            }
        },
        more = emptyList()
    )
}


@Composable
private fun HotspotMetric(label: Int, value: String?, loading: Boolean, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value ?: if (loading) "…" else "—",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}