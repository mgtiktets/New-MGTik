@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens.modules

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import ps.mgtik.hotspot.ui.designsystem.MgtikPanel
import ps.mgtik.hotspot.ui.designsystem.MgtikSectionHeader
import ps.mgtik.hotspot.ui.designsystem.mgtikAdaptiveHorizontalPadding

/** لون واحد للوظائف العادية، ولون تحذيري للوظائف التي تحذف بيانات وللأعطال الحرجة. */
enum class CenterTone { NORMAL, DANGER }

/** [metric] و[status] نصّان جاهزان من بيانات مقروءة فعلاً؛ null = لا يُعرض شيء (لا أصفار مختلقة). */
data class CenterCard(
    @StringRes val title: Int,
    @StringRes val description: Int,
    val icon: ImageVector,
    val route: String,
    val metric: String? = null,
    val status: String? = null,
    val tone: CenterTone = CenterTone.NORMAL
)

data class CenterGroup(@StringRes val title: Int, val cards: List<CenterCard>)

data class CenterAction(@StringRes val label: Int, val icon: ImageVector, val onClick: () -> Unit)

/**
 * الشاشة الرئيسية الموحّدة للمراكز بتسلسل ثابت: شريط حالة واحد، ثم الإجراء الأساسي، ثم بطاقات كبيرة للوظائف اليومية [main]،
 * ثم بلاطات صغيرة للوظائف الأقل استخداماً [more]. بطاقتا الصف الواحد متساويتا الارتفاع.
 */
@Composable
fun CenterHomeScreen(
    @StringRes title: Int,
    main: List<CenterCard>,
    more: List<CenterGroup>,
    onOpen: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    primary: CenterAction? = null,
    secondary: CenterAction? = null,
    header: (@Composable () -> Unit)? = null,
    banner: (@Composable () -> Unit)? = null
) {
    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(title)) },
            navigationIcon = onBack?.let { back -> { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } } }
        )
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = mgtikAdaptiveHorizontalPadding(), vertical = Dimens.SpaceMD),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            if (header != null) item { header() }
            if (banner != null) item { banner() }
            if (primary != null) item {
                MgtikButton(text = stringResource(primary.label), onClick = primary.onClick,
                    modifier = Modifier.fillMaxWidth().height(Dimens.ButtonHeightLarge), icon = primary.icon)
            }
            if (secondary != null) item {
                OutlinedButton(onClick = secondary.onClick, modifier = Modifier.fillMaxWidth().height(Dimens.ButtonHeightLarge)) {
                    Icon(secondary.icon, contentDescription = null)
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(secondary.label))
                }
            }
            items(main.chunked(2)) { pair -> CardRow(pair) { c, m -> MainCard(c, m) { onOpen(c.route) } } }
            more.forEach { group ->
                item {
                    MgtikSectionHeader(title = stringResource(group.title), modifier = Modifier.padding(top = Dimens.SpaceSM))
                }
                items(group.cards.chunked(2)) { pair -> CardRow(pair) { c, m -> SmallTile(c, m) { onOpen(c.route) } } }
            }
        }
    }
}

/** شريط الحالة الوحيد أعلى المركز. */
@Composable
fun CenterBanner(text: String, content: (@Composable () -> Unit)? = null) {
    MgtikPanel(modifier = Modifier.fillMaxWidth(), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Text(text, style = MaterialTheme.typography.titleSmall)
        content?.invoke()
    }
}

@Composable
private fun CardRow(pair: List<CenterCard>, card: @Composable (CenterCard, Modifier) -> Unit) {
    if (pair.size == 1) {
        card(pair.single(), Modifier.fillMaxWidth())
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            pair.forEach { card(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

@Composable
private fun toneColor(t: CenterTone): Color = when (t) {
    CenterTone.NORMAL -> MaterialTheme.colorScheme.primary
    CenterTone.DANGER -> MaterialTheme.colorScheme.error
}

@Composable
private fun MainCard(c: CenterCard, modifier: Modifier, onClick: () -> Unit) {
    val tint = toneColor(c.tone)
    MgtikCard(onClick = onClick, modifier = modifier.heightIn(min = 140.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Icon(c.icon, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
            c.metric?.let { Text(it, style = MaterialTheme.typography.headlineSmall, color = tint, fontWeight = FontWeight.Bold) }
        }
        Text(stringResource(c.title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(stringResource(c.description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        c.status?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
    }
}

@Composable
private fun SmallTile(c: CenterCard, modifier: Modifier, onClick: () -> Unit) {
    MgtikCard(onClick = onClick, modifier = modifier.heightIn(min = Dimens.MinTouchTarget + Dimens.SpaceLG)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Icon(c.icon, contentDescription = null, tint = toneColor(c.tone), modifier = Modifier.size(22.dp))
            Column {
                Text(stringResource(c.title), style = MaterialTheme.typography.labelLarge)
                (c.metric ?: c.status)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
            }
        }
    }
}
