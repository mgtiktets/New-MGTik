package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone

/** المرجع الوحيد لدلالة ألوان الحالات في كل المراكز. */
enum class MgtikStatus(val tone: StatusTone) {
    ACTIVE(StatusTone.SUCCESS),
    ONLINE(StatusTone.SUCCESS),
    COMPLETED(StatusTone.SUCCESS),
    PENDING(StatusTone.WARNING),
    EXPIRING(StatusTone.WARNING),
    SUSPENDED(StatusTone.WARNING),
    SYNCING(StatusTone.INFO),
    NEW(StatusTone.INFO),
    EXPIRED(StatusTone.ERROR),
    FAILED(StatusTone.ERROR),
    BLOCKED(StatusTone.ERROR),
    OFFLINE(StatusTone.NEUTRAL),
    DISABLED(StatusTone.NEUTRAL),
    UNKNOWN(StatusTone.NEUTRAL)
}

@Composable
fun MgtikStatusBadge(status: MgtikStatus, label: String, modifier: Modifier = Modifier) {
    MgtikStatusChip(text = label, tone = status.tone, modifier = modifier)
}
