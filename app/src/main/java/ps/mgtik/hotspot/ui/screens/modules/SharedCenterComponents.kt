package ps.mgtik.hotspot.ui.screens.modules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import ps.mgtik.hotspot.ui.designsystem.MgtikIconTile
import ps.mgtik.hotspot.ui.designsystem.MgtikPanel
import ps.mgtik.hotspot.ui.designsystem.MgtikStatus
import ps.mgtik.hotspot.ui.designsystem.MgtikStatusBadge
import ps.mgtik.hotspot.ui.designsystem.MgtikCard as DesignSystemCard
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun CenterBadge(text: String, active: Boolean = true) {
    MgtikStatusBadge(if (active) MgtikStatus.ACTIVE else MgtikStatus.OFFLINE, text)
}

@Composable
fun CenterIcon(icon: ImageVector) {
    MgtikIconTile(icon = icon)
}

/** صف تنقل: أيقونة ثم عنوان ووصف ثم سهم؛ [bordered] للبطاقات الرئيسية. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CenterRow(icon: ImageVector, title: String, description: String?, bordered: Boolean, badge: String? = null, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = if (bordered) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null
    ) {
        Row(Modifier.padding(if (bordered) 16.dp else 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CenterIcon(icon)
                badge?.let { CenterBadge(it) }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (description != null) Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
fun CenterStat(value: String?, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value ?: "—", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** بطاقة عنصر محددة بإطار: الشكل الموحد لعناصر المركز. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CenterCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    DesignSystemCard(modifier = modifier, onClick = onClick, content = content)
}

/** لوحة رمادية للحالة والمؤشرات أعلى كل شاشة. */
@Composable
fun CenterPanel(modifier: Modifier = Modifier.fillMaxWidth(), content: @Composable ColumnScope.() -> Unit) {
    MgtikPanel(modifier = modifier, content = content)
}
