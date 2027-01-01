package ps.mgtik.hotspot.ui.components.bars

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.navigation.LocalDrawerHost
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight

/**
 * MgtikTopAppBar - شريط العنوان الموحد لكل الشاشات.
 * يوحّد: نمط العنوان (titleMedium عريض)، ألوان الحاوية (تمتزج مع الخلفية وتتحول إلى
 * surfaceContainer عند التمرير)، ولون الأيقونات. لا تمرّر fontWeight/style على نص العنوان؛
 * أما العنوان الفرعي فيستعمل bodySmall بلون onSurfaceVariant.
 */
val LocalNotificationAction = staticCompositionLocalOf<(() -> Unit)?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MgtikTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null
) {
    TopAppBar(
        title = {
            ProvideTextStyle(
                MaterialTheme.typography.titleLarge
            ) { title() }
        },
        modifier = modifier,
        navigationIcon = {
            // القائمة الجانبية: تحلّ محل الرجوع في شاشات الشريط السفلي (وجهات جذرية)، وتظهر في أي شاشة بلا زر رجوع
            val host = LocalDrawerHost.current
            // الوجهات الجذرية تحمل «المزيد» في الشريط السفلي، فلا يُكرَّر زر القائمة فوقها
            if (host != null && !host.isRoot && navigationIcon == null) {
                IconButton(onClick = host.open) {
                    Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.drawer_open))
                }
            } else if (host?.isRoot != true) navigationIcon?.invoke()
        },
        actions = {
            actions()
            LocalNotificationAction.current?.let { openNotifications ->
                IconButton(onClick = openNotifications) {
                    Icon(Icons.Default.Notifications, contentDescription = stringResource(R.string.action_notifications))
                }
            }
        },
        scrollBehavior = scrollBehavior,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
}