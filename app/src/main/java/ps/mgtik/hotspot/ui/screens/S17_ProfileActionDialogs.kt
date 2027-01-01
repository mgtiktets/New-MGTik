package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.util.LocalCurrencySymbol
import androidx.compose.foundation.BorderStroke
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Class
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.draw.clip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.annotation.StringRes
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.ProfileCategory
import ps.mgtik.hotspot.domain.model.ProfileClassification
import ps.mgtik.hotspot.domain.model.ProfileStatus
import ps.mgtik.hotspot.domain.usecase.CategoryRules
import ps.mgtik.hotspot.domain.usecase.ProfileInputValidator
import ps.mgtik.hotspot.domain.usecase.TransferUnit
import ps.mgtik.hotspot.domain.usecase.UsageLimits
import ps.mgtik.hotspot.data.userman.UmLimitRules
import ps.mgtik.hotspot.data.userman.UmLimitation
import ps.mgtik.hotspot.domain.usecase.UptimeUnit
import ps.mgtik.hotspot.ui.util.formatLimitBytes
import ps.mgtik.hotspot.ui.util.formatLimitDuration
import androidx.compose.material3.FilterChip
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.viewmodel.ProfileField
import ps.mgtik.hotspot.ui.viewmodel.ProfileUiModel
import ps.mgtik.hotspot.ui.viewmodel.ProfilesViewModel
import ps.mgtik.hotspot.ui.viewmodel.ProfilesUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ResetSequenceDialog(
    profile: Profile,
    lastSequence: Long,
    isResetting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_sequence_reset_title)) },
        text = {
            Text(
                stringResource(
                    R.string.profile_sequence_reset_message,
                    profile.displayNameAr.ifBlank { profile.linkedProfileName },
                    lastSequence
                )
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isResetting,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                if (isResetting) MgtikSpinner(modifier = Modifier.size(Dimens.IconSizeSmall), strokeWidth = Dimens.SpaceXXS, color = MaterialTheme.colorScheme.onError)
                else Text(stringResource(R.string.profile_sequence_reset_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isResetting) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RouterProfileDropdown(
    options: List<ps.mgtik.hotspot.domain.model.RouterProfileOption>,
    selected: String?,
    loading: Boolean,
    enabled: Boolean,
    isError: Boolean,
    onSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selected.orEmpty(),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            isError = isError,
            label = { Text(stringResource(R.string.profile_link_pick_label)) },
            trailingIcon = {
                if (loading) MgtikSpinner(modifier = Modifier.size(Dimens.IconSizeSmall), strokeWidth = Dimens.SpaceXXS)
                else ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && enabled)
            },
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            singleLine = true,
            shape = RoundedCornerShape(Dimens.RadiusMD),
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            options.forEach { o ->
                val rate = ProfileInputValidator.formatRateLimit(o.rateLimitRxKbps, o.rateLimitTxKbps)
                DropdownMenuItem(
                    text = { Text(if (rate != null) "${o.name}  •  $rate" else o.name, style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)) },
                    onClick = { onSelected(o.name); expanded = false }
                )
            }
        }
    }
}

@Composable
internal fun DeleteProfileDialog(
    profile: Profile,
    /** استعمال الباقة المعروف (null = لم يُقرأ بعد: يبقى الحارس الخلفي). مستخدمة ⇒ لا حذف، والأرشفة هي البديل. */
    usage: ps.mgtik.hotspot.domain.model.ProfileUsage?,
    isDeleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    // الباقة المرتبطة بمستخدمين/اشتراكات/دفعات لا تُحذف نهائياً (يرفضها المستودع أيضاً): نمنع التأكيد قبل أن يفشل
    val blocked = usage != null && (usage.users > 0 || usage.batches > 0)
    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_delete_title)) },
        text = {
            val name = profile.displayNameAr.ifBlank { profile.linkedProfileName }
            if (blocked && usage != null) {
                Text(stringResource(R.string.profile_delete_blocked_fmt, name, usage.users, usage.batches), color = MaterialTheme.colorScheme.error)
            } else {
                Text(stringResource(R.string.profile_delete_message, name))
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isDeleting && !blocked,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                shape = RoundedCornerShape(Dimens.RadiusMD)
            ) {
                if (isDeleting) {
                    MgtikSpinner(
                        modifier = Modifier.size(Dimens.IconSizeSmall),
                        strokeWidth = Dimens.SpaceXXS,
                        color = MaterialTheme.colorScheme.onError
                    )
                } else {
                    Text(stringResource(R.string.action_delete))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDeleting) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

/** تعديل بيانات الباقة غير الحساسة: الاسم العربي والفئة والتصنيف. */
@Composable
internal fun EditProfileDialog(
    profile: Profile,
    categories: List<ProfileCategory>,
    classifications: List<ps.mgtik.hotspot.domain.model.ProfileClassification>,
    isSaving: Boolean,
    onSave: (Profile, String, String?, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var arName by rememberSaveable(profile.id) { mutableStateOf(profile.displayNameAr) }
    var categoryId by rememberSaveable(profile.id) { mutableStateOf(profile.categoryId) }
    var classificationKey by rememberSaveable(profile.id) { mutableStateOf(profile.classificationKey) }
    MgtikAlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(stringResource(R.string.profile_edit_title), fontWeight = FontWeight.Bold) },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Dimens.SpaceMD)) {
                OutlinedTextField(
                    value = arName,
                    onValueChange = { arName = it },
                    label = { Text(stringResource(R.string.profile_field_ar_name)) },
                    singleLine = true,
                    enabled = !isSaving,
                    shape = RoundedCornerShape(Dimens.RadiusMD),
                    modifier = Modifier.fillMaxWidth()
                )
                OptionalDropdownField(
                    label = stringResource(R.string.profile_field_category),
                    // لا نقل إلى فئة بتصنيف نظامي مختلف عن تصنيف الفئة الحالية (يُتحقَّق منه أيضاً في المستودع)
                    options = categories
                        .filter { c ->
                            val current = categories.firstOrNull { it.id == profile.categoryId }?.systemClass
                            (c.status == ps.mgtik.hotspot.domain.model.CategoryStatus.ACTIVE || c.id == profile.categoryId) &&
                                (current == null || c.systemClass == null || c.systemClass == current)
                        }
                        .map { it.id to it.nameAr },
                    selectedKey = categoryId,
                    enabled = !isSaving,
                    onSelected = { categoryId = it }
                )
                OptionalDropdownField(
                    label = stringResource(R.string.profile_field_classification),
                    options = classifications
                        .filter { it.status == ps.mgtik.hotspot.domain.model.CategoryStatus.ACTIVE || it.key == profile.classificationKey }
                        .map { it.key to it.nameAr },
                    selectedKey = classificationKey,
                    enabled = !isSaving,
                    onSelected = { classificationKey = it }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(profile, arName, categoryId, classificationKey) }, enabled = !isSaving) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

/** قائمة منسدلة اختيارية: أول عنصر «بدون» (null) ثم الخيارات (مفتاح ← نص معروض). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OptionalDropdownField(
    label: String,
    options: List<Pair<String, String>>,
    selectedKey: String?,
    enabled: Boolean,
    onSelected: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val noneText = stringResource(R.string.profile_option_none)
    val selectedText = options.firstOrNull { it.first == selectedKey }?.second ?: noneText

    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selectedText,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && enabled) },
            singleLine = true,
            shape = RoundedCornerShape(Dimens.RadiusMD),
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(noneText) },
                onClick = { onSelected(null); expanded = false }
            )
            options.forEach { (key, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = { onSelected(key); expanded = false }
                )
            }
        }
    }
}


/**
 * تغيير المرجع التقني (بروفايل MikroTik): اختيار/كتابة المرجع الجديد ← «فحص الأثر» (يتحقق من الراوتر فعلياً) ← اعتماد.
 * لا يُعتمد إلا أثر محسوب للاسم المكتوب حالياً. فتح النافذة وإغلاقها لا يغيّران شيئاً.
 */
@Composable
internal fun ReferenceChangeDialog(
    profile: Profile,
    options: List<ps.mgtik.hotspot.domain.model.RouterProfileOption>,
    usedNames: List<String>,
    impact: ps.mgtik.hotspot.domain.model.ReferenceChangeImpact?,
    isChecking: Boolean,
    isApplying: Boolean,
    errorResId: Int?,
    onInputChanged: () -> Unit,
    onCheck: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    var newName by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val busy = isChecking || isApplying
    val suggestions = options.filter { o -> o.name != profile.linkedProfileName && usedNames.none { it.equals(o.name, true) } }
    val current = impact?.takeIf { it.newName == newName.trim() }
    val canConfirm = current != null && current.action != ps.mgtik.hotspot.domain.model.ReferenceChangeAction.BLOCKED && current.importProblem == null && !busy

    MgtikAlertDialog(
        onDismissRequest = { if (!isApplying) onDismiss() },
        title = { Text(stringResource(R.string.profile_ref_title), fontWeight = FontWeight.Bold) },
        text = {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
            ) {
                Text(stringResource(R.string.profile_ref_current), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(profile.linkedProfileName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr))
                Text(stringResource(R.string.profile_ref_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                if (suggestions.isNotEmpty()) {
                    Text(stringResource(R.string.profile_ref_existing_on_router), style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        suggestions.forEach { o ->
                            FilterChip(selected = newName.trim() == o.name, onClick = { newName = o.name; onInputChanged() }, enabled = !busy, label = { Text(o.name) })
                        }
                    }
                }
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it; onInputChanged() },
                    label = { Text(stringResource(R.string.profile_ref_new_label)) },
                    singleLine = true, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                )
                Button(onClick = { onCheck(newName) }, enabled = newName.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) {
                    if (isChecking) MgtikSpinner(modifier = Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS, color = MaterialTheme.colorScheme.onPrimary)
                    else Text(stringResource(R.string.profile_ref_check))
                }
                errorResId?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                current?.let { im ->
                    androidx.compose.material3.Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                        shape = RoundedCornerShape(Dimens.RadiusMD)
                    ) {
                        androidx.compose.foundation.layout.Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            Text(stringResource(R.string.profile_ref_impact_title), fontWeight = FontWeight.Bold)
                            when (im.action) {
                                ps.mgtik.hotspot.domain.model.ReferenceChangeAction.BLOCKED -> Text(
                                    stringResource(when (im.block) {
                                        ps.mgtik.hotspot.domain.model.ReferenceChangeBlock.INVALID_NAME -> R.string.profile_ref_blocked_invalid
                                        ps.mgtik.hotspot.domain.model.ReferenceChangeBlock.SAME_NAME -> R.string.profile_ref_blocked_same
                                        ps.mgtik.hotspot.domain.model.ReferenceChangeBlock.USED_BY_OTHER_PROFILE -> R.string.profile_ref_blocked_used
                                        else -> R.string.profile_ref_blocked_not_on_router
                                    }),
                                    color = MaterialTheme.colorScheme.error
                                )
                                ps.mgtik.hotspot.domain.model.ReferenceChangeAction.RENAME_ROUTER_PROFILE ->
                                    Text(stringResource(R.string.profile_ref_impact_rename, im.oldName, im.newName))
                                ps.mgtik.hotspot.domain.model.ReferenceChangeAction.REPOINT_TO_EXISTING ->
                                    Text(stringResource(R.string.profile_ref_impact_repoint, im.oldName, im.newName))
                            }
                            if (im.action != ps.mgtik.hotspot.domain.model.ReferenceChangeAction.BLOCKED) {
                                Text(
                                    im.usersOnOldProfile?.let { stringResource(R.string.profile_ref_users, it) } ?: stringResource(R.string.profile_ref_users_unknown),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    im.batchesCount?.let { stringResource(R.string.profile_ref_batches, it) } ?: stringResource(R.string.profile_ref_batches_unknown),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (im.action == ps.mgtik.hotspot.domain.model.ReferenceChangeAction.REPOINT_TO_EXISTING) {
                                    im.targetSettings?.let { t ->
                                        if (im.importProblem != null) {
                                            Text(
                                                stringResource(
                                                    if (im.importProblem == ps.mgtik.hotspot.domain.usecase.RouterProfileImport.ERR_VALIDITY_NOT_REPRESENTABLE) R.string.profile_error_router_validity_unsupported
                                                    else R.string.profile_error_router_limit_unsupported
                                                ),
                                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
                                            )
                                        } else if (im.settingsDiffer) {
                                            Text(
                                                stringResource(R.string.profile_ref_differs_fmt, im.differingSettings.map { stringResource(diffLabelRes(it)) }.joinToString("، ")),
                                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary
                                            )
                                        }
                                        RouterSettingsSummary(t)
                                    }
                                }
                                Text(stringResource(R.string.profile_ref_no_retro), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = canConfirm) {
                if (isApplying) MgtikSpinner(modifier = Modifier.size(Dimens.IconSizeMedium), strokeWidth = Dimens.SpaceXXS, color = MaterialTheme.colorScheme.onPrimary)
                else Text(stringResource(R.string.profile_ref_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isApplying) { Text(stringResource(R.string.pricing_close)) } }
    )
}


/** مفتاح الإعداد المختلف ← نصه (مفاتيح [ps.mgtik.hotspot.domain.usecase.RouterProfileImport]). */
private fun diffLabelRes(key: String): Int = when (key) {
    ps.mgtik.hotspot.domain.usecase.RouterProfileImport.DIFF_SPEED -> R.string.profile_diff_speed
    ps.mgtik.hotspot.domain.usecase.RouterProfileImport.DIFF_SHARED -> R.string.profile_diff_devices
    ps.mgtik.hotspot.domain.usecase.RouterProfileImport.DIFF_VALIDITY -> R.string.profile_diff_validity
    ps.mgtik.hotspot.domain.usecase.RouterProfileImport.DIFF_START -> R.string.profile_diff_start
    ps.mgtik.hotspot.domain.usecase.RouterProfileImport.DIFF_UPTIME -> R.string.profile_diff_uptime
    else -> R.string.profile_diff_transfer
}

/** مدة بالثواني بأكبر وحدة صحيحة (يوم/ساعة/دقيقة)؛ ما لا يقبل القسمة يُعرض بالدقائق مقرَّباً لأعلى للعرض فقط. */
@Composable
private fun durationText(seconds: Long): String = when {
    seconds % 86_400L == 0L -> "${seconds / 86_400L} ${stringResource(R.string.profile_limit_unit_days)}"
    seconds % 3_600L == 0L -> "${seconds / 3_600L} ${stringResource(R.string.profile_limit_unit_hours)}"
    else -> "${(seconds + 59L) / 60L} ${stringResource(R.string.profile_limit_unit_minutes)}"
}

@Composable
private fun bytesText(bytes: Long): String {
    val gb = 1_073_741_824L
    val mb = 1_048_576L
    return if (bytes >= gb) "${java.math.BigDecimal(bytes).divide(java.math.BigDecimal(gb), 2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()} ${stringResource(R.string.profile_limit_unit_gb)}"
    else "${java.math.BigDecimal(bytes).divide(java.math.BigDecimal(mb), 2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()} ${stringResource(R.string.profile_limit_unit_mb)}"
}

/** إعدادات بروفايل الراوتر الفعلية، للقراءة فقط (الربط وإعادة التوجيه): هي ما سيُحفظ في الباقة. */
@Composable
internal fun RouterSettingsSummary(o: ps.mgtik.hotspot.domain.model.RouterProfileOption) {
    val none = stringResource(R.string.profile_link_imp_none)
    val unspecified = stringResource(R.string.profile_link_imp_unspecified)
    androidx.compose.material3.Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(Dimens.RadiusMD)
    ) {
        androidx.compose.foundation.layout.Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Text(stringResource(R.string.profile_link_imported_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            val st = MaterialTheme.typography.bodySmall
            Text(stringResource(R.string.profile_link_imp_speed, ProfileInputValidator.formatRateLimit(o.rateLimitRxKbps, o.rateLimitTxKbps) ?: none), style = st)
            Text(stringResource(R.string.profile_link_imp_devices, if (o.sharedUnlimited) stringResource(R.string.profile_shared_users_unlimited) else o.sharedUsers.toString()), style = st)
            Text(
                stringResource(
                    R.string.profile_link_imp_validity,
                    if (o.validityUnlimited) stringResource(R.string.profile_validity_unlimited) else o.validitySeconds?.let { durationText(it) } ?: unspecified
                ), style = st
            )
            Text(
                stringResource(
                    R.string.profile_link_imp_start,
                    when (o.validityStart) {
                        "assigned" -> stringResource(R.string.profile_start_assigned)
                        "first_auth" -> stringResource(R.string.profile_start_first_auth)
                        else -> unspecified
                    }
                ), style = st
            )
            Text(stringResource(R.string.profile_link_imp_uptime, o.limitUptimeSeconds?.let { durationText(it) } ?: none), style = st)
            Text(stringResource(R.string.profile_link_imp_transfer, o.limitTransferBytes?.let { bytesText(it) } ?: none), style = st)
        }
    }
}
