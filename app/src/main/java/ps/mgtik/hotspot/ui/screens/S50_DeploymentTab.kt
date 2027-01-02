package ps.mgtik.hotspot.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.servicespackages.DeployFailure
import ps.mgtik.hotspot.data.servicespackages.DeployStep
import ps.mgtik.hotspot.data.servicespackages.DeploymentState
import ps.mgtik.hotspot.data.servicespackages.InstallResult
import ps.mgtik.hotspot.data.servicespackages.StageResult
import ps.mgtik.hotspot.domain.servicespackages.InstallBlock
import ps.mgtik.hotspot.domain.servicespackages.PackageCatalog
import ps.mgtik.hotspot.ui.theme.Dimens

/** [onTransfer] و[onReboot] يفتحان ورقة تأكيد؛ لا شيء يُنفَّذ من هذه القائمة مباشرة. */
internal fun LazyListScope.deploymentTab(
    state: DeploymentState,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onLoad: () -> Unit,
    onTransfer: () -> Unit,
    onReboot: () -> Unit,
    onCancel: () -> Unit,
    onDelete: (String) -> Unit,
    onPickLocal: () -> Unit,
    onOpenOfficialUrl: (String) -> Unit
) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.sp_dep_intro), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onLoad, enabled = !state.busy) { Text(stringResource(R.string.sp_dep_load)) }
            OutlinedButton(onClick = onPickLocal, enabled = !state.busy) { Text("رفع حزمة NPK من الهاتف") }
            state.catalogRequest?.let { request ->
                OutlinedButton(onClick = { onOpenOfficialUrl(request.zipUrl) }) {
                    Text("تنزيل الحزم يدوياً من MikroTik · ${request.arch} · ${request.version}")
                }
            }
        }
    }

    if (state.busy) item {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                state.step?.let { Text(stringResource(stepLabel(it)), fontWeight = FontWeight.Bold) }
                if (state.total > 0) LinearProgressIndicator(progress = { (state.done.toFloat() / state.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.step == DeployStep.DOWNLOAD || state.step == DeployStep.TRANSFER) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.sp_cancel)) }
                }
            }
        }
    }

    state.error?.let { item { Text(stringResource(R.string.sp_dep_error, it), color = MaterialTheme.colorScheme.error) } }
    state.stage?.let { item { StageCard(it, state.busy, onReboot) } }
    state.install?.let { item { InstallCard(it) } }

    state.catalog?.let { archive ->
        item {
            Column {
                Text(stringResource(R.string.sp_dep_catalog, archive.request.version, archive.request.arch), fontWeight = FontWeight.Bold)
                Text(
                    stringResource(if (archive.checksumVerified) R.string.sp_dep_checksum_ok else R.string.sp_dep_checksum_missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (archive.checksumVerified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
        }
        val available = PackageCatalog.notInstalled(archive.packages, state.installed)
        if (available.isEmpty()) item { Text(stringResource(R.string.sp_dep_nothing)) }
        items(available, key = { it.fileName }) { p ->
            Card(Modifier.fillMaxWidth().clickable(enabled = !state.busy) { onToggle(p.name) }) {
                Row(Modifier.padding(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = p.name in selected, onCheckedChange = { onToggle(p.name) }, enabled = !state.busy)
                    Column {
                        Text(p.name, fontWeight = FontWeight.Bold)
                        Text("${p.fileName} · ${p.sizeBytes / 1024} KiB", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (available.isNotEmpty()) item {
            Button(onClick = onTransfer, enabled = !state.busy && selected.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sp_dep_transfer))
            }
        }
    }

    if (state.pendingFiles.isNotEmpty()) {
        item { Text(stringResource(R.string.sp_dep_pending), fontWeight = FontWeight.Bold) }
        items(state.pendingFiles.keys.toList(), key = { "pending-$it" }) { name ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { onDelete(name) }, enabled = !state.busy) { Text(stringResource(R.string.sp_dep_delete)) }
            }
        }
    }
}

@Composable
private fun StageCard(result: StageResult, busy: Boolean, onReboot: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            val ftpLeft: Boolean
            when (result) {
                is StageResult.Staged -> {
                    ftpLeft = result.ftpLeftEnabled
                    Text(stringResource(R.string.sp_dep_staged), color = MaterialTheme.colorScheme.primary)
                    Button(onClick = onReboot, enabled = !busy) { Text(stringResource(R.string.sp_dep_reboot)) }
                }
                is StageResult.Failed -> {
                    ftpLeft = result.ftpLeftEnabled
                    Text(stringResource(R.string.sp_dep_failed_at, stringResource(stepLabel(result.step))), color = MaterialTheme.colorScheme.error)
                    Text(failureText(result.reason))
                    if (result.leftoverFiles.isNotEmpty()) Text(stringResource(R.string.sp_dep_leftover, result.leftoverFiles.joinToString()), color = MaterialTheme.colorScheme.error)
                }
            }
            if (ftpLeft) Text(stringResource(R.string.sp_dep_ftp_left), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun InstallCard(result: InstallResult) {
    val ok = result == InstallResult.Installed
    val text = when (result) {
        InstallResult.Installed -> stringResource(R.string.sp_dep_installed)
        is InstallResult.NotStarted -> stringResource(R.string.sp_dep_not_started) + "\n" + failureText(result.reason)
        is InstallResult.RouterNotBack -> stringResource(R.string.sp_dep_not_back, result.message)
        InstallResult.RebootNotConfirmed -> stringResource(R.string.sp_dep_no_reboot)
        is InstallResult.NotInstalled -> stringResource(R.string.sp_dep_not_installed, result.missing.joinToString()) +
            result.logLines.joinToString("") { "\n$it" }
    }
    Card(Modifier.fillMaxWidth()) {
        Text(text, Modifier.padding(Dimens.SpaceMD), color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun failureText(reason: DeployFailure): String = when (reason) {
    is DeployFailure.Blocked -> stringResource(
        when (reason.block) {
            InstallBlock.ALREADY_INSTALLED -> R.string.sp_dep_block_installed
            InstallBlock.NOT_ENOUGH_SPACE -> R.string.sp_dep_block_space
            InstallBlock.SPACE_UNKNOWN -> R.string.sp_dep_block_space_unknown
            InstallBlock.NOTHING_SELECTED -> R.string.sp_dep_block_nothing
        }
    )
    DeployFailure.RouterChanged -> stringResource(R.string.sp_dep_router_changed)
    DeployFailure.FtpDisabled -> stringResource(R.string.sp_dep_ftp_disabled)
    DeployFailure.FtpNotEnabled -> stringResource(R.string.sp_dep_ftp_failed)
    is DeployFailure.Error -> reason.message
    is DeployFailure.FileMismatch -> stringResource(R.string.sp_dep_file_mismatch, reason.fileName)
}

@StringRes
private fun stepLabel(step: DeployStep): Int = when (step) {
    DeployStep.PREFLIGHT -> R.string.sp_step_preflight
    DeployStep.DOWNLOAD -> R.string.sp_step_download
    DeployStep.ENABLE_FTP -> R.string.sp_step_enable_ftp
    DeployStep.TRANSFER -> R.string.sp_step_transfer
    DeployStep.VERIFY_FILES -> R.string.sp_step_verify_files
    DeployStep.RESTORE_FTP -> R.string.sp_step_restore_ftp
    DeployStep.REBOOT -> R.string.sp_step_reboot
    DeployStep.RECONNECT -> R.string.sp_step_reconnect
    DeployStep.VERIFY_INSTALL -> R.string.sp_step_verify_install
}
