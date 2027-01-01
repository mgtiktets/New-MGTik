package ps.mgtik.hotspot.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import ps.mgtik.hotspot.R

/**
 * MgtikBottomNavigationBar - شريط التنقل السفلي الموحد (§Navigation).
 * 1. قائمة bottomNavItems في Screen.kt هي المصدر الوحيد للعناصر (SSOT).
 * 2. التعامل الصحيح مع الـ BackStack لمنع تكرار الوجهات.
 * 3. أيقونة ممتلئة للتبويب المحدد ومخطّطة لغير المحدد، مع مؤشر tonal وتسمية أعرض للمحدد
 *    ليظهر الاختيار بوضوح دون الاعتماد على اللون وحده.
 * 4. التسمية سطر واحد بلا قص؛ والأيقونة تحمل contentDescription = null لأن التسمية تكفي قارئ الشاشة.
 */
@Composable
fun MgtikBottomNavigationBar(
    navController: NavController,
    currentRoute: String?
) {
    Column {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 0.dp
    ) {
        val drawerHost = LocalDrawerHost.current
        Screen.bottomNavItems.forEach { screen ->
            val title = screen.titleRes?.let { stringResource(it) } ?: screen.titleAr
            val selected = isBottomDestinationSelected(screen, currentRoute)
            NavigationBarItem(
                icon = {
                    Icon(
                        imageVector = if (selected) screen.icon else (screen.iconOutlined ?: screen.icon),
                        contentDescription = null
                    )
                },
                label = {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                alwaysShowLabel = true,
                selected = selected,
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                onClick = {
                    if (!selected) {
                        // كل عنصر يفتح الشاشة الرئيسية لوحدته دائماً، لا آخر شاشة فرعية داخلها
                        navController.navigate(screen.route) {
                            popUpTo(Screen.Overview.route)
                            launchSingleTop = true
                        }
                    }
                }
            )
        }
        // «المزيد» ليس وجهة: يفتح القائمة الجانبية فوق الشاشة الحالية دون تغيير حالتها
        if (drawerHost != null) {
            NavigationBarItem(
                selected = false,
                onClick = drawerHost.open,
                icon = { Icon(Icons.Outlined.GridView, contentDescription = null) },
                label = { Text(stringResource(R.string.nav_more), style = MaterialTheme.typography.labelSmall, maxLines = 1) }
            )
        }
    }
    }
}


/** يظل تبويب الوحدة محدداً في جميع الشاشات التابعة لها، لا في المسار الجذري فقط. */
internal fun isBottomDestinationSelected(screen: Screen, currentRoute: String?): Boolean {
    val path = currentRoute?.substringBefore('?') ?: return false
    fun matches(root: String) = path == root || path.startsWith("$root/")
    return when (screen) {
        Screen.Overview -> path == Screen.Overview.route
        Screen.HotspotHome -> (NavigationCatalog.hotspot.map { it.route } + Screen.HotspotHome.route + Screen.HotspotUser.route)
            .any { matches(it.substringBefore('?')) } && (path != Screen.ActiveUsers.route || currentRoute.contains("HOTSPOT"))
        Screen.UserManHome -> (NavigationCatalog.userManagerMain + NavigationCatalog.userManagerPackages + NavigationCatalog.userManagerMaintenance)
            .map { it.route }.plus(Screen.UserManHome.route).plus(Screen.UserDetail.route).plus(Screen.SubscriptionForm.route + "/user-manager")
            .any { matches(it.substringBefore('?')) } && (path != Screen.ActiveUsers.route || currentRoute.contains("USER_MANAGER")) ||
            (matches(Screen.SubscriptionDetail.route) && currentRoute.contains("scope=USER_MANAGER"))
        Screen.NetworkCenter -> (NavigationCatalog.network.map { it.route } + Screen.FirewallCenter.route + Screen.RoutingCenter.route + Screen.NetworkDiscovery.route)
            .any { matches(it.substringBefore('?')) }
        else -> false
    }
}