package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.ui.theme.Dimens

/**
 * عنصر قائمة موحّد: صورة رمزية بحرف، عنوان، أسطر ثانوية، وسوم حالة، إجراءات سريعة، وشريط تحذير اختياري.
 * مكوّن عرض فقط: لا منطق أعمال داخله.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun MgtikListItem(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    avatarColor: Color = MaterialTheme.colorScheme.primary,
    overline: String? = null,
    supportingLines: List<String> = emptyList(),
    badges: @Composable () -> Unit = {},
    quickActions: @Composable RowScope.() -> Unit = {},
    footer: @Composable (() -> Unit)? = null,
    /** ضغطة مطوّلة (تُستعمل لبدء التحديد الجماعي)؛ null = لا ضغط مطوّل. */
    onLongClick: (() -> Unit)? = null,
    /** وضع التحديد: يظهر مربع اختيار وتُخفى الإجراءات السريعة؛ [selected] يلوّن البطاقة. */
    selectionMode: Boolean = false,
    selected: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(Dimens.RadiusLG)).combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                // الضغط على البطاقة كلها يبدّل التحديد؛ المربع للعرض فقط (لا يلتقط لمساً منفصلاً)
                if (selectionMode) Checkbox(checked = selected, onCheckedChange = null)
                Box(
                    Modifier.size(44.dp).background(avatarColor.copy(alpha = 0.12f), RoundedCornerShape(Dimens.RadiusMD)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•",
                        color = avatarColor,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                    if (overline != null) {
                        Text(overline, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    supportingLines.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!selectionMode) Row(verticalAlignment = Alignment.CenterVertically, content = quickActions)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                badges()
            }
            if (footer != null) footer()
        }
    }
}
