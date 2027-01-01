package ps.mgtik.hotspot.ui.components.form

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.usecase.FieldProblem
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.FormSaveState

/**
 * لبنات نماذج التعديل الذكية (قابلة لإعادة الاستعمال في أي شاشة): حقل يميّز المعدَّل ويعرض قيمته الأصلية ويتيح إرجاعها،
 * ورقة تعديل تعرض عدّاد التغييرات وحالة الحفظ وسببه وتحمي من فقد التعديلات. المنطق (المقارنة/التحقق) في
 * [ps.mgtik.hotspot.domain.usecase.FormEditEngine]؛ هنا عرض فقط.
 */

/** نص مفهوم لسبب رفض محلي لقيمة حقل. */
@Composable
fun fieldProblemText(p: FieldProblem): String = stringResource(
    when (p) {
        FieldProblem.REQUIRED -> R.string.hform_err_required
        FieldProblem.CANNOT_BE_EMPTY -> R.string.hform_err_cannot_empty
        FieldProblem.DUPLICATE -> R.string.hprof_err_duplicate
        FieldProblem.NAME_INVALID -> R.string.hprof_err_name
        FieldProblem.TIME_FORMAT -> R.string.hprof_err_time
        FieldProblem.BYTES_FORMAT -> R.string.hform_err_bytes
        FieldProblem.MAC_FORMAT -> R.string.hform_err_mac
        FieldProblem.IP_FORMAT -> R.string.hform_err_ip
        FieldProblem.EMAIL_FORMAT -> R.string.hform_err_email
        FieldProblem.RATE_FORMAT -> R.string.hprof_err_rate
        FieldProblem.SHARED_RANGE -> R.string.hprof_err_shared
        FieldProblem.YES_NO -> R.string.hprof_err_yes_no
        FieldProblem.UNKNOWN_PROFILE -> R.string.arch_err_profile_missing
    }
)

@Composable
private fun wasText(was: String?, showWas: Boolean): String = when {
    !showWas -> stringResource(R.string.hform_modified)
    was.isNullOrBlank() -> stringResource(R.string.hform_was_empty)
    else -> stringResource(R.string.hform_was_fmt, if (was.length > 40) was.take(40).replace('\n', ' ') + "…" else was.replace('\n', ' '))
}

/**
 * حقل نصي ذكي: الحقل المعدَّل يتلوّن ويعرض «كان: …» وزر إرجاع، والخطأ يظهر تحت الحقل نفسه (له الأولوية)،
 * والتلميح عند عدم وجود غيرهما. [showWas] = false للأسرار (لا تُعرض كلمة المرور القديمة).
 */
@Composable
fun SmartTextField(
    label: String, value: String, onChange: (String) -> Unit,
    changed: Boolean = false, was: String? = null, onRevert: (() -> Unit)? = null,
    error: String? = null, hint: String? = null, enabled: Boolean = true,
    singleLine: Boolean = true, numeric: Boolean = false, showWas: Boolean = true
) {
    val primary = MaterialTheme.colorScheme.primary
    val support = error ?: if (changed) wasText(was, showWas) else hint
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, enabled = enabled, singleLine = singleLine,
        isError = error != null,
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        trailingIcon = if (changed && onRevert != null) {
            { IconButton(onClick = onRevert, enabled = enabled) { Icon(Icons.Default.Restore, stringResource(R.string.hform_revert_field)) } }
        } else null,
        supportingText = support?.let { { Text(it) } },
        colors = if (changed && error == null) OutlinedTextFieldDefaults.colors(unfocusedBorderColor = primary, unfocusedLabelColor = primary)
        else OutlinedTextFieldDefaults.colors(),
        modifier = Modifier.fillMaxWidth()
    )
}

/** اختيار من خيارات قليلة (chips) بنفس سلوك التمييز والإرجاع. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChoiceField(
    label: String, options: List<Pair<String, String>>, value: String, onChange: (String) -> Unit,
    changed: Boolean = false, onRevert: (() -> Unit)? = null, error: String? = null, enabled: Boolean = true
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f),
                color = if (changed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            if (changed && onRevert != null) MgtikButton(
                text = stringResource(R.string.hform_revert_field),
                onClick = onRevert,
                enabled = enabled,
                style = MgtikButtonStyle.Text
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            options.forEach { (k, t) -> FilterChip(selected = value.trim() == k, onClick = { onChange(k) }, enabled = enabled, label = { Text(t) }) }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

/** سبب فشل الحفظ بوضوح: ما حدث، الحقل المعني إن عُرف، ونص الراوتر الفعلي، وأن المدخلات محفوظة. */
@Composable
fun SaveFailureBanner(failed: FormSaveState.Failed, fieldLabel: String?) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Text(
                stringResource(R.string.hform_save_failed_title), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(stringResource(failed.messageRes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            if (fieldLabel != null) Text(fieldLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onErrorContainer)
            failed.routerDetail?.let {
                Text(stringResource(R.string.hform_router_says_fmt, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            Text(stringResource(R.string.hform_values_kept), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

/** نص خطأ الراوتر تحت الحقل الذي رفضه. */
@Composable
fun routerFieldErrorText(failed: FormSaveState.Failed): String =
    failed.routerDetail?.let { stringResource(R.string.hform_err_router_field_fmt, it) } ?: stringResource(failed.messageRes)

/**
 * ورقة تعديل موحّدة. [blockedReason] = لماذا الحفظ معطّل الآن (null = متاح). المحتوى يستلم enabled=false أثناء الحفظ.
 * إغلاق الورقة بتعديلات غير محفوظة يطلب التأكيد؛ وأثناء الحفظ لا تُغلق. تبقى المدخلات بعد أي فشل.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditSheet(
    title: String,
    changedCount: Int,
    showChangeBar: Boolean,
    blockedReason: String?,
    save: FormSaveState,
    failedFieldLabel: String?,
    onSave: () -> Unit,
    onRevertAll: (() -> Unit)?,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.(enabled: Boolean) -> Unit
) {
    val saving = save is FormSaveState.Saving
    val dirty = showChangeBar && changedCount > 0
    var askDiscard by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scroll = rememberScrollState()
    // فشل الحفظ: الشريط أسفل النموذج قرب الزر، فننزل إليه ليراه المستخدم
    LaunchedEffect(save) { if (save is FormSaveState.Failed) scroll.animateScrollTo(scroll.maxValue) }

    ModalBottomSheet(
        onDismissRequest = {
            when {
                // الورقة انزاحت فعلاً: نعيدها ولا نفقد شيئاً (أثناء الحفظ أو قبل تأكيد التجاهل)
                saving -> scope.launch { sheetState.show() }
                dirty -> { askDiscard = true }
                else -> onDismiss()
            }
        },
        sheetState = sheetState
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(scroll)
                .padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (showChangeBar) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (dirty) stringResource(R.string.hform_changes_fmt, changedCount) else stringResource(R.string.hform_no_changes),
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f),
                    color = if (dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (dirty && onRevertAll != null) TextButton(onClick = onRevertAll, enabled = !saving) { Text(stringResource(R.string.hform_revert_all)) }
            }
            content(!saving)
            if (save is FormSaveState.Failed) SaveFailureBanner(save, failedFieldLabel)
            MgtikButton(
                text = when {
                    saving -> stringResource(R.string.hform_saving)
                    save is FormSaveState.Failed -> stringResource(R.string.hform_retry)
                    else -> stringResource(R.string.hotspot_action_save)
                },
                onClick = onSave,
                enabled = blockedReason == null && !saving,
                loading = saving,
                modifier = Modifier.fillMaxWidth()
            )
            if (blockedReason != null && !saving) {
                Text(blockedReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false; scope.launch { sheetState.show() } },
            title = { Text(stringResource(R.string.discard_changes_title)) },
            text = { Text(stringResource(R.string.discard_changes_message)) },
            confirmButton = { MgtikButton(
                text = stringResource(R.string.discard_changes_confirm),
                onClick = { askDiscard = false; onDismiss() }
            ) },
            dismissButton = { MgtikButton(
                text = stringResource(R.string.discard_changes_stay),
                onClick = { askDiscard = false; scope.launch { sheetState.show() } },
                style = MgtikButtonStyle.Text
            ) }
        )
    }
}
