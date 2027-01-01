package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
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
internal fun CreateProfileDialog(
    categories: List<ProfileCategory>,
    classifications: List<ProfileClassification>,
    validationErrors: Map<String, Int>,
    isSubmitting: Boolean,
    linkableProfiles: List<ps.mgtik.hotspot.domain.model.RouterProfileOption>,
    linkableLoading: Boolean,
    linkableErrorResId: Int?,
    routerLimitationNames: List<String>,
    onReloadLinkable: () -> Unit,
    onFieldEdited: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (
        routerName: String, displayNameAr: String, rateLimitText: String,
        categoryId: String?, classificationKey: String?,
        limitUptimeText: String, limitUptimeUnit: UptimeUnit, limitTransferText: String, limitTransferUnit: TransferUnit,
        linkExistingName: String?, ops: ps.mgtik.hotspot.ui.viewmodel.PackageOps,
        limitationNames: List<String>, limitationsReference: Boolean,
        limitExtras: ps.mgtik.hotspot.domain.model.PackageLimitExtras?
    ) -> Unit
) {
    // §Burst وحدّا التنزيل/الرفع المنفصلان (للـ Limitation الجديدة فقط)
    val burstForm = remember { ps.mgtik.hotspot.ui.components.um.UmBurstFormState() }
    val advForm = remember { ps.mgtik.hotspot.ui.components.um.UmAdvancedFormState() }
    var downloadMb by rememberSaveable { mutableStateOf("") }
    var uploadMb by rememberSaveable { mutableStateOf("") }
    // §7: Limitation جديدة باسم يدوي (MANAGE) أو مكوّنات موجودة/مشتركة (REFERENCE: تُربط ولا تُعدَّل)
    var limUseExisting by rememberSaveable { mutableStateOf(false) }
    var limNewName by rememberSaveable { mutableStateOf("") }
    var limPicked by rememberSaveable { mutableStateOf(setOf<String>()) }
    val limNameTaken = !limUseExisting && limNewName.isNotBlank() && routerLimitationNames.any { it.equals(limNewName.trim(), ignoreCase = true) }
    var validityText by rememberSaveable { mutableStateOf("") }
    var validityUnitName by rememberSaveable { mutableStateOf(ps.mgtik.hotspot.ui.viewmodel.ValidityUnit.DAYS.name) }
    var validityUnlimited by rememberSaveable { mutableStateOf(false) }
    var sharedText by rememberSaveable { mutableStateOf("") }
    var sharedUnlimited by rememberSaveable { mutableStateOf(false) }
    var startAssigned by rememberSaveable { mutableStateOf(false) }
    // وضع الإنشاء: إنشاء على الراوتر (الافتراضي) أو ربط بروفايل موجود عليه (محلي فقط)
    var linkMode by rememberSaveable { mutableStateOf(false) }
    var linkedName by rememberSaveable { mutableStateOf<String?>(null) }
    var limitUptime by rememberSaveable { mutableStateOf("") }
    var limitUptimeUnitName by rememberSaveable { mutableStateOf(UptimeUnit.HOURS.name) }
    var limitTransfer by rememberSaveable { mutableStateOf("") }
    var limitTransferUnitName by rememberSaveable { mutableStateOf(TransferUnit.GB.name) }
    val limitUptimeUnit = UptimeUnit.valueOf(limitUptimeUnitName)
    val limitTransferUnit = TransferUnit.valueOf(limitTransferUnitName)
    var rName by rememberSaveable { mutableStateOf("") }
    var arName by rememberSaveable { mutableStateOf("") }
    var rateLimit by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var classificationKey by rememberSaveable { mutableStateOf<String?>(null) }
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val focusManager = LocalFocusManager.current
    val ltrText = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
    val parsedRate = ProfileInputValidator.parseRateLimit(rateLimit)
    fun mbToBytes(s: String): Long? = s.toLongOrNull()?.takeIf { it > 0 }?.let { it * 1_048_576L }
    val extras = advForm.toExtras(ps.mgtik.hotspot.domain.model.PackageLimitExtras(
        downloadBytes = mbToBytes(downloadMb), uploadBytes = mbToBytes(uploadMb),
        burstRxKbps = burstForm.burstRx.rateKbps, burstRxThresholdKbps = burstForm.burstRx.thresholdKbps, burstRxTimeSeconds = burstForm.burstRx.timeSeconds,
        burstTxKbps = burstForm.burstTx.rateKbps, burstTxThresholdKbps = burstForm.burstTx.thresholdKbps, burstTxTimeSeconds = burstForm.burstTx.timeSeconds
    ))
    val extrasUsed = !linkMode && !limUseExisting
    val transferBytes = (UsageLimits.parseTransfer(limitTransfer, limitTransferUnit) as? UsageLimits.Parsed.Value)?.amount
    // نفس قواعد طبقة الراوتر؛ السرعة القصوى المنفوذة هنا من حقل السرعة (القيمة الموروثة من تصنيف تُتحقق في الراوتر)
    val limitIssues = if (!extrasUsed) emptyList() else if (parsedRate == null) advForm.scheduleIssues() else UmLimitRules.validate(
        UmLimitation("new", parsedRate.rxKbps, parsedRate.txKbps, null, transferBytes,
            downloadBytes = extras.downloadBytes, uploadBytes = extras.uploadBytes, burstRx = burstForm.burstRx, burstTx = burstForm.burstTx)
    ) + UmLimitRules.validate(null, ps.mgtik.hotspot.data.userman.UmLimitationSpec(
        "new", rxKbps = parsedRate.rxKbps, txKbps = parsedRate.txKbps, transferBytes = transferBytes,
        downloadBytes = extras.downloadBytes, uploadBytes = extras.uploadBytes,
        priority = advForm.priority.takeIf { it != UmLimitRules.PRIORITY_DEFAULT },
        resetInterval = advForm.reset.takeIf { it != ps.mgtik.hotspot.data.userman.UmResetInterval.DISABLED },
        uptimeSeconds = (UsageLimits.parseUptime(limitUptime, limitUptimeUnit) as? UsageLimits.Parsed.Value)?.amount
    )).filter { it.code in setOf(UmLimitRules.PRIORITY_INVALID, UmLimitRules.PRIORITY_NEEDS_RATE, UmLimitRules.RESET_NEEDS_LIMIT) } + advForm.scheduleIssues()
    val moveNext = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) })

    // ───────────── المعالج متعدد الخطوات: حالة التنقل والتحقق المحلي (واجهة فقط؛ التحقق النهائي في ProfilesViewModel) ─────────────
    val steps = if (linkMode) listOf(CreateStep.IDENTITY, CreateStep.REVIEW) else buildList {
        add(CreateStep.IDENTITY); add(CreateStep.SPEED); add(CreateStep.USAGE)
        if (extrasUsed) add(CreateStep.ADVANCED)
        add(CreateStep.REVIEW)
    }
    var stepName by rememberSaveable { mutableStateOf(CreateStep.IDENTITY.name) }
    var attempted by rememberSaveable { mutableStateOf(setOf<String>()) }
    val step = CreateStep.valueOf(stepName).takeIf { it in steps } ?: steps.first()
    val index = steps.indexOf(step)
    val scroll = rememberScrollState()
    LaunchedEffect(step) { scroll.scrollTo(0) }

    val uptimeParsed = UsageLimits.parseUptime(limitUptime, limitUptimeUnit)
    val transferParsed = UsageLimits.parseTransfer(limitTransfer, limitTransferUnit)
    val packageOps = ps.mgtik.hotspot.ui.viewmodel.PackageOps(
        validityText, ps.mgtik.hotspot.ui.viewmodel.ValidityUnit.valueOf(validityUnitName), validityUnlimited,
        sharedText, sharedUnlimited, startAssigned
    )
    val extrasToSend = extras.takeIf {
        extrasUsed && (it.downloadBytes != null || it.uploadBytes != null || it.burstRxKbps > 0 || it.burstTxKbps > 0 ||
            it.priority != null || it.resetInterval != null || it.scheduleFromSeconds != null)
    }

    fun errorsOf(s: CreateStep): Map<String, Int> = when (s) {
        CreateStep.IDENTITY -> buildMap<String, Int> {
            if (linkMode) { if (linkableProfiles.none { it.name == linkedName }) put(ProfileField.LINK_PROFILE, R.string.profile_error_link_required) }
            else if (!ProfileInputValidator.isRouterNameValid(rName)) put(ProfileField.ROUTER_NAME, R.string.profile_error_router_name)
            if (arName.isBlank()) put(ProfileField.DISPLAY_NAME_AR, R.string.profile_error_name_required)
            if (categoryId == null) put(WIZ_CATEGORY, R.string.profile_wizard_category_required)
        }
        CreateStep.SPEED -> buildMap<String, Int> {
            if (parsedRate == null) put(ProfileField.RATE_LIMIT, R.string.profile_error_rate_invalid)
            if (limNameTaken) put(WIZ_LIM_NAME, R.string.um_pick_lim_name_exists)
            if (limUseExisting && limPicked.isEmpty()) put(WIZ_LIM_PICK, R.string.profile_wizard_pick_limitation)
        }
        CreateStep.USAGE -> buildMap<String, Int> {
            if (uptimeParsed is UsageLimits.Parsed.Invalid) put(ProfileField.LIMIT_UPTIME, R.string.profile_error_limit_uptime)
            if (transferParsed is UsageLimits.Parsed.Invalid) put(ProfileField.LIMIT_TRANSFER, R.string.profile_error_limit_transfer)
            if (ps.mgtik.hotspot.ui.viewmodel.PackageOpsParser.validityHours(packageOps) == -1) put(ProfileField.VALIDITY, R.string.profile_error_validity)
            if (ps.mgtik.hotspot.ui.viewmodel.PackageOpsParser.sharedUsers(packageOps) == -1) put(ProfileField.SHARED_USERS, R.string.profile_error_shared_users)
        }
        CreateStep.ADVANCED, CreateStep.REVIEW -> emptyMap()
    }
    fun stepValid(s: CreateStep) = errorsOf(s).isEmpty() && (s != CreateStep.ADVANCED || limitIssues.isEmpty())
    /** الخطأ المعروض لحقل: المحلي بعد محاولة تجاوز الخطوة، ثم خطأ التحقق النهائي القادم من الـ ViewModel. */
    fun shown(s: CreateStep, field: String): Int? =
        (if (s.name in attempted) errorsOf(s)[field] else null) ?: validationErrors[field]

    // خطأ تحقق نهائي من الـ ViewModel بعد «إنشاء»: انتقل إلى أول خطوة تحوي الحقل المعيب
    LaunchedEffect(validationErrors) {
        if (validationErrors.isNotEmpty()) {
            val target = steps.firstOrNull { st -> st != CreateStep.REVIEW && st.fields.any { it in validationErrors } }
            if (target != null) stepName = target.name
        }
    }

    fun goNext() {
        if (!stepValid(step)) { attempted = attempted + step.name; return }
        stepName = steps[(index + 1).coerceAtMost(steps.lastIndex)].name
    }
    fun submit() {
        val bad = steps.firstOrNull { it != CreateStep.REVIEW && !stepValid(it) }
        if (bad != null) { attempted = attempted + bad.name; stepName = bad.name; return }
        onSubmit(
            rName, arName, rateLimit, categoryId, classificationKey,
            limitUptime, limitUptimeUnit, limitTransfer, limitTransferUnit,
            if (linkMode) (linkedName ?: "") else null,
            packageOps,
            if (limUseExisting) limPicked.toList() else listOfNotNull(limNewName.trim().takeIf { it.isNotEmpty() }),
            limUseExisting,
            extrasToSend
        )
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                // الرأس: إغلاق + العنوان + رقم الخطوة
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Dimens.SpaceSM, vertical = Dimens.SpaceXS),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss, enabled = !isSubmitting) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_cancel))
                    }
                    Text(
                        stringResource(R.string.profile_dialog_new_title),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                    )
                    Text(
                        stringResource(R.string.profile_wizard_step_fmt, index + 1, steps.size),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = Dimens.SpaceMD)
                    )
                }
                // مؤشر التقدم
                Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    LinearProgressIndicator(
                        progress = { (index + 1f) / steps.size },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(Dimens.SpaceXXS))
                    )
                    WizardStepper(steps = steps, current = index, enabled = !isSubmitting) { stepName = steps[it].name }
                }
                // المحتوى (عمود واحد متمركز بعرض أقصى على الشاشات الكبيرة)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(scroll)
                            .padding(horizontal = Dimens.SpaceLG, vertical = Dimens.SpaceMD),
                        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
                    ) {
                        WizardStepHeader(step)
                        when (step) {
                            CreateStep.IDENTITY -> {
                                WizardSection(R.string.profile_wizard_sec_source) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                                        FilterChip(
                                            selected = !linkMode, enabled = !isSubmitting,
                                            onClick = { linkMode = false; onFieldEdited(ProfileField.LINK_PROFILE) },
                                            label = { Text(stringResource(R.string.profile_mode_create)) }
                                        )
                                        FilterChip(
                                            selected = linkMode, enabled = !isSubmitting,
                                            onClick = { linkMode = true; onFieldEdited(ProfileField.LINK_PROFILE) },
                                            label = { Text(stringResource(R.string.profile_mode_link)) }
                                        )
                                    }
                                    if (linkMode) {
                                        RouterProfileDropdown(
                                            options = linkableProfiles, selected = linkedName, loading = linkableLoading, enabled = !isSubmitting,
                                            isError = shown(step, ProfileField.LINK_PROFILE) != null,
                                            onSelected = { linkedName = it; onFieldEdited(ProfileField.LINK_PROFILE) }
                                        )
                                        (shown(step, ProfileField.LINK_PROFILE) ?: linkableErrorResId)?.let {
                                            Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                        }
                                        if (!linkableLoading && linkableErrorResId == null && linkableProfiles.isEmpty()) {
                                            Text(stringResource(R.string.profile_link_none_available), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        TextButton(onClick = onReloadLinkable, enabled = !isSubmitting && !linkableLoading) {
                                            Text(stringResource(R.string.profile_link_reload))
                                        }
                                        Text(stringResource(R.string.profile_link_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        // الإعدادات التي ستُحفظ هي إعدادات الراوتر الفعلية (للقراءة فقط): لا تُدخَل ولا تُعدَّل هنا
                                        linkableProfiles.firstOrNull { it.name == linkedName }?.let { RouterSettingsSummary(it) }
                                    }
                                }
                                WizardSection(R.string.profile_wizard_sec_names) {
                                    OutlinedTextField(
                                        value = arName,
                                        onValueChange = { arName = it; onFieldEdited(ProfileField.DISPLAY_NAME_AR) },
                                        label = { Text(stringResource(R.string.profile_field_ar_name)) },
                                        isError = shown(step, ProfileField.DISPLAY_NAME_AR) != null,
                                        supportingText = { shown(step, ProfileField.DISPLAY_NAME_AR)?.let { Text(stringResource(it)) } },
                                        enabled = !isSubmitting, singleLine = true,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), keyboardActions = moveNext,
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                                    )
                                    if (!linkMode) OutlinedTextField(
                                        value = rName,
                                        onValueChange = { rName = it.filterNot(Char::isWhitespace); onFieldEdited(ProfileField.ROUTER_NAME) },
                                        label = { Text(stringResource(R.string.profile_field_router_name)) },
                                        isError = shown(step, ProfileField.ROUTER_NAME) != null,
                                        supportingText = { shown(step, ProfileField.ROUTER_NAME)?.let { Text(stringResource(it)) } },
                                        enabled = !isSubmitting, singleLine = true, textStyle = ltrText,
                                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                                    )
                                }
                                // الفئة إلزامية (الباقة ترث تصنيفها النظامي منها): تُعرض الفئات المصنّفة والنشطة فقط. التصنيف اختياري
                                WizardSection(R.string.profile_wizard_sec_classify) {
                                    if (categories.isNotEmpty()) {
                                        OptionalDropdownField(
                                            label = stringResource(R.string.profile_field_category),
                                            options = categories
                                                .filter { it.systemClass != null && it.status == ps.mgtik.hotspot.domain.model.CategoryStatus.ACTIVE }
                                                .map { it.id to ((if (isRtl) it.nameAr else it.nameEn).ifBlank { it.nameAr } + " — " + stringResource(systemClassLabelRes(it.systemClass!!))) },
                                            selectedKey = categoryId, enabled = !isSubmitting, onSelected = { categoryId = it }
                                        )
                                    }
                                    shown(step, WIZ_CATEGORY)?.let {
                                        Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (classifications.isNotEmpty()) {
                                        OptionalDropdownField(
                                            label = stringResource(R.string.profile_field_classification),
                                            options = classifications.filter { it.status == ps.mgtik.hotspot.domain.model.CategoryStatus.ACTIVE }.map { it.key to it.nameAr },
                                            selectedKey = classificationKey, enabled = !isSubmitting, onSelected = { classificationKey = it }
                                        )
                                    }
                                }
                            }

                            CreateStep.SPEED -> {
                                WizardSection(R.string.profile_wizard_sec_rate) {
                                    OutlinedTextField(
                                        value = rateLimit,
                                        onValueChange = { rateLimit = it.filterNot(Char::isWhitespace); onFieldEdited(ProfileField.RATE_LIMIT) },
                                        label = { Text(stringResource(R.string.profile_field_rate_limit)) },
                                        isError = shown(step, ProfileField.RATE_LIMIT) != null,
                                        supportingText = { Text(stringResource(shown(step, ProfileField.RATE_LIMIT) ?: R.string.profile_rate_hint)) },
                                        enabled = !isSubmitting, singleLine = true, textStyle = ltrText,
                                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                                    )
                                }
                                // §7: Limitation جديدة باسم يدوي (MANAGE) أو مكوّنات موجودة/مشتركة (REFERENCE: تُربط ولا تُعدَّل)
                                WizardSection(R.string.profile_wizard_sec_limitation) {
                                    Text(stringResource(R.string.um_pick_lim_title), style = MaterialTheme.typography.labelLarge)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        androidx.compose.material3.RadioButton(selected = !limUseExisting, onClick = { limUseExisting = false }, enabled = !isSubmitting)
                                        Text(stringResource(R.string.um_pick_lim_new), style = MaterialTheme.typography.bodyMedium)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        androidx.compose.material3.RadioButton(selected = limUseExisting, onClick = { limUseExisting = true }, enabled = !isSubmitting)
                                        Text(stringResource(R.string.um_pick_lim_existing), style = MaterialTheme.typography.bodyMedium)
                                    }
                                    if (!limUseExisting) {
                                        OutlinedTextField(
                                            value = limNewName,
                                            onValueChange = { limNewName = it.filterNot(Char::isWhitespace) },
                                            label = { Text(stringResource(R.string.um_pick_lim_new_name)) },
                                            isError = limNameTaken,
                                            supportingText = { if (limNameTaken) Text(stringResource(R.string.um_pick_lim_name_exists)) },
                                            enabled = !isSubmitting, singleLine = true, textStyle = ltrText,
                                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                                        )
                                    } else {
                                        if (routerLimitationNames.isEmpty()) Text(stringResource(R.string.um_pick_lim_none), style = MaterialTheme.typography.bodySmall)
                                        routerLimitationNames.forEach { n ->
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                androidx.compose.material3.Checkbox(
                                                    checked = n in limPicked, enabled = !isSubmitting,
                                                    onCheckedChange = { on -> limPicked = if (on) limPicked + n else limPicked - n }
                                                )
                                                Text(n, style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                        shown(step, WIZ_LIM_PICK)?.let {
                                            Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }

                            CreateStep.USAGE -> {
                                // حدود الاستخدام لكل فترة (اختيارية): تُحفظ في الباقة وتُدفع إلى الراوتر معها
                                WizardSection(R.string.profile_wizard_sec_limits) {
                                    OutlinedTextField(
                                        value = limitUptime,
                                        onValueChange = { new -> if (new.all(Char::isDigit)) { limitUptime = new.take(10); onFieldEdited(ProfileField.LIMIT_UPTIME) } },
                                        label = { Text(stringResource(R.string.profile_limit_uptime_label)) },
                                        isError = shown(step, ProfileField.LIMIT_UPTIME) != null,
                                        supportingText = { shown(step, ProfileField.LIMIT_UPTIME)?.let { Text(stringResource(it)) } },
                                        enabled = !isSubmitting, singleLine = true, textStyle = ltrText,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next), keyboardActions = moveNext,
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                                    )
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                                        UptimeUnit.values().forEach { unit ->
                                            FilterChip(
                                                selected = limitUptimeUnit == unit, onClick = { limitUptimeUnitName = unit.name }, enabled = !isSubmitting,
                                                label = { Text(stringResource(uptimeUnitRes(unit))) }
                                            )
                                        }
                                    }
                                    OutlinedTextField(
                                        value = limitTransfer,
                                        onValueChange = { new ->
                                            if (new.all { it.isDigit() || it == '.' } && new.count { it == '.' } <= 1) {
                                                limitTransfer = new.take(12); onFieldEdited(ProfileField.LIMIT_TRANSFER)
                                            }
                                        },
                                        label = { Text(stringResource(R.string.profile_limit_transfer_label)) },
                                        isError = shown(step, ProfileField.LIMIT_TRANSFER) != null,
                                        supportingText = { Text(stringResource(shown(step, ProfileField.LIMIT_TRANSFER) ?: R.string.profile_limit_hint)) },
                                        enabled = !isSubmitting, singleLine = true, textStyle = ltrText,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next), keyboardActions = moveNext,
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                                        TransferUnit.values().forEach { unit ->
                                            FilterChip(
                                                selected = limitTransferUnit == unit, onClick = { limitTransferUnitName = unit.name }, enabled = !isSubmitting,
                                                label = { Text(stringResource(transferUnitRes(unit))) }
                                            )
                                        }
                                    }
                                }
                                WizardSection(R.string.profile_wizard_sec_validity) {
                                    OutlinedTextField(
                                        value = validityText,
                                        onValueChange = { new -> if (new.all(Char::isDigit)) { validityText = new.take(5); onFieldEdited(ProfileField.VALIDITY) } },
                                        label = { Text(stringResource(R.string.profile_validity_label)) },
                                        isError = shown(step, ProfileField.VALIDITY) != null,
                                        supportingText = { shown(step, ProfileField.VALIDITY)?.let { Text(stringResource(it)) } },
                                        enabled = !isSubmitting && !validityUnlimited, singleLine = true, textStyle = ltrText,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next), keyboardActions = moveNext,
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                                    )
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                                        ps.mgtik.hotspot.ui.viewmodel.ValidityUnit.values().forEach { unit ->
                                            FilterChip(
                                                selected = validityUnitName == unit.name, onClick = { validityUnitName = unit.name },
                                                enabled = !isSubmitting && !validityUnlimited,
                                                label = { Text(stringResource(validityUnitRes(unit))) }
                                            )
                                        }
                                        FilterChip(
                                            selected = validityUnlimited,
                                            onClick = { validityUnlimited = !validityUnlimited; onFieldEdited(ProfileField.VALIDITY) },
                                            enabled = !isSubmitting,
                                            label = { Text(stringResource(R.string.profile_validity_unlimited)) }
                                        )
                                    }
                                    HorizontalDivider()
                                    OutlinedTextField(
                                        value = sharedText,
                                        onValueChange = { new -> if (new.all(Char::isDigit)) { sharedText = new.take(4); onFieldEdited(ProfileField.SHARED_USERS) } },
                                        label = { Text(stringResource(R.string.profile_shared_users_label)) },
                                        isError = shown(step, ProfileField.SHARED_USERS) != null,
                                        supportingText = { shown(step, ProfileField.SHARED_USERS)?.let { Text(stringResource(it)) } },
                                        enabled = !isSubmitting && !sharedUnlimited, singleLine = true, textStyle = ltrText,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                                    )
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                                        FilterChip(
                                            selected = sharedUnlimited,
                                            onClick = { sharedUnlimited = !sharedUnlimited; onFieldEdited(ProfileField.SHARED_USERS) },
                                            enabled = !isSubmitting,
                                            label = { Text(stringResource(R.string.profile_shared_users_unlimited)) }
                                        )
                                        FilterChip(
                                            selected = !startAssigned, onClick = { startAssigned = false }, enabled = !isSubmitting,
                                            label = { Text(stringResource(R.string.profile_start_first_auth)) }
                                        )
                                        FilterChip(
                                            selected = startAssigned, onClick = { startAssigned = true }, enabled = !isSubmitting,
                                            label = { Text(stringResource(R.string.profile_start_assigned)) }
                                        )
                                    }
                                }
                            }

                            CreateStep.ADVANCED -> WizardSection(R.string.profile_wizard_sec_advanced) {
                                OutlinedTextField(
                                    value = downloadMb, onValueChange = { downloadMb = it.filter(Char::isDigit).take(9) },
                                    label = { Text(stringResource(R.string.um_field_download_limit_mb)) },
                                    enabled = !isSubmitting, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(Dimens.RadiusMD)
                                )
                                OutlinedTextField(
                                    value = uploadMb, onValueChange = { uploadMb = it.filter(Char::isDigit).take(9) },
                                    label = { Text(stringResource(R.string.um_field_upload_limit_mb)) },
                                    enabled = !isSubmitting, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(Dimens.RadiusMD)
                                )
                                Text(stringResource(R.string.um_limits_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                val advCodes = setOf(UmLimitRules.PRIORITY_INVALID, UmLimitRules.PRIORITY_NEEDS_RATE, UmLimitRules.RESET_NEEDS_LIMIT, UmLimitRules.SCHEDULE_TIME_INVALID, UmLimitRules.SCHEDULE_NO_DAYS)
                                ps.mgtik.hotspot.ui.components.um.UmBurstFormSection(burstForm, parsedRate?.rxKbps ?: 0, parsedRate?.txKbps ?: 0, limitIssues.filter { it.code !in advCodes })
                                ps.mgtik.hotspot.ui.components.um.UmAdvancedFormSection(advForm, limitIssues.filter { it.code in advCodes }, !isSubmitting)
                            }

                            CreateStep.REVIEW -> CreateReview(
                                linkMode = linkMode, linkedName = linkedName, linkable = linkableProfiles,
                                arName = arName, rName = rName,
                                categoryLabel = categories.firstOrNull { it.id == categoryId }?.let { (if (isRtl) it.nameAr else it.nameEn).ifBlank { it.nameAr } },
                                classificationLabel = classifications.firstOrNull { it.key == classificationKey }?.nameAr,
                                rateLimit = rateLimit, limUseExisting = limUseExisting, limPicked = limPicked, limNewName = limNewName,
                                limitUptime = limitUptime, limitUptimeUnit = limitUptimeUnit, limitTransfer = limitTransfer, limitTransferUnit = limitTransferUnit,
                                validityText = validityText, validityUnit = ps.mgtik.hotspot.ui.viewmodel.ValidityUnit.valueOf(validityUnitName), validityUnlimited = validityUnlimited,
                                sharedText = sharedText, sharedUnlimited = sharedUnlimited, startAssigned = startAssigned,
                                downloadMb = downloadMb, uploadMb = uploadMb, extrasUsed = extrasUsed,
                                hasAdvanced = extrasToSend?.let { it.burstRxKbps > 0 || it.burstTxKbps > 0 || it.priority != null || it.resetInterval != null || it.scheduleFromSeconds != null } == true,
                                onEdit = { stepName = it.name }
                            )
                        }
                    }
                }
                // شريط التنقل السفلي
                Surface(tonalElevation = 3.dp, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                        Row(
                            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = Dimens.SpaceLG, vertical = Dimens.SpaceMD),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { if (index == 0) onDismiss() else stepName = steps[index - 1].name },
                                enabled = !isSubmitting, shape = RoundedCornerShape(Dimens.RadiusMD), modifier = Modifier.weight(1f)
                            ) {
                                if (index > 0) Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(Dimens.IconSizeSmall))
                                if (index > 0) Spacer(Modifier.width(Dimens.SpaceXS))
                                Text(stringResource(if (index == 0) R.string.action_cancel else R.string.profile_wizard_prev))
                            }
                            Button(
                                onClick = { if (step == CreateStep.REVIEW) submit() else goNext() },
                                enabled = !isSubmitting, shape = RoundedCornerShape(Dimens.RadiusMD), modifier = Modifier.weight(1.4f)
                            ) {
                                if (isSubmitting) {
                                    MgtikSpinner(Modifier.size(Dimens.IconSizeSmall), strokeWidth = Dimens.SpaceXXS, color = MaterialTheme.colorScheme.onPrimary)
                                } else if (step == CreateStep.REVIEW) {
                                    Text(stringResource(R.string.profile_btn_submit_queue))
                                } else {
                                    Text(stringResource(R.string.profile_wizard_next))
                                    Spacer(Modifier.width(Dimens.SpaceXS))
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(Dimens.IconSizeSmall))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val WIZ_CATEGORY = "wizCategory"
private const val WIZ_LIM_NAME = "wizLimName"
private const val WIZ_LIM_PICK = "wizLimPick"

/** خطوات إنشاء الباقة. [fields] الحقول التي يتحقق منها الـ ViewModel وتنتمي إلى الخطوة (للانتقال إليها عند الخطأ). */
private enum class CreateStep(@StringRes val titleRes: Int, @StringRes val descRes: Int, val icon: ImageVector, val fields: List<String>) {
    IDENTITY(R.string.profile_wizard_step_identity, R.string.profile_wizard_step_identity_desc, Icons.Default.Class,
        listOf(ProfileField.LINK_PROFILE, ProfileField.ROUTER_NAME, ProfileField.DISPLAY_NAME_AR)),
    SPEED(R.string.profile_wizard_step_speed, R.string.profile_wizard_step_speed_desc, Icons.Rounded.Speed, listOf(ProfileField.RATE_LIMIT)),
    USAGE(R.string.profile_wizard_step_usage, R.string.profile_wizard_step_usage_desc, Icons.Rounded.People,
        listOf(ProfileField.LIMIT_UPTIME, ProfileField.LIMIT_TRANSFER, ProfileField.VALIDITY, ProfileField.SHARED_USERS)),
    ADVANCED(R.string.profile_wizard_step_advanced, R.string.profile_wizard_step_advanced_desc, Icons.Default.Tune, emptyList()),
    REVIEW(R.string.profile_wizard_step_review, R.string.profile_wizard_step_review_desc, Icons.Rounded.Info, emptyList())
}

private fun uptimeUnitRes(u: UptimeUnit): Int = when (u) {
    UptimeUnit.MINUTES -> R.string.profile_limit_unit_minutes
    UptimeUnit.HOURS -> R.string.profile_limit_unit_hours
    UptimeUnit.DAYS -> R.string.profile_limit_unit_days
}

private fun transferUnitRes(u: TransferUnit): Int = if (u == TransferUnit.MB) R.string.profile_limit_unit_mb else R.string.profile_limit_unit_gb

private fun validityUnitRes(u: ps.mgtik.hotspot.ui.viewmodel.ValidityUnit): Int = when (u) {
    ps.mgtik.hotspot.ui.viewmodel.ValidityUnit.HOURS -> R.string.profile_limit_unit_hours
    ps.mgtik.hotspot.ui.viewmodel.ValidityUnit.DAYS -> R.string.profile_limit_unit_days
    ps.mgtik.hotspot.ui.viewmodel.ValidityUnit.MONTHS -> R.string.profile_validity_unit_months
}

/** مؤشر الخطوات: دوائر مرقّمة بينها خطوط؛ المكتملة تُعرض بعلامة صح ويمكن الرجوع إليها بالنقر. */
@Composable
private fun WizardStepper(steps: List<CreateStep>, current: Int, enabled: Boolean, onJumpBack: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        steps.forEachIndexed { i, _ ->
            val done = i < current
            val active = i == current
            val bg = when {
                active -> MaterialTheme.colorScheme.primary
                done -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(bg).clickable(enabled = enabled && done) { onJumpBack(i) },
                contentAlignment = Alignment.Center
            ) {
                if (done) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                else Text(
                    "${i + 1}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (i < steps.lastIndex) {
                Box(
                    Modifier.weight(1f).height(2.dp)
                        .background(if (i < current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                )
            }
        }
    }
}

/** عنوان الخطوة ووصفها المختصر. */
@Composable
private fun WizardStepHeader(step: CreateStep) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(step.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(step.titleRes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(step.descRes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** مجموعة إدخالات مترابطة داخل الخطوة (بطاقة بعنوان)؛ [onEdit] يضيف زر «تعديل» (في المراجعة). */
@Composable
private fun WizardSection(@StringRes titleRes: Int, onEdit: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(Dimens.RadiusLG),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (onEdit != null) TextButton(onClick = onEdit) { Text(stringResource(R.string.profile_wizard_edit)) }
            }
            content()
        }
    }
}

@Composable
private fun ReviewRow(label: String, value: String, ltr: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(
            value,
            style = if (ltr) MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr) else MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.End, modifier = Modifier.weight(1f)
        )
    }
}

/** الخطوة الأخيرة: ملخّص كل ما أُدخل، مجمّعاً كما في الخطوات، مع «تعديل» يعيد إلى خطوته. */
@Composable
private fun CreateReview(
    linkMode: Boolean, linkedName: String?, linkable: List<ps.mgtik.hotspot.domain.model.RouterProfileOption>,
    arName: String, rName: String, categoryLabel: String?, classificationLabel: String?,
    rateLimit: String, limUseExisting: Boolean, limPicked: Set<String>, limNewName: String,
    limitUptime: String, limitUptimeUnit: UptimeUnit, limitTransfer: String, limitTransferUnit: TransferUnit,
    validityText: String, validityUnit: ps.mgtik.hotspot.ui.viewmodel.ValidityUnit, validityUnlimited: Boolean,
    sharedText: String, sharedUnlimited: Boolean, startAssigned: Boolean,
    downloadMb: String, uploadMb: String, extrasUsed: Boolean, hasAdvanced: Boolean,
    onEdit: (CreateStep) -> Unit
) {
    val unset = stringResource(R.string.profile_detail_unset)
    WizardSection(R.string.profile_wizard_step_identity, onEdit = { onEdit(CreateStep.IDENTITY) }) {
        ReviewRow(stringResource(R.string.profile_wizard_sec_source), stringResource(if (linkMode) R.string.profile_mode_link else R.string.profile_mode_create))
        ReviewRow(stringResource(R.string.profile_field_ar_name), arName.trim().ifBlank { unset })
        ReviewRow(stringResource(R.string.profile_field_router_name), (if (linkMode) linkedName.orEmpty() else rName).ifBlank { unset }, ltr = true)
        ReviewRow(stringResource(R.string.profile_field_category), categoryLabel ?: unset)
        ReviewRow(stringResource(R.string.profile_field_classification), classificationLabel ?: unset)
        // في وضع الربط تُقرأ الإعدادات من الراوتر (للقراءة فقط)
        if (linkMode) linkable.firstOrNull { it.name == linkedName }?.let { RouterSettingsSummary(it) }
    }
    if (linkMode) return
    WizardSection(R.string.profile_wizard_step_speed, onEdit = { onEdit(CreateStep.SPEED) }) {
        ReviewRow(stringResource(R.string.profile_field_rate_limit), rateLimit.trim().ifBlank { unset }, ltr = true)
        ReviewRow(
            stringResource(R.string.profile_wizard_sec_limitation),
            (if (limUseExisting) limPicked.sorted().joinToString("، ") else limNewName.trim()).ifBlank { unset }, ltr = true
        )
    }
    WizardSection(R.string.profile_wizard_step_usage, onEdit = { onEdit(CreateStep.USAGE) }) {
        ReviewRow(stringResource(R.string.profile_limit_uptime_label), if (limitUptime.isBlank()) unset else "$limitUptime ${stringResource(uptimeUnitRes(limitUptimeUnit))}")
        ReviewRow(stringResource(R.string.profile_limit_transfer_label), if (limitTransfer.isBlank()) unset else "$limitTransfer ${stringResource(transferUnitRes(limitTransferUnit))}")
        ReviewRow(
            stringResource(R.string.profile_validity_label),
            when {
                validityUnlimited -> stringResource(R.string.profile_validity_unlimited)
                validityText.isBlank() -> unset
                else -> "$validityText ${stringResource(validityUnitRes(validityUnit))}"
            }
        )
        ReviewRow(
            stringResource(R.string.profile_shared_users_label),
            when {
                sharedUnlimited -> stringResource(R.string.profile_shared_users_unlimited)
                sharedText.isBlank() -> unset
                else -> sharedText
            }
        )
        ReviewRow(
            stringResource(R.string.profile_detail_validity_start),
            stringResource(if (startAssigned) R.string.profile_start_assigned else R.string.profile_start_first_auth)
        )
    }
    if (extrasUsed) WizardSection(R.string.profile_wizard_step_advanced, onEdit = { onEdit(CreateStep.ADVANCED) }) {
        ReviewRow(stringResource(R.string.um_field_download_limit_mb), downloadMb.ifBlank { unset }, ltr = true)
        ReviewRow(stringResource(R.string.um_field_upload_limit_mb), uploadMb.ifBlank { unset }, ltr = true)
        ReviewRow(stringResource(R.string.profile_wizard_sec_advanced), if (hasAdvanced) stringResource(R.string.profile_wizard_adv_configured) else unset)
    }
}

