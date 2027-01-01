package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.MgtikAction
import ps.mgtik.hotspot.ui.designsystem.MgtikActionSheet
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.HotspotBulkProgress

/** صف مرشّح: «الكل» (مفتاح فارغ) ثم الخيارات؛ المحدَّد يُنقر ثانيةً فيعود إلى «الكل». */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterChipsRow(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    if (options.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            FilterChip(selected = selected.isEmpty(), onClick = { onSelect("") }, label = { Text(stringResource(R.string.hfilt_all)) })
            options.forEach { (key, text) ->
                FilterChip(selected = selected == key, onClick = { onSelect(if (selected == key) "" else key) }, label = { Text(text) })
            }
        }
    }
}

/**
 * شريط الإجراءات الجماعية أسفل القائمة (نفس نمط S16): إلغاء، عدد المحدد، تحديد الكل، وزر «إجراءات» واحد يفتح ورقة بكل الإجراءات
 * (الحسّاس منها بالأحمر) بدل صفّ أزرار متراصّ. يعرض التقدم الفعلي أثناء التنفيذ. لا حشوة نظام هنا: الـ Scaffold يعالجها.
 */
@Composable
internal fun BulkBar(
    selectedCount: Int, visibleCount: Int, progress: HotspotBulkProgress?,
    onSelectAll: () -> Unit, onClear: () -> Unit, actions: List<MgtikAction>
) {
    var open by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = Dimens.SpaceMD, vertical = Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            if (progress != null) {
                LinearProgressIndicator(progress = { if (progress.total == 0) 0f else progress.done / progress.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.hbulk_progress_fmt, progress.done, progress.total), style = MaterialTheme.typography.labelMedium)
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    IconButton(onClick = onClear) { Icon(Icons.Default.Close, stringResource(R.string.hbulk_clear)) }
                    Text(stringResource(R.string.hbulk_selected_fmt, selectedCount), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (selectedCount < visibleCount) MgtikButton(stringResource(R.string.hbulk_select_all_fmt, visibleCount), onSelectAll, style = MgtikButtonStyle.Text)
                    MgtikButton(stringResource(R.string.hui_bulk_actions), { open = true }, enabled = selectedCount > 0 && actions.isNotEmpty())
                }
            }
        }
    }
    if (open) MgtikActionSheet(
        title = stringResource(R.string.hbulk_selected_fmt, selectedCount), subtitle = null,
        actions = actions, onDismiss = { open = false }
    )
}

/** اختيار Profile من الموجودة فعلياً على الراوتر لتطبيقها على المحددين (تأكيد منفصل بعده). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ProfilePickerSheet(profiles: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.hbulk_pick_profile), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                profiles.forEach { n -> FilterChip(selected = chosen == n, onClick = { chosen = n }, label = { Text(n) }) }
            }
            MgtikButton(stringResource(R.string.hbulk_apply), { chosen?.let(onPick) }, modifier = Modifier.fillMaxWidth(), enabled = chosen != null)
        }
    }
}
