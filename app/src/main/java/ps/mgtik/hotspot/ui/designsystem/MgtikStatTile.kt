package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.ui.theme.Dimens

/** حاوية بطاقة إحصائية قابلة للنقر؛ تُبرز حالة «الفلتر النشط» وتعيد النقر عليها الإلغاء (يقرره المستدعي). */
@Composable
fun MgtikStatTile(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(Dimens.RadiusMD)
    val primary = MaterialTheme.colorScheme.primary
    val bg by animateColorAsState(
        targetValue = if (selected) primary.copy(alpha = 0.12f) else Color.Transparent,
        animationSpec = MgtikMotion.fast<Color>(),
        label = "statTileBg"
    )
    Box(
        modifier
            .clip(shape)
            .background(bg)
            .then(if (selected) Modifier.border(1.5.dp, primary, shape) else Modifier)
            .then(
                if (onClick != null) Modifier.semantics { this.semanticsSelected = selected }.clickable(role = Role.Button, onClick = onClick)
                else Modifier
            )
            .padding(Dimens.SpaceXS)
    ) { content() }
}
