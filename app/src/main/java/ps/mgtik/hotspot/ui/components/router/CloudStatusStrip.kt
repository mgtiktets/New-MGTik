package ps.mgtik.hotspot.ui.components.router

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.connection.CloudState
import ps.mgtik.hotspot.data.connection.ServiceStates
import ps.mgtik.hotspot.ui.theme.Dimens

/** شريط واحد غير حاجب لحالة السحابة؛ مرتبط بالحالة لا بفتح الشاشات. */
@Composable
fun CloudStatusStrip(states: ServiceStates, onOpenQueue: () -> Unit) {
    val text = when (states.cloud) {
        CloudState.OFFLINE -> stringResource(R.string.cloud_offline, states.pending)
        CloudState.SYNC_PENDING -> stringResource(R.string.cloud_pending, states.pending)
        CloudState.SYNC_ERROR -> stringResource(R.string.cloud_error, states.failed)
        CloudState.UNKNOWN, CloudState.CONNECTED -> return
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenQueue)
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = Dimens.SpaceLG, vertical = Dimens.SpaceXS))
    }
}
