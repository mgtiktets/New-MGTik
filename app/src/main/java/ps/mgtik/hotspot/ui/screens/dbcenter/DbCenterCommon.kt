package ps.mgtik.hotspot.ui.screens.dbcenter

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.dbcenter.*
import ps.mgtik.hotspot.ui.theme.Dimens
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun isArabicUi(): Boolean = LocalConfiguration.current.locales[0].language == "ar"

@Composable
fun LText.text(): String = pick(isArabicUi())

fun formatBytes(b: Long): String {
    if (b < 1024) return "$b B"
    val kb = b / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024)
}

fun formatTime(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))
fun formatDuration(ms: Long): String = if (ms < 1000) "$ms ms" else String.format(Locale.US, "%.1f s", ms / 1000.0)
fun formatCount(n: Long): String = String.format(Locale.US, "%,d", n)

@Composable
fun dbName(id: DbId): String = stringResource(when (id) { DbId.CACHE -> R.string.dbc_db_cache; DbId.CORE -> R.string.dbc_db_core; DbId.OPS -> R.string.dbc_db_ops; DbId.NETWORK -> R.string.dbc_db_network; DbId.TETHERING -> R.string.teth_title; DbId.ACCESS -> R.string.dac_title })

@Composable
fun dbRole(id: DbId): String = stringResource(when (id) { DbId.CACHE -> R.string.dbc_role_cache; DbId.CORE -> R.string.dbc_role_core; DbId.OPS -> R.string.dbc_role_ops; DbId.NETWORK -> R.string.dbc_role_network; DbId.TETHERING -> R.string.teth_db_role; DbId.ACCESS -> R.string.dac_db_role })

@Composable
fun classLabel(c: DataClass?): String = stringResource(when (c) {
    DataClass.REBUILDABLE_MIRROR -> R.string.dbc_class_mirror
    DataClass.TRANSIENT_LOG -> R.string.dbc_class_transient
    DataClass.OPERATIONAL_HISTORY -> R.string.dbc_class_history
    DataClass.PENDING_WORK -> R.string.dbc_class_pending
    DataClass.IRREPLACEABLE -> R.string.dbc_class_irreplaceable
    null -> R.string.dbc_class_unknown
})

@Composable
fun classColor(c: DataClass?): Color = when (c) {
    DataClass.REBUILDABLE_MIRROR -> MaterialTheme.colorScheme.tertiary
    DataClass.TRANSIENT_LOG -> MaterialTheme.colorScheme.secondary
    DataClass.OPERATIONAL_HISTORY -> MaterialTheme.colorScheme.primary
    DataClass.PENDING_WORK -> MaterialTheme.colorScheme.error
    DataClass.IRREPLACEABLE -> MaterialTheme.colorScheme.inversePrimary
    null -> MaterialTheme.colorScheme.outline
}

@Composable
fun severityColor(s: Severity): Color = when (s) {
    Severity.CRITICAL -> MaterialTheme.colorScheme.error
    Severity.WARNING -> MaterialTheme.colorScheme.tertiary
    Severity.INFO -> MaterialTheme.colorScheme.primary
}

/** شريط نسبة بسيط (لا مكتبة رسوم): يستعمل فقط حيث تضيف النسبة معنى. */
@Composable
fun RatioBar(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Int = 8) {
    Box(modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(Dimens.RadiusFull)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0.02f, 1f)).clip(RoundedCornerShape(Dimens.RadiusFull)).background(color))
    }
}

@Composable
fun Chip(text: String, color: Color = MaterialTheme.colorScheme.primary, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.SemiBold,
        modifier = modifier.clip(RoundedCornerShape(Dimens.RadiusFull)).background(color.copy(alpha = 0.12f)).padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXXS)
    )
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) { Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), content = content) }
}

@Composable
fun KeyValue(k: String, v: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(v, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

/** اختيار جداول متعدد (للنسخ الانتقائي والاستعادة الجزئية والتصدير). الفارغ = لا اختيار. */
@Composable
fun TablePickerDialog(
    title: String, db: DbId, tables: List<String>, initial: Set<String>, confirmLabel: String,
    onDismiss: () -> Unit, onConfirm: (Set<String>) -> Unit
) {
    var sel by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(initial) }
    val ar = isArabicUi()
    ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(tables.size) { i ->
                    val t = tables[i]; val p = TableCatalog.profile(db, t)
                    Row(Modifier.fillMaxWidth().clickable { sel = if (t in sel) sel - t else sel + t }.padding(vertical = Dimens.SpaceXS), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(t in sel, onCheckedChange = { sel = if (it) sel + t else sel - t })
                        Column(Modifier.weight(1f)) {
                            Text(p?.title?.pick(ar) ?: t, style = MaterialTheme.typography.bodyMedium)
                            Text(t, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                        if (p?.protection == Protection.PROTECTED) Chip(stringResource(R.string.dbc_protected), MaterialTheme.colorScheme.outline)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(sel) }, enabled = sel.isNotEmpty()) { Text(confirmLabel) } },
        dismissButton = {
            Row {
                TextButton(onClick = { sel = if (sel.size == tables.size) emptySet() else tables.toSet() }) { Text(stringResource(R.string.dbc_select_all)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.dbc_cancel)) }
            }
        }
    )
}
