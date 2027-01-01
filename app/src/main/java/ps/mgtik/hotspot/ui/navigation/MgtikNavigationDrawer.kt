package ps.mgtik.hotspot.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.session.LocalSessionActions
import ps.mgtik.hotspot.ui.components.session.canLogout
import ps.mgtik.hotspot.ui.components.session.icon
import ps.mgtik.hotspot.ui.components.session.labelRes
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.SessionAction
import ps.mgtik.hotspot.domain.model.RouterStatus
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.data.userman.UmAvailability

/**
 * مضيف القائمة الجانبية لشاشات التطبيق: [open] يفتحها، و[isRoot] = الشاشة وجهة جذرية (شريط سفلي) فيحلّ زر القائمة
 * محل زر الرجوع في شريطها العلوي. null = القائمة غير متاحة (Splash/Login/إعداد الراوتر الأول).
 */
class DrawerHost(val open: () -> Unit, val isRoot: Boolean)

val LocalDrawerHost = staticCompositionLocalOf<DrawerHost?> { null }

private sealed class DrawerNode

/** وجهة في القائمة: كل وجهة هنا مسجَّلة في [MgtikNavGraph] بلا وسائط، فتُفتح مباشرة. */
private class DrawerDestination(
    val screen: Screen,
    @StringRes val labelRes: Int,
    /** مسارات تابعة (تفاصيل/تعديل/إنشاء) يبقى بها هذا العنصر هو المميَّز. */
    val childRoutes: List<String> = emptyList(),
    val route: String = screen.route,
    val icon: ImageVector = screen.icon,
    val danger: Boolean = false
) : DrawerNode()

/** مجموعة فرعية قابلة للطي داخل قسم أو في القائمة. */
private class DrawerGroup(@StringRes val titleRes: Int, val icon: ImageVector, val items: List<DrawerDestination>) : DrawerNode()

/** مركز: الضغط على عنوانه يفتح رئيسيته، والسهم يفتح عناصره أو يطويها. */
private class DrawerCenter(
    @StringRes val titleRes: Int,
    val icon: ImageVector,
    val home: DrawerDestination,
    val items: List<DrawerNode>
) : DrawerNode()

private val topNodes = listOf(
    DrawerDestination(Screen.Overview, R.string.nav_overview),
    DrawerDestination(Screen.NotificationCenter, R.string.drawer_item_notifications)
)

private fun NavigationEntry.destination() = DrawerDestination(screen, titleRes, childRoutes, route, icon, danger)

private val serviceNodes: List<DrawerNode> = listOf(
    DrawerCenter(
        R.string.drawer_item_hotspot, Icons.Default.Wifi,
        DrawerDestination(Screen.HotspotHome, R.string.drawer_item_hotspot, listOf(Screen.Hotspot.route, "${Screen.Hotspot.route}/tab/3")),
        NavigationCatalog.hotspot.map { it.destination() }
    ),
    DrawerCenter(
        R.string.bb_short, Icons.Default.Router,
        DrawerDestination(Screen.Broadband, R.string.bb_short),
        NavigationCatalog.broadband.map { it.destination() }
    ),
    DrawerCenter(
        R.string.module_um, Icons.Default.ManageAccounts,
        DrawerDestination(Screen.UserManHome, R.string.module_um),
        NavigationCatalog.userManagerMain.map { it.destination() } + listOf(
            DrawerGroup(R.string.drw_packages_settings, Icons.Default.Tune, NavigationCatalog.userManagerPackages.map { it.destination() }),
            DrawerGroup(R.string.module_sec_maintenance, Icons.Default.Build, NavigationCatalog.userManagerMaintenance.map { it.destination() })
        )
    ),
    DrawerCenter(
        R.string.module_shared, Icons.Default.Widgets,
        DrawerDestination(Screen.SharedHome, R.string.module_shared),
        NavigationCatalog.sharedServices.map { it.destination() }
    )
)

private val financeNodes: List<DrawerNode> = listOf(
    DrawerCenter(
        R.string.nav_finance, Icons.Default.AccountBalanceWallet,
        DrawerDestination(Screen.FinanceHome, R.string.nav_finance),
        NavigationCatalog.finance.map { it.destination() }
    )
)

private val networkNodes: List<DrawerNode> = NavigationCatalog.network.map { it.destination() }
private val advancedNodes: List<DrawerNode> = NavigationCatalog.advanced.map { it.destination() }
private val operationsNodes: List<DrawerNode> = NavigationCatalog.operations.map { it.destination() }
private val filesNodes: List<DrawerNode> = NavigationCatalog.files.map { it.destination() }
private val settingsNodes: List<DrawerNode> = NavigationCatalog.settings.map { it.destination() }
private val supportNodes: List<DrawerNode> = NavigationCatalog.support.map { it.destination() }
private val footerNodes = emptyList<DrawerDestination>()

private fun DrawerNode.destinations(): List<DrawerDestination> = when (this) {
    is DrawerDestination -> listOf(this)
    is DrawerGroup -> items
    is DrawerCenter -> listOf(home) + items.flatMap { it.destinations() }
}

private val allDestinations by lazy {
    (topNodes + serviceNodes + financeNodes + networkNodes + advancedNodes + operationsNodes + filesNodes + settingsNodes + supportNodes).flatMap { it.destinations() }
}

internal val drawerDestinationRoutes: List<String> get() = allDestinations.map { it.route }

private fun DrawerDestination.matches(current: String?): Boolean {
    if (current == null) return false
    val path = current.substringBefore('?')
    val own = route.substringBefore('?')
    if (path == own) {
        val query = route.substringAfter('?', "")
        if (query.startsWith("tab=") || query.startsWith("scope=")) {
            return current.substringAfter('?', "") == query
        }
        return true
    }
    // مسار له عنصر خاص به (مثل أقسام Hotspot) لا يميّز عنصراً آخر
    if (allDestinations.any { it.route.substringBefore('?') == path }) return false
    // الشاشات الفرعية لمركز (own/{page}) تُبقي عنصر المركز محدداً
    if (path.startsWith("$own/")) return true
    return childRoutes.any { path == it.substringBefore('?') || path.startsWith("${it.substringBefore('?')}/") }
}

private fun DrawerNode.contains(current: String?) = destinations().any { it.matches(current) }

/**
 * التنقل من القائمة: نظام Navigation نفسه ومعايير الشريط السفلي (popUpTo على «نظرة عامة» + singleTop)؛
 * فلا يتراكم المكدّس بين أقسام القائمة والرجوع يعود إلى الرئيسية بصورة صحيحة.
 */
fun NavController.navigateFromDrawer(route: String) {
    navigate(route) {
        popUpTo(Screen.Overview.route) { saveState = true }
        launchSingleTop = true
    }
}

@Composable
fun MgtikNavigationDrawerContent(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    /** يُستدعى قبل فتح نافذة تأكيد جلسة (لإغلاق القائمة). */
    onSessionAction: () -> Unit = {},
    routerStatus: RouterStatus,
    userManAvailability: UmAvailability
) {
    val activeCenter = (serviceNodes + financeNodes).filterIsInstance<DrawerCenter>()
        .firstOrNull { it.contains(currentRoute) }?.titleRes
    var openCenter by rememberSaveable(activeCenter) { mutableStateOf(activeCenter) }
    var openGroup by rememberSaveable(currentRoute) { mutableStateOf<Int?>(null) }
    var groupTouched by rememberSaveable(currentRoute) { mutableStateOf(false) }
    var sessionOpen by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun Entry(item: DrawerDestination, indent: Dp) {
        val selected = item.matches(currentRoute)
        val itemTint = if (item.danger) MaterialTheme.colorScheme.error else if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        Surface(
            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(start = indent, end = 10.dp, top = 2.dp, bottom = 2.dp)
                .clickable(role = Role.Button) { onNavigate(item.route) }
        ) {
            Row(
                modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    Modifier.size(34.dp).background(
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                        RoundedCornerShape(10.dp)
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(item.icon, contentDescription = null, tint = itemTint, modifier = Modifier.size(19.dp))
                }
                Text(
                    stringResource(item.labelRes),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (item.danger) MaterialTheme.colorScheme.error else if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                )
                if (selected) Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)))
            }
        }
    }

    @Composable
    fun Group(group: DrawerGroup, indent: Dp) {
        val active = group.contains(currentRoute)
        val open = if (groupTouched) openGroup == group.titleRes else active
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = indent + 8.dp, end = 10.dp, top = 3.dp, bottom = 3.dp)
                .heightIn(min = 48.dp).clickable(role = Role.Button) { groupTouched = true; openGroup = if (open) null else group.titleRes }
                .padding(start = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(group.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Text(stringResource(group.titleRes), modifier = Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.labelLarge, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { groupTouched = true; openGroup = if (open) null else group.titleRes }) {
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = stringResource(if (open) R.string.drw_collapse else R.string.drw_expand, stringResource(group.titleRes)))
            }
        }
        AnimatedVisibility(visible = open) {
            Column {
                group.items.forEach { Entry(it, indent + Dimens.SpaceLG) }
            }
        }
    }

    @Composable
    fun Node(node: DrawerNode) {
        when (node) {
            is DrawerDestination -> Entry(node, 0.dp)
            is DrawerGroup -> Group(node, 0.dp)
            is DrawerCenter -> {
                val isUserMan = node.titleRes == R.string.module_um
                val open = openCenter == node.titleRes
                val selected = node.home.matches(currentRoute)
                val unavailableLabel = when (userManAvailability) {
                    UmAvailability.UNKNOWN, UmAvailability.DISCOVERING -> R.string.drw_um_checking
                    UmAvailability.AVAILABLE -> null
                    else -> R.string.drw_um_unavailable
                }
                Surface(
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Row(
                        modifier = Modifier.heightIn(min = 54.dp).padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(38.dp).background(
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                            RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                            Icon(node.icon, contentDescription = null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            stringResource(node.titleRes),
                            modifier = Modifier.weight(1f).padding(start = 12.dp).clickable(role = Role.Button) {
                                openCenter = node.titleRes
                                onNavigate(node.home.route)
                            }.padding(vertical = 16.dp),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                        if (isUserMan && unavailableLabel != null) {
                            Text(
                                stringResource(unavailableLabel),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                color = if (userManAvailability == UmAvailability.UNKNOWN || userManAvailability == UmAvailability.DISCOVERING)
                                    MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(end = 4.dp)
                            )
                        }
                        IconButton(onClick = { openCenter = if (open) null else node.titleRes }) {
                            Icon(
                                if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = stringResource(if (open) R.string.drw_collapse else R.string.drw_expand, stringResource(node.titleRes))
                            )
                        }
                    }
                }
                AnimatedVisibility(visible = open) {
                    Column(modifier = Modifier.padding(start = 18.dp, end = 8.dp, bottom = 4.dp)) {
                        node.items.forEach {
                            if (it is DrawerDestination) Entry(it, Dimens.SpaceLG)
                            else if (it is DrawerGroup) Group(it, Dimens.SpaceLG)
                        }
                    }
                }
            }
        }
    }

    ModalDrawerSheet {
        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            DrawerBrandHeader(routerStatus)
            topNodes.forEach { Node(it) }
            SectionLabel(R.string.drw_services_users, Icons.Default.Apps)
            serviceNodes.forEach { Node(it) }
            SectionLabel(R.string.drw_finance, Icons.Default.AccountBalanceWallet)
            financeNodes.forEach { Node(it) }
            SectionLabel(R.string.drw_network, Icons.Default.Lan)
            networkNodes.forEach { Node(it) }
            SectionLabel(R.string.drw_advanced, Icons.Default.Tune)
            advancedNodes.forEach { Node(it) }
            SectionLabel(R.string.drw_operations, Icons.Default.SettingsSuggest)
            operationsNodes.forEach { Node(it) }
            SectionLabel(R.string.drw_files_backup, Icons.Default.Folder)
            filesNodes.forEach { Node(it) }
            SectionLabel(R.string.drw_settings, Icons.Default.Settings)
            settingsNodes.forEach { Node(it) }
            SectionLabel(R.string.drw_support, Icons.Default.SupportAgent)
            supportNodes.forEach { Node(it) }
        }
        // الشريط الثابت أسفل القائمة
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        footerNodes.forEach { Entry(it, 0.dp) }
        LocalSessionActions.current?.let { host ->
            NavigationDrawerItem(
                icon = { Icon(Icons.Default.AccountCircle, contentDescription = null) },
                label = { Text(stringResource(R.string.drw_session)) },
                badge = { Icon(if (sessionOpen) Icons.Default.ExpandMore else Icons.Default.ExpandLess, contentDescription = null) },
                selected = false,
                onClick = { sessionOpen = !sessionOpen },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
            if (sessionOpen) SessionAction.values().forEach { action ->
                val enabled = action != SessionAction.ROUTER_LOGOUT || host.routerStatus.canLogout()
                // الأحمر للإغلاق وحده؛ تسجيل الخروج إجراء عادي له نافذة تأكيد
                val tone = if (action == SessionAction.EXIT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                NavigationDrawerItem(
                    icon = { Icon(action.icon(), contentDescription = null) },
                    label = { Text(stringResource(action.labelRes())) },
                    selected = false,
                    onClick = { if (enabled) { onSessionAction(); host.request(action) } },
                    colors = NavigationDrawerItemDefaults.colors(
                        unselectedIconColor = tone.copy(alpha = if (enabled) 1f else 0.38f),
                        unselectedTextColor = tone.copy(alpha = if (enabled) 1f else 0.38f)
                    ),
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding).padding(start = Dimens.SpaceLG)
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(@StringRes title: Int, icon: ImageVector) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 22.dp, top = 16.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
        Text(stringResource(title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** ترويسة الهوية وحالة اتصال RouterOS المختصرة. */
@Composable
private fun DrawerBrandHeader(routerStatus: RouterStatus) {
    val (statusText, statusColor) = when (routerStatus.state) {
        RouterConnectionState.CONNECTED -> R.string.drw_router_connected to MaterialTheme.colorScheme.tertiary
        RouterConnectionState.CONNECTING, RouterConnectionState.RECONNECTING, RouterConnectionState.CONFIGURING ->
            R.string.drw_router_connecting to MaterialTheme.colorScheme.primary
        else -> R.string.drw_router_disconnected to MaterialTheme.colorScheme.error
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Box(
                Modifier.size(52.dp).background(colorResource(R.color.brand_hero_end), RoundedCornerShape(15.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(R.drawable.ic_mgtik_symbol), contentDescription = stringResource(R.string.app_name), modifier = Modifier.size(39.dp), tint = Color.Unspecified)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.dashboard_app_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(7.dp).background(statusColor, RoundedCornerShape(50)))
                    Text(stringResource(statusText), style = MaterialTheme.typography.labelMedium, color = statusColor, fontWeight = FontWeight.SemiBold)
                    Text("•", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (routerStatus.config.host.isBlank()) stringResource(R.string.drw_router_not_configured) else routerStatus.config.host,
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}