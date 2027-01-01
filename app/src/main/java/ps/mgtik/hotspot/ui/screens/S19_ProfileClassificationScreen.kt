package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikSpinner
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.saveable.rememberSaveable
import ps.mgtik.hotspot.ui.designsystem.MgtikCollapsingHeaderLayout
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.rememberCollapsingHeaderState
import ps.mgtik.hotspot.ui.designsystem.rememberIsOnline
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.profile.UsageSummaryText
import ps.mgtik.hotspot.domain.usecase.ProfileUsageRules
import ps.mgtik.hotspot.domain.model.CategoryStatus
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.ProfileClassification
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.ProfilesViewModel
import ps.mgtik.hotspot.ui.designsystem.MgtikConfirmSheet

/**
 * الشاشة 19: تصنيفات الباقات — وسم إداري فقط (اسم، وصف، حالة): لا إعدادات تشغيلية ولا أسعار.
 * قائمة (بحث + فلتر حالة) ← صفحة تفاصيل (الباقات المرتبطة، الاستخدام، الأرشفة).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S19_ProfileClassificationScreen(
    viewModel: ProfilesViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf<ProfileClassification?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var statusFilter by rememberSaveable { mutableStateOf<CategoryStatus?>(null) }
    var pendingStatus by remember { mutableStateOf<Pair<ProfileClassification, CategoryStatus>?>(null) }

    val messageIsSuccess = state.successMessageResId != null
    val messageResId = state.successMessageResId ?: state.errorMessageResId
    val messageText = messageResId?.let { stringResource(it) }
    LaunchedEffect(messageResId) {
        if (messageText != null) {
            snackbarHostState.showSnackbar(messageText)
            if (messageIsSuccess) viewModel.clearSuccessMessage() else viewModel.clearErrorMessage()
        }
    }

    val selected = state.selectedClassificationKey?.let { k -> state.classifications.firstOrNull { it.key == k } }
    BackHandler(enabled = selected != null) { viewModel.closeClassificationDetail() }
    fun linked(c: ProfileClassification) = state.profiles.map { it.profile }.filter { it.classificationKey == c.key }
    // العدّ الفعلي من الخادم عند الدخول وعند تغيّر مجموعة الباقات
    LaunchedEffect(state.profiles.map { it.profile.id }) { viewModel.refreshUsage() }
    fun usageOf(c: ProfileClassification) = if (state.usageFailed) null else ProfileUsageRules.sum(linked(c), state.usage)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            MgtikTopAppBar(
                title = { Text(selected?.let { it.nameAr.ifBlank { it.nameEn } } ?: stringResource(R.string.profile_class_title)) },
                navigationIcon = {
                    IconButton(onClick = { if (selected != null) viewModel.closeClassificationDetail() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    if (selected != null) {
                        IconButton(onClick = { editing = selected }) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.class_action_edit))
                        }
                    } else {
                        IconButton(onClick = viewModel::openCreateClassificationDialog) {
                            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.profile_class_action_add))
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (selected != null) {
            ClassificationDetail(
                modifier = Modifier.padding(padding),
                c = selected,
                profiles = linked(selected),
                usage = usageOf(selected),
                state = state,
                onStatus = { pendingStatus = selected to it }
            )
        } else {
            val listState = rememberLazyListState()
            val headerState = rememberCollapsingHeaderState()
            val isOnline by rememberIsOnline()
            val shown = remember(state.classifications, query, statusFilter) {
                state.classifications.filter { c ->
                    (statusFilter == null || c.status == statusFilter) &&
                        (query.isBlank() || c.nameAr.contains(query, true) || c.nameEn.contains(query, true))
                }
            }
            MgtikCollapsingHeaderLayout(
                state = headerState,
                listState = listState,
                modifier = Modifier.fillMaxSize().padding(padding),
                header = {
                    Column(
                        Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                    ) {
                        if (!isOnline) MgtikOfflineBanner()
                        Text(
                            text = stringResource(R.string.profile_class_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            label = { Text(stringResource(R.string.class_search_hint)) },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.ds_filter_clear_all))
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.RadiusMD)
                        )
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            FilterChip(selected = statusFilter == null, onClick = { statusFilter = null }, label = { Text(stringResource(R.string.filter_all)) })
                            FilterChip(selected = statusFilter == CategoryStatus.ACTIVE, onClick = { statusFilter = CategoryStatus.ACTIVE }, label = { Text(stringResource(R.string.status_active)) })
                            FilterChip(selected = statusFilter == CategoryStatus.ARCHIVED, onClick = { statusFilter = CategoryStatus.ARCHIVED }, label = { Text(stringResource(R.string.status_archived)) })
                        }
                    }
                }
            ) { headerHeight ->
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = Dimens.ScreenHorizontalPadding, end = Dimens.ScreenHorizontalPadding,
                        top = headerHeight + Dimens.SpaceSM, bottom = Dimens.SpaceLG
                    ),
                    verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing)
                ) {
                    if (shown.isEmpty()) {
                        item(key = "empty") {
                            val filtering = query.isNotBlank() || statusFilter != null
                            MgtikEmptyStateWithAction(
                                icon = Icons.Default.SearchOff,
                                title = stringResource(if (filtering) R.string.ds_empty_filtered_title else R.string.profile_class_empty),
                                actionLabel = if (filtering) stringResource(R.string.ds_empty_clear_filters) else null,
                                onAction = if (filtering) ({ query = ""; statusFilter = null }) else null,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        items(shown, key = { it.key }, contentType = { "classification" }) { c ->
                            ClassificationCard(c, linked(c).size, usageOf(c), state.usageLoading, state.usageFailed) { viewModel.openClassificationDetail(c.key) }
                        }
                    }
                }
            }
        }
    }

    if (state.showCreateClassificationDialog || editing != null) {
        ClassificationFormDialog(
            existing = editing,
            isSubmitting = state.isSubmitting,
            onDismiss = { editing = null; viewModel.closeCreateClassificationDialog() },
            onSubmit = { args -> viewModel.saveClassification(editing, args.nameAr, args.nameEn, args.description) }
        )
    }
    // بعد نجاح الحفظ يُغلق نموذج التعديل
    LaunchedEffect(state.isSubmitting, state.showCreateClassificationDialog) {
        if (!state.isSubmitting && !state.showCreateClassificationDialog && state.successMessageResId != null) editing = null
    }

    pendingStatus?.let { (c, target) ->
        val count = linked(c).size
        MgtikConfirmSheet(
            title = stringResource(if (target == CategoryStatus.ARCHIVED) R.string.class_archive_title else R.string.class_restore_title),
            body = if (target == CategoryStatus.ARCHIVED) stringResource(R.string.class_archive_msg, count) else stringResource(R.string.class_restore_msg),
            confirmLabel = stringResource(R.string.action_confirm),
            onConfirm = { viewModel.setClassificationStatus(c, target) },
            onDismiss = { pendingStatus = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClassificationCard(c: ProfileClassification, linkedCount: Int, usage: ps.mgtik.hotspot.domain.model.ProfileUsage?, loading: Boolean, failed: Boolean, onOpen: () -> Unit) {
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(Dimens.RadiusLG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceLG), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(c.nameAr.ifBlank { c.nameEn }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                AssistChip(onClick = onOpen, label = {
                    Text(stringResource(if (c.status == CategoryStatus.ACTIVE) R.string.status_active else R.string.status_archived))
                })
            }
            c.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(stringResource(R.string.class_linked_count, linkedCount), style = MaterialTheme.typography.bodySmall)
            UsageSummaryText(usage, loading, failed)
        }
    }
}

@Composable
private fun ClassificationDetail(
    modifier: Modifier,
    c: ProfileClassification,
    profiles: List<Profile>,
    usage: ps.mgtik.hotspot.domain.model.ProfileUsage?,
    state: ps.mgtik.hotspot.ui.viewmodel.ProfilesUiState,
    onStatus: (CategoryStatus) -> Unit
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)
    ) {
        Text(
            stringResource(if (c.status == CategoryStatus.ACTIVE) R.string.status_active else R.string.status_archived),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary
        )
        c.description?.let { Text(it) }

        Text(stringResource(R.string.class_linked_profiles) + " (${profiles.size})", fontWeight = FontWeight.Bold)
        if (profiles.isEmpty()) Text(stringResource(R.string.class_no_linked), color = MaterialTheme.colorScheme.onSurfaceVariant)
        profiles.forEach { p ->
            val u = state.usage[p.id]
            Text("• " + p.displayNameAr.ifBlank { p.linkedProfileName } + (u?.let { " — " + stringResource(R.string.usage_profile_fmt, it.users) } ?: ""))
        }
        Text(stringResource(R.string.usage_section_title), fontWeight = FontWeight.Bold)
        UsageSummaryText(usage, state.usageLoading, state.usageFailed)

        HorizontalDivider()
        if (c.status == CategoryStatus.ACTIVE) {
            OutlinedButton(onClick = { onStatus(CategoryStatus.ARCHIVED) }) { Text(stringResource(R.string.class_archive_title)) }
        } else {
            OutlinedButton(onClick = { onStatus(CategoryStatus.ACTIVE) }) { Text(stringResource(R.string.class_restore_title)) }
        }
    }
}

private data class ClassificationForm(val nameAr: String, val nameEn: String, val description: String)

@Composable
private fun ClassificationFormDialog(
    existing: ProfileClassification?,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (ClassificationForm) -> Unit
) {
    var nameAr by remember { mutableStateOf(existing?.nameAr ?: "") }
    var nameEn by remember { mutableStateOf(existing?.nameEn ?: "") }
    var desc by remember { mutableStateOf(existing?.description ?: "") }

    MgtikAlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = { Text(stringResource(if (existing == null) R.string.profile_class_action_add else R.string.class_action_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                OutlinedTextField(nameAr, { nameAr = it }, label = { Text(stringResource(R.string.class_field_name_ar)) }, singleLine = true, enabled = !isSubmitting, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(nameEn, { nameEn = it }, label = { Text(stringResource(R.string.class_field_name_en)) }, singleLine = true, enabled = !isSubmitting, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(desc, { desc = it }, label = { Text(stringResource(R.string.class_field_desc)) }, enabled = !isSubmitting, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = { onSubmit(ClassificationForm(nameAr, nameEn, desc)) }, enabled = !isSubmitting) {
                if (isSubmitting) MgtikSpinner(Modifier.size(Dimens.IconSizeSmall), strokeWidth = Dimens.SpaceXXS)
                else Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isSubmitting) { Text(stringResource(R.string.action_cancel)) } }
    )
}
