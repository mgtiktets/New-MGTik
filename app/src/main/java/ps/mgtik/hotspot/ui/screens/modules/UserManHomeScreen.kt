package ps.mgtik.hotspot.ui.screens.modules

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.userman.UmAvailability
import ps.mgtik.hotspot.data.userman.UmRadiusClientSnapshot
import ps.mgtik.hotspot.ui.navigation.Screen
import ps.mgtik.hotspot.ui.navigation.NavigationCatalog
import ps.mgtik.hotspot.ui.viewmodel.UserManHomeViewModel

/** واجهة وحدة User Manager: تُفتح دائماً، وحالة الخدمة تظهر هنا فقط. */
@Composable
fun UserManHomeScreen(onOpen: (String) -> Unit, viewModel: UserManHomeViewModel = hiltViewModel()) {
    val state by viewModel.availability.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshCounts()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val users by viewModel.userCount.collectAsState()
    val packages by viewModel.packageCount.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val packageReadiness by viewModel.packageReadiness.collectAsState()
    val radiusSnapshots by viewModel.radiusSnapshots.collectAsState()
    val radiusError by viewModel.radiusError.collectAsState()
    val radiusSummary = when {
        radiusSnapshots != null -> userManagerRadiusSummary(radiusSnapshots!!)
        radiusError != null -> stringResource(R.string.um_home_radius_error, radiusError!!)
        else -> null
    }
    CenterHomeScreen(
        title = R.string.module_um,
        onOpen = onOpen,
        banner = {
            CenterBanner(
                stringResource(state.messageRes()) + packageReadiness?.let { stringResource(R.string.um_home_package_readiness, it.detail) }.orEmpty() + radiusSummary?.let { "\n$it" }.orEmpty()
            ) {
                Row {
                    MgtikButton(text = stringResource(R.string.module_um_rediscover), onClick = viewModel::rediscover, modifier = Modifier.weight(1f), enabled = state != UmAvailability.DISCOVERING, style = MgtikButtonStyle.Secondary)
                    MgtikButton(text = stringResource(R.string.net_refresh), onClick = viewModel::refreshCounts, modifier = Modifier.weight(1f), enabled = !loading, style = MgtikButtonStyle.Text)
                    MgtikButton(text = stringResource(R.string.module_um_setup), onClick = { onOpen(Screen.UserManSetup.route) }, modifier = Modifier.weight(1f), style = MgtikButtonStyle.Secondary)
                    MgtikButton(text = stringResource(R.string.um_home_manage_package), onClick = { onOpen(Screen.ServicesPackages.route) }, modifier = Modifier.weight(1f), style = MgtikButtonStyle.Text)
                }
            }
        },
        primary = NavigationCatalog.userManagerMain.first { it.key == "generation" }.let { entry ->
            CenterAction(entry.titleRes, entry.icon) { onOpen(entry.route) }
        },
        main = NavigationCatalog.userManagerMain.map { entry ->
            val metric = when (entry.key) { "accounts" -> users; "packages" -> packages; else -> null }
            CenterCard(entry.titleRes, entry.descriptionRes!!, entry.icon, entry.route, metric?.toString())
        },
        more = listOf(
            CenterGroup(R.string.drw_packages_settings, NavigationCatalog.userManagerPackages.map { entry ->
                CenterCard(entry.titleRes, entry.descriptionRes!!, entry.icon, entry.route)
            }),
            CenterGroup(R.string.module_sec_maintenance, NavigationCatalog.userManagerMaintenance.map { entry ->
                CenterCard(entry.titleRes, entry.descriptionRes!!, entry.icon, entry.route)
            })
        )
    )
}

private fun UmAvailability.messageRes(): Int = when (this) {
    UmAvailability.UNKNOWN -> R.string.um_state_unknown
    UmAvailability.DISCOVERING -> R.string.um_state_discovering
    UmAvailability.AVAILABLE -> R.string.um_state_available
    UmAvailability.NOT_INSTALLED -> R.string.um_state_not_installed
    UmAvailability.UNAVAILABLE -> R.string.um_state_unavailable
    UmAvailability.UNSUPPORTED -> R.string.um_state_unsupported
    UmAvailability.PERMISSION_DENIED -> R.string.um_state_permission
    UmAvailability.ROUTER_OFFLINE -> R.string.um_state_router_offline
    UmAvailability.CHECK_FAILED -> R.string.um_state_check_failed
}
@Composable
private fun userManagerRadiusSummary(rows: List<UmRadiusClientSnapshot>): String {
    if (rows.isEmpty()) return stringResource(R.string.um_home_radius_none)
    return buildString {
        rows.forEachIndexed { index, row ->
            if (index > 0) append("\n")
            val stats = row.stats
            append(
                stringResource(
                    R.string.um_home_radius_stats,
                    row.address ?: row.id,
                    stats.requests?.toString() ?: stringResource(R.string.um_home_no_counters),
                    stats.accepts?.toString() ?: "—",
                    stats.rejects?.toString() ?: "—",
                    stats.timeouts?.toString() ?: "—",
                    stats.badReplies?.toString() ?: "—",
                    row.challenges?.toString() ?: "—",
                    row.accountingResponses?.toString() ?: "—",
                    row.otherReplies?.toString() ?: "—"
                )
            )
        }
    }
}
