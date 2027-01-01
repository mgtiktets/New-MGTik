package ps.mgtik.hotspot.ui.screens.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.files.RouterFile
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.screens.FileEditor
import ps.mgtik.hotspot.ui.screens.clearEditorDraft
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.OpenFile

/**
 * محتوى السكربت: معاينة قصيرة، والتحرير في محرر مدير الملفات نفسه (تلوين، تراجع، بحث واستبدال، إكمال،
 * فحص الأقواس، مراجعة الفرق). المحرر لا يحفظ ولا ينشر؛ يعيد النص إلى النموذج فقط.
 */
@Composable
internal fun ScriptCodeField(scriptKey: String, name: String, content: String, onContent: (String) -> Unit) {
    var editing by rememberSaveable(scriptKey) { mutableStateOf(false) }
    val context = LocalContext.current
    // الامتداد rsc يفعّل في المحرر أدوات السكربتات
    val path = "scripts/$scriptKey/${name.replace('/', '_').ifBlank { "script" }}.rsc"

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        Text(stringResource(R.string.lib_local_content), style = MaterialTheme.typography.titleSmall)
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
            Text(
                content.ifBlank { "—" }, Modifier.padding(Dimens.SpaceMD), maxLines = 8, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = MgtikMono, textDirection = TextDirection.Ltr)
            )
        }
        OutlinedButton(onClick = { editing = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Edit, contentDescription = null)
            Text(stringResource(R.string.lib_open_editor), Modifier.padding(start = Dimens.SpaceSM))
        }
    }

    if (editing) FileEditor(
        open = OpenFile(RouterFile(id = scriptKey, name = path, type = "script", size = null, timeSeconds = null), content, editable = true),
        ops = emptyList(),
        onClose = { editing = false },
        onSave = { text ->
            onContent(text)
            clearEditorDraft(context, path)
            editing = false
        },
        confirmLabel = R.string.lib_apply_edit
    )
}
