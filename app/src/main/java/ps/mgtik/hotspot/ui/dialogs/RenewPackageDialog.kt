package ps.mgtik.hotspot.ui.dialogs

import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.RenewTarget
import ps.mgtik.hotspot.ui.theme.Dimens

/**
 * حوار تجديد مستخدم NORMAL: الباقة الحالية، أو باقة أخرى من باقات NORMAL الفعالة.
 * [onConfirm] تستلم null للباقة الحالية أو [RenewTarget] للباقة المختارة. [busy] يعطّل التأكيد (يمنع الضغط المتكرر).
 */
@Composable
fun RenewPackageDialog(
    username: String,
    packages: List<Profile>,
    busy: Boolean,
    onConfirm: (RenewTarget?) -> Unit,
    onDismiss: () -> Unit
) {
    var other by rememberSaveable { mutableStateOf(false) }
    var profileId by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = packages.firstOrNull { it.id == profileId }
    val canConfirm = !busy && (!other || chosen != null)

    MgtikAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.renew_dialog_title, username)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                ChoiceRow(stringResource(R.string.renew_choice_current), selected = !other) { other = false }
                ChoiceRow(stringResource(R.string.renew_choice_other), selected = other) { other = true }
                if (other) {
                    if (packages.isEmpty()) {
                        Text(
                            stringResource(R.string.user_create_no_normal_profiles),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = Dimens.SpaceSM)
                        )
                    }
                    packages.forEach { p ->
                        ChoiceRow(
                            p.displayNameAr.ifBlank { p.displayNameEn }.ifBlank { p.linkedProfileName },
                            selected = p.id == profileId,
                            indent = true
                        ) { profileId = p.id }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(if (other) chosen?.let { RenewTarget(it.id, it.linkedProfileName) } else null) },
                enabled = canConfirm
            ) { Text(stringResource(R.string.renew_dialog_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, indent: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = if (indent) Dimens.SpaceXXL else Dimens.SpaceNone),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
