package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.theme.Dimens
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.TicketStatus
import ps.mgtik.hotspot.domain.model.TicketType

/** نصوص وألوان مشتركة بين S40 وS41 (عرض فقط). */
@StringRes
internal fun ticketStatusRes(s: TicketStatus): Int = when (s) {
    TicketStatus.NEW -> R.string.support_status_new
    TicketStatus.REVIEWING -> R.string.support_status_reviewing
    TicketStatus.REPLIED -> R.string.support_status_replied
    TicketStatus.WAITING_CUSTOMER -> R.string.support_status_waiting_customer
    TicketStatus.RESOLVED -> R.string.support_status_resolved
    TicketStatus.CLOSED -> R.string.support_status_closed
}

@StringRes
internal fun ticketTypeRes(t: TicketType): Int =
    if (t == TicketType.PROBLEM) R.string.support_type_problem else R.string.support_type_inquiry

@Composable
internal fun ticketStatusColor(s: TicketStatus): Color = when (s) {
    TicketStatus.NEW -> MaterialTheme.colorScheme.error
    TicketStatus.REVIEWING -> MaterialTheme.colorScheme.tertiary
    TicketStatus.REPLIED -> MaterialTheme.colorScheme.primary
    TicketStatus.WAITING_CUSTOMER -> MaterialTheme.colorScheme.secondary
    TicketStatus.RESOLVED -> MaterialTheme.colorScheme.primary
    TicketStatus.CLOSED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun SupportChip(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(Dimens.RadiusFull), color = color.copy(alpha = 0.14f), modifier = modifier) {
        Text(
            text, color = color, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXXS)
        )
    }
}
