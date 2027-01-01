@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.model.UserManConfig
import ps.mgtik.hotspot.domain.model.UserManMode
import ps.mgtik.hotspot.domain.usecase.UserManConfigValidator
import ps.mgtik.hotspot.domain.usecase.UserManField
import ps.mgtik.hotspot.domain.usecase.UserManFieldError
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.components.userman.UmCard
import ps.mgtik.hotspot.ui.components.userman.UmCardTitle
import ps.mgtik.hotspot.ui.components.userman.UserManChecklist
import ps.mgtik.hotspot.ui.components.userman.UserManStatusSummary
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.UserManViewModel

/**
 * الشاشة 32: إعداد واتصال User Manager.
 *
 * ثلاثة أقسام: (1) الحالة الحية من الراوتر (الجيل v6/v7)، (2) بيانات المصادقة/الربط المحفوظة (الجيل، Consumer لـ v6،
 * بيانات الوصول) المتعلقة بقاعدة بيانات User Manager، (3) فحوص القراءة (قراءة فقط).
 * الشاشة مخصّصة لحفظ بيانات الربط وعمليات CRUD على Users/Profiles؛ لا تثبيت حزم ولا تهيئة راوتر (Provisioning/NAS/RADIUS) هنا.
 * الحقول مستقلة عن حالة الاتصال: تُعدَّل وتُحفظ حتى والراوتر منقطع؛ الفحص وحده يحتاج اتصالاً.
 *
 * @param onOpenRouterSetup لفتح شاشة اتصال الراوتر نفسه حين لا يكون الراوتر متاحاً.
 */
@Composable
fun S32_UserManSetupScreen(
    viewModel: UserManViewModel,
    onBack: () -> Unit,
    onOpenRouterSetup: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val router by viewModel.routerStatus.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    // المسودة تنجو من تدوير الشاشة؛ يُملأ المحفوظ عند وصوله فقط إن لم يبدأ المستخدم بالكتابة
    var touched by rememberSaveable { mutableStateOf(false) }
    var modeName by rememberSaveable { mutableStateOf(UserManMode.AUTO.name) }
    var customer by rememberSaveable { mutableStateOf(UserManConfig.DEFAULT_CUSTOMER) }
    var address by rememberSaveable { mutableStateOf(UserManConfig.DEFAULT_RADIUS_ADDRESS) }
    var secret by remember { mutableStateOf("") } // سر: لا يدخل Bundle الحالة المحفوظة (يضيع عند تدوير الشاشة عمداً)
    var nasName by rememberSaveable { mutableStateOf(UserManConfig.DEFAULT_NAS_NAME) }
    var showSecret by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.configLoaded, state.saved) {
        if (state.configLoaded && !touched) {
            modeName = state.saved.mode.name
            customer = state.saved.customer
            address = state.saved.radiusAddress
            secret = state.saved.radiusSecret
            nasName = state.saved.nasName
        }
    }
    LaunchedEffect(router.isConnected) { if (router.isConnected && state.status == null) viewModel.refresh() }

    val mode = UserManMode.valueOf(modeName)
    fun draft() = UserManConfig(mode = mode, customer = customer, radiusAddress = address, radiusSecret = secret, nasName = nasName)

    val messageRes = state.successMessageResId ?: state.errorMessageResId
    val messageBase = messageRes?.let { stringResource(it) }
    val messageText = if (messageBase != null && state.successMessageResId == null && !state.errorDetail.isNullOrBlank())
        stringResource(R.string.um_error_detail_fmt, messageBase, state.errorDetail!!) else messageBase
    LaunchedEffect(messageRes) {
        if (messageText != null) {
            snackbarHostState.showSnackbar(messageText)
            viewModel.clearMessages()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.um_title)) },
                navigationIcon = {
                    MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), onClick = onBack)
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(Dimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)
        ) {
            if (state.isBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

            // ── 1) الحالة ──
            UmCard {
                UmCardTitle(stringResource(R.string.um_section_status))
                val status = state.status
                when {
                    status != null -> UserManStatusSummary(status, state.statusCheckedAtMillis)
                    state.statusErrorRes != null -> Text(stringResource(state.statusErrorRes!!), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    !router.isConnected -> Text(stringResource(R.string.um_router_required), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (status != null) state.statusErrorRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (!router.isConnected) {
                    OutlinedButton(onClick = onOpenRouterSetup, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Router, contentDescription = null)
                        Spacer(Modifier.width(Dimens.SpaceSM))
                        Text(stringResource(R.string.settings_router_open_setup))
                    }
                }
                OutlinedButton(onClick = { viewModel.refresh() }, enabled = router.isConnected && !state.isBusy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(R.string.um_check_now))
                }
                TextButton(onClick = { viewModel.refresh(redetect = true) }, enabled = router.isConnected && !state.isBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.um_redetect))
                }
            }

            // ── 2) إعداد الاتصال ──
            UmCard {
                UmCardTitle(stringResource(R.string.um_section_config))
                Text(stringResource(R.string.um_mode_label), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    ModeChip(R.string.um_mode_auto, mode == UserManMode.AUTO) { touched = true; modeName = UserManMode.AUTO.name }
                    ModeChip(R.string.um_mode_v6, mode == UserManMode.V6) { touched = true; modeName = UserManMode.V6.name }
                    ModeChip(R.string.um_mode_v7, mode == UserManMode.V7) { touched = true; modeName = UserManMode.V7.name }
                }
                if (mode != UserManMode.V7) {
                    UmField(R.string.um_field_customer, customer, state.fieldErrors[UserManField.CUSTOMER]) {
                        touched = true; customer = it; viewModel.clearFieldError(UserManField.CUSTOMER)
                    }
                }
                if (mode != UserManMode.V6) {
                    UmField(R.string.um_field_nas_name, nasName, state.fieldErrors[UserManField.NAS_NAME]) {
                        touched = true; nasName = it; viewModel.clearFieldError(UserManField.NAS_NAME)
                    }
                }
                UmField(R.string.um_field_radius_address, address, state.fieldErrors[UserManField.RADIUS_ADDRESS], KeyboardType.Uri) {
                    touched = true; address = it; viewModel.clearFieldError(UserManField.RADIUS_ADDRESS)
                }
                UmField(
                    R.string.um_field_radius_secret, secret, state.fieldErrors[UserManField.RADIUS_SECRET], KeyboardType.Password,
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    trailing = {
                        MgtikIconButton(icon = if (showSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = stringResource(if (showSecret) R.string.login_hide_password else R.string.login_show_password), onClick = { showSecret = !showSecret })
                    }
                ) { touched = true; secret = it; viewModel.clearFieldError(UserManField.RADIUS_SECRET) }
                TextButton(onClick = { touched = true; secret = UserManConfigValidator.generateSecret(); showSecret = true; viewModel.clearFieldError(UserManField.RADIUS_SECRET) }) {
                    Icon(Icons.Default.Autorenew, contentDescription = null)
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(R.string.um_generate_secret))
                }
                Button(onClick = { viewModel.save(draft()) }, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Save, contentDescription = null)
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(stringResource(R.string.um_save))
                }
                Text(stringResource(R.string.um_config_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // ── 3) الفحوص (قراءة فقط) ──
            UmCard {
                UmCardTitle(stringResource(R.string.um_section_checks))
                val status = state.status
                if (status == null) {
                    Text(stringResource(R.string.um_no_check_yet), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    UserManChecklist(status.readinessChecks)
                    if (status.diagnosticChecks.isNotEmpty()) {
                        UmCardTitle(stringResource(R.string.um_section_diagnostics))
                        Text(stringResource(R.string.um_diagnostics_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        UserManChecklist(status.diagnosticChecks)
                    }
                }
                // تشخيص القراءات: يسمّي القراءة الفاشلة بدل رسالة عامة، مع إعادة الفحص
                UmCardTitle(stringResource(R.string.um_read_title))
                state.readChecks?.forEach { c ->
                    val name = stringResource(
                        when (c.kind) {
                            ps.mgtik.hotspot.data.userman.UmReadKind.PACKAGES -> R.string.um_read_packages
                            ps.mgtik.hotspot.data.userman.UmReadKind.LIMITATIONS -> R.string.um_read_limitations
                            ps.mgtik.hotspot.data.userman.UmReadKind.USERS -> R.string.um_read_users
                            ps.mgtik.hotspot.data.userman.UmReadKind.SESSIONS -> R.string.um_read_sessions
                        }
                    )
                    Text(
                        if (c.ok) stringResource(R.string.um_read_ok_fmt, name)
                        else stringResource(R.string.um_read_failed_fmt, name, stringResource(ps.mgtik.hotspot.ui.util.RouterErrorTexts.umOperationRes(c.errorCode, isRead = true))),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (c.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                    )
                }
                state.readStats.toSortedMap().forEach { (resource, st) ->
                    Text(
                        stringResource(R.string.um_read_stats_fmt, resource, st.fetches, st.hits, st.joined, st.errors, st.cancelled),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = viewModel::checkReads,
                    enabled = router.isConnected && !state.isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(if (state.readChecks == null) R.string.um_read_check else R.string.um_read_recheck))
                }

                // فحص قدرات الاستعلام على الراوتر (قراءة فقط): لا تُفعَّل ميزة جلب مشروطة قبل إثباتها هنا
                UmCardTitle(stringResource(R.string.um_probe_title))
                Text(stringResource(R.string.um_probe_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                var probeUser by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(
                    value = probeUser,
                    onValueChange = { probeUser = it },
                    label = { Text(stringResource(R.string.um_probe_user_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                state.probeReport?.let { rep ->
                    val verdictText: @Composable (ps.mgtik.hotspot.data.userman.ProbeVerdict) -> String = { v ->
                        stringResource(
                            when (v) {
                                ps.mgtik.hotspot.data.userman.ProbeVerdict.PASS -> R.string.um_probe_pass
                                ps.mgtik.hotspot.data.userman.ProbeVerdict.FAIL -> R.string.um_probe_fail
                                ps.mgtik.hotspot.data.userman.ProbeVerdict.INCONCLUSIVE -> R.string.um_probe_inconclusive
                            }
                        )
                    }
                    Text(stringResource(R.string.um_probe_counters_fmt, verdictText(rep.counters), rep.countersDetail), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.um_probe_time_fmt, verdictText(rep.timeFilter), rep.timeFilterDetail), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.um_probe_order_fmt, rep.order.name, rep.sessionCount), style = MaterialTheme.typography.bodySmall)
                }
                state.probeErrorRes?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(
                    onClick = { viewModel.probeCapabilities(probeUser) },
                    enabled = router.isConnected && !state.isBusy && probeUser.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.um_probe_run)) }
                // تدقيق مصادر بيانات المستخدم على هذا الراوتر (قراءة فقط): تقرير نصي يُنسخ للمراجعة
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                OutlinedButton(
                    onClick = { viewModel.runSchemaAudit(probeUser) },
                    enabled = router.isConnected && !state.isBusy && probeUser.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.um_audit_run)) }
                state.auditText?.let { txt ->
                    OutlinedButton(
                        onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(txt)) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.um_audit_copy)) }
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(txt, style = MaterialTheme.typography.labelSmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    }
                }
                // تدقيق قدرات التسجيل (system logging + UM log): قراءة فقط ولا يحتاج اسم مستخدم
                OutlinedButton(
                    onClick = { viewModel.runLoggingAudit() },
                    enabled = router.isConnected && !state.isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.um_logaudit_run)) }
                state.loggingAuditText?.let { txt ->
                    OutlinedButton(
                        onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(txt)) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.um_audit_copy)) }
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(txt, style = MaterialTheme.typography.labelSmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeChip(@StringRes labelRes: Int, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(stringResource(labelRes)) })
}

/** حقل تقني: نصه LTR داخل واجهة RTL، وخطؤه مترجم من [UserManFieldError]. */
@Composable
private fun UmField(
    @StringRes labelRes: Int,
    value: String,
    error: UserManFieldError?,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: @Composable (() -> Unit)? = null,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(labelRes)) },
        isError = error != null,
        supportingText = { error?.let { Text(stringResource(umFieldErrorRes(it))) } },
        singleLine = true,
        visualTransformation = visualTransformation,
        trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        textStyle = androidx.compose.material3.LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
        shape = RoundedCornerShape(Dimens.RadiusMD),
        modifier = Modifier.fillMaxWidth()
    )
}

@StringRes
private fun umFieldErrorRes(e: UserManFieldError): Int = when (e) {
    UserManFieldError.REQUIRED -> R.string.um_err_required
    UserManFieldError.INVALID -> R.string.um_err_invalid
    UserManFieldError.TOO_SHORT -> R.string.um_err_too_short
    UserManFieldError.TOO_LONG -> R.string.um_err_too_long
}
