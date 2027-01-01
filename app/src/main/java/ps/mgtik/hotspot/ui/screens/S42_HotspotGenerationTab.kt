package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import ps.mgtik.hotspot.domain.generation.GenerationFavorite
import ps.mgtik.hotspot.domain.generation.GenerationTemplate
import ps.mgtik.hotspot.domain.generation.GenerationPreflight
import ps.mgtik.hotspot.domain.generation.GenerationFavorites
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.hotspot.HotspotAddOutcome
import ps.mgtik.hotspot.domain.generation.GeneratedCredential
import ps.mgtik.hotspot.domain.generation.HotspotGeneration
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.Field
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.PasswordMode
import ps.mgtik.hotspot.domain.generation.PasswordType
import ps.mgtik.hotspot.ui.designsystem.MgtikConfirmSheet
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.util.ShareFiles
import ps.mgtik.hotspot.ui.viewmodel.GenerationRun
import ps.mgtik.hotspot.ui.viewmodel.HotspotUiState
import ps.mgtik.hotspot.ui.viewmodel.HotspotViewModel
import java.io.File

private const val PREVIEW_HEAD = 5
private const val RESULT_LIMIT = 200

private fun errRes(f: Field): Int = when (f) {
    Field.COUNT -> R.string.hotspot_gen_err_count
    Field.PREFIX -> R.string.hotspot_gen_err_start
    Field.START, Field.DIGITS, Field.RANDOM_LENGTH -> R.string.hgen_err_length
    Field.PASSWORD_LENGTH -> R.string.hotspot_gen_err_password_length
    Field.FIXED_PASSWORD -> R.string.hgen_err_fixed
    Field.PROFILE -> R.string.hgen_err_profile
    Field.COMMENT -> R.string.hotspot_gen_err_comment
    Field.LIMIT_UPTIME -> R.string.hgen_err_limit_uptime
    Field.LIMIT_BYTES -> R.string.hgen_err_limit_bytes
    Field.SPACE -> R.string.hotspot_gen_err_space
}

@Composable
private fun Group(title: String, step: Int? = null, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(Dimens.RadiusLG), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                if (step != null) Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(24.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(step.toString(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            content()
        }
    }
}

@Composable
private fun Num(label: String, value: Number?, error: Boolean, errText: String?, modifier: Modifier = Modifier, max: Int = 9, onChange: (Long) -> Unit) {
    OutlinedTextField(
        value = value?.toLong()?.takeIf { it != 0L }?.toString().orEmpty(),
        onValueChange = { onChange(it.filter(Char::isDigit).take(max).toLongOrNull() ?: 0L) },
        label = { Text(label) }, singleLine = true, isError = error,
        supportingText = errText?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = modifier
    )
}

@Composable
private fun Txt(label: String, value: String, error: Boolean, errText: String?, hint: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, isError = error,
        supportingText = (errText ?: hint)?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth()
    )
}

/** تبويب Generation: مجموعات إعدادات ← معاينة مباشرة ← تنفيذ بتأكيد ← تقدّم ونتائج فعلية. لا كتابة على الراوتر قبل التأكيد. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GenerationTab(state: HotspotUiState, vm: HotspotViewModel) {
    val o = state.genOptions
    val plan = state.genPlan
    val errors = plan?.errors.orEmpty()
    val errTexts = errors.keys.associateWith { stringResource(errRes(it)) }
    fun err(f: Field): String? = errTexts[f]
    var confirm by remember { mutableStateOf(false) }
    val running = state.genRun?.running == true
    val profile = state.profiles.items.firstOrNull { it.name == o.profile }
    // فحص ما قبل التوليد مقابل ما قُرئ فعلاً من الراوتر؛ ما لم يُحمَّل بعد لا يُفحص
    val advisories = GenerationPreflight.check(
        o, plan,
        knownProfiles = state.profiles.items.map { it.name }.toSet().takeIf { state.profiles.loaded },
        knownServers = state.servers.items.map { it.name }.toSet().takeIf { state.servers.loaded },
        existingNames = state.users.items.map { it.name }.takeIf { state.users.loaded }
    )
    val blockedByPreflight = GenerationPreflight.blocked(advisories)

    val canRun = plan?.valid == true && !blockedByPreflight && state.busyId == null && !running
    Column(Modifier.fillMaxSize()) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
    ) {
        Text(stringResource(R.string.hotspot_gen_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        FavoritesGroup(state, vm, running)
        QuickStartGroup(state, vm, running)

        // ── 1) أسماء المستخدمين
        Group(stringResource(R.string.hgen_group_users), step = 1) {
            Num(stringResource(R.string.hotspot_gen_count), o.count, Field.COUNT in errors, err(Field.COUNT), Modifier.fillMaxWidth(), max = 4) { v -> vm.updateGenOptions { it.copy(count = v.toInt()) } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                HotspotGeneration.UserType.entries.forEach { t ->
                    FilterChip(selected = o.userType == t, enabled = !running, onClick = { vm.updateGenOptions { it.copy(userType = t) } }, label = {
                        Text(stringResource(when (t) {
                            HotspotGeneration.UserType.NUMERIC -> R.string.hgen_users_serial
                            HotspotGeneration.UserType.LETTERS -> R.string.hgen_users_random_letters
                            HotspotGeneration.UserType.ALPHANUMERIC -> R.string.hgen_users_random_alnum
                        }))
                    })
                }
            }
            Txt(stringResource(R.string.hgen_prefix), o.prefix, Field.PREFIX in errors, err(Field.PREFIX)) { v -> vm.updateGenOptions { it.copy(prefix = v.take(GENERIC_PREFIX_MAX)) } }
            if (o.userType == HotspotGeneration.UserType.NUMERIC) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(enabled = !running) { vm.updateGenOptions { it.copy(randomNumbers = !it.randomNumbers) } }) {
                    Checkbox(checked = o.randomNumbers, enabled = !running, onCheckedChange = { c -> vm.updateGenOptions { it.copy(randomNumbers = c) } })
                    Text(stringResource(R.string.hgen_random_numbers), style = MaterialTheme.typography.bodyMedium)
                }
                if (o.randomNumbers) {
                    Num(stringResource(R.string.hgen_digits), o.digits, Field.DIGITS in errors, err(Field.DIGITS), Modifier.fillMaxWidth(), max = 2) { v -> vm.updateGenOptions { it.copy(digits = v.toInt()) } }
                    Text(stringResource(R.string.hgen_random_numbers_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Num(stringResource(R.string.hgen_start_serial), o.startSerial, Field.START in errors, err(Field.START), Modifier.weight(1f), max = 12) { v -> vm.updateGenOptions { it.copy(startSerial = v) } }
                    Num(stringResource(R.string.hgen_digits), o.digits, Field.DIGITS in errors, err(Field.DIGITS), Modifier.weight(1f), max = 2) { v -> vm.updateGenOptions { it.copy(digits = v.toInt()) } }
                }
            } else {
                Num(stringResource(R.string.hgen_random_length), o.randomLength, Field.RANDOM_LENGTH in errors, err(Field.RANDOM_LENGTH), Modifier.fillMaxWidth(), max = 2) { v -> vm.updateGenOptions { it.copy(randomLength = v.toInt()) } }
            }
            err(Field.SPACE)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }

        // ── 2) كلمات المرور
        Group(stringResource(R.string.hgen_group_passwords), step = 2) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                PasswordMode.entries.forEach { m ->
                    FilterChip(selected = o.passwordMode == m, enabled = !running, onClick = { vm.updateGenOptions { it.copy(passwordMode = m) } }, label = {
                        Text(stringResource(when (m) {
                            PasswordMode.RANDOM -> R.string.hgen_pw_random
                            PasswordMode.FIXED -> R.string.hgen_pw_fixed
                            PasswordMode.SAME_AS_USERNAME -> R.string.hotspot_gen_type_same
                        }))
                    })
                }
            }
            when (o.passwordMode) {
                PasswordMode.RANDOM -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        PasswordType.entries.filter { it != PasswordType.SAME_AS_USERNAME }.forEach { t ->
                            FilterChip(selected = o.passwordType == t, enabled = !running, onClick = { vm.updateGenOptions { it.copy(passwordType = t) } }, label = {
                                Text(stringResource(when (t) {
                                    PasswordType.NUMERIC_ONLY -> R.string.hotspot_gen_type_numeric
                                    PasswordType.LETTERS_ONLY -> R.string.hotspot_gen_type_letters
                                    PasswordType.ALPHANUMERIC -> R.string.hotspot_gen_type_alnum
                                    PasswordType.MIXED_CASE_ALNUM -> R.string.hotspot_gen_type_mixed
                                    PasswordType.SAME_AS_USERNAME -> R.string.hotspot_gen_type_same
                                }))
                            })
                        }
                    }
                    Num(stringResource(R.string.hotspot_gen_password_length), o.passwordLength, Field.PASSWORD_LENGTH in errors, err(Field.PASSWORD_LENGTH), Modifier.fillMaxWidth(), max = 2) { v -> vm.updateGenOptions { it.copy(passwordLength = v.toInt()) } }
                }
                PasswordMode.FIXED -> Txt(stringResource(R.string.hgen_pw_fixed_value), o.fixedPassword, Field.FIXED_PASSWORD in errors, err(Field.FIXED_PASSWORD), hint = stringResource(R.string.hgen_pw_fixed_hint)) { v -> vm.updateGenOptions { it.copy(fixedPassword = v.take(HotspotGenerationPlanner.MAX_FIXED_PASSWORD)) } }
                PasswordMode.SAME_AS_USERNAME -> Text(stringResource(R.string.hgen_pw_same_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // ── 3) Profile وإعدادات Hotspot
        Group(stringResource(R.string.hgen_group_hotspot), step = 3) {
            Text(stringResource(R.string.hotspot_gen_profile), style = MaterialTheme.typography.labelLarge)
            val names = state.profiles.items.map { it.name }
            when {
                state.profiles.loading && names.isEmpty() -> MgtikSpinner(Modifier.size(Dimens.IconSizeLarge), strokeWidth = Dimens.SpaceXXS)
                names.isEmpty() -> Text(stringResource(state.profiles.errorResId ?: R.string.hotspot_empty_profiles), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    names.forEach { n -> FilterChip(selected = o.profile == n, enabled = !running, onClick = { vm.updateGenOptions { it.copy(profile = n) } }, label = { Text(n) }) }
                }
            }
            err(Field.PROFILE)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            // ملخص خصائص الـ Profile الفعلية على الراوتر (قيم مقروءة فقط، لا افتراضات)
            profile?.let { p ->
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                        listOf(
                            R.string.hotspot_field_rate_limit to p.rateLimit, R.string.hotspot_field_shared_users to p.sharedUsers,
                            R.string.hotspot_field_session_timeout to p.sessionTimeout
                        ).forEach { (l, v) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(stringResource(l), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(v.ifBlank { stringResource(R.string.hgen_profile_unset) }, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        Text(stringResource(R.string.hgen_profile_limits_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (state.servers.items.isNotEmpty()) {
                Text(stringResource(R.string.hotspot_field_server), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    FilterChip(selected = o.server.isBlank(), enabled = !running, onClick = { vm.updateGenOptions { it.copy(server = "") } }, label = { Text(stringResource(R.string.hgen_server_all)) })
                    state.servers.items.forEach { sv -> FilterChip(selected = o.server == sv.name, enabled = !running, onClick = { vm.updateGenOptions { it.copy(server = sv.name) } }, label = { Text(sv.name) }) }
                }
            }
            Txt(stringResource(R.string.hgen_limit_uptime), o.limitUptime, Field.LIMIT_UPTIME in errors, err(Field.LIMIT_UPTIME), hint = stringResource(R.string.hgen_limit_uptime_hint)) { v -> vm.updateGenOptions { it.copy(limitUptime = v.trim()) } }
            Txt(stringResource(R.string.hgen_limit_bytes), o.limitBytesTotal, Field.LIMIT_BYTES in errors, err(Field.LIMIT_BYTES), hint = stringResource(R.string.hgen_limit_bytes_hint)) { v -> vm.updateGenOptions { it.copy(limitBytesTotal = v.trim()) } }
            Txt(stringResource(R.string.hotspot_gen_comment), o.comment, Field.COMMENT in errors, err(Field.COMMENT)) { v -> vm.updateGenOptions { it.copy(comment = v.take(100)) } }
        }

        // ── 4) المعاينة المباشرة
        Group(stringResource(R.string.hgen_group_preview), step = 4) {
            if (plan == null || !plan.valid) {
                Text(stringResource(R.string.hgen_preview_invalid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.hgen_preview_total_fmt, plan.credentials.size, o.profile), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.hgen_preview_range_fmt, plan.firstUsername.orEmpty(), plan.lastUsername.orEmpty()), style = MaterialTheme.typography.bodySmall, fontFamily = MgtikMono)
                if (plan.skippedExisting > 0) StatusLine(Icons.Default.Warning, stringResource(R.string.hgen_preview_skipped_fmt, plan.skippedExisting), LocalMgtikExtendedColors.current.warning)
                advisories.forEach { a ->
                    val block = a.severity == GenerationPreflight.Severity.BLOCK
                    StatusLine(
                        if (block) Icons.Default.ErrorOutline else Icons.Default.Warning, advisoryText(a),
                        if (block) MaterialTheme.colorScheme.error else LocalMgtikExtendedColors.current.warning
                    )
                }
                if (!state.users.loaded) StatusLine(Icons.Default.Warning, stringResource(R.string.hgen_preview_users_unloaded), LocalMgtikExtendedColors.current.warning)
                val shown = plan.credentials.take(PREVIEW_HEAD) + (plan.credentials.takeLast(1).takeIf { plan.credentials.size > PREVIEW_HEAD }.orEmpty())
                CredentialRows(shown)
                // حدود المستخدم الفعلية التي ستُرسل (مستوى مستخدم Hotspot لا الـ Profile)
                val limits = listOfNotNull(o.limitUptime.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hgen_limit_uptime) + ": " + it }, o.limitBytesTotal.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hgen_limit_bytes) + ": " + it })
                if (limits.isNotEmpty()) Text(limits.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
                OutlinedButton(onClick = { vm.rerollGeneration() }, enabled = !running) {
                    Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(Dimens.SpaceSM)); Text(stringResource(R.string.hgen_reroll))
                }
            }
        }

        state.genRun?.let { RunSection(it, vm) }
    }
    // شريط التنفيذ ثابت أسفل الشاشة: الملخص والزر ظاهران دائماً دون التمرير إلى آخر الإعدادات
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceMD),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            Text(
                if (plan?.valid == true) stringResource(R.string.hui_gen_ready_fmt, plan.credentials.size, o.profile) else stringResource(R.string.hgen_preview_invalid),
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 2
            )
            Button(onClick = { confirm = true }, enabled = canRun) {
                Icon(Icons.Default.CloudUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(Dimens.SpaceSM)); Text(stringResource(R.string.hotspot_gen_add_to_router))
            }
        }
    }
    }
    if (confirm && plan != null) {
        MgtikConfirmSheet(
            title = stringResource(R.string.hotspot_gen_add_title_fmt, plan.credentials.size),
            body = stringResource(R.string.hgen_confirm_body_fmt, o.profile, o.server.ifBlank { stringResource(R.string.hgen_server_all) }, plan.firstUsername.orEmpty(), plan.lastUsername.orEmpty()),
            confirmLabel = stringResource(R.string.hotspot_gen_add_to_router),
            onConfirm = { confirm = false; vm.runGeneration() }, onDismiss = { confirm = false }
        )
    }
}

private const val GENERIC_PREFIX_MAX = 8

@Composable
private fun advisoryText(a: GenerationPreflight.Advisory): String = when (a.code) {
    GenerationPreflight.Code.PROFILE_UNKNOWN -> stringResource(R.string.hgen_adv_profile_unknown_fmt, a.arg.orEmpty())
    GenerationPreflight.Code.SERVER_UNKNOWN -> stringResource(R.string.hgen_adv_server_unknown_fmt, a.arg.orEmpty())
    GenerationPreflight.Code.PREFIX_IN_USE -> stringResource(R.string.hgen_adv_prefix_in_use_fmt, a.number, a.arg.orEmpty())
    GenerationPreflight.Code.PASSWORD_SAME_AS_USERNAME -> stringResource(R.string.hgen_adv_password_same)
    GenerationPreflight.Code.FIXED_PASSWORD_MANY -> stringResource(R.string.hgen_adv_fixed_password_fmt, a.number)
    GenerationPreflight.Code.LARGE_BATCH -> stringResource(R.string.hgen_adv_large_batch_fmt, a.number)
}

/** المفضلة: حفظ كل إعدادات النموذج باسم، واستعادتها كاملة، وتحديثها أو حذفها. التخزين محلي دائم (انظر GenerationFavoritesStore). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavoritesGroup(state: HotspotUiState, vm: HotspotViewModel, running: Boolean) {
    var saveOpen by remember { mutableStateOf(false) }
    var listOpen by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<GenerationFavorite?>(null) }
    val favs = state.genFavorites
    Group(stringResource(R.string.hgen_fav_title)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { name = ""; saveOpen = true }, enabled = !running, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Star, null, Modifier.size(18.dp)); Spacer(Modifier.width(Dimens.SpaceSM)); Text(stringResource(R.string.hgen_fav_save))
            }
            OutlinedButton(onClick = { listOpen = true }, enabled = favs.isNotEmpty() && !running, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.hgen_fav_list_fmt, favs.size))
            }
        }
    }
    if (saveOpen) {
        val existing = favs.firstOrNull { it.name.equals(GenerationFavorites.normalizeName(name), ignoreCase = true) }
        MgtikAlertDialog(
            onDismissRequest = { saveOpen = false },
            title = { Text(stringResource(R.string.hgen_fav_save_title)) },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(GenerationFavorites.MAX_NAME) }, singleLine = true,
                    label = { Text(stringResource(R.string.hgen_fav_name)) },
                    supportingText = { if (existing != null) Text(stringResource(R.string.hgen_fav_overwrite_hint)) }
                )
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { vm.saveGenerationFavorite(name); saveOpen = false }) {
                    Text(stringResource(if (existing != null) R.string.hgen_fav_update else R.string.hgen_fav_save_confirm))
                }
            },
            dismissButton = { TextButton(onClick = { saveOpen = false }) { Text(stringResource(R.string.common_cancel)) } }
        )
    }
    if (listOpen) {
        ModalBottomSheet(onDismissRequest = { listOpen = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM)) {
                Text(stringResource(R.string.hgen_fav_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.hgen_fav_tap_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                favs.forEach { f ->
                    HorizontalDivider(Modifier.padding(vertical = Dimens.SpaceXS))
                    Row(Modifier.fillMaxWidth().clickable { vm.applyGenerationFavorite(f); listOpen = false }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = Dimens.SpaceSM)) {
                            Text(f.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                listOf(f.options.profile.ifBlank { "-" }, "×${f.options.count}", f.options.prefix).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        // تحديث المفضلة بالخيارات الحالية للنموذج (يحتفظ بالاسم)
                        IconButton(onClick = { vm.saveGenerationFavorite(f.name, f.id) }) { Icon(Icons.Default.Save, stringResource(R.string.hgen_fav_update)) }
                        IconButton(onClick = { confirmDelete = f }) { Icon(Icons.Default.Delete, stringResource(R.string.hgen_fav_delete), tint = MaterialTheme.colorScheme.error) }
                    }
                }
                Spacer(Modifier.size(Dimens.SpaceLG))
            }
        }
    }
    confirmDelete?.let { f ->
        MgtikConfirmSheet(
            title = stringResource(R.string.hgen_fav_delete_title_fmt, f.name), confirmLabel = stringResource(R.string.hgen_fav_delete), destructive = true,
            onConfirm = { vm.deleteGenerationFavorite(f.id); confirmDelete = null }, onDismiss = { confirmDelete = null }
        )
    }
}

/** قوالب جاهزة (نمط فقط) وآخر العمليات المنفَّذة (إعدادات كاملة) كطريقتين سريعتين لضبط النموذج. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickStartGroup(state: HotspotUiState, vm: HotspotViewModel, running: Boolean) {
    var sheet by remember { mutableStateOf<String?>(null) }   // "t" قوالب، "r" عمليات سابقة
    val tNames = mapOf(
        GenerationTemplate.SERIAL_SIMPLE to stringResource(R.string.hgen_tpl_serial),
        GenerationTemplate.RANDOM_NUMERIC_CARDS to stringResource(R.string.hgen_tpl_random_numeric),
        GenerationTemplate.SAME_AS_USERNAME_CARDS to stringResource(R.string.hgen_tpl_same_pw),
        GenerationTemplate.ALNUM_STRONG to stringResource(R.string.hgen_tpl_alnum)
    )
    val tDescs = mapOf(
        GenerationTemplate.SERIAL_SIMPLE to stringResource(R.string.hgen_tpl_serial_desc),
        GenerationTemplate.RANDOM_NUMERIC_CARDS to stringResource(R.string.hgen_tpl_random_numeric_desc),
        GenerationTemplate.SAME_AS_USERNAME_CARDS to stringResource(R.string.hgen_tpl_same_pw_desc),
        GenerationTemplate.ALNUM_STRONG to stringResource(R.string.hgen_tpl_alnum_desc)
    )
    Group(stringResource(R.string.hgen_quick_title)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { sheet = "t" }, enabled = !running, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.hgen_tpl_button)) }
            OutlinedButton(onClick = { sheet = "r" }, enabled = state.genRecents.isNotEmpty() && !running, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.hgen_recent_button_fmt, state.genRecents.size))
            }
        }
    }
    sheet?.let { which ->
        ModalBottomSheet(onDismissRequest = { sheet = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM)) {
                if (which == "t") {
                    Text(stringResource(R.string.hgen_tpl_button), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.hgen_tpl_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    GenerationTemplate.values().forEach { t ->
                        HorizontalDivider(Modifier.padding(vertical = Dimens.SpaceXS))
                        Column(Modifier.fillMaxWidth().clickable { vm.applyGenerationTemplate(t, tNames.getValue(t)); sheet = null }.padding(vertical = Dimens.SpaceSM)) {
                            Text(tNames.getValue(t), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(tDescs.getValue(t), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    Text(stringResource(R.string.hgen_recent_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.hgen_recent_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.genRecents.forEach { f ->
                        HorizontalDivider(Modifier.padding(vertical = Dimens.SpaceXS))
                        Column(Modifier.fillMaxWidth().clickable { vm.applyGenerationRecent(f); sheet = null }.padding(vertical = Dimens.SpaceSM)) {
                            Text(f.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "×${f.options.count} · " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ENGLISH).format(java.util.Date(f.savedAtMs)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.size(Dimens.SpaceLG))
            }
        }
    }
}

private fun Modifier.navigationBarsPadding(): Modifier = this.then(Modifier.navigationBarsPadding())

@Composable
private fun StatusLine(icon: ImageVector, text: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@Composable
private fun CredentialRows(rows: List<GeneratedCredential>, onCopy: ((GeneratedCredential) -> Unit)? = null) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            rows.forEach { c ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(c.username, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, fontFamily = MgtikMono)
                    Text(c.password, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = MgtikMono)
                    onCopy?.let { cb -> androidx.compose.material3.IconButton(onClick = { cb(c) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.ContentCopy, stringResource(R.string.hotspot_gen_copy), Modifier.size(16.dp)) } }
                }
            }
        }
    }
}

/** التقدم ثم النتيجة الفعلية: ما أُنشئ، وما فشل مع سببه، وما لم يُجرَّب؛ النجاح الكامل فقط حين لا إخفاق ولا متبقٍّ. */
@Composable
private fun RunSection(run: GenerationRun, vm: HotspotViewModel) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val ext = LocalMgtikExtendedColors.current
    Group(stringResource(R.string.hgen_group_results)) {
        if (run.running) {
            LinearProgressIndicator(progress = { if (run.total == 0) 0f else run.done / run.total.toFloat() }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.hgen_progress_fmt, run.done, run.total), style = MaterialTheme.typography.labelMedium)
            return@Group
        }
        // النتيجة الفعلية بعد الانتهاء تُعرض في شاشة النتائج المستقلة (HotspotResultsScreen) فلا تُكرَّر هنا؛ يبقى التقدم وخطأ الإرسال الكلي فقط
        StatusLine(Icons.Default.ErrorOutline, run.errorText ?: stringResource(run.errorResId ?: R.string.ERR_UNKNOWN), MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = { vm.clearGenerationRun() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.hgen_result_dismiss)) }
    }
}
