package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.ui.viewmodel.GovernanceScheduleViewModel
import java.text.DateFormat
import java.util.Date

@Composable
internal fun GovernanceSchedule(viewModel: GovernanceScheduleViewModel = hiltViewModel()) {
    var settings by remember { mutableStateOf(viewModel.read()) }
    fun apply(enabled: Boolean, hours: Int) {
        viewModel.schedule(enabled, hours)
        settings = viewModel.read()
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("لقطة دورية وتنبيه بالتغييرات", Modifier.weight(1f))
            Switch(checked = settings.enabled, onCheckedChange = { apply(it, settings.hours) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(6, 12, 24).forEach { h ->
                FilterChip(selected = settings.hours == h, onClick = { apply(settings.enabled, h) }, label = { Text("كل $h ساعة") })
            }
        }
        Text(
            if (settings.lastRunMs == 0L) "لم يُنفَّذ بعد."
            else "آخر تنفيذ ${DateFormat.getDateTimeInstance().format(Date(settings.lastRunMs))}: ${settings.lastResult}"
        )
        Text(
            "الوقت تقريبي، فنظام Android قد يؤخر المهمة. يقرأ من الراوتر فقط، ويحتفظ بآخر 30 لقطة مجدولة. اللقطات اليدوية لا تُحذف.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
