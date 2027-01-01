package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.screens.modules.CenterCard
import ps.mgtik.hotspot.data.tethering.LiveUser
import ps.mgtik.hotspot.data.tethering.TetherAlertEntity
import ps.mgtik.hotspot.data.tethering.TetherLogEntity
import ps.mgtik.hotspot.domain.tethering.*

/** مستخدم متصل مع سياسته الفعلية ومصدرها. */
@Composable
internal fun LiveUserCard(
    s: LiveUser,
    decision: EffectiveDecision,
    selected: Boolean,
    onSelect: (Boolean) -> Unit,
    onAction: () -> Unit,
    onDisconnect: () -> Unit,
    onHistory: () -> Unit,
    onDevice: () -> Unit
) {
    CenterCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(selected, onSelect)
                Text(s.user.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(if (decision.featureDisabled) stringResource(R.string.teth_disabled) else actionLabel(decision.action))
            }
            Text(listOfNotNull(sourceLabel(s.user.source), s.profile, s.ip, s.mac).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            if (s.blockedOnRouter) Text(stringResource(R.string.teth_blocked_now), color = MaterialTheme.colorScheme.error)
            val winner = decision.winner
            Text(
                if (winner == null) stringResource(R.string.teth_why_default)
                else stringResource(R.string.teth_why_policy, winner.name, levelLabel(winner.target.level)),
                style = MaterialTheme.typography.bodySmall
            )
            if (decision.detects) {
                val suspicion = SuspicionScorer.score(s.evidence)
                Text(suspicionLabel(suspicion.level.name) + indicatorText(suspicion.indicators.map { it.name }))
            }
            Row {
                TextButton(onClick = onAction) { Text(stringResource(R.string.teth_action)) }
                TextButton(onClick = onDisconnect) { Text(stringResource(R.string.teth_disconnect)) }
                TextButton(onClick = onHistory) { Text(stringResource(R.string.teth_history)) }
            }
            TextButton(onClick = onDevice) { Text(stringResource(R.string.dac_open_device)) }
        }
    }
}

@Composable
internal fun AlertCard(a: TetherAlertEntity, onAction: () -> Unit, onHandled: () -> Unit, onDevice: () -> Unit) {
    CenterCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(a.username + " · " + suspicionLabel(a.level), style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(sourceLabel(AccountSource.valueOf(a.source)), a.profile, a.ip, formatTime(a.detectedAtMs)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall
            )
            Text(indicatorText(a.indicators.split(",")))
            TextButton(onClick = onDevice) { Text(stringResource(R.string.dac_open_device)) }
            Text(stringResource(R.string.teth_applied, actionLabel(TetherAction.valueOf(a.action))))
            if (a.handled) Text(stringResource(R.string.teth_handled))
            else {
                Text(stringResource(R.string.teth_suggestion), style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = onAction) { Text(stringResource(R.string.teth_action)) }
                    TextButton(onClick = onHandled) { Text(stringResource(R.string.teth_mark_handled)) }
                }
            }
        }
    }
}

/** إجراء مباشر لمستخدم أو أكثر، مع المدة والملاحظة. */
@Composable
internal fun DecideDialog(users: List<UserRef>, onDismiss: () -> Unit, onConfirm: (TetherAction?, Int, String) -> Unit) {
    var action by remember { mutableStateOf<TetherAction?>(TetherAction.MONITOR) }
    var days by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(users.singleOrNull()?.name ?: stringResource(R.string.teth_selected, users.size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chips(listOf<TetherAction?>(null) + TetherAction.entries, action, { a ->
                    if (a == null) stringResource(R.string.teth_inherit) else actionLabel(a)
                }) { action = it }
                action?.let { Text(actionHelp(it), style = MaterialTheme.typography.bodySmall) }
                if (action != null) {
                    Chips(listOf(0, 1, 7, 30), days, {
                        if (it == 0) stringResource(R.string.teth_permanent) else stringResource(R.string.teth_days, it)
                    }) { days = it }
                    OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.teth_note)) })
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(action, days, note.trim()) }) { Text(stringResource(R.string.teth_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.teth_cancel)) } }
    )
}

@Composable
internal fun LogLine(entry: TetherLogEntity) {
    val kind = stringResource(when (entry.kind) {
        "CREATE" -> R.string.teth_log_create
        "DELETE" -> R.string.teth_log_delete
        "EXPIRE" -> R.string.teth_expired
        "DISCONNECT" -> R.string.teth_disconnect
        else -> R.string.teth_log_update
    })
    val action = TetherAction.entries.firstOrNull { it.name == entry.action }?.let { " · " + actionLabel(it) }.orEmpty()
    Text("${formatTime(entry.atMs)} · $kind · ${entry.policyName}$action", style = MaterialTheme.typography.bodySmall)
}

private fun formatTime(ms: Long): String = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(ms))

@Composable
private fun suspicionLabel(level: String) = stringResource(when (level) {
    "HIGH" -> R.string.teth_sus_high
    "MEDIUM" -> R.string.teth_sus_medium
    "LOW" -> R.string.teth_sus_low
    "NORMAL" -> R.string.teth_sus_normal
    else -> R.string.teth_sus_unknown
})

@Composable
private fun indicatorText(indicators: List<String>): String {
    val names = indicators.mapNotNull {
        when (it) {
            "DECREMENTED_TTL" -> stringResource(R.string.teth_ind_ttl)
            "MIXED_TTL" -> stringResource(R.string.teth_ind_mixed)
            "MANY_CONNECTIONS" -> stringResource(R.string.teth_ind_conns)
            else -> null
        }
    }
    return if (names.isEmpty()) "" else " — " + names.joinToString("، ")
}
