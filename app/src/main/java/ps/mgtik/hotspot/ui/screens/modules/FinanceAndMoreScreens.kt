package ps.mgtik.hotspot.ui.screens.modules

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.core.util.formatMinor
import ps.mgtik.hotspot.domain.model.InvoiceStatus
import ps.mgtik.hotspot.domain.model.OrderStatus
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.navigation.Screen
import ps.mgtik.hotspot.ui.navigation.NavigationCatalog
import ps.mgtik.hotspot.ui.navigation.NavigationEntry
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.LocalCurrencySymbol
import ps.mgtik.hotspot.ui.viewmodel.DataLoad
import ps.mgtik.hotspot.ui.viewmodel.MgtikUiState

/** رئيسية المالية: ما يحتاج متابعة أولاً، ثم الإجراء الأكثر استخداماً، ثم الأقسام. */
@Composable
fun FinanceHomeScreen(state: MgtikUiState, onOpen: (String) -> Unit) {
    val ready = state.financialLoad == DataLoad.READY
    val unpaid = state.invoices.filter { it.status == InvoiceStatus.DUE || it.status == InvoiceStatus.PARTIALLY_PAID }
    val openOrders = state.orders.count { it.status == OrderStatus.DRAFT || it.status == OrderStatus.REOPENED }
    Scaffold(topBar = { MgtikTopAppBar(title = { Text(stringResource(R.string.nav_finance)) }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(Dimens.SpaceLG)) {
                Text(stringResource(R.string.finance_home_due), style = MaterialTheme.typography.labelLarge)
                // قبل وصول البيانات تظهر «—» لا صفراً
                Text(
                    if (ready) "${formatMinor(unpaid.sumOf { it.amountDueMinor })} ${LocalCurrencySymbol.current}" else "—",
                    style = MaterialTheme.typography.displaySmall,
                    color = if (ready && unpaid.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                if (state.financialLoad == DataLoad.FAILED) {
                    Text(stringResource(R.string.finance_home_failed), color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(Dimens.SpaceMD))
                Button(onClick = { onOpen(Screen.SubscriptionForm.route) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(R.string.drawer_item_new_subscription))
                }
            }
            NavigationCatalog.finance.forEach { entry ->
                val count = when (entry.key) { "invoices" -> if (ready) unpaid.size else null; "orders" -> if (ready) openOrders else null; else -> -1 }
                Entry(entry, onOpen, count)
            }
        }
    }
}

@Composable
private fun Entry(entry: NavigationEntry, onOpen: (String) -> Unit, count: Int? = -1) {
    ListItem(
        headlineContent = { Text(stringResource(entry.titleRes)) },
        leadingContent = { Icon(entry.icon, contentDescription = null) },
        trailingContent = if (count == -1) null else {
            { Text(count?.toString() ?: "—", style = MaterialTheme.typography.titleMedium) }
        },
        modifier = Modifier.clickable { onOpen(entry.route) }
    )
}