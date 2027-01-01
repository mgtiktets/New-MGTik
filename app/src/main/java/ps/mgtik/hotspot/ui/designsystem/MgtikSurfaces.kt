package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.MgtikTheme

/** البطاقة الأساسية الموحدة. */
@Composable
fun MgtikCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = MaterialTheme.shapes.large
    val color = MaterialTheme.colorScheme.surface
    val border = BorderStroke(Dimens.ElevationLevel1, MaterialTheme.colorScheme.outlineVariant)
    val body: @Composable () -> Unit = {
        Column(
            Modifier.padding(Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM),
            content = content
        )
    }
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape, color = color, border = border, content = body)
    } else {
        Surface(modifier = modifier.fillMaxWidth(), shape = shape, color = color, border = border, content = body)
    }
}

/** تنبيه داخل الصفحة بحسب دلالة الحالة. */
@Composable
fun MgtikBanner(
    message: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val ext = MgtikTheme.extendedColors
    val cs = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        StatusTone.SUCCESS -> ext.successContainer to ext.onSuccessContainer
        StatusTone.WARNING -> ext.warningContainer to ext.onWarningContainer
        StatusTone.ERROR -> cs.errorContainer to cs.onErrorContainer
        StatusTone.INFO -> ext.infoContainer to ext.onInfoContainer
        StatusTone.NEUTRAL -> cs.surfaceContainerHigh to cs.onSurfaceVariant
    }
    Surface(modifier = modifier.fillMaxWidth(), color = container, contentColor = content, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically) {
            Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (actionLabel != null && onAction != null) {
                MgtikButton(actionLabel, onAction, style = MgtikButtonStyle.Text)
            }
        }
    }
}


/** قسم موحّد داخل نماذج الإنشاء والتعديل: عنوان واضح ومحتوى بمسافات ثابتة. */
@Composable
fun MgtikFormSection(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        if (description != null) {
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), content = content)
    }
}
