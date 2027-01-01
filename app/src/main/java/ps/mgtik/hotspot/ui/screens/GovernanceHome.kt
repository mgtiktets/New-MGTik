package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors

/** صفحات المركز؛ كل بطاقة شاشة مستقلة. */
internal enum class GovernancePage(val title: String, val subtitle: String, val icon: ImageVector, val tint: Tint) {
    SNAPSHOTS("اللقطات", "حفظ تكوين الراوتر وإدارة اللقطات", Icons.Default.PhotoCamera, Tint.BLUE),
    COMPARE("المقارنة", "الفروقات بين لقطتين", Icons.AutoMirrored.Filled.CompareArrows, Tint.BLUE),
    HISTORY("سجل التغييرات", "ماذا تغيّر ومن نفّذه", Icons.Default.History, Tint.GREEN),
    INSPECTION("فحص التكوين", "أمان الخدمات واتساق الإعدادات", Icons.Default.Security, Tint.GREEN),
    HEALTH("صحة الراوتر", "المعالج والذاكرة والتخزين والواجهات", Icons.Default.MonitorHeart, Tint.AMBER),
    REPORT("تقارير الصيانة", "تقرير محفوظ ومقارنته بالسابق", Icons.Default.Assessment, Tint.AMBER),
    BACKUP("النسخ والاستعادة", "يفتح مركز النسخ الاحتياطي", Icons.Default.Backup, Tint.PURPLE),
    CHANGES("إدارة التغييرات", "طلبات وتحليل المخاطر والتبعيات", Icons.AutoMirrored.Filled.Rule, Tint.PURPLE),
    SCHEDULE("الفحص المجدول", "لقطة دورية وتنبيه بالتغييرات", Icons.Default.Schedule, Tint.GREEN);

    enum class Tint { BLUE, GREEN, AMBER, PURPLE }
}

@Composable
private fun tintColor(t: GovernancePage.Tint): Color = when (t) {
    GovernancePage.Tint.BLUE -> LocalMgtikExtendedColors.current.info
    GovernancePage.Tint.GREEN -> LocalMgtikExtendedColors.current.success
    GovernancePage.Tint.AMBER -> LocalMgtikExtendedColors.current.warning
    GovernancePage.Tint.PURPLE -> MaterialTheme.colorScheme.tertiary
}

/** [stats] سطر المؤشر أو الحالة لكل بطاقة، من بيانات محفوظة فعلاً. */
@Composable
internal fun GovernanceHome(
    stats: Map<GovernancePage, String>,
    busy: Boolean,
    onCard: (GovernancePage) -> Unit,
    onCapture: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceMD),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("مركز الحوكمة", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Surface(shape = RoundedCornerShape(50), color = LocalMgtikExtendedColors.current.successContainer) {
                Text(
                    "لا يعدّل الراوتر", Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium, color = LocalMgtikExtendedColors.current.onSuccessContainer
                )
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            items(GovernancePage.entries.toList(), key = { it.name }) { page ->
                val tint = tintColor(page.tint)
                Card(
                    onClick = { onCard(page) },
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = tint.copy(alpha = 0.13f)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp)
                ) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                        Icon(page.icon, null, tint = tint, modifier = Modifier.size(28.dp))
                        Text(page.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(page.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        stats[page]?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding))
        Row(Modifier.fillMaxWidth().padding(vertical = Dimens.SpaceSM), horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = onCapture, enabled = !busy) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.AddAPhoto, null, Modifier.size(24.dp))
                    Text("لقطة جديدة", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
