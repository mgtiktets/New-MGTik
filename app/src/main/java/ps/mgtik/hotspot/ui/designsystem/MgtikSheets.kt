package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.theme.Dimens

@Immutable
data class MgtikAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
    val enabled: Boolean = true
)

/** قائمة إجراءات في ورقة سفلية (بديل القوائم المنبثقة وصفوف الأزرار المزدحمة). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MgtikActionSheet(
    title: String,
    subtitle: String?,
    actions: List<MgtikAction>,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = Dimens.SpaceLG),
        ) {
            Column(Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
            Column(Modifier.verticalScroll(rememberScrollState())) {
                actions.forEach { a ->
                    val tint = when {
                        !a.enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        a.destructive -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = a.enabled) {
                                scope.launch { sheetState.hide(); a.onClick(); onDismiss() }
                            }
                            .padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceMD),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceLG)
                    ) {
                        Icon(a.icon, contentDescription = null, tint = tint, modifier = Modifier.size(Dimens.IconSizeLarge))
                        Text(a.label, color = tint, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

/**
 * تأكيد عملية في ورقة سفلية: ملخص للعملية، محتوى اختياري (مثل سبب الأرشفة)، وزر تأكيد لا يُضغط مرتين.
 * التنفيذ نفسه يبقى عند المستدعي؛ الورقة تغلق نفسها بعد التأكيد.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MgtikConfirmSheet(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    summary: List<Pair<String, String>> = emptyList(),
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    /** null = زر إلغاء افتراضي؛ مرّر نصاً فارغاً لإخفاء زر الإلغاء (ورقة معلومات). */
    cancelLabel: String? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var submitted by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = Dimens.ScreenHorizontalPadding)
                .padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (body != null) {
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (summary.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    summary.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(v, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            if (content != null) content()
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD), modifier = Modifier.fillMaxWidth()) {
                if (cancelLabel != "") {
                    OutlinedButton(
                        onClick = { scope.launch { sheetState.hide(); onDismiss() } },
                        enabled = !submitted,
                        modifier = Modifier.weight(1f)
                    ) { Text(cancelLabel ?: stringResource(R.string.common_cancel)) }
                }
                Button(
                    onClick = {
                        if (!submitted) {
                            submitted = true
                            scope.launch { onConfirm(); sheetState.hide(); onDismiss() }
                        }
                    },
                    enabled = confirmEnabled && !submitted,
                    colors = if (destructive) ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ) else ButtonDefaults.buttonColors(),
                    modifier = Modifier.weight(1f)
                ) {
                    if (submitted) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Text(confirmLabel)
                }
            }
        }
    }
}
