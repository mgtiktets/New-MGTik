package ps.mgtik.hotspot.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import ps.mgtik.hotspot.R

/**
 * حارس مغادرة النماذج: عند وجود تعديلات غير محفوظة يعترض الرجوع (النظام وزر الشريط) ويطلب التأكيد.
 * يُرجع دالة تُستعمل لزر الرجوع في الشريط؛ بلا تعديلات تغادر مباشرة عبر [onDiscard].
 */
@Composable
fun rememberDiscardGuard(dirty: Boolean, onDiscard: () -> Unit): () -> Unit {
    var show by remember { mutableStateOf(false) }
    BackHandler(enabled = dirty) { show = true }
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(stringResource(R.string.discard_changes_title)) },
            text = { Text(stringResource(R.string.discard_changes_message)) },
            confirmButton = {
                Button(onClick = { show = false; onDiscard() }) { Text(stringResource(R.string.discard_changes_confirm)) }
            },
            dismissButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.discard_changes_stay)) } }
        )
    }
    return { if (dirty) show = true else onDiscard() }
}
