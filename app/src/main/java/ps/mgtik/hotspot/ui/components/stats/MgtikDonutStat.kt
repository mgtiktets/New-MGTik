package ps.mgtik.hotspot.ui.components.stats

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.ui.theme.Dimens
import androidx.compose.runtime.getValue

/**
 * MgtikDonutStat - مؤشر دائري (Donut) يعرض العدد في المركز والنسبة والاسم تحته. [fraction] نسبة القوس المملوء (0..1).
 * مكوّن عرض فقط: لا يحسب شيئاً، فالأرقام تأتي جاهزة ممّن يستعمله.
 */
@Composable
fun MgtikDonutStat(
    label: String,
    valueText: String,
    percentText: String,
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    caption: String? = null,
    captionColor: Color = Color.Unspecified,
    /** true = النص تحت المؤشر يُعرض شارة ملونة (لون المؤشر أو [captionColor]) بدل نص عادي. */
    captionBadge: Boolean = false,
    diameter: Dp = 76.dp,
    strokeWidth: Dp = 9.dp
) {
    val sweep by animateFloatAsState(targetValue = fraction.coerceIn(0f, 1f), label = "donutSweep")
    val track = color.copy(alpha = 0.16f)
    Column(
        modifier = modifier
            .width(diameter + Dimens.SpaceLG)
            .semantics(mergeDescendants = true) { contentDescription = "$label: $valueText, $percentText" + (caption?.let { ", $it" } ?: "") },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)
    ) {
        Box(modifier = Modifier.size(diameter), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(diameter)) {
                val stroke = strokeWidth.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(color = track, startAngle = 0f, sweepAngle = 360f, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(width = stroke))
                if (sweep > 0f) {
                    drawArc(color = color, startAngle = -90f, sweepAngle = 360f * sweep, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(width = stroke, cap = StrokeCap.Round))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(valueText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
                Text(percentText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (caption != null) {
            if (captionBadge) {
                val badge = if (captionColor == Color.Unspecified) color else captionColor
                Surface(shape = RoundedCornerShape(50), color = badge.copy(alpha = 0.14f)) {
                    Text(
                        text = caption, modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = badge,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (captionColor == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else captionColor,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
