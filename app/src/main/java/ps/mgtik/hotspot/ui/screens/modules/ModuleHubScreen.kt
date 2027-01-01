package ps.mgtik.hotspot.ui.screens.modules

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.Surface
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import ps.mgtik.hotspot.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens

data class HubEntry(@StringRes val label: Int, val icon: ImageVector, val route: String)
data class HubSection(@StringRes val title: Int, val entries: List<HubEntry>)

/** مؤشر أعلى الوحدة؛ null = لم يُقرأ بعد (يظهر «—» لا صفراً). [route] يجعله قابلاً للفتح. */
data class HubStat(@StringRes val label: Int, val value: Int?, val route: String? = null)

/** هيكل مشترك مرن: مؤشرات، ثم حالة الوحدة، ثم إجراؤها الأساسي، ثم أقسامها كقوائم مجمّعة. */
@Composable
fun ModuleHubScreen(
    @StringRes title: Int,
    sections: List<HubSection>,
    onOpen: (String) -> Unit,
    stats: List<HubStat> = emptyList(),
    onBack: (() -> Unit)? = null,
    primary: HubEntry? = null,
    header: (@Composable ColumnScope.() -> Unit)? = null
) {
    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(title)) },
            navigationIcon = onBack?.let { back -> { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } } }
        )
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            if (stats.isNotEmpty()) item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.height(IntrinsicSize.Min)) {
                        stats.forEachIndexed { i, stat ->
                            if (i > 0) VerticalDivider(Modifier.padding(vertical = Dimens.SpaceMD))
                            Column(
                                Modifier.weight(1f).fillMaxHeight()
                                    .clickable(enabled = stat.route != null) { stat.route?.let(onOpen) }
                                    .padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceLG),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(stat.value?.toString() ?: "—", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    stringResource(stat.label), style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
            if (header != null) item { Column(content = header) }
            if (primary != null) item {
                Button(onClick = { onOpen(primary.route) }, modifier = Modifier.fillMaxWidth().height(Dimens.ButtonHeightLarge)) {
                    Icon(primary.icon, contentDescription = null)
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(primary.label))
                }
            }
            items(sections) { section ->
                Column {
                    Text(
                        stringResource(section.title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = Dimens.SpaceSM)
                    )
                    // شبكة بلاطات من عمودين: كل وظيفة هدف لمس كبير يُلتقط بنظرة
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)) {
                        section.entries.chunked(2).forEach { pair ->
                            Row(
                                Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)
                            ) {
                                pair.forEach { entry ->
                                    HubTile(entry, Modifier.weight(1f).fillMaxHeight()) { onOpen(entry.route) }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HubTile(entry: HubEntry, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Box(
                Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center
            ) {
                Icon(entry.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(stringResource(entry.label), style = MaterialTheme.typography.titleSmall)
        }
    }
}
