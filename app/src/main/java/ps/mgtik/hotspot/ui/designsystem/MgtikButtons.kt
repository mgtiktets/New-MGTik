package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import ps.mgtik.hotspot.ui.theme.Dimens

enum class MgtikButtonStyle { Primary, Secondary, Tonal, Text, Danger }

@Composable
fun MgtikButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: MgtikButtonStyle = MgtikButtonStyle.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    val sized = modifier.heightIn(min = Dimens.MinTouchTarget)
    val active = enabled && !loading
    val content: @Composable () -> Unit = {
        if (loading) {
            MgtikSpinner(Modifier.size(Dimens.IconSizeSmall), color = LocalContentColor.current, strokeWidth = Dimens.SpaceXXS)
            Spacer(Modifier.width(Dimens.SpaceSM))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeMedium))
            Spacer(Modifier.width(Dimens.SpaceSM))
        }
        Text(text)
    }
    when (style) {
        MgtikButtonStyle.Primary -> Button(onClick, sized, active) { content() }
        MgtikButtonStyle.Secondary -> OutlinedButton(onClick, sized, active) { content() }
        MgtikButtonStyle.Tonal -> FilledTonalButton(onClick, sized, active) { content() }
        MgtikButtonStyle.Text -> TextButton(onClick, sized, active) { content() }
        MgtikButtonStyle.Danger -> Button(
            onClick, sized, active,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError
            )
        ) { content() }
    }
}


enum class MgtikIconButtonStyle { Neutral, Selected, Danger }

/**
 * إجراء أيقوني موحّد: مساحة لمس ثابتة، حجم أيقونة ثابت، وألوان دلالية متسقة
 * للحذف والتحديد وبقية الإجراءات في جميع الشاشات.
 */
@Composable
fun MgtikIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: MgtikIconButtonStyle = MgtikIconButtonStyle.Neutral
) {
    val tint = when (style) {
        MgtikIconButtonStyle.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
        MgtikIconButtonStyle.Selected -> MaterialTheme.colorScheme.primary
        MgtikIconButtonStyle.Danger -> MaterialTheme.colorScheme.error
    }
    IconButton(
        onClick = onClick,
        modifier = modifier.size(Dimens.MinTouchTarget).semantics { selected = style == MgtikIconButtonStyle.Selected },
        enabled = enabled
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(Dimens.IconSizeMedium),
            tint = if (enabled) tint else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        )
    }
}

/** زر إجراء أيقوني مع شارة موحّدة وألوان دلالية متوافقة مع الوضعين الفاتح والداكن. */
@Composable
fun MgtikBadgedIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    badgeCount: Int = 0,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: MgtikIconButtonStyle = MgtikIconButtonStyle.Neutral
) {
    val tint = when (style) {
        MgtikIconButtonStyle.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
        MgtikIconButtonStyle.Selected -> MaterialTheme.colorScheme.primary
        MgtikIconButtonStyle.Danger -> MaterialTheme.colorScheme.error
    }
    IconButton(
        onClick = onClick,
        modifier = modifier.size(Dimens.MinTouchTarget)
            .semantics { selected = style == MgtikIconButtonStyle.Selected },
        enabled = enabled
    ) {
        BadgedBox(
            badge = {
                if (badgeCount > 0) {
                    Badge { Text(if (badgeCount > 99) "99+" else badgeCount.toString()) }
                }
            }
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(Dimens.IconSizeMedium),
                tint = if (enabled) tint else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            )
        }
    }
}


/** زر إجراء رئيسي عائم موحّد للشاشات التي تحتاج إجراء إنشاء بارزاً. */
@Composable
fun MgtikExtendedActionButton(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        icon = { Icon(imageVector = icon, contentDescription = null) },
        text = { Text(text) },
        expanded = true
    )
}
