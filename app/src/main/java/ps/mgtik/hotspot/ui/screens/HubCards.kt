package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.ui.theme.Dimens

/** شبكة البطاقات المشتركة بين مركز التنظيف ومركز السجلات. */
@Composable
internal fun HubGrid(modifier: Modifier = Modifier, content: LazyGridScope.() -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp), modifier = modifier,
        contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD),
        content = content
    )
}

/** عنصر بعرض الشبكة كاملاً (ترويسة أو عنوان قسم). */
internal fun LazyGridScope.hubFullRow(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

internal fun LazyGridScope.hubSection(key: String, title: Int) = hubFullRow(key) {
    Text(
        androidx.compose.ui.res.stringResource(title),
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Dimens.SpaceSM)
    )
}

/**
 * بطاقة وظيفة واحدة: أيقونة وعنوان ووصف، ثم مؤشر [metric] (رقم فعلي فقط) وحالة تشغيلية [status] عند توفرهما.
 */
@Composable
internal fun HubCard(
    icon: ImageVector,
    title: String,
    description: String,
    accent: Color,
    onClick: () -> Unit,
    metric: String? = null,
    status: String? = null,
    statusIsError: Boolean = false
) {
    Card(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.11f)),
        modifier = Modifier.fillMaxWidth().heightIn(min = 156.dp)
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Surface(shape = CircleShape, color = accent.copy(alpha = 0.20f)) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = accent, modifier = Modifier.size(Dimens.IconSizeLarge)) }
                }
                if (metric != null) Text(metric, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = accent, maxLines = 1)
            }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (status != null) Text(
                status, style = MaterialTheme.typography.labelSmall,
                color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
