@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors

/** عناصر عرض شاشات مركز البرودباند: إطار الشاشة، الحبات الملونة، البلاطات والصفوف. بلا أي منطق. */

internal enum class BbTone { INFO, SUCCESS, NEUTRAL, WARNING, DANGER }

@Composable
private fun toneColors(tone: BbTone): Pair<Color, Color> {
    val ext = LocalMgtikExtendedColors.current
    val scheme = MaterialTheme.colorScheme
    return when (tone) {
        BbTone.INFO -> ext.infoContainer to ext.onInfoContainer
        BbTone.SUCCESS -> ext.successContainer to ext.onSuccessContainer
        BbTone.NEUTRAL -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
        BbTone.WARNING -> ext.warningContainer to ext.onWarningContainer
        BbTone.DANGER -> scheme.errorContainer to scheme.onErrorContainer
    }
}

@Composable
internal fun BbPill(text: String, tone: BbTone) {
    val (bg, fg) = toneColors(tone)
    Surface(shape = RoundedCornerShape(50), color = bg, contentColor = fg) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}

/** مرشح على شكل حبة ملونة؛ المحدد له إطار. */
@Composable
internal fun BbFilterPill(text: String, tone: BbTone, selected: Boolean, onClick: () -> Unit) {
    val (bg, fg) = toneColors(tone)
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = bg, contentColor = fg,
        border = if (selected) BorderStroke(2.dp, fg) else null) {
        Text(text, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

/** شاشة المركز: شريط رجوع وتحديث، ثم إطار مستدير يضم المحتوى. العنوان داخل المحتوى ([BbHeading]). */
@Composable
internal fun BbScreen(onBack: () -> Unit, busy: Boolean, refresh: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(topBar = {
        MgtikTopAppBar(
            title = {},
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { IconButton(onClick = refresh, enabled = !busy) { Icon(Icons.Default.Refresh, "تحديث") } }
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
internal fun BbHeading(title: String, pill: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (pill != null) BbPill(pill, BbTone.NEUTRAL)
    }
}

@Composable
internal fun BbSectionTitle(text: String) =
    Text(text, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

/** بطاقة بإطار رمادي فاتح. */
@Composable
internal fun BbPanel(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

/** رقم كبير وتحته وصفه؛ null = «—» (لم يُقرأ)، لا صفر مختلقاً. */
@Composable
internal fun BbMetric(label: String, value: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value ?: "—", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** بلاطة رمادية مملوءة: قيمة مع وصف. */
@Composable
internal fun BbValueTile(label: String, value: String?, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Surface(
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        BbMetric(label, value, Modifier.padding(14.dp).fillMaxWidth())
    }
}

/** بلاطة إجراء: أيقونة فوق عنوان. */
@Composable
internal fun BbActionTile(label: String, icon: ImageVector, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(18.dp), modifier = modifier,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(Modifier.padding(vertical = 14.dp, horizontal = 6.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null)
            Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

/** صف تنقل: أيقونة، عنوان ووصف، وسهم. */
@Composable
internal fun BbNavRow(title: String, subtitle: String, icon: ImageVector, count: String? = null, onClick: () -> Unit) {
    BbPanel(onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (count != null) Text(count, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            BbChevron()
        }
    }
}

/** ينعكس تلقائياً في العربية فيشير إلى اليسار. */
@Composable
internal fun BbChevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun BbInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value.ifBlank { "—" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
    }
}
