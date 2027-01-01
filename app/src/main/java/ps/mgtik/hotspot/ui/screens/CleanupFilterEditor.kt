package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.cleanup.*
import ps.mgtik.hotspot.ui.theme.Dimens

/** إجراءات محرر شرط واحد: يُستعمل من شاشة التنظيف اليدوي ومن محرر المجدول (محرر واحد للفلاتر، لا نسخة موازية). */
class ConditionActions(
    val onField: (Int, CleanupField) -> Unit,
    val onOp: (Int, CleanupOp) -> Unit,
    val onText: (Int, String) -> Unit,
    val onDataUnit: (Int, DataUnit) -> Unit,
    val onSpanUnit: (Int, SpanUnit) -> Unit,
    val onRemove: (Int) -> Unit
)

@Composable
internal fun ConditionEditor(d: ConditionDraft, invalid: Boolean, target: CleanupTarget, a: ConditionActions, busy: Boolean) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Picker(options = CleanupCompatibility.fieldsFor(target), selected = d.field, enabled = !busy, label = { stringResource(cleanupFieldRes(it)) }, modifier = Modifier.weight(1f)) { a.onField(d.id, it) }
            Picker(options = CleanupOps.allowed(d.field), selected = d.op, enabled = !busy, label = { stringResource(cleanupOpRes(it)) }) { a.onOp(d.id, it) }
            IconButton(onClick = { a.onRemove(d.id) }, enabled = !busy) { Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.umc_remove_condition)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            if (d.op.needsValue) when (d.field.type) {
                FieldType.STATE -> Picker(options = d.field.stateValues, selected = d.text, enabled = !busy, label = { v -> cleanupStateRes(v)?.let { stringResource(it) } ?: v }, modifier = Modifier.weight(1f)) { a.onText(d.id, it) }
                else -> OutlinedTextField(
                    value = d.text, onValueChange = { a.onText(d.id, it) }, enabled = !busy, singleLine = true, isError = invalid,
                    label = { Text(stringResource(R.string.umc_value)) },
                    placeholder = when {
                        d.field.type == FieldType.TIME -> ({ Text(stringResource(R.string.umc_value_time_hint)) })
                        d.op == CleanupOp.IN -> ({ Text(stringResource(R.string.umc_value_list_hint)) })
                        else -> null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = if (d.field.type == FieldType.TEXT || d.field.type == FieldType.TIME) KeyboardType.Text else KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }
            when (d.field.type) {
                FieldType.BYTES -> Picker(options = DataUnit.entries.toList(), selected = d.dataUnit, enabled = !busy, label = { stringResource(cleanupDataUnitRes(it)) }) { a.onDataUnit(d.id, it) }
                FieldType.SECONDS -> Picker(options = SpanUnit.entries.toList(), selected = d.spanUnit, enabled = !busy, label = { stringResource(cleanupSpanUnitRes(it)) }) { a.onSpanUnit(d.id, it) }
                else -> Unit
            }
        }
    }
}

@Composable
internal fun <T> Picker(
    options: List<T>, selected: T, enabled: Boolean, label: @Composable (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, enabled = enabled) { Text(label(selected), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(label(o)) }, onClick = { open = false; onSelect(o) }) }
        }
    }
}

/** أقسام المنشئ الثلاثة؛ مشتركة بين التنظيف اليدوي ومحرر المجدول. */
@Composable
internal fun ConditionSections(
    drafts: List<ConditionDraft>, invalid: List<Int>, target: CleanupTarget, a: ConditionActions, busy: Boolean,
    onAdd: (DraftGroup) -> Unit
) {
    DraftGroup.entries.forEach { group ->
        Text(
            stringResource(
                when (group) {
                    DraftGroup.ALL -> R.string.umc_group_all
                    DraftGroup.ANY -> R.string.umc_group_any
                    DraftGroup.EXCLUDE -> R.string.umc_group_exclude
                }
            ),
            fontWeight = FontWeight.Bold
        )
        drafts.forEachIndexed { index, d -> if (d.group == group) key(d.id) { ConditionEditor(d, index in invalid, target, a, busy) } }
        TextButton(onClick = { onAdd(group) }, enabled = !busy) {
            Icon(Icons.Default.Add, contentDescription = null)
            Text(stringResource(R.string.umc_add_condition))
        }
    }
}
