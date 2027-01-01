package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.ConflictResolution
import ps.mgtik.hotspot.domain.model.LimitationConflict
import ps.mgtik.hotspot.domain.model.LimitationConflictSource

/** قرار المستخدم في تعارض Limitation بين التطبيق وUser Manager: اعتماد الراوتر أو فرض قيم التطبيق، لكل باقة. */
@Composable
fun LimitationConflictsDialog(
    conflicts: List<LimitationConflict>,
    resolvingProfileId: String?,
    onResolve: (profileId: String, ConflictResolution) -> Unit,
    onDismiss: () -> Unit
) {
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.limconf_title)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.limconf_intro), style = MaterialTheme.typography.bodySmall)
                conflicts.forEach { c ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                            Text(c.profileName, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.limconf_limitation, c.limitationName), style = MaterialTheme.typography.labelMedium)
                            Text(
                                stringResource(if (c.source == LimitationConflictSource.ROUTER_CHANGED) R.string.limconf_source_router else R.string.limconf_source_untracked),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error
                            )
                            c.diffs.forEach { d -> Text(stringResource(R.string.limconf_diff_row, d.field, d.app, d.router), style = MaterialTheme.typography.bodySmall) }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                                val busy = resolvingProfileId != null
                                OutlinedButton(onClick = { onResolve(c.profileId, ConflictResolution.KEEP_ROUTER) }, enabled = !busy) { Text(stringResource(R.string.limconf_keep_router)) }
                                Button(onClick = { onResolve(c.profileId, ConflictResolution.KEEP_APP) }, enabled = !busy) { Text(stringResource(R.string.limconf_keep_app)) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.limconf_close)) } }
    )
}
