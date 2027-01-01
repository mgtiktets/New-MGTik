package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties

/**
 * دوّار تحميل موحّد (داخل الأزرار والصفوف والصفحات). يحفظ سلوك `CircularProgressIndicator` نفسه
 * (اللون الافتراضي = primary، السماكة الافتراضية للنظام) لكن بنقطة واحدة تُضبط منها هوية التحميل لاحقاً.
 * الأحجام تُمرَّر عبر [modifier] برموز `Dimens.IconSize*`.
 */
@Composable
fun MgtikSpinner(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    strokeWidth: Dp = ProgressIndicatorDefaults.CircularStrokeWidth
) {
    CircularProgressIndicator(
        modifier = modifier,
        color = if (color == Color.Unspecified) MaterialTheme.colorScheme.primary else color,
        strokeWidth = strokeWidth
    )
}

/**
 * حوار تنبيه/تأكيد موحّد: الشكل (`MaterialTheme.shapes.large`) واللون (surface) من الثيم لا من الافتراضيات،
 * فتظهر كل الحوارات بهوية واحدة. نفس معاملات `AlertDialog` المستعملة في المشروع.
 * للإجراءات الخطرة تُفضَّل [MgtikConfirmSheet].
 */
@Composable
fun MgtikAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties()
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        title = title,
        text = text,
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surface,
        properties = properties
    )
}

/** شريط تقدم موحّد؛ null يعني عملية جارية دون نسبة معروفة. */
@Composable
fun MgtikLinearProgress(
    modifier: Modifier = Modifier,
    progress: Float? = null
) {
    if (progress == null) {
        LinearProgressIndicator(modifier = modifier)
    } else {
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = modifier
        )
    }
}


/** قائمة منسدلة موحّدة؛ تبقى عناصرها ضمن مساحة Material 3 وألوان الثيم الحالي. */
@Composable
fun MgtikDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        content = content
    )
}

/** عنصر قائمة منسدلة موحّد بحجم وتباعد Material 3 الافتراضيين. */
@Composable
fun MgtikDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled
    )
}
