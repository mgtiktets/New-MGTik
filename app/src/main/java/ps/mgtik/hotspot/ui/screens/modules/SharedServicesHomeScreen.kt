package ps.mgtik.hotspot.ui.screens.modules

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import java.text.DateFormat
import java.util.Date
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.navigation.Screen
import ps.mgtik.hotspot.ui.navigation.NavigationCatalog
import ps.mgtik.hotspot.ui.viewmodel.SharedCenterViewModel

/** الخدمات الإدارية المشتركة بين Hotspot وUser Manager (مكانها الوحيد). */
@Composable
fun SharedServicesHomeScreen(onOpen: (String) -> Unit, onBack: () -> Unit, viewModel: SharedCenterViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val tools = NavigationCatalog.sharedServices
    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(R.string.module_shared)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } }
        )
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.module_shared), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.shc_intro), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    CenterIcon(Icons.Outlined.Widgets)
                }
            }
            item {
                val s = state
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.shc_status), Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (s != null) CenterBadge(stringResource(if (s.services > 0) R.string.shc_running else R.string.shc_idle), s.services > 0)
                        }
                        Row {
                            CenterStat(s?.services?.toString(), stringResource(R.string.shc_services), Modifier.weight(1f))
                            CenterStat(s?.alerts?.toString(), stringResource(R.string.shc_alerts), Modifier.weight(1f))
                        }
                        Row {
                            CenterStat(s?.policies?.toString(), stringResource(R.string.shc_enabled_policies), Modifier.weight(1f))
                            CenterStat(s?.lastUpdate?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) },
                                stringResource(R.string.shc_updated), Modifier.weight(1f))
                        }
                    }
                }
            }
            item {
                Button(onClick = { onOpen(Screen.ActiveUsers.route + "/ALL") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Screen.ActiveUsers.icon, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.drawer_item_active_users))
                }
            }
            items(tools) { entry ->
                CenterRow(entry.icon, stringResource(entry.titleRes), entry.descriptionRes?.let { stringResource(it) }, false) {
                    onOpen(entry.route)
                }
            }
        }
    }
}