package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import ps.mgtik.hotspot.ui.theme.Dimens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MgtikTabs(
    titles: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (titles.isEmpty()) return
    val selected = selectedIndex.coerceIn(0, titles.lastIndex)
    PrimaryScrollableTabRow(selectedTabIndex = selected, modifier = modifier, edgePadding = Dimens.SpaceLG) {
        titles.forEachIndexed { index, title ->
            Tab(selected = index == selected, onClick = { onSelect(index) }, text = { Text(title) })
        }
    }
}

data class MgtikMenuAction(
    val label: String,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

/** القائمة المنبثقة الموحدة. */
@Composable
fun MgtikOverflowMenu(actions: List<MgtikMenuAction>, contentDescription: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = contentDescription)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = {
                        Text(
                            action.label,
                            color = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    enabled = action.enabled,
                    onClick = { open = false; action.onClick() }
                )
            }
        }
    }
}
