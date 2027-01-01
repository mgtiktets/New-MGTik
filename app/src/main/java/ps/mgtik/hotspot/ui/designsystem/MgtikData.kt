package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.ui.theme.Dimens

/** صف جدول؛ يصلح داخل LazyColumn. يتبع اتجاه اللغة تلقائياً. */
@Composable
fun MgtikTableRow(
    cells: List<String>,
    modifier: Modifier = Modifier,
    weights: List<Float> = emptyList(),
    header: Boolean = false
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceMD),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            cells.forEachIndexed { i, cell ->
                Text(
                    cell,
                    modifier = Modifier.weight(weights.getOrNull(i) ?: 1f),
                    style = if (header) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                    fontWeight = if (header) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

data class MgtikBar(val label: String, val value: Float, val valueText: String)

/** رسم أعمدة أفقي بسيط؛ كل عمود له وصف مقروء لقارئ الشاشة. */
@Composable
fun MgtikBarChart(bars: List<MgtikBar>, modifier: Modifier = Modifier) {
    val max = bars.maxOfOrNull { it.value }?.takeIf { it > 0f } ?: 1f
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        bars.forEach { bar ->
            Column(
                Modifier.semantics(mergeDescendants = true) { contentDescription = bar.label + ": " + bar.valueText },
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)
            ) {
                Row(Modifier.fillMaxWidth()) {
                    Text(bar.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    Text(bar.valueText, style = MaterialTheme.typography.labelMedium)
                }
                Box(
                    Modifier.fillMaxWidth().height(Dimens.SpaceSM)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
                ) {
                    Box(
                        Modifier.fillMaxWidth((bar.value / max).coerceIn(0f, 1f)).height(Dimens.SpaceSM)
                            .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small)
                    )
                }
            }
        }
    }
}
