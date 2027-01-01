package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.*
import ps.mgtik.hotspot.ui.theme.Dimens
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import ps.mgtik.hotspot.domain.generation.HotspotGeneration
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.PasswordMode
import ps.mgtik.hotspot.domain.generation.PasswordType
import ps.mgtik.hotspot.domain.generation.UserCreateRules
import ps.mgtik.hotspot.domain.generation.UserCreateRules.Field
import ps.mgtik.hotspot.ui.components.form.SaveFailureBanner
import ps.mgtik.hotspot.ui.viewmodel.FormSaveState
import ps.mgtik.hotspot.ui.viewmodel.HotspotUserForm
import ps.mgtik.hotspot.ui.viewmodel.UserCreateViewModel

@Composable
private fun Input(label: String, value: String, error: String? = null, number: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, isError = error != null,
        supportingText = error?.let { { Text(it) } },
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        modifier = Modifier.fillMaxWidth()
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        options.forEach { (k, t) -> FilterChip(selected = k == selected, onClick = { onSelect(k) }, label = { Text(t) }) }
    }
}

@Composable
private fun FormGroup(title: String) {
    HorizontalDivider()
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
}

/**
 * إنشاء مستخدم واحد أو دفعة: مجموعات منطقية، حقول حسب الاختيار، مراجعة قبل الحفظ، ومفضلات محلية.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun UserCreateSheet(
    profiles: List<String>, existingNames: Set<String>, busy: Boolean,
    save: FormSaveState = FormSaveState.Idle,
    onSingle: (HotspotUserForm) -> Unit,
    onBatch: (HotspotGenerationPlanner.Options, HotspotGenerationPlanner.Plan) -> Unit,
    onDismiss: () -> Unit,
    vm: UserCreateViewModel = hiltViewModel()
) {
    val favorites by vm.favorites.collectAsState()
    var group by remember { mutableStateOf(false) }
    var o by remember { mutableStateOf(HotspotGenerationPlanner.Options(prefix = "", passwordMode = PasswordMode.SAME_AS_USERNAME)) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var limitIn by remember { mutableStateOf("") }
    var limitOut by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf(false) }
    var activeFavorite by remember { mutableStateOf<String?>(null) }
    var favoriteName by remember { mutableStateOf("") }
    var defaultApplied by remember { mutableStateOf(false) }

    fun apply(id: String) {
        val f = favorites.orEmpty().firstOrNull { it.id == id } ?: return
        o = vm.options(f); group = f.groupMode; limitIn = f.limitBytesIn; limitOut = f.limitBytesOut
        activeFavorite = f.id; favoriteName = f.name; password = ""; review = false
    }
    LaunchedEffect(favorites) {
        val list = favorites ?: return@LaunchedEffect
        if (!defaultApplied) { defaultApplied = true; list.firstOrNull { it.isDefault }?.let { apply(it.id) } }
    }

    val errors = if (group) emptyMap() else UserCreateRules.validate(name, o, limitIn, limitOut, mac, ip, existingNames, profiles.toSet())
    val plan = remember(group, o, existingNames) { if (group) HotspotGenerationPlanner.plan(o, existingNames) else null }
    val unknownProfile = o.profile.isNotBlank() && profiles.isNotEmpty() && o.profile !in profiles
    val valid = if (group) plan?.valid == true && !unknownProfile else errors.isEmpty()

    val eRequired = stringResource(R.string.hprof_err_required)
    val eDuplicate = stringResource(R.string.hprof_err_duplicate)
    val eProfile = stringResource(R.string.arch_err_profile_missing)
    val eFormat = stringResource(R.string.ucf_err_format)
    fun err(f: Field): String? = when (errors[f]) {
        UserCreateRules.Problem.REQUIRED -> eRequired
        UserCreateRules.Problem.DUPLICATE -> eDuplicate
        UserCreateRules.Problem.UNKNOWN_PROFILE -> eProfile
        UserCreateRules.Problem.FORMAT -> eFormat
        null -> null
    }
    fun planErr(f: HotspotGenerationPlanner.Field): String? = if (plan?.errors?.containsKey(f) == true) eFormat else null
    val singlePassword = if (o.passwordMode == PasswordMode.SAME_AS_USERNAME) name.trim() else password
    fun bytes(v: String) = HotspotGenerationPlanner.parseBytes(v)?.toString().orEmpty()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Text(stringResource(R.string.hotspot_action_add_user), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            if (review) {
                val summary = listOfNotNull(
                    if (group) stringResource(R.string.ucf_count) to o.count.toString() else stringResource(R.string.hotspot_field_name) to name.trim(),
                    if (group) stringResource(R.string.ucf_range) to "${plan?.firstUsername} … ${plan?.lastUsername}"
                    else stringResource(R.string.hotspot_field_password) to singlePassword.ifEmpty { stringResource(R.string.ucf_empty_password) },
                    stringResource(R.string.hotspot_field_profile) to o.profile,
                    o.server.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_server) to it },
                    o.limitUptime.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_limit_uptime) to it },
                    o.limitBytesTotal.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_limit_bytes) to it },
                    o.comment.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_comment) to it },
                    limitIn.takeIf { !group && it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_limit_bytes_in) to it },
                    limitOut.takeIf { !group && it.isNotBlank() }?.let { stringResource(R.string.hotspot_field_limit_bytes_out) to it }
                )
                summary.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(k); Text(v, fontWeight = FontWeight.Medium) }
                }
                // فشل الإنشاء يظهر هنا بسببه (مع نص الراوتر) وتبقى المدخلات؛ «رجوع» يعدّلها
                (save as? FormSaveState.Failed)?.takeIf { !group }?.let { SaveFailureBanner(it, null) }
                Button(
                    enabled = valid && !busy, modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (group) plan?.let { onBatch(o, it) }
                        else onSingle(HotspotUserForm(
                            name = name.trim(), password = singlePassword, profile = o.profile, comment = o.comment, limitUptime = o.limitUptime,
                            limitBytesTotal = bytes(o.limitBytesTotal), email = email, macAddress = mac,
                            limitBytesIn = bytes(limitIn), limitBytesOut = bytes(limitOut), server = o.server, address = ip
                        ))
                    }
                ) {
                    when {
                        busy && !group -> {
                            MgtikSpinner(Modifier.size(Dimens.IconSizeMedium), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = Dimens.SpaceXXS)
                            Spacer(Modifier.width(Dimens.SpaceSM)); Text(stringResource(R.string.hform_saving))
                        }
                        save is FormSaveState.Failed && !group -> Text(stringResource(R.string.hform_retry))
                        else -> Text(stringResource(R.string.ucf_confirm))
                    }
                }
                TextButton(onClick = { review = false }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_back)) }
                return@Column
            }

            if (favorites.orEmpty().isNotEmpty()) {
                Text(stringResource(R.string.ucf_favorites), style = MaterialTheme.typography.labelLarge)
                Choices(favorites.orEmpty().map { it.id to (if (it.isDefault) "★ ${it.name}" else it.name) }, activeFavorite.orEmpty()) { apply(it) }
            }
            Choices(listOf(false to stringResource(R.string.ucf_single), true to stringResource(R.string.ucf_group)), group) {
                group = it
                // الدفعة لا تقبل كلمة مرور فارغة؛ القيم المشتركة بين الوضعين تبقى
            }

            FormGroup(stringResource(R.string.ucf_section_identity))
            Choices(
                listOf(
                    HotspotGeneration.UserType.NUMERIC to stringResource(R.string.ucf_numbers),
                    HotspotGeneration.UserType.LETTERS to stringResource(R.string.ucf_letters),
                    HotspotGeneration.UserType.ALPHANUMERIC to stringResource(R.string.ucf_alnum)
                ), o.userType
            ) { o = o.copy(userType = it) }
            Input(stringResource(R.string.ucf_prefix), o.prefix, planErr(HotspotGenerationPlanner.Field.PREFIX)) { o = o.copy(prefix = it) }
            val numeric = o.userType == HotspotGeneration.UserType.NUMERIC
            Input(
                stringResource(R.string.ucf_length), (if (numeric) o.digits else o.randomLength).toString(),
                planErr(HotspotGenerationPlanner.Field.DIGITS) ?: planErr(HotspotGenerationPlanner.Field.RANDOM_LENGTH), number = true
            ) { t -> val n = t.filter(Char::isDigit).take(2).toIntOrNull() ?: 0; o = if (numeric) o.copy(digits = n) else o.copy(randomLength = n) }
            if (group) {
                Input(stringResource(R.string.ucf_count), o.count.toString(), planErr(HotspotGenerationPlanner.Field.COUNT), number = true) {
                    o = o.copy(count = it.filter(Char::isDigit).take(5).toIntOrNull() ?: 0)
                }
                if (numeric) {
                    Choices(listOf(false to stringResource(R.string.ucf_sequential), true to stringResource(R.string.ucf_random)), o.randomNumbers) { o = o.copy(randomNumbers = it) }
                    if (!o.randomNumbers) Input(stringResource(R.string.ucf_start), o.startSerial.toString(), planErr(HotspotGenerationPlanner.Field.START), number = true) {
                        o = o.copy(startSerial = it.filter(Char::isDigit).take(12).toLongOrNull() ?: 0)
                    }
                }
                planErr(HotspotGenerationPlanner.Field.SPACE)?.let { Text(stringResource(R.string.ucf_err_space), color = MaterialTheme.colorScheme.error) }
            } else {
                Input(stringResource(R.string.hotspot_field_name), name, err(Field.NAME)) { name = it }
                OutlinedButton(onClick = { UserCreateRules.generateName(o, existingNames)?.let { name = it } }) { Text(stringResource(R.string.ucf_generate_name)) }
            }

            FormGroup(stringResource(R.string.hotspot_field_password))
            Choices(
                listOf(
                    PasswordMode.SAME_AS_USERNAME to stringResource(R.string.ucf_pw_same),
                    PasswordMode.RANDOM to stringResource(R.string.ucf_random),
                    PasswordMode.FIXED to stringResource(R.string.ucf_pw_manual)
                ), o.passwordMode
            ) { o = o.copy(passwordMode = it); password = "" }
            if (o.passwordMode == PasswordMode.RANDOM) {
                Choices(
                    listOf(
                        PasswordType.NUMERIC_ONLY to stringResource(R.string.ucf_numbers),
                        PasswordType.LETTERS_ONLY to stringResource(R.string.ucf_letters),
                        PasswordType.ALPHANUMERIC to stringResource(R.string.ucf_alnum)
                    ), o.passwordType
                ) { o = o.copy(passwordType = it); password = "" }
                Input(stringResource(R.string.ucf_length), o.passwordLength.toString(), planErr(HotspotGenerationPlanner.Field.PASSWORD_LENGTH), number = true) {
                    o = o.copy(passwordLength = it.filter(Char::isDigit).take(2).toIntOrNull() ?: 0); password = ""
                }
            }
            if (group && o.passwordMode == PasswordMode.FIXED) {
                Input(stringResource(R.string.hotspot_field_password), o.fixedPassword, planErr(HotspotGenerationPlanner.Field.FIXED_PASSWORD)) { o = o.copy(fixedPassword = it) }
            }
            if (!group && o.passwordMode != PasswordMode.SAME_AS_USERNAME) {
                Input(stringResource(R.string.hotspot_field_password), password) { password = it }
                if (o.passwordMode == PasswordMode.RANDOM) OutlinedButton(onClick = { UserCreateRules.generatePassword(o)?.let { password = it } }) {
                    Text(stringResource(R.string.ucf_generate_password))
                }
            }

            FormGroup(stringResource(R.string.ucf_section_package))
            Choices(profiles.map { it to it }, o.profile) { o = o.copy(profile = it) }
            val profileError = err(Field.PROFILE) ?: eProfile.takeIf { unknownProfile } ?: eRequired.takeIf { o.profile.isBlank() }
            profileError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Input(stringResource(R.string.hotspot_field_limit_uptime), o.limitUptime, err(Field.LIMIT_UPTIME) ?: planErr(HotspotGenerationPlanner.Field.LIMIT_UPTIME)) { o = o.copy(limitUptime = it) }
            Input(stringResource(R.string.ucf_limit_total), o.limitBytesTotal, err(Field.LIMIT_BYTES) ?: planErr(HotspotGenerationPlanner.Field.LIMIT_BYTES)) { o = o.copy(limitBytesTotal = it) }
            Input(stringResource(R.string.hotspot_field_comment), o.comment, planErr(HotspotGenerationPlanner.Field.COMMENT)) { o = o.copy(comment = it) }

            TextButton(onClick = { advanced = !advanced }) { Text(stringResource(R.string.ucf_advanced)) }
            // خطأ في حقل متقدم يفتح القسم كي لا يبقى الزر معطلاً بلا سبب ظاهر
            if (advanced || listOf(Field.LIMIT_IN, Field.LIMIT_OUT, Field.MAC, Field.IP).any { it in errors }) {
                Input(stringResource(R.string.hotspot_field_server), o.server) { o = o.copy(server = it) }
                if (!group) {
                    Input(stringResource(R.string.hotspot_field_limit_bytes_in), limitIn, err(Field.LIMIT_IN)) { limitIn = it }
                    Input(stringResource(R.string.hotspot_field_limit_bytes_out), limitOut, err(Field.LIMIT_OUT)) { limitOut = it }
                    Input(stringResource(R.string.hotspot_field_email), email) { email = it }
                    Input(stringResource(R.string.hotspot_field_ip), ip, err(Field.IP)) { ip = it }
                    Input(stringResource(R.string.hotspot_field_mac), mac, err(Field.MAC)) { mac = it }
                }
            }

            FormGroup(stringResource(R.string.ucf_favorites))
            Input(stringResource(R.string.ucf_favorite_name), favoriteName) { favoriteName = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedButton(enabled = favoriteName.isNotBlank(), onClick = { vm.save(favoriteName, activeFavorite, o, group, limitIn, limitOut) }) {
                    Text(stringResource(R.string.ucf_save_favorite))
                }
                activeFavorite?.let { id ->
                    OutlinedButton(onClick = { vm.setDefault(id) }) { Text(stringResource(R.string.ucf_set_default)) }
                    TextButton(onClick = { activeFavorite = null; favoriteName = "" }) { Text(stringResource(R.string.ucf_new_favorite)) }
                    TextButton(onClick = { vm.delete(id); activeFavorite = null; favoriteName = "" }) {
                        Text(stringResource(R.string.ucf_delete_favorite), color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Button(
                enabled = valid && !busy, modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (!group && o.passwordMode == PasswordMode.RANDOM && password.isBlank()) password = UserCreateRules.generatePassword(o).orEmpty()
                    review = true
                }
            ) { Text(stringResource(R.string.ucf_review)) }
        }
    }
}
